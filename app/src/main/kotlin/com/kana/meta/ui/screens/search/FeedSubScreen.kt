package com.kana.meta.ui.screens.search

import android.content.res.Configuration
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
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import java.io.IOException
import java.util.Locale
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.CombinedQuerySuggestion
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.OnlineRecoveryResult
import com.kana.meta.core.policy.PaginatedFeedKeyPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FloatingChildOverlayBottomOffset
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FloatingOverlayClusterGap
import com.kana.meta.ui.components.FloatingOverlayHorizontalMargin
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInfiniteScrollFooter
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LocalSharedCoverClearer
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.ProvideLucianArcOverlay
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.theme.LucianMotionTokens
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class FeedSubUiState(
    val activeQuery: String = "",
    val loadedQuery: String = "",
    val activeDisplayTitle: String = "",
    val sort: SortType = SortType.RECENT_ALL_TIME,
    val loadedSort: SortType = SortType.RECENT_ALL_TIME,
    val loadedLanguage: Language = Language.ALL,
    val galleries: ImmutableList<GallerySummary> = persistentListOf(),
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
    val errorMessage: String? = null,
    val isRateLimitedError: Boolean = false,
    val failedPage: Int? = null,
    val failedSort: SortType? = null,
    val bypassedAvoidedTagNames: ImmutableList<String> = persistentListOf(),
    val effectiveAvoidedTagIds: Set<Int> = emptySet(),
    val bypassGlobalLanguage: Boolean = false,
    val bypassGlobalAvoidedTags: Boolean = false
)

