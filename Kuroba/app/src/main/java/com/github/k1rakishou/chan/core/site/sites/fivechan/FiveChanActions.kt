package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.github.k1rakishou.chan.core.site.SiteActions
import com.github.k1rakishou.chan.core.site.common.CommonSite
import com.github.k1rakishou.chan.core.site.http.ReplyResponse
import com.github.k1rakishou.chan.core.site.http.DeleteRequest
import com.github.k1rakishou.chan.core.site.http.DeleteResponse
import com.github.k1rakishou.model.data.descriptor.ChanDescriptor
import com.github.k1rakishou.v2.parameters.ReplyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.channelFlow
import org.json.JSONArray
import org.json.JSONObject
import com.github.k1rakishou.model.data.board.ChanBoard
import com.github.k1rakishou.model.data.descriptor.BoardDescriptor
import com.github.k1rakishou.model.data.site.SiteBoards
import com.github.k1rakishou.chan.core.site.sites.search.FiveChanSearchParams
import com.github.k1rakishou.chan.core.site.sites.search.SearchParams
import com.github.k1rakishou.chan.core.site.sites.search.SearchResult
import com.github.k1rakishou.chan.core.site.sites.search.SearchError

internal class FiveChanActions(site: CommonSite) : CommonSite.CommonActions(site) {
  override suspend fun <T : SearchParams> search(searchParams: T): SearchResult {
    val params = searchParams as? FiveChanSearchParams
      ?: return SearchResult.Failure(SearchError.NotImplemented)
    return try {
      FiveChanIndex(site.proxiedOkHttpClient.okHttpClient()).searchResults(params)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      SearchResult.Failure(SearchError.UnknownError(error))
    }
  }

