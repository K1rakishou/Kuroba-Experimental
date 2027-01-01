package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Search is an index hint. Navigation accepts only CID- and community-verified records. */
internal class FiveChanIndex(private val client: OkHttpClient) {
  data class Result(val cid: String, val board: String, val title: String, val excerpt: String)
  data class Page(val results: List<Result>, val total: Int)

  private suspend fun get(path: String, params: Map<String, String> = emptyMap()): JsonObject = withContext(Dispatchers.IO) {
    val url = "https://api.5archive.org/".toHttpUrl().newBuilder().addPathSegments(path)
    params.forEach { (key, value) -> url.addQueryParameter(key, value) }
    client.newCall(Request.Builder().url(url.build()).header("Accept", "application/json").build()).execute().use { response ->
      check(response.isSuccessful) { "5archive returned HTTP ${response.code}" }
      val source = requireNotNull(response.body).source()
      require(!source.request(2_000_001)) { "5archive response too large" }
      JsonParser.parseString(source.readUtf8()).asJsonObject
    }
  }

  suspend fun search(query: String, page: Int): Page {
    require(query.isNotBlank() && query.length <= 200 && page > 0)
    val result = get("api/search", mapOf("q" to query, "page" to page.toString(), "limit" to "25",
      "status" to "all", "nsfw" to "true"))
    val rows = result.getAsJsonArray("posts") ?: error("Invalid 5archive response")
    return Page(rows.mapNotNull { row -> runCatching {
      val obj = row.asJsonObject
      val cid = obj.get("cid").asString
      require(FiveChanUrl.parse("https://5chan.app/#/thread/$cid") != null)
      Result(cid, obj.get("community_address").asString, obj.get("title")?.takeUnless { it.isJsonNull }?.asString.orEmpty(),
        obj.get("content")?.takeUnless { it.isJsonNull }?.asString.orEmpty().take(240))
    }.getOrNull() }, result.get("total")?.asInt ?: 0)
  }

  private suspend fun verified(cid: String): JsonObject {
    require(FiveChanUrl.parse("https://5chan.app/#/thread/$cid") != null)
    val post = get("api/posts/$cid").getAsJsonObject("post") ?: error("Post not found in 5archive")
    val raw = JsonParser.parseString(post.get("raw").asString).asJsonObject
    val comment = raw.getAsJsonObject("comment")
    val update = raw.getAsJsonObject("commentUpdate")
    val key = comment.get("communityPublicKey").asString
    require(FiveChanUnixFs.cid(comment.toString().toByteArray(Charsets.UTF_8)) == cid &&
      update.get("cid").asString == cid && FiveChanSignatures.verify(update, key, setOf("cid", "number", "updatedAt"))) {
      "Invalid indexed post"
    }
    return raw
  }

  suspend fun resolve(cid: String): Pair<String, Long> {
    val raw = verified(cid)
    val comment = raw.getAsJsonObject("comment")
    val key = comment.get("communityPublicKey").asString
    val board = FiveChanStore.boards.values.firstOrNull { it.publicKey == key }
      ?: error("This community is not in your 5chan directory")
    val update = raw.getAsJsonObject("commentUpdate")
    val number = update.get("number").asLong
    require(number > 0)
    val rootCid = comment.get("postCid")?.takeUnless { it.isJsonNull }?.asString ?: cid
    if (rootCid != cid) {
      val root = verified(rootCid)
      require(root.getAsJsonObject("comment").get("communityPublicKey").asString == key)
      require(root.getAsJsonObject("comment").get("postCid") == null)
      FiveChanStore.remember(board.code, root.getAsJsonObject("commentUpdate").get("number").asLong, root)
    }
    FiveChanStore.remember(board.code, number, raw)
    FiveChanStore.rememberThreadForCid(cid, board.code, if (rootCid == cid) number else
      (FiveChanStore.entry(board.code, FiveChanStore.find(rootCid)!!.second)!!.getAsJsonObject("commentUpdate").get("number").asLong))
    return board.code to (if (rootCid == cid) number else FiveChanStore.find(rootCid)!!.second)
  }
}
