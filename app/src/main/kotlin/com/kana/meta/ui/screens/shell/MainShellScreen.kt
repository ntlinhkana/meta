package com.kana.meta.ui.screens.shell

import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.components.AnchorBoundsRegistry
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.CompactInfinitePageIndicatorPill
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FloatingControlHeight
import com.kana.meta.ui.components.FloatingHostOverlayBottomOffset
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FloatingOverlayClusterGap
import com.kana.meta.ui.components.FloatingOverlayHorizontalMargin
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FluentBottomBarCradleProtrusion
import com.kana.meta.ui.components.FluentBottomBarRowHeight
import com.kana.meta.ui.components.FluentBottomNavBar
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LocalAnchorBoundsRegistry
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
import com.kana.meta.ui.components.ShellAnchorKey
import com.kana.meta.ui.components.ShellOverlayBridge
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.animateBottomChromeSlide
import com.kana.meta.ui.components.animateEndFabSlide
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.clampUnitAlpha
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import com.kana.meta.ui.components.registerShellAnchor
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberLucianUndoController
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderAboveSharedCoverOverlay
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun MainShellScreen(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenReaderDirect: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onSearchOnlineQuery: (String) -> Unit,
    onOpenRandomGallery: (Int) -> Unit,
    onOpenRandomFavorite: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenRelated: (Int, String) -> Unit = { _, _ -> },
    onOpenLogin: () -> Unit,
    onOpenRegister: () -> Unit = onOpenLogin,
    onOpenApiKey: () -> Unit,
    onOpenUserProfile: (Int, String, String) -> Unit,
    onOpenManageTags: () -> Unit,
    onOpenStatusViewer: () -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReadingInsights: () -> Unit,
    onOpenOnboarding: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val activeTab by viewModel.activeTab.collectAsState()
    val selectionModeFlow = remember(viewModel) {
        viewModel.downloadedState.map { it.selectionMode }.distinctUntilChanged()
    }
    val downloadedSelectionMode by selectionModeFlow.collectAsState(initial = false)
    val favSelectionFlow = remember(viewModel) {
        viewModel.favoriteState.map { it.selectionMode }.distinctUntilChanged()
    }
    val favoriteSelectionMode by favSelectionFlow.collectAsState(initial = false)
    val homeHasMultiPageFlow = remember(viewModel) {
        viewModel.homeState
            .map { it.totalPages > 1 && (it.galleries.isNotEmpty() || it.turningPage) }
            .distinctUntilChanged()
    }
    val homeHasMultiPage by homeHasMultiPageFlow.collectAsState(initial = false)
    val favHasMultiPageFlow = remember(viewModel) {
        viewModel.favoriteState
            .map { it.totalPages > 1 && it.galleries.isNotEmpty() }
            .distinctUntilChanged()
    }
    val favHasMultiPage by favHasMultiPageFlow.collectAsState(initial = false)
    val isSessionLocked by viewModel.container.isSessionLocked.collectAsState()
    val favoriteSearchDraft by viewModel.favoriteSearchDraft.collectAsState()
    val downloadedSearchDraft by viewModel.downloadedSearchDraft.collectAsState()
    val settingsSearchQuery by viewModel.settingsSearchQuery.collectAsState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }

    var favSearchOpen by rememberSaveable { mutableStateOf(false) }
    var downSearchOpen by rememberSaveable { mutableStateOf(false) }
    var settingsSearchOpen by rememberSaveable { mutableStateOf(false) }
    var favSearchFocusNonce by remember { mutableIntStateOf(0) }
    var downSearchFocusNonce by remember { mutableIntStateOf(0) }
    var settingsSearchFocusNonce by remember { mutableIntStateOf(0) }
    var showQuickSearchMenu by remember { mutableStateOf(false) }
    var quickMenuClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickMenuFabBounds by remember { mutableStateOf(Rect.Zero) }
    var cardPeekActive by remember { mutableStateOf(false) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    var showRandomHistorySheet by remember { mutableStateOf(false) }
    var lastRandomTapUptimeMs by remember { mutableLongStateOf(0L) }
    var previousTabIndex by remember { mutableIntStateOf(activeTab.ordinal) }
    var lastSelectedTabIndex by remember { mutableIntStateOf(activeTab.ordinal) }
    var randomOverlayPhase by remember { mutableStateOf(RandomShuffleOverlayPhase.HIDDEN) }
    var randomOverlayPreferFavorite by remember { mutableStateOf(false) }
    var revealedRandomCandidate by remember { mutableStateOf<RandomRollCandidate?>(null) }
    var rollTriggerNonce by remember { mutableIntStateOf(0) }
    var randomRollJob by remember { mutableStateOf<Job?>(null) }
    var randomCloseJob by remember { mutableStateOf<Job?>(null) }
    val randomOverlayActive = randomOverlayPhase != RandomShuffleOverlayPhase.HIDDEN
    val isRollingRandom = randomOverlayPhase == RandomShuffleOverlayPhase.SHUFFLING ||
        randomOverlayPhase == RandomShuffleOverlayPhase.REVEALING
    val anchorRegistry = remember { AnchorBoundsRegistry() }
    val flyingArcController = remember { LucianFlyingArcController() }
    val undoController = rememberLucianUndoController(
        statusFeedback = viewModel.container.statusFeedback
    )
    val layoutDirection = LocalLayoutDirection.current
    val stableShellNavInset = rememberMainShellNavBarInset()

    fun closeAllBottomSearchBars() {
        favSearchOpen = false
        downSearchOpen = false
        settingsSearchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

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
                delay(if (reduceMotion) 320L else 500L)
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
    val homeBackdropState = rememberContentBackdropState()
    val favoriteBackdropState = rememberContentBackdropState()
    val downloadedBackdropState = rememberContentBackdropState()
    val settingsBackdropState = rememberContentBackdropState()
    val tabBackdropStates = remember(
        homeBackdropState,
        favoriteBackdropState,
        downloadedBackdropState,
        settingsBackdropState
    ) {
        listOf(
            homeBackdropState,
            favoriteBackdropState,
            downloadedBackdropState,
            settingsBackdropState
        )
    }
    val activeTabBackdropState = tabBackdropStates[activeTab.ordinal]
    val randomBackdropBlurProgressState = animateFloatAsState(
        targetValue = if (randomOverlayActive && !reduceMotion) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 180,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "random_shuffle_backdrop_blur"
    )
    val randomBackdropBlurProvider = remember(randomBackdropBlurProgressState) {
        { randomBackdropBlurProgressState.value }
    }
    SideEffect {
        tabBackdropStates.forEachIndexed { idx, state ->
            val desired = if (idx == activeTab.ordinal) randomBackdropBlurProvider else null
            if (state.ambientBlurProgressProvider !== desired) {
                state.ambientBlurProgressProvider = desired
            }
        }
    }
    val shellOverlayBridge = remember(tabBackdropStates) {
        ShellOverlayBridge(
            tabBackdropStates = tabBackdropStates,
            onDismissSearchFabMenu = {
                showQuickSearchMenu = false
                cancelRandomRollAnimatedState.value()
            }
        )
    }
    shellOverlayBridge.activeTabIndex = activeTab.ordinal
    shellOverlayBridge.searchFabMenuActive = showQuickSearchMenu ||
        (activeTabBackdropState.isOverlayMounted && !activeTabBackdropState.hasPeekingCard) ||
        (randomOverlayActive && !reduceMotion)
    shellOverlayBridge.cardPeekActive = cardPeekActive

    fun triggerRandomRoll(preferFavorite: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (isRollingRandom || now - lastRandomTapUptimeMs < 450L) return
        lastRandomTapUptimeMs = now
        closeAllBottomSearchBars()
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
                                val request = CoverImageRequestFactory.build(context, rawCover)
                                if (request != null) {
                                    val disposable = viewModel.container.httpProvider.imageLoader.enqueue(request)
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

    fun openTabBottomSearch(tab: MainShellTab) {
        showQuickSearchMenu = false
        when (tab) {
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

    val mountedTabs = remember {
        mutableStateMapOf<MainShellTab, Boolean>(activeTab to true)
    }

    LaunchedEffect(Unit) {
        viewModel.container.randomGalleryPool.warmUp()
    }

    LaunchedEffect(activeTab) {
        if (mountedTabs[activeTab] != true) {
            mountedTabs[activeTab] = true
        }
        if (activeTab.ordinal != lastSelectedTabIndex) {
            previousTabIndex = lastSelectedTabIndex
            lastSelectedTabIndex = activeTab.ordinal
        }
        closeAllBottomSearchBars()
        cancelRandomRoll()
        showQuickSearchMenu = false
        shellOverlayBridge.dismissActiveCardPeek?.invoke()
        cardPeekActive = false
        shellOverlayBridge.onActiveTabSwitched(activeTab.ordinal)
    }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            closeAllBottomSearchBars()
            cancelRandomRoll()
        }
    }

    LaunchedEffect(downloadedSelectionMode, favoriteSelectionMode) {
        if (downloadedSelectionMode && downSearchOpen) {
            downSearchOpen = false
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        if (favoriteSelectionMode && favSearchOpen) {
            favSearchOpen = false
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onShellResumed()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        closeAllBottomSearchBars()
        cancelRandomRoll()
        viewModel.onShellPaused()
    }

    val activeInlineSearchOpen = when (activeTab) {
        MainShellTab.HOME -> false
        MainShellTab.FAVORITE -> favSearchOpen
        MainShellTab.DOWNLOADED -> downSearchOpen
        MainShellTab.SETTINGS -> settingsSearchOpen
    }

    val showHomePagerOrPillInShell = activeTab == MainShellTab.HOME && homeHasMultiPage
    val showFavPagerOrPillInShell = activeTab == MainShellTab.FAVORITE && favHasMultiPage
    val pagerVisibleInShell = (showHomePagerOrPillInShell || showFavPagerOrPillInShell) &&
        !cardPeekActive &&
        !showQuickSearchMenu &&
        !activeInlineSearchOpen
    val shellBottomClearance = FluentBottomBarContentClearance + stableShellNavInset + 14.dp
    val undoExtraLiftPx by animateFloatAsState(
        targetValue = if (pagerVisibleInShell) with(density) { 58.dp.toPx() } else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 240,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "undoBottomLiftPx"
    )

    var lastSearchOverlayTab by remember { mutableStateOf(MainShellTab.FAVORITE) }
    SideEffect {
        if (activeInlineSearchOpen && activeTab != MainShellTab.HOME) {
            lastSearchOverlayTab = activeTab
        }
    }

    BackHandler(enabled = activeInlineSearchOpen || downloadedSelectionMode || favoriteSelectionMode || activeTab != MainShellTab.HOME) {
        when {
            activeTab == MainShellTab.DOWNLOADED && downloadedSelectionMode -> viewModel.clearDownloadedSelection()
            activeTab == MainShellTab.FAVORITE && favoriteSelectionMode -> viewModel.clearFavoriteSelection()
            activeInlineSearchOpen -> closeAllBottomSearchBars()
            downloadedSelectionMode -> viewModel.clearDownloadedSelection()
            favoriteSelectionMode -> viewModel.clearFavoriteSelection()
            activeTab != MainShellTab.HOME -> viewModel.selectTab(MainShellTab.HOME)
        }
    }

    CompositionLocalProvider(
        LocalAnchorBoundsRegistry provides anchorRegistry,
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
            val rtlSign = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
            val effectivePrevTabIndex = if (activeTab.ordinal != lastSelectedTabIndex) {
                lastSelectedTabIndex
            } else {
                previousTabIndex
            }
            val moveDirection = (if (activeTab.ordinal >= effectivePrevTabIndex) 1f else -1f) * rtlSign
            val initialTabOnMount = remember { activeTab }
            MainShellTab.entries.forEach { tab ->
                key(tab) {
                    if (mountedTabs[tab] == true || activeTab == tab) {
                        val isSelected = activeTab == tab
                        val targetTranslation = when {
                            reduceMotion || isSelected -> 0f
                            tab.ordinal == effectivePrevTabIndex -> -moveDirection * slideDistancePx
                            tab.ordinal < activeTab.ordinal -> -rtlSign * slideDistancePx
                            else -> rtlSign * slideDistancePx
                        }
                        val startOnLaunch = isSelected && tab == initialTabOnMount
                        val tabAlphaAnim = remember {
                            Animatable(if (startOnLaunch) 1f else 0f)
                        }
                        val tabSlideAnim = remember {
                            Animatable(
                                when {
                                    reduceMotion || startOnLaunch -> 0f
                                    isSelected -> moveDirection * slideDistancePx
                                    else -> targetTranslation
                                }
                            )
                        }
                        LaunchedEffect(isSelected, targetTranslation, reduceMotion) {
                            val alphaTarget = if (isSelected) 1f else 0f
                            val alphaDuration = if (reduceMotion) 90 else 180
                            val slideTarget = if (reduceMotion) 0f else targetTranslation
                            if (reduceMotion) {
                                tabSlideAnim.snapTo(0f)
                                tabAlphaAnim.animateTo(
                                    targetValue = alphaTarget,
                                    animationSpec = tween(
                                        durationMillis = alphaDuration,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            } else {
                                coroutineScope {
                                    launch {
                                        tabAlphaAnim.animateTo(
                                            targetValue = alphaTarget,
                                            animationSpec = tween(
                                                durationMillis = alphaDuration,
                                                easing = FastOutSlowInEasing
                                            )
                                        )
                                    }
                                    launch {
                                        if (!isSelected && tabAlphaAnim.value <= 0.01f) {
                                            tabSlideAnim.snapTo(slideTarget)
                                        } else {
                                            tabSlideAnim.animateTo(
                                                targetValue = slideTarget,
                                                animationSpec = tween(
                                                    durationMillis = 180,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            if (tab == MainShellTab.SETTINGS && !isSelected) {
                                viewModel.consumeDeferredSettingsResetIfHidden()
                            }
                        }
                        val baseModifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (isSelected) 1f else 0f)
                            .graphicsLayer {
                                alpha = tabAlphaAnim.value.coerceIn(0f, 1f)
                                translationX = if (reduceMotion) 0f else tabSlideAnim.value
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
                                        onCloseSearch = { closeAllBottomSearchBars() },
                                        onOpenSearch = { openTabBottomSearch(MainShellTab.FAVORITE) },
                                        onOpenGallery = onOpenGallery,
                                        onOpenGalleryById = onOpenGalleryById,
                                        onOpenRandomFavorite = onOpenRandomFavorite,
                                        onOpenReaderDirect = onOpenReaderDirect,
                                        onSearchOnlineQuery = onSearchOnlineQuery,
                                        onOpenRelated = onOpenRelated,
                                        onCardPeekActiveChanged = { cardPeekActive = it }
                                    )
                                    MainShellTab.DOWNLOADED -> DownloadedTab(
                                        viewModel = viewModel,
                                        isActiveTab = isSelected,
                                        searchOpen = downSearchOpen,
                                        externalOpenStudioNonce = 0,
                                        onCloseSearch = { closeAllBottomSearchBars() },
                                        onOpenSearch = { openTabBottomSearch(MainShellTab.DOWNLOADED) },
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
                                        onCloseSearch = { closeAllBottomSearchBars() },
                                        onOpenSearch = { openTabBottomSearch(MainShellTab.SETTINGS) },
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
        }

        HostPagerAndSearchFabOverlay(
            viewModel = viewModel,
            activeTab = activeTab,
            activeInlineSearchOpen = activeInlineSearchOpen,
            anySelectionMode = downloadedSelectionMode || favoriteSelectionMode,
            imeVisible = imeVisible,
            hideAllForCardPeek = cardPeekActive,
            hideSearchFabForOverlay = showQuickSearchMenu ||
                (activeTabBackdropState.isOverlayMounted && !activeTabBackdropState.hasPeekingCard),
            blurForRandomOverlay = randomOverlayActive && !reduceMotion,
            anchorRegistry = anchorRegistry,
            onSearchFabLongClick = { fabBounds ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                activeTabBackdropState.invalidateSnapshot()
                quickMenuClipboardCode = readSafeClipboardGalleryCode(context)
                quickMenuFabBounds = fabBounds
                showQuickSearchMenu = true
            },
            onSearchFabClick = {
                if (activeTab == MainShellTab.HOME) {
                    onOpenSearch()
                } else if (activeInlineSearchOpen) {
                    closeAllBottomSearchBars()
                } else {
                    openTabBottomSearch(activeTab)
                }
            }
        )

        val activeStageBounds = shellOverlayBridge.activeTabContentBoundsInRoot
        if ((showQuickSearchMenu || (activeTabBackdropState.isOverlayMounted && !activeTabBackdropState.hasPeekingCard)) &&
            activeStageBounds.width > 1f &&
            activeStageBounds.height > 1f
        ) {
            key(activeTab) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = activeStageBounds.left
                            translationY = activeStageBounds.top
                        }
                        .size(
                            width = with(density) { activeStageBounds.width.toDp() },
                            height = with(density) { activeStageBounds.height.toDp() }
                        )
                        .zIndex(5f)
                        .renderAboveSharedCoverOverlay(zIndex = 5f)
                ) {
                    QuickSearchFabMenuOverlay(
                        visible = showQuickSearchMenu,
                        backdropState = activeTabBackdropState,
                        clipboardCode = quickMenuClipboardCode,
                        onDismiss = { showQuickSearchMenu = false },
                        onOpenFilterTags = onOpenManageTags,
                        onOpenHistory = onOpenHistory,
                        onOpenCodeDialog = { showJumpToCodeDialog = true },
                        fabBoundsInRoot = quickMenuFabBounds,
                        bottomSafeInset = FluentBottomBarContentClearance + stableShellNavInset,
                        isSessionLocked = isSessionLocked
                    )
                }
            }
        }

        if (randomOverlayActive) {
            val hasValidStageBounds = activeStageBounds.width > 1f && activeStageBounds.height > 1f
            val shuffleHostModifier = if (hasValidStageBounds) {
                Modifier
                    .graphicsLayer {
                        translationX = activeStageBounds.left
                        translationY = activeStageBounds.top
                    }
                    .size(
                        width = with(density) { activeStageBounds.width.toDp() },
                        height = with(density) { activeStageBounds.height.toDp() }
                    )
            } else {
                Modifier.fillMaxSize()
            }
            Box(
                modifier = shuffleHostModifier
                    .zIndex(5f)
                    .renderAboveSharedCoverOverlay(zIndex = 5f)
            ) {
                RandomCardShuffleOverlay(
                    phase = randomOverlayPhase,
                    preferFavorite = randomOverlayPreferFavorite,
                    revealedCandidate = revealedRandomCandidate,
                    onCancel = { cancelRandomRoll(animated = true) },
                    onCloseSettled = {
                        randomCloseJob?.cancel()
                        randomCloseJob = null
                        if (randomOverlayPhase == RandomShuffleOverlayPhase.CLOSING) {
                            randomOverlayPhase = RandomShuffleOverlayPhase.HIDDEN
                            revealedRandomCandidate = null
                        }
                    },
                    onRevealSettled = { candidate ->
                        randomRollJob?.cancel()
                        randomRollJob = null
                        randomCloseJob?.cancel()
                        randomCloseJob = null
                        randomOverlayPhase = RandomShuffleOverlayPhase.HIDDEN
                        revealedRandomCandidate = null
                        if (candidate.randomMode == "RANDOM_FAVORITE") {
                            onOpenRandomFavorite(candidate.galleryId)
                        } else {
                            onOpenRandomGallery(candidate.galleryId)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    bottomClearance = FluentBottomBarContentClearance + stableShellNavInset
                )
            }
        }

        FluentBottomNavBar(
            activeTab = activeTab,
            onSelectTab = { viewModel.onTabSelectedOrReselected(it) },
            onRandomClick = {
                triggerRandomRoll(preferFavorite = false)
            },
            onRandomLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showRandomHistorySheet = true
            },
            onTabIconBoundsInRoot = { tab, rect ->
                if (!activeInlineSearchOpen) {
                    when (tab) {
                        MainShellTab.FAVORITE -> {
                            anchorRegistry.update(ShellAnchorKey.NAV_FAVORITE_ICON, rect)
                            flyingArcController.registerTarget(
                                kind = FlyingArcTargetKind.FAVORITE_ADD,
                                centerInRoot = rect.center
                            )
                        }
                        MainShellTab.DOWNLOADED -> {
                            anchorRegistry.update(ShellAnchorKey.NAV_DOWNLOADED_ICON, rect)
                            flyingArcController.registerTarget(
                                kind = FlyingArcTargetKind.DOWNLOAD_ADD,
                                centerInRoot = rect.center
                            )
                        }
                        else -> Unit
                    }
                }
            },
            isRollingRandom = isRollingRandom,
            rollTriggerNonce = rollTriggerNonce,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(4f)
                .renderAboveSharedCoverOverlay(zIndex = 4f)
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
                .windowInsetsBottomHeight(WindowInsets.navigationBarsIgnoringVisibility)
                .zIndex(4f)
                .renderAboveSharedCoverOverlay(zIndex = 4f)
                .animateBottomChromeSlide()
                .background(fluent.navBarBg)
        )

        val searchOverlayTab = if (activeInlineSearchOpen && activeTab != MainShellTab.HOME) {
            activeTab
        } else {
            lastSearchOverlayTab
        }
        val activeSearchQuery = when (searchOverlayTab) {
            MainShellTab.FAVORITE -> favoriteSearchDraft
            MainShellTab.DOWNLOADED -> downloadedSearchDraft
            MainShellTab.SETTINGS -> settingsSearchQuery
            MainShellTab.HOME -> ""
        }
        val activeSearchPlaceholder = when (searchOverlayTab) {
            MainShellTab.FAVORITE -> "Search favorites..."
            MainShellTab.DOWNLOADED -> "Search downloaded title, artist, tag, #ID..."
            MainShellTab.SETTINGS -> "Search settings (theme, sort, backup, zoom...)"
            MainShellTab.HOME -> "Search..."
        }
        val activeSearchFocusNonce = when (searchOverlayTab) {
            MainShellTab.FAVORITE -> favSearchFocusNonce
            MainShellTab.DOWNLOADED -> downSearchFocusNonce
            MainShellTab.SETTINGS -> settingsSearchFocusNonce
            MainShellTab.HOME -> 0
        }

        FluentShellBottomSearchOverlay(
            visible = activeInlineSearchOpen,
            query = activeSearchQuery,
            placeholder = activeSearchPlaceholder,
            focusRequestNonce = activeSearchFocusNonce,
            onQueryChange = { next ->
                when (searchOverlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft(next, immediate = false)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft(next, immediate = false)
                    MainShellTab.SETTINGS -> viewModel.updateSettingsSearchQuery(next)
                    MainShellTab.HOME -> Unit
                }
            },
            onClearText = {
                when (searchOverlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft("", immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft("", immediate = true)
                    MainShellTab.SETTINGS -> viewModel.updateSettingsSearchQuery("")
                    MainShellTab.HOME -> Unit
                }
            },
            onCancel = {
                when (searchOverlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft("", immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft("", immediate = true)
                    MainShellTab.SETTINGS -> viewModel.updateSettingsSearchQuery("")
                    MainShellTab.HOME -> Unit
                }
                closeAllBottomSearchBars()
            },
            onDone = {
                when (searchOverlayTab) {
                    MainShellTab.FAVORITE -> viewModel.setFavoriteSearchDraft(favoriteSearchDraft, immediate = true)
                    MainShellTab.DOWNLOADED -> viewModel.setDownloadedSearchDraft(downloadedSearchDraft, immediate = true)
                    MainShellTab.SETTINGS -> Unit
                    MainShellTab.HOME -> Unit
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
            bottomPadding = shellBottomClearance,
            modifier = Modifier
                .zIndex(4.5f)
                .graphicsLayer {
                    translationY = -undoExtraLiftPx
                }
        )

        LucianArcFeedbackOverlay(
            controller = flyingArcController,
            bottomClearanceDp = shellBottomClearance,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(5.5f)
        )
        }
    }

    BackHandler(enabled = randomOverlayActive) {
        cancelRandomRoll(animated = true)
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickMenuClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById(code) },
        isSessionLocked = isSessionLocked,
        container = viewModel.container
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
}

@Composable
private fun BoxScope.HostPagerAndSearchFabOverlay(
    viewModel: MainShellViewModel,
    activeTab: MainShellTab,
    activeInlineSearchOpen: Boolean,
    anySelectionMode: Boolean,
    imeVisible: Boolean,
    hideAllForCardPeek: Boolean,
    hideSearchFabForOverlay: Boolean,
    blurForRandomOverlay: Boolean,
    anchorRegistry: AnchorBoundsRegistry,
    onSearchFabLongClick: (Rect) -> Unit,
    onSearchFabClick: () -> Unit
) {
    val homeState by viewModel.homeState.collectAsState()
    val favoriteState by viewModel.favoriteState.collectAsState()
    val downloadedState by viewModel.downloadedState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val searchFabVisible by viewModel.searchFabVisible.collectAsState()
    val activeSettingsCategoryId by viewModel.settingsActiveCategoryId.collectAsState()
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    var showHostJumpSheet by remember { mutableStateOf(false) }
    var lastPagerFavContext by remember { mutableStateOf(activeTab == MainShellTab.FAVORITE) }
    SideEffect {
        if (activeTab == MainShellTab.HOME || activeTab == MainShellTab.FAVORITE) {
            lastPagerFavContext = activeTab == MainShellTab.FAVORITE
        }
    }

    val activeScrollTracker = when (activeTab) {
        MainShellTab.HOME -> viewModel.homeScrollTracker
        MainShellTab.FAVORITE -> viewModel.favoriteScrollTracker
        MainShellTab.DOWNLOADED -> viewModel.downloadedScrollTracker
        MainShellTab.SETTINGS -> activeSettingsCategoryId?.let {
            viewModel.settingsCategoryScrollTracker(it)
        } ?: viewModel.settingsScrollTracker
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
    val showHostPager = (showHomePager || showFavPager) &&
        !hideAllForCardPeek &&
        !hideSearchFabForOverlay &&
        !activeInlineSearchOpen
    val showCompactInfinitePill = !showHostPager &&
        (showInfiniteHomePill || showInfiniteFavPill) &&
        !hideAllForCardPeek &&
        !hideSearchFabForOverlay &&
        !activeInlineSearchOpen
    val isFavContext = when (activeTab) {
        MainShellTab.HOME -> false
        MainShellTab.FAVORITE -> true
        else -> lastPagerFavContext
    }
    val hostPagerPage = if (isFavContext) favoriteState.page else homeState.page
    val hostPagerTotal = if (isFavContext) favoriteState.totalPages else homeState.totalPages
    val showSearchFab = (activeTab == MainShellTab.HOME || searchFabVisible) &&
        !anySelectionMode &&
        !hideAllForCardPeek &&
        !activeInlineSearchOpen
    val showDownloadedRefreshFab = activeTab == MainShellTab.DOWNLOADED &&
        showSearchFab &&
        !hideSearchFabForOverlay
    val showBackToTop = activeScrollTracker.isScrolledDown &&
        !hideAllForCardPeek &&
        !hideSearchFabForOverlay &&
        !activeInlineSearchOpen &&
        !imeVisible &&
        !anySelectionMode

    val stableNavBarInset = rememberMainShellNavBarInset()
    val horizontalNavPadding = WindowInsets.navigationBars
        .only(WindowInsetsSides.Horizontal)
        .asPaddingValues()

    val overlayBlurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurForRandomOverlay) {
        Modifier.blur(6.dp, BlurredEdgeTreatment.Unbounded)
    } else {
        Modifier
    }

    val fabBottomPadding = FloatingHostOverlayBottomOffset + stableNavBarInset
    val auxFabSize = 46.dp
    val auxFabEndPadding = FloatingOverlayHorizontalMargin + (FloatingControlHeight - auxFabSize) / 2
    val auxFirstSlotBottomPadding = fabBottomPadding + FloatingControlHeight + 10.dp
    val refreshSlotHeightPx = with(density) { (auxFabSize + 10.dp).toPx() }
    val backToTopShiftPx by animateFloatAsState(
        targetValue = if (showDownloadedRefreshFab) refreshSlotHeightPx else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 260,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "backToTopRefreshShift"
    )
    val refreshFabProgress by animateFloatAsState(
        targetValue = if (showDownloadedRefreshFab) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = if (showDownloadedRefreshFab) 220 else 160,
            easing = if (showDownloadedRefreshFab) LucianMotionTokens.Spring else LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "downloadedRefreshFabProgress"
    )

    Box(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .zIndex(3f)
            .renderAboveSharedCoverOverlay(zIndex = 3f)
            .then(overlayBlurModifier)
            .padding(horizontalNavPadding)
            .padding(
                start = FloatingOverlayHorizontalMargin,
                end = FloatingOverlayHorizontalMargin + FloatingControlHeight + FloatingOverlayClusterGap,
                bottom = fabBottomPadding
            )
            .heightIn(min = FloatingControlHeight)
            .animateBottomChromeSlide(),
        contentAlignment = if (showCompactInfinitePill) Alignment.CenterEnd else Alignment.Center
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = showHostPager,
            enter = if (reduceMotion) {
                fadeIn(tween(1))
            } else {
                fadeIn(tween(240, easing = SmoothOutEasing)) +
                    slideInVertically(tween(320, easing = SmoothOutEasing)) { it }
            },
            exit = if (reduceMotion) {
                fadeOut(tween(1))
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
                    isLoading = if (isFavContext) {
                        favoriteState.loading
                    } else {
                        homeState.loading || homeState.turningPage
                    },
                    loadedPage = if (isFavContext) {
                        favoriteState.page
                    } else {
                        homeState.loadedPage.takeIf { it > 0 } ?: homeState.page
                    }
                )
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = showCompactInfinitePill,
            enter = if (reduceMotion) {
                fadeIn(tween(1))
            } else {
                fadeIn(tween(200, easing = SmoothOutEasing)) +
                    slideInVertically(tween(240, easing = SmoothOutEasing)) { it }
            },
            exit = if (reduceMotion) {
                fadeOut(tween(1))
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

    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .zIndex(4f)
            .renderAboveSharedCoverOverlay(zIndex = 4f)
            .then(overlayBlurModifier)
            .padding(horizontalNavPadding)
            .padding(end = auxFabEndPadding, bottom = auxFirstSlotBottomPadding)
            .animateEndFabSlide()
            .graphicsLayer {
                translationY = -backToTopShiftPx
            }
    ) {
        LucianBackToTopButton(
            visible = showBackToTop,
            progressProvider = { activeScrollTracker.scrollProgress },
            onClick = {
                when (activeTab) {
                    MainShellTab.HOME -> viewModel.requestHomeScrollToTop(ScrollTopDispatchMode.ANIMATE)
                    MainShellTab.FAVORITE -> viewModel.requestFavoriteScrollToTop(ScrollTopDispatchMode.ANIMATE)
                    MainShellTab.DOWNLOADED -> viewModel.requestDownloadedScrollToTop(ScrollTopDispatchMode.ANIMATE)
                    MainShellTab.SETTINGS -> viewModel.requestSettingsScrollToTop(ScrollTopDispatchMode.ANIMATE)
                }
            },
            isScrollingProvider = { activeScrollTracker.isScrollInProgress }
        )
    }

    if (showDownloadedRefreshFab || refreshFabProgress > 0.01f) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .zIndex(4f)
                .renderAboveSharedCoverOverlay(zIndex = 4f)
                .then(overlayBlurModifier)
                .padding(horizontalNavPadding)
                .padding(end = auxFabEndPadding, bottom = auxFirstSlotBottomPadding)
                .animateEndFabSlide()
                .graphicsLayer {
                    val clamped = clampUnitAlpha(refreshFabProgress)
                    val s = if (reduceMotion) 1f else (0.82f + 0.18f * refreshFabProgress).coerceIn(0.6f, 1.08f)
                    alpha = clamped
                    scaleX = s
                    scaleY = s
                    translationY = if (reduceMotion) 0f else (1f - clamped) * 14.dp.toPx()
                    transformOrigin = TransformOrigin.Center
                }
                .focusProperties { canFocus = showDownloadedRefreshFab }
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.borderStrong),
                shadowElevation = 6.dp,
                modifier = Modifier.size(auxFabSize)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SpinningRefreshIconButton(
                        refreshing = downloadedState.loading || downloadedState.backgroundSyncing,
                        contentDescription = "Rescan library",
                        onClick = {
                            if (showDownloadedRefreshFab) {
                                viewModel.loadDownloaded(forceRescan = true, userInitiated = true)
                            }
                        }
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .zIndex(4f)
            .renderAboveSharedCoverOverlay(zIndex = 4f)
            .then(overlayBlurModifier)
            .padding(horizontalNavPadding)
            .padding(end = FloatingOverlayHorizontalMargin, bottom = fabBottomPadding)
            .animateEndFabSlide()
            .registerShellAnchor(ShellAnchorKey.SEARCH_FAB, anchorRegistry)
    ) {
        FloatingMonetActionButton(
            visible = showSearchFab,
            iconRes = R.drawable.ic_search,
            contentDescription = "Search",
            onClick = onSearchFabClick,
            onLongClickWithBounds = onSearchFabLongClick,
            hiddenForOverlay = hideSearchFabForOverlay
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

    var mounted by remember { mutableStateOf(visible) }
    val revealAnim = remember { Animatable(if (visible) 1f else 0f) }

    LaunchedEffect(visible, reduceMotion) {
        if (visible) {
            mounted = true
            if (reduceMotion) {
                revealAnim.snapTo(1f)
            } else {
                revealAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = 300,
                        easing = LucianMotionTokens.Spring
                    )
                )
            }
        } else if (mounted) {
            if (reduceMotion) {
                revealAnim.snapTo(0f)
            } else {
                revealAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = 220,
                        easing = LucianMotionTokens.Ease
                    )
                )
            }
            mounted = false
        }
    }

    if (!mounted) return

    val focusRequester = remember { FocusRequester() }
    var isSearchFieldFocused by remember { mutableStateOf(false) }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(text = query, selection = TextRange(query.length)))
    }

    LaunchedEffect(query) {
        if (query != textFieldValue.text) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
        }
    }

    LaunchedEffect(visible, focusRequestNonce) {
        if (visible) {
            textFieldValue = TextFieldValue(text = query, selection = TextRange(query.length))
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val clearInteraction = remember { MutableInteractionSource() }
    val clearPressed by clearInteraction.collectIsPressedAsState()
    val cancelInteraction = remember { MutableInteractionSource() }
    val cancelPressed by cancelInteraction.collectIsPressedAsState()
    val doneInteraction = remember { MutableInteractionSource() }
    val donePressed by doneInteraction.collectIsPressedAsState()

    val pressSpec = remember(reduceMotion) {
        DesignBookmarkMotionTokens.CommandButton.pressSpring(reduceMotion = reduceMotion)
    }
    val clearPressScale = animateFloatAsState(
        targetValue = if (clearPressed && !reduceMotion) DesignBookmarkMotionTokens.CommandButton.PRESSED_SCALE else 1f,
        animationSpec = pressSpec,
        label = "shellSearchClearScale"
    )
    val cancelPressScale = animateFloatAsState(
        targetValue = if (cancelPressed && !reduceMotion) DesignBookmarkMotionTokens.CommandButton.PRESSED_SCALE else 1f,
        animationSpec = pressSpec,
        label = "shellSearchCancelScale"
    )
    val donePressScale = animateFloatAsState(
        targetValue = if (donePressed && !reduceMotion) DesignBookmarkMotionTokens.CommandButton.PRESSED_SCALE else 1f,
        animationSpec = pressSpec,
        label = "shellSearchDoneScale"
    )

    val popShiftPx = with(density) { 20.dp.toPx() }
    val scrimBrush = remember(fluent.canvas) {
        Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                fluent.canvas.copy(alpha = 0.86f),
                fluent.canvas
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = revealAnim.value.coerceIn(0f, 1f)
            }
            .imePadding()
            .background(scrimBrush)
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val p = revealAnim.value
                    transformOrigin = TransformOrigin(0.92f, 1f)
                    if (reduceMotion) {
                        scaleX = 1f
                        scaleY = 1f
                        translationY = 0f
                    } else {
                        scaleX = 0.72f + 0.28f * p
                        scaleY = 0.88f + 0.12f * p
                        translationY = (1f - p) * popShiftPx
                    }
                },
            shape = RoundedCornerShape(20.dp),
            color = fluent.surfaceElevated,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                if (isSearchFieldFocused) fluent.accent.copy(alpha = 0.45f) else fluent.borderStrong
            )
        ) {
            BasicTextField(
                value = textFieldValue,
                onValueChange = { next ->
                    if (!visible) return@BasicTextField
                    textFieldValue = next
                    if (next.text != query) {
                        onQueryChange(next.text)
                    }
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = fluent.textPrimary
                ),
                cursorBrush = SolidColor(fluent.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (visible) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onDone()
                        }
                    },
                    onDone = {
                        if (visible) {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            onDone()
                        }
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { isSearchFieldFocused = it.isFocused }
                    .registerFocusedTextFieldBounds(),
                decorationBox = { innerTextField ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = null,
                            tint = fluent.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (textFieldValue.text.isEmpty()) {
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
                        if (textFieldValue.text.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .graphicsLayer {
                                        val s = clearPressScale.value
                                        scaleX = s
                                        scaleY = s
                                    }
                                    .clip(CircleShape)
                                    .clickable(
                                        enabled = visible,
                                        interactionSource = clearInteraction,
                                        indication = null,
                                        role = Role.Button
                                    ) {
                                        textFieldValue = TextFieldValue("", TextRange.Zero)
                                        onClearText()
                                        runCatching { focusRequester.requestFocus() }
                                        keyboardController?.show()
                                    }
                                    .semantics {
                                        contentDescription = "Clear search text"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(fluent.textPrimary.copy(alpha = 0.10f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_backspace),
                                        contentDescription = null,
                                        tint = fluent.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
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
                                .graphicsLayer {
                                    val s = cancelPressScale.value
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(CircleShape)
                                .clickable(
                                    enabled = visible,
                                    interactionSource = cancelInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    onCancel()
                                }
                                .semantics {
                                    contentDescription = "Cancel search"
                                },
                            shape = CircleShape,
                            color = fluent.sunken,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = null,
                                    tint = fluent.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .graphicsLayer {
                                    val s = donePressScale.value
                                    scaleX = s
                                    scaleY = s
                                }
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    enabled = visible,
                                    interactionSource = doneInteraction,
                                    indication = null,
                                    role = Role.Button
                                ) {
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    onDone()
                                }
                                .semantics {
                                    contentDescription = "Done"
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = fluent.accent
                        ) {
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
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
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = fluent.onAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}
