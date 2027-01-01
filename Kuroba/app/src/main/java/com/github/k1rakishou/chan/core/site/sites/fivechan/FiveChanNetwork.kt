package com.github.k1rakishou.chan.core.site.sites.fivechan

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal object FiveChanNetwork {
  // The public gateways listed by PKC. Signed community records and page CIDs are checked after fetching.
  private val gateways = listOf("https://ipfsgateway.xyz", "https://gateway.plebpubsub.xyz", "https://gateway.forumindex.com")

  fun urls(namespace: String, value: String): List<String> =
    gateways.map { "$it/".toHttpUrl().newBuilder().addPathSegment(namespace).addPathSegment(value).build().toString() }

  fun fallbacks(url: HttpUrl): List<HttpUrl> {
    if (url.scheme != "https" || url.host !in gateways.map { it.toHttpUrl().host }) return emptyList()
    if (url.pathSegments.firstOrNull() !in setOf("ipfs", "ipns")) return emptyList()
    return gateways.map { base ->
      url.newBuilder().host(base.toHttpUrl().host).port(443).build()
    }.filter { it != url }
  }
}
