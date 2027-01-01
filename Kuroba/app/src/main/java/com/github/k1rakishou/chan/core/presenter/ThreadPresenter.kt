package com.github.k1rakishou.chan.core.presenter

import android.content.Context
import android.text.TextUtils
import android.widget.Toast
import androidx.annotation.StringRes
import com.github.k1rakishou.chan.R
import com.github.k1rakishou.chan.core.concurrency.RendezvousCoroutineExecutor
import com.github.k1rakishou.chan.core.concurrency.SerializedCoroutineExecutor
import com.github.k1rakishou.chan.core.concurrency.ThrottlingCoroutineExecutorWithAccumulator
import com.github.k1rakishou.chan.core.helper.ChanLoadProgressEvent
import com.github.k1rakishou.chan.core.helper.ChanLoadProgressNotifier
import com.github.k1rakishou.chan.core.helper.ChanThreadTicker
import com.github.k1rakishou.chan.core.helper.LastViewedPostNoInfoHolder
import com.github.k1rakishou.chan.core.helper.PostHideHelper
import com.github.k1rakishou.chan.core.helper.ThumbnailLongtapOptionsHelper
import com.github.k1rakishou.chan.core.loader.LoaderBatchResult
import com.github.k1rakishou.chan.core.loader.LoaderResult.Succeeded
import com.github.k1rakishou.chan.core.manager.ArchivesManager
import com.github.k1rakishou.chan.core.manager.BoardManager
import com.github.k1rakishou.chan.core.manager.BookmarksManager
import com.github.k1rakishou.chan.core.manager.ChanFilterManager
import com.github.k1rakishou.chan.core.manager.ChanThreadManager
import com.github.k1rakishou.chan.core.manager.ChanThreadViewableInfoManager
import com.github.k1rakishou.chan.core.manager.CompositeCatalogManager
import com.github.k1rakishou.chan.core.manager.CurrentFocusedControllers
import com.github.k1rakishou.chan.core.manager.CurrentOpenedDescriptorStateManager
import com.github.k1rakishou.chan.core.manager.HistoryNavigationManager
import com.github.k1rakishou.chan.core.manager.OnDemandContentLoaderManager
import com.github.k1rakishou.chan.core.manager.PageRequestManager
import com.github.k1rakishou.chan.core.manager.PostHideManager
import com.github.k1rakishou.chan.core.manager.PostHighlightManager
import com.github.k1rakishou.chan.core.manager.RevealedSpoilerImagesManager
import com.github.k1rakishou.chan.core.manager.SavedReplyManager
import com.github.k1rakishou.chan.core.manager.SeenPostsManager
import com.github.k1rakishou.chan.core.manager.SiteManager
import com.github.k1rakishou.chan.core.site.Site
import com.github.k1rakishou.chan.core.site.SiteActions
import com.github.k1rakishou.chan.core.site.SiteConfiguration
import com.github.k1rakishou.chan.core.site.http.DeleteRequest
import com.github.k1rakishou.chan.core.site.http.report.PostReportData
import com.github.k1rakishou.chan.core.site.http.report.PostReportResult
import com.github.k1rakishou.chan.core.site.loader.ChanLoaderException
import com.github.k1rakishou.chan.core.site.loader.ThreadLoadResult
import com.github.k1rakishou.chan.core.site.loader.UnknownClientException
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChan
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChanActions
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChanApi
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChanExternalQuote
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChanStore
import com.github.k1rakishou.chan.core.site.sites.fivechan.FiveChanUi
import com.github.k1rakishou.chan.features.drawer.data.NavigationHistoryEntry
import com.github.k1rakishou.chan.features.view.media.helper.MediaViewerGoToPostHelper
import com.github.k1rakishou.chan.ui.adapter.PostAdapter.PostAdapterCallback
import com.github.k1rakishou.chan.ui.adapter.PostsFilter
import com.github.k1rakishou.chan.ui.cell.GenericPostCell
import com.github.k1rakishou.chan.ui.cell.PostCellData
import com.github.k1rakishou.chan.ui.cell.PostCellInterface.PostCellCallback
import com.github.k1rakishou.chan.ui.cell.ThreadStatusCell
import com.github.k1rakishou.chan.ui.controller.FloatingListMenuController
import com.github.k1rakishou.chan.ui.controller.KurobaProgressDialogController
import com.github.k1rakishou.chan.ui.controller.PostOmittedImagesController
import com.github.k1rakishou.chan.ui.controller.base.Controller
import com.github.k1rakishou.chan.ui.helper.AppResources
import com.github.k1rakishou.chan.ui.helper.PostLinkableClickHelper
import com.github.k1rakishou.chan.ui.helper.PostPopupHelper
import com.github.k1rakishou.chan.ui.layout.ThreadLayout
import com.github.k1rakishou.chan.ui.layout.ThreadListLayout.ThreadListLayoutPresenterCallback
import com.github.k1rakishou.chan.ui.view.floating_menu.FloatingListMenuItem
import com.github.k1rakishou.chan.ui.view.floating_menu.HeaderFloatingListMenuItem
import com.github.k1rakishou.chan.utils.AppModuleAndroidUtils
import com.github.k1rakishou.chan.utils.AppModuleAndroidUtils.getString
import com.github.k1rakishou.chan.utils.AppModuleAndroidUtils.openLink
import com.github.k1rakishou.chan.utils.AppModuleAndroidUtils.shareLink
import com.github.k1rakishou.chan.utils.AppModuleAndroidUtils.showToast
import com.github.k1rakishou.chan.utils.BackgroundUtils
import com.github.k1rakishou.common.AndroidUtils
import com.github.k1rakishou.common.bidirectionalSequence
import com.github.k1rakishou.common.errorMessageOrClassName
import com.github.k1rakishou.common.hashSetWithCap
import com.github.k1rakishou.core_logger.Logger
import com.github.k1rakishou.core_spannable.PostLinkable
import com.github.k1rakishou.core_themes.ThemeEngine
import com.github.k1rakishou.core_themes.ThemeParser
import com.github.k1rakishou.deprecated.persist_state.IndexAndTopDeprecated
import com.github.k1rakishou.model.data.board.pages.BoardPage
import com.github.k1rakishou.model.data.board.pages.BoardPages
import com.github.k1rakishou.model.data.descriptor.BoardDescriptor
import com.github.k1rakishou.model.data.descriptor.ChanDescriptor
import com.github.k1rakishou.model.data.descriptor.PostDescriptor
import com.github.k1rakishou.model.data.filter.ChanFilterMutable
import com.github.k1rakishou.model.data.filter.FilterType
import com.github.k1rakishou.model.data.options.ChanCacheOptions
import com.github.k1rakishou.model.data.options.ChanCacheUpdateOptions
import com.github.k1rakishou.model.data.options.ChanLoadOptions
import com.github.k1rakishou.model.data.options.ChanReadOptions
import com.github.k1rakishou.model.data.post.ChanOriginalPost
import com.github.k1rakishou.model.data.post.ChanPost
import com.github.k1rakishou.model.data.post.ChanPostImage
import com.github.k1rakishou.model.data.thread.ChanThread
import com.github.k1rakishou.model.repository.ChanPostRepository
import com.github.k1rakishou.model.source.cache.ChanCatalogSnapshotCache
import com.github.k1rakishou.model.util.ChanPostUtils
import com.github.k1rakishou.model.util.ChanPostUtils.getReadableFileSize
import com.github.k1rakishou.v2.KurobaSettings
import com.github.k1rakishou.v2.parameters.ReplyMode
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlin.time.measureTimedValue

