package com.kana.meta.ui.screens.search

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.ApiCachePolicy
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.ui.components.BookPageFlipTransition
import com.kana.meta.ui.components.BookPageTransitionKey
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FloatingBookLoader
import com.kana.meta.ui.components.FloatingChildOverlayBottomOffset
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FloatingOverlayClusterGap
import com.kana.meta.ui.components.FloatingOverlayHorizontalMargin
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.InlineThemeModeBadge
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.ThemeCycleIconButton
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.renderAboveSharedCoverOverlay
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedSubScreen(
    container: MetaContainer,
    query: String,
    initialSort: SortType,
    displayTitle: String,
    onBack: () -> Unit,
    onRefineSearch: (String, SortType) -> Unit,
    onOpenGallery: (GallerySummary) -> Unit
) {
    val fluent = LocalFluentColors.current
    val settings by container.settingsStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain else settings.colPortMain).coerceIn(1, 6)

    var sort by remember(query, initialSort) { mutableStateOf(initialSort) }
    var galleries by remember(query) { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var page by remember(query) { mutableIntStateOf(1) }
    var requestedPage by remember(query) { mutableIntStateOf(1) }
    var pageDirection by remember(query) { mutableIntStateOf(1) }
    var turningPage by remember(query) { mutableStateOf(false) }
    var totalPages by remember(query) { mutableIntStateOf(1) }
    var loading by remember(query) { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var errorMessage by remember(query) { mutableStateOf<String?>(null) }
    var showJumpSheet by remember { mutableStateOf(false) }
    var fabVisible by remember { mutableStateOf(true) }
    var scrollToTopNonce by remember(query) { mutableIntStateOf(0) }
    var showThemeBadge by remember { mutableStateOf(false) }
    var themeBadgeNonce by remember { mutableIntStateOf(0) }

    val gridState = rememberLazyGridState()

    LaunchedEffect(themeBadgeNonce) {
        if (themeBadgeNonce > 0) {
            showThemeBadge = true
            delay(900L)
            showThemeBadge = false
        }
    }

    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) {
            gridState.scrollToItem(0, 0)
        }
    }

    fun fetchPage(
        targetPage: Int,
        targetSort: SortType,
        forceNetwork: Boolean = false,
        isPull: Boolean = false
    ) {
        val dir = if (targetPage >= page) 1 else -1
        pageDirection = dir
        requestedPage = targetPage
        scope.launch {
            val cacheKey = ApiCachePolicy.buildFeedCacheKey(
                scope = "search",
                query = query,
                sort = targetSort,
                feedLanguage = Language.ALL,
                tagSignature = "",
                titleType = settings.titleType,
                page = targetPage
            )
            val cached = withContext(Dispatchers.IO) {
                container.apiCache.getFeed(cacheKey)
            }
            if (!forceNetwork && cached.freshness == CacheFreshness.FRESH && cached.value != null) {
                val list = cached.value.galleries.distinctBy { it.id }
                galleries = list
                container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", list)
                page = cached.value.page
                requestedPage = cached.value.page
                totalPages = cached.value.totalPages.coerceAtLeast(1)
                errorMessage = null
                loading = false
                turningPage = false
                refreshing = false
                scrollToTopNonce++
                return@launch
            }
            val isPageTurn = !isPull && galleries.isNotEmpty()
            if (isPageTurn) {
                page = targetPage
                turningPage = true
            }
            if (isPull) refreshing = true else loading = true
            errorMessage = null
            val res = runCatching {
                container.api.searchGalleries(
                    rawQuery = query,
                    page = targetPage,
                    sort = targetSort,
                    titleType = settings.titleType
                )
            }
            res.onSuccess { feed ->
                withContext(Dispatchers.IO) {
                    container.apiCache.putFeed(cacheKey, feed)
                }
                val list = feed.galleries.distinctBy { it.id }
                galleries = list
                container.feedThumbnailPrefetcher.prefetchCovers("feed_sub", list)
                page = feed.page
                requestedPage = feed.page
                totalPages = feed.totalPages.coerceAtLeast(1)
                loading = false
                turningPage = false
                refreshing = false
                scrollToTopNonce++
            }.onFailure { err ->
                val stale = cached.value
                if (stale != null) {
                    val list = stale.galleries.distinctBy { it.id }
                    galleries = list
                    page = stale.page
                    requestedPage = stale.page
                    totalPages = stale.totalPages.coerceAtLeast(1)
                    errorMessage = null
                } else {
                    errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to connect to the site")
                }
                loading = false
                turningPage = false
                refreshing = false
            }
        }
    }

    LaunchedEffect(query, sort) {
        fetchPage(targetPage = 1, targetSort = sort, forceNetwork = false)
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = 0
        var prevOffset = 0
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(fluent.canvas)
                    .renderAboveSharedCoverOverlay(zIndex = 2f)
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
                            .clickable { onRefineSearch(query, sort) },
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
                                text = displayTitle.ifBlank { query },
                                style = MaterialTheme.typography.titleSmall,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            InlineThemeModeBadge(
                                visible = showThemeBadge,
                                themeMode = settings.themeMode
                            )
                        }
                    }
                    ThemeCycleIconButton(
                        themeMode = settings.themeMode,
                        onCycle = {
                            container.settingsStore.toggleDarkLightMode()
                            themeBadgeNonce += 1
                        }
                    )
                    SpinningRefreshIconButton(
                        refreshing = loading || refreshing,
                        contentDescription = "Refresh results",
                        onClick = { fetchPage(page, sort, forceNetwork = true) }
                    )
                }

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SortType.entries, key = { it.prefValue }, contentType = { "sort_chip" }) { itemSort ->
                        FluentChip(
                            label = itemSort.displayLabel,
                            selected = sort == itemSort,
                            onClick = { sort = itemSort }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
            }

            val isFetchingPage = (loading && galleries.isEmpty()) || turningPage
            val transitionKey = BookPageTransitionKey(
                page = if (turningPage) requestedPage else page,
                sortKey = sort.prefValue,
                isLoadingPage = isFetchingPage
            )

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { fetchPage(1, sort, forceNetwork = true, isPull = true) },
                modifier = Modifier.weight(1f)
            ) {
                BookPageFlipTransition(
                    targetState = transitionKey,
                    pageDirection = pageDirection,
                    modifier = Modifier.fillMaxSize()
                ) { key ->
                    when {
                        key.isLoadingPage -> {
                            FloatingBookLoader(
                                label = if (turningPage) {
                                    "Turning to Page $requestedPage..."
                                } else {
                                    "Loading..."
                                }
                            )
                        }
                        errorMessage != null && galleries.isEmpty() -> {
                            FluentEmptyState(
                                title = "Search failed",
                                subtitle = errorMessage ?: "Unable to connect to the site",
                                actionLabel = "Retry",
                                emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                onAction = { fetchPage(page, sort, forceNetwork = true) }
                            )
                        }
                        galleries.isEmpty() -> {
                            FluentEmptyState(
                                title = "No matching galleries",
                                subtitle = "Try refining your query or removing restrictive tag filters.",
                                actionLabel = "Refine Search",
                                emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY,
                                onAction = { onRefineSearch(query, sort) }
                            )
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = gridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 4.dp,
                                    bottom = if (totalPages > 1) 112.dp else 96.dp
                                ),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(galleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        onClick = { onOpenGallery(gallery) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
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
                contentAlignment = Alignment.CenterStart
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = totalPages > 1 && (galleries.isNotEmpty() || turningPage),
                    enter = fadeIn(tween(240, easing = SmoothOutEasing)) +
                        slideInVertically(tween(320, easing = SmoothOutEasing)) { it },
                    exit = fadeOut(tween(200, easing = SmoothOutEasing)) +
                        slideOutVertically(tween(260, easing = SmoothOutEasing)) { it }
                ) {
                    ErgonomicPageSwitcher(
                        currentPage = page,
                        totalPages = totalPages,
                        onSelectPage = { p -> fetchPage(p, sort) },
                        onOpenJumpSheet = { showJumpSheet = true },
                        compactForHostFab = true,
                        fillCapsuleWidth = true
                    )
                }
            }

            FloatingMonetActionButton(
                visible = fabVisible,
                iconRes = R.drawable.ic_search,
                contentDescription = "Refine search",
                modifier = Modifier.animateEndFabSlide(),
                onClick = { onRefineSearch(query, sort) }
            )
        }
    }

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = page,
            totalPages = totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> fetchPage(p, sort) }
        )
    }
}
