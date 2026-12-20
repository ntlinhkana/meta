package com.kana.meta.ui.screens.shell

import android.content.res.Configuration
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.PaginatedFeedKeyPolicy
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FluentBottomBarContentClearance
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
import com.kana.meta.ui.components.LocalSharedCoverClearer
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LucianLanguageSwitcherDropdown
import com.kana.meta.ui.components.LucianLanguageSwitcherPill
import com.kana.meta.ui.components.LucianVerticalTextSwap
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.ThemeCycleIconButton
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.lucianLanguageFeedScopeLabel
import com.kana.meta.ui.components.lucianLanguageNativeLabel
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import com.kana.meta.ui.theme.collectAsStateWhenActive
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.distinctUntilChanged

private class HomeSortPaneSnapshot(
    var galleries: ImmutableList<GallerySummary> = persistentListOf(),
    var loadedPage: Int = 0,
    var loadedSort: SortType = SortType.POPULAR_WEEKLY,
    var loadedLanguage: Language = Language.ALL,
    var loadedTagRevision: Long = -1L
)

@Composable
fun HomeTab(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenReaderDirect: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onCardPeekActiveChanged: (Boolean) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val state by viewModel.homeState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val isSessionLocked by viewModel.container.isSessionLocked.collectAsState()
    val isTabActive = LocalTabActive.current
    val clearSharedCover = LocalSharedCoverClearer.current
    val shellBridge = LocalShellOverlayBridge.current
    val cardBackdropState = rememberContentBackdropState()
    val favIdsSet = viewModel.favoriteIdsSet.collectAsStateWhenActive(isTabActive)
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var langMenuOpen by remember { mutableStateOf(false) }
    var homeRootOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    var langPillBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true
    val peekMounted = contextMenuTarget != null || cardBackdropState.isOverlayMounted
    val anyOverlayActive = peekMounted || shellFabMenuOnThisTab
    LaunchedEffect(isTabActive, isSessionLocked, anyOverlayActive) {
        if (!isTabActive) contextMenuTarget = null
        if (!isTabActive || isSessionLocked || anyOverlayActive) langMenuOpen = false
    }
    LaunchedEffect(peekMounted, isTabActive) {
        onCardPeekActiveChanged(peekMounted)
        if (isTabActive && peekMounted) {
            shellBridge?.dismissActiveCardPeek = { contextMenuTarget = null }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onCardPeekActiveChanged(false)
            shellBridge?.dismissActiveCardPeek = null
        }
    }
    val localCovers = viewModel.container.localLibraryIndex.coverPathsById.collectAsStateWhenActive(isTabActive)
    val offlineCount = viewModel.container.localLibraryIndex.itemCount.collectAsStateWhenActive(isTabActive)
    val resumeById = viewModel.container.resumePagesById.collectAsStateWhenActive(isTabActive)
    val incognitoActive by viewModel.container.incognitoActive.collectAsState()
    val isVpnActive by viewModel.container.networkMonitor.isVpnActive.collectAsState()
    val canOfferIspBypassRescue = !settings.ispBypassEnabled && !isVpnActive && !state.isRateLimitedError
    val avoidedIds by viewModel.avoidedTagIds.collectAsState()
    val revealedIds by viewModel.revealedGalleryIds.collectAsState()
    val tagFilterRevision by viewModel.container.tagFilterRevision.collectAsState()
    val scrollCommand by viewModel.homeScrollCommand.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain.coerceIn(1, 8) else settings.colPortMain.coerceIn(1, 6))

    val gridState = rememberDeterministicGridState(
        tracker = viewModel.homeScrollTracker,
        command = scrollCommand,
        datasetVersion = listOf(state.loadedPage, state.loadedSort, state.loadedLanguage, state.galleries.firstOrNull()?.id)
    )

    LaunchedEffect(Unit) {
        viewModel.ensureHomeInitialized()
    }

    val committedHomeKey = remember(state.loadedPage, state.loadedSort, state.loadedLanguage, state.loadedTagRevision) {
        listOf(state.loadedPage, state.loadedSort, state.loadedLanguage, state.loadedTagRevision)
    }
    var lastCommittedHomeKey by remember { mutableStateOf(committedHomeKey) }
    LaunchedEffect(committedHomeKey) {
        if (committedHomeKey != lastCommittedHomeKey) {
            lastCommittedHomeKey = committedHomeKey
            if (isTabActive) {
                clearSharedCover()
            }
        }
    }

    LaunchedEffect(isTabActive, tagFilterRevision) {
        if (isTabActive) {
            viewModel.setSearchFabVisible(true)
            viewModel.syncHomeWithTagFilterRevisionIfNeeded()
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
                viewModel.loadHome(page = state.page + 1, forceNetwork = false, append = true)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    homeRootOriginInRoot = coords.positionInRoot()
                }
            }
    ) {
    Column(
        modifier = Modifier.fillMaxSize()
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val wordmarkRes = if (settings.themeMode == ThemeMode.LIGHT) {
                            R.drawable.ic_meta_wordmark_on_light
                        } else {
                            R.drawable.ic_meta_wordmark_on_dark
                        }
                        Image(
                            painter = painterResource(wordmarkRes),
                            contentDescription = "Meta",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.height(30.dp)
                        )
                    }
                    LucianLanguageSwitcherPill(
                        selectedLanguage = settings.feedLanguage,
                        expanded = langMenuOpen,
                        onClick = { langMenuOpen = !langMenuOpen },
                        onBoundsChanged = { langPillBoundsInRoot = it },
                        codeStaggerIndex = 0
                    )
                    ThemeCycleIconButton(
                        themeMode = settings.themeMode,
                        onCycle = { viewModel.container.settingsStore.toggleDarkLightMode() }
                    )
                    FluentIconButton(
                        iconRes = R.drawable.ic_meta_eye_off,
                        contentDescription = if (incognitoActive) "Disable Incognito session" else "Enable Incognito session",
                        containerColor = if (incognitoActive) fluent.accentContainer else androidx.compose.ui.graphics.Color.Transparent,
                        tint = if (incognitoActive) fluent.accent else fluent.textPrimary,
                        onClick = {
                            val nowActive = viewModel.container.toggleIncognitoSession()
                            viewModel.showToast(
                                if (nowActive) "Incognito active · zero history recorded" else "Incognito off"
                            )
                        }
                    )
                }

                FluentExpandableSection(
                    visible = incognitoActive,
                    modifier = Modifier.fillMaxWidth()
                ) {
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_meta_eye_off),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.height(16.dp)
                            )
                            Text(
                                text = "Incognito · Zero history recorded",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Exit",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = fluent.accent,
                                maxLines = 1
                            )
                        }
                    }
                }

                val sortSegments = remember {
                    SortType.entries.map { sort ->
                        FluentTabSegment(
                            key = sort.prefValue,
                            label = sort.displayLabel
                        )
                    }
                }
                val selectedSortIndex = remember(state.sort) {
                    SortType.entries.indexOf(state.sort).coerceAtLeast(0)
                }
                FluentSegmentedTabPill(
                    segments = sortSegments,
                    selectedIndex = selectedSortIndex,
                    onSelectIndex = { idx ->
                        SortType.entries.getOrNull(idx)?.let { viewModel.selectHomeSort(it) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 2.dp),
                    scrollable = true,
                    compact = true
                )

                val langDotColor by animateColorAsState(
                    targetValue = if (settings.feedLanguage != Language.ALL) {
                        fluent.accent
                    } else {
                        fluent.textTertiary.copy(alpha = 0.65f)
                    },
                    animationSpec = LucianMotionTokens.tweenOrInstant(
                        durationMillis = 220,
                        easing = LucianMotionTokens.Ease,
                        reduceMotion = reduceMotion
                    ),
                    label = "homeLangContextDot"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(langDotColor)
                    )
                    LucianVerticalTextSwap(
                        swapKey = settings.feedLanguage,
                        text = lucianLanguageNativeLabel(settings.feedLanguage),
                        staggerIndex = 1,
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textTertiary,
                        maxLines = 1,
                        softWrap = false
                    )
                    LucianVerticalTextSwap(
                        swapKey = settings.feedLanguage,
                        text = lucianLanguageFeedScopeLabel(settings.feedLanguage),
                        modifier = Modifier.weight(1f),
                        staggerIndex = 2,
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1
                    )
                    LucianVerticalTextSwap(
                        swapKey = settings.feedLanguage,
                        text = if (state.loadedOnce) {
                            "${state.sort.displayLabel} · P${state.page}"
                        } else {
                            state.sort.displayLabel
                        },
                        staggerIndex = 3,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum"
                        ),
                        color = fluent.textTertiary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }

                FluentInlineNetworkBanner(
                    visible = state.errorMessage != null &&
                        state.galleries.isNotEmpty() &&
                        state.loadedSort == state.sort &&
                        state.loadedLanguage == settings.feedLanguage,
                    message = state.errorMessage.orEmpty(),
                    onRetry = { viewModel.retryFailedHomeRequest() },
                    retryLabel = state.failedPage?.takeIf { it != state.page }?.let { "Retry Page $it" } ?: "Retry",
                    rescueLabel = if (canOfferIspBypassRescue) "Enable ISP Bypass" else null,
                    onRescue = if (canOfferIspBypassRescue) {
                        {
                            viewModel.container.enableIspBypassAndRetry {
                                viewModel.retryFailedHomeRequest()
                            }
                        }
                    } else null,
                    offlineLabel = if (offlineCount > 0) "Open Offline ($offlineCount)" else null,
                    onOpenOffline = if (offlineCount > 0) {
                        {
                            viewModel.dismissHomeError()
                            viewModel.selectTab(MainShellTab.DOWNLOADED)
                        }
                    } else null,
                    onDismiss = { viewModel.dismissHomeError() }
                )
            }
        }

        val isFetchingPage = (state.loading && state.galleries.isEmpty()) || state.turningPage
        val activePaneKey = state.sort to settings.feedLanguage

        val activeBackdropState = if (peekMounted || !shellFabMenuOnThisTab) {
            cardBackdropState
        } else {
            shellBridge?.searchFabBackdropState ?: cardBackdropState
        }
        val contentBlurRadius = if (peekMounted) 6.dp else 5.dp
        val navBarInset = rememberMainShellNavBarInset()

        Box(modifier = Modifier.weight(1f)) {
            FluentPullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = {
                    val targetPage = if (settings.infiniteScrollHome) 1 else state.page
                    viewModel.loadHome(page = targetPage, forceNetwork = true, isPullRefresh = true)
                },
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
                DirectionalContentTransition(
                    targetState = activePaneKey,
                    orderSelector = { it.first.ordinal * 10 + it.second.ordinal },
                    modifier = Modifier.fillMaxSize(),
                    label = "sortLanguageFeedTransition"
                ) { animatedPaneKey ->
                    val (animatedSort, animatedLang) = animatedPaneKey
                    val isActivePane = animatedPaneKey == activePaneKey
                    val paneSnapshot = remember(animatedPaneKey) {
                        HomeSortPaneSnapshot(
                            loadedSort = animatedSort,
                            loadedLanguage = animatedLang
                        )
                    }
                    val matchesLoaded = state.loadedSort == animatedSort && state.loadedLanguage == animatedLang
                    if (isActivePane && matchesLoaded) {
                        paneSnapshot.galleries = state.galleries
                        paneSnapshot.loadedPage = state.loadedPage
                        paneSnapshot.loadedSort = state.loadedSort
                        paneSnapshot.loadedLanguage = state.loadedLanguage
                        paneSnapshot.loadedTagRevision = state.loadedTagRevision
                    }
                    val paneLoadedPage = if (isActivePane && matchesLoaded) {
                        state.loadedPage
                    } else {
                        paneSnapshot.loadedPage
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
                    val paneLoadedTagRevision = if (isActivePane && matchesLoaded) {
                        state.loadedTagRevision
                    } else {
                        paneSnapshot.loadedTagRevision
                    }
                    val isAwaitingPane = isActivePane && !matchesLoaded && state.errorMessage == null
                    val paneGalleries = if (isActivePane) {
                        if (matchesLoaded) state.galleries else persistentListOf()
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
                            initialFirstVisibleItemIndex = viewModel.homeScrollTracker.currentIndex,
                            initialFirstVisibleItemScrollOffset = viewModel.homeScrollTracker.currentOffset
                        )
                    }
                    val paneFetching = if (isActivePane) {
                        isFetchingPage || isAwaitingPane
                    } else {
                        false
                    }
                    val settledPageKey = if (settings.infiniteScrollHome) {
                        "${paneLoadedSort.prefValue}_${paneLoadedLanguage.ordinal}_${paneLoadedTagRevision}_infinite"
                    } else {
                        "${paneLoadedSort.prefValue}_${paneLoadedLanguage.ordinal}_${paneLoadedTagRevision}_$paneLoadedPage"
                    }

                    BookPageTurnStage(
                        pageKey = settledPageKey,
                        pageDirection = state.pageDirection,
                        isLoadingPage = paneFetching,
                        loadingLabel = if (state.turningPage) {
                            "Turning to Page ${state.requestedPage}..."
                        } else {
                            "Loading..."
                        },
                        loaderBottomPadding = rememberMainShellBottomPadding(extra = 20.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        when {
                            !isActivePane && paneGalleries.isEmpty() -> {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                            isAwaitingPane -> {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                            isActivePane && state.errorMessage != null && paneGalleries.isEmpty() -> {
                                FluentEmptyState(
                                    title = if (state.isRateLimitedError) "Rate limited by nhentai" else "Unable to load feed",
                                    subtitle = state.errorMessage ?: "Check your connection or Cloudflare status.",
                                    actionLabel = "Retry",
                                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                    bottomPadding = rememberMainShellBottomPadding(extra = 12.dp),
                                    onAction = { viewModel.loadHome(page = state.page, forceNetwork = true) },
                                    secondaryActionLabel = if (canOfferIspBypassRescue) "Enable ISP Bypass" else null,
                                    onSecondaryAction = if (canOfferIspBypassRescue) {
                                        {
                                            viewModel.container.enableIspBypassAndRetry {
                                                viewModel.loadHome(page = state.page, forceNetwork = true)
                                            }
                                        }
                                    } else null,
                                    tertiaryActionLabel = if (offlineCount > 0) {
                                        "Open Offline Library ($offlineCount)"
                                    } else {
                                        "Open Offline Library"
                                    },
                                    onTertiaryAction = { viewModel.selectTab(MainShellTab.DOWNLOADED) }
                                )
                            }
                            paneGalleries.isEmpty() -> {
                                if (isActivePane && state.loadedOnce) {
                                    FluentEmptyState(
                                        title = "No galleries found",
                                        subtitle = "Adjust your language or tag filters in Settings to see more results.",
                                        actionLabel = "Refresh",
                                        emptyKind = FluentEmptyKind.HOME_OFFLINE,
                                        bottomPadding = rememberMainShellBottomPadding(extra = 12.dp),
                                        onAction = { viewModel.loadHome(page = 1, forceNetwork = true) }
                                    )
                                } else {
                                    Box(modifier = Modifier.fillMaxSize())
                                }
                            }
                            else -> {
                                val bottomPadding = rememberMainShellBottomPadding(
                                    extra = FloatingPagerListClearance
                                )
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    state = paneGridState,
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
                                    items(
                                        items = uniquePaneGalleries,
                                        key = { gallery ->
                                            PaginatedFeedKeyPolicy.itemKey(
                                                infiniteScroll = settings.infiniteScrollHome,
                                                loadedPage = paneLoadedPage,
                                                sortPref = paneLoadedSort.prefValue,
                                                languageOrdinal = paneLoadedLanguage.ordinal,
                                                queryHash = 0,
                                                galleryId = gallery.id
                                            )
                                        },
                                        contentType = { "gallery_card" }
                                    ) { gallery ->
                                        val hasAvoided = avoidedIds.isNotEmpty() && gallery.tags.hasAnyId(avoidedIds)
                                        val localCover = localCovers[gallery.id]
                                        val savedResume = resumeById[gallery.id] ?: 0
                                        val avoidedRevealed = gallery.id in revealedIds
                                        val cardAnimModifier = if (settings.infiniteScrollHome) {
                                            lucianAnimateGridItem()
                                        } else {
                                            Modifier
                                        }
                                        FluentGalleryCard(
                                            gallery = gallery,
                                            modifier = cardAnimModifier,
                                            showTitles = settings.showTitles,
                                            enableSharedCover = isActivePane,
                                            isAvoided = hasAvoided,
                                            avoidedRevealed = avoidedRevealed,
                                            onRevealAvoided = {
                                                if (isActivePane) {
                                                    viewModel.revealAvoidedGallery(gallery.id)
                                                }
                                            },
                                            isDownloaded = localCover != null,
                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                            resumePage = savedResume,
                                            isHiddenForPeek = isActivePane && (cardBackdropState.isPeekingCard(gallery.id) || contextMenuTarget?.matchesCard(gallery.id) == true),
                                            onResumeClick = {
                                                if (isActivePane) {
                                                    val lp = viewModel.container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            },
                                            onLongClickWithBounds = { bounds ->
                                                if (isActivePane) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    val lp = viewModel.container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    contextMenuTarget = GalleryContextMenuTarget(
                                                        gallery = gallery,
                                                        anchorBoundsInRoot = bounds,
                                                        localPath = lp,
                                                        isDownloaded = localCover != null,
                                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                        isFavorite = gallery.id in favIdsSet,
                                                        resumePage = savedResume,
                                                        showTitles = settings.showTitles,
                                                        isAvoided = hasAvoided,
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
                                            key = "home_infinite_footer",
                                            span = { GridItemSpan(maxLineSpan) },
                                            contentType = "infinite_footer"
                                        ) {
                                            FluentInfiniteScrollFooter(
                                                loading = state.appendingNextPage,
                                                nextPage = state.page + 1,
                                                totalPages = state.totalPages,
                                                errorMessage = state.appendErrorMessage,
                                                onRetry = {
                                                    viewModel.loadHome(
                                                        page = state.page + 1,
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

            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = cardBackdropState,
                container = viewModel.container,
                onDismiss = { contextMenuTarget = null },
                onReadNow = { gId, page, lp -> onOpenReaderDirect(gId, page, lp) },
                onOpenDetail = { g -> onOpenGallery(g) },
                onFindSimilar = onOpenRelated,
                onSearchArtist = if (onSearchOnlineQuery != null) {
                    { q, _ -> onSearchOnlineQuery(q) }
                } else null,
                onFavoriteChanged = { _, _ -> viewModel.refreshFavoriteIdsSet() },
                bottomSafeInset = FluentBottomBarContentClearance + navBarInset
            )
        }
    }

    LucianLanguageSwitcherDropdown(
        expanded = langMenuOpen,
        selectedLanguage = settings.feedLanguage,
        anchorBoundsInRoot = langPillBoundsInRoot,
        rootOriginInRoot = homeRootOriginInRoot,
        onDismiss = { langMenuOpen = false },
        onSelectLanguage = { lang ->
            langMenuOpen = false
            if (lang != settings.feedLanguage) {
                viewModel.selectHomeFeedLanguage(lang)
                viewModel.showToast("Feed language: ${lang.displayName}")
            }
        },
        isSessionLocked = isSessionLocked,
        handleBackAndPause = isTabActive
    )
    }
}
