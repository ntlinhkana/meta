package com.kana.meta.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.core.policy.SafeBackPopGuard
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.LocalAnimatedVisibilityScope
import com.kana.meta.ui.components.LocalSharedCoverClearer
import com.kana.meta.ui.components.LocalSharedCoverGalleryId
import com.kana.meta.ui.components.LocalSharedTransitionScope
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.SmoothOutEasing
import com.kana.meta.ui.screens.auth.ApiKeyScreen
import com.kana.meta.ui.screens.auth.LoginScreen
import com.kana.meta.ui.screens.comments.CommentsScreen
import com.kana.meta.ui.screens.gallery.GalleryDetailScreen
import com.kana.meta.ui.screens.gallery.RelatedGalleriesScreen
import com.kana.meta.ui.screens.history.HistoryScreen
import com.kana.meta.ui.screens.insights.ReadingInsightsScreen
import com.kana.meta.ui.screens.onboarding.OnboardingScreen
import com.kana.meta.ui.screens.pin.PinLockScreen
import com.kana.meta.ui.screens.profile.UserProfileScreen
import com.kana.meta.ui.screens.reader.ReaderScreen
import com.kana.meta.ui.screens.search.FeedSubScreen
import com.kana.meta.ui.screens.search.SearchScreen
import com.kana.meta.ui.screens.shell.MainShellScreen
import com.kana.meta.ui.screens.shell.MainShellViewModel
import com.kana.meta.ui.screens.status.StatusManagerScreen
import com.kana.meta.ui.screens.status.StatusViewerScreen
import com.kana.meta.ui.screens.tags.ManageTagsScreen
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

private const val KEY_SHARED_COVER_ID = "meta_shared_cover_id"
private val LucianRoutePushEase = CubicBezierEasing(0.30f, 0.90f, 0.30f, 1.00f)
private const val LUCIAN_ROUTE_PUSH_MS = 500
private const val LUCIAN_ROUTE_REDUCE_MOTION_MS = 110
private const val LUCIAN_UNDERLYING_DIM_ALPHA = 0.12f
private const val LUCIAN_EDGE_SHADOW_ALPHA = 0.16f
private const val LUCIAN_EDGE_SHADOW_WIDTH_DP = 12f

private val lucianPushRoutes = setOf(
    MetaRoutes.MANAGE_TAGS,
    MetaRoutes.HISTORY,
    MetaRoutes.STATUS_VIEWER,
    MetaRoutes.STATUS_MANAGER,
    MetaRoutes.READING_INSIGHTS,
    MetaRoutes.LOGIN_PATTERN,
    MetaRoutes.API_KEY,
    MetaRoutes.USER_PROFILE,
    MetaRoutes.COMMENTS,
    MetaRoutes.RELATED_GALLERIES
)

private fun isLucianPushPair(
    initialRoute: String?,
    targetRoute: String?,
    isPop: Boolean
): Boolean {
    return if (!isPop) {
        targetRoute in lucianPushRoutes ||
            (targetRoute == MetaRoutes.ONBOARDING && initialRoute == MetaRoutes.MAIN_SHELL)
    } else {
        initialRoute in lucianPushRoutes ||
            (initialRoute == MetaRoutes.ONBOARDING && targetRoute == MetaRoutes.MAIN_SHELL)
    }
}

@Composable
private fun AnimatedVisibilityScope.LucianPushRouteChrome(
    isPushChild: Boolean,
    lucianTransitionActive: Boolean,
    isPopTransition: Boolean = false,
    content: @Composable () -> Unit
) {
    val reduceMotion = LocalReduceMotion.current
    val dimAlphaState = transition.animateFloat(
        transitionSpec = {
            if (!reduceMotion && lucianTransitionActive) {
                tween(
                    durationMillis = LUCIAN_ROUTE_PUSH_MS,
                    easing = LucianRoutePushEase
                )
            } else {
                snap()
            }
        },
        label = "lucian_nav_dim"
    ) { state ->
        when (state) {
            EnterExitState.Visible -> 0f
            EnterExitState.PreEnter -> if (!reduceMotion && lucianTransitionActive && (!isPushChild || isPopTransition)) {
                LUCIAN_UNDERLYING_DIM_ALPHA
            } else {
                0f
            }
            EnterExitState.PostExit -> if (!reduceMotion && lucianTransitionActive && (!isPushChild || !isPopTransition)) {
                LUCIAN_UNDERLYING_DIM_ALPHA
            } else {
                0f
            }
        }
    }
    val shadowAlphaState = transition.animateFloat(
        transitionSpec = {
            if (!reduceMotion && lucianTransitionActive) {
                tween(
                    durationMillis = LUCIAN_ROUTE_PUSH_MS,
                    easing = LucianRoutePushEase
                )
            } else {
                snap()
            }
        },
        label = "lucian_nav_shadow"
    ) { state ->
        when (state) {
            EnterExitState.Visible -> if (isPushChild) LUCIAN_EDGE_SHADOW_ALPHA else 0f
            EnterExitState.PreEnter, EnterExitState.PostExit -> 0f
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val shadowWidthPx = LUCIAN_EDGE_SHADOW_WIDTH_DP.dp.toPx()
                val shadowTopLeft = if (isRtl) {
                    Offset(size.width, 0f)
                } else {
                    Offset(-shadowWidthPx, 0f)
                }
                val shadowSize = Size(shadowWidthPx, size.height)
                val edgeShadowBrush = if (isRtl) {
                    Brush.horizontalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startX = size.width,
                        endX = size.width + shadowWidthPx
                    )
                } else {
                    Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = -shadowWidthPx,
                        endX = 0f
                    )
                }
                onDrawWithContent {
                    drawContent()
                    val dimAlpha = dimAlphaState.value
                    if (!reduceMotion && lucianTransitionActive && dimAlpha > 0.002f) {
                        drawRect(color = Color.Black, alpha = dimAlpha)
                    }
                    val isAnimating = transition.isRunning || transition.currentState != transition.targetState
                    val isUnderlyingSlide = lucianTransitionActive && (
                        !isPushChild ||
                            (!isPopTransition && transition.targetState == EnterExitState.PostExit) ||
                            (isPopTransition && transition.currentState == EnterExitState.PreEnter)
                        )
                    val isTopChildSlide = isPushChild && lucianTransitionActive && !isUnderlyingSlide
                    if (!reduceMotion && isTopChildSlide && isAnimating) {
                        val shadowAlpha = shadowAlphaState.value
                        if (shadowAlpha > 0.001f) {
                            drawRect(
                                brush = edgeShadowBrush,
                                topLeft = shadowTopLeft,
                                size = shadowSize,
                                alpha = shadowAlpha
                            )
                        }
                    }
                }
            }
    ) {
        content()
    }
}

