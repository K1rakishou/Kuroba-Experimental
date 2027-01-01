package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import android.text.SpannableStringBuilder
import com.github.k1rakishou.chan.core.site.sites.search.*
import com.github.k1rakishou.model.data.descriptor.PostDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.joda.time.DateTime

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

  suspend fun searchResults(params: FiveChanSearchParams): SearchResult {
    val page = search(params.query, params.page)
    val permits = Semaphore(4)
    val posts = coroutineScope {
      page.results.map { result ->
        async {
          permits.withPermit {
            try {
              val (board, thread) = resolve(result.cid)
              if (params.boardCode != null && params.boardCode != board) return@withPermit null
              val number = FiveChanStore.find(result.cid)?.second ?: return@withPermit null
              val entry = FiveChanStore.entry(board, number) ?: return@withPermit null
              val comment = entry.getAsJsonObject("comment")
              val update = entry.getAsJsonObject("commentUpdate")
              val hidden = update.get("removed")?.asBoolean == true ||
                update.getAsJsonObject("edit")?.get("deleted")?.asBoolean == true
              if (hidden) return@withPermit null
              val content = update.getAsJsonObject("edit")?.get("content")?.takeUnless { it.isJsonNull }?.asString
                ?: comment.get("content")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
              SearchEntryPost(
                isOp = number == thread,
                name = FiveChanPresentation.name(comment, update)?.let(::SpannableStringBuilder),
                subject = comment.get("title")?.takeUnless { it.isJsonNull }?.asString?.let(::SpannableStringBuilder),
                postDescriptor = PostDescriptor.create(params.siteDescriptor.siteName, board, thread, number, 0),
                dateTime = DateTime((comment.get("timestamp")?.asLong ?: 0L) * 1000L),
                postImageUrlRawList = FiveChanPresentation.media(comment).mapNotNull {
                  it.thumbnail ?: it.url.takeUnless { _ -> it.playable && !it.isVideo }
                },
                commentRaw = SpannableStringBuilder(content)
              )
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (_: Exception) {
              null // An index hit is never navigable until its signature and CID verify.
            }
          }
        }
      }.awaitAll().filterNotNull()
    }
    if (page.results.isNotEmpty() && posts.isEmpty() && params.boardCode == null) {
      return SearchResult.Failure(SearchError.FailedToSearchError("No indexed results could be verified"))
    }
    val next = if (params.page * 25 < page.total) PageCursor.Page(params.page + 1) else PageCursor.End
    return SearchResult.Success(params, if (posts.isEmpty()) emptyList() else listOf(SearchEntry(posts)), next, page.total)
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
      require(root.getAsJsonObject("comment").get("postCid")?.isJsonNull != false)
      FiveChanStore.remember(board.code, root.getAsJsonObject("commentUpdate").get("number").asLong, root)
    }
    FiveChanStore.remember(board.code, number, raw)
    FiveChanStore.rememberThreadForCid(cid, board.code, if (rootCid == cid) number else
      (FiveChanStore.entry(board.code, FiveChanStore.find(rootCid)!!.second)!!.getAsJsonObject("commentUpdate").get("number").asLong))
    return board.code to (if (rootCid == cid) number else FiveChanStore.find(rootCid)!!.second)
  }
}
