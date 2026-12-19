package com.kana.meta.ui.screens.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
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
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformIme
import com.kana.meta.platform.PlatformTime
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_backspace
import com.kana.meta.resources.ic_check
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
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LucianArcFeedbackOverlay
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianUndoPillHost
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.RandomCardShuffleOverlay
import com.kana.meta.ui.components.RandomHistorySheet
import com.kana.meta.ui.components.RandomRollCandidate
import com.kana.meta.ui.components.RandomShuffleOverlayPhase
import com.kana.meta.ui.components.ShellOverlayBridge
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberLucianUndoController
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderAboveSharedCoverOverlay
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import org.jetbrains.compose.resources.painterResource
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainShellScreen(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenReaderDirect: (Int, Int, String?) -> Unit = { _, _, _ -> },
    onOpenRandomGallery: (Int) -> Unit,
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
    val favoriteSearchDraft by viewModel.favoriteSearchDraft.collectAsState()
    val downloadedSearchDraft by viewModel.downloadedSearchDraft.collectAsState()
    val settingsSearchQuery by viewModel.settingsSearchQuery.collectAsState()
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
    var lastSearchOverlayTab by remember { mutableStateOf(MainShellTab.FAVORITE) }
    var favSearchFocusNonce by remember { mutableIntStateOf(0) }
    var downSearchFocusNonce by remember { mutableIntStateOf(0) }
    var settingsSearchFocusNonce by remember { mutableIntStateOf(0) }
    var downOpenStudioNonce by remember { mutableIntStateOf(0) }

    fun closeAllBottomSearchBars() {
        favSearchOpen = false
        downSearchOpen = false
        settingsSearchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        PlatformIme.dismissKeyboard()
    }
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
    var randomOverlayPhase by remember { mutableStateOf(RandomShuffleOverlayPhase.HIDDEN) }
    var randomOverlayPreferFavorite by remember { mutableStateOf(false) }
    var revealedRandomCandidate by remember { mutableStateOf<RandomRollCandidate?>(null) }
    var rollTriggerNonce by remember { mutableIntStateOf(0) }
    var randomRollJob by remember { mutableStateOf<Job?>(null) }
    var randomCloseJob by remember { mutableStateOf<Job?>(null) }
    val randomOverlayActive = randomOverlayPhase != RandomShuffleOverlayPhase.HIDDEN
    val isRollingRandom = randomOverlayPhase == RandomShuffleOverlayPhase.SHUFFLING ||
        randomOverlayPhase == RandomShuffleOverlayPhase.REVEALING
    val flyingArcController = remember { LucianFlyingArcController() }
    val undoController = rememberLucianUndoController(
        statusFeedback = viewModel.container.statusFeedback
    )

    fun foldRandomOverlayClosed() {
        if (randomOverlayPhase == RandomShuffleOverlayPhase.HIDDEN ||
            randomOverlayPhase == RandomShuffleOverlayPhase.CLOSING
        ) {
            return
        }
        randomOverlayPhase = RandomShuffleOverlayPhase.CLOSING
        randomCloseJob?.cancel()
        randomCloseJob = scope.launch {
            try {
                delay(if (reduceMotion) 120L else 220L)
            } finally {
                if (randomOverlayPhase == RandomShuffleOverlayPhase.CLOSING) {
                    randomOverlayPhase = RandomShuffleOverlayPhase.HIDDEN
                    revealedRandomCandidate = null
                }
                randomCloseJob = null
            }
        }
    }

    fun cancelRandomRoll(animated: Boolean = false) {
        randomRollJob?.cancel()
        randomRollJob = null
        if (!animated) {
            randomCloseJob?.cancel()
            randomCloseJob = null
            randomOverlayPhase = RandomShuffleOverlayPhase.HIDDEN
            revealedRandomCandidate = null
        } else {
            foldRandomOverlayClosed()
        }
    }

    val cancelRandomRollAnimatedState = rememberUpdatedState { cancelRandomRoll(animated = true) }
    val shellSearchBackdropState = rememberContentBackdropState()
    val shellOverlayBridge = remember(shellSearchBackdropState) {
        ShellOverlayBridge(
            searchFabBackdropState = shellSearchBackdropState,
            onDismissSearchFabMenu = {
                showQuickSearchMenu = false
                cancelRandomRollAnimatedState.value()
            }
        )
    }
    shellOverlayBridge.searchFabMenuActive = showQuickSearchMenu || (randomOverlayActive && !reduceMotion)
    shellOverlayBridge.cardPeekActive = cardPeekActive

    fun triggerRandomRoll(preferFavorite: Boolean) {
        val now = PlatformTime.elapsedRealtimeMillis()
        if (isRollingRandom || now - lastRandomTapUptimeMs < 450L) return
        lastRandomTapUptimeMs = now
        favSearchOpen = false
        downSearchOpen = false
        settingsSearchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        PlatformIme.dismissKeyboard()
        showQuickSearchMenu = false
        shellOverlayBridge.dismissActiveCardPeek?.invoke()
        randomCloseJob?.cancel()
        randomCloseJob = null
        randomRollJob?.cancel()
        randomRollJob = null
        randomOverlayPreferFavorite = preferFavorite
        revealedRandomCandidate = null
        randomOverlayPhase = RandomShuffleOverlayPhase.SHUFFLING
        rollTriggerNonce += 1
        randomRollJob = scope.launch {
            try {
                val minBeatMs = if (reduceMotion) 80L else 380L
                val result = coroutineScope {
                    val beatJob = async { delay(minBeatMs) }
                    val resolveJob = async {
                        viewModel.resolveRandomGalleryCandidate(preferFavorite)
                    }
                    beatJob.await()
                    resolveJob.await()
                }
                when (result) {
                    is RandomRollCandidateResult.Success -> {
                        val candidate = RandomRollCandidate(
                            galleryId = result.galleryId,
                            title = result.title,
                            coverModel = result.coverModel,
                            isMasked = result.isMasked,
                            randomMode = result.randomMode
                        )
                        if (!candidate.isMasked) {
                            val rawCover = candidate.coverModel as? String
                            if (!rawCover.isNullOrBlank()) {
                                val request = CoverImageRequestFactory.build(rawUrl = rawCover)
                                if (request != null) {
                                    val disposable = viewModel.container.imageLoader.enqueue(request)
                                    withTimeoutOrNull(120L) {
                                        runSuspendCatching { disposable.job.await() }
                                    }
                                }
                            }
                        }
                        revealedRandomCandidate = candidate
                        randomOverlayPhase = RandomShuffleOverlayPhase.REVEALING
                    }
                    RandomRollCandidateResult.EmptyFavorites -> {
                        viewModel.showToast("No favorites yet")
                        foldRandomOverlayClosed()
                    }
                    is RandomRollCandidateResult.Error -> {
                        viewModel.showToast(result.message, 2200L)
                        foldRandomOverlayClosed()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                randomRollJob = null
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cancelRandomRoll()
        }
    }
    val stableNavBarInset = rememberMainShellNavBarInset()

    LaunchedEffect(Unit) {
        viewModel.container.randomGalleryPool.warmUp()
    }

    LaunchedEffect(activeTab) {
        if (activeTab.ordinal != lastSelectedTabIndex) {
            previousTabIndex = lastSelectedTabIndex
            lastSelectedTabIndex = activeTab.ordinal
        }
        if (activeTab != MainShellTab.FAVORITE && favSearchOpen) favSearchOpen = false
        if (activeTab != MainShellTab.DOWNLOADED && downSearchOpen) downSearchOpen = false
        if (activeTab != MainShellTab.SETTINGS && settingsSearchOpen) settingsSearchOpen = false
        showQuickSearchMenu = false
        cardPeekActive = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        PlatformIme.dismissKeyboard()
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            closeAllBottomSearchBars()
        }
    }

    LaunchedEffect(downloadedState.selectionMode, favoriteState.selectionMode) {
        if (downloadedState.selectionMode || favoriteState.selectionMode) {
            closeAllBottomSearchBars()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        closeAllBottomSearchBars()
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
    SideEffect {
        if (activeInlineSearchOpen && activeTab != MainShellTab.HOME) {
            lastSearchOverlayTab = activeTab
        }
    }

    PlatformBackHandler(enabled = activeInlineSearchOpen || downloadedState.selectionMode || favoriteState.selectionMode || activeTab != MainShellTab.HOME) {
        when {
            activeTab == MainShellTab.DOWNLOADED && downloadedState.selectionMode -> viewModel.clearDownloadedSelection()
            activeTab == MainShellTab.FAVORITE && favoriteState.selectionMode -> viewModel.clearFavoriteSelection()
            activeInlineSearchOpen -> closeAllBottomSearchBars()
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
    val showHostPager = (showHomePager || showFavPager) && !cardPeekActive && !showQuickSearchMenu && !activeInlineSearchOpen
    val showCompactInfinitePill = !showHostPager && (showInfiniteHomePill || showInfiniteFavPill) && !cardPeekActive && !showQuickSearchMenu && !activeInlineSearchOpen
    val isFavContext = when (activeTab) {
        MainShellTab.HOME -> false
        MainShellTab.FAVORITE -> true
        else -> lastPagerFavContext
    }
    val hostPagerPage = if (isFavContext) favoriteState.page else homeState.page
    val hostPagerTotal = if (isFavContext) favoriteState.totalPages else homeState.totalPages
    val anySelectionMode = downloadedState.selectionMode || favoriteState.selectionMode
    val showSearchFab = (activeTab == MainShellTab.HOME || searchFabVisible) &&
        !anySelectionMode &&
        !cardPeekActive &&
        !activeInlineSearchOpen
    val showDownloadedRefreshFab = activeTab == MainShellTab.DOWNLOADED &&
        showSearchFab &&
        !showQuickSearchMenu

    CompositionLocalProvider(
        LocalFlyingArcController provides flyingArcController,
        LocalLucianUndoController provides undoController
    ) {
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
                                onOpenSearch = {
                                    favSearchOpen = true
                                    favSearchFocusNonce++
                                },
                                onCloseSearch = { closeAllBottomSearchBars() },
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
                                onOpenSearch = {
                                    downSearchOpen = true
                                    downSearchFocusNonce++
                                },
                                onCloseSearch = { closeAllBottomSearchBars() },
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
                                onOpenSearch = {
                                    settingsSearchOpen = true
                                    settingsSearchFocusNonce++
                                },
                                onCloseSearch = { closeAllBottomSearchBars() },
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
                val activeSettingsCategory by viewModel.activeSettingsCategory.collectAsState()
                val activeTracker = when (activeTab) {
                    MainShellTab.HOME -> viewModel.homeScrollTracker
                    MainShellTab.FAVORITE -> viewModel.favoriteScrollTracker
                    MainShellTab.DOWNLOADED -> viewModel.downloadedScrollTracker
                    MainShellTab.SETTINGS -> activeSettingsCategory?.let {
                        viewModel.settingsCategoryScrollTracker(it.id)
                    } ?: viewModel.settingsScrollTracker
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
                    iconRes = Res.drawable.ic_search,
                    contentDescription = "Search",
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
                                favSearchOpen = true
                                favSearchFocusNonce++
                            }
                            MainShellTab.DOWNLOADED -> {
                                downSearchOpen = true
                                downSearchFocusNonce++
                            }
                            MainShellTab.SETTINGS -> {
                                settingsSearchOpen = true
                                settingsSearchFocusNonce++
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
                    onDismiss = { showQuickSearchMenu = false },
                    onOpenFilterTags = onOpenManageTags,
                    onOpenHistory = onOpenHistory,
                    onOpenCodeDialog = { showJumpToCodeDialog = true },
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
                viewModel.container.randomGalleryPool.warmUp()
                triggerRandomRoll(preferFavorite = false)
            },
            onRandomLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showRandomHistorySheet = true
            },
            isRollingRandom = isRollingRandom,
            rollTriggerNonce = rollTriggerNonce,
            onFavoriteTabCenterChanged = { center ->
                flyingArcController.registerTarget(FlyingArcTargetKind.FAVORITE_ADD, center)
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

        val overlayTab = if (activeInlineSearchOpen && activeTab != MainShellTab.HOME) {
            activeTab
        } else {
            lastSearchOverlayTab
        }
        val overlayQuery = when (overlayTab) {
            MainShellTab.FAVORITE -> favoriteSearchDraft
            MainShellTab.DOWNLOADED -> downloadedSearchDraft
            else -> settingsSearchQuery
        }
        val overlayPlaceholder = when (overlayTab) {
            MainShellTab.FAVORITE -> "Search favorites..."
            MainShellTab.DOWNLOADED -> "Search downloaded title, artist, tag, #ID..."
            else -> "Search settings (theme, sort, backup, zoom...)"
        }
        val overlayFocusNonce = when (overlayTab) {
            MainShellTab.FAVORITE -> favSearchFocusNonce
            MainShellTab.DOWNLOADED -> downSearchFocusNonce
            else -> settingsSearchFocusNonce
        }
        FluentShellBottomSearchOverlay(
            visible = activeInlineSearchOpen,
            query = overlayQuery,
            placeholder = overlayPlaceholder,
            focusRequestNonce = overlayFocusNonce,
            onQueryChange = { next ->
                when (overlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft(next)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft(next)
                    else -> viewModel.updateSettingsSearchQuery(next)
                }
            },
            onClearText = {
                when (overlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft("", immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft("", immediate = true)
                    else -> viewModel.updateSettingsSearchQuery("")
                }
            },
            onCancel = {
                when (overlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft("", immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft("", immediate = true)
                    else -> viewModel.updateSettingsSearchQuery("")
                }
                closeAllBottomSearchBars()
            },
            onDone = {
                when (overlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft(favoriteSearchDraft, immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft(downloadedSearchDraft, immediate = true)
                    else -> Unit
                }
                closeAllBottomSearchBars()
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(5f)
                .renderAboveSharedCoverOverlay(zIndex = 5f)
        )

        LucianUndoPillHost(
            controller = undoController,
            bottomPadding = FluentBottomBarContentClearance + stableNavBarInset +
                if (showHostPager || showCompactInfinitePill) 60.dp else 14.dp,
            modifier = Modifier.zIndex(11f)
        )

        LucianArcFeedbackOverlay(
            controller = flyingArcController,
            bottomClearanceDp = FluentBottomBarContentClearance + stableNavBarInset + 16.dp,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(12f)
        )

        RandomCardShuffleOverlay(
            phase = randomOverlayPhase,
            preferFavorite = randomOverlayPreferFavorite,
            revealedCandidate = revealedRandomCandidate,
            onCancel = { cancelRandomRoll(animated = true) },
            onRevealSettled = { candidate ->
                randomOverlayPhase = RandomShuffleOverlayPhase.HIDDEN
                revealedRandomCandidate = null
                if (candidate.randomMode == "RANDOM_FAVORITE") {
                    onOpenRandomFavorite(candidate.galleryId)
                } else {
                    onOpenRandomGallery(candidate.galleryId)
                }
            },
            bottomClearance = FluentBottomBarContentClearance + stableNavBarInset,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f)
        )
    }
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

@Composable
internal fun ShellActiveFilterPill(
    query: String,
    onEdit: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onEdit),
            shape = RoundedCornerShape(12.dp),
            color = fluent.accentContainer,
            border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_search),
                    contentDescription = null,
                    tint = fluent.accent,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Filter: \"${query.trim()}\"",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear),
                    shape = CircleShape,
                    color = fluent.surfaceElevated.copy(alpha = 0.72f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_close),
                            contentDescription = "Clear filter",
                            tint = fluent.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FluentShellBottomSearchOverlay(
    visible: Boolean,
    query: String,
    placeholder: String,
    focusRequestNonce: Int,
    onQueryChange: (String) -> Unit,
    onClearText: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    var mounted by remember { mutableStateOf(visible) }
    var isFocused by remember { mutableStateOf(false) }
    val revealAnim = remember { Animatable(if (visible) 1f else 0f) }

    LaunchedEffect(visible, reduceMotion) {
        if (visible) {
            mounted = true
            revealAnim.animateTo(
                targetValue = 1f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 300,
                    easing = LucianMotionTokens.Spring,
                    reduceMotion = reduceMotion
                )
            )
        } else if (mounted) {
            revealAnim.animateTo(
                targetValue = 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = 220,
                    easing = LucianMotionTokens.Ease,
                    reduceMotion = reduceMotion
                )
            )
            mounted = false
        }
    }

    LaunchedEffect(visible, focusRequestNonce) {
        if (visible) {
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    if (!mounted) return
    val shiftPx = with(density) { 20.dp.toPx() }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val safeBottomPad = maxOf(navBottom, 12.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .graphicsLayer {
                val p = revealAnim.value.coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0.92f, 1f)
                alpha = p
                if (!reduceMotion) {
                    scaleX = 0.72f + 0.28f * p
                    scaleY = 0.88f + 0.12f * p
                    translationY = (1f - p) * shiftPx
                }
            }
            .background(fluent.canvas.copy(alpha = 0.96f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(fluent.border)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = safeBottomPad)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .registerFocusedTextFieldBounds(),
                shape = RoundedCornerShape(20.dp),
                color = fluent.surfaceElevated,
                shadowElevation = 6.dp,
                border = BorderStroke(
                    1.dp,
                    if (isFocused) fluent.accent.copy(alpha = 0.45f) else fluent.borderStrong
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_search),
                        contentDescription = null,
                        tint = fluent.accent,
                        modifier = Modifier.size(20.dp)
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = fluent.textPrimary),
                        cursorBrush = SolidColor(fluent.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                PlatformIme.dismissKeyboard()
                                onDone()
                            },
                            onSearch = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                PlatformIme.dismissKeyboard()
                                onDone()
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { isFocused = it.isFocused }
                            .focusRequester(focusRequester),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = placeholder,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = fluent.textTertiary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        onClearText()
                                        runCatching { focusRequester.requestFocus() }
                                        keyboardController?.show()
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier.size(22.dp),
                                shape = CircleShape,
                                color = fluent.textPrimary.copy(alpha = 0.10f)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_backspace),
                                        contentDescription = "Clear search text",
                                        tint = fluent.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(22.dp)
                            .background(fluent.border)
                    )
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                PlatformIme.dismissKeyboard()
                                onCancel()
                            }),
                        shape = CircleShape,
                        color = fluent.sunken,
                        border = BorderStroke(1.dp, fluent.borderStrong)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_close),
                                contentDescription = "Cancel search",
                                tint = fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                PlatformIme.dismissKeyboard()
                                onDone()
                            }),
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.accent
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Done",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.onAccent,
                                maxLines = 1,
                                softWrap = false
                            )
                            Icon(
                                painter = painterResource(Res.drawable.ic_check),
                                contentDescription = null,
                                tint = fluent.onAccent,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
