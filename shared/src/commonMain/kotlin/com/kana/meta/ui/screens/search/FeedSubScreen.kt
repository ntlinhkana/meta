package com.kana.meta.ui.screens.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.CombinedQuerySuggestion
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.OnlineRecoveryResult
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_arrow_back
import com.kana.meta.resources.ic_arrow_forward
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_search
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.CompactInfinitePageIndicatorPill
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FloatingChildOverlayBottomOffset
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FloatingOverlayClusterGap
import com.kana.meta.ui.components.FloatingOverlayHorizontalMargin
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInfiniteScrollFooter
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderAboveSharedCoverOverlay
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

private class FeedSortPaneSnapshot(
    var galleries: List<GallerySummary> = emptyList(),
    var loadedPage: Int = 1
)

data class FeedSubUiState(
    val activeQuery: String = "",
    val activeDisplayTitle: String = "",
    val loadedQuery: String = "",
    val sort: SortType = SortType.RECENT_ALL_TIME,
    val loadedSort: SortType = SortType.RECENT_ALL_TIME,
    val galleries: List<GallerySummary> = emptyList(),
    val combinedRecoveryQuery: CombinedQuerySuggestion? = null,
    val didYouMeanTags: ImmutableList<Tag> = persistentListOf(),
    val localMatches: ImmutableList<GallerySummary> = persistentListOf(),
    val page: Int = 1,
    val loadedPage: Int = 1,
    val requestedPage: Int = 1,
    val pageDirection: Int = 1,
    val turningPage: Boolean = false,
    val totalPages: Int = 1,
    val loading: Boolean = true,
    val loadedOnce: Boolean = false,
    val refreshing: Boolean = false,
    val appendingNextPage: Boolean = false,
    val appendErrorMessage: String? = null,
    val failedPage: Int? = null,
    val errorMessage: String? = null,
    val bypassedAvoidedTagNames: ImmutableList<String> = persistentListOf(),
    val effectiveAvoidedTagIds: Set<Int> = emptySet()
)

