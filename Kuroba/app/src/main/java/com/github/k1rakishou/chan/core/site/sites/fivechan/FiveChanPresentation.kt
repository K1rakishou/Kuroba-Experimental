package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/** Translates published 5chan metadata to the native post and media models. */
internal object FiveChanPresentation {
  private val developers = setOf("estebanabaroa.bso", "rinse12.bso", "bitsocialist.bso", "plebeius.bso")
  private val images = setOf("jpg", "jpeg", "jpe", "jfif", "jif", "png", "apng", "gif", "webp", "avif", "bmp", "ico", "tiff")
  private val videos = setOf("mp4", "webm", "m4v", "mov", "avi", "mkv", "flv", "wmv")
  private val audio = setOf("mp3", "m4a", "ogg", "flac", "wav", "aac", "wma")

  data class Media(val url: HttpUrl, val thumbnail: HttpUrl?, val extension: String, val width: Int,
    val height: Int, val alt: String?, val playable: Boolean, val size: Long = 0, val md5: String? = null) {
    val isVideo: Boolean get() = extension in videos
  }

  private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    ?.asString?.trim()?.takeIf { it.isNotEmpty() }

  private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
  private fun JsonObject.array(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray

  private fun safeUrl(raw: String?): HttpUrl? = raw?.toHttpUrlOrNull()?.takeIf {
    it.scheme == "https" && it.username.isEmpty() && it.password.isEmpty()
  }

  private fun isWebPlayer(url: HttpUrl): Boolean = listOf("youtube.com", "youtu.be", "streamable.com",
    "soundcloud.com", "vimeo.com").any { url.host == it || url.host.endsWith(".$it") }

  private fun clean(raw: String?): String? = raw?.filterNot { it.isISOControl() }?.trim()?.take(120)?.takeIf { it.isNotEmpty() }

  fun name(comment: JsonObject, update: JsonObject? = null): String? {
    val raw = update?.obj("author")?.string("displayName")
      ?: comment.obj("author")?.string("displayName") ?: return null
    return clean(FiveChanTripcode.name(raw))
  }

  fun badge(comment: JsonObject, roles: JsonObject?): String? {
    val address = comment.obj("author")?.string("address") ?: return null
    if (address in developers) return "5chan Dev"
    val role = roles?.get(address)?.takeIf { it.isJsonObject }?.asJsonObject?.string("role")?.lowercase(Locale.ROOT)
    return when (role) {
      "owner" -> "Board owner"
      "admin" -> "Board admin"
      "moderator", "mod" -> "Board mod"
      else -> null
    }
  }

  data class Flair(val label: String, val symbol: String)

  fun flairs(comment: JsonObject): List<Flair> {
    val labels = mutableListOf<Flair>()
    val flag = comment.obj("5chan")?.obj("flag")
    if (flag != null) flairLabel(flag)?.let { labels.add(it) }
    fun addFlairs(value: com.google.gson.JsonElement?) {
      if (value == null) return
      val array = when {
        value.isJsonArray -> value.asJsonArray
        value.isJsonObject -> value.asJsonObject.array("author")
        else -> null
      } ?: return
      for (item in array.take(8)) {
        if (!item.isJsonObject) continue
        val flair = item.asJsonObject
        val expires = runCatching { flair.get("expiresAt")?.asLong }.getOrNull()
        if (expires != null && expires <= System.currentTimeMillis() / 1000) continue
        flairLabel(flair)?.let { labels.add(it) }
      }
    }
    if (labels.isEmpty()) {
      val author = comment.obj("author")
      val community = author?.obj("community")
      addFlairs(community?.get("flairs") ?: author?.get("flairs") ?: comment.get("flairs"))
    }
    return labels.distinctBy { it.label }.take(8)
  }

  private val countryCodes = Locale.getISOCountries().toSet()
  private val flagPattern = Regex("^(?:flag:)?(country|geo|pol|political|meme|memeflag|memeflags|pony|mlp):([a-z0-9-]+)$", RegexOption.IGNORE_CASE)

  private fun flairLabel(flair: JsonObject): Flair? {
    val text = flair.string("text")
    val match = text?.let { flagPattern.matchEntire(it) }
    val kind = match?.groupValues?.get(1) ?: flair.string("type") ?: flair.string("kind")
    val code = match?.groupValues?.get(2) ?: flair.string("country") ?: flair.string("code")
    if (kind != null && code != null && (kind.equals("country", true) || kind.equals("geo", true))) {
      val region = code.uppercase(Locale.ROOT)
      if (region in countryCodes) {
        val emoji = region.map { String(Character.toChars(0x1F1E6 + it.code - 'A'.code)) }.joinToString("")
        return Flair(Locale("", region).getDisplayCountry(Locale.ENGLISH), emoji)
      }
      if (region == "XX") return Flair("Tor", "🧅")
    }
    val label = if (match != null) clean(match.groupValues[2].replace('-', ' ')) else clean(text ?: code)
    return label?.let { Flair(it, if (match != null) "⚑" else "🏷️") }
  }

  fun media(comment: JsonObject): List<Media> {
    fun dimension(obj: JsonObject, key: String) = runCatching { obj.get(key)?.asInt ?: 0 }.getOrDefault(0).coerceIn(0, 100000)
    fun size(obj: JsonObject, key: String) = runCatching { obj.get(key)?.asLong ?: 0L }.getOrDefault(0L).coerceAtLeast(0)
    fun md5(obj: JsonObject, key: String) = obj.string(key)?.takeIf { it.matches(Regex("[A-Za-z0-9+/]{22}==")) }
    fun parse(url: HttpUrl, tag: String?, thumb: HttpUrl?, width: Int, height: Int, alt: String?): Media? {
      if (isWebPlayer(url)) return null
      val format = url.queryParameter("format")?.lowercase(Locale.ROOT)
      val suffix = url.pathSegments.lastOrNull()?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
      val ext = format?.takeIf { it in images || it in videos || it in audio } ?: suffix.orEmpty()
      val detected = when {
        ext in images || ext in videos || ext in audio -> ext
        tag == "img" && ext.isEmpty() -> "jpg"
        tag == "video" && ext.isEmpty() -> "mp4"
        tag == "audio" && ext.isEmpty() -> "mp3"
        else -> return null
      }
      if (tag == "video" && detected !in videos || tag == "audio" && detected !in audio ||
        tag == "img" && detected !in images) return null
      return Media(url, thumb, detected, width, height, clean(alt), detected in videos || detected in audio)
    }
    val result = mutableListOf<Media>()
    val link = safeUrl(comment.string("link"))
    val tag = comment.string("linkHtmlTagName")
    if (link != null && (tag == null || tag in setOf("img", "video", "audio"))) {
      parse(link, tag, safeUrl(comment.string("thumbnailUrl")), dimension(comment, "linkWidth"),
        dimension(comment, "linkHeight"), null)?.let {
        result.add(it.copy(size = size(comment, "linkSize"), md5 = md5(comment, "linkMd5")))
      }
    }
    val gallery = comment.array("gallery")
    if (gallery != null) for (item in gallery.take(20)) {
      if (!item.isJsonObject) continue
      val obj = item.asJsonObject
      val url = safeUrl(obj.string("url")) ?: continue
      val itemTag = obj.string("htmlTagName")?.takeIf { it in setOf("img", "video", "audio") } ?: continue
      parse(url, itemTag, null, dimension(obj, "width"), dimension(obj, "height"), obj.string("alt"))
        ?.let { result.add(it.copy(size = size(obj, "size"), md5 = md5(obj, "md5"))) }
    }
    return result.distinctBy { it.url }
  }
}

