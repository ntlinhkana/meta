package com.kana.meta.ui.screens.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformIme
import com.kana.meta.platform.PlatformTime
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_search
import com.kana.meta.resources.ic_sort
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.CompactInfinitePageIndicatorPill
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FloatingControlHeight
import com.kana.meta.ui.components.FloatingHostOverlayBottomOffset
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FloatingOverlayClusterGap
import com.kana.meta.ui.components.FloatingOverlayHorizontalMargin
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FluentBottomNavBar
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.QuickFabExtraAction
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.RandomHistorySheet
import com.kana.meta.ui.components.RandomWaveOverlay
import com.kana.meta.ui.components.ShellOverlayBridge
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderAboveSharedCoverOverlay
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainShellScreen(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenReaderDirect: (Int, Int, String?) -> Unit = { _, _, _ -> },
    onOpenRandomGallery: () -> Unit,
    onOpenRandomFavorite: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSearchOfflineScope: () -> Unit = onOpenSearch,
    onOpenRelated: ((Int, String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit = onOpenLogin,
    onOpenApiKey: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenManageTags: () -> Unit,
    onOpenStatusViewer: () -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReadingInsights: () -> Unit = {},
    onOpenOnboarding: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val activeTab by viewModel.activeTab.collectAsState()
    val homeState by viewModel.homeState.collectAsState()
    val favoriteState by viewModel.favoriteState.collectAsState()
    val downloadedState by viewModel.downloadedState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val searchFabVisible by viewModel.searchFabVisible.collectAsState()
    val offlineCount by viewModel.container.localLibraryIndex.itemCount.collectAsState()
    val libraryScanning by viewModel.container.localLibraryIndex.isScanning.collectAsState()
    val isSessionLocked by viewModel.container.isSessionLocked.collectAsState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onShellResumed()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        viewModel.onShellPaused()
    }

    var favSearchOpen by rememberSaveable { mutableStateOf(false) }
    var downSearchOpen by rememberSaveable { mutableStateOf(false) }
    var settingsSearchOpen by rememberSaveable { mutableStateOf(false) }
    var favSearchFocusNonce by remember { mutableIntStateOf(0) }
    var downSearchFocusNonce by remember { mutableIntStateOf(0) }
    var settingsSearchFocusNonce by remember { mutableIntStateOf(0) }
    var downOpenStudioNonce by remember { mutableIntStateOf(0) }
    var showQuickSearchMenu by remember { mutableStateOf(false) }
    var quickMenuClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickMenuFabBounds by remember { mutableStateOf(Rect.Zero) }
    var cardPeekActive by remember { mutableStateOf(false) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    var showRandomHistorySheet by remember { mutableStateOf(false) }
    var lastRandomTapUptimeMs by remember { mutableLongStateOf(0L) }
    var showHostJumpSheet by remember { mutableStateOf(false) }
    var previousTabIndex by remember { mutableIntStateOf(activeTab.ordinal) }
    var lastSelectedTabIndex by remember { mutableIntStateOf(activeTab.ordinal) }
    var randomButtonCenter by remember { mutableStateOf(Offset.Zero) }
    var randomWaveNonce by remember { mutableIntStateOf(0) }
    val shellSearchBackdropState = rememberContentBackdropState()
    val shellOverlayBridge = remember(shellSearchBackdropState) {
        ShellOverlayBridge(
            searchFabBackdropState = shellSearchBackdropState,
            onDismissSearchFabMenu = { showQuickSearchMenu = false }
        )
    }
    shellOverlayBridge.searchFabMenuActive = showQuickSearchMenu
    shellOverlayBridge.cardPeekActive = cardPeekActive
    val stableNavBarInset = rememberMainShellNavBarInset()

    LaunchedEffect(Unit) {
        viewModel.container.randomGalleryPool.warmUp()
    }

    LaunchedEffect(activeTab) {
        if (activeTab.ordinal != lastSelectedTabIndex) {
            previousTabIndex = lastSelectedTabIndex
            lastSelectedTabIndex = activeTab.ordinal
        }
        if (activeTab != MainShellTab.FAVORITE && favSearchOpen && viewModel.favoriteState.value.query.isBlank()) {
            favSearchOpen = false
        }
        if (activeTab != MainShellTab.DOWNLOADED && downSearchOpen && viewModel.downloadedState.value.query.isBlank()) {
            downSearchOpen = false
        }
        if (activeTab != MainShellTab.SETTINGS && settingsSearchOpen) settingsSearchOpen = false
        showQuickSearchMenu = false
        cardPeekActive = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        PlatformIme.dismissKeyboard()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.syncRevisionsOnResume(activeTab)
    }

    val mountedTabs = remember {
        mutableStateMapOf<MainShellTab, Boolean>(MainShellTab.HOME to true)
    }
    if (mountedTabs[activeTab] != true) {
        mountedTabs[activeTab] = true
    }

    val activeInlineSearchOpen = when (activeTab) {
        MainShellTab.HOME -> false
        MainShellTab.FAVORITE -> favSearchOpen
        MainShellTab.DOWNLOADED -> downSearchOpen
        MainShellTab.SETTINGS -> settingsSearchOpen
    }

    PlatformBackHandler(enabled = activeInlineSearchOpen || downloadedState.selectionMode || favoriteState.selectionMode || activeTab != MainShellTab.HOME) {
        when {
            activeTab == MainShellTab.DOWNLOADED && downloadedState.selectionMode -> viewModel.clearDownloadedSelection()
            activeTab == MainShellTab.FAVORITE && favoriteState.selectionMode -> viewModel.clearFavoriteSelection()
            activeTab == MainShellTab.FAVORITE && favSearchOpen -> favSearchOpen = false
            activeTab == MainShellTab.DOWNLOADED && downSearchOpen -> downSearchOpen = false
            activeTab == MainShellTab.SETTINGS && settingsSearchOpen -> settingsSearchOpen = false
            downloadedState.selectionMode -> viewModel.clearDownloadedSelection()
            favoriteState.selectionMode -> viewModel.clearFavoriteSelection()
            activeTab != MainShellTab.HOME -> viewModel.selectTab(MainShellTab.HOME)
        }
    }

    val showHomePager = activeTab == MainShellTab.HOME &&
        !settings.infiniteScrollHome &&
        homeState.totalPages > 1 &&
        (homeState.galleries.isNotEmpty() || homeState.turningPage)
    val showFavPager = activeTab == MainShellTab.FAVORITE &&
        !settings.infiniteScrollFavorite &&
        favoriteState.totalPages > 1 &&
        favoriteState.galleries.isNotEmpty()
    val showInfiniteHomePill = activeTab == MainShellTab.HOME &&
        settings.infiniteScrollHome &&
        homeState.totalPages > 1 &&
        homeState.galleries.isNotEmpty() &&
        searchFabVisible
    val showInfiniteFavPill = activeTab == MainShellTab.FAVORITE &&
        settings.infiniteScrollFavorite &&
        favoriteState.totalPages > 1 &&
        favoriteState.galleries.isNotEmpty() &&
        searchFabVisible
    var lastPagerFavContext by remember { mutableStateOf(activeTab == MainShellTab.FAVORITE) }
    SideEffect {
        if (activeTab == MainShellTab.HOME || activeTab == MainShellTab.FAVORITE) {
            lastPagerFavContext = activeTab == MainShellTab.FAVORITE
        }
    }
    val showHostPager = (showHomePager || showFavPager) && !cardPeekActive && !showQuickSearchMenu
    val showCompactInfinitePill = !showHostPager && (showInfiniteHomePill || showInfiniteFavPill) && !cardPeekActive && !showQuickSearchMenu
    val isFavContext = when (activeTab) {
        MainShellTab.HOME -> false
        MainShellTab.FAVORITE -> true
        else -> lastPagerFavContext
    }
    val hostPagerPage = if (isFavContext) favoriteState.page else homeState.page
    val hostPagerTotal = if (isFavContext) favoriteState.totalPages else homeState.totalPages
    val anySelectionMode = downloadedState.selectionMode || favoriteState.selectionMode
    val showSearchFab = (activeTab == MainShellTab.HOME || searchFabVisible || activeInlineSearchOpen) &&
        !anySelectionMode &&
        !cardPeekActive
    val showDownloadedRefreshFab = activeTab == MainShellTab.DOWNLOADED &&
        showSearchFab &&
        !showQuickSearchMenu

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
        ) {
        val slideDistancePx = with(density) { 28.dp.toPx() }
        val moveDirection = if (activeTab.ordinal >= previousTabIndex) 1f else -1f
        MainShellTab.entries.forEach { tab ->
            if (mountedTabs[tab] == true) {
                val isSelected = activeTab == tab
                val tabAlphaState = animateFloatAsState(
                    targetValue = if (isSelected) 1f else 0f,
                    animationSpec = if (reduceMotion) snap() else tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    label = "tabAlpha_${tab.name}"
                )
                val targetTranslation = when {
                    isSelected -> 0f
                    tab.ordinal == previousTabIndex -> -moveDirection * slideDistancePx
                    tab.ordinal < activeTab.ordinal -> -slideDistancePx
                    else -> slideDistancePx
                }
                val tabSlideState = animateFloatAsState(
                    targetValue = targetTranslation,
                    animationSpec = if (reduceMotion) snap() else tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    label = "tabSlide_${tab.name}"
                )
                val baseModifier = Modifier
                    .fillMaxSize()
                    .zIndex(if (isSelected) 1f else 0f)
                    .graphicsLayer {
                        alpha = tabAlphaState.value
                        translationX = tabSlideState.value
                    }
                    .focusProperties { canFocus = isSelected }
                val gatedModifier = if (isSelected) {
                    baseModifier
                } else {
                    baseModifier
                        .clearAndSetSemantics {}
                        .pointerInput(tab) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                }
                CompositionLocalProvider(
                    LocalTabActive provides isSelected,
                    LocalShellOverlayBridge provides shellOverlayBridge
                ) {
                    Box(modifier = gatedModifier) {
                        when (tab) {
                            MainShellTab.HOME -> HomeTab(
                                viewModel = viewModel,
                                onOpenGallery = onOpenGallery,
                                onOpenReaderDirect = onOpenReaderDirect,
                                onOpenRelated = onOpenRelated,
                                onSearchOnlineQuery = onSearchOnlineQuery,
                                onCardPeekActiveChanged = { cardPeekActive = it }
                            )
                            MainShellTab.FAVORITE -> FavoriteTab(
                                viewModel = viewModel,
                                searchOpen = favSearchOpen,
                                searchFocusNonce = favSearchFocusNonce,
                                onCloseSearch = { favSearchOpen = false },
                                onOpenGallery = onOpenGallery,
                                onOpenRandomFavorite = onOpenRandomFavorite,
                                onOpenGalleryById = onOpenGalleryById,
                                onOpenReaderDirect = onOpenReaderDirect,
                                onSearchOnlineQuery = onSearchOnlineQuery,
                                onOpenRelated = onOpenRelated,
                                onCardPeekActiveChanged = { cardPeekActive = it }
                            )
                            MainShellTab.DOWNLOADED -> DownloadedTab(
                                viewModel = viewModel,
                                isActiveTab = isSelected,
                                searchOpen = downSearchOpen,
                                searchFocusNonce = downSearchFocusNonce,
                                externalOpenStudioNonce = downOpenStudioNonce,
                                onCloseSearch = { downSearchOpen = false },
                                onOpenLocalGallery = onOpenLocalGallery,
                                onOpenOriginalGallery = onOpenGalleryById,
                                onOpenReaderDirect = onOpenReaderDirect,
                                onSearchOnlineQuery = onSearchOnlineQuery,
                                onOpenRelated = onOpenRelated,
                                onCardPeekActiveChanged = { cardPeekActive = it }
                            )
                            MainShellTab.SETTINGS -> SettingsTab(
                                viewModel = viewModel,
                                searchOpen = settingsSearchOpen,
                                searchFocusNonce = settingsSearchFocusNonce,
                                onCloseSearch = { settingsSearchOpen = false },
                                onOpenLogin = onOpenLogin,
                                onOpenRegister = onOpenRegister,
                                onOpenApiKey = onOpenApiKey,
                                onOpenUserProfile = onOpenUserProfile,
                                onOpenManageTags = onOpenManageTags,
                                onOpenStatusViewer = onOpenStatusViewer,
                                onOpenStatusManager = onOpenStatusManager,
                                onOpenHistory = onOpenHistory,
                                onOpenReadingInsights = onOpenReadingInsights,
                                onOpenOnboarding = onOpenOnboarding
                            )
                        }
                    }
                }
            }
        }
        }

        val horizontalNavPadding = WindowInsets.navigationBars
            .only(WindowInsetsSides.Horizontal)
            .asPaddingValues()

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .zIndex(2f)
                .renderAboveSharedCoverOverlay(zIndex = 2f)
                .padding(horizontalNavPadding)
                .padding(
                    start = FloatingOverlayHorizontalMargin,
                    end = FloatingOverlayHorizontalMargin,
                    bottom = FloatingHostOverlayBottomOffset + stableNavBarInset
                ),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(FloatingOverlayClusterGap)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = FloatingControlHeight)
                    .animateBottomChromeSlide(),
                contentAlignment = if (showCompactInfinitePill) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showHostPager,
                    enter = if (reduceMotion) {
                        fadeIn(tween(120, easing = SmoothOutEasing))
                    } else {
                        fadeIn(tween(240, easing = SmoothOutEasing)) +
                            slideInVertically(tween(320, easing = SmoothOutEasing)) { it }
                    },
                    exit = if (reduceMotion) {
                        fadeOut(tween(100, easing = SmoothOutEasing))
                    } else {
                        fadeOut(tween(200, easing = SmoothOutEasing)) +
                            slideOutVertically(tween(260, easing = SmoothOutEasing)) { it }
                    }
                ) {
                    key(isFavContext) {
                        ErgonomicPageSwitcher(
                            currentPage = hostPagerPage,
                            totalPages = hostPagerTotal,
                            onSelectPage = { p ->
                                if (isFavContext) {
                                    if (activeTab == MainShellTab.FAVORITE) {
                                        viewModel.loadFavorites(page = p)
                                    }
                                } else {
                                    if (activeTab == MainShellTab.HOME) {
                                        viewModel.loadHome(page = p, forceNetwork = false)
                                    }
                                }
                            },
                            onOpenJumpSheet = { showHostJumpSheet = true },
                            compactForHostFab = true,
                            fillCapsuleWidth = true,
                            isLoading = if (isFavContext) favoriteState.loading else (homeState.loading || homeState.turningPage),
                            loadedPage = if (isFavContext) favoriteState.page else homeState.loadedPage.coerceAtLeast(1)
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showCompactInfinitePill,
                    enter = if (reduceMotion) {
                        fadeIn(tween(120, easing = SmoothOutEasing))
                    } else {
                        fadeIn(tween(200, easing = SmoothOutEasing)) +
                            slideInVertically(tween(240, easing = SmoothOutEasing)) { it }
                    },
                    exit = if (reduceMotion) {
                        fadeOut(tween(100, easing = SmoothOutEasing))
                    } else {
                        fadeOut(tween(160, easing = SmoothOutEasing)) +
                            slideOutVertically(tween(200, easing = SmoothOutEasing)) { it }
                    }
                ) {
                    CompactInfinitePageIndicatorPill(
                        currentPage = hostPagerPage,
                        totalPages = hostPagerTotal,
                        onClick = { showHostJumpSheet = true }
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.animateEndFabSlide()
            ) {
                val activeTracker = when (activeTab) {
                    MainShellTab.HOME -> viewModel.homeScrollTracker
                    MainShellTab.FAVORITE -> viewModel.favoriteScrollTracker
                    MainShellTab.DOWNLOADED -> viewModel.downloadedScrollTracker
                    MainShellTab.SETTINGS -> viewModel.settingsScrollTracker
                }
                LucianBackToTopButton(
                    visible = activeTracker.isScrolledDown && !showQuickSearchMenu && !cardPeekActive && !activeInlineSearchOpen,
                    progressProvider = { activeTracker.scrollProgress },
                    isScrollingProvider = { activeTracker.isScrollInProgress },
                    onClick = {
                        when (activeTab) {
                            MainShellTab.HOME -> viewModel.requestHomeScrollToTop(com.kana.meta.core.policy.ScrollTopDispatchMode.ANIMATE)
                            MainShellTab.FAVORITE -> viewModel.requestFavoriteScrollToTop(com.kana.meta.core.policy.ScrollTopDispatchMode.ANIMATE)
                            MainShellTab.DOWNLOADED -> viewModel.requestDownloadedScrollToTop(com.kana.meta.core.policy.ScrollTopDispatchMode.ANIMATE)
                            MainShellTab.SETTINGS -> viewModel.requestSettingsScrollToTop(com.kana.meta.core.policy.ScrollTopDispatchMode.ANIMATE)
                        }
                    }
                )
                AnimatedVisibility(
                    visible = showDownloadedRefreshFab,
                    enter = if (reduceMotion) {
                        fadeIn(tween(120))
                    } else {
                        fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 }
                    },
                    exit = if (reduceMotion) {
                        fadeOut(tween(100))
                    } else {
                        fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 }
                    }
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.surfaceElevated,
                        border = BorderStroke(1.dp, fluent.borderStrong),
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            SpinningRefreshIconButton(
                                refreshing = downloadedState.loading || libraryScanning,
                                contentDescription = "Rescan library",
                                onClick = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) }
                            )
                        }
                    }
                }
                FloatingMonetActionButton(
                    visible = showSearchFab,
                    iconRes = if (activeInlineSearchOpen) Res.drawable.ic_close else Res.drawable.ic_search,
                    contentDescription = if (activeInlineSearchOpen) "Close search" else "Search",
                    hiddenForOverlay = showQuickSearchMenu,
                    onLongClickWithBounds = { fabBounds ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        quickMenuFabBounds = fabBounds
                        showQuickSearchMenu = true
                        scope.launch {
                            quickMenuClipboardCode = readSafeClipboardGalleryCode()
                        }
                    },
                    onClick = {
                        when (activeTab) {
                            MainShellTab.HOME -> onOpenSearch()
                            MainShellTab.FAVORITE -> {
                                if (favSearchOpen) {
                                    favSearchOpen = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    PlatformIme.dismissKeyboard()
                                } else {
                                    favSearchOpen = true
                                    favSearchFocusNonce++
                                }
                            }
                            MainShellTab.DOWNLOADED -> {
                                if (downSearchOpen) {
                                    downSearchOpen = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    PlatformIme.dismissKeyboard()
                                } else {
                                    downSearchOpen = true
                                    downSearchFocusNonce++
                                }
                            }
                            MainShellTab.SETTINGS -> {
                                if (settingsSearchOpen) {
                                    settingsSearchOpen = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    PlatformIme.dismissKeyboard()
                                } else {
                                    settingsSearchOpen = true
                                    settingsSearchFocusNonce++
                                }
                            }
                        }
                    }
                )
            }
        }

        val activeStageBounds = shellOverlayBridge.activeTabContentBoundsInRoot
        if (showQuickSearchMenu && activeStageBounds.width > 1f && activeStageBounds.height > 1f) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            activeStageBounds.left.roundToInt(),
                            activeStageBounds.top.roundToInt()
                        )
                    }
                    .size(
                        width = with(density) { activeStageBounds.width.toDp() },
                        height = with(density) { activeStageBounds.height.toDp() }
                    )
                    .zIndex(2.5f)
                    .renderAboveSharedCoverOverlay(zIndex = 2.5f)
            ) {
                QuickSearchFabMenuOverlay(
                    visible = true,
                    backdropState = shellSearchBackdropState,
                    clipboardCode = quickMenuClipboardCode,
                    offlineCount = offlineCount,
                    onDismiss = { showQuickSearchMenu = false },
                    onSearchOffline = { onOpenSearchOfflineScope() },
                    onOpenCodeDialog = { showJumpToCodeDialog = true },
                    onOpenClipboardCode = { code -> onOpenGalleryById(code) },
                    onRandom = {
                        if (activeTab == MainShellTab.FAVORITE) {
                            scope.launch {
                                val id = viewModel.pickRandomFavoriteId()
                                if (id != null) {
                                    onOpenRandomFavorite(id)
                                } else {
                                    viewModel.showToast("No favorites yet")
                                }
                            }
                        } else {
                            viewModel.container.randomGalleryPool.warmUp()
                            randomWaveNonce++
                        }
                    },
                    randomLabel = if (activeTab == MainShellTab.FAVORITE) "Random Favorite" else "Random",
                    extraAction = if (activeTab == MainShellTab.DOWNLOADED) {
                        QuickFabExtraAction(
                            label = "Filter & Sort",
                            iconRes = Res.drawable.ic_sort,
                            onClick = { downOpenStudioNonce++ }
                        )
                    } else {
                        null
                    },
                    fabBoundsInRoot = quickMenuFabBounds,
                    bottomSafeInset = FluentBottomBarContentClearance + stableNavBarInset,
                    isSessionLocked = isSessionLocked
                )
            }
        }

        FluentBottomNavBar(
            activeTab = activeTab,
            onSelectTab = { viewModel.onTabSelectedOrReselected(it) },
            onTabLongClick = { tab ->
                if (tab == MainShellTab.DOWNLOADED) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch {
                        val target = viewModel.container.resolveLastReadReaderTarget()
                        if (target != null) {
                            viewModel.showToast("Resuming Page ${target.second}")
                            onOpenReaderDirect(target.first, target.second, target.third)
                        } else {
                            viewModel.showToast("No recent reading session yet")
                        }
                    }
                }
            },
            onRandomClick = {
                val now = PlatformTime.elapsedRealtimeMillis()
                if (now - lastRandomTapUptimeMs >= 600L) {
                    lastRandomTapUptimeMs = now
                    viewModel.container.randomGalleryPool.warmUp()
                    randomWaveNonce++
                }
            },
            onRandomLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showRandomHistorySheet = true
            },
            onRandomButtonCenterChanged = { randomButtonCenter = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(3f)
                .renderAboveSharedCoverOverlay(zIndex = 3f)
                .animateBottomChromeSlide()
                .chromeTapToDismissIfActive(
                    active = cardPeekActive || showQuickSearchMenu,
                    onDismiss = {
                        showQuickSearchMenu = false
                        shellOverlayBridge.dismissActiveCardPeek?.invoke()
                    }
                )
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                .zIndex(4f)
                .renderAboveSharedCoverOverlay(zIndex = 4f)
                .animateBottomChromeSlide()
                .background(fluent.navBarBg)
        )

        RandomWaveOverlay(
            triggerNonce = randomWaveNonce,
            originOffset = randomButtonCenter,
            onWavePeak = { onOpenRandomGallery() },
            onWaveDone = { randomWaveNonce = 0 },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f)
        )
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickMenuClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById(code) },
        isSessionLocked = isSessionLocked
    )

    if (showRandomHistorySheet) {
        val randomHistory by viewModel.container.randomHistoryStore.items.collectAsState()
        RandomHistorySheet(
            items = randomHistory,
            activeGalleryId = -1,
            onDismiss = { showRandomHistorySheet = false },
            onSelectItem = { item ->
                showRandomHistorySheet = false
                onOpenGalleryById(item.id)
            },
            onRemoveItem = { item ->
                viewModel.container.randomHistoryStore.remove(item.id)
                viewModel.showToast("Removed from random history")
            },
            onClearHistory = {
                viewModel.container.randomHistoryStore.clearAll()
            }
        )
    }

    if (showHostJumpSheet && (showHostPager || showCompactInfinitePill)) {
        ChangePageSheet(
            currentPage = hostPagerPage,
            totalPages = hostPagerTotal,
            onDismiss = { showHostJumpSheet = false },
            onJumpToPage = { p ->
                if (activeTab == MainShellTab.FAVORITE) {
                    viewModel.loadFavorites(page = p)
                } else {
                    viewModel.loadHome(page = p, forceNetwork = false)
                }
            }
        )
    }
}
