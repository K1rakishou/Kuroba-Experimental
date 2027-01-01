package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.github.k1rakishou.chan.core.site.SiteConfiguration
import com.github.k1rakishou.chan.core.site.SiteActions
import com.github.k1rakishou.chan.core.site.SiteEndpoints
import com.github.k1rakishou.chan.core.site.SiteUrlHandler
import com.github.k1rakishou.chan.core.site.common.CommonSite
import com.github.k1rakishou.chan.core.site.common.DefaultPostParser
import com.github.k1rakishou.chan.core.site.limitations.ConstantAttachablesCount
import com.github.k1rakishou.chan.core.site.limitations.ConstantMaxTotalSizeInfo
import com.github.k1rakishou.chan.core.site.limitations.PostingLimitationConfig
import com.github.k1rakishou.chan.core.site.parser.CommentParser
import com.github.k1rakishou.chan.core.site.parser.SiteApi
import com.github.k1rakishou.model.data.board.ChanBoard
import com.github.k1rakishou.model.data.descriptor.BoardDescriptor
import com.github.k1rakishou.model.data.descriptor.ChanDescriptor
import com.github.k1rakishou.v2.parameters.ReplyMode
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class FiveChan : CommonSite("https://5chan.app/") {
  override suspend fun initialize() {
    super.initialize()
    if (commonSettings.lastUsedReplyMode.read() == ReplyMode.Unknown) {
      // PKC presents any required challenges during the publishing exchange.
      commonSettings.lastUsedReplyMode.write(ReplyMode.ReplyModeSendWithoutCaptcha)
    }
  }

  override val name = SITE_NAME
  override val globalSearchType = SiteConfiguration.GlobalSearchType.SimpleQuerySearch
  override val commentParserType = SiteConfiguration.CommentParserType.Default
  override val postingLimitationConfig = PostingLimitationConfig(
    ConstantAttachablesCount(1), ConstantMaxTotalSizeInfo(20_000_000)
  )
  override fun hasSiteFeature(siteFeature: SiteConfiguration.SiteFeature): Boolean =
    siteFeature == SiteConfiguration.SiteFeature.Posting || siteFeature == SiteConfiguration.SiteFeature.PostDeletion ||
      super.hasSiteFeature(siteFeature)
  override val endpoints: SiteEndpoints by lazy { FiveChanEndpoints() }
  override val api: SiteApi by lazy { FiveChanApi(this) }
  override val actions: SiteActions by lazy { FiveChanActions(this) }
  override val postParser by lazy {
    DefaultPostParser(kurobaSettings, archivesManager, CommentParser(kurobaSettings).addDefaultRules())
  }
  override val urlHandler: SiteUrlHandler by lazy { FiveChanUrlHandler() }

  private class FiveChanEndpoints : SiteEndpoints {
    override fun catalog(boardDescriptor: BoardDescriptor, contentType: SiteEndpoints.ContentType): HttpUrl? {
      val key = FiveChanStore.boards[boardDescriptor.boardCode]?.publicKey ?: return null
      return FiveChanNetwork.urls("ipns", key).first().toHttpUrl()
    }

    override fun fallbackUrls(url: HttpUrl): List<HttpUrl> = FiveChanNetwork.fallbacks(url)

    override fun thread(threadDescriptor: ChanDescriptor.ThreadDescriptor, contentType: SiteEndpoints.ContentType,
      archive: Boolean): HttpUrl? = catalog(threadDescriptor.boardDescriptor)

    override fun thumbnailUrl(boardDescriptor: BoardDescriptor, spoiler: Boolean, customSpoilers: Int,
      arg: Map<String, String>?): HttpUrl? = null
  }

  private inner class FiveChanUrlHandler : CommonSiteUrlHandler(this@FiveChan) {
    override fun respondsTo(url: HttpUrl): Boolean = url.host == "5chan.app"
    override fun matchesMediaHost(url: HttpUrl): Boolean = false

    override fun desktopUrl(chanDescriptor: ChanDescriptor, postNo: Long?, postSubNo: Long?): String? {
      val board = chanDescriptor.boardCode()
      if (chanDescriptor is ChanDescriptor.CatalogDescriptor) return "https://5chan.app/#/${board.substringBefore('~')}"
      val thread = chanDescriptor as? ChanDescriptor.ThreadDescriptor ?: return null
      val cid = FiveChanStore.entry(board, thread.threadNo)?.getAsJsonObject("commentUpdate")?.get("cid")?.asString
        ?: return null
      return "https://5chan.app/#/${board.substringBefore('~')}/thread/$cid"
    }

    override fun resolveChanDescriptor(site: com.github.k1rakishou.chan.core.site.Site, url: HttpUrl):
      com.github.k1rakishou.chan.core.site.ResolvedChanDescriptor? {
      return when (val route = FiveChanUrl.parse(url.toString())) {
        is FiveChanUrl.Catalog -> {
          val code = FiveChanStore.resolveDirectory(route.board) ?: return null
          com.github.k1rakishou.chan.core.site.ResolvedChanDescriptor(ChanDescriptor.CatalogDescriptor.create(name, code))
        }
        is FiveChanUrl.Thread -> {
          val (board, number) = FiveChanStore.find(route.cid) ?: return null
          if (route.board != null && route.board != board.substringBefore('~')) return null
          val rootCid = FiveChanStore.entry(board, number)?.getAsJsonObject("comment")?.get("postCid")
            ?.takeUnless { it.isJsonNull }?.asString
          val root = rootCid?.let { FiveChanStore.find(it) }
          if (rootCid != null && (root == null || root.first != board)) return null
          com.github.k1rakishou.chan.core.site.ResolvedChanDescriptor(
            ChanDescriptor.ThreadDescriptor.create(name, board, root?.second ?: number),
            number.takeIf { root != null })
        }
        null -> null
      }
    }
  }

  companion object {
    const val SITE_NAME = "5chan"
  }
}
