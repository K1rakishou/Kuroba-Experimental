package com.github.k1rakishou.chan.core.site.sites.fivechan

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A 5chan web route. Directory codes are resolved separately to community addresses. */
sealed class FiveChanUrl {
  data class Catalog(val board: String) : FiveChanUrl()
  data class Thread(val board: String?, val cid: String) : FiveChanUrl()

  companion object {
    private val boardPattern = Regex("[A-Za-z0-9][A-Za-z0-9._~-]{0,252}")

    fun parse(value: String): FiveChanUrl? {
      val url = value.toHttpUrlOrNull() ?: return null
      val defaultPort = if (url.scheme == "https") 443 else 80
      if (url.host != "5chan.app" || url.port != defaultPort ||
        url.username.isNotEmpty() || url.password.isNotEmpty()) {
        return null
      }

      // The official web client uses HashRouter. Also accept equivalent path URLs.
      val fragment = url.encodedFragment
      val segments = if (url.encodedPath == "/" && !fragment.isNullOrEmpty() &&
        (fragment.startsWith("/") || !fragment.contains('/'))) {
        val route = "https://5chan.app/${fragment.removePrefix("/")}".toHttpUrlOrNull() ?: return null
        route.pathSegments
      } else {
        url.pathSegments
      }.dropLastWhile { it.isEmpty() }

      return when {
        segments.size == 1 && segments[0] != "thread" && boardPattern.matches(segments[0]) -> Catalog(segments[0])
        segments.size == 2 && boardPattern.matches(segments[0]) && segments[1] == "catalog" ->
          Catalog(segments[0])
        segments.size == 2 && segments[0] == "thread" && isCid(segments[1]) ->
          Thread(null, segments[1])
        segments.size == 3 && boardPattern.matches(segments[0]) &&
          segments[1] == "thread" && isCid(segments[2]) -> Thread(segments[0], segments[2])
        else -> null
      }
    }

    // Recognize the common CID encodings used in 5chan routes. The protocol client
    // must still validate and resolve the CID before using it to fetch content.
    private fun isCid(value: String): Boolean {
      return (value.length == 46 && value.startsWith("Qm") &&
        value.all { it in "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz" }) ||
        (value.length in 10..128 && value.startsWith('b') &&
          value.drop(1).all { it in 'a'..'z' || it in '2'..'7' })
    }
  }
}
