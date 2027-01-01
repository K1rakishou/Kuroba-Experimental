package com.github.k1rakishou.model.data.post

import okhttp3.HttpUrl

/** A local-only icon reference. The reserved host is never fetched. */
object LocalPostIcon {
  private const val host = "post-icons.invalid"

  fun emoji(symbol: String, label: String): ChanPostHttpIcon {
    require(symbol.isNotBlank() && symbol.length <= 16)
    val url = HttpUrl.Builder().scheme("https").host(host)
      .addPathSegment("emoji").addPathSegment(symbol).addPathSegment("label-$label").build()
    return ChanPostHttpIcon(url, label.replace('/', '／'))
  }

  fun isLocal(url: HttpUrl): Boolean = url.host == host

  fun symbol(url: HttpUrl): String? = url.pathSegments.takeIf {
    isLocal(url) && it.size == 3 && it[0] == "emoji"
  }?.get(1)?.takeIf { it.isNotBlank() && it.length <= 16 }
}
