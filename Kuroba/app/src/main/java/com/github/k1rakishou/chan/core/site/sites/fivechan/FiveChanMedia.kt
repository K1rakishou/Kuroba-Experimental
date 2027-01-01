package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.github.k1rakishou.chan.core.site.common.CommonSite
import com.github.k1rakishou.chan.features.reply.data.ReplyFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.MediaType
import okio.BufferedSink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Uploads one metadata-free image to the provider used by the 5chan client. */
internal object FiveChanMedia {
  suspend fun upload(site: CommonSite, file: ReplyFile, onProgress: (Int) -> Unit): JSONObject {
    val prepared = withContext(Dispatchers.IO) { prepare(file) }
    val approved = withContext(Dispatchers.Main.immediate) {
      suspendCancellableCoroutine<Boolean> { continuation ->
        val activity = FiveChanUi.activity()
        if (activity == null) {
          continuation.resume(false)
          return@suspendCancellableCoroutine
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Upload 5chan attachment")
          .setMessage("Upload this attachment to Catbox? It will be publicly accessible. GIF and video files may contain metadata.")
          .setPositiveButton("Upload") { _, _ -> if (continuation.isActive) continuation.resume(true) }
          .setNegativeButton("Cancel") { _, _ -> if (continuation.isActive) continuation.resume(false) }
          .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.show()
        continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
      }
    }
    require(approved) { "Image upload cancelled" }
    return withContext(Dispatchers.IO) {
      val attachment = object : RequestBody() {
        override fun contentType(): MediaType = prepared.mime.toMediaType()
        override fun contentLength(): Long = prepared.bytes.size.toLong()
        override fun writeTo(sink: BufferedSink) {
          var offset = 0
          var lastPercent = -1
          while (offset < prepared.bytes.size) {
            val count = minOf(16_384, prepared.bytes.size - offset)
            sink.write(prepared.bytes, offset, count)
            offset += count
            val percent = (offset.toLong() * 100 / prepared.bytes.size).toInt()
            if (percent != lastPercent) {
              onProgress(percent)
              lastPercent = percent
            }
          }
        }
      }
      val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("reqtype", "fileupload")
        .addFormDataPart("fileToUpload", "attachment.${prepared.extension}", attachment).build()
      val request = Request.Builder().url("https://catbox.moe/user/api.php").post(body).build()
      site.proxiedOkHttpClient.okHttpClient().newCall(request).execute().use { response ->
        check(response.isSuccessful) { "Catbox upload failed (HTTP ${response.code})" }
        val url = response.body?.string()?.trim()?.toHttpUrlOrNull()
        require(url != null && url.scheme == "https" && url.host == "files.catbox.moe") { "Invalid Catbox response" }
        val spoiler = file.getReplyFileMeta().valueOrNull()?.spoiler ?: false
        JSONObject().put("link", url.toString()).put("linkHtmlTagName", if (prepared.mime.startsWith("video/")) "video" else "img")
          .put("linkWidth", prepared.width).put("linkHeight", prepared.height).put("spoiler", spoiler)
      }
    }
  }

  private data class Image(val bytes: ByteArray, val mime: String, val extension: String, val width: Int, val height: Int)

  private fun prepare(file: ReplyFile): Image {
    require(file.fileOnDisk.length() in 1..20_000_000) { "Attachment must be at most 20 MB" }
    val header = ByteArray(10)
    val count = file.fileOnDisk.inputStream().use { it.read(header) }
    if (count == 10 && header.copyOfRange(0, 6).toString(Charsets.US_ASCII) in setOf("GIF87a", "GIF89a")) {
      fun shortAt(offset: Int) = (header[offset].toInt() and 255) or ((header[offset + 1].toInt() and 255) shl 8)
      val width = shortAt(6)
      val height = shortAt(8)
      require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 12_000_000) { "GIF dimensions are too large" }
      return Image(file.fileOnDisk.readBytes(), "image/gif", "gif", width, height)
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.fileOnDisk.absolutePath, bounds)
    if (bounds.outMimeType == null) {
      val retriever = MediaMetadataRetriever()
      try {
        retriever.setDataSource(file.fileOnDisk.absolutePath)
        val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        val extension = when (mime) {
          "video/mp4" -> "mp4"
          "video/webm" -> "webm"
          else -> error("Only PNG, JPEG, GIF, MP4 and WebM attachments are supported")
        }
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        require(width in 1..4096 && height in 1..4096) { "Video dimensions are too large or missing" }
        return Image(file.fileOnDisk.readBytes(), mime, extension, width, height)
      } finally { retriever.release() }
    }
    require(bounds.outMimeType in setOf("image/png", "image/jpeg")) { "Only PNG and JPEG images are supported" }
    require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096 &&
      bounds.outWidth.toLong() * bounds.outHeight <= 12_000_000) { "Image dimensions are too large" }
    val bitmap = BitmapFactory.decodeFile(file.fileOnDisk.absolutePath) ?: error("Could not decode image")
    try {
      val png = bounds.outMimeType == "image/png"
      val output = ByteArrayOutputStream()
      check(bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, output)) {
        "Could not remove image metadata"
      }
      require(output.size() <= 20_000_000) { "Processed image is too large" }
      return Image(output.toByteArray(), if (png) "image/png" else "image/jpeg", if (png) "png" else "jpg",
        bitmap.width, bitmap.height)
    } finally { bitmap.recycle() }
  }
}

