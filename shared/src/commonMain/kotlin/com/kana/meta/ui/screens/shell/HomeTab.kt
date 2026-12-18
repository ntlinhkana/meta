package com.kana.meta.ui.screens.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.resources.ic_meta_wordmark_on_dark
import com.kana.meta.resources.ic_meta_wordmark_on_light
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.InlineThemeModeBadge
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.ThemeCycleIconButton
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.painterResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTab(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenReaderDirect: (Int, Int, String?) -> Unit = { _, _, _ -> },
    onOpenRelated: ((Int, String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onCardPeekActiveChanged: (Boolean) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val state by viewModel.homeState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val avoidedIds by viewModel.avoidedTagIds.collectAsState()
    val revealedIds by viewModel.revealedGalleryIds.collectAsState()
    val offlineRecords by viewModel.container.localLibraryIndex.records.collectAsState()
    val favIdsSet by viewModel.favoriteIdsSet.collectAsState()
    val resumeById by viewModel.container.resumePagesById.collectAsState()
    val incognitoActive by viewModel.container.incognitoActive.collectAsState()
    val tagFilterRevision by viewModel.container.tagFilterRevision.collectAsState()
    val scrollToTopNonce by viewModel.homeScrollToTopNonce.collectAsState()
    val isTabActive = LocalTabActive.current
    val shellBridge = LocalShellOverlayBridge.current
    val cardBackdropState = rememberContentBackdropState()
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true
    val anyOverlayActive = contextMenuTarget != null || shellFabMenuOnThisTab
    val activeBackdropState = if (shellFabMenuOnThisTab && shellBridge != null) {
        shellBridge.searchFabBackdropState
    } else {
        cardBackdropState
    }
    val contentBlurRadius = if (shellFabMenuOnThisTab) 18.dp else 22.dp
    val navBarInset = rememberMainShellNavBarInset()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandMain else settings.colPortMain).coerceIn(1, 6)

    LaunchedEffect(isTabActive) {
        if (!isTabActive) contextMenuTarget = null
    }
    LaunchedEffect(contextMenuTarget != null, isTabActive) {
        onCardPeekActiveChanged(contextMenuTarget != null)
        if (isTabActive && contextMenuTarget != null) {
            shellBridge?.dismissActiveCardPeek = { contextMenuTarget = null }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            onCardPeekActiveChanged(false)
            shellBridge?.dismissActiveCardPeek = null
        }
    }

    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = viewModel.savedHomeScrollIndex,
        initialFirstVisibleItemScrollOffset = viewModel.savedHomeScrollOffset
    )
    var showThemeBadge by remember { mutableStateOf(false) }
    var themeBadgeNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(gridState) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }.distinctUntilChanged().collect { (idx, off) ->
            viewModel.saveHomeScrollPosition(idx, off)
        }
    }

    LaunchedEffect(themeBadgeNonce) {
        if (themeBadgeNonce > 0) {
            showThemeBadge = true
            delay(900L)
            showThemeBadge = false
        }
    }

    LaunchedEffect(Unit) {
        viewModel.ensureHomeInitialized()
    }

    LaunchedEffect(isTabActive, tagFilterRevision) {
        if (isTabActive) {
            viewModel.setSearchFabVisible(true)
            viewModel.syncHomeWithTagFilterRevisionIfNeeded()
        }
    }

    LaunchedEffect(scrollToTopNonce) {
        if (viewModel.consumeHomeScrollToTop(scrollToTopNonce)) {
            gridState.scrollToItem(0, 0)
        }
    }

    LaunchedEffect(
        gridState,
        settings.infiniteScrollHome,
        state.page,
        state.totalPages,
        state.loading,
        state.loadingMore
    ) {
        if (!settings.infiniteScrollHome) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.distinctUntilChanged().collect { (last, total) ->
            if (total > 0 && last >= total - 4 && !state.loading && !state.loadingMore && state.page < state.totalPages) {
                viewModel.loadHome(page = state.page + 1, forceNetwork = false, append = true)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .renderTopChromeAboveSharedCover(enabled = isTabActive, zIndex = 2f)
                .background(fluent.canvas)
                .chromeTapToDismissIfActive(
                    active = anyOverlayActive,
                    onDismiss = {
                        contextMenuTarget = null
                        shellBridge?.onDismissSearchFabMenu?.invoke()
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
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val wordmarkRes = if (settings.themeMode == ThemeMode.LIGHT) {
                            Res.drawable.ic_meta_wordmark_on_light
                        } else {
                            Res.drawable.ic_meta_wordmark_on_dark
                        }
                        Image(
                            painter = painterResource(wordmarkRes),
                            contentDescription = "Meta",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.height(30.dp)
                        )
                        InlineThemeModeBadge(
                            visible = showThemeBadge,
                            themeMode = settings.themeMode
                        )
                    }
                    FluentIconButton(
                        iconRes = Res.drawable.ic_meta_eye_off,
                        contentDescription = if (incognitoActive) "Disable Incognito session" else "Enable Incognito session",
                        containerColor = if (incognitoActive) fluent.accentContainer else Color.Transparent,
                        tint = if (incognitoActive) fluent.accent else fluent.textPrimary,
                        onClick = {
                            val nowActive = !incognitoActive
                            viewModel.container.setIncognitoActive(nowActive)
                            viewModel.showToast(
                                if (nowActive) "Incognito active · zero history recorded" else "Incognito off"
                            )
                        }
                    )
                    ThemeCycleIconButton(
                        themeMode = settings.themeMode,
                        onCycle = {
                            viewModel.container.settingsStore.toggleDarkLightMode()
                            themeBadgeNonce += 1
                        }
                    )
                    SpinningRefreshIconButton(
                        refreshing = state.loading || state.refreshing,
                        contentDescription = "Refresh feed",
                        onClick = { viewModel.loadHome(page = state.page, forceNetwork = true) }
                    )
                }

                if (incognitoActive) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                viewModel.container.setIncognitoActive(false)
                                viewModel.showToast("Incognito off")
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_meta_eye_off),
                                    contentDescription = null,
                                    tint = fluent.accent,
                                    modifier = Modifier.height(16.dp)
                                )
                                Text(
                                    text = "Incognito · Zero history recorded",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary
                                )
                            }
                            Text(
                                text = "Exit",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = fluent.accent
                            )
                        }
                    }
                }

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SortType.entries, key = { it.prefValue }, contentType = { "sort_chip" }) { sort ->
                        FluentChip(
                            label = sort.displayLabel,
                            selected = state.sort == sort,
                            onClick = { viewModel.selectHomeSort(sort) }
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
            }
        }

        val showFloatingPager = !settings.infiniteScrollHome &&
            state.totalPages > 1 &&
            (state.galleries.isNotEmpty() || state.turningPage)

        val isFetchingPage = (state.loading && state.galleries.isEmpty()) || state.turningPage
        val settledPageKey = if (settings.infiniteScrollHome) {
            "${state.sort.prefValue}_inf"
        } else {
            "${state.sort.prefValue}_${state.loadedPage}"
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = activeBackdropState,
                        active = anyOverlayActive,
                        blurRadius = contentBlurRadius,
                        canvasColor = fluent.canvas,
                        onBoundsInRootChanged = { rect ->
                            if (isTabActive) {
                                shellBridge?.activeTabContentBoundsInRoot = rect
                            }
                        }
                    )
            ) {
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { viewModel.loadHome(page = 1, forceNetwork = true, isPullRefresh = true) },
                modifier = Modifier.fillMaxSize()
            ) {
                BookPageTurnStage(
                    pageKey = settledPageKey,
                    pageDirection = state.pageDirection,
                    isLoadingPage = isFetchingPage,
                    loadingLabel = if (state.turningPage) {
                        "Turning to Page ${state.requestedPage}..."
                    } else {
                        "Loading..."
                    },
                    loaderBottomPadding = rememberMainShellBottomPadding(extra = 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    when {
                        state.errorMessage != null && state.galleries.isEmpty() -> {
                            FluentEmptyState(
                                title = "Unable to load feed",
                                subtitle = state.errorMessage ?: "Check your connection or Cloudflare status.",
                                actionLabel = "Retry",
                                emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                onAction = { viewModel.loadHome(page = state.page, forceNetwork = true) }
                            )
                        }
                        state.galleries.isEmpty() -> {
                            if (state.loadedOnce) {
                                FluentEmptyState(
                                    title = "No galleries found",
                                    subtitle = "Adjust your language or tag filters in Settings to see more results.",
                                    actionLabel = "Refresh",
                                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                    onAction = { viewModel.loadHome(page = 1, forceNetwork = true) }
                                )
                            } else {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                        }
                        else -> {
                            val bottomPadding = rememberMainShellBottomPadding(
                                extra = if (showFloatingPager) FloatingPagerListClearance else 8.dp
                            )
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = gridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(
                                    start = 12.dp,
                                    end = 12.dp,
                                    top = 4.dp,
                                    bottom = bottomPadding
                                ),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(state.galleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                    val hasAvoided = avoidedIds.isNotEmpty() &&
                                        gallery.tags.allTags.any { it.id in avoidedIds }
                                    val offlineRec = offlineRecords[gallery.id]
                                    val savedResume = resumeById[gallery.id] ?: 0
                                    val avoidedRevealed = gallery.id in revealedIds
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        isAvoided = hasAvoided,
                                        avoidedRevealed = avoidedRevealed,
                                        onRevealAvoided = { viewModel.revealAvoidedGallery(gallery.id) },
                                        isDownloaded = offlineRec != null,
                                        localCoverPath = offlineRec?.coverFile?.toString(),
                                        resumePage = savedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id) == true,
                                        onResumeClick = {
                                            val lp = offlineRec?.directory?.toString()
                                            onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                        },
                                        onLongClickWithBounds = { bounds ->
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
                                        },
                                        onClick = { onOpenGallery(gallery) }
                                    )
                                }
                                if (state.loadingMore) {
                                    item(
                                        key = "home_loading_more",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "loading_more"
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CircularProgressIndicator(
                                                color = fluent.accent,
                                                strokeWidth = 2.5.dp,
                                                modifier = Modifier.size(28.dp)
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
            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = cardBackdropState,
                container = viewModel.container,
                onDismiss = { contextMenuTarget = null },
                onReadNow = { gId, page, lp -> onOpenReaderDirect(gId, page, lp) },
                onOpenDetail = onOpenGallery,
                onFindSimilar = onOpenRelated,
                onSearchArtist = if (onSearchOnlineQuery != null) {
                    { q, _ -> onSearchOnlineQuery(q) }
                } else null,
                onFavoriteChanged = { _, _ -> viewModel.refreshFavoriteIdsSet() },
                bottomSafeInset = FluentBottomBarContentClearance + navBarInset
            )
        }
    }
}