  override suspend fun boards(): Flow<SiteBoards> = flow {
    val winners = try {
      FiveChanDirectories.refresh(site.proxiedOkHttpClient.okHttpClient()).also { FiveChanStore.updateDirectories(it) }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      com.github.k1rakishou.core_logger.Logger.w("FiveChan", "Directory refresh failed; using cached boards: ${error.message}")
      FiveChanStore.activeBoards
    }
    emit(SiteBoards.Result.Success(site.descriptor, winners.map { board ->
      ChanBoard.create(BoardDescriptor.create(site.name, board.code),
        "${board.code.substringBefore('~')} — ${board.address}")
    }))
  }
  override suspend fun post(replyChanDescriptor: ChanDescriptor, replyMode: ReplyMode): Flow<SiteActions.PostResult> = channelFlow {
    try {
      val board = replyChanDescriptor.boardCode()
      val community = FiveChanStore.boards[board] ?: error("Unknown 5chan board")
      val draft = site.replyManager.readReply(replyChanDescriptor) { reply ->
        require(reply.filesCount() <= 1) { "Only one 5chan attachment is supported" }
        require(reply.options.isBlank()) { "5chan options are not supported" }
        Draft(reply.comment, reply.subject, reply.postName, reply.firstFileOrNull(),
          reply.flag.ifBlank { FiveChanFlags.selected(board)?.flagKey.orEmpty() })
      }
      require(draft.comment.isNotBlank() || draft.subject.isNotBlank() || draft.file != null) { "Enter a comment or attachment" }
      val options = JSONObject().put("communityPublicKey", community.publicKey)
      FiveChanFlags.applyTo(board, draft.flag, options)
      if (community.address != community.publicKey) options.put("communityName", community.address)
      if (draft.comment.isNotBlank()) options.put("content", draft.comment)
      if (draft.name.isNotBlank()) options.put("author", JSONObject().put("displayName", draft.name))
      val thread = replyChanDescriptor as? ChanDescriptor.ThreadDescriptor
      if (thread == null) {
        require(replyChanDescriptor is ChanDescriptor.CatalogDescriptor) { "Select a 5chan board" }
        if (draft.subject.isNotBlank()) options.put("title", draft.subject)
      } else {
        require(draft.subject.isBlank()) { "5chan replies cannot have a subject" }
        val root = FiveChanStore.entry(board, thread.threadNo) ?: error("Reload the 5chan thread before replying")
        val rootCid = root.getAsJsonObject("commentUpdate").get("cid").asString
        options.put("parentCid", rootCid).put("postCid", rootCid)
        val quotes = Regex("(?<!>)>>(\\d+)").findAll(draft.comment).mapNotNull { match ->
          val number = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
          val entry = FiveChanStore.entry(board, number) ?: return@mapNotNull null
          val comment = entry.getAsJsonObject("comment") ?: return@mapNotNull null
          val cid = entry.getAsJsonObject("commentUpdate")?.get("cid")?.asString ?: return@mapNotNull null
          if (cid == rootCid || comment.get("postCid")?.asString == rootCid) cid else null
        }.distinct().toList()
        if (quotes.isNotEmpty()) options.put("quotedCids", JSONArray(quotes))
      }

      if (draft.file != null) {
        val media = FiveChanMedia.upload(site, draft.file) { percent ->
          trySend(SiteActions.PostResult.UploadingProgress(0, 1, percent))
        }
        media.keys().forEach { key -> options.put(key, media.get(key)) }
      }
      val result = FiveChanPublisher().publish(options)
      val cid = result.optString("cid").takeUnless { it.isBlank() || it == "null" }
        ?: error("5chan acknowledged the request without a CID. Check the board before retrying.")
      FiveChanStore.markOwned(cid)
      val number = result.optLong("number", 0)
      if (number <= 0) {
        FiveChanStore.rememberUnnumbered(board, cid, result.optBoolean("pendingApproval"))
        send(SiteActions.PostResult.PostComplete(ReplyResponse().apply {
          posted = true
          acceptedWithoutNumber = true
          siteDescriptor = replyChanDescriptor.siteDescriptor()
          boardCode = board
          threadNo = thread?.threadNo ?: 0L
        }))
        return@channelFlow
      }
      val entry = result.optJSONObject("entry") ?: error("5chan accepted the post. Check the board before retrying.")
      val stored = com.google.gson.JsonParser.parseString(entry.toString()).asJsonObject
      FiveChanStore.remember(board, number, stored)
      val response = ReplyResponse().apply {
        posted = true
        siteDescriptor = replyChanDescriptor.siteDescriptor()
        boardCode = board
        threadNo = thread?.threadNo ?: number
        postNo = number
        password = "5chan"
      }
      send(SiteActions.PostResult.PostComplete(response))
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      send(SiteActions.PostResult.PostError(error))
    }
  }

  override suspend fun delete(deleteRequest: DeleteRequest): SiteActions.DeleteResult {
    return try {
      require(!deleteRequest.imageOnly) { "5chan does not support image-only deletion" }
      editOwnPost(deleteRequest.post.postDescriptor, JSONObject().put("deleted", true))
      SiteActions.DeleteResult.DeleteComplete(DeleteResponse().apply { deleted = true })
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { SiteActions.DeleteResult.DeleteError(error) }
  }

  suspend fun editOwnPost(post: com.github.k1rakishou.model.data.descriptor.PostDescriptor, changes: JSONObject) {
    val board = post.boardDescriptor().boardCode
    val community = FiveChanStore.boards[board] ?: error("Unknown 5chan board")
    val entry = FiveChanStore.entry(board, post.postNo) ?: error("5chan post is not cached")
    val cid = entry.getAsJsonObject("commentUpdate").get("cid").asString
    require(FiveChanStore.isOwned(cid)) { "This device does not own the 5chan post" }
    require(FiveChanIdentity.read() != null) { "5chan signing identity is unavailable" }
    changes.put("operation", "edit").put("communityPublicKey", community.publicKey).put("commentCid", cid)
    if (community.address != community.publicKey) changes.put("communityName", community.address)
    check(FiveChanPublisher().publish(changes).optBoolean("accepted")) { "5chan edit was not accepted" }
  }

  private data class Draft(val comment: String, val subject: String, val name: String,
    val file: com.github.k1rakishou.chan.features.reply.data.ReplyFile?, val flag: String)
}