class FeedSubViewModel(
    private val container: MetaContainer,
    initialQuery: String,
    initialDisplayTitle: String,
    initialSort: SortType
) : ViewModel() {

    private val _state = MutableStateFlow(
        FeedSubUiState(
            activeQuery = initialQuery,
            activeDisplayTitle = initialDisplayTitle.ifBlank { initialQuery },
            loadedQuery = initialQuery,
            sort = initialSort,
            loadedSort = initialSort
        )
    )
    val state: StateFlow<FeedSubUiState> = _state.asStateFlow()

    val scrollTracker: ScrollViewportTracker = ScrollViewportTracker()

    private val _scrollCommand = MutableStateFlow(ScrollTopCommand())
    val scrollCommand: StateFlow<ScrollTopCommand> = _scrollCommand.asStateFlow()

    private var fetchJob: Job? = null

    init {
        viewModelScope.launch {
            var lastTitleType = container.settingsStore.current.titleType
            container.settingsStore.state.collect { snap ->
                if (snap.titleType != lastTitleType) {
                    lastTitleType = snap.titleType
                    _state.update { prev ->
                        if (prev.galleries.isEmpty()) {
                            prev
                        } else {
                            prev.copy(
                                galleries = prev.galleries
                                    .map { it.withPreferredTitle(snap.titleType) }
                                    .distinctBy { it.id }
                            )
                        }
                    }
                }
            }
        }
    }

    fun requestScrollToTop(mode: ScrollTopDispatchMode = ScrollTopDispatchMode.SNAP) {
        _scrollCommand.value = scrollTracker.nextCommand(mode)
    }

    fun ensureInitialized() {
        val current = _state.value
        if (!current.loadedOnce && fetchJob?.isActive != true) {
            fetchPage(targetPage = 1, targetSort = current.sort, forceNetwork = false)
        }
    }

    fun selectSort(newSort: SortType) {
        if (_state.value.sort == newSort && _state.value.loadedOnce) return
        _state.update { it.copy(sort = newSort, errorMessage = null, failedPage = null) }
        fetchPage(targetPage = 1, targetSort = newSort, forceNetwork = false)
    }

    fun replaceQueryAndFetch(
        newQuery: String,
        newTitle: String,
        targetSort: SortType = _state.value.sort,
        recordPrevious: Boolean = true
    ) {
        val cleanQuery = newQuery.trim()
        if (cleanQuery.isEmpty()) return
        val prevSnap = _state.value
        if (recordPrevious && prevSnap.activeQuery.isNotBlank() && !prevSnap.activeQuery.equals(cleanQuery, ignoreCase = true)) {
            container.pushChainedSearch(
                query = prevSnap.activeQuery,
                sort = prevSnap.sort,
                displayTitle = prevSnap.activeDisplayTitle.ifBlank { prevSnap.activeQuery }
            )
        }
        _state.update {
            it.copy(
                activeQuery = cleanQuery,
                activeDisplayTitle = newTitle.ifBlank { cleanQuery },
                sort = targetSort,
                galleries = emptyList(),
                combinedRecoveryQuery = null,
                didYouMeanTags = persistentListOf(),
                localMatches = persistentListOf(),
                page = 1,
                requestedPage = 1,
                appendingNextPage = false,
                appendErrorMessage = null,
                failedPage = null,
                errorMessage = null
            )
        }
        requestScrollToTop(ScrollTopDispatchMode.SNAP)
        fetchPage(targetPage = 1, targetSort = targetSort, forceNetwork = false)
    }

    private suspend fun computeRecoverySuggestions(
        rawQuery: String
    ): Pair<OnlineRecoveryResult, ImmutableList<GallerySummary>> {
        val recovery = runSuspendCatching {
            OnlineQueryCompiler.buildZeroResultRecovery(
                rawQuery = rawQuery,
                tagSearchIndex = container.tagSearchIndex,
                limit = 6
            )
        }.getOrDefault(OnlineRecoveryResult(combinedQuery = null, suggestedTags = emptyList()))
        val locals = runSuspendCatching {
            container.gallerySearchIndex.searchDownloadedSummaries(
                query = rawQuery,
                limit = 12
            )
        }.getOrDefault(emptyList())
        return recovery to locals.toImmutableList()
    }

    fun fetchPage(
        targetPage: Int,
        targetSort: SortType = _state.value.sort,
        forceNetwork: Boolean = false,
        isPull: Boolean = false,
        append: Boolean = false
    ) {
        val cur = _state.value
        if (append && (cur.appendingNextPage || cur.loading || targetPage <= cur.page || targetPage > cur.totalPages)) {
            return
        }
        if (!forceNetwork && !isPull && !append && cur.loadedOnce &&
            targetPage == cur.loadedPage &&
            targetSort == cur.loadedSort &&
            cur.activeQuery == cur.loadedQuery &&
            cur.galleries.isNotEmpty()
        ) {
            if (fetchJob?.isActive == true ||
                cur.loading ||
                cur.turningPage ||
                cur.refreshing ||
                cur.page != cur.loadedPage ||
                cur.requestedPage != cur.loadedPage
            ) {
                fetchJob?.cancel()
                fetchJob = null
                _state.update { prev ->
                    prev.copy(
                        page = prev.loadedPage,
                        requestedPage = prev.loadedPage,
                        loading = false,
                        turningPage = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = null
                    )
                }
            }
            return
        }
        if (!append) {
            fetchJob?.cancel()
        }
        val currentQuery = _state.value.activeQuery
        val prevPage = _state.value.page
        val dir = if (targetPage >= prevPage) 1 else -1
        if (append) {
            _state.update {
                it.copy(
                    appendingNextPage = true,
                    appendErrorMessage = null
                )
            }
        }
        fetchJob = viewModelScope.launch {
            val snap = container.settingsStore.current
            val titleType = snap.titleType
            val positiveExplicitNames = OnlineQueryCompiler.extractPositiveExplicitTagNames(currentQuery)
            val allAvoidedTags = runSuspendCatching {
                container.database.getAvoidedTags(includeOnline = snap.useAccountTags)
            }.getOrDefault(emptyList())
            val bypassedNames = ArrayList<String>()
            val activeAvoidedIds = HashSet<Int>()
            for (av in allAvoidedTags) {
                val lowerName = av.name.trim().lowercase()
                if (lowerName.isNotEmpty() && lowerName in positiveExplicitNames) {
                    bypassedNames.add(av.name)
                } else {
                    activeAvoidedIds.add(av.id)
                }
            }
            val bypassedImmutable = bypassedNames.distinct().toImmutableList()

            val effectiveFeedLanguage = OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                rawQuery = currentQuery,
                configuredFeedLanguage = snap.feedLanguage,
                applyGlobalFeedLanguage = !snap.ignoreOtherTagsOnClick
            )
            val effectiveQuery = buildString {
                append(currentQuery)
                effectiveFeedLanguage.queryTag?.let { langClause ->
                    append(' ').append(langClause)
                }
            }.trim()

            val extraGlobalTags = if (!snap.ignoreOtherTagsOnClick) {
                runSuspendCatching {
                    container.database.getFilteredTags(includeAvoided = snap.removeAvoidedGalleries)
                        .filterNot { tag ->
                            val lower = tag.name.trim().lowercase()
                            lower in positiveExplicitNames ||
                                (tag.status == TagStatus.AVOIDED && tag.id !in activeAvoidedIds)
                        }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val tagSig = if (extraGlobalTags.isNotEmpty()) {
                ApiCachePolicy.buildTagFilterSignature(extraGlobalTags, snap.removeAvoidedGalleries)
            } else {
                ""
            }
            val cacheKey = ApiCachePolicy.buildFeedCacheKey(
                scope = "search",
                query = currentQuery,
                sort = targetSort,
                feedLanguage = effectiveFeedLanguage,
                tagSignature = tagSig,
                titleType = titleType,
                page = targetPage
            )
            val cached = withContext(Dispatchers.IO) {
                container.apiCache.getFeed(cacheKey)
            }
            val prevSnapshot = _state.value
            val isSameContextRefresh = !append && prevSnapshot.loadedOnce &&
                targetPage == prevSnapshot.loadedPage &&
                currentQuery == prevSnapshot.loadedQuery &&
                targetSort == prevSnapshot.loadedSort
            if (!forceNetwork && cached.freshness == CacheFreshness.FRESH && cached.value != null) {
                val rawList = cached.value.galleries.map { it.withPreferredTitle(titleType) }.distinctBy { it.id }
                val list = (if (snap.removeAvoidedGalleries && !snap.ignoreOtherTagsOnClick && activeAvoidedIds.isNotEmpty()) {
                    rawList.filterNot { g -> g.tags.allTags.any { it.id in activeAvoidedIds } }
                } else {
                    rawList
                }).toImmutableList()
                val (recovery, localHits) = if (!append && list.isEmpty()) {
                    computeRecoverySuggestions(currentQuery)
                } else {
                    OnlineRecoveryResult(null, emptyList()) to persistentListOf<GallerySummary>()
                }
                container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", list, retainExisting = append)
                val shouldScroll = !append
                val scrollMode = if (isPull || isSameContextRefresh) ScrollTopDispatchMode.ANIMATE else ScrollTopDispatchMode.SNAP
                _state.update { prev ->
                    val merged = if (append && targetPage > prev.page) {
                        (prev.galleries + list).distinctBy { it.id }
                    } else {
                        list
                    }
                    prev.copy(
                        sort = targetSort,
                        loadedQuery = currentQuery,
                        loadedSort = targetSort,
                        galleries = merged,
                        combinedRecoveryQuery = recovery.combinedQuery,
                        didYouMeanTags = recovery.suggestedTags.toImmutableList(),
                        localMatches = localHits,
                        page = cached.value.page,
                        loadedPage = cached.value.page,
                        requestedPage = cached.value.page,
                        pageDirection = dir,
                        totalPages = cached.value.totalPages.coerceAtLeast(1),
                        errorMessage = null,
                        failedPage = null,
                        loading = false,
                        loadedOnce = true,
                        turningPage = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = null,
                        bypassedAvoidedTagNames = bypassedImmutable,
                        effectiveAvoidedTagIds = activeAvoidedIds
                    )
                }
                if (shouldScroll) {
                    requestScrollToTop(scrollMode)
                }
                return@launch
            }
            val inPlaceRefresh = !append && (isPull || (forceNetwork && isSameContextRefresh)) && prevSnapshot.galleries.isNotEmpty()
            val isPageTurn = !append && !inPlaceRefresh && prevSnapshot.galleries.isNotEmpty() && !isSameContextRefresh
            _state.update {
                it.copy(
                    sort = targetSort,
                    page = if (isPageTurn) targetPage else it.page,
                    requestedPage = targetPage,
                    pageDirection = dir,
                    turningPage = isPageTurn,
                    loading = !inPlaceRefresh && !append,
                    refreshing = inPlaceRefresh,
                    appendingNextPage = append,
                    appendErrorMessage = null,
                    failedPage = if (append) it.failedPage else null,
                    errorMessage = if (append) it.errorMessage else null
                )
            }
            val res = try {
                Result.success(
                    container.api.searchGalleries(
                        rawQuery = effectiveQuery,
                        page = targetPage,
                        sort = targetSort,
                        titleType = titleType,
                        extraTags = extraGlobalTags
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            res.onSuccess { feed ->
                withContext(Dispatchers.IO) {
                    if (forceNetwork && snap.infiniteScrollHome && targetPage == 1) {
                        container.apiCache.invalidateFeedPagesFrom(
                            scope = "search",
                            query = currentQuery,
                            sort = targetSort,
                            feedLanguage = effectiveFeedLanguage,
                            tagSignature = tagSig,
                            fromPage = 2
                        )
                    }
                    container.apiCache.putFeed(cacheKey, feed)
                }
                val rawList = feed.galleries.map { it.withPreferredTitle(titleType) }.distinctBy { it.id }
                val list = if (snap.removeAvoidedGalleries && !snap.ignoreOtherTagsOnClick && activeAvoidedIds.isNotEmpty()) {
                    rawList.filterNot { g -> g.tags.allTags.any { it.id in activeAvoidedIds } }
                } else {
                    rawList
                }
                val (recovery, localHits) = if (!append && list.isEmpty()) {
                    computeRecoverySuggestions(currentQuery)
                } else {
                    OnlineRecoveryResult(null, emptyList()) to persistentListOf<GallerySummary>()
                }
                container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", list, retainExisting = append)
                val shouldScroll = !append
                val scrollMode = if (isPull || isSameContextRefresh) ScrollTopDispatchMode.ANIMATE else ScrollTopDispatchMode.SNAP
                _state.update { prev ->
                    val merged = if (append && targetPage > prev.page) {
                        (prev.galleries + list).distinctBy { it.id }
                    } else {
                        list
                    }
                    prev.copy(
                        sort = targetSort,
                        loadedQuery = currentQuery,
                        loadedSort = targetSort,
                        galleries = merged,
                        combinedRecoveryQuery = recovery.combinedQuery,
                        didYouMeanTags = recovery.suggestedTags.toImmutableList(),
                        localMatches = localHits,
                        page = feed.page,
                        loadedPage = feed.page,
                        requestedPage = feed.page,
                        totalPages = feed.totalPages.coerceAtLeast(1),
                        loading = false,
                        loadedOnce = true,
                        turningPage = false,
                        refreshing = false,
                        appendingNextPage = false,
                        appendErrorMessage = null,
                        failedPage = null,
                        errorMessage = null,
                        bypassedAvoidedTagNames = bypassedImmutable,
                        effectiveAvoidedTagIds = activeAvoidedIds
                    )
                }
                if (shouldScroll) {
                    requestScrollToTop(scrollMode)
                }
            }.onFailure { err ->
                val stale = cached.value
                if (stale != null) {
                    val rawList = stale.galleries.map { it.withPreferredTitle(titleType) }.distinctBy { it.id }
                    val list = if (snap.removeAvoidedGalleries && !snap.ignoreOtherTagsOnClick && activeAvoidedIds.isNotEmpty()) {
                        rawList.filterNot { g -> g.tags.allTags.any { it.id in activeAvoidedIds } }
                    } else {
                        rawList
                    }
                    _state.update { prev ->
                        val merged = if (append && targetPage > prev.page) {
                            (prev.galleries + list).distinctBy { it.id }
                        } else {
                            list
                        }
                        prev.copy(
                            sort = targetSort,
                            loadedQuery = currentQuery,
                            loadedSort = targetSort,
                            galleries = merged,
                            combinedRecoveryQuery = null,
                            didYouMeanTags = persistentListOf(),
                            localMatches = persistentListOf(),
                            page = stale.page,
                            loadedPage = stale.page,
                            requestedPage = stale.page,
                            totalPages = stale.totalPages.coerceAtLeast(1),
                            loading = false,
                            loadedOnce = true,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = null,
                            failedPage = null,
                            errorMessage = null,
                            bypassedAvoidedTagNames = bypassedImmutable,
                            effectiveAvoidedTagIds = activeAvoidedIds
                        )
                    }
                    if (!append) {
                        requestScrollToTop(if (isPull || isSameContextRefresh) ScrollTopDispatchMode.ANIMATE else ScrollTopDispatchMode.SNAP)
                    }
                } else if (append) {
                    _state.update {
                        it.copy(
                            loading = false,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                        )
                    }
                } else {
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                    val (recovery, localHits) = computeRecoverySuggestions(currentQuery)
                    _state.update { prev ->
                        val revertedPage = if (prev.loadedOnce && prev.loadedPage > 0) prev.loadedPage else 1
                        val revertedSort = if (prev.loadedOnce && prev.galleries.isNotEmpty()) prev.loadedSort else targetSort
                        prev.copy(
                            page = revertedPage,
                            requestedPage = revertedPage,
                            sort = revertedSort,
                            loading = false,
                            loadedOnce = true,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = null,
                            failedPage = targetPage,
                            combinedRecoveryQuery = recovery.combinedQuery,
                            didYouMeanTags = recovery.suggestedTags.toImmutableList(),
                            localMatches = localHits,
                            errorMessage = friendly
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun FeedSubScreen(
    container: MetaContainer,
    query: String,
    initialSort: SortType,
    displayTitle: String,
    onBack: () -> Unit,
    onRefineSearch: (String, SortType) -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenOfflineLibrary: (() -> Unit)? = null,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onOpenManageTags: (() -> Unit)? = null,
    onOpenHistory: (() -> Unit)? = null,
    onOpenSearchOfflineScope: (() -> Unit)? = null,
    onOpenGalleryById: ((Int) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val previousChained by container.previousChainedSearch.collectAsState()
    val offlineCount by container.localLibraryIndex.itemCount.collectAsState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val viewModel: FeedSubViewModel = viewModel(
        key = "feed_sub_${query}_${initialSort.prefValue}"
    ) {
        FeedSubViewModel(container, query, displayTitle, initialSort)
    }
    val state by viewModel.state.collectAsState()
    val scrollCommand by viewModel.scrollCommand.collectAsState()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandMain else settings.colPortMain).coerceIn(1, 6)
    val lookaheadCount = maxOf(8, columns * 3)
    val navBarInset = rememberMainShellNavBarInset()
    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
    val canOfferIspBypassRescue = !settings.ispBypassEnabled && !isVpnActive
    val backdropState = rememberContentBackdropState()
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var resumeNonce by remember { mutableIntStateOf(0) }
    var dismissedBannerMessage by remember { mutableStateOf<String?>(null) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    val favRevision by container.favoritesRevision.collectAsState()
    val anyOverlayActive = contextMenuTarget != null || showQuickFabMenu

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeNonce += 1
    }

    LaunchedEffect(favRevision, resumeNonce) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    LaunchedEffect(state.errorMessage) {
        if (state.errorMessage == null) {
            dismissedBannerMessage = null
        } else if (dismissedBannerMessage != null && state.errorMessage != dismissedBannerMessage) {
            dismissedBannerMessage = null
        }
    }

    LaunchedEffect(showQuickFabMenu) {
        quickFabClipboardCode = if (showQuickFabMenu) readSafeClipboardGalleryCode() else null
    }

    var showJumpSheet by remember { mutableStateOf(false) }
    var fabVisible by remember { mutableStateOf(true) }
    var avoidedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var revealedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(settings.useAccountTags) {
        avoidedIds = runSuspendCatching {
            container.database.getAvoidedTags(settings.useAccountTags).map { it.id }.toSet()
        }.getOrDefault(emptySet())
    }

    val settledKey = if (settings.infiniteScrollHome) {
        "${state.loadedQuery}_${state.loadedSort.prefValue}_inf"
    } else {
        "${state.loadedQuery}_${state.loadedPage}_${state.loadedSort.prefValue}"
    }
    val gridState = rememberDeterministicGridState(
        tracker = viewModel.scrollTracker,
        command = scrollCommand,
        datasetVersion = settledKey
    )

    DisposableEffect(Unit) {
        onDispose {
            container.feedThumbnailPrefetcher.cancelScope("feed_sub")
        }
    }

    LaunchedEffect(Unit) {
        viewModel.ensureInitialized()
    }

    LaunchedEffect(
        gridState,
        settings.infiniteScrollHome,
        lookaheadCount,
        state.page,
        state.totalPages,
        state.loading,
        state.appendingNextPage,
        state.appendErrorMessage
    ) {
        if (!settings.infiniteScrollHome) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            (lastVisible.toLong() shl 32) or (info.totalItemsCount.toLong() and 0xFFFF_FFFFL)
        }.distinctUntilChanged().collect { packed ->
            val last = (packed ushr 32).toInt()
            val total = (packed and 0xFFFF_FFFFL).toInt()
            if (total > 0 &&
                last >= (total - lookaheadCount).coerceAtLeast(0) &&
                !state.loading &&
                !state.appendingNextPage &&
                state.appendErrorMessage == null &&
                state.page < state.totalPages
            ) {
                viewModel.fetchPage(
                    targetPage = state.page + 1,
                    targetSort = state.sort,
                    forceNetwork = false,
                    append = true
                )
            }
        }
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = viewModel.scrollTracker.currentIndex
        var prevOffset = viewModel.scrollTracker.currentOffset
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (idx, off) ->
                if (idx == 0 && off == 0) {
                    controller.forceVisible()
                } else {
                    val dy = if (idx == prevIndex) off - prevOffset else (idx - prevIndex) * 140
                    controller.onScrolled(dy)
                }
                prevIndex = idx
                prevOffset = off
                fabVisible = controller.isVisible
            }
    }

    val activeQuery = state.activeQuery
    val activeTitle = state.activeDisplayTitle.ifBlank { activeQuery }
    val sort = state.sort
    val galleries = state.galleries
    val combinedRecoveryQuery = state.combinedRecoveryQuery
    val didYouMeanTags = state.didYouMeanTags
    val localMatches = state.localMatches
    val page = state.page
    val requestedPage = state.requestedPage
    val pageDirection = state.pageDirection
    val turningPage = state.turningPage
    val totalPages = state.totalPages
    val loading = state.loading
    val refreshing = state.refreshing
    val errorMessage = state.errorMessage

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .renderTopChromeAboveSharedCover(zIndex = 2f)
                    .background(fluent.canvas)
                    .chromeTapToDismissIfActive(
                        active = anyOverlayActive,
                        onDismiss = {
                            contextMenuTarget = null
                            showQuickFabMenu = false
                        }
                    )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateTopChromeFade()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FluentIconButton(
                            iconRes = Res.drawable.ic_arrow_back,
                            contentDescription = "Back",
                            onClick = onBack
                        )
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { onRefineSearch(activeQuery, sort) },
                                    onLongClick = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            rawValue = activeQuery,
                                            stripCountSuffix = false
                                        )
                                    }
                                ),
                            shape = RoundedCornerShape(14.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_search),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = activeTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    val prevCrumb = previousChained?.takeIf { !it.query.equals(activeQuery, ignoreCase = true) }
                    val sortSegments = remember {
                        SortType.entries.map { itemSort ->
                            FluentTabSegment(
                                key = itemSort.prefValue,
                                label = itemSort.displayLabel
                            )
                        }
                    }
                    val selectedSortIndex = remember(sort) {
                        SortType.entries.indexOf(sort).coerceAtLeast(0)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (prevCrumb != null) {
                            Surface(
                                modifier = Modifier
                                    .widthIn(max = 160.dp)
                                    .heightIn(min = 38.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        val popped = container.popChainedSearch(currentQueryToSkip = activeQuery) ?: prevCrumb
                                        viewModel.replaceQueryAndFetch(
                                            newQuery = popped.query,
                                            newTitle = popped.displayTitle,
                                            targetSort = popped.sort,
                                            recordPrevious = false
                                        )
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = fluent.surfaceElevated,
                                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_arrow_back),
                                        contentDescription = null,
                                        tint = fluent.accent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Previous: ${prevCrumb.displayTitle.take(22)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        FluentSegmentedTabPill(
                            segments = sortSegments,
                            selectedIndex = selectedSortIndex,
                            onSelectIndex = { idx ->
                                SortType.entries.getOrNull(idx)?.let { viewModel.selectSort(it) }
                            },
                            modifier = Modifier.weight(1f),
                            scrollable = true,
                            compact = true
                        )
                    }

                    if (state.bypassedAvoidedTagNames.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 3.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.accentContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "Showing requested avoided tag: ${state.bypassedAvoidedTagNames.joinToString(", ")} (global filter bypassed for this search)",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                }
            }

            val isFetchingPage = (loading && galleries.isEmpty()) || turningPage
            val activePaneKey = activeQuery to sort

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = anyOverlayActive,
                        blurRadius = if (showQuickFabMenu) 18.dp else 22.dp,
                        canvasColor = fluent.canvas
                    )
            ) {
            Column(modifier = Modifier.fillMaxSize()) {
                FluentInlineNetworkBanner(
                    visible = errorMessage != null &&
                        errorMessage != dismissedBannerMessage &&
                        galleries.isNotEmpty(),
                    message = errorMessage.orEmpty(),
                    retryLabel = state.failedPage?.takeIf { it != page }?.let { "Retry Page $it" } ?: "Retry",
                    onRetry = { viewModel.fetchPage(state.failedPage ?: page, sort, forceNetwork = true) },
                    rescueLabel = if (canOfferIspBypassRescue) "Enable ISP Bypass" else null,
                    onRescue = if (canOfferIspBypassRescue) {
                        {
                            container.enableIspBypassAndRetry {
                                viewModel.fetchPage(state.failedPage ?: page, sort, forceNetwork = true)
                            }
                        }
                    } else null,
                    offlineLabel = if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                        "Open Offline ($offlineCount)"
                    } else null,
                    onOpenOffline = onOpenOfflineLibrary,
                    onDismiss = { dismissedBannerMessage = errorMessage }
                )

                FluentPullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = {
                        val refreshPage = if (settings.infiniteScrollHome) 1 else page
                        viewModel.fetchPage(refreshPage, sort, forceNetwork = true, isPull = true)
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                DirectionalContentTransition(
                    targetState = activePaneKey,
                    orderSelector = { (_, paneSort) -> paneSort.ordinal },
                    modifier = Modifier.fillMaxSize(),
                    label = "feedQuerySortTransition"
                ) { animatedPaneKey ->
                val (animatedQuery, animatedSort) = animatedPaneKey
                val isActivePane = animatedPaneKey == activePaneKey
                val paneSnapshot = remember(animatedPaneKey) { FeedSortPaneSnapshot() }
                val matchesLoaded = state.loadedQuery == animatedQuery && state.loadedSort == animatedSort
                if (isActivePane && matchesLoaded) {
                    paneSnapshot.galleries = galleries
                    paneSnapshot.loadedPage = state.loadedPage
                }
                val paneLoadedPage = if (isActivePane && matchesLoaded) {
                    state.loadedPage
                } else {
                    paneSnapshot.loadedPage
                }
                val isAwaitingPane = isActivePane && !matchesLoaded && errorMessage == null
                val paneGalleries = if (isActivePane) {
                    if (matchesLoaded) galleries else emptyList()
                } else {
                    paneSnapshot.galleries
                }
                val paneGridState = if (isActivePane) {
                    gridState
                } else {
                    rememberLazyGridState(
                        initialFirstVisibleItemIndex = viewModel.scrollTracker.currentIndex,
                        initialFirstVisibleItemScrollOffset = viewModel.scrollTracker.currentOffset
                    )
                }
                val paneFetching = if (isActivePane) {
                    isFetchingPage || isAwaitingPane
                } else {
                    false
                }
                val panePageKey = if (settings.infiniteScrollHome) {
                    "${animatedQuery}_${animatedSort.prefValue}_inf"
                } else {
                    "${animatedQuery}_${paneLoadedPage}_${animatedSort.prefValue}"
                }
                BookPageTurnStage(
                    pageKey = panePageKey,
                    pageDirection = pageDirection,
                    isLoadingPage = paneFetching,
                    loadingLabel = if (turningPage) {
                        "Turning to Page $requestedPage..."
                    } else {
                        "Loading..."
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    val removableClauses = remember(activeQuery) {
                        OnlineQueryCompiler.splitRemovableQueryClauses(activeQuery)
                    }
                    val hasRecovery = combinedRecoveryQuery != null ||
                        didYouMeanTags.isNotEmpty() ||
                        localMatches.isNotEmpty() ||
                        removableClauses.isNotEmpty()
                    when {
                        !isActivePane && paneGalleries.isEmpty() -> {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                        isAwaitingPane -> {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                        isActivePane && paneGalleries.isEmpty() && (errorMessage != null || (state.loadedOnce && !loading)) && hasRecovery -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 8.dp,
                                    bottom = 96.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                item(key = "recovery_header", span = { GridItemSpan(maxLineSpan) }) {
                                    FluentCard {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = if (errorMessage != null) "Online search unavailable" else "No exact online matches",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.textPrimary
                                            )
                                            Text(
                                                text = errorMessage
                                                    ?: "No online galleries matched \"$activeTitle\". Drop a filter chip, try a suggested tag, or open a matching downloaded gallery.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = fluent.textSecondary
                                            )
                                            if (removableClauses.isNotEmpty() && errorMessage == null) {
                                                Text(
                                                    text = "Active filters (tap × to drop and re-run):",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = fluent.textPrimary
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    removableClauses.forEach { clause ->
                                                        Surface(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .clickable {
                                                                    viewModel.replaceQueryAndFetch(
                                                                        newQuery = clause.remainingQuery,
                                                                        newTitle = clause.remainingQuery
                                                                    )
                                                                },
                                                            shape = RoundedCornerShape(10.dp),
                                                            color = fluent.surfaceElevated,
                                                            border = BorderStroke(1.dp, fluent.borderStrong)
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Text(
                                                                    text = clause.displayLabel,
                                                                    style = MaterialTheme.typography.labelMedium,
                                                                    color = fluent.textPrimary
                                                                )
                                                                Icon(
                                                                    painter = painterResource(Res.drawable.ic_close),
                                                                    contentDescription = "Remove ${clause.displayLabel}",
                                                                    tint = fluent.danger,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = {
                                                        if (errorMessage != null) {
                                                            viewModel.fetchPage(page, sort, forceNetwork = true)
                                                        } else {
                                                            onRefineSearch(activeQuery, sort)
                                                        }
                                                    },
                                                    shape = RoundedCornerShape(10.dp),
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = fluent.accent,
                                                        contentColor = fluent.onAccent
                                                    )
                                                ) {
                                                    Text(if (errorMessage != null) "Retry Online" else "Refine Search")
                                                }
                                                if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                                                    androidx.compose.material3.OutlinedButton(
                                                        onClick = onOpenOfflineLibrary,
                                                        shape = RoundedCornerShape(10.dp)
                                                    ) {
                                                        Text("Open Offline Library ($offlineCount)")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (combinedRecoveryQuery != null || didYouMeanTags.isNotEmpty()) {
                                    item(key = "did_you_mean_tags", span = { GridItemSpan(maxLineSpan) }) {
                                        FluentCard {
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Text(
                                                    text = "Did you mean...",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = fluent.textPrimary
                                                )
                                                if (combinedRecoveryQuery != null) {
                                                    Surface(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .clickable {
                                                                viewModel.replaceQueryAndFetch(
                                                                    newQuery = combinedRecoveryQuery.compiledQuery,
                                                                    newTitle = combinedRecoveryQuery.displayLabel
                                                                )
                                                            },
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = fluent.accent,
                                                        border = BorderStroke(1.dp, fluent.accent)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Icon(
                                                                painter = painterResource(Res.drawable.ic_search),
                                                                contentDescription = null,
                                                                tint = fluent.onAccent,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                            Text(
                                                                text = combinedRecoveryQuery.displayLabel,
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = fluent.onAccent,
                                                                maxLines = 2,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                            Icon(
                                                                painter = painterResource(Res.drawable.ic_arrow_forward),
                                                                contentDescription = null,
                                                                tint = fluent.onAccent,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                if (didYouMeanTags.isNotEmpty()) {
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        didYouMeanTags.forEach { tag ->
                                                            val badgeLabel = OnlineQueryCompiler.typeBadgeLabel(tag.type)
                                                            val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                                                            Surface(
                                                                modifier = Modifier
                                                                    .clip(RoundedCornerShape(10.dp))
                                                                    .clickable {
                                                                        viewModel.replaceQueryAndFetch(
                                                                            newQuery = OnlineQueryCompiler.formatTagForApiV2(
                                                                                tag = tag,
                                                                                excluded = false
                                                                            ),
                                                                            newTitle = tag.name
                                                                        )
                                                                    },
                                                                shape = RoundedCornerShape(10.dp),
                                                                color = fluent.accentContainer,
                                                                border = BorderStroke(1.dp, fluent.accent)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                                ) {
                                                                    Text(
                                                                        text = badgeLabel,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = fluent.accent
                                                                    )
                                                                    Text(
                                                                        text = tag.name,
                                                                        style = MaterialTheme.typography.labelLarge,
                                                                        color = fluent.textPrimary
                                                                    )
                                                                    if (countLabel.isNotEmpty()) {
                                                                        Text(
                                                                            text = countLabel,
                                                                            style = MaterialTheme.typography.labelSmall,
                                                                            color = fluent.textTertiary
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (localMatches.isNotEmpty()) {
                                    item(key = "local_matches_header", span = { GridItemSpan(maxLineSpan) }) {
                                        Text(
                                            text = "Matching Downloaded Galleries (${localMatches.size})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.textSecondary,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                    }
                                    items(
                                        items = localMatches,
                                        key = { "local_recovery_${it.id}_${it.localFolderPath.orEmpty()}" },
                                        contentType = { "gallery_card" }
                                    ) { localSummary ->
                                        val offlineRec = offlineRecords[localSummary.id]
                                        val savedResume = resumeById[localSummary.id] ?: 0
                                        FluentGalleryCard(
                                            gallery = localSummary,
                                            showTitles = settings.showTitles,
                                            enableSharedCover = false,
                                            isDownloaded = true,
                                            localCoverPath = offlineRec?.coverFile?.toString() ?: localSummary.thumbnailUrl,
                                            resumePage = savedResume,
                                            isHiddenForPeek = contextMenuTarget?.matchesCard(localSummary.id, localSummary.localFolderPath) == true,
                                            onResumeClick = if (onOpenReaderDirect != null) {
                                                {
                                                    val lp = localSummary.localFolderPath ?: offlineRec?.directory?.toString()
                                                    onOpenReaderDirect(localSummary.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                                }
                                            } else null,
                                            onLongClickWithBounds = { bounds ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val lp = localSummary.localFolderPath ?: offlineRec?.directory?.toString()
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = localSummary,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = lp,
                                                    isDownloaded = true,
                                                    localCoverPath = offlineRec?.coverFile?.toString() ?: localSummary.thumbnailUrl,
                                                    isFavorite = localSummary.id in favIdsSet,
                                                    resumePage = savedResume,
                                                    showTitles = settings.showTitles
                                                )
                                            },
                                            onClick = { onOpenGallery(localSummary) }
                                        )
                                    }
                                }
                            }
                        }
                        isActivePane && errorMessage != null && paneGalleries.isEmpty() -> {
                            FluentEmptyState(
                                title = "Search failed",
                                subtitle = errorMessage,
                                actionLabel = "Retry",
                                emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                onAction = { viewModel.fetchPage(page, sort, forceNetwork = true) },
                                secondaryActionLabel = if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                                    "Open Offline Library ($offlineCount)"
                                } else null,
                                onSecondaryAction = onOpenOfflineLibrary,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        paneGalleries.isEmpty() -> {
                            if (isActivePane && state.loadedOnce && !loading) {
                                FluentEmptyState(
                                    title = "No matching galleries",
                                    subtitle = "Try refining your query or removing restrictive tag filters.",
                                    actionLabel = "Refine Search",
                                    emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY,
                                    onAction = { onRefineSearch(activeQuery, sort) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = paneGridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 4.dp,
                                    bottom = (if (totalPages > 1) 112.dp else 96.dp) + navBarInset
                                ),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(paneGalleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                    val effectiveAvoided = state.effectiveAvoidedTagIds
                                    val hasAvoided = effectiveAvoided.isNotEmpty() &&
                                        gallery.tags.allTags.any { it.id in effectiveAvoided }
                                    val offlineRec = offlineRecords[gallery.id]
                                    val savedResume = resumeById[gallery.id] ?: 0
                                    val avoidedRevealed = gallery.id in revealedIds
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        enableSharedCover = isActivePane,
                                        isAvoided = hasAvoided,
                                        avoidedRevealed = avoidedRevealed,
                                        onRevealAvoided = {
                                            if (isActivePane) revealedIds = revealedIds + gallery.id
                                        },
                                        isDownloaded = offlineRec != null,
                                        localCoverPath = offlineRec?.coverFile?.toString(),
                                        resumePage = savedResume,
                                        isHiddenForPeek = isActivePane && contextMenuTarget?.matchesCard(gallery.id) == true,
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                if (isActivePane) {
                                                    val lp = offlineRec?.directory?.toString()
                                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            }
                                        } else null,
                                        onLongClickWithBounds = { bounds ->
                                            if (isActivePane) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val lp = offlineRec?.directory?.toString() ?: gallery.localFolderPath
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = gallery,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = lp,
                                                    isDownloaded = offlineRec != null,
                                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                                    isFavorite = gallery.id in favIdsSet,
                                                    resumePage = savedResume,
                                                    showTitles = settings.showTitles,
                                                    isAvoided = hasAvoided,
                                                    avoidedRevealed = avoidedRevealed
                                                )
                                            }
                                        },
                                        onClick = {
                                            if (isActivePane) onOpenGallery(gallery)
                                        }
                                    )
                                }
                                if (isActivePane && settings.infiniteScrollHome && (state.appendingNextPage || state.appendErrorMessage != null)) {
                                    item(
                                        key = "feedsub_infinite_footer",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "infinite_footer"
                                    ) {
                                        FluentInfiniteScrollFooter(
                                            loading = state.appendingNextPage,
                                            nextPage = state.page + 1,
                                            totalPages = totalPages,
                                            errorMessage = state.appendErrorMessage,
                                            onRetry = {
                                                viewModel.fetchPage(
                                                    targetPage = state.page + 1,
                                                    targetSort = sort,
                                                    forceNetwork = true,
                                                    append = true
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
            }
            }
            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = backdropState,
                container = container,
                onDismiss = { contextMenuTarget = null },
                onReadNow = { gId, pageNum, lp -> onOpenReaderDirect?.invoke(gId, pageNum, lp) },
                onOpenDetail = onOpenGallery,
                onFindSimilar = onOpenRelated,
                onSearchArtist = { tagQuery, label ->
                    viewModel.replaceQueryAndFetch(tagQuery, label)
                },
                onFavoriteChanged = { gId, nowFav ->
                    favIdsSet = if (nowFav) favIdsSet + gId else favIdsSet - gId
                },
                bottomSafeInset = 76.dp + navBarInset
            )
            }
        }

        val reduceMotion = LocalReduceMotion.current
        val showFullPager = !settings.infiniteScrollHome && totalPages > 1 && (galleries.isNotEmpty() || turningPage) && contextMenuTarget == null
        val showCompactInfinitePill = settings.infiniteScrollHome && totalPages > 1 && galleries.isNotEmpty() && fabVisible && !anyOverlayActive
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .renderAboveSharedCoverOverlay(zIndex = 2f)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(
                    start = FloatingOverlayHorizontalMargin,
                    end = FloatingOverlayHorizontalMargin,
                    bottom = FloatingChildOverlayBottomOffset
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FloatingOverlayClusterGap)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .animateBottomChromeSlide(),
                contentAlignment = if (showCompactInfinitePill) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showFullPager,
                    enter = if (reduceMotion) fadeIn(tween(120)) else {
                        fadeIn(tween(240, easing = SmoothOutEasing)) +
                            slideInVertically(tween(320, easing = SmoothOutEasing)) { it }
                    },
                    exit = if (reduceMotion) fadeOut(tween(100)) else {
                        fadeOut(tween(200, easing = SmoothOutEasing)) +
                            slideOutVertically(tween(260, easing = SmoothOutEasing)) { it }
                    }
                ) {
                    ErgonomicPageSwitcher(
                        currentPage = page,
                        totalPages = totalPages,
                        onSelectPage = { p -> viewModel.fetchPage(p, sort) },
                        onOpenJumpSheet = { showJumpSheet = true },
                        compactForHostFab = true,
                        fillCapsuleWidth = true,
                        isLoading = loading || turningPage,
                        loadedPage = state.loadedPage.coerceAtLeast(1)
                    )
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showCompactInfinitePill,
                    enter = if (reduceMotion) fadeIn(tween(120)) else {
                        fadeIn(tween(200, easing = SmoothOutEasing)) +
                            slideInVertically(tween(240, easing = SmoothOutEasing)) { it }
                    },
                    exit = if (reduceMotion) fadeOut(tween(100)) else {
                        fadeOut(tween(160, easing = SmoothOutEasing)) +
                            slideOutVertically(tween(200, easing = SmoothOutEasing)) { it }
                    }
                ) {
                    CompactInfinitePageIndicatorPill(
                        currentPage = page,
                        totalPages = totalPages,
                        onClick = { showJumpSheet = true }
                    )
                }
            }

            FloatingMonetActionButton(
                visible = fabVisible && contextMenuTarget == null,
                iconRes = Res.drawable.ic_search,
                contentDescription = "Refine search",
                hiddenForOverlay = showQuickFabMenu,
                onLongClickWithBounds = if (onOpenManageTags != null || onOpenHistory != null || onOpenGalleryById != null) {
                    { fabBounds ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        quickFabBounds = fabBounds
                        showQuickFabMenu = true
                        scope.launch {
                            quickFabClipboardCode = readSafeClipboardGalleryCode()
                        }
                    }
                } else null,
                modifier = Modifier.animateEndFabSlide(),
                onClick = { onRefineSearch(activeQuery, sort) }
            )
        }

        QuickSearchFabMenuOverlay(
            visible = showQuickFabMenu,
            backdropState = backdropState,
            clipboardCode = quickFabClipboardCode,
            onDismiss = { showQuickFabMenu = false },
            onOpenFilterTags = { onOpenManageTags?.invoke() },
            onOpenHistory = { onOpenHistory?.invoke() },
            onOpenCodeDialog = { showJumpToCodeDialog = true },
            fabBoundsInRoot = quickFabBounds,
            bottomSafeInset = 76.dp + navBarInset,
            isSessionLocked = isSessionLocked
        )
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById?.invoke(code) },
        isSessionLocked = isSessionLocked
    )

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = page,
            totalPages = totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> viewModel.fetchPage(p, sort) }
        )
    }
}