class ThreadPresenter @Inject constructor(
  private val kurobaSettings: KurobaSettings,
  private val appResources: AppResources,
  private val bookmarksManagerLazy: Lazy<BookmarksManager>,
  private val pageRequestManagerLazy: Lazy<PageRequestManager>,
  private val siteManagerLazy: Lazy<SiteManager>,
  private val boardManagerLazy: Lazy<BoardManager>,
  private val savedReplyManagerLazy: Lazy<SavedReplyManager>,
  private val chanPostRepositoryLazy: Lazy<ChanPostRepository>,
  private val archivesManagerLazy: Lazy<ArchivesManager>,
  private val onDemandContentLoaderManagerLazy: Lazy<OnDemandContentLoaderManager>,
  private val seenPostsManagerLazy: Lazy<SeenPostsManager>,
  private val historyNavigationManagerLazy: Lazy<HistoryNavigationManager>,
  private val chanFilterManagerLazy: Lazy<ChanFilterManager>,
  private val lastViewedPostNoInfoHolderLazy: Lazy<LastViewedPostNoInfoHolder>,
  private val chanThreadViewableInfoManagerLazy: Lazy<ChanThreadViewableInfoManager>,
  private val postHideHelperLazy: Lazy<PostHideHelper>,
  private val postHideManagerLazy: Lazy<PostHideManager>,
  private val chanThreadManagerLazy: Lazy<ChanThreadManager>,
  private val thumbnailLongtapOptionsHelperLazy: Lazy<ThumbnailLongtapOptionsHelper>,
  private val mediaViewerGoToPostHelperLazy: Lazy<MediaViewerGoToPostHelper>,
  private val themeEngineLazy: Lazy<ThemeEngine>,
  private val chanLoadProgressNotifierLazy: Lazy<ChanLoadProgressNotifier>,
  private val postHighlightManagerLazy: Lazy<PostHighlightManager>,
  private val currentOpenedDescriptorStateManagerLazy: Lazy<CurrentOpenedDescriptorStateManager>,
  private val chanCatalogSnapshotCacheLazy: Lazy<ChanCatalogSnapshotCache>,
  private val compositeCatalogManagerLazy: Lazy<CompositeCatalogManager>,
  private val revealedSpoilerImagesManagerLazy: Lazy<RevealedSpoilerImagesManager>
) : PostAdapterCallback,
  PostCellCallback,
  ThreadStatusCell.Callback,
  ThreadListLayoutPresenterCallback,
  CoroutineScope {

  private val bookmarksManager: BookmarksManager
    get() = bookmarksManagerLazy.get()
  private val pageRequestManager: PageRequestManager
    get() = pageRequestManagerLazy.get()
  private val siteManager: SiteManager
    get() = siteManagerLazy.get()
  private val boardManager: BoardManager
    get() = boardManagerLazy.get()
  private val savedReplyManager: SavedReplyManager
    get() = savedReplyManagerLazy.get()
  private val chanPostRepository: ChanPostRepository
    get() = chanPostRepositoryLazy.get()
  private val archivesManager: ArchivesManager
    get() = archivesManagerLazy.get()
  private val onDemandContentLoaderManager: OnDemandContentLoaderManager
    get() = onDemandContentLoaderManagerLazy.get()
  private val seenPostsManager: SeenPostsManager
    get() = seenPostsManagerLazy.get()
  private val historyNavigationManager: HistoryNavigationManager
    get() = historyNavigationManagerLazy.get()
  private val chanFilterManager: ChanFilterManager
    get() = chanFilterManagerLazy.get()
  private val lastViewedPostNoInfoHolder: LastViewedPostNoInfoHolder
    get() = lastViewedPostNoInfoHolderLazy.get()
  private val chanThreadViewableInfoManager: ChanThreadViewableInfoManager
    get() = chanThreadViewableInfoManagerLazy.get()
  private val postHideHelper: PostHideHelper
    get() = postHideHelperLazy.get()
  private val postHideManager: PostHideManager
    get() = postHideManagerLazy.get()
  private val chanThreadManager: ChanThreadManager
    get() = chanThreadManagerLazy.get()
  private val thumbnailLongtapOptionsHelper: ThumbnailLongtapOptionsHelper
    get() = thumbnailLongtapOptionsHelperLazy.get()
  private val themeEngine: ThemeEngine
    get() = themeEngineLazy.get()
  private val chanLoadProgressNotifier: ChanLoadProgressNotifier
    get() = chanLoadProgressNotifierLazy.get()
  private val postHighlightManager: PostHighlightManager
    get() = postHighlightManagerLazy.get()
  private val currentOpenedDescriptorStateManager: CurrentOpenedDescriptorStateManager
    get() = currentOpenedDescriptorStateManagerLazy.get()
  private val chanCatalogSnapshotCache: ChanCatalogSnapshotCache
    get() = chanCatalogSnapshotCacheLazy.get()
  private val compositeCatalogManager: CompositeCatalogManager
    get() = compositeCatalogManagerLazy.get()
  private val mediaViewerGoToPostHelper: MediaViewerGoToPostHelper
    get() = mediaViewerGoToPostHelperLazy.get()
  private val revealedSpoilerImagesManager: RevealedSpoilerImagesManager
    get() = revealedSpoilerImagesManagerLazy.get()

  override val endOfCatalogReached: Boolean
    get() {
      val descriptor = currentChanDescriptor
        ?: return false

      if (descriptor !is ChanDescriptor.ICatalogDescriptor) {
        return false
      }

      return chanCatalogSnapshotCache.get(descriptor)?.isEndReached ?: true
    }

  val isUnlimitedCatalog: Boolean
    get() {
      val descriptor = currentChanDescriptor
        ?: return false

      if (descriptor !is ChanDescriptor.ICatalogDescriptor) {
        return false
      }

      if (descriptor is ChanDescriptor.CompositeCatalogDescriptor) {
        return false
      }

      val isUnlimitedCatalog = chanCatalogSnapshotCache.get(descriptor)?.isUnlimitedCatalog
      if (isUnlimitedCatalog != null) {
        return isUnlimitedCatalog
      }

      if (!boardManager.isReady()) {
        return false
      }

      return boardManager.byBoardDescriptor(descriptor.boardDescriptor())?.isUnlimitedCatalog ?: false
    }

  override val isUnlimitedOrCompositeCatalog: Boolean
    get() {
      val descriptor = currentChanDescriptor
        ?: return false

      if (descriptor !is ChanDescriptor.ICatalogDescriptor) {
        return false
      }

      if (descriptor is ChanDescriptor.CompositeCatalogDescriptor) {
        return true
      }

      val isUnlimitedOrCompositeCatalog = chanCatalogSnapshotCache.get(descriptor)?.isUnlimitedOrCompositeCatalog
      if (isUnlimitedOrCompositeCatalog != null) {
        return isUnlimitedOrCompositeCatalog
      }

      if (!boardManager.isReady()) {
        return false
      }

      return boardManager.byBoardDescriptor(descriptor.boardDescriptor())?.isUnlimitedCatalog ?: false
    }

  override val unlimitedOrCompositeCatalogEndReached: Boolean
    get() {
      val descriptor = currentChanDescriptor
        ?: return false

      if (descriptor !is ChanDescriptor.ICatalogDescriptor) {
        return false
      }

      return chanCatalogSnapshotCache.get(descriptor)?.isEndReached ?: false
    }

  private val chanThreadTicker by lazy {
    ChanThreadTicker(
      scope = this,
      isDevFlavor = AppModuleAndroidUtils.isDevBuild,
      archivesManager = archivesManager,
      chanThreadManager = chanThreadManager,
      action = this::onChanTickerTick
    )
  }

  private var threadPresenterCallback: ThreadPresenterCallback? = null
  private val alreadyCreatedNavElement = AtomicBoolean(false)
  private var currentNormalLoadThreadJob: Job? = null
  private var currentFullLoadThreadJob: Job? = null

  var chanThreadLoadingState = ChanThreadLoadingState.Uninitialized
    private set

  private val verboseLogs by lazy { kurobaSettings.application.verboseLogs.readBlocking() }
  private val postLinkableClickHelper by lazy {
    PostLinkableClickHelper(
      siteManager = siteManager,
      archivesManager = archivesManager
    )
  }

  private val job = SupervisorJob()

  private lateinit var postOptionsClickExecutor: RendezvousCoroutineExecutor
  private lateinit var serializedCoroutineExecutor: SerializedCoroutineExecutor
  private lateinit var postBindExecutor: SerializedCoroutineExecutor
  private lateinit var postUnbindExecutor: SerializedCoroutineExecutor
  private lateinit var afterCatalogOrThreadLoadedExecutor: SerializedCoroutineExecutor
  private lateinit var postUpdatesExecutor: ThrottlingCoroutineExecutorWithAccumulator<PostDescriptor>
  private lateinit var context: Context

  override val coroutineContext: CoroutineContext
    get() = job + Dispatchers.Main

  val isBound: Boolean
    get() {
      val currentDescriptor = chanThreadTicker.currentChanDescriptor
      if (currentDescriptor == null) {
        if (verboseLogs) {
          Logger.w(TAG, "isBound() currentChanDescriptor == null")
        }

        return false
      }

      return true
    }

  val isBoundAndCached: Boolean
    get() {
      if (!isBound) {
        return false
      }

      val currentDescriptor = chanThreadTicker.currentChanDescriptor
      if (!chanThreadManager.isCached(currentDescriptor)) {
        if (verboseLogs) {
          Logger.w(TAG, "isBound() currentChanDescriptor (${currentDescriptor}) is not cached")
        }

        return false
      }

      return true
    }

  val isPinned: Boolean
    get() {
      val threadDescriptor = chanThreadTicker.currentChanDescriptor as? ChanDescriptor.ThreadDescriptor
        ?: return false

      return bookmarksManager.contains(threadDescriptor)
    }

  override val currentChanDescriptor: ChanDescriptor?
    get() = chanThreadTicker.currentChanDescriptor
  val currentChanDescriptorFlow: StateFlow<ChanDescriptor?>
    get() = chanThreadTicker.currentChanDescriptorFlow

  init {
    launch {
      chanFilterManager.listenForFiltersChanges()
        .debounce(1000L)
        .collect { filterEvent -> onFiltersChanged(filterEvent) }
    }

    launch {
      onDemandContentLoaderManager.postUpdateFlow
        .collect { batchResult -> onPostUpdatedWithNewContent(batchResult) }
    }

    launch {
      mediaViewerGoToPostHelper.mediaViewerGoToPostEventsFlow
        .collect { postDescriptor ->
          if (postDescriptor.descriptor != currentChanDescriptor) {
            return@collect
          }

          scrollToPost(needle = postDescriptor)
          highlightPost(postDescriptor = postDescriptor, blink = true)
        }
    }
  }

  fun create(context: Context, threadPresenterCallback: ThreadPresenterCallback) {
    this.context = context
    this.threadPresenterCallback = threadPresenterCallback
  }

  fun showNoContent() {
    threadPresenterCallback?.showEmpty()
  }

  suspend fun bindChanDescriptor(chanDescriptor: ChanDescriptor) {
    BackgroundUtils.ensureMainThread()

    if (chanDescriptor.siteDescriptor().siteName == FiveChan.SITE_NAME) {
      FiveChanUi.bind(context)
    }

    if (chanDescriptor == chanThreadTicker.currentChanDescriptor) {
      return
    }

    Logger.d(TAG, "bindChanDescriptor(chanDescriptor=$chanDescriptor)")

    threadPresenterCallback?.showLoading()

    this.currentNormalLoadThreadJob?.cancel()
    this.currentNormalLoadThreadJob = null

    this.currentFullLoadThreadJob?.cancel()
    this.currentFullLoadThreadJob = null

    postOptionsClickExecutor = RendezvousCoroutineExecutor(this)
    serializedCoroutineExecutor = SerializedCoroutineExecutor(this)
    postBindExecutor = SerializedCoroutineExecutor(this, dispatcher = Dispatchers.Default)
    postUnbindExecutor = SerializedCoroutineExecutor(this, dispatcher = Dispatchers.Default)
    afterCatalogOrThreadLoadedExecutor = SerializedCoroutineExecutor(this, dispatcher = Dispatchers.Default)
    postUpdatesExecutor = ThrottlingCoroutineExecutorWithAccumulator(this)

    if (chanThreadTicker.currentChanDescriptor != null) {
      unbindChanDescriptor(false)
    }

    if (chanDescriptor is ChanDescriptor.CatalogDescriptor && kurobaSettings.application.showThreadPage.read()) {
      pageRequestManager.getBoardPages(
        boardDescriptor = chanDescriptor.boardDescriptor(),
        requestPagesIfNotCached = true
      )
    }

    chanThreadManager.bindChanDescriptor(chanDescriptor)

    when (chanDescriptor) {
      is ChanDescriptor.ICatalogDescriptor -> {
        currentOpenedDescriptorStateManager.updateCatalogDescriptor(chanDescriptor)
      }
      is ChanDescriptor.ThreadDescriptor -> {
        currentOpenedDescriptorStateManager.updateThreadDescriptor(chanDescriptor)
      }
    }

    Logger.d(TAG, "chanThreadTicker.startTicker($chanDescriptor)")
    chanThreadTicker.startTicker(chanDescriptor)
  }

  fun unbindChanDescriptor(isDestroying: Boolean) {
    BackgroundUtils.ensureMainThread()

    val currentChanDescriptor = chanThreadTicker.currentChanDescriptor
    Logger.d(TAG, "unbindChanDescriptor(isDestroying=$isDestroying) currentChanDescriptor=$currentChanDescriptor")

    alreadyCreatedNavElement.set(false)

    if (currentChanDescriptor != null) {
      onDemandContentLoaderManager.cancelAllForDescriptor(currentChanDescriptor)

      when (currentChanDescriptor) {
        is ChanDescriptor.ICatalogDescriptor -> {
          currentOpenedDescriptorStateManager.updateCatalogDescriptor(null)
          chanCatalogSnapshotCache.delete(currentChanDescriptor)
        }
        is ChanDescriptor.ThreadDescriptor -> {
          currentOpenedDescriptorStateManager.updateThreadDescriptor(null)
        }
      }

      Logger.d(TAG, "chanThreadTicker.stopTicker($currentChanDescriptor)")
      chanThreadTicker.stopTicker(resetCurrentChanDescriptor = true)

      postHighlightManager.cleanup(currentChanDescriptor)
    }

    if (isDestroying) {
      job.cancelChildren()

      if (::postOptionsClickExecutor.isInitialized) {
        postOptionsClickExecutor.stop()
      }

      if (::serializedCoroutineExecutor.isInitialized) {
        serializedCoroutineExecutor.stop()
      }

      if (::postBindExecutor.isInitialized) {
        postBindExecutor.stop()
      }

      if (::postUnbindExecutor.isInitialized) {
        postUnbindExecutor.stop()
      }

      if (::afterCatalogOrThreadLoadedExecutor.isInitialized) {
        afterCatalogOrThreadLoadedExecutor.stop()
      }

      if (::postUpdatesExecutor.isInitialized) {
        postUpdatesExecutor.cancelAll()
      }
    }

    chanThreadLoadingState = ChanThreadLoadingState.Uninitialized
  }

  private suspend fun onChanTickerTick(chanDescriptor: ChanDescriptor) {
    Logger.d(TAG, "onChanTickerTick($chanDescriptor)")

    chanPostRepository.awaitUntilInitialized()
    normalLoad()
  }

  override fun quickReloadFromMemoryCache(chanLoadOptions: ChanLoadOptions) {
    BackgroundUtils.ensureMainThread()
    Logger.d(TAG, "quickReloadFromMemoryCache()")

    val currentChanDescriptor = chanThreadTicker.currentChanDescriptor
    if (currentChanDescriptor == null) {
      Logger.d(TAG, "quickReloadFromMemoryCache() chanThreadTicker.currentChanDescriptor==null")
      return
    }

    if (isUnlimitedOrCompositeCatalog) {
      showToast(context, R.string.reload_composite_or_unlimited_catalog_manually)
      Logger.d(TAG, "quickReloadFromMemoryCache() isUnlimitedOrCompositeCatalog == true")
      return
    }

    normalLoad(
      showLoading = false,
      chanCacheUpdateOptions = ChanCacheUpdateOptions.DoNotUpdateCache,
      chanLoadOptions = chanLoadOptions
    )
  }

  fun resetTicker() {
    chanThreadTicker.resetTicker()
  }

  fun ticksCounter(): Long {
    return chanThreadTicker.ticksCounter
  }

  override fun loadCatalogPage(overridePage: Int?) {
    val descriptor = currentChanDescriptor as ChanDescriptor.ICatalogDescriptor?
      ?: return

    val catalogSnapshot = chanCatalogSnapshotCache.get(descriptor)
      ?: return

    if (!catalogSnapshot.isUnlimitedOrCompositeCatalog) {
      return
    }

    if (overridePage != null) {
      Logger.d(TAG, "loadCatalogPage() overriding catalog page: overridePage=$overridePage")
      catalogSnapshot.updateCatalogPage(overridePage)
    }

    val isEndReached = catalogSnapshot.isEndReached
    if (isEndReached) {
      Logger.d(TAG, "loadCatalogPage() isEndReached == true")
      return
    }

    val catalogPage = catalogSnapshot.catalogPage
    val nextCatalogPage = catalogSnapshot.getNextCatalogPage()

    Logger.d(TAG, "loadCatalogPage() catalogPage=${catalogPage} (overridePage=$overridePage), " +
      "nextCatalogPage=${nextCatalogPage}, isEndReached=$isEndReached")

    if (overridePage != null) {
      normalLoad(showLoading = true, deleteChanCatalogSnapshot = false)
    } else {
      normalLoad(showLoading = false)
    }
  }

  override fun getNextPage(): Int? {
    val descriptor = currentChanDescriptor as ChanDescriptor.ICatalogDescriptor?
      ?: return null

    val catalogSnapshot = chanCatalogSnapshotCache.get(descriptor)
      ?: return null

    if (!catalogSnapshot.isUnlimitedOrCompositeCatalog) {
      return null
    }

    return catalogSnapshot.getNextCatalogPage()
  }

  override fun onPostCellBound(postCell: GenericPostCell) {
    // no-op
  }

  fun isCompositeCatalogFullyLoaded(catalogDescriptor: ChanDescriptor.ICatalogDescriptor): Boolean {
    return chanCatalogSnapshotCache.get(catalogDescriptor)?.isEndReached == true
  }

  fun loadWholeCompositeCatalog() {
    BackgroundUtils.ensureMainThread()
    Logger.d(TAG, "loadWholeCompositeCatalog() start")

    if (currentFullLoadThreadJob != null) {
      Logger.d(TAG, "loadWholeCompositeCatalog() currentFullLoadThreadJob != null")
      return
    }

    if (chanThreadLoadingState == ChanThreadLoadingState.Loading) {
      Logger.d(TAG, "loadWholeCompositeCatalog() chanThreadLoadingState == Loading")
      return
    }

    val currentChanDescriptor = chanThreadTicker.currentChanDescriptor
    if (currentChanDescriptor == null) {
      Logger.d(TAG, "loadWholeCompositeCatalog() chanThreadTicker.currentChanDescriptor==null")
      return
    }

    if (currentChanDescriptor !is ChanDescriptor.CompositeCatalogDescriptor) {
      Logger.d(TAG, "loadWholeCompositeCatalog() currentChanDescriptor !is ChanDescriptor.CompositeCatalogDescriptor")
      return
    }

    if (chanCatalogSnapshotCache.get(currentChanDescriptor)?.isEndReached == true) {
      Logger.d(TAG, "loadWholeCompositeCatalog() isEndReached == true")
      showToast(context, R.string.end_post_composite_catalog_already_reached)
      return
    }

    chanThreadLoadingState = ChanThreadLoadingState.Loading

    val alreadyPresenting = threadPresenterCallback
      ?.isAlreadyPresentingController { controller -> controller is KurobaProgressDialogController } == true

    val loadingController = if (!alreadyPresenting) {
      val progressDialog = KurobaProgressDialogController(
        context = context,
        params = KurobaProgressDialogController.Params.create(
          appResources = appResources,
          intermediate = true
        )
      ).withCancellation {
        currentFullLoadThreadJob?.cancel()
        currentFullLoadThreadJob = null
      }

      threadPresenterCallback?.presentController(progressDialog, true)

      progressDialog
    } else {
      null
    }

    currentFullLoadThreadJob = launch {
      coroutineContext[Job.Key]?.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
          Logger.d(TAG, "loadWholeCompositeCatalog() canceled")
        }

        chanThreadManager.removeRequestedChanDescriptor(currentChanDescriptor)

        chanThreadLoadingState = ChanThreadLoadingState.Loaded
        currentFullLoadThreadJob = null

        loadingController?.stopPresenting()
      }

      if (!chanThreadManager.addRequestedChanDescriptor(currentChanDescriptor)) {
        if (verboseLogs) {
          Logger.d(TAG, "loadWholeCompositeCatalog() skipping $currentChanDescriptor because it was already requested")
        }

        return@launch
      }

      threadPresenterCallback?.showLoading()

      var lastThreadLoadResult: ThreadLoadResult? = null

      while (isActive) {
        ensureActive()

        val catalogSnapshot = chanCatalogSnapshotCache.get(currentChanDescriptor)
        if (catalogSnapshot == null) {
          Logger.d(TAG, "loadWholeCompositeCatalog() catalogSnapshot == null exiting")
          break
        }

        if (catalogSnapshot.isEndReached) {
          Logger.d(TAG, "loadWholeCompositeCatalog() isEndReached == true exiting")
          break
        }

        val catalogPageToLoad = catalogSnapshot.getNextCatalogPage()
        val totalCatalogPages = (currentChanDescriptor.catalogDescriptors.size - 1)

        Logger.d(TAG, "loadWholeCompositeCatalog() loading ${catalogPageToLoad}/${totalCatalogPages}...")

        val nextDescriptorToLoad = currentChanDescriptor.catalogDescriptors.getOrNull(catalogPageToLoad ?: 0)
        if (nextDescriptorToLoad == null) {
          Logger.d(TAG, "loadWholeCompositeCatalog() nextDescriptorToLoad == null exiting")
          break
        }

        val message = "Loading catalog '${nextDescriptorToLoad.userReadableString()}' " +
          "${catalogPageToLoad}/${totalCatalogPages}"
        loadingController?.updateWithText(message)

        lastThreadLoadResult = chanThreadManager.loadThreadOrCatalog(
          page = catalogPageToLoad,
          compositeCatalogDescriptor = currentChanDescriptor,
          chanDescriptor = nextDescriptorToLoad,
          chanCacheUpdateOptions = ChanCacheUpdateOptions.UpdateCache,
          chanLoadOptions = ChanLoadOptions.retainAll(),
          chanCacheOptions = ChanCacheOptions.onlyCacheInMemory(),
          chanReadOptions = ChanReadOptions.default()
        )

        when (lastThreadLoadResult) {
          is ThreadLoadResult.Loaded -> {
            Logger.d(TAG, "loadWholeCompositeCatalog() ${nextDescriptorToLoad} success")
          }
          is ThreadLoadResult.RecoveredFromError -> {
            Logger.d(TAG, "loadWholeCompositeCatalog() ${nextDescriptorToLoad} " +
              "recovered from error ${lastThreadLoadResult.exception.errorMessage}")
          }
          is ThreadLoadResult.Error -> {
            Logger.e(TAG, "loadWholeCompositeCatalog() ${nextDescriptorToLoad} error. " +
              "Reason: ${lastThreadLoadResult.exception.errorMessage}")
          }
        }

        catalogSnapshot.onCatalogLoaded(catalogPageToLoad)
        Logger.d(TAG, "loadWholeCompositeCatalog() loading ${catalogPageToLoad}/${totalCatalogPages}...done")
      }

      when (lastThreadLoadResult) {
        is ThreadLoadResult.Error -> {
          onChanLoaderError(lastThreadLoadResult.chanDescriptor, lastThreadLoadResult.exception)
        }
        is ThreadLoadResult.Loaded,
        is ThreadLoadResult.RecoveredFromError -> {
          val chanDescriptor = when (lastThreadLoadResult) {
            is ThreadLoadResult.Loaded -> lastThreadLoadResult.chanDescriptor
            is ThreadLoadResult.RecoveredFromError -> lastThreadLoadResult.chanDescriptor
          }

          val successfullyProcessedNewPosts = onChanLoaderData(
            loadedChanDescriptor = chanDescriptor,
            refreshPostPopupHelperPosts = false
          )
          if (!successfullyProcessedNewPosts) {
            val error = getPossibleChanLoadError(currentChanDescriptor)
            onChanLoaderError(chanDescriptor, error)
          } else {
            chanCatalogSnapshotCache.get(currentChanDescriptor)
              ?.onEndOfUnlimitedCatalogReached()
          }
        }
        null -> {
          chanCatalogSnapshotCache.get(currentChanDescriptor)
            ?.onEndOfUnlimitedCatalogReached()
        }
      }

      updateStatusCellFromThreadLoadResult(lastThreadLoadResult)
      Logger.d(TAG, "loadWholeCompositeCatalog() end")
    }
  }

  fun normalLoad(
    showLoading: Boolean = false,
    chanCacheUpdateOptions: ChanCacheUpdateOptions = ChanCacheUpdateOptions.UpdateCache,
    chanLoadOptions: ChanLoadOptions = ChanLoadOptions.retainAll(),
    chanCacheOptions: ChanCacheOptions = ChanCacheOptions.onlyCacheInMemory(),
    chanReadOptions: ChanReadOptions = ChanReadOptions.default(),
    deleteChanCatalogSnapshot: Boolean = showLoading,
    refreshPostPopupHelperPosts: Boolean = false
  ) {
    if (currentNormalLoadThreadJob != null) {
      Logger.d(TAG, "normalLoad() currentNormalLoadThreadJob != null")
      return
    }

    BackgroundUtils.ensureMainThread()
    Logger.d(TAG, "normalLoad() start")

    val currentChanDescriptor = chanThreadTicker.currentChanDescriptor
    if (currentChanDescriptor == null) {
      Logger.d(TAG, "normalLoad() chanThreadTicker.currentChanDescriptor==null")
      return
    }

    currentNormalLoadThreadJob = launch {
      Logger.d(TAG, "normalLoad(currentChanDescriptor=$currentChanDescriptor\nshowLoading=$showLoading\n" +
        "chanCacheUpdateOptions=$chanCacheUpdateOptions\nchanLoadOptions=$chanLoadOptions\n" +
        "chanCacheOptions=$chanCacheOptions\nchanReadOptions=$chanReadOptions)")

      chanThreadLoadingState = ChanThreadLoadingState.Loading

      if (!chanThreadManager.addRequestedChanDescriptor(currentChanDescriptor)) {
        if (verboseLogs) {
          Logger.d(TAG, "normalLoad() skipping $currentChanDescriptor because it was already requested")
        }

        return@launch
      }

      this.coroutineContext[Job.Key]?.invokeOnCompletion {
        chanThreadManager.removeRequestedChanDescriptor(currentChanDescriptor)

        chanThreadLoadingState = ChanThreadLoadingState.Loaded
        currentNormalLoadThreadJob = null
      }

      if (showLoading) {
        threadPresenterCallback?.showLoading()
        alreadyCreatedNavElement.set(false)
      }

      if (deleteChanCatalogSnapshot) {
        if (currentChanDescriptor is ChanDescriptor.ICatalogDescriptor) {
          chanCatalogSnapshotCache.delete(currentChanDescriptor)
        }
      }

      val isEndReached = if (currentChanDescriptor is ChanDescriptor.ICatalogDescriptor) {
        chanCatalogSnapshotCache.get(currentChanDescriptor)?.isEndReached ?: false
      } else {
        false
      }

      if (isEndReached && chanCacheUpdateOptions !is ChanCacheUpdateOptions.DoNotUpdateCache) {
        Logger.d(TAG, "normalLoad() isEndReached == true, chanCacheUpdateOptions=${chanCacheUpdateOptions}")
        return@launch
      }

      chanLoadProgressNotifier.sendProgressEvent(ChanLoadProgressEvent.Begin(currentChanDescriptor))

      val catalogPageToLoad = if (currentChanDescriptor is ChanDescriptor.ICatalogDescriptor) {
        if (chanCacheUpdateOptions is ChanCacheUpdateOptions.DoNotUpdateCache) {
          chanCatalogSnapshotCache.get(currentChanDescriptor)?.catalogPage
        } else {
          chanCatalogSnapshotCache.get(currentChanDescriptor)?.getNextCatalogPage()
        }
      } else {
        null
      }

      val nextDescriptorToLoad = if (currentChanDescriptor is ChanDescriptor.CompositeCatalogDescriptor) {
        currentChanDescriptor.catalogDescriptors.getOrNull(catalogPageToLoad ?: 0)
      } else {
        currentChanDescriptor
      }

      checkNotNull(nextDescriptorToLoad) { "nextDescriptorToLoad is null" }

      val threadLoadResult = chanThreadManager.loadThreadOrCatalog(
        page = catalogPageToLoad,
        compositeCatalogDescriptor = currentChanDescriptor as? ChanDescriptor.CompositeCatalogDescriptor,
        chanDescriptor = nextDescriptorToLoad,
        chanCacheUpdateOptions = chanCacheUpdateOptions,
        chanLoadOptions = chanLoadOptions,
        chanCacheOptions = chanCacheOptions,
        chanReadOptions = chanReadOptions
      )

      Logger.d(TAG, "normalLoad() threadLoadResult=$threadLoadResult (currentChanDescriptor=$currentChanDescriptor)")

      when (threadLoadResult) {
        is ThreadLoadResult.Error -> {
          onChanLoaderError(threadLoadResult.chanDescriptor, threadLoadResult.exception)
        }
        is ThreadLoadResult.Loaded,
        is ThreadLoadResult.RecoveredFromError -> {
          val chanDescriptor = when (threadLoadResult) {
            is ThreadLoadResult.Loaded -> threadLoadResult.chanDescriptor
            is ThreadLoadResult.RecoveredFromError -> threadLoadResult.chanDescriptor
          }

          val (successfullyProcessedNewPosts, time) = measureTimedValue {
            onChanLoaderData(
              loadedChanDescriptor = chanDescriptor,
              refreshPostPopupHelperPosts = refreshPostPopupHelperPosts
            )
          }

          Logger.d(TAG, "normalLoad() onChanLoaderData(${chanDescriptor}) end, took $time")

          if (!successfullyProcessedNewPosts) {
            val error = getPossibleChanLoadError(currentChanDescriptor)
            onChanLoaderError(chanDescriptor, error)
          } else if (currentChanDescriptor is ChanDescriptor.ICatalogDescriptor) {
            chanCatalogSnapshotCache.get(currentChanDescriptor)
              ?.onCatalogLoaded(catalogPageToLoad)

            // Load the rest of composite catalog right away after the first page is loaded.
            // We need to do this when loading a composite catalog with sorting order not set to BUMP.
            if (
              currentChanDescriptor is ChanDescriptor.CompositeCatalogDescriptor &&
              !PostsFilter.CatalogSortingOrder.current(kurobaSettings).isBump
            ) {
              Logger.debug(TAG) {
                "normalLoad() currentChanDescriptor is CompositeCatalogDescriptor and current " +
                  "catalog sorting order is not BUMP. Loading the whole composite catalog."
              }

              currentNormalLoadThreadJob = null
              chanThreadLoadingState = ChanThreadLoadingState.Uninitialized

              loadWholeCompositeCatalog()
              return@launch
            }
          }
        }
      }

      updateStatusCellFromThreadLoadResult(threadLoadResult)
      Logger.d(TAG, "normalLoad() end")
    }
  }

  private fun updateStatusCellFromThreadLoadResult(threadLoadResult: ThreadLoadResult?) {
    when (threadLoadResult) {
      is ThreadLoadResult.Loaded -> {
        threadPresenterCallback?.updateThreadStatusCellWithError(null)
      }
      is ThreadLoadResult.Error,
      is ThreadLoadResult.RecoveredFromError -> {
        val exception = when (threadLoadResult) {
          is ThreadLoadResult.Error -> threadLoadResult.exception
          is ThreadLoadResult.RecoveredFromError -> threadLoadResult.exception
        }

        threadPresenterCallback?.updateThreadStatusCellWithError(exception)
      }
      null -> {
        // no-op
      }
    }
  }

  private fun getPossibleChanLoadError(currentChanDescriptor: ChanDescriptor?): UnknownClientException {
    if (currentChanDescriptor is ChanDescriptor.ICatalogDescriptor) {
      val catalogPostsCount = chanThreadManager.getChanCatalog(currentChanDescriptor)?.postsCount() ?: 0
      if (catalogPostsCount <= 0) {
        return UnknownClientException("Catalog is empty")
      }

      // fallthrough
    }

    return UnknownClientException("Failed to load catalog/thread because of unknown error. See logs for more info.")
  }

  fun onForegroundChanged(foreground: Boolean) {
    if (!isBoundAndCached) {
      return
    }

    if (foreground && isWatching()) {
      Logger.d(TAG, "onForegroundChanged(descriptor=${currentChanDescriptor}) calling resetTicker()")
      chanThreadTicker.resetTicker()
    } else {
      Logger.d(TAG, "onForegroundChanged(descriptor=${currentChanDescriptor}) calling stopTicker()")
      chanThreadTicker.stopTicker(resetCurrentChanDescriptor = false)
    }
  }

  suspend fun pin(): Boolean {
    val threadDescriptor = currentChanDescriptor as? ChanDescriptor.ThreadDescriptor
      ?: return false

    if (!bookmarksManager.isReady()) {
      return false
    }

    if (bookmarksManager.contains(threadDescriptor)) {
      bookmarksManager.deleteBookmark(threadDescriptor)
      return true
    }

    if (!isBound) {
      return false
    }

    chanPostRepository.createEmptyThreadIfNotExists(threadDescriptor)
      .safeUnwrap { error ->
        Logger.e(TAG, "createEmptyThreadIfNotExists($threadDescriptor) error", error)
        return false
      }

    val op = chanThreadManager.getChanThread(threadDescriptor)?.getOriginalPost()
    if (op != null) {
      bookmarksManager.createBookmark(
        threadDescriptor,
        ChanPostUtils.getTitle(op, threadDescriptor),
        op.firstImage()?.actualThumbnailUrl
      )

      return true
    }

    bookmarksManager.createBookmark(threadDescriptor)
    return true
  }

  suspend fun setOrder(catalogSortingOrder: PostsFilter.CatalogSortingOrder, isManuallyChangedOrder: Boolean) {
    if (isBound) {
      if (isManuallyChangedOrder) {
        scrollTo(0)
      }

      showPosts()
    }
  }

  suspend fun refreshUI() {
    showPosts()
  }

  fun showAlbum() {
    val postDescriptors = threadPresenterCallback?.displayingPostDescriptors
    val position = threadPresenterCallback?.currentPosition

    if (postDescriptors == null || position == null) {
      return
    }

    val foundPostDescriptor = postDescriptors
      .bidirectionalSequence(startPosition = position.index + 1)
      .firstOrNull { postDescriptor ->
        val postImages = chanThreadManager.getPost(postDescriptor)?.postImages
          ?: return@firstOrNull false

        return@firstOrNull postImages.firstOrNull()?.imageUrl != null
      }

    val initialImageUrl = foundPostDescriptor
      ?.let { postDescriptor -> chanThreadManager.getPost(postDescriptor)?.firstImage()?.imageUrl }

    threadPresenterCallback?.showAlbum(initialImageUrl)
  }

  override fun onPostBind(postCellData: PostCellData) {
    BackgroundUtils.ensureMainThread()

    val currentDescriptor = currentChanDescriptor
      ?: return

    val catalogMode = currentDescriptor is ChanDescriptor.ICatalogDescriptor

    postBindExecutor.post {
      BackgroundUtils.ensureBackgroundThread()

      val postDescriptor = postCellData.postDescriptor
      onDemandContentLoaderManager.onPostBind(postDescriptor, catalogMode)
      seenPostsManager.onPostBind(postCellData.isViewingThread, postDescriptor)
      threadBookmarkViewPost(postCellData)
    }
  }

  override fun onPostUnbind(postCellData: PostCellData, isActuallyRecycling: Boolean) {
    BackgroundUtils.ensureMainThread()

    postUnbindExecutor.post {
      BackgroundUtils.ensureBackgroundThread()

      val postDescriptor = postCellData.postDescriptor

      postUpdatesExecutor.cancel(postCellData.postDescriptor)
      onDemandContentLoaderManager.onPostUnbind(postDescriptor, isActuallyRecycling)
      seenPostsManager.onPostUnbind(postCellData.isViewingThread, postDescriptor)
      threadBookmarkViewPost(postCellData)
    }
  }

  private fun threadBookmarkViewPost(postCellData: PostCellData) {
    if (!postCellData.chanDescriptor.isThreadDescriptor() || postCellData.isInPopup) {
      return
    }

    val threadDescriptor = postCellData.chanDescriptor.threadDescriptorOrNull()
    val postNo = postCellData.postDescriptor.postNo

    if (threadDescriptor != null && postCellData.postIndex >= 0) {
      val unseenPostsCount = chanThreadManager.getNewPostsCount(
        threadDescriptor,
        postNo
      )

      bookmarksManager.onPostViewed(threadDescriptor, postNo, unseenPostsCount)
      lastViewedPostNoInfoHolder.setLastViewedPostNo(threadDescriptor, postNo)
    }
  }

  private suspend fun onFiltersChanged(filterEvent: ChanFilterManager.FilterEvent) {
    if (filterEvent is ChanFilterManager.FilterEvent.Initialized) {
      return
    }

    chanPostRepository.awaitUntilInitialized()
    Logger.d(TAG, "onFiltersChanged($currentChanDescriptor) force reloading posts from the cache")

    val catalogDescriptor = currentOpenedDescriptorStateManager.currentCatalogDescriptor
    val threadDescriptor = currentOpenedDescriptorStateManager.currentThreadDescriptor

    if (catalogDescriptor == currentChanDescriptor || threadDescriptor == currentChanDescriptor) {
      quickReloadFromMemoryCache(chanLoadOptions = ChanLoadOptions.forceUpdateAllPosts())
    }
  }

  private fun onPostUpdatedWithNewContent(batchResult: LoaderBatchResult) {
    BackgroundUtils.ensureMainThread()

    if (threadPresenterCallback != null && needUpdatePost(batchResult) && ::postUpdatesExecutor.isInitialized) {
      postUpdatesExecutor.post(item = batchResult.postDescriptor, timeout = 200) { collectedPostDescriptors ->
        val updatedPosts = chanThreadManager.getPosts(collectedPostDescriptors)
        if (updatedPosts.isEmpty()) {
          return@post
        }

        threadPresenterCallback?.onPostsUpdated(updatedPosts)
      }
    }
  }

  private fun needUpdatePost(batchResult: LoaderBatchResult): Boolean {
    return batchResult.results.any { it is Succeeded && it.needUpdateView }
  }

  private suspend fun onChanLoaderError(chanDescriptor: ChanDescriptor, error: ChanLoaderException) {
    BackgroundUtils.ensureMainThread()

    if (error.isCoroutineCancellationError()) {
      return
    }

    when {
      error is UnknownClientException -> {
        Logger.e(TAG, "onChanLoaderError($chanDescriptor) called, error=${error.errorMessageOrClassName()}")
      }
      error.isFirewallError() -> {
        Logger.e(TAG, "onChanLoaderError($chanDescriptor) called FirewallDetectedException")
      }
      else -> {
        Logger.e(TAG, "onChanLoaderError($chanDescriptor) called", error)
      }
    }

    threadPresenterCallback?.showError(chanDescriptor, error)
  }

  private suspend fun onChanLoaderData(
    loadedChanDescriptor: ChanDescriptor,
    refreshPostPopupHelperPosts: Boolean
  ): Boolean {
    BackgroundUtils.ensureMainThread()
    Logger.d(TAG, "onChanLoaderData() called, loadedChanDescriptor=$loadedChanDescriptor")

    if (!isBound) {
      Logger.e(TAG, "onChanLoaderData() not bound!")
      return false
    }

    val localChanDescriptor = currentChanDescriptor
    if (localChanDescriptor == null) {
      Logger.e(TAG, "onChanLoaderData() currentChanDescriptor==null")
      return false
    }

    if (localChanDescriptor is ChanDescriptor.CompositeCatalogDescriptor) {
      if (!localChanDescriptor.catalogDescriptors.contains(loadedChanDescriptor)) {
        Logger.e(TAG, "onChanLoaderData() localChanDescriptor.contains(loadedChanDescriptor) == false " +
          "($localChanDescriptor, $loadedChanDescriptor)")
        return false
      }
    } else {
      if (localChanDescriptor != loadedChanDescriptor) {
        Logger.e(TAG, "onChanLoaderData() localChanDescriptor " +
          "($localChanDescriptor) != loadedChanDescriptor ($loadedChanDescriptor)")
        return false
      }
    }

    val newPostsCount = getNewPostsCount(localChanDescriptor)
    val chanThread = if (localChanDescriptor is ChanDescriptor.ThreadDescriptor) {
      chanThreadManager.getChanThread(localChanDescriptor)
    } else {
      null
    }

    if (isWatching()) {
      val shouldResetTimer = newPostsCount > 0
      chanThreadTicker.kickTicker(resetTimer = shouldResetTimer)
    }

    threadPresenterCallback?.hideError(loadedChanDescriptor)
    showPosts(refreshPostPopupHelperPosts = refreshPostPopupHelperPosts)

    if (localChanDescriptor is ChanDescriptor.ThreadDescriptor) {
      if (
        localChanDescriptor.threadNo == loadedChanDescriptor.threadNoOrNull()
        && threadPresenterCallback?.canShowSnackBar() == true
      ) {
        showThreadStatusSnackbar(chanThread, newPostsCount)
      }
    }

    handleMarkedPost()

    afterCatalogOrThreadLoadedExecutor.post {
      BackgroundUtils.ensureBackgroundThread()

      createNewOrMoveOldNavHistoryElement(
        localChanDescriptor = localChanDescriptor,
        forced = false
      )

      if (localChanDescriptor is ChanDescriptor.ThreadDescriptor) {
        updateBookmarkInfoIfNecessary(localChanDescriptor)
      }
    }

    return true
  }

  private fun showThreadStatusSnackbar(chanThread: ChanThread?, newPostsCount: Int) {
    val isNowSticky = chanThread?.getAndConsumeIsStickyForUi()
    val isNowArchived = chanThread?.getAndConsumeIsArchivedForUi()
    val isNowDeleted = chanThread?.getAndConsumeIsDeletedForUi()
    val isNowClosed = chanThread?.getAndConsumeIsClosedForUi()

    // Thread status updates are in priority
    if (isNowSticky != null || isNowArchived == true || isNowClosed == true || isNowDeleted == true) {
      threadPresenterCallback?.showThreadStatusNotification(
        show = true,
        nowSticky = isNowSticky,
        nowArchived = isNowArchived,
        nowDeleted = isNowDeleted,
        nowClosed = isNowClosed
      )

      return
    }

    val deletedPostsCount = chanThread?.getAndConsumeDeletedPostsForUi() ?: 0

    if (newPostsCount > 0 || deletedPostsCount > 0) {
      threadPresenterCallback?.showNewPostsNotification(
        show = true,
        newPostsCount = newPostsCount,
        deletedPostsCount = deletedPostsCount
      )
    }
  }

  private fun getNewPostsCount(chanDescriptor: ChanDescriptor): Int {
    if (chanDescriptor !is ChanDescriptor.ThreadDescriptor) {
      return 0
    }

    var newPostsCount = 0

    chanThreadViewableInfoManager.update(chanDescriptor) { chanThreadViewableInfo ->
      val lastLoadedPostNo = chanThreadViewableInfo.lastLoadedPostNo
      if (lastLoadedPostNo > 0) {
        newPostsCount = chanThreadManager.getNewPostsCount(chanDescriptor, lastLoadedPostNo)
      }

      chanThreadViewableInfo.lastLoadedPostNo = chanThreadManager.getLastPost(chanDescriptor)
        ?.postNo()
        ?: -1L

      if (chanThreadViewableInfo.lastViewedPostNo < 0L) {
        chanThreadViewableInfo.lastViewedPostNo = chanThreadViewableInfo.lastLoadedPostNo
      }
    }

    return newPostsCount
  }

  fun handleMarkedPost() {
    val localChanDescriptor = currentChanDescriptor
      ?: return

    chanThreadViewableInfoManager.getAndConsumeMarkedPostNo(localChanDescriptor) { markedPostNo ->
      val markedPost = chanThreadManager.findPostByPostNo(currentChanDescriptor, markedPostNo)
      if (markedPost == null) {
        Logger.e(TAG, "handleMarkedPost() Failed to find post ($currentChanDescriptor, $markedPostNo)")
        showToast(context, getString(R.string.failed_post_find_post_to_scroll_to, markedPostNo), Toast.LENGTH_LONG)
        return@getAndConsumeMarkedPostNo
      }

      BackgroundUtils.runOnMainThread(
        {
          highlightPost(markedPost.postDescriptor, blink = true)
          scrollToPost(markedPost.postDescriptor)
        },
        SCROLL_TO_POST_DELAY_MS
      )
    }
  }

  private suspend fun updateBookmarkInfoIfNecessary(localThreadDescriptor: ChanDescriptor.ThreadDescriptor) {
    val originalPost = chanThreadManager.getChanThread(localThreadDescriptor)
      ?.getOriginalPost()

    val opThumbnailUrl = originalPost?.firstImage()
      ?.actualThumbnailUrl

    val title = ChanPostUtils.getTitle(originalPost, localThreadDescriptor)

    val updatedBookmarkDescriptor = bookmarksManager.updateBookmarkNoPersist(localThreadDescriptor) { threadBookmark ->
      if (threadBookmark.title.isNullOrEmpty() && title.isNotEmpty()) {
        threadBookmark.title = title
      }

      if (threadBookmark.thumbnailUrl == null && opThumbnailUrl != null) {
        threadBookmark.thumbnailUrl = opThumbnailUrl
      }
    }

    if (updatedBookmarkDescriptor != null) {
      bookmarksManager.persistBookmarkManually(updatedBookmarkDescriptor)
    }
  }

  private suspend fun createNewOrMoveOldNavHistoryElement(
    localChanDescriptor: ChanDescriptor,
    canInsertAtTheBeginning: Boolean = true,
    forced: Boolean
  ) {
    val canCreateNavElement = historyNavigationManager.canCreateNavElement(
      bookmarksManager,
      localChanDescriptor
    )

    if (!canCreateNavElement) {
      return
    }

    if (historyNavigationManager.contains(localChanDescriptor)) {
      // Move old
      val canMoveToTop = when (currentOpenedDescriptorStateManager.currentControllersFocusState) {
        CurrentFocusedControllers.FocusState.Catalog -> localChanDescriptor is ChanDescriptor.ICatalogDescriptor
        CurrentFocusedControllers.FocusState.Thread -> localChanDescriptor is ChanDescriptor.ThreadDescriptor
        CurrentFocusedControllers.FocusState.None,
        CurrentFocusedControllers.FocusState.Both -> kurobaSettings.application.isSplitLayoutMode()
      }

      if (canMoveToTop) {
        historyNavigationManager.moveNavElementToTop(
          descriptor = localChanDescriptor,
          canMoveAtTheBeginning = canInsertAtTheBeginning
        )
      }

      return
    }

    if (!forced && !alreadyCreatedNavElement.compareAndSet(false, true)) {
      return
    }

    // Create new
    when (localChanDescriptor) {
      is ChanDescriptor.CatalogDescriptor -> {
        val site = siteManager.bySiteDescriptorAndActive(localChanDescriptor.siteDescriptor())
          ?: return
        val siteIconUrl = site.configuration.icon.url
          ?: return

        val title = String.format(Locale.ENGLISH, "%s/%s", site.name, localChanDescriptor.boardCode())

        historyNavigationManager.createNewNavElement(
          descriptor = localChanDescriptor,
          thumbnailImageUrl = siteIconUrl,
          title = title,
          canInsertAtTheBeginning = canInsertAtTheBeginning
        )
      }

      is ChanDescriptor.ThreadDescriptor -> {
        val chanOriginalPost = chanThreadManager.getChanThread(localChanDescriptor)
          ?.getOriginalPost()

        if (chanOriginalPost == null) {
          return
        }

        var opThumbnailUrl = chanThreadManager.getChanThread(localChanDescriptor)
          ?.getOriginalPost()
          ?.firstImage()
          ?.actualThumbnailUrl

        if (opThumbnailUrl == null) {
          opThumbnailUrl = siteManager.bySiteDescriptorAndActive(localChanDescriptor.siteDescriptor())
            ?.configuration
            ?.icon
            ?.url
        }

        val title = ChanPostUtils.getTitle(
          chanOriginalPost,
          localChanDescriptor
        )

        if (opThumbnailUrl != null && title.isNotEmpty()) {
          historyNavigationManager.createNewNavElement(
            descriptor = localChanDescriptor,
            thumbnailImageUrl = opThumbnailUrl,
            title = title,
            canInsertAtTheBeginning = canInsertAtTheBeginning
          )
        }
      }
      is ChanDescriptor.CompositeCatalogDescriptor -> {
        val title = compositeCatalogManager.byCompositeCatalogDescriptor(localChanDescriptor)
          ?.name
          ?: localChanDescriptor.userReadableString()

        historyNavigationManager.createNewNavElement(
          descriptor = localChanDescriptor,
          thumbnailImageUrl = NavigationHistoryEntry.COMPOSITE_ICON_URL,
          title = title,
          canInsertAtTheBeginning = canInsertAtTheBeginning
        )
      }
    }
  }

  override suspend fun onListScrolledToBottom() {
    if (!isBound) {
      return
    }

    val descriptor = currentChanDescriptor
    if (descriptor is ChanDescriptor.ThreadDescriptor) {
      if (chanThreadManager.getThreadPostsCount(descriptor) > 0) {
        val lastPostNo = chanThreadManager.getLastPost(descriptor)?.postNo()
        if (lastPostNo != null) {
          chanThreadViewableInfoManager.update(descriptor) { chanThreadViewableInfo ->
            chanThreadViewableInfo.lastViewedPostNo = lastPostNo
          }

          lastViewedPostNoInfoHolder.setLastViewedPostNo(descriptor, lastPostNo)
        }

        // Force mark all posts in this thread as seen (because sometimes the very last post
        // ends up staying unseen for some unknown reason).
        bookmarksManager.readPostsAndNotificationsForThread(descriptor, lastPostNo)
      }
    }

    threadPresenterCallback?.showNewPostsNotification(
      show = false,
      newPostsCount = -1,
      deletedPostsCount = -1
    )

    threadPresenterCallback?.showThreadStatusNotification(
      show = false,
      nowSticky = null,
      nowArchived = null,
      nowDeleted = null,
      nowClosed = null
    )

    // Update the last seen indicator
    showPosts()
    Logger.debug(TAG) { "onListScrolledToBottom()" }
  }

  fun onNewPostsViewClicked() {
    if (!isBound) {
      Logger.debug(TAG) { "onNewPostsViewClicked() isBound is false" }
      return
    }

    val chanDescriptor = currentChanDescriptor
    if (chanDescriptor == null) {
      Logger.debug(TAG) { "onNewPostsViewClicked(${chanDescriptor}) chanDescriptor is null" }
      return
    }

    chanThreadViewableInfoManager.view(chanDescriptor) { chanThreadViewableInfoView ->
      val lastLoadedPostNo = chanThreadViewableInfoView.lastLoadedPostNo

      val needle = chanThreadManager.findPostByPostNo(
        chanDescriptor = chanDescriptor,
        postNo = lastLoadedPostNo
      )?.postDescriptor

      if (needle == null) {
        Logger.debug(TAG) {
          "onNewPostsViewClicked(${chanDescriptor}) post == is null, " +
            "lastLoadedPostNo: ${lastLoadedPostNo}"
        }

        showToast(context, getString(R.string.failed_post_find_post_to_scroll_to, lastLoadedPostNo), Toast.LENGTH_LONG)
        return@view
      }

      val posts = threadPresenterCallback?.displayingPostDescriptorsInThread
      if (posts == null || posts.isEmpty()) {
        Logger.debug(TAG) { "onNewPostsViewClicked(${chanDescriptor}) posts is null or empty" }
        showToast(context, getString(R.string.failed_post_find_post_to_scroll_to, needle.postNo), Toast.LENGTH_LONG)
        return@view
      }

      val position = posts.indexOfLast { postDescriptor -> postDescriptor <= needle }
      if (position < 0) {
        Logger.debug(TAG) { "onNewPostsViewClicked(${chanDescriptor}) position < 0 (position: ${position})" }
        showToast(context, getString(R.string.failed_post_find_post_to_scroll_to, needle.postNo), Toast.LENGTH_LONG)
        return@view
      }

      threadPresenterCallback?.smoothScrollNewPosts(position)
      Logger.debug(TAG) { "onNewPostsViewClicked(${chanDescriptor}) scrolling to ${position}" }
    }
  }

  fun scrollToImage(postImage: ChanPostImage) {
    if (postImage.imageUrl == null) {
      Logger.error(TAG) { "scrollToImage() postImage.imageUrl is null" }
      return
    }

    val postDescriptors = threadPresenterCallback?.displayingPostDescriptorsInThread
    if (postDescriptors.isNullOrEmpty()) {
      Logger.error(TAG) { "scrollToImage(${postImage.imageUrl}) displayingPostDescriptorsInThread is null" }
      return
    }

    val position = postDescriptors.indexOfFirst { postDescriptor ->
      val postImages = chanThreadManager.getPost(postDescriptor)?.postImages
        ?: return@indexOfFirst false

      return@indexOfFirst postImages.any { chanPostImage -> chanPostImage == postImage }
    }

    if (position < 0) {
      Logger.error(TAG) { "scrollToImage(${postImage.imageUrl}) position < 0 (${position})" }
      showToast(context, getString(R.string.failed_post_find_image_scroll_to, postImage.imageUrl), Toast.LENGTH_LONG)
      return
    }

    scrollTo(position)
    Logger.debug(TAG) { "scrollToImage(${postImage.imageUrl}) scrolling to position: ${position}" }
  }

  fun scrollToPost(needle: PostDescriptor) {
    val displayingChanDescriptor = threadPresenterCallback?.chanDescriptor
    val matchesDisplayingDescriptor = when (displayingChanDescriptor) {
      is ChanDescriptor.ICatalogDescriptor -> {
        needle.boardDescriptor() == displayingChanDescriptor.boardDescriptor()
      }
      is ChanDescriptor.ThreadDescriptor -> {
        needle.threadDescriptor() == displayingChanDescriptor.threadDescriptorOrNull()
      }
      null -> false
    }

    if (!matchesDisplayingDescriptor) {
      Logger.d(TAG, "scrollToPost($needle) chanDescriptors do not match " +
        "(displaying: ${displayingChanDescriptor}, needle.descriptor: ${needle.descriptor})")
      return
    }

    val posts = threadPresenterCallback?.displayingPostDescriptorsInThread
    if (posts == null || posts.isEmpty()) {
      Logger.e(TAG, "scrollToPost($needle) posts are null or empty")
      return
    }

    val position = posts.indexOfLast { postDescriptor -> postDescriptor == needle }
    if (position < 0) {
      Logger.e(TAG, "scrollToPost($needle) position < 0 (${position})")
      showToast(context, getString(R.string.failed_post_find_post_to_scroll_to, needle.postNo), Toast.LENGTH_LONG)
      return
    }

    scrollTo(position)
    Logger.debug(TAG) { "scrollToImage($needle) scrolling to position: ${position}" }
  }

  fun scrollTo(displayPosition: Int) {
    Logger.debug(TAG) { "scrollTo() displayPosition: ${displayPosition}" }
    threadPresenterCallback?.scrollTo(displayPosition)
  }

  fun highlightPost(postDescriptor: PostDescriptor?, blink: Boolean) {
    Logger.debug(TAG) { "highlightPost() postDescriptor: ${postDescriptor}, blink: ${blink}" }
    threadPresenterCallback?.highlightPost(postDescriptor, blink)
  }

  fun highlightPostWithImage(needle: ChanPostImage) {
    val postDescriptors = threadPresenterCallback?.displayingPostDescriptorsInThread
    if (postDescriptors == null || postDescriptors.isEmpty()) {
      Logger.debug(TAG) { "highlightPostWithImage(${needle.imageUrl}) postDescriptors is null or empty" }
      return
    }

    val postDescriptorToScrollTo = postDescriptors.lastOrNull { postDescriptor ->
      val post = chanThreadManager.getPost(postDescriptor)
      if (post == null) {
        return@lastOrNull false
      }

      return@lastOrNull post.postImages.any { chanPostImage -> chanPostImage.equalUrl(needle) }
    }

    if (postDescriptorToScrollTo == null) {
      Logger.debug(TAG) { "highlightPostWithImage(${needle.imageUrl}) postDescriptorToScrollTo is null" }
      showToast(context, getString(R.string.failed_post_find_image_scroll_to, needle.imageUrl), Toast.LENGTH_LONG)
      return
    }

    Logger.debug(TAG) { "highlightPostWithImage(${needle.imageUrl}) scrolling to ${postDescriptorToScrollTo}" }

    scrollToPost(postDescriptorToScrollTo)
    highlightPost(postDescriptorToScrollTo, blink = true)
  }

  override fun onPostClicked(postDescriptor: PostDescriptor) {
    if (!isBound || currentChanDescriptor is ChanDescriptor.ThreadDescriptor) {
      return
    }

    val topRepliesData = threadPresenterCallback?.getTopPostRepliesDataOrNull()
    val postViewMode = topRepliesData?.postViewMode

    if (topRepliesData != null && postViewMode?.consumePostClicks() == true) {
      return
    }

    serializedCoroutineExecutor.post {
      val newThreadDescriptor = postDescriptor.descriptor.threadDescriptorOrNull()
      if (newThreadDescriptor == null) {
        error("Failed to convert post internal descriptor to thread descriptor: descriptor=${postDescriptor.descriptor}")
      }

      highlightPost(postDescriptor, blink = false)
      threadPresenterCallback?.showThread(newThreadDescriptor)
    }
  }

  override fun onGoToPostButtonClicked(post: ChanPost, postViewMode: PostCellData.PostViewMode) {
    if (!isBound) {
      return
    }

    serializedCoroutineExecutor.post {
      val isExternalThread = currentChanDescriptor != post.postDescriptor.descriptor
      if (isExternalThread) {
        // Only scroll to post if the user clicked a non OP post. If the clicked post was OP then
        // use the last viewed post position.
        val scrollToPost = !post.isOP()

        threadPresenterCallback?.openExternalThread(
          postDescriptor = post.postDescriptor,
          scrollToPost = scrollToPost
        )

        return@post
      }

      threadPresenterCallback?.postClicked(post.postDescriptor)
    }
  }

  override fun onGoToPostButtonLongClicked(post: ChanPost, postViewMode: PostCellData.PostViewMode) {
    threadPresenterCallback?.hidePostsPopup()

    scrollToPost(post.postDescriptor)
    highlightPost(
      postDescriptor = post.postDescriptor,
      blink = true
    )
  }

  override fun onThumbnailClicked(
    postCellData: PostCellData,
    postImage: ChanPostImage
  ) {
    if (!isBound) {
      return
    }

    onThumbnailClickedInternal(postCellData, postImage)
  }

  override fun onThumbnailOmittedFilesClicked(postCellData: PostCellData, postImage: ChanPostImage) {
    if (!isBound) {
      return
    }

    val postOmittedImagesController = PostOmittedImagesController(
      postImages = postCellData.postImages,
      onImageClicked = { clickedPostImage -> onThumbnailClickedInternal(postCellData, clickedPostImage) },
      onImageLongClicked = { clickedPostImage -> onThumbnailLongClicked(postCellData.chanDescriptor, clickedPostImage) },
      context = context
    )

    threadPresenterCallback?.presentController(postOmittedImagesController, animate = true)
  }

  private fun onThumbnailClickedInternal(postCellData: PostCellData, postImage: ChanPostImage) {
    if (!isBound) {
      return
    }

    launch {
      val isSpoilerRevealed = revealedSpoilerImagesManager.isImageSpoilerImageRevealed(postImage)

      val initialImageUrl = postImage.imageUrl?.toString()
        ?: return@launch
      val transitionThumbnailUrl = postImage.getThumbnailUrl(
        kurobaSettings = kurobaSettings,
        isSpoilerRevealed = isSpoilerRevealed
      )?.toString()
        ?: return@launch

      threadPresenterCallback?.showImages(
        chanDescriptor = postCellData.chanDescriptor,
        initialImageUrl = initialImageUrl,
        transitionThumbnailUrl = transitionThumbnailUrl
      )
    }
  }

  override fun onThumbnailLongClicked(chanDescriptor: ChanDescriptor, postImage: ChanPostImage) {
    if (!isBound) {
      return
    }

    thumbnailLongtapOptionsHelper.onThumbnailLongTapped(
      context = context,
      chanDescriptor = chanDescriptor,
      isCurrentlyInAlbum = false,
      postImage = postImage,
      presentControllerFunc = { controller ->
        threadPresenterCallback?.presentController(controller, true)
      },
      showFiltersControllerFunc = { chanFilterMutable ->
        threadPresenterCallback?.openFiltersController(chanFilterMutable)
      },
      openThreadFunc = { },
      goToPostFunc = { },
      selectFunc = { },
      downloadMediaFileFunc = null
    )

  }

  override fun onPopulatePostOptions(post: ChanPost, menu: MutableList<FloatingListMenuItem>, inPopup: Boolean) {
    if (!isBound) {
      return
    }

    val chanDescriptor = currentChanDescriptor
      ?: return

    val site = siteManager.bySiteDescriptorAndActive(post.postDescriptor.siteDescriptor())

    if (chanDescriptor is ChanDescriptor.ICatalogDescriptor) {
      val threadDescriptor = post.postDescriptor.threadDescriptor()

      if (!bookmarksManager.contains(threadDescriptor)) {
        menu.add(createMenuItem(POST_OPTION_BOOKMARK, R.string.action_pin))
      }

      if (historyNavigationManager.canCreateNavElement(bookmarksManager, threadDescriptor)) {
        val alreadyContains = runBlocking { historyNavigationManager.contains(threadDescriptor) }
        if (!alreadyContains) {
          menu.add(createMenuItem(POST_OPTION_ADD_TO_NAV_HISTORY, R.string.post_add_to_nav_history))
        }
      }
    } else {
      menu.add(createMenuItem(POST_OPTION_QUOTE, R.string.post_quote))
      menu.add(createMenuItem(POST_OPTION_QUOTE_TEXT, R.string.post_quote_text))
    }

    if (site?.hasSiteFeature(SiteConfiguration.SiteFeature.PostReporting) == true) {
      menu.add(createMenuItem(POST_OPTION_REPORT, R.string.post_report))
    }
    if (site is FiveChan) {
      menu.add(createMenuItem(POST_OPTION_REPORT_FIVECHAN, R.string.fivechan_share_post_report))
    }

    if (!inPopup && (chanDescriptor.isCatalogDescriptor() || (chanDescriptor.isThreadDescriptor() && !post.postDescriptor.isOP()))) {
      menu.add(createMenuItem(POST_OPTION_HIDE, R.string.post_hide))
      menu.add(createMenuItem(POST_OPTION_REMOVE, R.string.post_remove))
    }

    if (chanDescriptor.isThreadDescriptor()) {
      if (!TextUtils.isEmpty(post.tripcode)) {
        menu.add(createMenuItem(POST_OPTION_FILTER_TRIPCODE, R.string.post_filter_tripcode))
      }

      if (!TextUtils.isEmpty(post.name)) {
        menu.add(createMenuItem(POST_OPTION_FILTER_NAME, R.string.post_filter_name))
      }

      if (!TextUtils.isEmpty(post.posterId)) {
        menu.add(createMenuItem(POST_OPTION_FILTER_POSTER_ID, R.string.post_filter_poster_id))
      }
    }

    val siteDescriptor = post.postDescriptor.boardDescriptor().siteDescriptor
    val containsSite = siteManager.bySiteDescriptorAndActive(siteDescriptor) != null

    if (site?.hasSiteFeature(SiteConfiguration.SiteFeature.PostDeletion) == true) {
      val fiveChanOwn = site is FiveChan &&
        FiveChanStore.owns(post.postDescriptor)
      if (containsSite && fiveChanOwn) {
        menu.add(createMenuItem(POST_OPTION_EDIT_FIVECHAN, R.string.post_edit_fivechan))
        menu.add(createMenuItem(POST_OPTION_DELETE, R.string.post_delete))
      } else if (containsSite && !post.isOP() && site !is FiveChan) {
        val savedReply = savedReplyManager.getSavedReply(post.postDescriptor)
        if (savedReply?.password != null) {
          menu.add(createMenuItem(POST_OPTION_DELETE, R.string.post_delete))
        }
      }
    }

    if (post.postComment.linkables.isNotEmpty()) {
      menu.add(createMenuItem(POST_OPTION_LINKS, R.string.post_show_links))
    }

    menu.add(createMenuItem(POST_OPTION_OPEN_BROWSER, R.string.action_open_browser))

    if (archivesManager.supports(post.postDescriptor.boardDescriptor())) {
      menu.add(createMenuItem(POST_OPTION_OPEN_IN_ARCHIVE, R.string.action_open_in_archive))
      menu.add(createMenuItem(POST_OPTION_PREVIEW_IN_ARCHIVE, R.string.action_preview_thread_in_archive))
    }

    menu.add(createMenuItem(POST_OPTION_SHARE, R.string.post_share))
    menu.add(createMenuItem(POST_OPTION_COPY_TEXT, R.string.post_copy_text))
    menu.add(createMenuItem(POST_OPTION_INFO, R.string.post_info))

    if (containsSite && chanDescriptor.isThreadDescriptor()) {
      val isSaved = savedReplyManager.isSaved(post.postDescriptor)
      val stringId = if (isSaved) {
        R.string.unmark_as_my_post
      } else {
        R.string.mark_as_my_post
      }

      menu.add(createMenuItem(POST_OPTION_SAVE, stringId))
    }

    val themeJsonSpannables = post.postComment.getThemeJsonSpannables()
    if (themeJsonSpannables.isNotEmpty()) {
      val innerItems = themeJsonSpannables.mapIndexed { index, themeJsonSpannable ->
        return@mapIndexed FloatingListMenuItem(
          POST_OPTION_APPLY_THEME_IDX + index,
          getString(R.string.apply_theme, themeJsonSpannable.themeName),
          themeJsonSpannable.themeName
        )
      }

      menu.add(
        FloatingListMenuItem(
          key = POST_OPTION_APPLY_THEME,
          name = getString(R.string.apply_themes),
          value = null,
          more = innerItems.toMutableList()
        )
      )
    }
  }

  private fun createMenuItem(
    menuItemId: Int,
    @StringRes stringId: Int,
    value: Any? = null
  ): FloatingListMenuItem {
    return FloatingListMenuItem(
      menuItemId,
      context.getString(stringId),
      value
    )
  }

  override fun onPostOptionClicked(post: ChanPost, item: FloatingListMenuItem, inPopup: Boolean) {
    postOptionsClickExecutor.post {
      val index = item.key as Int

      if (index in POST_OPTION_APPLY_THEME_IDX until POST_OPTION_APPLY_THEME_IDX_MAX) {
        applyThemeFromPostComment(index - POST_OPTION_APPLY_THEME_IDX, post, item)
        return@post
      }

      when (index) {
        POST_OPTION_QUOTE -> {
          threadPresenterCallback?.quote(post, false)
        }
        POST_OPTION_QUOTE_TEXT -> {
          threadPresenterCallback?.quote(post, true)
        }
        POST_OPTION_INFO -> showPostInfo(post)
        POST_OPTION_LINKS -> {
          if (post.postComment.linkables.isNotEmpty()) {
            threadPresenterCallback?.showPostLinkables(post, inPopup)
          }
        }
        POST_OPTION_COPY_TEXT -> threadPresenterCallback?.clipboardPost(post)
        POST_OPTION_REPORT -> {
          if (inPopup) {
            threadPresenterCallback?.hidePostsPopup()
          }
          threadPresenterCallback?.openReportView(post)
        }
        POST_OPTION_ADD_TO_NAV_HISTORY -> {
          val descriptor = post.postDescriptor.descriptor

          if (historyNavigationManager.contains(descriptor)) {
            historyNavigationManager.moveNavElementToTop(
              descriptor = descriptor,
              canMoveAtTheBeginning = false
            )
          } else {
            createNewOrMoveOldNavHistoryElement(
              localChanDescriptor = post.postDescriptor.descriptor,
              canInsertAtTheBeginning = false,
              forced = true
            )
          }
        }
        POST_OPTION_FILTER_TRIPCODE -> {
          val tripcode = post.tripcode
            ?: return@post

          threadPresenterCallback?.filterPostTripcode(tripcode)
        }
        POST_OPTION_FILTER_NAME -> {
          val posterName = post.name
            ?: return@post

          threadPresenterCallback?.filterPostName(posterName)
        }
        POST_OPTION_FILTER_POSTER_ID -> {
          val posterId = post.posterId
            ?: return@post

          threadPresenterCallback?.filterPosterId(posterId)
        }
        POST_OPTION_DELETE -> requestDeletePost(post)
        POST_OPTION_EDIT_FIVECHAN -> editFiveChanPost(post)
        POST_OPTION_REPORT_FIVECHAN -> FiveChanUi.sharePostReport(post.postDescriptor)
        POST_OPTION_SAVE -> saveUnsavePost(post)
        POST_OPTION_BOOKMARK -> {
          if (post !is ChanOriginalPost) {
            return@post
          }

          val threadDescriptor = post.postDescriptor.threadDescriptor()

          chanPostRepository.createEmptyThreadIfNotExists(threadDescriptor)
            .safeUnwrap { error ->
              Logger.e(TAG, "createEmptyThreadIfNotExists($threadDescriptor) error", error)
              return@post
            }

          bookmarksManager.createBookmark(
            threadDescriptor,
            ChanPostUtils.getTitle(post, currentChanDescriptor),
            post.firstImage()?.actualThumbnailUrl
          )
        }
        POST_OPTION_OPEN_BROWSER -> if (isBound) {
          val site = siteManager.bySiteDescriptorAndActive(post.postDescriptor.siteDescriptor())
            ?: return@post

          val url = site.urlHandler.desktopUrl(post.postDescriptor.descriptor, post.postNo(), post.postSubNo())
          openLink(url)
        }
        POST_OPTION_OPEN_IN_ARCHIVE -> {
          if (isBound) {
            threadPresenterCallback?.showAvailableArchivesList(post.postDescriptor, preview = false)
          }
        }
        POST_OPTION_PREVIEW_IN_ARCHIVE -> {
          if (isBound) {
            threadPresenterCallback?.showAvailableArchivesList(post.postDescriptor, preview = true)
          }
        }
        POST_OPTION_SHARE -> if (isBound) {
          val site = siteManager.bySiteDescriptorAndActive(post.postDescriptor.siteDescriptor())
            ?: return@post

          val url = site.urlHandler.desktopUrl(post.postDescriptor.descriptor, post.postNo(), post.postSubNo())
          shareLink(url)
        }
        POST_OPTION_REMOVE,
        POST_OPTION_HIDE -> {
          val hide = index == POST_OPTION_HIDE
          val chanDescriptor = currentChanDescriptor
            ?: return@post

          if (chanDescriptor.isCatalogDescriptor()) {
            threadPresenterCallback?.hideThread(post, hide)
            return@post
          }

          chanDescriptor as ChanDescriptor.ThreadDescriptor

          threadPresenterCallback?.showHideOrRemoveWholeChainDialog(
            hide = hide,
            hasReplies = post.repliesFromCount > 0,
            post = post
          )
        }
      }
    }
  }

  private fun applyThemeFromPostComment(index: Int, post: ChanPost, item: FloatingListMenuItem) {
    val themeName = item.value as? String
      ?: return

    val themeJsonSpannable = post.postComment.getThemeJsonSpannables().getOrNull(index)
      ?: return

    val themeJson = post.postComment.getThemeJsonByThemeName(themeName)
      ?: return

    launch {
      when (themeEngine.tryParseAndApplyTheme(themeJson, themeJsonSpannable.isLightTheme.not())) {
        is ThemeParser.ThemeParseResult.AttemptToImportWrongTheme,
        is ThemeParser.ThemeParseResult.BadName,
        is ThemeParser.ThemeParseResult.Error,
        is ThemeParser.ThemeParseResult.FailedToParseSomeFields -> {
          showToast(context, "Failed to apply theme '${themeName}'")
          return@launch
        }
        is ThemeParser.ThemeParseResult.Success -> {
          showToast(context, "Done")
        }
      }
    }
  }

  override fun onPostLinkableClicked(post: ChanPost, linkable: PostLinkable, inPopup: Boolean) {
    serializedCoroutineExecutor.post {
      if (!isBound || currentChanDescriptor == null) {
        return@post
      }

      val currentDescriptor = currentChanDescriptor
        ?: return@post

      val currentThreadDescriptor = post.postDescriptor.descriptor as? ChanDescriptor.ThreadDescriptor
        ?: return@post

      val isExternalThread = post.postDescriptor.descriptor != currentDescriptor

      postLinkableClickHelper.onPostLinkableClicked(
        context = context,
        post = post,
        currentChanDescriptor = currentDescriptor,
        linkable = linkable,
        onQuoteClicked = { postDescriptor ->
          val chanPost = chanThreadManager.findPostByPostDescriptor(postDescriptor)
          if (chanPost == null) {
            return@onPostLinkableClicked
          }

          if (postHideManager.hiddenOrRemoved(chanPost.postDescriptor)) {
            return@onPostLinkableClicked
          }

          val postViewMode = if (isExternalThread) {
            PostCellData.PostViewMode.ExternalPostsPopup
          } else {
            PostCellData.PostViewMode.RepliesPopup
          }

          threadPresenterCallback?.showPostsPopup(
            currentThreadDescriptor,
            postViewMode,
            post.postDescriptor,
            listOf(chanPost)
          )
        },
        onQuoteToHiddenOrRemovedPostClicked = { postDescriptor ->
          val chanPost = chanThreadManager.findPostByPostDescriptor(postDescriptor)
          if (chanPost == null) {
            return@onPostLinkableClicked
          }

          threadPresenterCallback?.unhideOrUnremovePost(chanPost)
        },
        onLinkClicked = { link ->
          val reference = if (currentDescriptor.siteDescriptor().siteName ==
            FiveChan.SITE_NAME)
            FiveChanExternalQuote.parseLink(link) else null
          if (reference == null) {
            threadPresenterCallback?.openLink(link)
          } else {
            val site = siteManager.bySiteDescriptorAndActive(currentDescriptor.siteDescriptor())
              as? FiveChan
            if (site != null) launch {
              try {
                val target = if (reference.target == null) {
                  val board = FiveChanStore.resolveDirectory(reference.board)
                    ?: error("5chan board not found")
                  threadPresenterCallback?.showCatalog(
                    ChanDescriptor.CatalogDescriptor.create(site.name, board), true)
                  return@launch
                } else {
                  kotlinx.coroutines.withTimeout(90_000) {
                    (site.api as FiveChanApi)
                      .resolveExternalQuote(reference)
                  } ?: error("5chan post could not be found")
                }
                if (currentChanDescriptor == currentDescriptor) threadPresenterCallback?.showPostInExternalThread(target)
              } catch (cancelled: kotlinx.coroutines.CancellationException) {
                if (cancelled !is kotlinx.coroutines.TimeoutCancellationException) throw cancelled
                android.widget.Toast.makeText(context, "5chan quote lookup timed out", android.widget.Toast.LENGTH_LONG).show()
              } catch (e: Exception) {
                android.widget.Toast.makeText(context, e.message ?: "5chan quote unavailable", android.widget.Toast.LENGTH_LONG).show()
              }
            }
          }
        },
        onCrossThreadLinkClicked = { postDescriptor ->
          threadPresenterCallback?.showPostInExternalThread(postDescriptor)
        },
        onBoardLinkClicked = { catalogDescriptor ->
          threadPresenterCallback?.showCatalog(catalogDescriptor, true)
        },
        onSearchLinkClicked = { catalogDescriptor, query ->
          threadPresenterCallback?.setCatalogWithSearchQuery(catalogDescriptor, query, true)
        },
        onDeadQuoteClicked = { postDescriptor, preview ->
          threadPresenterCallback?.showAvailableArchivesList(
            postDescriptor = postDescriptor,
            preview = preview
          )
        },
        onArchiveQuoteClicked = { postDescriptor ->
          threadPresenterCallback?.showPostInExternalThread(postDescriptor)
        }
      )
    }
  }

  override fun onPostLinkableLongClicked(post: ChanPost, linkable: PostLinkable, inPopup: Boolean) {
    serializedCoroutineExecutor.post {
      if (!isBound || currentChanDescriptor == null) {
        return@post
      }

      Logger.d(TAG, "onPostLinkableLongClicked, postDescriptor: ${post.postDescriptor}, linkable: '${linkable}'")

      val site = siteManager.bySiteDescriptorAndActive(post.postDescriptor.siteDescriptor())
        ?: return@post

      val floatingListMenuItems = mutableListOf<FloatingListMenuItem>()
      val postChanDescriptor = post.postDescriptor.descriptor

      floatingListMenuItems += HeaderFloatingListMenuItem(
        POST_LINKABLE_LONG_CLICK_MENU_HEADER,
        linkable.key.toString()
      )

      when (linkable.type) {
        PostLinkable.Type.SPOILER -> {
          // This shouldn't happen but just in case.
          return@post
        }
        PostLinkable.Type.DEAD,
        PostLinkable.Type.QUOTE_TO_HIDDEN_OR_REMOVED_POST,
        PostLinkable.Type.QUOTE -> {
          floatingListMenuItems += createMenuItem(
            menuItemId = COPY_LINK_TEXT,
            stringId = R.string.action_copy_link_text,
            value = linkable.key
          )

          when (val postLinkableValue = linkable.linkableValue) {
            is PostLinkable.Value.PostIdValue -> {
              val postId = postLinkableValue.extractPostIdOrNull()
              if (postId != null) {
                val postNo = postId.postNo
                val postSubNo = postId.postSubNo

                val desktopUrl = site.urlHandler.desktopUrl(postChanDescriptor, postNo, postSubNo)
                floatingListMenuItems += createMenuItem(
                  menuItemId = COPY_LINK_VALUE,
                  stringId = R.string.action_copy_link_value,
                  value = desktopUrl
                )
              }
            }
            is PostLinkable.Value.ThreadOrPostLink -> {
              if (postLinkableValue.threadId <= 0 || postLinkableValue.postId <= 0) {
                return@post
              }

              val postDescriptor = PostDescriptor.create(
                siteName = site.name,
                boardCode = postLinkableValue.board,
                threadNo = postLinkableValue.threadId,
                postNo = postLinkableValue.postId,
                postSubNo = postLinkableValue.postSubId
              )

              val desktopUrl = site.urlHandler.desktopUrl(
                chanDescriptor = postDescriptor.descriptor,
                postNo = postDescriptor.postNo,
                postSubNo = postDescriptor.postSubNo,
              )

              floatingListMenuItems += createMenuItem(
                menuItemId = COPY_LINK_VALUE,
                stringId = R.string.action_copy_link_value,
                value = desktopUrl
              )
            }
            else -> {
              // no-nop
            }
          }
        }
        PostLinkable.Type.LINK -> {
          val link = (linkable.linkableValue as? PostLinkable.Value.StringValue)?.value
          if (link == null) {
            Logger.e(TAG, "PostLinkable is not valid: linkableValue is not StringValue, linkableValue=${linkable.linkableValue}")
            return@post
          }

          floatingListMenuItems += createMenuItem(
            menuItemId = COPY_LINK_VALUE,
            stringId = R.string.action_copy_link_value,
            value = link
          )
        }
        PostLinkable.Type.THREAD -> {
          val threadLink = linkable.linkableValue as? PostLinkable.Value.ThreadOrPostLink
          if (threadLink != null) {
            if (!threadLink.isValid()) {
              Logger.e(TAG, "PostLinkable is not valid: threadLink = ${threadLink}")
              return@post
            }

            val linkPostDescriptor = PostDescriptor.create(
              siteName = site.name,
              boardCode = threadLink.board,
              threadNo = threadLink.threadId,
              postNo = threadLink.postId,
              postSubNo = threadLink.postSubId
            )

            val desktopUrl = site.urlHandler.desktopUrl(
              chanDescriptor = linkPostDescriptor.descriptor,
              postNo = linkPostDescriptor.postNo,
              postSubNo = linkPostDescriptor.postSubNo,
            )

            floatingListMenuItems += createMenuItem(
              menuItemId = COPY_LINK_VALUE,
              stringId = R.string.action_copy_link_value,
              value = desktopUrl
            )
          }
        }
        PostLinkable.Type.BOARD -> {
          val link = (linkable.linkableValue as? PostLinkable.Value.StringValue)?.value
          if (link != null) {
            val catalogDescriptor = ChanDescriptor.CatalogDescriptor.create(
              BoardDescriptor.create(site.name, link.toString())
            )

            val desktopUrl = site.urlHandler.desktopUrl(catalogDescriptor, null, null)

            floatingListMenuItems += createMenuItem(
              menuItemId = COPY_LINK_VALUE,
              stringId = R.string.action_copy_link_value,
              value = desktopUrl
            )
          }

        }
        PostLinkable.Type.SEARCH -> {
          val searchLink = linkable.linkableValue as? PostLinkable.Value.SearchLink
          if (searchLink == null) {
            Logger.e(TAG, "PostLinkable is not valid: searchLink is null")
            return@post
          }

          val catalogDescriptor = ChanDescriptor.CatalogDescriptor.create(
            BoardDescriptor.create(site.name, searchLink.board)
          )

          val desktopUrl = site.urlHandler.desktopUrl(catalogDescriptor, null, null)

          floatingListMenuItems += createMenuItem(
            menuItemId = COPY_LINK_VALUE,
            stringId = R.string.action_copy_link_value,
            value = desktopUrl
          )
        }
        PostLinkable.Type.ARCHIVE -> {
          val archiveThreadLink = (linkable.linkableValue as? PostLinkable.Value.ArchiveThreadLink)
          if (archiveThreadLink != null) {
            if (!archiveThreadLink.isValid()) {
              Logger.e(TAG, "PostLinkable is not valid: archiveThreadLink = ${archiveThreadLink}")
              return@post
            }

            val archiveDescriptor = archivesManager.getArchiveDescriptorByArchiveType(
              archiveThreadLink.archiveType
            )

            if (archiveDescriptor != null) {
              val archivePostDescriptor = PostDescriptor.create(
                siteName = archiveDescriptor.siteDescriptor.siteName,
                boardCode = archiveThreadLink.board,
                threadNo = archiveThreadLink.threadId,
                postNo = archiveThreadLink.postIdOrThreadId(),
                postSubNo = archiveThreadLink.postSubId ?: 0L
              )

              val desktopUrl = site.urlHandler.desktopUrl(
                chanDescriptor = archivePostDescriptor.descriptor,
                postNo = archivePostDescriptor.postNo,
                postSubNo = archivePostDescriptor.postSubNo,
              )

              floatingListMenuItems += createMenuItem(
                menuItemId = COPY_LINK_VALUE,
                stringId = R.string.action_copy_link_value,
                value = desktopUrl
              )
            }
          }
        }
      }

      floatingListMenuItems += createMenuItem(
        menuItemId = SHOW_POST_MENU_OPTIONS,
        stringId = R.string.action_copy_link_show_post_options
      )

      val floatingListMenuController = FloatingListMenuController(
        context = context,
        items = floatingListMenuItems,
        itemClickListener = { clickedItem ->
          val id = clickedItem.key as Int
          val value = (clickedItem.value as? String) ?: ""

          when (id) {
            COPY_LINK_TEXT -> {
              AndroidUtils.setClipboardContent("Link text", value)
              showToast(context, R.string.link_text_copied_to_clipboard)
            }
            COPY_LINK_VALUE -> {
              AndroidUtils.setClipboardContent("Link value", value)
              showToast(context, R.string.link_value_copied_to_clipboard)
            }
            SHOW_POST_MENU_OPTIONS -> {
              val postMenuOptions = mutableListOf<FloatingListMenuItem>()
              onPopulatePostOptions(post, postMenuOptions, inPopup)

              if (postMenuOptions.size > 0) {
                showPostOptions(post, inPopup, postMenuOptions)
              }
            }
          }
        }
      )

      threadPresenterCallback?.presentController(floatingListMenuController, true)
    }
  }

  override fun onPostNoClicked(post: ChanPost) {
    threadPresenterCallback?.quote(post, withText = false)
  }

  override fun onPostSelectionQuoted(postDescriptor: PostDescriptor, selection: CharSequence) {
    threadPresenterCallback?.quote(postDescriptor, selection)
  }

  override fun onPostSelectionFilter(postDescriptor: PostDescriptor, selection: CharSequence) {
    if (selection.isEmpty()) {
      showToast(context, R.string.selected_text_is_empty)
      return
    }

    val pattern = if (selection.any { ch -> ch.isWhitespace() }) {
      "\"${selection}\""
    } else {
      "/${selection}/"
    }

    val chanFilterMutable = ChanFilterMutable()
    chanFilterMutable.type = FilterType.COMMENT.flag
    chanFilterMutable.pattern = pattern

    threadPresenterCallback?.openFiltersController(chanFilterMutable)
  }

  override fun showPostOptions(
    post: ChanPost,
    inPopup: Boolean,
    items: List<FloatingListMenuItem>
  ) {
    val floatingListMenuController = FloatingListMenuController(
      context = context,
      items = items,
      itemClickListener = { item -> onPostOptionClicked(post, item, inPopup) }
    )

    threadPresenterCallback?.presentController(floatingListMenuController, true)
  }

  override fun onShowPostReplies(post: ChanPost) {
    if (!isBound || currentChanDescriptor == null) {
      return
    }

    serializedCoroutineExecutor.post {
      val threadDescriptor = post.postDescriptor.descriptor as? ChanDescriptor.ThreadDescriptor
        ?: return@post

      val isExternalThread = post.postDescriptor.descriptor != currentChanDescriptor
      val repliesFromCopy = post.repliesFromCopy

      val posts = withContext(Dispatchers.Default) {
        val posts = ArrayList<ChanPost>()

        repliesFromCopy.forEach { replyPostDescriptor ->
          val replyPost = chanThreadManager.findPostByPostDescriptor(replyPostDescriptor)
          if (replyPost != null) {
            posts.add(replyPost)
          }
        }

        return@withContext posts
      }

      if (posts.size <= 0) {
        return@post
      }

      val postViewMode = if (isExternalThread) {
        PostCellData.PostViewMode.ExternalPostsPopup
      } else {
        PostCellData.PostViewMode.RepliesPopup
      }

      threadPresenterCallback?.showPostsPopup(
        threadDescriptor = threadDescriptor,
        postViewMode = postViewMode,
        postDescriptor = post.postDescriptor,
        posts = posts
      )
    }
  }

  override fun onPostPosterIdClicked(post: ChanPost) {
    if (!isBound || currentChanDescriptor == null || post.posterId.isNullOrEmpty()) {
      return
    }

    onMarkerSpanClicked(
      post = post,
      filterFunc = { chanPost -> chanPost.posterId == post.posterId }
    )
  }

  override fun onPostPosterNameClicked(post: ChanPost) {
    if (!isBound || currentChanDescriptor == null || post.name.isNullOrEmpty()) {
      return
    }

    onMarkerSpanClicked(
      post = post,
      filterFunc = { chanPost -> chanPost.name == post.name }
    )
  }

  override fun onPostPosterTripcodeClicked(post: ChanPost) {
    if (!isBound || currentChanDescriptor == null || post.tripcode.isNullOrEmpty()) {
      return
    }

    onMarkerSpanClicked(
      post = post,
      filterFunc = { chanPost -> chanPost.tripcode == post.tripcode }
    )
  }

  private fun onMarkerSpanClicked(post: ChanPost, filterFunc: (ChanPost) -> Boolean) {
    val threadDescriptor = post.postDescriptor.descriptor as? ChanDescriptor.ThreadDescriptor
      ?: return

    val chanThread = chanThreadManager.getChanThread(threadDescriptor)
      ?: return

    val postsOfTheSamePoster = mutableListOf<ChanPost>()

    chanThread.iteratePostsOrdered { chanPost ->
      if (filterFunc(chanPost)) {
        postsOfTheSamePoster += chanPost
      }
    }

    if (postsOfTheSamePoster.isEmpty()) {
      showToast(context, R.string.thread_presenter_no_posts_of_the_same_poster_found)
      return
    }

    if (postsOfTheSamePoster.size == 1) {
      showToast(context, R.string.thread_presenter_only_one_post_of_the_same_poster_found)
      return
    }

    threadPresenterCallback?.showPostsPopup(
      threadDescriptor = threadDescriptor,
      postViewMode = PostCellData.PostViewMode.RepliesPopup,
      postDescriptor = post.postDescriptor,
      posts = postsOfTheSamePoster
    )
  }

  override fun onPreviewThreadPostsClicked(post: ChanPost) {
    serializedCoroutineExecutor.post {
      threadPresenterCallback?.previewCatalogThread(post.postDescriptor)
    }
  }

  override suspend fun timeUntilLoadMoreMs(): Long {
    return chanThreadTicker.timeUntilLoadMoreMs()
  }

  override fun isWatching(): Boolean {
    val threadDescriptor = currentChanDescriptor as? ChanDescriptor.ThreadDescriptor
      ?: return false

    val thread = chanThreadManager.getChanThread(threadDescriptor)
      ?: return false

    return BackgroundUtils.isInForeground()
      && isBound
      && !thread.isClosed()
      && !thread.isArchived()
      && kurobaSettings.application.autoRefreshThread.readBlocking()
  }

  override suspend fun getPage(originalPostDescriptor: PostDescriptor): BoardPage? {
    return pageRequestManager.getPage(originalPostDescriptor)
  }

  override suspend fun getBoardPages(boardDescriptor: BoardDescriptor): BoardPages? {
    return pageRequestManager.getBoardPages(boardDescriptor)
  }

  override fun onListStatusClicked() {
    if (!isBound) {
      return
    }

    val chanDescriptor = currentChanDescriptor
      ?: return

    when (chanDescriptor) {
      is ChanDescriptor.ICatalogDescriptor -> {
        normalLoad(
          showLoading = true,
          chanCacheUpdateOptions = ChanCacheUpdateOptions.UpdateCache
        )
      }
      is ChanDescriptor.ThreadDescriptor -> {
        val currentThread = chanThreadManager.getChanThread(chanDescriptor)
          ?: return

        val canRequestMore = !currentThread.isArchived() && !currentThread.isDeleted()
        if (canRequestMore) {
          chanThreadTicker.resetEverythingAndKickTicker()
          pageRequestManager.forceUpdateForBoard(chanDescriptor.boardDescriptor)
        }
      }
    }

    threadPresenterCallback?.showToolbar()
  }

  fun threadDescriptorOrNull(): ChanDescriptor.ThreadDescriptor? {
    return currentChanDescriptor as? ChanDescriptor.ThreadDescriptor
  }

  override suspend fun showThread(threadDescriptor: ChanDescriptor.ThreadDescriptor) {
    threadPresenterCallback?.showThread(threadDescriptor)
  }

  override fun requestNewPostLoad() {
    val chanDescriptor = currentChanDescriptor
    if (isBound && chanDescriptor is ChanDescriptor.ThreadDescriptor) {
      chanThreadTicker.resetEverythingAndKickTicker()
      pageRequestManager.forceUpdateForBoard(chanDescriptor.boardDescriptor)
    }
  }

  override fun onUnhidePostClick(post: ChanPost, inPopup: Boolean) {
    threadPresenterCallback?.unhideOrUnremovePost(post)
  }

  override fun currentSpanCount(): Int {
    return threadPresenterCallback?.currentSpanCount() ?: 1
  }

  private suspend fun saveUnsavePost(post: ChanPost) {
    if (savedReplyManager.isSaved(post.postDescriptor)) {
      savedReplyManager.unsavePost(post.postDescriptor)
    } else {
      savedReplyManager.savePost(post.postDescriptor)
    }

    // Trigger onDemandContentLoaderManager for this post again
    onDemandContentLoaderManager.onPostUnbind(post.postDescriptor, isActuallyRecycling = true)

    val chanThread = chanThreadManager.getChanThread(post.postDescriptor.threadDescriptor())
    if (chanThread == null) {
      normalLoad(
        showLoading = true,
        chanLoadOptions = ChanLoadOptions.forceUpdateAllPosts(),
        chanCacheUpdateOptions = ChanCacheUpdateOptions.UpdateCache,
        refreshPostPopupHelperPosts = true
      )
    } else {
      val postsToUpdate = chanThread
        .getPostWithRepliesToThisPost(post.postDescriptor)
        .toSet()

      normalLoad(
        showLoading = false,
        chanLoadOptions = ChanLoadOptions.forceUpdatePosts(postsToUpdate),
        chanCacheUpdateOptions = ChanCacheUpdateOptions.DoNotUpdateCache,
        refreshPostPopupHelperPosts = true
      )
    }
  }

  private fun requestDeletePost(post: ChanPost) {
    if (siteManager.bySiteDescriptorAndActive(post.postDescriptor.boardDescriptor().siteDescriptor) == null) {
      return
    }

    val savedReply = savedReplyManager.getSavedReply(post.postDescriptor)
    if (savedReply?.password != null) {
      threadPresenterCallback?.confirmPostDelete(post)
    }
  }

  @Suppress("MoveVariableDeclarationIntoWhen")
  fun deletePostConfirmed(post: ChanPost, onlyImageDelete: Boolean) {
    launch {
      val site = siteManager.bySiteDescriptorAndActive(post.postDescriptor.boardDescriptor().siteDescriptor)
        ?: return@launch

      threadPresenterCallback?.showDeleting()

      val savedReply = savedReplyManager.getSavedReply(post.postDescriptor)
      if (savedReply?.password == null) {
        threadPresenterCallback?.hideDeleting(
          getString(R.string.delete_error_post_is_not_saved)
        )
        return@launch
      }

      val deleteRequest = DeleteRequest(post, savedReply, onlyImageDelete)
      val deleteResult = site.actions.delete(deleteRequest)

      when (deleteResult) {
        is SiteActions.DeleteResult.DeleteComplete -> {
          val deleteResponse = deleteResult.deleteResponse

          val message = when {
            deleteResponse.deleted -> getString(R.string.delete_success)
            !TextUtils.isEmpty(deleteResponse.errorMessage) -> deleteResponse.errorMessage
            else -> getString(R.string.delete_error)
          }

          if (deleteResponse.deleted) {
            if (chanThreadManager.deletePost(post.postDescriptor)) {
              quickReloadFromMemoryCache(
                chanLoadOptions = ChanLoadOptions.forceUpdatePost(post.postDescriptor)
              )
            }
          }

          threadPresenterCallback?.hideDeleting(message)
        }
        is SiteActions.DeleteResult.DeleteError -> {
          val message = getString(
            R.string.delete_error,
            deleteResult.error.errorMessageOrClassName()
          )

          threadPresenterCallback?.hideDeleting(message)
        }
      }
    }
  }

  private fun editFiveChanPost(post: ChanPost) {
    val descriptor = post.postDescriptor
    val site = siteManager.bySiteDescriptorAndActive(descriptor.boardDescriptor().siteDescriptor)
      as? FiveChan ?: return
    val entry = FiveChanStore.entry(
      descriptor.boardDescriptor().boardCode, descriptor.postNo) ?: return
    if (!FiveChanStore.owns(descriptor)) return
    val original = entry.getAsJsonObject("commentUpdate")?.getAsJsonObject("edit")?.get("content")?.asString
      ?: entry.getAsJsonObject("comment")?.get("content")?.asString.orEmpty()
    launch {
      val content = FiveChanUi.requestEdit(original) ?: return@launch
      val result = runCatching {
        (site.actions as FiveChanActions)
          .editOwnPost(descriptor, org.json.JSONObject().put("content", content))
      }
      withContext(Dispatchers.Main) {
        android.widget.Toast.makeText(context, result.exceptionOrNull()?.message ?: "5chan edit accepted",
          android.widget.Toast.LENGTH_LONG).show()
      }
      if (result.isSuccess) quickReloadFromMemoryCache(ChanLoadOptions.forceUpdateAllPosts())
    }
  }

  private suspend fun showPostInfo(post: ChanPost) {
    val text = StringBuilder(128)
    val descriptor = post.postDescriptor.descriptor

    text
      .append("Site name: ")
      .appendLine(descriptor.siteName())
      .append("Board code: ")
      .appendLine(descriptor.boardCode())

    when (descriptor) {
      is ChanDescriptor.ThreadDescriptor -> {
        text
          .append("Thread id: ")
          .appendLine(descriptor.threadNo)

        text
          .append("Post id: ")
          .appendLine(post.postNo())

        if (post.postSubNo() > 0) {
          text
            .append("Post sub id: ")
            .appendLine(post.postSubNo())
        }
      }
      is ChanDescriptor.CompositeCatalogDescriptor,
      is ChanDescriptor.CatalogDescriptor -> {
        text
          .append("Thread id: ")
          .appendLine(post.postNo())
      }
    }

    siteManager.bySiteDescriptorAndActive(post.postDescriptor.siteDescriptor())?.let { site ->
      text
        .append("Full post link: ")
        .append(site.urlHandler.desktopUrl(descriptor, post.postDescriptor.postNo, post.postDescriptor.postSubNo))
        .appendLine()
    }

    text.appendLine()

    for (image in post.postImages) {
      text
        .append("Original file name: ")
        .append(image.filename)
        .append(".")
        .appendLine(image.extension)
        .append("Server file name: ")
        .append(image.serverFilename)
        .append(".")
        .appendLine(image.extension)
        .appendLine()
        .append("Thumbnail url: ")
        .appendLine(image.actualThumbnailUrl)
        .append("Full image url: ")
        .appendLine(image.imageUrl)
        .appendLine()
        .append("Dimensions: ")
        .append(image.imageWidth)
        .append("x")
        .appendLine(image.imageHeight)
        .append("Size: ")
        .append(getReadableFileSize(image.size))

      if (image.imageSpoilered(kurobaSettings) && image.isInlined) {
        // all linked files are spoilered, don't say that
        text.append("\nSpoilered")
      }

      text.append("\n")
    }

    text.appendLine()

    text
      .append("Posted: ")
      .append(ChanPostUtils.getLocalDate(post, kurobaSettings.application.postFullDateUseLocalLocale.read()))

    if (!TextUtils.isEmpty(post.posterId) && isBound) {
      val threadDescriptor = currentChanDescriptor as? ChanDescriptor.ThreadDescriptor
      if (threadDescriptor != null) {
        val thread = chanThreadManager.getChanThread(threadDescriptor)
        if (thread != null) {
          text
            .append("\nId: ")
            .append(post.posterId)

          var count = 0

          thread.iteratePostsOrdered { chanPost ->
            if (chanPost.posterId == post.posterId) {
              count++
            }
          }

          text
            .append("\nPosts in this thread: ")
            .append(count)
        }
      }
    }

    if (!TextUtils.isEmpty(post.tripcode)) {
      text
        .append("\nTripcode: ")
        .append(post.tripcode)
    }

    if (post.postIcons.isNotEmpty()) {
      for (icon in post.postIcons) {
        val iconUrl = icon.iconUrl.toString()

        when {
          iconUrl.contains("troll") -> {
            text.append("\nTroll Country: ").append(icon.iconName)
          }
          iconUrl.contains("country") -> {
            text.append("\nCountry: ").append(icon.iconName)
          }
          iconUrl.contains("minileaf") -> {
            text.append("\n4chan Pass Year: ").append(icon.iconName)
          }
          else -> {
            text.append("\nIcon: ").append(icon.iconName)
          }
        }
      }
    }

    if (!TextUtils.isEmpty(post.moderatorCapcode)) {
      text
        .append("\nCapcode: ")
        .append(post.moderatorCapcode)
    }

    threadPresenterCallback?.showPostInfo(text.toString())
  }

  private suspend fun showPosts(refreshPostPopupHelperPosts: Boolean = false) {
    if (!isBound) {
      Logger.warning(TAG) { "showPosts() isBound: false" }
      return
    }

    val descriptor = currentChanDescriptor
    if (descriptor == null) {
      Logger.warning(TAG) { "showPosts() currentChanDescriptor is null" }
      return
    }

    val callback = threadPresenterCallback
    if (callback == null) {
      Logger.warning(TAG) { "showPosts() callback is null" }
      return
    }

    val catalogSortingOrder = PostsFilter.CatalogSortingOrder.current(kurobaSettings)

    // When processing filters which create new post hides we need to reparse those posts so that
    // their replies have the correct postlinkable types (QUOTE_TO_HIDDEN_OR_REMOVED_POST)
    val additionalPostsToReparse = mutableSetOf<PostDescriptor>()

    callback.showPostsForChanDescriptor(
      descriptor = descriptor,
      filter = PostsFilter(
        chanLoadProgressNotifier = chanLoadProgressNotifier,
        postHideHelper = postHideHelper,
        catalogSortingOrder = catalogSortingOrder
      ),
      refreshPostPopupHelperPosts = refreshPostPopupHelperPosts,
      additionalPostsToReparse = additionalPostsToReparse
    )

    if (additionalPostsToReparse.isNotEmpty()) {
      // Launch a new coroutine here and wait a little bit because otherwise normalLoad() call
      // will just end right away since it's not supposed to have multiple instances running at
      // the same time
      launch {
        delay(125L)
        Logger.d(TAG, "showPosts() additionalPostsToReparse=${additionalPostsToReparse.size}")

        // God I hope this won't cause an infinite recursion
        reparsePostsWithReplies(additionalPostsToReparse)
      }
    }
  }

  suspend fun reparsePostsWithReplies(
    postDescriptors: Collection<PostDescriptor>,
    func: (suspend (Collection<PostDescriptor>) -> Unit)? = null
  ) {
    val totalPostsWithReplies = withContext(Dispatchers.Default) {
      val totalPostsWithReplies = hashSetWithCap<PostDescriptor>(16)

      postDescriptors.forEach { postDescriptor ->
        totalPostsWithReplies += chanThreadManager.findPostWithReplies(
          postDescriptor = postDescriptor,
          includeRepliesFrom = true,
          includeRepliesTo = true,
          maxRecursion = 1
        ).map { it.postDescriptor }
      }

      return@withContext totalPostsWithReplies
    }

    Logger.d(TAG, "reparsePostsWithReplies() " +
      "postDescriptorsCount=${postDescriptors.size}, " +
      "totalPostsWithRepliesCount=${totalPostsWithReplies.size}")

    func?.invoke(totalPostsWithReplies)

    normalLoad(
      showLoading = false,
      chanLoadOptions = ChanLoadOptions.forceUpdatePosts(totalPostsWithReplies.toSet()),
      chanCacheUpdateOptions = ChanCacheUpdateOptions.DoNotUpdateCache,
      refreshPostPopupHelperPosts = true
    )
  }


  fun showImageReencodingWindow(fileUuid: UUID, supportsReencode: Boolean) {
    val chanDescriptor = currentChanDescriptor
    if (chanDescriptor == null) {
      Logger.e(TAG, "showImageReencodingWindow() chanDescriptor==null")
      return
    }

    threadPresenterCallback?.showImageReencodingWindow(fileUuid, chanDescriptor, supportsReencode)
  }

  fun hideOrRemovePosts(hide: Boolean, wholeChain: Boolean, post: ChanPost) {
    if (!isBound) {
      return
    }

    val descriptor = currentChanDescriptor
      ?: return

    val posts: MutableSet<PostDescriptor> = HashSet()

    if (wholeChain) {
      val foundPosts = chanThreadManager.findPostWithReplies(post.postDescriptor)
        .map { chanPost -> chanPost.postDescriptor }

      posts.addAll(foundPosts)
    } else {
      val foundPost = chanThreadManager.findPostByPostDescriptor(post.postDescriptor)
      if (foundPost != null) {
        posts.add(foundPost.postDescriptor)
      }
    }

    threadPresenterCallback?.hideOrRemovePosts(hide, wholeChain, posts)
  }

  fun showRemovedPostsDialog() {
    if (!isBound) {
      return
    }

    val chanDescriptor = currentChanDescriptor
      ?: return

    threadPresenterCallback?.viewHiddenOrRemovedPosts(chanDescriptor)
  }

  fun onRestoreRemovedPostsClicked(selectedPosts: List<PostDescriptor>) {
    if (!isBound) {
      return
    }

    val chanDescriptor = currentChanDescriptor
      ?: return

    threadPresenterCallback?.onRestoreRemovedPostsClicked(chanDescriptor, selectedPosts)
  }

  fun processDvachPostReport(reason: String, post: ChanPost, site: Site, retrying: Boolean = false) {
    if (reason.isEmpty()) {
      showToast(context, R.string.dvach_report_post_reason_cannot_be_empty)
      return
    }

    launch {
      val postReportData = PostReportData.Dvach(post.postDescriptor, reason)
      showToast(context, R.string.dvach_report_post_sending)

      when (val postReportResult = site.actions.reportPost(postReportData)) {
        is PostReportResult.NotSupported -> {
          showToast(context, R.string.post_report_not_supported)
        }
        is PostReportResult.Success -> {
          showToast(context, getString(R.string.post_reported, post.postDescriptor.userReadableString()))
        }
        is PostReportResult.CaptchaRequired -> {
          // 2ch.hk does not require captcha?
        }
        is PostReportResult.AuthRequired,
        is PostReportResult.CloudFlareDetected -> {
          threadPresenterCallback?.showCaptchaController(
            chanDescriptor = post.postDescriptor.descriptor,
            replyMode = ReplyMode.ReplyModeSendWithoutCaptcha,
            autoReply = false,
            onFinished = { success ->
              if (success && !retrying) {
                processDvachPostReport(
                  reason = reason,
                  post = post,
                  site = site,
                  retrying = true
                )
              }
            }
          )
        }
        is PostReportResult.Error -> {
          showToast(context, getString(R.string.dvach_report_post_error, postReportResult.errorMessage))
        }
      }
    }
  }

  fun replyModeForChanDescriptor(chanDescriptor: ChanDescriptor): ReplyMode? {
    return siteManager.bySiteDescriptorAndActive(chanDescriptor.siteDescriptor())
      ?.commonSettings
      ?.lastUsedReplyMode
      ?.readBlocking()
  }

  enum class ChanThreadLoadingState {
    Uninitialized,
    Loading,
    Loaded
  }

  interface ThreadPresenterCallback {
    val chanDescriptor: ChanDescriptor?
    val displayingPostDescriptors: List<PostDescriptor>
    val displayingPostDescriptorsInThread: List<PostDescriptor>
    val currentPosition: IndexAndTopDeprecated?

    suspend fun showPostsForChanDescriptor(
      descriptor: ChanDescriptor?,
      filter: PostsFilter,
      refreshPostPopupHelperPosts: Boolean,
      additionalPostsToReparse: MutableSet<PostDescriptor>
    )
    fun postClicked(postDescriptor: PostDescriptor)
    fun hideError(chanDescriptor: ChanDescriptor)
    fun showError(chanDescriptor: ChanDescriptor, error: ChanLoaderException)
    fun updateThreadStatusCellWithError(error: ChanLoaderException?)
    fun showLoading()
    fun showLoading(animateTransition: Boolean)
    fun showEmpty()
    fun showPostInfo(info: String)
    fun showPostLinkables(post: ChanPost, inPopup: Boolean)
    fun clipboardPost(post: ChanPost)
    suspend fun showThread(threadDescriptor: ChanDescriptor.ThreadDescriptor)
    suspend fun showPostInExternalThread(postDescriptor: PostDescriptor)
    suspend fun previewCatalogThread(postDescriptor: PostDescriptor)
    suspend fun openExternalThread(postDescriptor: PostDescriptor, scrollToPost: Boolean)
    suspend fun showCatalog(catalogDescriptor: ChanDescriptor.ICatalogDescriptor, animated: Boolean)
    suspend fun setCatalog(catalogDescriptor: ChanDescriptor.ICatalogDescriptor, animated: Boolean)

    suspend fun setCatalogWithSearchQuery(
      catalogDescriptor: ChanDescriptor.ICatalogDescriptor,
      searchQuery: String,
      animated: Boolean
    )

    fun openLink(link: String)
    fun openReportView(post: ChanPost)

    fun showPostsPopup(
      threadDescriptor: ChanDescriptor.ThreadDescriptor,
      postViewMode: PostCellData.PostViewMode,
      postDescriptor: PostDescriptor,
      posts: List<ChanPost>
    )

    fun hidePostsPopup()

    fun pushController(controller: Controller)
    fun showImages(chanDescriptor: ChanDescriptor, initialImageUrl: String?, transitionThumbnailUrl: String)
    fun showAlbum(initialImageUrl: HttpUrl?)
    fun scrollTo(displayPosition: Int)
    fun smoothScrollNewPosts(displayPosition: Int)
    fun filterPostTripcode(tripcode: CharSequence)
    fun filterPostName(posterName: CharSequence)
    fun filterPosterId(postererId: String)
    fun highlightPost(postDescriptor: PostDescriptor?, blink: Boolean)
    fun quote(post: ChanPost, withText: Boolean)
    fun quote(postDescriptor: PostDescriptor, text: CharSequence)
    fun confirmPostDelete(post: ChanPost)
    fun showDeleting()
    fun hideDeleting(message: String)
    fun showNewPostsNotification(show: Boolean, newPostsCount: Int, deletedPostsCount: Int)
    fun showThreadStatusNotification(
      show: Boolean,
      nowSticky: Boolean?,
      nowArchived: Boolean?,
      nowDeleted: Boolean?,
      nowClosed: Boolean?
    )
    fun canShowSnackBar(): Boolean
    fun showImageReencodingWindow(
      fileUuid: UUID,
      chanDescriptor: ChanDescriptor,
      supportsReencode: Boolean
    )

    fun hideThread(post: ChanPost, hide: Boolean)
    fun hideOrRemovePosts(hide: Boolean, wholeChain: Boolean, postDescriptors: Set<PostDescriptor>)
    fun showHideOrRemoveWholeChainDialog(hide: Boolean, hasReplies: Boolean, post: ChanPost)

    fun unhideOrUnremovePost(post: ChanPost)
    fun viewHiddenOrRemovedPosts(chanDescriptor: ChanDescriptor)

    fun onRestoreRemovedPostsClicked(
      chanDescriptor: ChanDescriptor,
      selectedPosts: List<PostDescriptor>
    )

    suspend fun onPostsUpdated(updatedPosts: List<ChanPost>)

    fun isAlreadyPresentingController(predicate: (Controller) -> Boolean): Boolean
    fun presentController(controller: Controller, animate: Boolean)
    fun showToolbar()
    fun showAvailableArchivesList(postDescriptor: PostDescriptor, preview: Boolean)
    fun currentSpanCount(): Int
    fun getTopPostRepliesDataOrNull(): PostPopupHelper.PostPopupData?
    fun openFiltersController(chanFilterMutable: ChanFilterMutable)

    fun showCaptchaController(
      chanDescriptor: ChanDescriptor,
      replyMode: ReplyMode,
      autoReply: Boolean,
      onFinished: ((Boolean) -> Unit)? = null
    )

    suspend fun CoroutineScope.awaitUntilThreadLayoutState(
      desiredState: ThreadLayout.State,
      maxWaitTimeMillis: Long = 1000L
    ): Boolean
  }

  companion object {
    private const val TAG = "ThreadPresenter"
    private const val POST_OPTION_QUOTE = 0
    private const val POST_OPTION_QUOTE_TEXT = 1
    private const val POST_OPTION_INFO = 2
    private const val POST_OPTION_LINKS = 3
    private const val POST_OPTION_COPY_TEXT = 4
    private const val POST_OPTION_REPORT = 5
    private const val POST_OPTION_DELETE = 7
    private const val POST_OPTION_EDIT_FIVECHAN = 22
    private const val POST_OPTION_REPORT_FIVECHAN = 23
    private const val POST_OPTION_SAVE = 8
    private const val POST_OPTION_BOOKMARK = 9
    private const val POST_OPTION_SHARE = 10
    private const val POST_OPTION_HIDE = 12
    private const val POST_OPTION_OPEN_BROWSER = 13
    private const val POST_OPTION_OPEN_IN_ARCHIVE = 14
    private const val POST_OPTION_PREVIEW_IN_ARCHIVE = 16
    private const val POST_OPTION_REMOVE = 17
    private const val POST_OPTION_APPLY_THEME = 18
    private const val POST_OPTION_ADD_TO_NAV_HISTORY = 21

    private const val POST_OPTION_FILTER_TRIPCODE = 100
    private const val POST_OPTION_FILTER_NAME = 101
    private const val POST_OPTION_FILTER_POSTER_ID = 102

    private const val POST_OPTION_APPLY_THEME_IDX = 1000
    // Let's assume a post cannot contain more than 500 themes
    private const val POST_OPTION_APPLY_THEME_IDX_MAX = 1500

    private const val COPY_LINK_TEXT = 2000
    private const val COPY_LINK_VALUE = 2001
    private const val SHOW_POST_MENU_OPTIONS = 2002

    private const val POST_LINKABLE_LONG_CLICK_MENU_HEADER = "post_linkable_long_click_menu_header"

    const val SCROLL_TO_POST_DELAY_MS = 125L
  }

}
