package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.text.TextUtils
import com.github.k1rakishou.chan.core.site.common.CommonSite
import com.github.k1rakishou.chan.core.site.parser.SiteApi
import com.github.k1rakishou.chan.core.site.parser.processor.AbstractChanReaderProcessor
import com.github.k1rakishou.chan.core.site.parser.processor.ChanReaderProcessor
import com.github.k1rakishou.common.ModularResult
import com.github.k1rakishou.model.data.bookmark.ThreadBookmarkInfoObject
import com.github.k1rakishou.model.data.bookmark.ThreadBookmarkInfoPostObject
import com.github.k1rakishou.model.data.bookmark.StickyThread
import com.github.k1rakishou.model.data.descriptor.BoardDescriptor
import com.github.k1rakishou.model.data.descriptor.ChanDescriptor
import com.github.k1rakishou.model.data.filter.FilterWatchCatalogInfoObject
import com.github.k1rakishou.model.data.filter.FilterWatchCatalogThreadInfoObject
import com.github.k1rakishou.model.data.post.ChanPostBuilder
import com.github.k1rakishou.model.data.post.ChanPostImage
import com.github.k1rakishou.model.data.post.ChanPostImageType
import com.github.k1rakishou.model.data.post.LocalPostIcon
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.InputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class FiveChanApi(private val site: CommonSite) : SiteApi() {
  private val imageCounts = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()
  override suspend fun loadCatalog(requestUrl: String, responseBodyStream: InputStream,
    chanReaderProcessor: AbstractChanReaderProcessor) {
    val board = chanReaderProcessor.chanDescriptor.boardDescriptor()
    val community = readCommunity(responseBodyStream, board)
    val posts = community.getAsJsonObject("posts") ?: return
    var page = posts.getAsJsonObject("pages")?.getAsJsonObject("active")
    var next = if (page == null) posts.getAsJsonObject("pageCids")?.get("active")?.asString else null
    val seenPages = mutableSetOf<String>()
    val seenNumbers = mutableSetOf<Long>()
    while ((page != null || next != null) && seenPages.size < 100 && seenNumbers.size < 5000) {
      if (page == null) {
        val cid = next ?: break
        if (!seenPages.add(cid)) break
        val fetched = fetchJson("https://ipfsgateway.xyz/ipfs/$cid", cid)
        if (fetched == null) {
          if (seenNumbers.isEmpty()) error("Could not load the next 5chan catalog page")
          com.github.k1rakishou.core_logger.Logger.w("FiveChan", "Could not verify a subsequent catalog page")
          break
        }
        page = fetched
      }
      for (entry in entries(page)) {
        val number = number(entry) ?: continue
        if (!seenNumbers.add(number)) continue
        FiveChanStore.remember(board.boardCode, number, entry)
        chanReaderProcessor.addPost(builder(board, entry, number, true, signedRoles(community)))
      }
      next = page.get("nextCid")?.takeUnless { it.isJsonNull }?.asString
      page = null
    }
  }

  override suspend fun loadThreadFresh(requestUrl: String, responseBodyStream: InputStream,
    chanReaderProcessor: ChanReaderProcessor) {
    val thread = chanReaderProcessor.chanDescriptor as? ChanDescriptor.ThreadDescriptor ?: error("Expected thread")
    val board = thread.boardDescriptor
    val community = readCommunity(responseBodyStream, board)
    val entry = findThread(community, thread)
    val roles = signedRoles(community)
    val key = FiveChanStore.boards.getValue(board.boardCode).publicKey
    val seen = mutableSetOf(thread.threadNo)
    val replies = mutableListOf<JsonObject>()
    val update = entry.getAsJsonObject("commentUpdate")
    val complete = collectReplies(update, key, replies, mutableSetOf(), 0)
    if (complete) {
      val rootCid = update.get("cid").asString
      val count = replies.distinctBy { number(it) }.count { reply ->
        val comment = reply.getAsJsonObject("comment")
        val replyUpdate = reply.getAsJsonObject("commentUpdate")
        comment.get("postCid")?.asString == rootCid && replyUpdate.get("removed")?.asBoolean != true &&
          replyUpdate.getAsJsonObject("edit")?.get("deleted")?.asBoolean != true &&
          FiveChanPresentation.media(comment).isNotEmpty()
      }
      imageCounts[rootCid] = (update.get("updatedAt")?.asLong ?: 0L) to count
    }
    val original = builder(board, entry, thread.threadNo, true, roles)
    chanReaderProcessor.setOp(original)
    chanReaderProcessor.addPost(original)
    for (reply in replies) {
      val n = number(reply) ?: continue
      val comment = reply.getAsJsonObject("comment") ?: continue
      if (comment.get("postCid")?.asString == entry.getAsJsonObject("commentUpdate").get("cid").asString) {
        FiveChanStore.remember(board.boardCode, n, reply)
      }
    }
    for (reply in replies.sortedBy { number(it) }) {
      val n = number(reply) ?: continue
      if (!seen.add(n)) continue
      val comment = reply.getAsJsonObject("comment") ?: continue
      if (comment.get("postCid")?.asString != entry.getAsJsonObject("commentUpdate").get("cid").asString) continue
      FiveChanStore.remember(board.boardCode, n, reply)
      chanReaderProcessor.addPost(builder(board, reply, thread.threadNo, false, roles))
    }
    chanReaderProcessor.applyChanReadOptions()
  }

  private suspend fun findThread(community: JsonObject, thread: ChanDescriptor.ThreadDescriptor): JsonObject {
    val board = thread.boardDescriptor
    val posts = community.getAsJsonObject("posts").getAsJsonObject("pages").getAsJsonObject("active")
    var entry = entries(posts).firstOrNull { number(it) == thread.threadNo }
    if (entry == null) {
      entry = FiveChanStore.entry(board.boardCode, thread.threadNo) ?: error("5chan thread is not cached")
      val cid = entry.getAsJsonObject("commentUpdate").get("cid").asString
      val timestamp = entry.getAsJsonObject("comment").get("timestamp").asLong
      val updates = community.getAsJsonObject("postUpdates") ?: error("Community has no post updates")
      val ranges = updates.entrySet().mapNotNull { (range, value) -> range.toLongOrNull()?.let { it to value.asString } }
        .filter { System.currentTimeMillis() / 1000 - it.first <= timestamp }.sortedBy { it.first }
      val key = FiveChanStore.boards.getValue(board.boardCode).publicKey
      var update: JsonObject? = null
      for ((_, folder) in ranges) {
        val candidate = fetchJson("https://ipfsgateway.xyz/ipfs/$folder/$cid/update") ?: continue
        if (FiveChanSignatures.verify(candidate, key, setOf("cid", "number", "updatedAt")) &&
          candidate.get("cid").asString == cid) {
          update = candidate
          break
        }
      }
      val fresh = update ?: error("Could not load a verified 5chan thread update")
      entry.add("commentUpdate", fresh)
    }
    return entry
  }

  suspend fun resolveExternalQuote(reference: FiveChanExternalQuote.Reference): com.github.k1rakishou.model.data.descriptor.PostDescriptor? {
    val board = FiveChanStore.boards.values.firstOrNull { it.address == reference.board }?.code
      ?: FiveChanStore.resolveDirectory(reference.board) ?: return null
    val target = reference.target ?: return null
    if (target.any { !it.isDigit() }) {
      val (resolvedBoard, thread) = FiveChanIndex(site.proxiedOkHttpClient.okHttpClient()).resolve(target)
      if (resolvedBoard != board) return null
      val number = FiveChanStore.find(target)?.second ?: thread
      return com.github.k1rakishou.model.data.descriptor.PostDescriptor.create(site.name, board, thread, number, 0)
    }
    val number = target.toLongOrNull()?.takeIf { it > 0 } ?: return null
    FiveChanStore.entry(board, number)?.let { cached ->
      val rootCid = cached.getAsJsonObject("comment")?.get("postCid")?.takeUnless { it.isJsonNull }?.asString
      val root = rootCid?.let { FiveChanStore.find(it) }
      if (rootCid == null || root?.first == board) {
        return com.github.k1rakishou.model.data.descriptor.PostDescriptor.create(site.name, board, root?.second ?: number, number, 0)
      }
    }
    val key = FiveChanStore.boards[board]?.publicKey ?: return null
    val community = fetchJson(FiveChanNetwork.urls("ipns", key).first(), maxBytes = 16_000_000) {
      FiveChanSignatures.verify(it, key, setOf("posts", "updatedAt"))
    } ?: return null
    val posts = community.getAsJsonObject("posts")
    var page = posts.getAsJsonObject("pages")?.getAsJsonObject("active")
    var next = if (page == null) posts.getAsJsonObject("pageCids")?.get("active")?.asString else null
    val seen = mutableSetOf<String>()
    while (page != null || next != null) {
      if (page == null) {
        val cid = next ?: break
        if (!seen.add(cid) || seen.size > 100) break
        page = fetchJson("https://ipfsgateway.xyz/ipfs/$cid", cid) ?: break
      }
      for (root in entries(page).sortedByDescending { number(it) }) {
        val rootNumber = number(root) ?: continue
        if (rootNumber > number) continue
        val update = root.getAsJsonObject("commentUpdate")
        if (!FiveChanSignatures.verify(update, key, setOf("cid", "number", "updatedAt"))) continue
        if (rootNumber == number) {
          FiveChanStore.remember(board, number, root)
          return com.github.k1rakishou.model.data.descriptor.PostDescriptor.create(site.name, board, number, number, 0)
        }
        val replies = mutableListOf<JsonObject>()
        collectReplies(update, key, replies, mutableSetOf(), 0)
        val reply = replies.firstOrNull { number(it) == number &&
          it.getAsJsonObject("comment")?.get("postCid")?.asString == update.get("cid").asString } ?: continue
        FiveChanStore.remember(board, rootNumber, root)
        FiveChanStore.remember(board, number, reply)
        return com.github.k1rakishou.model.data.descriptor.PostDescriptor.create(site.name, board, rootNumber, number, 0)
      }
      next = page.get("nextCid")?.takeUnless { it.isJsonNull }?.asString
      page = null
    }
    return null
  }

  private suspend fun collectReplies(update: JsonObject, key: String, result: MutableList<JsonObject>,
    seenPages: MutableSet<String>, depth: Int): Boolean {
    if (depth > 30 || result.size >= 2000) return false
    val replies = update.getAsJsonObject("replies") ?: return true
    var complete = true
    val pages = replies.getAsJsonObject("pages")
    var page = pages?.getAsJsonObject("old") ?: pages?.entrySet()?.firstOrNull()?.value?.asJsonObject
    var next = if (page == null) replies.getAsJsonObject("pageCids")?.get("old")?.asString else null
    while ((page != null || next != null) && result.size < 2000 && seenPages.size < 100) {
      if (page == null) {
        val cid = next ?: break
        if (!seenPages.add(cid)) return false
        page = fetchJson("https://ipfsgateway.xyz/ipfs/$cid", cid) ?: return false
      }
      for (entry in entries(page)) {
        val childUpdate = entry.getAsJsonObject("commentUpdate") ?: continue
        if (!FiveChanSignatures.verify(childUpdate, key, setOf("cid", "number", "updatedAt"))) {
          complete = false
          continue
        }
        result.add(entry)
        if (!collectReplies(childUpdate, key, result, seenPages, depth + 1)) complete = false
      }
      next = page.get("nextCid")?.takeUnless { it.isJsonNull }?.asString
      page = null
    }
    return complete && page == null && next == null
  }

  private suspend fun readCommunity(stream: InputStream, board: BoardDescriptor): JsonObject {
    val key = FiveChanStore.boards[board.boardCode]?.publicKey ?: error("Unknown 5chan board")
    val json = runCatching { JsonParser.parseReader(stream.bufferedReader()).asJsonObject }.getOrNull()
    fun valid(record: JsonObject): Boolean {
      val required = mutableSetOf("posts", "updatedAt")
      if (record.has("postUpdates")) required.add("postUpdates")
      return FiveChanSignatures.verify(record, key, required)
    }
    val verified = if (json != null && valid(json)) json else
      fetchJson(FiveChanNetwork.urls("ipns", key).first(), maxBytes = 16_000_000, validate = ::valid)
        ?: error("Could not verify the 5chan community from any gateway")
    FiveChanFlags.update(board.boardCode, verified)
    return verified
  }

  private suspend fun fetchJson(url: String, expectedCid: String? = null,
    maxBytes: Long = if (expectedCid != null) 16_000_000 else 262144,
    validate: (JsonObject) -> Boolean = { true }): JsonObject? = withContext(Dispatchers.IO) {
    val client = site.proxiedOkHttpClient.okHttpClient().newBuilder().callTimeout(45, TimeUnit.SECONDS).build()
    val primary = url.toHttpUrl()
    for (candidate in listOf(primary) + FiveChanNetwork.fallbacks(primary)) {
      try {
        val record = client.newCall(Request.Builder().url(candidate).build()).execute().use { response ->
          check(response.isSuccessful) { "5chan gateway returned HTTP ${response.code}" }
          val source = requireNotNull(response.body).source()
          require(!source.request(maxBytes + 1)) { "5chan record exceeds the supported size" }
          val bytes = source.readByteArray()
          if (expectedCid != null) require(FiveChanUnixFs.cid(bytes) == expectedCid) { "Invalid 5chan page CID" }
          JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
        }
        if (validate(record)) return@withContext record
      } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
      catch (_: Exception) { /* Try the next gateway with the same verification requirements. */ }
    }
    null
  }

  // CIDv0 of a single UnixFS file block, as used by PKC for page records.
  private fun entries(page: JsonObject): List<JsonObject> = page.getAsJsonArray("comments")?.mapNotNull {
    it.takeIf { element -> element.isJsonObject }?.asJsonObject
  }.orEmpty()

  private fun number(entry: JsonObject): Long? = runCatching {
    entry.getAsJsonObject("commentUpdate").get("number").asLong.takeIf { it > 0 }
  }.getOrNull()

  private fun signedRoles(community: JsonObject): JsonObject? {
    val names = community.getAsJsonObject("signature")?.getAsJsonArray("signedPropertyNames") ?: return null
    return community.getAsJsonObject("roles")?.takeIf { names.any { it.asString == "roles" } }
  }

  private fun builder(board: BoardDescriptor, entry: JsonObject, threadNo: Long, op: Boolean,
    roles: JsonObject?): ChanPostBuilder {
    val comment = entry.getAsJsonObject("comment")
    val update = entry.getAsJsonObject("commentUpdate")
    val n = number(entry) ?: error("Missing 5chan post number")
    val edit = update.getAsJsonObject("edit")
    val removed = update.get("removed")?.asBoolean == true
    val deleted = edit?.get("deleted")?.asBoolean == true
    val hidden = removed || deleted
    val text = when {
      removed -> "This post was removed."
      deleted -> "This post was deleted."
      else -> edit?.get("content")?.takeUnless { it.isJsonNull }?.asString
        ?: comment.get("content")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
    }
    val builder = ChanPostBuilder().boardDescriptor(board).id(n).opId(threadNo).op(op)
      .subject(if (hidden) null else comment.get("title")?.takeUnless { it.isJsonNull }?.asString)
      .setUnixTimestampSeconds(comment.get("timestamp")?.asLong ?: 0)
      .replies(update.get("replyCount")?.asInt ?: 0)
      .lastModified(update.get("lastReplyTimestamp")?.asLong ?: update.get("updatedAt")?.asLong ?: 0)
    if (op) {
      val cached = imageCounts[update.get("cid").asString]
      if (cached != null && cached.first == (update.get("updatedAt")?.asLong ?: 0L)) builder.threadImagesCount(cached.second)
    }
    if (!hidden) {
      builder.name(FiveChanPresentation.name(comment, update) ?: "Anonymous")
      builder.tripcode(FiveChanTripcode.verify(comment, update))
      val author = comment.get("author")?.takeIf { it.isJsonObject }?.asJsonObject
      val updatedAuthor = update.get("author")?.takeIf { it.isJsonObject }?.asJsonObject
      val badgeSource = if (author?.get("address") == null &&
        update.getAsJsonObject("signature")?.getAsJsonArray("signedPropertyNames")?.any { it.asString == "author" } == true &&
        updatedAuthor?.get("address") != null) {
        comment.deepCopy().apply { add("author", updatedAuthor) }
      } else comment
      FiveChanPresentation.badge(badgeSource, roles)?.let { builder.moderatorCapcode(it) }
    }
    if (!hidden) {
      quoteNumbers(text, board, threadNo).forEach { builder.addReplyTo(it, 0L) }
    }
    val link = if (hidden) null else comment.get("link")?.takeUnless { it.isJsonNull }?.asString?.toHttpUrlOrNull()
    val media = if (hidden) emptyList() else FiveChanPresentation.media(comment)
    val spoiler = comment.get("spoiler")?.takeUnless { it.isJsonNull }?.asBoolean ?: false
    val images = media.map { item ->
      val filename = item.url.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() } ?: "media"
      val thumbnail = item.thumbnail ?: if (item.isVideo) {
        item.url
      } else if (item.playable) {
        com.github.k1rakishou.common.AppConstants.INLINED_IMAGE_THUMBNAIL_URL
      } else item.url
      ChanPostImage(
        serverFilename = filename, filename = item.alt ?: filename.substringBeforeLast('.', filename),
        extension = item.extension, imageUrl = item.url, actualThumbnailUrl = thumbnail,
        spoilerThumbnailUrl = thumbnail, imageWidth = item.width, imageHeight = item.height, spoiler = spoiler,
        fileSize = item.size, fileHash = item.md5,
        type = when {
          item.playable -> ChanPostImageType.MOVIE
          item.extension == "gif" -> ChanPostImageType.GIF
          else -> ChanPostImageType.STATIC
        }
      )
    }
    if (images.isNotEmpty()) builder.postImages(images, builder.postDescriptor())
    var commentText = renderComment(text, board, threadNo)
    if (!hidden) {
      FiveChanPresentation.flairs(comment).forEach { flair ->
        builder.addHttpIcon(LocalPostIcon.emoji(flair.symbol, flair.label))
      }
    }
    if (link != null && link.scheme == "https" && media.none { it.url == link }) {
      val escaped = TextUtils.htmlEncode(link.toString())
      // Text link detection also enables KurobaEx's media-service handling.
      commentText += "<br>$escaped"
    }
    builder.comment(commentText)
    return builder
  }

  private val quotePattern = Regex("(?<!>)>>(\\d+)")

  private fun quoteNumbers(text: String, board: BoardDescriptor, threadNo: Long): Set<Long> {
    val root = FiveChanStore.entry(board.boardCode, threadNo)?.getAsJsonObject("commentUpdate")?.get("cid")?.asString
      ?: return emptySet()
    return quotePattern.findAll(text).mapNotNull { it.groupValues[1].toLongOrNull() }.filter { number ->
      val entry = FiveChanStore.entry(board.boardCode, number) ?: return@filter false
      val cid = entry.getAsJsonObject("commentUpdate")?.get("cid")?.asString
      cid == root || entry.getAsJsonObject("comment")?.get("postCid")?.asString == root
    }.toSet()
  }

  private fun renderComment(text: String, board: BoardDescriptor, threadNo: Long): String {
    val valid = quoteNumbers(text, board, threadNo)
    fun escape(value: String) = TextUtils.htmlEncode(value)
    val links = Regex(">>>/[A-Za-z0-9][A-Za-z0-9._-]{0,252}/(?:[A-Za-z0-9]+)?|(?<!>)>>(\\d+)")
    return text.split('\n').joinToString("<br>") { line ->
      val rendered = renderCommentLine(line, valid, board, links, ::escape)
      if (line.startsWith(">") && !line.startsWith(">>")) "<span class=\"quote\">$rendered</span>" else rendered
    }
  }

  private fun renderCommentLine(text: String, valid: Set<Long>, board: BoardDescriptor,
    links: Regex, escape: (String) -> String): String {
    fun plain(value: String): String = buildString {
      var offset = 0
      for (match in Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE).findAll(value)) {
        append(escape(value.substring(offset, match.range.first)))
        val candidate = match.value.trimEnd('.', ',', '!', '?', ')', ']', '}')
        val url = candidate.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
        if (url == null) append(escape(match.value)) else {
          append("<a href=\"").append(escape(url.toString())).append("\">").append(escape(candidate)).append("</a>")
          append(escape(match.value.substring(candidate.length)))
        }
        offset = match.range.last + 1
      }
      append(escape(value.substring(offset)))
    }
    return buildString {
      var offset = 0
      for (match in links.findAll(text)) {
        append(plain(text.substring(offset, match.range.first)))
        val reference = FiveChanExternalQuote.parseText(match.value)
        val number = match.groupValues[1].toLongOrNull()
        if (reference != null) append("<a href=\"").append(TextUtils.htmlEncode(FiveChanExternalQuote.link(reference)))
          .append("\">").append(escape(match.value)).append("</a>")
        else if (number != null && number in valid) append("<a href=\"#p$number\">&gt;&gt;$number</a>")
        else if (number != null && number > 0) {
          val address = FiveChanStore.boards[board.boardCode]?.address ?: board.boardCode.substringBefore('~')
          val url = FiveChanExternalQuote.link(FiveChanExternalQuote.Reference(address, number.toString()))
          append("<a href=\"").append(TextUtils.htmlEncode(url)).append("\">").append(escape(match.value)).append("</a>")
        } else append(escape(match.value))
        offset = match.range.last + 1
      }
      append(plain(text.substring(offset)))
    }
  }

  override suspend fun readThreadBookmarkInfoObject(threadDescriptor: ChanDescriptor.ThreadDescriptor,
    expectedCapacity: Int, requestUrl: String, responseBodyStream: InputStream): ModularResult<ThreadBookmarkInfoObject> =
    ModularResult.Try {
      val community = readCommunity(responseBodyStream, threadDescriptor.boardDescriptor)
      val entry = findThread(community, threadDescriptor)
      val text = entry.getAsJsonObject("comment").get("content")?.asString.orEmpty()
      val replies = mutableListOf<JsonObject>()
      collectReplies(entry.getAsJsonObject("commentUpdate"), FiveChanStore.boards.getValue(threadDescriptor.boardCode()).publicKey,
        replies, mutableSetOf(), 0)
      val posts = mutableListOf<ThreadBookmarkInfoPostObject>(ThreadBookmarkInfoPostObject.OriginalPost(
        threadDescriptor.threadNo, false, false, false, false, StickyThread.NotSticky, text))
      replies.mapNotNull { reply -> number(reply)?.let { it to reply } }.distinctBy { it.first }.sortedBy { it.first }
        .forEach { (number, reply) ->
          posts.add(ThreadBookmarkInfoPostObject.RegularPost(number, reply.getAsJsonObject("comment").get("content")?.asString.orEmpty()))
        }
      ThreadBookmarkInfoObject(threadDescriptor, posts)
    }

  override suspend fun readFilterWatchCatalogInfoObject(boardDescriptor: BoardDescriptor, requestUrl: String,
    responseBodyStream: InputStream): ModularResult<FilterWatchCatalogInfoObject> = ModularResult.Try {
    val community = readCommunity(responseBodyStream, boardDescriptor)
    val page = community.getAsJsonObject("posts").getAsJsonObject("pages").getAsJsonObject("active")
    val threads = entries(page).mapNotNull { entry ->
      val n = number(entry) ?: return@mapNotNull null
      val comment = entry.getAsJsonObject("comment")
      FilterWatchCatalogThreadInfoObject(ChanDescriptor.ThreadDescriptor.create(boardDescriptor, n),
        comment.get("content")?.asString.orEmpty(), comment.get("title")?.asString.orEmpty(), null)
    }
    FilterWatchCatalogInfoObject(boardDescriptor, threads)
  }
}

