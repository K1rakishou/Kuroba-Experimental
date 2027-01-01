package com.github.k1rakishou.chan.core.image.loader

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.network.HttpException
import coil.transform.Transformation
import com.github.k1rakishou.chan.core.base.okhttp.CoilOkHttpClient
import com.github.k1rakishou.chan.core.cache.CacheFileType
import com.github.k1rakishou.chan.core.cache.CacheHandler
import com.github.k1rakishou.chan.core.cache.downloader.ChunkedMediaDownloader
import com.github.k1rakishou.chan.core.image.copyVideoThumbnailTo
import com.github.k1rakishou.chan.core.site.SiteResolver
import com.github.k1rakishou.chan.utils.BackgroundUtils
import com.github.k1rakishou.common.BadContentTypeException
import com.github.k1rakishou.common.ModularResult
import com.github.k1rakishou.common.errorMessageOrClassName
import com.github.k1rakishou.common.suspendCall
import com.github.k1rakishou.core_logger.Logger
import com.github.k1rakishou.fsaf.FileManager
import com.github.k1rakishou.v2.KurobaSettings
import dagger.Lazy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.Headers
import okhttp3.Request
import java.io.File
import java.io.IOException

class KurobaImageFromNetworkLoaderImpl(
  private val kurobaSettings: KurobaSettings,
  private val cacheHandlerLazy: Lazy<CacheHandler>,
  private val chunkedMediaDownloaderLazy: Lazy<ChunkedMediaDownloader>,
  private val siteResolverLazy: Lazy<SiteResolver>,
  private val coilOkHttpClientLazy: Lazy<CoilOkHttpClient>,
  private val coilImageLoaderLazy: Lazy<ImageLoader>,
  private val fileManagerLazy: Lazy<FileManager>
) : KurobaImageFromNetworkLoader {
  private val cacheHandler: CacheHandler
    get() = cacheHandlerLazy.get()
  private val chunkedMediaDownloader: ChunkedMediaDownloader
    get() = chunkedMediaDownloaderLazy.get()
  private val siteResolver: SiteResolver
    get() = siteResolverLazy.get()
  private val coilOkHttpClient: CoilOkHttpClient
    get() = coilOkHttpClientLazy.get()
  private val coilImageLoader: ImageLoader
    get() = coilImageLoaderLazy.get()
  private val fileManager: FileManager
    get() = fileManagerLazy.get()

  override suspend fun loadFromNetwork(
    context: Context,
    url: String,
    memoryCacheKey: MemoryCache.Key?,
    cacheFileType: CacheFileType,
    imageSize: KurobaImageSize,
    transformations: List<Transformation>
  ): ModularResult<BitmapDrawable> {
    return withContext(Dispatchers.IO) {
      return@withContext ModularResult.Try {
        val cacheFile = cacheHandler.getOrCreateCacheFile(cacheFileType, url)
        if (cacheFile == null) {
          Logger.e(TAG, "loadFromNetworkIntoFile(${url}) cacheHandler.getOrCreateCacheFile() -> null")
          throw KurobaImageLoaderException("Failed to get or create cache file")
        }

        fun deleteCacheFile() {
          if (!chunkedMediaDownloader.isRunning(url)) {
            cacheHandler.deleteCacheFile(cacheFileType, cacheFile)
          }
        }

        try {
          val (imageFile, diskCacheResolution) = loadFromNetworkIntoFile(
            cacheFileType = cacheFileType,
            cacheFile = cacheFile,
            url = url
          ).unwrap()

          val bitmapDrawable = applyTransformationsToDrawable(
            coilImageLoader = coilImageLoader,
            chunkedMediaDownloader = chunkedMediaDownloader,
            cacheHandler = cacheHandler,
            context = context,
            imageFile = fileManager.fromRawFile(imageFile),
            url = url,
            memoryCacheKey = memoryCacheKey,
            cacheFileType = cacheFileType,
            imageSize = imageSize,
            transformations = transformations,
            highResCells = kurobaSettings.application.highResCells.read(),
            isLowRamDevice = kurobaSettings.application.isLowRamDevice()
          ).unwrap()

          when (diskCacheResolution) {
            DiskCacheResolution.Cache -> {
              // no-op
            }
            DiskCacheResolution.DoNotCache -> {
              deleteCacheFile()
            }
          }

          return@Try bitmapDrawable
        } catch (error: Throwable) {
          deleteCacheFile()
          throw error
        }
      }
    }
  }

  @Throws(HttpException::class)
  private suspend fun loadFromNetworkIntoFile(
    cacheFile: File,
    cacheFileType: CacheFileType,
    url: String
  ): ModularResult<Pair<File, DiskCacheResolution>> {
    return ModularResult.Try {
      BackgroundUtils.ensureBackgroundThread()

      val (success, diskCacheResolution) = try {
        loadFromNetworkIntoFileInternal(
          url = url,
          cacheFileType = cacheFileType,
          cacheFile = cacheFile
        )
      } catch (error: Throwable) {
        Logger.error(TAG) { "loadFromNetworkIntoFile(${url}) error: ${error.errorMessageOrClassName()}" }
        throw error
      }

      if (!success) {
        throw KurobaImageLoaderException("Failed to download image into a file")
      }

      return@Try Pair(cacheFile, diskCacheResolution)
    }
  }

  private suspend fun loadFromNetworkIntoFileInternal(
    url: String,
    cacheFileType: CacheFileType,
    cacheFile: File
  ): Pair<Boolean, DiskCacheResolution> {
    BackgroundUtils.ensureBackgroundThread()

    val site = siteResolver.findSiteForUrl(url)
    val requestModifier = site?.requestModifier

    val requestBuilder = Request.Builder()
      .url(url)
      .get()

    if (site != null && requestModifier != null) {
      requestModifier.modifyGenericRequest(site, requestBuilder)
    }

    val response = coilOkHttpClient.okHttpClient().suspendCall(requestBuilder.build())
    if (!response.isSuccessful) {
      Logger.e(TAG, "loadFromNetworkInternalIntoFile() bad response code: ${response.code}")

      if (response.code == 404) {
        throw HttpException(response)
      }

      return Pair(false, DiskCacheResolution.DoNotCache)
    }

    val diskCacheResolution = determineDiskCache(response.headers)

    runInterruptible {
      val responseBody = response.body

      val contentMainType = responseBody.contentType()?.type
      val contentSubType = responseBody.contentType()?.subtype

      // Seems like all Lynxchan-based sites return null/null as the MimeType of "favicon.ico", so let's just ignore it
      if (contentMainType != "image" && contentMainType != "video" && !url.endsWith("/favicon.ico")) {
        throw BadContentTypeException("${contentMainType}/${contentSubType}")
      }

      responseBody.byteStream().use { inputStream ->
        cacheFile.outputStream().use { os ->
          if (cacheFileType == CacheFileType.PostMediaThumbnail && contentMainType == "video") {
            inputStream.copyVideoThumbnailTo(os)
          } else {
            inputStream.copyTo(os)
          }
        }
      }
    }

    if (!cacheHandler.markFileDownloaded(cacheFileType, cacheFile)) {
      throw IOException("Failed to mark file '${cacheFile.absolutePath}' as downloaded")
    }

    val fileLength = cacheFile.length()
    if (fileLength <= 0) {
      Pair(false, DiskCacheResolution.DoNotCache)
    }

    cacheHandler.fileWasAdded(cacheFileType, fileLength)

    return Pair(true, diskCacheResolution)
  }

  private fun determineDiskCache(headers: Headers): DiskCacheResolution {
    val cacheControl = headers
      .firstOrNull { (key, _) -> key.equals("Cache-Control", ignoreCase = true) }

    if (cacheControl == null) {
      return DiskCacheResolution.Cache
    }

    return when (cacheControl.second.lowercase()) {
      "no-store",
      "private",
      "no-cache" -> DiskCacheResolution.DoNotCache
      else -> DiskCacheResolution.Cache
    }
  }

  private enum class DiskCacheResolution {
    Cache,
    DoNotCache
  }

  companion object {
    private const val TAG = "KurobaImageFromNetworkLoaderImpl"
  }

}