private fun NavBackStackEntry.readSharedCoverId(fallbackMap: Map<String, Int>): Int {
    val fromHandle = if (lifecycle.currentState != Lifecycle.State.DESTROYED) {
        try {
            savedStateHandle.get<Int>(KEY_SHARED_COVER_ID)
        } catch (_: IllegalStateException) {
            null
        }
    } else {
        null
    }
    return fromHandle ?: fallbackMap[id] ?: -1
}

private fun NavBackStackEntry.writeSharedCoverId(
    value: Int,
    fallbackMap: MutableMap<String, Int>
) {
    fallbackMap[id] = value
    if (lifecycle.currentState != Lifecycle.State.DESTROYED) {
        try {
            savedStateHandle[KEY_SHARED_COVER_ID] = value
        } catch (_: IllegalStateException) {
        }
    }
}

private val SingleQualifierDisplayRegex = Regex(
    "^(?:artist|group|parody|character|tag|language|category):\"([^\"]+)\"$",
    RegexOption.IGNORE_CASE
)

private fun cleanFeedDisplayTitle(rawQuery: String): String {
    val trimmed = rawQuery.trim()
    val match = SingleQualifierDisplayRegex.matchEntire(trimmed)
    return match?.groupValues?.getOrNull(1)?.trim()?.ifBlank { trimmed } ?: trimmed
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MetaNavHost(
    container: MetaContainer,
    pendingDeepLink: DeepLinkTarget?,
    onDeepLinkConsumed: () -> Unit,
    volumeKeyEvents: SharedFlow<Int>
) {
    val navController = rememberNavController()
    val shellViewModel: MainShellViewModel = viewModel(
        factory = MainShellViewModel.Factory(container)
    )
    val sharedCoverByEntryId = remember { HashMap<String, Int>() }
    val heroVisibleByEntryId = remember { HashMap<String, Boolean>() }
    val seenEntryIds = remember { HashSet<String>() }
    val pendingSharedCoverRef = remember { IntArray(1) { -1 } }
    var activeSharedCoverId by remember { mutableIntStateOf(-1) }
    val backPopGuard = remember { SafeBackPopGuard() }

    fun safePopBack(entry: NavBackStackEntry) {
        val allowed = backPopGuard.canPop(
            entryId = entry.id,
            currentTopEntryId = navController.currentBackStackEntry?.id,
            hasPreviousEntry = navController.previousBackStackEntry != null,
            isLifecycleAtLeastStarted = entry.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        )
        if (allowed) {
            navController.popBackStack()
        }
    }

    val reduceMotion = LocalReduceMotion.current
    val dirSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    var lastTransitionWasLucianPush by remember { mutableStateOf(false) }
    var lastTransitionWasPop by remember { mutableStateOf(false) }

    fun updateLucianTransitionState(isLucian: Boolean, isPop: Boolean) {
        Snapshot.withoutReadObservation {
            if (lastTransitionWasLucianPush != isLucian) {
                lastTransitionWasLucianPush = isLucian
            }
            if (lastTransitionWasPop != isPop) {
                lastTransitionWasPop = isPop
            }
        }
    }
    val isCalculatorDisguiseActive by remember(container) {
        container.settingsStore.state
            .map { it.isCalculatorDisguiseActive }
            .distinctUntilChanged()
    }.collectAsState(initial = container.settingsStore.current.isCalculatorDisguiseActive)
    val slideToUnlockEnabled by remember(container) {
        container.settingsStore.state
            .map { it.slideToUnlockEnabled }
            .distinctUntilChanged()
    }.collectAsState(initial = container.settingsStore.current.slideToUnlockEnabled)
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val focusManager = LocalFocusManager.current

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            focusManager.clearFocus(force = true)
        }
    }

    fun clearSharedCover() {
        pendingSharedCoverRef[0] = -1
        activeSharedCoverId = -1
    }

    fun navigateToDetailWithSharedCover(targetId: Int, localPath: String? = null, randomMode: String = "NONE", enableShared: Boolean) {
        val chosen = if (enableShared && !reduceMotion && targetId > 0) targetId else -1
        pendingSharedCoverRef[0] = chosen
        activeSharedCoverId = chosen
        navController.navigate(MetaRoutes.galleryDetail(targetId, localPath, randomMode))
    }

    fun isSharedCoverPush(targetState: NavBackStackEntry): Boolean {
        if (reduceMotion) return false
        if (targetState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val targetId = targetState.arguments?.getInt("id") ?: -1
        val saved = targetState.readSharedCoverId(sharedCoverByEntryId)
        return targetId > 0 && (pendingSharedCoverRef[0] == targetId || saved == targetId || activeSharedCoverId == targetId)
    }

    fun isSharedCoverReturn(initialState: NavBackStackEntry): Boolean {
        if (reduceMotion) return false
        if (initialState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val poppedId = initialState.arguments?.getInt("id") ?: -1
        val savedShared = initialState.readSharedCoverId(sharedCoverByEntryId)
        val heroVisible = heroVisibleByEntryId[initialState.id] ?: true
        return savedShared > 0 && savedShared == poppedId && heroVisible
    }

    fun isRandomDetailPush(targetState: NavBackStackEntry): Boolean {
        if (targetState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val randomModeArg = targetState.arguments?.getString("randomMode").orEmpty().ifBlank { "NONE" }
        return randomModeArg != "NONE"
    }

    fun isScaleFadeDetailReturn(initialState: NavBackStackEntry): Boolean {
        if (reduceMotion) return false
        if (initialState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val randomModeArg = initialState.arguments?.getString("randomMode").orEmpty().ifBlank { "NONE" }
        val savedShared = initialState.readSharedCoverId(sharedCoverByEntryId)
        return randomModeArg != "NONE" || savedShared > 0
    }

    val searchDeeperRoutes = remember {
        setOf(
            MetaRoutes.FEED_SUB,
            MetaRoutes.GALLERY_DETAIL,
            MetaRoutes.READER,
            MetaRoutes.RELATED_GALLERIES
        )
    }

    val startDestination = remember {
        val snap = container.settingsStore.current
        if (!snap.onboardingCompleted) MetaRoutes.ONBOARDING else MetaRoutes.MAIN_SHELL
    }
    val settingsSnapshot by container.settingsStore.state.collectAsState()
    val onboardingCompleted = settingsSnapshot.onboardingCompleted

    LaunchedEffect(pendingDeepLink, isSessionLocked, onboardingCompleted) {
        if (isSessionLocked || !onboardingCompleted) return@LaunchedEffect
        val action = pendingDeepLink ?: return@LaunchedEffect
        when (action) {
            is DeepLinkTarget.Home -> {
                clearSharedCover()
                shellViewModel.selectTab(MainShellTab.HOME)
                navController.navigate(MetaRoutes.MAIN_SHELL) { launchSingleTop = true }
            }
            is DeepLinkTarget.Favorites -> {
                clearSharedCover()
                shellViewModel.selectTab(MainShellTab.FAVORITE)
                navController.navigate(MetaRoutes.MAIN_SHELL) { launchSingleTop = true }
            }
            is DeepLinkTarget.GalleryDetail -> {
                navigateToDetailWithSharedCover(action.galleryId, enableShared = false)
            }
            is DeepLinkTarget.ReaderPage -> {
                clearSharedCover()
                navController.navigate(MetaRoutes.reader(action.galleryId, action.pageOneBased))
            }
            is DeepLinkTarget.Search -> {
                clearSharedCover()
                navController.navigate(
                    MetaRoutes.feedSub(action.query, action.sort, cleanFeedDisplayTitle(action.query))
                )
            }
            is DeepLinkTarget.TagFeed -> {
                clearSharedCover()
                val q = "${action.tagType.single}:\"${action.tagSlug}\""
                navController.navigate(MetaRoutes.feedSub(q, action.sort, action.tagSlug))
            }
            is DeepLinkTarget.Random -> {
                navigateToDetailWithSharedCover(0, randomMode = "RANDOM", enableShared = false)
            }
            is DeepLinkTarget.ManageTags -> {
                clearSharedCover()
                navController.navigate(MetaRoutes.MANAGE_TAGS)
            }
        }
        onDeepLinkConsumed()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SharedTransitionLayout(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isSessionLocked) {
                        Modifier
                            .clearAndSetSemantics {}
                            .focusProperties { canFocus = false }
                    } else {
                        Modifier
                    }
                )
        ) {
            LaunchedEffect(navController, reduceMotion) {
                navController.currentBackStackEntryFlow.collectLatest { topEntry ->
                    val isNewPush = seenEntryIds.add(topEntry.id)
                    val route = topEntry.destination.route
                    if (route == MetaRoutes.GALLERY_DETAIL) {
                        val entryArgId = topEntry.arguments?.getInt("id") ?: -1
                        if (isNewPush) {
                            val existing = topEntry.readSharedCoverId(sharedCoverByEntryId)
                            val resolved = if (existing > 0) {
                                existing
                            } else {
                                val picked = pendingSharedCoverRef[0]
                                pendingSharedCoverRef[0] = -1
                                if (picked > 0 && picked == entryArgId && !reduceMotion) picked else -1
                            }
                            topEntry.writeSharedCoverId(resolved, sharedCoverByEntryId)
                            activeSharedCoverId = resolved
                        } else {
                            topEntry.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                            snapshotFlow { isTransitionActive }.first { !it }
                            val saved = topEntry.readSharedCoverId(sharedCoverByEntryId)
                            if (pendingSharedCoverRef[0] <= 0) {
                                activeSharedCoverId = if (!reduceMotion && saved > 0 && saved == entryArgId) saved else -1
                            }
                        }
                    } else {
                        if (isNewPush) {
                            if (pendingSharedCoverRef[0] <= 0) {
                                activeSharedCoverId = -1
                            }
                        } else {
                            topEntry.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                            snapshotFlow { isTransitionActive }.first { !it }
                            if (pendingSharedCoverRef[0] <= 0) {
                                activeSharedCoverId = -1
                            }
                        }
                    }
                }
            }
            val sharedCoverClearer = remember {
                {
                    pendingSharedCoverRef[0] = -1
                    activeSharedCoverId = -1
                }
            }
            CompositionLocalProvider(
                LocalSharedTransitionScope provides this,
                LocalSharedCoverGalleryId provides activeSharedCoverId,
                LocalSharedCoverClearer provides sharedCoverClearer
            ) {
                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    enterTransition = {
                        val isLucian = isLucianPushPair(
                            initialRoute = initialState.destination.route,
                            targetRoute = targetState.destination.route,
                            isPop = false
                        )
                        updateLucianTransitionState(isLucian = isLucian, isPop = false)
                        when {
                            isLucian && reduceMotion -> fadeIn(
                                animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                            )
                            isLucian -> slideInHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> dirSign * fullWidth }
                            reduceMotion -> fadeIn(animationSpec = tween(110, easing = LucianMotionTokens.Ease))
                            else -> slideInHorizontally(
                                animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                            ) { (it * 0.22f).roundToInt() } +
                                fadeIn(animationSpec = tween(240, easing = LucianMotionTokens.Ease))
                        }
                    },
                    exitTransition = {
                        val sharedCoverPush = isSharedCoverPush(targetState)
                        val randomDetailPush = isRandomDetailPush(targetState)
                        val isLucian = !sharedCoverPush && !randomDetailPush && isLucianPushPair(
                            initialRoute = initialState.destination.route,
                            targetRoute = targetState.destination.route,
                            isPop = false
                        )
                        updateLucianTransitionState(isLucian = isLucian, isPop = false)
                        when {
                            sharedCoverPush -> fadeOut(animationSpec = tween(240, easing = SmoothOutEasing))
                            randomDetailPush -> fadeOut(animationSpec = tween(220, easing = LucianMotionTokens.Ease))
                            isLucian && reduceMotion -> fadeOut(
                                animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                            )
                            isLucian -> slideOutHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                            reduceMotion -> fadeOut(animationSpec = tween(90, easing = LucianMotionTokens.Ease))
                            targetState.destination.route == MetaRoutes.SEARCH -> fadeOut(
                                animationSpec = tween(110, easing = LucianMotionTokens.Ease)
                            )
                            else -> slideOutHorizontally(
                                animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                            ) { -(it * 0.08f).roundToInt() } +
                                fadeOut(animationSpec = tween(220, easing = LucianMotionTokens.Ease))
                        }
                    },
                    popEnterTransition = {
                        val sharedCoverReturn = isSharedCoverReturn(initialState)
                        val scaleFadeDetailReturn = isScaleFadeDetailReturn(initialState)
                        val isLucian = !sharedCoverReturn && !scaleFadeDetailReturn && isLucianPushPair(
                            initialRoute = initialState.destination.route,
                            targetRoute = targetState.destination.route,
                            isPop = true
                        )
                        updateLucianTransitionState(isLucian = isLucian, isPop = true)
                        when {
                            sharedCoverReturn -> fadeIn(animationSpec = tween(260, easing = SmoothOutEasing))
                            scaleFadeDetailReturn -> fadeIn(animationSpec = tween(220, easing = LucianMotionTokens.Ease))
                            isLucian && reduceMotion -> fadeIn(
                                animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                            )
                            isLucian -> slideInHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                            reduceMotion -> fadeIn(animationSpec = tween(110, easing = LucianMotionTokens.Ease))
                            initialState.destination.route == MetaRoutes.SEARCH -> fadeIn(
                                animationSpec = tween(110, easing = LucianMotionTokens.Ease)
                            )
                            else -> slideInHorizontally(
                                animationSpec = tween(300, easing = LucianMotionTokens.Ease)
                            ) { -(it * 0.08f).roundToInt() } +
                                fadeIn(animationSpec = tween(220, easing = LucianMotionTokens.Ease))
                        }
                    },
                    popExitTransition = {
                        val isLucian = isLucianPushPair(
                            initialRoute = initialState.destination.route,
                            targetRoute = targetState.destination.route,
                            isPop = true
                        )
                        updateLucianTransitionState(isLucian = isLucian, isPop = true)
                        when {
                            isLucian && reduceMotion -> fadeOut(
                                animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                            )
                            isLucian -> slideOutHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> dirSign * fullWidth }
                            reduceMotion -> fadeOut(animationSpec = tween(90, easing = LucianMotionTokens.Ease))
                            else -> slideOutHorizontally(
                                animationSpec = tween(290, easing = LucianMotionTokens.Ease)
                            ) { (it * 0.22f).roundToInt() } +
                                fadeOut(animationSpec = tween(200, easing = LucianMotionTokens.Ease))
                        }
                    }
                ) {
        composable(MetaRoutes.PIN_LOCK) {
            PinLockScreen(
                disguiseActive = isCalculatorDisguiseActive,
                slideToUnlockEnabled = slideToUnlockEnabled,
                onUnlocked = {
                    container.markPinUnlocked()
                    val next = if (!container.settingsStore.current.onboardingCompleted) MetaRoutes.ONBOARDING else MetaRoutes.MAIN_SHELL
                    navController.navigate(next) {
                        popUpTo(MetaRoutes.PIN_LOCK) { inclusive = true }
                    }
                },
                onDeviceLockRemoved = {
                    container.settingsStore.setHasCredentialsLock(false)
                    container.markPinUnlocked()
                    container.statusFeedback.show(
                        "Device screen lock was removed — App Lock disabled",
                        3200L
                    )
                    val next = if (!container.settingsStore.current.onboardingCompleted) MetaRoutes.ONBOARDING else MetaRoutes.MAIN_SHELL
                    navController.navigate(next) {
                        popUpTo(MetaRoutes.PIN_LOCK) { inclusive = true }
                    }
                }
            )
        }

        composable(MetaRoutes.ONBOARDING) {
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                OnboardingScreen(
                    container = container,
                    onOpenLogin = { navController.navigate(MetaRoutes.LOGIN) },
                    onOpenApiKey = { navController.navigate(MetaRoutes.API_KEY) },
                    onFinished = {
                        shellViewModel.syncFromSettingsAndReloadHome()
                        if (!navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)) {
                            navController.navigate(MetaRoutes.MAIN_SHELL) {
                                popUpTo(MetaRoutes.ONBOARDING) { inclusive = true }
                            }
                        }
                    }
                )
            }
        }

        composable(MetaRoutes.MAIN_SHELL) {
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = false,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    MainShellScreen(
                        viewModel = shellViewModel,
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                        },
                        onOpenLocalGallery = { local ->
                            container.rememberGalleryPreview(local.toSummary())
                            navigateToDetailWithSharedCover(local.id, local.folderPath, enableShared = true)
                        },
                        onOpenGalleryById = { id ->
                            navigateToDetailWithSharedCover(id, enableShared = false)
                        },
                        onOpenReaderDirect = { gId, page, lp ->
                            pendingSharedCoverRef[0] = -1
                            activeSharedCoverId = -1
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        },
                        onSearchOnlineQuery = { rawQuery ->
                            val cleaned = rawQuery.trim()
                            if (cleaned.isNotEmpty()) {
                                navController.navigate(
                                    MetaRoutes.feedSub(cleaned, SortType.RECENT_ALL_TIME, cleanFeedDisplayTitle(cleaned))
                                )
                            }
                        },
                        onOpenRandomGallery = { id ->
                            navigateToDetailWithSharedCover(id, randomMode = "RANDOM", enableShared = false)
                        },
                        onOpenRandomFavorite = { id ->
                            navigateToDetailWithSharedCover(id, randomMode = "RANDOM_FAVORITE", enableShared = false)
                        },
                        onOpenSearch = {
                            container.clearChainedSearches()
                            navController.navigate(MetaRoutes.search())
                        },
                        onOpenRelated = { gId, title ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                        },
                        onOpenLogin = { navController.navigate(MetaRoutes.LOGIN) },
                        onOpenRegister = { navController.navigate(MetaRoutes.login(register = true)) },
                        onOpenApiKey = { navController.navigate(MetaRoutes.API_KEY) },
                        onOpenUserProfile = { uid, slug, username ->
                            navController.navigate(MetaRoutes.userProfile(uid, slug, username))
                        },
                        onOpenManageTags = { navController.navigate(MetaRoutes.MANAGE_TAGS) },
                        onOpenStatusViewer = { navController.navigate(MetaRoutes.statusViewer()) },
                        onOpenStatusManager = { navController.navigate(MetaRoutes.STATUS_MANAGER) },
                        onOpenHistory = { navController.navigate(MetaRoutes.HISTORY) },
                        onOpenReadingInsights = { navController.navigate(MetaRoutes.READING_INSIGHTS) },
                        onOpenOnboarding = { navController.navigate(MetaRoutes.ONBOARDING) }
                    )
                }
            }
        }

        composable(
            route = MetaRoutes.SEARCH,
            arguments = listOf(
                navArgument("query") { type = NavType.StringType; defaultValue = "" },
                navArgument("sort") { type = NavType.StringType; defaultValue = SortType.RECENT_ALL_TIME.prefValue },
                navArgument("advanced") { type = NavType.BoolType; defaultValue = false },
                navArgument("scope") { type = NavType.StringType; defaultValue = "ONLINE" }
            ),
            enterTransition = {
                updateLucianTransitionState(isLucian = false, isPop = false)
                fadeIn(tween(110, easing = LucianMotionTokens.Ease))
            },
            exitTransition = {
                val isLucian = isLucianPushPair(
                    initialRoute = initialState.destination.route,
                    targetRoute = targetState.destination.route,
                    isPop = false
                )
                updateLucianTransitionState(isLucian = isLucian, isPop = false)
                when {
                    isLucian && reduceMotion -> fadeOut(
                        animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                    )
                    isLucian -> slideOutHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                    reduceMotion -> fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                    targetState.destination.route in searchDeeperRoutes -> slideOutHorizontally(
                        animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                    ) { -(it * 0.08f).roundToInt() } +
                        fadeOut(tween(220, easing = LucianMotionTokens.Ease))
                    else -> fadeOut(tween(110, easing = LucianMotionTokens.Ease))
                }
            },
            popEnterTransition = {
                val scaleFadeDetailReturn = isScaleFadeDetailReturn(initialState)
                val isLucian = !scaleFadeDetailReturn && isLucianPushPair(
                    initialRoute = initialState.destination.route,
                    targetRoute = targetState.destination.route,
                    isPop = true
                )
                updateLucianTransitionState(isLucian = isLucian, isPop = true)
                when {
                    scaleFadeDetailReturn -> fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                    isLucian && reduceMotion -> fadeIn(
                        animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                    )
                    isLucian -> slideInHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                    reduceMotion -> fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                    initialState.destination.route in searchDeeperRoutes -> slideInHorizontally(
                        animationSpec = tween(300, easing = LucianMotionTokens.Ease)
                    ) { -(it * 0.08f).roundToInt() } +
                        fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                    else -> fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                }
            },
            popExitTransition = {
                updateLucianTransitionState(isLucian = false, isPop = true)
                if (reduceMotion) {
                    fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                } else {
                    fadeOut(tween(110, easing = LucianMotionTokens.Ease))
                }
            }
        ) { entry ->
            val q = MetaRoutes.decodeArg(entry.arguments?.getString("query"))
            val s = SortType.fromPreferenceValue(entry.arguments?.getString("sort"))
            val adv = entry.arguments?.getBoolean("advanced") ?: false
            val sc = MetaRoutes.decodeArg(entry.arguments?.getString("scope")).ifBlank { "ONLINE" }
            LucianPushRouteChrome(
                isPushChild = false,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                SearchScreen(
                    container = container,
                    initialQuery = q,
                    initialSort = s,
                    initialAdvancedOpen = adv,
                    initialScopeName = sc,
                    onBack = { safePopBack(entry) },
                    onSubmitSearch = { submittedQuery, submittedSort ->
                        navController.navigate(
                            MetaRoutes.feedSub(submittedQuery, submittedSort, cleanFeedDisplayTitle(submittedQuery))
                        ) {
                            popUpTo(MetaRoutes.MAIN_SHELL) { inclusive = false }
                            launchSingleTop = true
                        }
                    },
                    onOpenGalleryById = { id ->
                        navigateToDetailWithSharedCover(id, enableShared = false)
                    },
                    onOpenGallery = { g ->
                        container.rememberGalleryPreview(g)
                        navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = false)
                    },
                    onOpenLocalGallery = { local ->
                        container.rememberGalleryPreview(local.toSummary())
                        navigateToDetailWithSharedCover(local.id, local.folderPath, enableShared = false)
                    },
                    onOpenReaderDirect = { gId, page, lp ->
                        pendingSharedCoverRef[0] = -1
                        activeSharedCoverId = -1
                        navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                    },
                    onOpenRelated = { gId, title ->
                        navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                    }
                )
            }
        }

        composable(
            route = MetaRoutes.FEED_SUB,
            arguments = listOf(
                navArgument("query") { type = NavType.StringType; defaultValue = "" },
                navArgument("sort") { type = NavType.StringType; defaultValue = SortType.RECENT_ALL_TIME.prefValue },
                navArgument("title") { type = NavType.StringType; defaultValue = "" }
            ),
            enterTransition = {
                updateLucianTransitionState(isLucian = false, isPop = false)
                if (reduceMotion) {
                    fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                } else {
                    slideInHorizontally(
                        animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                    ) { (it * 0.22f).roundToInt() } +
                        fadeIn(tween(240, easing = LucianMotionTokens.Ease))
                }
            },
            exitTransition = {
                val sharedCoverPush = isSharedCoverPush(targetState)
                val isLucian = !sharedCoverPush && isLucianPushPair(
                    initialRoute = initialState.destination.route,
                    targetRoute = targetState.destination.route,
                    isPop = false
                )
                updateLucianTransitionState(isLucian = isLucian, isPop = false)
                when {
                    sharedCoverPush -> fadeOut(tween(240, easing = SmoothOutEasing))
                    isLucian && reduceMotion -> fadeOut(
                        animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                    )
                    isLucian -> slideOutHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                    reduceMotion -> fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                    targetState.destination.route == MetaRoutes.SEARCH -> fadeOut(
                        tween(110, easing = LucianMotionTokens.Ease)
                    )
                    else -> slideOutHorizontally(
                        animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                    ) { -(it * 0.08f).roundToInt() } +
                        fadeOut(tween(220, easing = LucianMotionTokens.Ease))
                }
            },
            popEnterTransition = {
                val sharedCoverReturn = isSharedCoverReturn(initialState)
                val scaleFadeDetailReturn = isScaleFadeDetailReturn(initialState)
                val isLucian = !sharedCoverReturn && !scaleFadeDetailReturn && isLucianPushPair(
                    initialRoute = initialState.destination.route,
                    targetRoute = targetState.destination.route,
                    isPop = true
                )
                updateLucianTransitionState(isLucian = isLucian, isPop = true)
                when {
                    sharedCoverReturn -> fadeIn(tween(260, easing = SmoothOutEasing))
                    scaleFadeDetailReturn -> fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                    isLucian && reduceMotion -> fadeIn(
                        animationSpec = tween(LUCIAN_ROUTE_REDUCE_MOTION_MS, easing = LucianMotionTokens.Ease)
                    )
                    isLucian -> slideInHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -dirSign * (fullWidth * 0.30f).roundToInt() }
                    reduceMotion -> fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                    initialState.destination.route == MetaRoutes.SEARCH -> fadeIn(
                        tween(110, easing = LucianMotionTokens.Ease)
                    )
                    else -> slideInHorizontally(
                        animationSpec = tween(300, easing = LucianMotionTokens.Ease)
                    ) { -(it * 0.08f).roundToInt() } +
                        fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                }
            },
            popExitTransition = {
                updateLucianTransitionState(isLucian = false, isPop = true)
                if (reduceMotion) {
                    fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                } else {
                    slideOutHorizontally(
                        animationSpec = tween(290, easing = LucianMotionTokens.Ease)
                    ) { (it * 0.22f).roundToInt() } +
                        fadeOut(tween(200, easing = LucianMotionTokens.Ease))
                }
            }
        ) { entry ->
            val q = MetaRoutes.decodeArg(entry.arguments?.getString("query"))
            val s = SortType.fromPreferenceValue(entry.arguments?.getString("sort"))
            val t = MetaRoutes.decodeArg(entry.arguments?.getString("title"))
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = false,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    FeedSubScreen(
                        container = container,
                        query = q,
                        initialSort = s,
                        displayTitle = t,
                        onBack = {
                            container.clearChainedSearches()
                            safePopBack(entry)
                        },
                        onRefineSearch = { curQ, curSort ->
                            container.pushChainedSearch(curQ, curSort, t.ifBlank { curQ })
                            navController.navigate(MetaRoutes.search(curQ, curSort))
                        },
                        onOpenGallery = { g ->
                            container.pushChainedSearch(q, s, t.ifBlank { q })
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                        },
                        onOpenOfflineLibrary = {
                            shellViewModel.selectTab(MainShellTab.DOWNLOADED)
                            navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)
                        },
                        onOpenReaderDirect = { gId, page, lp ->
                            pendingSharedCoverRef[0] = -1
                            activeSharedCoverId = -1
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        },
                        onOpenRelated = { gId, title ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                        },
                        onOpenGalleryById = { id ->
                            navigateToDetailWithSharedCover(id, enableShared = false)
                        },
                        onOpenManageTags = {
                            navController.navigate(MetaRoutes.MANAGE_TAGS)
                        },
                        onOpenHistory = {
                            navController.navigate(MetaRoutes.HISTORY)
                        }
                    )
                }
            }
        }

        composable(
            route = MetaRoutes.GALLERY_DETAIL,
            arguments = listOf(
                navArgument("id") { type = NavType.IntType },
                navArgument("localPath") { type = NavType.StringType; defaultValue = "" },
                navArgument("randomMode") { type = NavType.StringType; defaultValue = "NONE" }
            ),
            enterTransition = {
                val randomModeArg = targetState.arguments?.getString("randomMode").orEmpty().ifBlank { "NONE" }
                when {
                    reduceMotion -> fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                    isSharedCoverPush(targetState) -> fadeIn(animationSpec = tween(260, easing = SmoothOutEasing))
                    randomModeArg != "NONE" -> scaleIn(
                        animationSpec = tween(260, easing = LucianMotionTokens.Ease),
                        initialScale = 0.94f
                    ) + fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                    else -> slideInHorizontally(
                        animationSpec = tween(310, easing = LucianMotionTokens.Ease)
                    ) { (it * 0.22f).roundToInt() } +
                        fadeIn(tween(240, easing = LucianMotionTokens.Ease))
                }
            },
            popExitTransition = {
                val randomModeArg = initialState.arguments?.getString("randomMode").orEmpty().ifBlank { "NONE" }
                val savedShared = initialState.readSharedCoverId(sharedCoverByEntryId)
                when {
                    reduceMotion -> fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                    isSharedCoverReturn(initialState) -> fadeOut(animationSpec = tween(260, easing = SmoothOutEasing))
                    randomModeArg != "NONE" || savedShared > 0 -> scaleOut(
                        animationSpec = tween(200, easing = LucianMotionTokens.Ease),
                        targetScale = 0.92f
                    ) + fadeOut(animationSpec = tween(180, easing = LucianMotionTokens.Ease))
                    else -> slideOutHorizontally(
                        animationSpec = tween(290, easing = LucianMotionTokens.Ease)
                    ) { (it * 0.22f).roundToInt() } +
                        fadeOut(tween(200, easing = LucianMotionTokens.Ease))
                }
            }
        ) { entry ->
            val id = entry.arguments?.getInt("id") ?: 0
            val localPath = MetaRoutes.decodeArg(entry.arguments?.getString("localPath"))
            val randomMode = entry.arguments?.getString("randomMode").orEmpty()
            val entrySharedId = remember(entry.id) {
                val existing = entry.readSharedCoverId(sharedCoverByEntryId)
                if (existing > 0) {
                    existing
                } else {
                    val picked = pendingSharedCoverRef[0]
                    pendingSharedCoverRef[0] = -1
                    val resolved = if (picked > 0 && picked == id && !reduceMotion) picked else -1
                    entry.writeSharedCoverId(resolved, sharedCoverByEntryId)
                    resolved
                }
            }
            var sharedInvalidated by remember(entry.id) { mutableStateOf(false) }
            val allowSharedCover = !sharedInvalidated && entrySharedId > 0 && entrySharedId == id
            DisposableEffect(entry) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_DESTROY) {
                        sharedCoverByEntryId.remove(entry.id)
                        heroVisibleByEntryId.remove(entry.id)
                        seenEntryIds.remove(entry.id)
                    }
                }
                entry.lifecycle.addObserver(observer)
                onDispose {
                    entry.lifecycle.removeObserver(observer)
                    if (entry.lifecycle.currentState == Lifecycle.State.DESTROYED) {
                        sharedCoverByEntryId.remove(entry.id)
                        heroVisibleByEntryId.remove(entry.id)
                        seenEntryIds.remove(entry.id)
                    }
                }
            }
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = false,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    GalleryDetailScreen(
                        container = container,
                        initialGalleryId = id,
                        initialLocalPath = localPath.ifBlank { null },
                        randomMode = randomMode,
                        allowSharedCover = allowSharedCover,
                        onBack = { safePopBack(entry) },
                        onOpenReader = { gId, page, lp, protectedJump ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump))
                        },
                        onOpenComments = { gId, title ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.comments(gId, title))
                        },
                        onOpenRelated = { gId, title ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                        },
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = false)
                        },
                        onOpenTagSearch = { tagQuery, label ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.feedSub(tagQuery, SortType.RECENT_ALL_TIME, label))
                        },
                        onHeroCoverVisibilityChanged = { visible ->
                            heroVisibleByEntryId[entry.id] = visible
                        },
                        onSharedCoverInvalidated = {
                            sharedInvalidated = true
                            entry.writeSharedCoverId(-1, sharedCoverByEntryId)
                            activeSharedCoverId = -1
                        },
                        onOpenOfflineLibrary = {
                            clearSharedCover()
                            shellViewModel.selectTab(MainShellTab.DOWNLOADED)
                            navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)
                        },
                        onSearchOfflineQuery = { offlineQuery ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.search(query = offlineQuery, initialScope = "OFFLINE"))
                        }
                    )
                }
            }
        }

        composable(
            route = MetaRoutes.RELATED_GALLERIES,
            arguments = listOf(
                navArgument("id") { type = NavType.IntType },
                navArgument("title") { type = NavType.StringType; defaultValue = "Related" }
            )
        ) { entry ->
            val id = entry.arguments?.getInt("id") ?: 0
            val title = MetaRoutes.decodeArg(entry.arguments?.getString("title"))
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = true,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    RelatedGalleriesScreen(
                        container = container,
                        seedGalleryId = id,
                        seedTitle = title,
                        onBack = { safePopBack(entry) },
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                        },
                        onOpenReaderDirect = { gId, page, lp ->
                            pendingSharedCoverRef[0] = -1
                            activeSharedCoverId = -1
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        },
                        onOpenRelated = { gId, relTitle ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, relTitle))
                        },
                        onSearchOnlineQuery = { q ->
                            navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, cleanFeedDisplayTitle(q)))
                        }
                    )
                }
            }
        }

        composable(
            route = MetaRoutes.READER,
            arguments = listOf(
                navArgument("id") { type = NavType.IntType },
                navArgument("page") { type = NavType.IntType; defaultValue = 1 },
                navArgument("localPath") { type = NavType.StringType; defaultValue = "" },
                navArgument("protectedJump") { type = NavType.BoolType; defaultValue = false }
            )
        ) { entry ->
            val id = entry.arguments?.getInt("id") ?: 0
            val page = entry.arguments?.getInt("page") ?: 1
            val localPath = MetaRoutes.decodeArg(entry.arguments?.getString("localPath"))
            val protectedJump = entry.arguments?.getBoolean("protectedJump") ?: false
            ReaderScreen(
                container = container,
                galleryId = id,
                startPageOneBased = page,
                localPath = localPath.ifBlank { null },
                protectedJump = protectedJump,
                volumeKeyEvents = volumeKeyEvents,
                onBack = { safePopBack(entry) },
                onOpenGalleryDetail = { targetSummary ->
                    pendingSharedCoverRef[0] = -1
                    activeSharedCoverId = -1
                    container.rememberGalleryPreview(targetSummary)
                    navController.navigate(
                        MetaRoutes.galleryDetail(
                            id = targetSummary.id,
                            localPath = targetSummary.localFolderPath.orEmpty()
                        )
                    ) {
                        popUpTo(MetaRoutes.READER) { inclusive = true }
                    }
                },
                onReadGalleryNow = { targetSummary ->
                    pendingSharedCoverRef[0] = -1
                    activeSharedCoverId = -1
                    container.rememberGalleryPreview(targetSummary)
                    val targetResume = if (targetSummary.id > 0) {
                        container.resumePagesById.value[targetSummary.id] ?: 1
                    } else {
                        container.archiveResumeStore.getResumePage(targetSummary.localFolderPath)
                    }.coerceAtLeast(1)
                    val targetLocalPath = targetSummary.localFolderPath?.takeIf { it.isNotBlank() }
                        ?: (if (targetSummary.id > 0) container.localLibraryIndex.getRecord(targetSummary.id)?.directory?.absolutePath else null)
                    navController.navigate(
                        MetaRoutes.reader(
                            id = targetSummary.id,
                            page = targetResume,
                            localPath = targetLocalPath,
                            protectedJump = false
                        )
                    ) {
                        popUpTo(MetaRoutes.READER) { inclusive = true }
                    }
                }
            )
        }

        composable(MetaRoutes.MANAGE_TAGS) { entry ->
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                ManageTagsScreen(
                    container = container,
                    onBack = { safePopBack(entry) },
                    onGoHome = {
                        shellViewModel.selectTab(MainShellTab.HOME)
                        navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)
                    },
                    onOpenGalleryById = { id ->
                        navigateToDetailWithSharedCover(id, enableShared = false)
                    },
                    onOpenHistory = {
                        navController.navigate(MetaRoutes.HISTORY)
                    }
                )
            }
        }

        composable(
            route = MetaRoutes.COMMENTS,
            arguments = listOf(
                navArgument("id") { type = NavType.IntType },
                navArgument("title") { type = NavType.StringType; defaultValue = "Comments" }
            )
        ) { entry ->
            val id = entry.arguments?.getInt("id") ?: 0
            val title = MetaRoutes.decodeArg(entry.arguments?.getString("title"))
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                CommentsScreen(
                    container = container,
                    galleryId = id,
                    galleryTitle = title,
                    onBack = { safePopBack(entry) },
                    onOpenUserProfile = { uid, slug, username ->
                        navController.navigate(MetaRoutes.userProfile(uid, slug, username))
                    },
                    onOpenGalleryById = { targetId ->
                        navigateToDetailWithSharedCover(targetId, enableShared = false)
                    },
                    onOpenReaderAtPage = { targetId, pageOneBased ->
                        val localRec = container.localLibraryIndex.getRecord(targetId)
                        navController.navigate(
                            MetaRoutes.reader(
                                id = targetId,
                                page = pageOneBased,
                                localPath = localRec?.directory?.absolutePath,
                                protectedJump = false
                            )
                        )
                    },
                    onOpenLogin = { navController.navigate(MetaRoutes.LOGIN) }
                )
            }
        }

        composable(
            route = MetaRoutes.USER_PROFILE,
            arguments = listOf(
                navArgument("userId") { type = NavType.IntType },
                navArgument("slug") { type = NavType.StringType; defaultValue = "" },
                navArgument("username") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            val uid = entry.arguments?.getInt("userId") ?: 0
            val slug = MetaRoutes.decodeArg(entry.arguments?.getString("slug"))
            val username = MetaRoutes.decodeArg(entry.arguments?.getString("username"))
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                UserProfileScreen(
                    container = container,
                    userId = uid,
                    slug = slug,
                    initialUsername = username,
                    onBack = { safePopBack(entry) },
                    onOpenGalleryById = { id ->
                        navigateToDetailWithSharedCover(id, enableShared = false)
                    },
                    onOpenTagSearch = { tagQuery, label ->
                        navController.navigate(MetaRoutes.feedSub(tagQuery, SortType.RECENT_ALL_TIME, label))
                    },
                    onOpenGallery = { g ->
                        container.rememberGalleryPreview(g)
                        navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = false)
                    },
                    onOpenReaderDirect = { gId, page, lp ->
                        pendingSharedCoverRef[0] = -1
                        activeSharedCoverId = -1
                        navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                    },
                    onOpenRelated = { gId, relTitle ->
                        navController.navigate(MetaRoutes.relatedGalleries(gId, relTitle))
                    },
                    onSearchOnlineQuery = { q ->
                        navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, cleanFeedDisplayTitle(q)))
                    }
                )
            }
        }

        composable(
            route = MetaRoutes.STATUS_VIEWER,
            arguments = listOf(
                navArgument("statusName") { type = NavType.StringType; defaultValue = "" }
            )
        ) { entry ->
            val statusName = MetaRoutes.decodeArg(entry.arguments?.getString("statusName"))
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = true,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    StatusViewerScreen(
                        container = container,
                        initialStatusName = statusName,
                        onBack = { safePopBack(entry) },
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                        },
                        onOpenStatusManager = { navController.navigate(MetaRoutes.STATUS_MANAGER) },
                        onOpenReaderDirect = { galleryId, pageOneBased, localPath ->
                            pendingSharedCoverRef[0] = -1
                            activeSharedCoverId = -1
                            navController.navigate(
                                MetaRoutes.reader(
                                    id = galleryId,
                                    page = pageOneBased,
                                    localPath = localPath,
                                    protectedJump = false
                                )
                            )
                        },
                        onOpenRelated = { id, title ->
                            navController.navigate(MetaRoutes.relatedGalleries(id, title))
                        },
                        onSearchOnlineQuery = { q ->
                            navController.navigate(
                                MetaRoutes.feedSub(q, container.settingsStore.current.defaultSortType, cleanFeedDisplayTitle(q))
                            )
                        },
                        onOpenGalleryById = { id ->
                            navigateToDetailWithSharedCover(id, enableShared = false)
                        },
                        onOpenManageTags = {
                            navController.navigate(MetaRoutes.MANAGE_TAGS)
                        },
                        onOpenHistory = {
                            navController.navigate(MetaRoutes.HISTORY)
                        }
                    )
                }
            }
        }

        composable(MetaRoutes.STATUS_MANAGER) { entry ->
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                StatusManagerScreen(
                    container = container,
                    onBack = { safePopBack(entry) },
                    onOpenStatusViewer = { name ->
                        navController.navigate(MetaRoutes.statusViewer(name))
                    }
                )
            }
        }

        composable(MetaRoutes.HISTORY) { entry ->
            CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                LucianPushRouteChrome(
                    isPushChild = true,
                    lucianTransitionActive = lastTransitionWasLucianPush,
                    isPopTransition = lastTransitionWasPop
                ) {
                    HistoryScreen(
                        container = container,
                        onBack = { safePopBack(entry) },
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                        },
                        onOpenGalleryById = { id ->
                            navigateToDetailWithSharedCover(id, enableShared = false)
                        },
                        onOpenReaderDirect = { gId, page, lp ->
                            pendingSharedCoverRef[0] = -1
                            activeSharedCoverId = -1
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        },
                        onOpenReadingInsights = {
                            navController.navigate(MetaRoutes.READING_INSIGHTS)
                        },
                        onOpenRelated = { gId, relTitle ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, relTitle))
                        },
                        onSearchOnlineQuery = { q ->
                            navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, cleanFeedDisplayTitle(q)))
                        },
                        onOpenManageTags = {
                            navController.navigate(MetaRoutes.MANAGE_TAGS)
                        }
                    )
                }
            }
        }

        composable(MetaRoutes.READING_INSIGHTS) { entry ->
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                ReadingInsightsScreen(
                    container = container,
                    onBack = { safePopBack(entry) },
                    onDrillDownEntity = { tagQuery, label ->
                        navController.navigate(MetaRoutes.feedSub(tagQuery, SortType.RECENT_ALL_TIME, label))
                    }
                )
            }
        }

        composable(
            route = MetaRoutes.LOGIN_PATTERN,
            arguments = listOf(
                navArgument("register") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { entry ->
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                LoginScreen(
                    container = container,
                    onBack = { safePopBack(entry) },
                    initialRegisterMode = entry.arguments?.getBoolean("register") ?: false
                )
            }
        }

        composable(MetaRoutes.API_KEY) { entry ->
            LucianPushRouteChrome(
                isPushChild = true,
                lucianTransitionActive = lastTransitionWasLucianPush,
                isPopTransition = lastTransitionWasPop
            ) {
                ApiKeyScreen(
                    container = container,
                    onBack = { safePopBack(entry) }
                )
            }
        }
                }
            }
        }
        AnimatedVisibility(
            visible = isSessionLocked,
            enter = EnterTransition.None,
            exit = if (reduceMotion) {
                fadeOut(tween(110, easing = LucianMotionTokens.Ease))
            } else {
                fadeOut(tween(220, easing = LucianMotionTokens.Ease)) +
                    scaleOut(tween(240, easing = LucianMotionTokens.Ease), targetScale = 1.04f)
            },
            modifier = Modifier
                .fillMaxSize()
                .zIndex(100f)
        ) {
            PinLockScreen(
                disguiseActive = isCalculatorDisguiseActive,
                slideToUnlockEnabled = slideToUnlockEnabled,
                onUnlocked = { container.markPinUnlocked() },
                onDeviceLockRemoved = {
                    container.settingsStore.setHasCredentialsLock(false)
                    container.markPinUnlocked()
                    container.statusFeedback.show(
                        "Device screen lock was removed — App Lock disabled",
                        3200L
                    )
                }
            )
        }
    }
}
