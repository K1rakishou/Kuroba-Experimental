package com.github.k1rakishou.chan.core.site.sites.fivechan

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object FiveChanExternalQuote {
  private val pattern = Regex(">>>/([A-Za-z0-9][A-Za-z0-9._-]{0,252})/([A-Za-z0-9]+)?")
  data class Reference(val board: String, val target: String?)

  fun parseText(value: String): Reference? {
    val match = pattern.matchEntire(value) ?: return null
    return Reference(match.groupValues[1], match.groupValues[2].takeIf { it.isNotEmpty() })
  }

  fun link(reference: Reference): String = "https://5chan.app/".toHttpUrlOrNull()!!.newBuilder()
    .addQueryParameter("kuroba_quote", reference.board + "/" + reference.target.orEmpty()).build().toString()

  fun parseLink(value: String): Reference? {
    val url = value.toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" || url.host != "5chan.app" || url.port != 443 || url.encodedPath != "/" ||
      url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    val ref = url.queryParameter("kuroba_quote") ?: return null
    return parseText(">>>/$ref")
  }

  fun matches(text: String): Sequence<MatchResult> = pattern.findAll(text)
}