class FeedSubViewModel(
    private val container: MetaContainer,
    initialQuery: String,
    initialSort: SortType,
    initialDisplayTitle: String = initialQuery
) : ViewModel() {

    private val _state = MutableStateFlow(
        FeedSubUiState(
            activeQuery = initialQuery,
            loadedQuery = initialQuery,
            activeDisplayTitle = initialDisplayTitle.ifBlank { initialQuery },
            sort = initialSort,
            loadedSort = initialSort,
            loadedLanguage = OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                rawQuery = initialQuery,
                configuredFeedLanguage = container.settingsStore.current.feedLanguage,
                applyGlobalFeedLanguage = !container.settingsStore.current.ignoreOtherTagsOnClick
            )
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
                                    .toImmutableList()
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

    fun dismissError() {
        _state.update { it.copy(errorMessage = null, isRateLimitedError = false, failedPage = null, failedSort = null) }
    }

    fun retryFailedRequest() {
        val snap = _state.value
        fetchPage(
            targetPage = snap.failedPage ?: snap.page,
            targetSort = snap.failedSort ?: snap.sort,
            forceNetwork = true
        )
    }

    fun selectSort(newSort: SortType) {
        if (_state.value.sort == newSort && _state.value.loadedOnce && _state.value.errorMessage == null) return
        _state.update { it.copy(sort = newSort, errorMessage = null, isRateLimitedError = false, failedPage = null, failedSort = null) }
        requestScrollToTop(ScrollTopDispatchMode.SNAP)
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
                galleries = persistentListOf(),
                combinedRecoveryQuery = null,
                didYouMeanTags = persistentListOf(),
                localMatches = persistentListOf(),
                page = 1,
                requestedPage = 1,
                errorMessage = null,
                isRateLimitedError = false
            )
        }
        requestScrollToTop(ScrollTopDispatchMode.SNAP)
        fetchPage(targetPage = 1, targetSort = targetSort, forceNetwork = false)
    }

    fun bypassGlobalLanguageAndFetch() {
        if (_state.value.bypassGlobalLanguage) return
        _state.update {
            it.copy(
                bypassGlobalLanguage = true,
                galleries = persistentListOf(),
                combinedRecoveryQuery = null,
                didYouMeanTags = persistentListOf(),
                localMatches = persistentListOf(),
                page = 1,
                requestedPage = 1,
                errorMessage = null,
                isRateLimitedError = false
            )
        }
        requestScrollToTop(ScrollTopDispatchMode.SNAP)
        fetchPage(targetPage = 1, targetSort = _state.value.sort, forceNetwork = false)
    }

    fun bypassGlobalAvoidedTagsAndFetch() {
        if (_state.value.bypassGlobalAvoidedTags) return
        _state.update {
            it.copy(
                bypassGlobalAvoidedTags = true,
                galleries = persistentListOf(),
                combinedRecoveryQuery = null,
                didYouMeanTags = persistentListOf(),
                localMatches = persistentListOf(),
                page = 1,
                requestedPage = 1,
                errorMessage = null,
                isRateLimitedError = false
            )
        }
        requestScrollToTop(ScrollTopDispatchMode.SNAP)
        fetchPage(targetPage = 1, targetSort = _state.value.sort, forceNetwork = false)
    }

    private suspend fun computeRecoverySuggestions(
        rawQuery: String
    ): Pair<OnlineRecoveryResult, ImmutableList<GallerySummary>> {
        val recovery = try {
            OnlineQueryCompiler.buildZeroResultRecovery(
                rawQuery = rawQuery,
                tagSearchIndex = container.tagSearchIndex,
                limit = 6
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            OnlineRecoveryResult(combinedQuery = null, suggestedTags = emptyList())
        }
        val locals = try {
            container.gallerySearchIndex.searchDownloadedSummaries(
                query = rawQuery,
                limit = 12
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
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
        if (append) {
            if (cur.appendingNextPage || cur.loading || targetPage <= cur.page) {
                return
            }
        } else if (!forceNetwork &&
            !isPull &&
            cur.loadedOnce &&
            targetPage == cur.loadedPage &&
            targetSort == cur.loadedSort &&
            cur.activeQuery == cur.loadedQuery &&
            cur.galleries.isNotEmpty()
        ) {
            if (fetchJob?.isActive == true ||
                cur.loading ||
                cur.turningPage ||
                cur.refreshing ||
                cur.appendingNextPage ||
                cur.page != cur.loadedPage ||
                cur.requestedPage != cur.loadedPage ||
                cur.appendErrorMessage != null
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
        fetchJob?.cancel()
        val currentQuery = cur.activeQuery
        val bypassGlobalLang = cur.bypassGlobalLanguage
        val bypassGlobalAvoided = cur.bypassGlobalAvoidedTags
        val prevPage = cur.loadedPage
        val dir = if (targetPage >= prevPage) 1 else -1
        fetchJob = viewModelScope.launch {
            val snap = container.settingsStore.current
            val titleType = snap.titleType
            val applyAvoidedRemoval = snap.removeAvoidedGalleries && !snap.ignoreOtherTagsOnClick && !bypassGlobalAvoided
            val positiveExplicitNames = OnlineQueryCompiler.extractPositiveExplicitTagNames(currentQuery)
            val allAvoidedTags = try {
                container.database.getAvoidedTags(includeOnline = snap.useAccountTags)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            val bypassedNames = ArrayList<String>()
            val activeAvoidedIds = HashSet<Int>()
            for (av in allAvoidedTags) {
                val lowerName = av.name.trim().lowercase(Locale.ROOT)
                if (lowerName.isNotEmpty() && lowerName in positiveExplicitNames) {
                    bypassedNames.add(av.name)
                } else {
                    activeAvoidedIds.add(av.id)
                }
            }
            val bypassedImmutable = bypassedNames.distinct().toImmutableList()

            val effectiveFeedLanguage = if (bypassGlobalLang) {
                Language.ALL
            } else {
                OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                    rawQuery = currentQuery,
                    configuredFeedLanguage = snap.feedLanguage,
                    applyGlobalFeedLanguage = !snap.ignoreOtherTagsOnClick
                )
            }
            val effectiveQuery = buildString {
                append(currentQuery)
                effectiveFeedLanguage.queryTag?.let { langClause ->
                    append(' ').append(langClause)
                }
            }.trim()

            val extraGlobalTags = if (!snap.ignoreOtherTagsOnClick) {
                try {
                    container.database.getFilteredTags(includeAvoided = applyAvoidedRemoval)
                        .filterNot { tag ->
                            val lower = tag.name.trim().lowercase(Locale.ROOT)
                            lower in positiveExplicitNames ||
                                (tag.status == TagStatus.AVOIDED && (!applyAvoidedRemoval || tag.id !in activeAvoidedIds))
                        }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
            } else {
                emptyList()
            }
            val tagSig = if (extraGlobalTags.isNotEmpty()) {
                ApiCachePolicy.buildTagFilterSignature(extraGlobalTags, applyAvoidedRemoval)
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
                currentQuery == prevSnapshot.loadedQuery &&
                targetPage == prevSnapshot.loadedPage &&
                targetSort == prevSnapshot.loadedSort &&
                effectiveFeedLanguage == prevSnapshot.loadedLanguage
            val shouldScrollTop = !append
            val scrollTopMode = if (isPull || isSameContextRefresh) {
                ScrollTopDispatchMode.ANIMATE
            } else {
                ScrollTopDispatchMode.SNAP
            }
            if (!forceNetwork && cached.freshness == CacheFreshness.FRESH && cached.value != null) {
                val rawIncoming = cached.value.galleries
                    .distinctBy { it.id }
                    .map { it.withPreferredTitle(titleType) }
                val incoming = if (applyAvoidedRemoval && activeAvoidedIds.isNotEmpty()) {
                    rawIncoming.filterNot { g -> g.tags.hasAnyId(activeAvoidedIds) }
                } else {
                    rawIncoming
                }
                val (recovery, localHits) = if (!append && incoming.isEmpty()) {
                    computeRecoverySuggestions(currentQuery)
                } else {
                    OnlineRecoveryResult(null, emptyList()) to persistentListOf<GallerySummary>()
                }
                withContext(Dispatchers.IO) {
                    container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", incoming, retainExisting = append)
                }
                _state.update { prev ->
                    val merged = if (append) {
                        PaginatedFeedKeyPolicy.deduplicatePreservingOrder(
                            existing = prev.galleries,
                            incoming = incoming,
                            append = true,
                            idOf = { it.id }
                        ).toImmutableList()
                    } else {
                        incoming.toImmutableList()
                    }
                    prev.copy(
                        loadedQuery = currentQuery,
                        sort = targetSort,
                        loadedSort = targetSort,
                        loadedLanguage = effectiveFeedLanguage,
                        galleries = merged,
                        combinedRecoveryQuery = if (append) prev.combinedRecoveryQuery else recovery.combinedQuery,
                        didYouMeanTags = if (append) prev.didYouMeanTags else recovery.suggestedTags.toImmutableList(),
                        localMatches = if (append) prev.localMatches else localHits,
                        page = cached.value.page,
                        loadedPage = cached.value.page,
                        requestedPage = cached.value.page,
                        pageDirection = dir,
                        totalPages = cached.value.totalPages.coerceAtLeast(1),
                        errorMessage = null,
                        isRateLimitedError = false,
                        failedPage = null,
                        failedSort = null,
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
                if (shouldScrollTop) {
                    requestScrollToTop(scrollTopMode)
                }
                return@launch
            }
            val isPageTurn = !isPull &&
                !append &&
                !isSameContextRefresh &&
                prevSnapshot.loadedOnce &&
                prevSnapshot.galleries.isNotEmpty() &&
                targetPage != prevSnapshot.loadedPage &&
                targetSort == prevSnapshot.loadedSort &&
                currentQuery == prevSnapshot.loadedQuery &&
                effectiveFeedLanguage == prevSnapshot.loadedLanguage
            val showInlineRefresh = (isPull || (forceNetwork && isSameContextRefresh)) &&
                prevSnapshot.galleries.isNotEmpty()
            _state.update {
                it.copy(
                    sort = targetSort,
                    page = if (isPageTurn) targetPage else it.page,
                    requestedPage = targetPage,
                    pageDirection = dir,
                    turningPage = isPageTurn,
                    loading = !showInlineRefresh && !append,
                    refreshing = showInlineRefresh,
                    appendingNextPage = append,
                    appendErrorMessage = null,
                    errorMessage = if (append) it.errorMessage else null,
                    isRateLimitedError = if (append) it.isRateLimitedError else false,
                    failedPage = if (append) it.failedPage else null,
                    failedSort = if (append) it.failedSort else null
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
                withContext(NonCancellable + Dispatchers.IO) {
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
                val rawIncoming = feed.galleries.distinctBy { it.id }
                val incoming = if (applyAvoidedRemoval && activeAvoidedIds.isNotEmpty()) {
                    rawIncoming.filterNot { g -> g.tags.hasAnyId(activeAvoidedIds) }
                } else {
                    rawIncoming
                }
                val (recovery, localHits) = if (!append && incoming.isEmpty()) {
                    computeRecoverySuggestions(currentQuery)
                } else {
                    OnlineRecoveryResult(null, emptyList()) to persistentListOf<GallerySummary>()
                }
                withContext(Dispatchers.IO) {
                    container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", incoming, retainExisting = append)
                }
                _state.update { prev ->
                    val merged = if (append) {
                        PaginatedFeedKeyPolicy.deduplicatePreservingOrder(
                            existing = prev.galleries,
                            incoming = incoming,
                            append = true,
                            idOf = { it.id }
                        ).toImmutableList()
                    } else {
                        incoming.toImmutableList()
                    }
                    prev.copy(
                        loadedQuery = currentQuery,
                        sort = targetSort,
                        loadedSort = targetSort,
                        loadedLanguage = effectiveFeedLanguage,
                        galleries = merged,
                        combinedRecoveryQuery = if (append) prev.combinedRecoveryQuery else recovery.combinedQuery,
                        didYouMeanTags = if (append) prev.didYouMeanTags else recovery.suggestedTags.toImmutableList(),
                        localMatches = if (append) prev.localMatches else localHits,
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
                        errorMessage = null,
                        isRateLimitedError = false,
                        failedPage = null,
                        failedSort = null,
                        bypassedAvoidedTagNames = bypassedImmutable,
                        effectiveAvoidedTagIds = activeAvoidedIds
                    )
                }
                if (shouldScrollTop) {
                    requestScrollToTop(scrollTopMode)
                }
            }.onFailure { err ->
                val isRateLimited = isRateLimitError(err)
                val isAnonymous = isAnonymousAccount()
                if (isTransportNetworkError(err)) {
                    container.maybeAutoEnableIspBypassOnError(err)
                }
                val stale = cached.value
                if (stale != null) {
                    val rawIncoming = stale.galleries
                        .distinctBy { it.id }
                        .map { it.withPreferredTitle(titleType) }
                    val incoming = if (applyAvoidedRemoval && activeAvoidedIds.isNotEmpty()) {
                        rawIncoming.filterNot { g -> g.tags.hasAnyId(activeAvoidedIds) }
                    } else {
                        rawIncoming
                    }
                    _state.update { prev ->
                        val merged = if (append) {
                            PaginatedFeedKeyPolicy.deduplicatePreservingOrder(
                                existing = prev.galleries,
                                incoming = incoming,
                                append = true,
                                idOf = { it.id }
                            ).toImmutableList()
                        } else {
                            incoming.toImmutableList()
                        }
                        prev.copy(
                            loadedQuery = currentQuery,
                            sort = targetSort,
                            loadedSort = targetSort,
                            loadedLanguage = effectiveFeedLanguage,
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
                            errorMessage = null,
                            isRateLimitedError = false,
                            failedPage = null,
                            failedSort = null,
                            bypassedAvoidedTagNames = bypassedImmutable,
                            effectiveAvoidedTagIds = activeAvoidedIds
                        )
                    }
                    if (shouldScrollTop) {
                        requestScrollToTop(scrollTopMode)
                    }
                    if (isRateLimited) {
                        val pillMsg = if (isAnonymous) {
                            "Rate limited · Sign in or add API key in Settings for 2× limits"
                        } else {
                            "Rate limited · Showing cached page"
                        }
                        container.statusFeedback.show(pillMsg, 2400L)
                    } else {
                        container.statusFeedback.show("Offline · showing cached results")
                    }
                } else if (append) {
                    val rawFriendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network connection or VPN.")
                    val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
                    _state.update { prev ->
                        prev.copy(
                            loading = false,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = friendly
                        )
                    }
                } else {
                    val rawFriendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network connection or VPN.")
                    val friendly = if (isRateLimited) formatRateLimitMessage(rawFriendly, isAnonymous) else rawFriendly
                    val hadItems = _state.value.galleries.isNotEmpty()
                    val (recovery, localHits) = if (hadItems) {
                        OnlineRecoveryResult(null, emptyList()) to persistentListOf()
                    } else {
                        computeRecoverySuggestions(currentQuery)
                    }
                    _state.update { prev ->
                        val revertedPage = if (prev.loadedOnce && prev.galleries.isNotEmpty()) prev.loadedPage else 1
                        val revertedSort = if (prev.loadedOnce && prev.galleries.isNotEmpty()) prev.loadedSort else targetSort
                        prev.copy(
                            sort = revertedSort,
                            page = revertedPage,
                            requestedPage = revertedPage,
                            combinedRecoveryQuery = if (hadItems) prev.combinedRecoveryQuery else recovery.combinedQuery,
                            didYouMeanTags = if (hadItems) prev.didYouMeanTags else recovery.suggestedTags.toImmutableList(),
                            localMatches = if (hadItems) prev.localMatches else localHits,
                            loading = false,
                            loadedOnce = true,
                            turningPage = false,
                            refreshing = false,
                            appendingNextPage = false,
                            appendErrorMessage = null,
                            errorMessage = friendly,
                            isRateLimitedError = isRateLimited,
                            failedPage = targetPage,
                            failedSort = targetSort
                        )
                    }
                    if (hadItems) {
                        container.statusFeedback.show(friendly, 2200L)
                    }
                }
            }
        }
    }

    private fun isRateLimitError(err: Throwable): Boolean {
        return when (err) {
            is MetaApiException -> err.statusCode == 429 || err.apiError is MetaApiError.RateLimited
            is NhentaiApi.RateLimitException -> true
            is NhentaiApi.HttpStatusException -> err.code == 429
            else -> false
        }
    }

    private fun isTransportNetworkError(err: Throwable): Boolean {
        return when (err) {
            is MetaApiException -> err.statusCode == null && err.apiError is MetaApiError.NetworkTransport
            is NhentaiApi.HttpStatusException -> false
            is IOException -> true
            else -> false
        }
    }

    private fun isAnonymousAccount(): Boolean {
        return !container.loginManager.accountState.value.canSyncFavorites &&
            container.authStore.getAuthorizationHeader() == null
    }

    private fun formatRateLimitMessage(baseFriendly: String, isAnonymous: Boolean): String {
        if (!isAnonymous) return baseFriendly
        if (baseFriendly.contains("2×") ||
            baseFriendly.contains("2x", ignoreCase = true) ||
            baseFriendly.contains("Sign in", ignoreCase = true)
        ) {
            return baseFriendly
        }
        return "$baseFriendly Sign in or add an API key in Settings for 2× higher rate limits."
    }

    class Factory(
        private val container: MetaContainer,
        private val query: String,
        private val initialSort: SortType,
        private val displayTitle: String = query
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FeedSubViewModel(container, query, initialSort, displayTitle) as T
        }
    }
}

private class FeedSortPaneSnapshot(
    var galleries: ImmutableList<GallerySummary> = persistentListOf(),
    var loadedPage: Int = 0,
    var loadedQuery: String = "",
    var loadedSort: SortType = SortType.RECENT_ALL_TIME,
    var loadedLanguage: Language = Language.ALL
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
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
    onOpenGalleryById: ((Int) -> Unit)? = null,
    onOpenManageTags: () -> Unit = {},
    onOpenHistory: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val clearSharedCover = LocalSharedCoverClearer.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val previousChained by container.previousChainedSearch.collectAsState()
    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
    val canOfferIspBypassRescue = !settings.ispBypassEnabled && !isVpnActive
    val offlineCount by container.localLibraryIndex.itemCount.collectAsState()
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var revealedAvoidedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showQuickSearchMenu by remember { mutableStateOf(false) }
    var quickClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var showJumpCodeDialog by remember { mutableStateOf(false) }

    val favRefreshScope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        favIdsSnapshot = try {
            container.database.getAllFavoriteIds().toSet()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptySet()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        favRefreshScope.launch {
            favIdsSnapshot = try {
                container.database.getAllFavoriteIds().toSet()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                favIdsSnapshot
            }
        }
    }
    val viewModel: FeedSubViewModel = viewModel(
        factory = FeedSubViewModel.Factory(container, query, initialSort, displayTitle)
    )
    val state by viewModel.state.collectAsState()
    val scrollCommand by viewModel.scrollCommand.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain.coerceIn(1, 8) else settings.colPortMain.coerceIn(1, 6))

    var showJumpSheet by remember { mutableStateOf(false) }
    var fabVisible by remember { mutableStateOf(true) }
    var floatInRevealActive by remember { mutableStateOf(false) }
    LaunchedEffect(floatInRevealActive, state.galleries.isNotEmpty()) {
        if (floatInRevealActive && state.galleries.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }

    val gridState = rememberDeterministicGridState(
        tracker = viewModel.scrollTracker,
        command = scrollCommand,
        datasetVersion = listOf(state.loadedQuery, state.loadedPage, state.loadedSort, state.loadedLanguage)
    )

    LaunchedEffect(Unit) {
        viewModel.ensureInitialized()
    }

    val committedFeedKey = remember(state.loadedPage, state.loadedSort, state.loadedQuery, state.loadedLanguage) {
        listOf(state.loadedPage, state.loadedSort, state.loadedQuery, state.loadedLanguage)
    }
    var lastCommittedFeedKey by remember { mutableStateOf(committedFeedKey) }
    LaunchedEffect(committedFeedKey) {
        if (committedFeedKey != lastCommittedFeedKey) {
            lastCommittedFeedKey = committedFeedKey
            clearSharedCover()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            container.feedThumbnailPrefetcher.cancelScope("feed_sub")
        }
    }

    val lookaheadCount = maxOf(8, columns * 3)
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
        snapshotFlow {
            (gridState.firstVisibleItemIndex.toLong() shl 32) or
                (gridState.firstVisibleItemScrollOffset.toLong() and 0xFFFF_FFFFL)
        }
            .distinctUntilChanged()
            .collect { packed ->
                val idx = (packed ushr 32).toInt()
                val off = (packed and 0xFFFF_FFFFL).toInt()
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

    val backdropState = rememberContentBackdropState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val cardPeekMounted = contextMenuTarget != null || backdropState.hasPeekingCard
    val anyOverlayActive = cardPeekMounted || showQuickSearchMenu || backdropState.isOverlayMounted
    val navBarInset = rememberMainShellNavBarInset()

    ProvideLucianArcOverlay(
        bottomClearanceDp = navBarInset + 24.dp,
        modifier = Modifier.fillMaxSize()
    ) {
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
                            showQuickSearchMenu = false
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
                            iconRes = R.drawable.ic_arrow_back,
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
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Tag",
                                            rawValue = activeTitle,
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
                                    painter = painterResource(R.drawable.ic_search),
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
                                        painter = painterResource(R.drawable.ic_arrow_back),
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

                    var lastBypassedLabel by remember { mutableStateOf("") }
                    val currentBypassedLabel = remember(state.bypassedAvoidedTagNames) {
                        state.bypassedAvoidedTagNames.joinToString(", ")
                    }
                    if (currentBypassedLabel.isNotEmpty()) {
                        lastBypassedLabel = currentBypassedLabel
                    }
                    FluentExpandableSection(
                        visible = state.bypassedAvoidedTagNames.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 3.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = fluent.accentContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "Showing requested avoided tag: ${currentBypassedLabel.ifEmpty { lastBypassedLabel }} (global filter bypassed for this search)",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    val offerIspRescue = canOfferIspBypassRescue && !state.isRateLimitedError
                    FluentInlineNetworkBanner(
                        visible = errorMessage != null && galleries.isNotEmpty(),
                        message = errorMessage.orEmpty(),
                        onRetry = { viewModel.retryFailedRequest() },
                        retryLabel = state.failedPage?.takeIf { it != page }?.let { "Retry Page $it" } ?: "Retry",
                        rescueLabel = if (offerIspRescue) "Enable ISP Bypass" else null,
                        onRescue = if (offerIspRescue) {
                            {
                                container.enableIspBypassAndRetry {
                                    viewModel.retryFailedRequest()
                                }
                            }
                        } else null,
                        offlineLabel = if (offlineCount > 0 && onOpenOfflineLibrary != null) "Open Offline ($offlineCount)" else null,
                        onOpenOffline = if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                            {
                                viewModel.dismissError()
                                onOpenOfflineLibrary()
                            }
                        } else null,
                        onDismiss = { viewModel.dismissError() }
                    )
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
                            blurRadius = if (cardPeekMounted) 6.dp else 5.dp,
                            canvasColor = fluent.canvas
                        )
                ) {
                    FluentPullToRefreshBox(
                        isRefreshing = refreshing,
                        onRefresh = {
                            val targetPage = if (settings.infiniteScrollHome) 1 else page
                            viewModel.fetchPage(
                                targetPage = targetPage,
                                targetSort = sort,
                                forceNetwork = true,
                                isPull = true
                            )
                        },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        DirectionalContentTransition(
                            targetState = activePaneKey,
                            orderSelector = { (_, paneSort) -> paneSort.ordinal },
                            modifier = Modifier.fillMaxSize(),
                            label = "feedQuerySortTransition"
                        ) { animatedPaneKey ->
                            val (animatedQuery, animatedSort) = animatedPaneKey
                            val isActivePane = animatedPaneKey == activePaneKey
                            val paneSnapshot = remember(animatedPaneKey) {
                                FeedSortPaneSnapshot(
                                    loadedQuery = animatedQuery,
                                    loadedSort = animatedSort,
                                    loadedLanguage = state.loadedLanguage
                                )
                            }
                            val matchesLoaded = state.loadedQuery == animatedQuery && state.loadedSort == animatedSort
                            if (isActivePane && matchesLoaded) {
                                paneSnapshot.galleries = galleries
                                paneSnapshot.loadedPage = state.loadedPage
                                paneSnapshot.loadedQuery = state.loadedQuery
                                paneSnapshot.loadedSort = state.loadedSort
                                paneSnapshot.loadedLanguage = state.loadedLanguage
                            }
                            val paneLoadedPage = if (isActivePane && matchesLoaded) {
                                state.loadedPage
                            } else {
                                paneSnapshot.loadedPage
                            }
                            val paneLoadedQuery = if (isActivePane && matchesLoaded) {
                                state.loadedQuery
                            } else {
                                paneSnapshot.loadedQuery
                            }
                            val paneLoadedSort = if (isActivePane && matchesLoaded) {
                                state.loadedSort
                            } else {
                                paneSnapshot.loadedSort
                            }
                            val paneLoadedLanguage = if (isActivePane && matchesLoaded) {
                                state.loadedLanguage
                            } else {
                                paneSnapshot.loadedLanguage
                            }
                            val isAwaitingPane = isActivePane && !matchesLoaded && errorMessage == null
                            val paneGalleries = if (isActivePane) {
                                if (matchesLoaded) galleries else persistentListOf()
                            } else {
                                paneSnapshot.galleries
                            }
                            val uniquePaneGalleries = remember(paneGalleries) {
                                paneGalleries.distinctBy { it.id }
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
                            val settledKey = if (settings.infiniteScrollHome) {
                                "${paneLoadedQuery}_${paneLoadedSort.prefValue}_${paneLoadedLanguage.ordinal}_infinite"
                            } else {
                                "${paneLoadedQuery}_${paneLoadedSort.prefValue}_${paneLoadedLanguage.ordinal}_$paneLoadedPage"
                            }

                            BookPageTurnStage(
                                pageKey = settledKey,
                                pageDirection = pageDirection,
                                isLoadingPage = paneFetching,
                                loadingLabel = if (turningPage) {
                                    "Turning to Page $requestedPage..."
                                } else {
                                    "Loading..."
                                },
                                modifier = Modifier.fillMaxSize()
                            ) {
                                val removableClauses = remember(animatedQuery) {
                                    OnlineQueryCompiler.splitRemovableQueryClauses(animatedQuery)
                                }
                                val activeGlobalLanguage = remember(
                                    animatedQuery,
                                    settings.feedLanguage,
                                    settings.ignoreOtherTagsOnClick,
                                    state.bypassGlobalLanguage
                                ) {
                                    if (state.bypassGlobalLanguage) {
                                        Language.ALL
                                    } else {
                                        OnlineQueryCompiler.resolveEffectiveFeedLanguage(
                                            rawQuery = animatedQuery,
                                            configuredFeedLanguage = settings.feedLanguage,
                                            applyGlobalFeedLanguage = !settings.ignoreOtherTagsOnClick
                                        )
                                    }
                                }
                                val hasActiveGlobalLanguage =
                                    activeGlobalLanguage != Language.ALL && activeGlobalLanguage != Language.UNKNOWN
                                val hasActiveAvoidedFilter =
                                    settings.removeAvoidedGalleries &&
                                        !settings.ignoreOtherTagsOnClick &&
                                        !state.bypassGlobalAvoidedTags &&
                                        state.effectiveAvoidedTagIds.isNotEmpty()
                                val hasRecovery = combinedRecoveryQuery != null ||
                                    didYouMeanTags.isNotEmpty() ||
                                    localMatches.isNotEmpty() ||
                                    removableClauses.isNotEmpty() ||
                                    hasActiveGlobalLanguage ||
                                    hasActiveAvoidedFilter
                                when {
                                    !isActivePane && paneGalleries.isEmpty() -> {
                                        Box(modifier = Modifier.fillMaxSize())
                                    }
                                    isAwaitingPane -> {
                                        Box(modifier = Modifier.fillMaxSize())
                                    }
                                    isActivePane && errorMessage != null && paneGalleries.isEmpty() && !hasRecovery -> {
                                        val offerIspRescueEmpty = canOfferIspBypassRescue && !state.isRateLimitedError
                                        FluentEmptyState(
                                            title = if (state.isRateLimitedError) "Rate limited by nhentai" else "Search failed",
                                            subtitle = errorMessage,
                                            actionLabel = "Retry",
                                            emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                            onAction = { viewModel.retryFailedRequest() },
                                            secondaryActionLabel = if (offerIspRescueEmpty) "Enable ISP Bypass" else null,
                                            onSecondaryAction = if (offerIspRescueEmpty) {
                                                {
                                                    container.enableIspBypassAndRetry {
                                                        viewModel.retryFailedRequest()
                                                    }
                                                }
                                            } else null,
                                            tertiaryActionLabel = if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                                                "Open Offline Library ($offlineCount)"
                                            } else null,
                                            onTertiaryAction = if (offlineCount > 0 && onOpenOfflineLibrary != null) {
                                                { onOpenOfflineLibrary() }
                                            } else null
                                        )
                                    }
                                    isActivePane && paneGalleries.isEmpty() && (errorMessage != null || (state.loadedOnce && !loading)) -> {
                                        val activeFilterChips = remember(
                                            removableClauses,
                                            activeGlobalLanguage,
                                            hasActiveGlobalLanguage,
                                            hasActiveAvoidedFilter,
                                            state.effectiveAvoidedTagIds.size,
                                            errorMessage
                                        ) {
                                            if (errorMessage != null) {
                                                emptyList()
                                            } else {
                                                val chips = ArrayList<LucianActiveFilterChip>()
                                                removableClauses.forEachIndexed { idx, clause ->
                                                    chips.add(
                                                        LucianActiveFilterChip(
                                                            key = "online_clause_${idx}_${clause.rawClause}",
                                                            label = clause.displayLabel,
                                                            onRemove = {
                                                                floatInRevealActive = true
                                                                viewModel.replaceQueryAndFetch(
                                                                    newQuery = clause.remainingQuery,
                                                                    newTitle = clause.remainingQuery
                                                                )
                                                            }
                                                        )
                                                    )
                                                }
                                                if (hasActiveGlobalLanguage) {
                                                    chips.add(
                                                        LucianActiveFilterChip(
                                                            key = "online_lang_${activeGlobalLanguage.name}",
                                                            label = "Language: ${activeGlobalLanguage.displayName}",
                                                            onRemove = {
                                                                floatInRevealActive = true
                                                                viewModel.bypassGlobalLanguageAndFetch()
                                                            }
                                                        )
                                                    )
                                                }
                                                if (hasActiveAvoidedFilter) {
                                                    val avoidedCount = state.effectiveAvoidedTagIds.size
                                                    chips.add(
                                                        LucianActiveFilterChip(
                                                            key = "online_avoided_$avoidedCount",
                                                            label = "Avoided Tags ($avoidedCount)",
                                                            onRemove = {
                                                                floatInRevealActive = true
                                                                viewModel.bypassGlobalAvoidedTagsAndFetch()
                                                            }
                                                        )
                                                    )
                                                }
                                                chips
                                            }
                                        }

                                        val looseningSuggestions = remember(
                                            removableClauses,
                                            activeGlobalLanguage,
                                            hasActiveGlobalLanguage,
                                            hasActiveAvoidedFilter,
                                            state.effectiveAvoidedTagIds.size,
                                            errorMessage
                                        ) {
                                            if (errorMessage != null) {
                                                emptyList()
                                            } else {
                                                val list = ArrayList<LucianFilterLooseningSuggestion>()
                                                removableClauses.forEachIndexed { idx, clause ->
                                                    list.add(
                                                        LucianFilterLooseningSuggestion(
                                                            key = "loosen_online_clause_${idx}_${clause.rawClause}",
                                                            filterLabel = clause.displayLabel,
                                                            predictedCount = null,
                                                            actionLabel = "Search without this",
                                                            onApply = {
                                                                floatInRevealActive = true
                                                                viewModel.replaceQueryAndFetch(
                                                                    newQuery = clause.remainingQuery,
                                                                    newTitle = clause.remainingQuery
                                                                )
                                                            }
                                                        )
                                                    )
                                                }
                                                if (hasActiveGlobalLanguage) {
                                                    list.add(
                                                        LucianFilterLooseningSuggestion(
                                                            key = "loosen_online_lang_${activeGlobalLanguage.name}",
                                                            filterLabel = "Language: ${activeGlobalLanguage.displayName}",
                                                            predictedCount = null,
                                                            actionLabel = "Search all languages",
                                                            onApply = {
                                                                floatInRevealActive = true
                                                                viewModel.bypassGlobalLanguageAndFetch()
                                                            }
                                                        )
                                                    )
                                                }
                                                if (hasActiveAvoidedFilter) {
                                                    val avoidedCount = state.effectiveAvoidedTagIds.size
                                                    list.add(
                                                        LucianFilterLooseningSuggestion(
                                                            key = "loosen_online_avoided_$avoidedCount",
                                                            filterLabel = "Avoided Tags ($avoidedCount)",
                                                            predictedCount = null,
                                                            actionLabel = "Search without this",
                                                            onApply = {
                                                                floatInRevealActive = true
                                                                viewModel.bypassGlobalAvoidedTagsAndFetch()
                                                            }
                                                        )
                                                    )
                                                }
                                                list.take(2)
                                            }
                                        }

                                        val typoLabel = when {
                                            combinedRecoveryQuery != null ->
                                                "Did you mean \"${combinedRecoveryQuery.displayLabel}\"?"
                                            didYouMeanTags.isNotEmpty() ->
                                                "Did you mean \"${didYouMeanTags.first().name}\"?"
                                            else -> null
                                        }
                                        val onApplyTypo: (() -> Unit)? = when {
                                            combinedRecoveryQuery != null -> {
                                                {
                                                    floatInRevealActive = true
                                                    viewModel.replaceQueryAndFetch(
                                                        newQuery = combinedRecoveryQuery.compiledQuery,
                                                        newTitle = combinedRecoveryQuery.displayLabel
                                                    )
                                                }
                                            }
                                            didYouMeanTags.isNotEmpty() -> {
                                                val topTag = didYouMeanTags.first()
                                                val applyTopTag: () -> Unit = {
                                                    floatInRevealActive = true
                                                    viewModel.replaceQueryAndFetch(
                                                        newQuery = OnlineQueryCompiler.formatTagForApiV2(
                                                            tag = topTag,
                                                            excluded = false
                                                        ),
                                                        newTitle = topTag.name
                                                    )
                                                }
                                                applyTopTag
                                            }
                                            else -> null
                                        }

                                        val extraSuggestedTags = if (combinedRecoveryQuery != null) {
                                            didYouMeanTags
                                        } else {
                                            didYouMeanTags.drop(1)
                                        }
                                        val offerIspRescueRecovery =
                                            errorMessage != null && canOfferIspBypassRescue && !state.isRateLimitedError
                                        val hasExtraSection = extraSuggestedTags.isNotEmpty() || localMatches.isNotEmpty()
                                        val localMatchCols = columns.coerceIn(2, 4)

                                        LucianEmptySearchRecovery(
                                            headline = if (errorMessage != null) {
                                                "Online search unavailable"
                                            } else {
                                                "No exact online matches"
                                            },
                                            subtitle = errorMessage ?: if (looseningSuggestions.isNotEmpty()) {
                                                "No online galleries matched \"$activeTitle\". Remove a filter below or refine your search."
                                            } else {
                                                "No online galleries matched \"$activeTitle\". Try a suggested tag or refine your search."
                                            },
                                            modifier = Modifier.fillMaxSize(),
                                            activeFilters = activeFilterChips,
                                            looseningSuggestions = looseningSuggestions,
                                            typoSuggestionLabel = typoLabel,
                                            onApplyTypoSuggestion = onApplyTypo,
                                            fallbackActionLabel = if (errorMessage != null) "Retry Online" else "Refine Search",
                                            onFallbackAction = {
                                                if (errorMessage != null) {
                                                    viewModel.fetchPage(page, sort, forceNetwork = true)
                                                } else {
                                                    onRefineSearch(activeQuery, sort)
                                                }
                                            },
                                            secondaryActionLabel = when {
                                                offerIspRescueRecovery -> "Enable ISP Bypass"
                                                localMatches.isEmpty() && offlineCount > 0 && onOpenOfflineLibrary != null ->
                                                    "Open Offline ($offlineCount)"
                                                else -> null
                                            },
                                            onSecondaryAction = when {
                                                offerIspRescueRecovery -> {
                                                    {
                                                        container.enableIspBypassAndRetry {
                                                            viewModel.fetchPage(page, sort, forceNetwork = true)
                                                        }
                                                    }
                                                }
                                                localMatches.isEmpty() && offlineCount > 0 && onOpenOfflineLibrary != null -> {
                                                    { onOpenOfflineLibrary() }
                                                }
                                                else -> null
                                            },
                                            bottomPadding = 96.dp + navBarInset,
                                            extraContent = if (hasExtraSection) {
                                                {
                                                    if (extraSuggestedTags.isNotEmpty()) {
                                                        FluentCard {
                                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                Text(
                                                                    text = "Suggested tags",
                                                                    style = MaterialTheme.typography.titleSmall,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = fluent.textPrimary
                                                                )
                                                                FlowRow(
                                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                                ) {
                                                                    extraSuggestedTags.forEach { tag ->
                                                                        val badgeLabel = OnlineQueryCompiler.typeBadgeLabel(tag.type)
                                                                        val countLabel = OnlineQueryCompiler.formatCompactCount(tag.count)
                                                                        Surface(
                                                                            modifier = Modifier
                                                                                .clip(RoundedCornerShape(10.dp))
                                                                                .clickable {
                                                                                    floatInRevealActive = true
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

                                                    if (localMatches.isNotEmpty()) {
                                                        Text(
                                                            text = "Matching Downloaded Galleries (${localMatches.size})",
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = fluent.textSecondary,
                                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                        )
                                                        val rows = remember(localMatches, localMatchCols) {
                                                            localMatches.chunked(localMatchCols)
                                                        }
                                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                            rows.forEach { rowItems ->
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
                                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                                ) {
                                                                    rowItems.forEach { localSummary ->
                                                                        val localCover = localCovers[localSummary.id]
                                                                        val savedResume = resumeById[localSummary.id] ?: 0
                                                                        FluentGalleryCard(
                                                                            gallery = localSummary,
                                                                            modifier = Modifier.weight(1f),
                                                                            showTitles = settings.showTitles,
                                                                            enableSharedCover = false,
                                                                            isDownloaded = true,
                                                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() }
                                                                                ?: localSummary.thumbnailUrl,
                                                                            resumePage = savedResume,
                                                                            isHiddenForPeek = backdropState.isPeekingCard(
                                                                                localSummary.id,
                                                                                localSummary.localFolderPath
                                                                            ) || contextMenuTarget?.matchesCard(
                                                                                localSummary.id,
                                                                                localSummary.localFolderPath
                                                                            ) == true,
                                                                            onResumeClick = if (onOpenReaderDirect != null) {
                                                                                {
                                                                                    val lp = localSummary.localFolderPath
                                                                                        ?: (if (localSummary.id > 0) {
                                                                                            container.localLibraryIndex
                                                                                                .getRecord(localSummary.id)
                                                                                                ?.directory
                                                                                                ?.absolutePath
                                                                                        } else {
                                                                                            null
                                                                                        })
                                                                                    onOpenReaderDirect(
                                                                                        localSummary.id.coerceAtLeast(0),
                                                                                        savedResume.coerceAtLeast(1),
                                                                                        lp
                                                                                    )
                                                                                }
                                                                            } else null,
                                                                            onLongClickWithBounds = { bounds ->
                                                                                haptic.performHapticFeedback(
                                                                                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                                                                                )
                                                                                val lp = localSummary.localFolderPath
                                                                                    ?: (if (localSummary.id > 0) {
                                                                                        container.localLibraryIndex
                                                                                            .getRecord(localSummary.id)
                                                                                            ?.directory
                                                                                            ?.absolutePath
                                                                                    } else {
                                                                                        null
                                                                                    })
                                                                                contextMenuTarget = GalleryContextMenuTarget(
                                                                                    gallery = localSummary,
                                                                                    anchorBoundsInRoot = bounds,
                                                                                    localPath = lp,
                                                                                    isDownloaded = true,
                                                                                    localCoverPath = localCover?.takeIf { it.isNotEmpty() }
                                                                                        ?: localSummary.thumbnailUrl,
                                                                                    isFavorite = localSummary.id > 0 && localSummary.id in favIdsSnapshot,
                                                                                    resumePage = savedResume,
                                                                                    showTitles = settings.showTitles
                                                                                )
                                                                            },
                                                                            onClick = { onOpenGallery(localSummary) }
                                                                        )
                                                                    }
                                                                    val emptySlots = localMatchCols - rowItems.size
                                                                    for (slot in 0 until emptySlots) {
                                                                        Spacer(modifier = Modifier.weight(1f))
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            } else {
                                                null
                                            }
                                        )
                                    }
                                    paneGalleries.isEmpty() -> {
                                        Box(modifier = Modifier.fillMaxSize())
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
                                                bottom = (if (!settings.infiniteScrollHome && totalPages > 1) 112.dp else 96.dp) + navBarInset
                                            ),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            itemsIndexed(
                                                items = uniquePaneGalleries,
                                                key = { _, gallery ->
                                                    PaginatedFeedKeyPolicy.itemKey(
                                                        infiniteScroll = settings.infiniteScrollHome,
                                                        loadedPage = paneLoadedPage,
                                                        sortPref = paneLoadedSort.prefValue,
                                                        languageOrdinal = paneLoadedLanguage.ordinal,
                                                        queryHash = paneLoadedQuery.hashCode(),
                                                        galleryId = gallery.id
                                                    )
                                                },
                                                contentType = { _, _ -> "gallery_card" }
                                            ) { itemIdx, gallery ->
                                                val localCover = localCovers[gallery.id]
                                                val savedResume = resumeById[gallery.id] ?: 0
                                                val isAvoidedDimmed = (!settings.removeAvoidedGalleries || state.bypassGlobalAvoidedTags) &&
                                                    state.effectiveAvoidedTagIds.isNotEmpty() &&
                                                    gallery.tags.hasAnyId(state.effectiveAvoidedTagIds)
                                                val avoidedRevealed = gallery.id in revealedAvoidedIds
                                                val cardAnimModifier = if (settings.infiniteScrollHome) {
                                                    lucianAnimateGridItem()
                                                } else {
                                                    Modifier
                                                }
                                                FluentGalleryCard(
                                                    gallery = gallery,
                                                    modifier = cardAnimModifier.lucianStaggeredFloatIn(
                                                        index = itemIdx,
                                                        enabled = floatInRevealActive && itemIdx <= 8
                                                    ),
                                                    showTitles = settings.showTitles,
                                                    enableSharedCover = isActivePane,
                                                    isAvoided = isAvoidedDimmed,
                                                    avoidedRevealed = avoidedRevealed,
                                                    onRevealAvoided = {
                                                        if (isActivePane) {
                                                            revealedAvoidedIds = revealedAvoidedIds + gallery.id
                                                        }
                                                    },
                                                    isDownloaded = localCover != null,
                                                    localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                    resumePage = savedResume,
                                                    isHiddenForPeek = isActivePane && (backdropState.isPeekingCard(gallery.id) || contextMenuTarget?.matchesCard(gallery.id) == true),
                                                    onResumeClick = if (onOpenReaderDirect != null) {
                                                        {
                                                            if (isActivePane) {
                                                                val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                                    ?: gallery.localFolderPath
                                                                onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                            }
                                                        }
                                                    } else null,
                                                    onLongClickWithBounds = { bounds ->
                                                        if (isActivePane) {
                                                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                                            val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                                ?: gallery.localFolderPath
                                                            contextMenuTarget = GalleryContextMenuTarget(
                                                                gallery = gallery,
                                                                anchorBoundsInRoot = bounds,
                                                                localPath = lp,
                                                                isDownloaded = localCover != null,
                                                                localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                                isFavorite = gallery.id in favIdsSnapshot,
                                                                resumePage = savedResume,
                                                                showTitles = settings.showTitles,
                                                                isAvoided = isAvoidedDimmed,
                                                                avoidedRevealed = avoidedRevealed
                                                            )
                                                        }
                                                    },
                                                    onClick = {
                                                        if (isActivePane) {
                                                            onOpenGallery(gallery)
                                                        }
                                                    }
                                                )
                                            }
                                            if (isActivePane && settings.infiniteScrollHome && (state.appendingNextPage || state.appendErrorMessage != null)) {
                                                item(
                                                    key = "feed_sub_infinite_footer",
                                                    span = { GridItemSpan(maxLineSpan) },
                                                    contentType = "infinite_footer"
                                                ) {
                                                    FluentInfiniteScrollFooter(
                                                        loading = state.appendingNextPage,
                                                        nextPage = page + 1,
                                                        totalPages = totalPages,
                                                        errorMessage = state.appendErrorMessage,
                                                        onRetry = {
                                                            viewModel.fetchPage(
                                                                targetPage = page + 1,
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

                val navBarHorizontalPadding = WindowInsets.navigationBars
                    .only(WindowInsetsSides.Horizontal)
                    .asPaddingValues()
                val showFullPager = !settings.infiniteScrollHome && totalPages > 1 && (galleries.isNotEmpty() || turningPage) && !anyOverlayActive
                val showCompactInfinitePill = settings.infiniteScrollHome && totalPages > 1 && galleries.isNotEmpty() && fabVisible && !anyOverlayActive
                val feedBackToTopBottomDp by androidx.compose.animation.core.animateDpAsState(
                    targetValue = FloatingChildOverlayBottomOffset + navBarInset +
                        if (fabVisible || showFullPager) 66.dp else 0.dp,
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 220,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    ),
                    label = "feedBackToTopBottomDp"
                )
                LucianBackToTopButton(
                    visible = viewModel.scrollTracker.isScrolledDown &&
                        !anyOverlayActive &&
                        !isSessionLocked,
                    progressProvider = { viewModel.scrollTracker.scrollProgress },
                    onClick = {
                        viewModel.requestScrollToTop(ScrollTopDispatchMode.ANIMATE)
                    },
                    isScrollingProvider = { viewModel.scrollTracker.isScrollInProgress },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .renderAboveSharedCoverOverlay(zIndex = 2f)
                        .padding(navBarHorizontalPadding)
                        .padding(
                            end = FloatingOverlayHorizontalMargin + 5.dp,
                            bottom = feedBackToTopBottomDp
                        )
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .renderAboveSharedCoverOverlay(zIndex = 2f)
                        .padding(navBarHorizontalPadding)
                        .padding(
                            start = FloatingOverlayHorizontalMargin,
                            end = FloatingOverlayHorizontalMargin,
                            bottom = FloatingChildOverlayBottomOffset + navBarInset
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
                            enter = if (reduceMotion) {
                                fadeIn(tween(150, easing = SmoothOutEasing))
                            } else {
                                fadeIn(tween(240, easing = SmoothOutEasing)) +
                                    slideInVertically(tween(320, easing = SmoothOutEasing)) { it }
                            },
                            exit = if (reduceMotion) {
                                fadeOut(tween(120, easing = SmoothOutEasing))
                            } else {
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
                                isLoading = state.loading || state.turningPage,
                                loadedPage = state.loadedPage.takeIf { it > 0 } ?: state.page
                            )
                        }
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showCompactInfinitePill,
                            enter = if (reduceMotion) {
                                fadeIn(tween(150, easing = SmoothOutEasing))
                            } else {
                                fadeIn(tween(200, easing = SmoothOutEasing)) +
                                    slideInVertically(tween(240, easing = SmoothOutEasing)) { it }
                            },
                            exit = if (reduceMotion) {
                                fadeOut(tween(120, easing = SmoothOutEasing))
                            } else {
                                fadeOut(tween(160, easing = SmoothOutEasing)) +
                                    slideOutVertically(tween(200, easing = SmoothOutEasing)) { it }
                            }
                        ) {
                            com.kana.meta.ui.components.CompactInfinitePageIndicatorPill(
                                currentPage = page,
                                totalPages = totalPages,
                                onClick = { showJumpSheet = true }
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = if (reduceMotion) fabVisible else true,
                        enter = fadeIn(tween(150, easing = SmoothOutEasing)),
                        exit = fadeOut(tween(120, easing = SmoothOutEasing)),
                        modifier = Modifier.animateEndFabSlide()
                    ) {
                        FloatingMonetActionButton(
                            visible = if (reduceMotion) true else fabVisible,
                            iconRes = R.drawable.ic_search,
                            contentDescription = "Refine search",
                            onClick = { onRefineSearch(activeQuery, sort) },
                            onLongClickWithBounds = { fabBounds ->
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                quickClipboardCode = readSafeClipboardGalleryCode(context)
                                quickFabBounds = fabBounds
                                showQuickSearchMenu = true
                            },
                            hiddenForOverlay = anyOverlayActive
                        )
                    }
                }

                GalleryContextMenuOverlay(
                    target = contextMenuTarget,
                    backdropState = backdropState,
                    container = container,
                    onDismiss = { contextMenuTarget = null },
                    onReadNow = { gId, p, lp ->
                        if (onOpenReaderDirect != null) {
                            onOpenReaderDirect(gId, p, lp)
                        }
                    },
                    onOpenDetail = { g -> onOpenGallery(g) },
                    onFindSimilar = onOpenRelated,
                    onSearchArtist = { artistQuery, artistName ->
                        viewModel.replaceQueryAndFetch(artistQuery, artistName)
                    },
                    onFavoriteChanged = { gId, nowFav ->
                        favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
                    },
                    bottomSafeInset = navBarInset
                )

                QuickSearchFabMenuOverlay(
                    visible = showQuickSearchMenu,
                    backdropState = backdropState,
                    clipboardCode = quickClipboardCode,
                    onDismiss = { showQuickSearchMenu = false },
                    onOpenFilterTags = onOpenManageTags,
                    onOpenHistory = onOpenHistory,
                    onOpenCodeDialog = { showJumpCodeDialog = true },
                    fabBoundsInRoot = quickFabBounds,
                    bottomSafeInset = navBarInset,
                    isSessionLocked = isSessionLocked
                )
            }
        }
    }
    }

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = page,
            totalPages = totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> viewModel.fetchPage(p, sort) }
        )
    }

    if (onOpenGalleryById != null) {
        JumpToGalleryCodeDialog(
            visible = showJumpCodeDialog,
            initialCode = quickClipboardCode,
            onDismiss = { showJumpCodeDialog = false },
            onOpenGalleryById = { code -> onOpenGalleryById(code) },
            isSessionLocked = isSessionLocked,
            container = container
        )
    }
}
