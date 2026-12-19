package com.kana.meta.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.read
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.core.policy.SafeBackPopGuard
import com.kana.meta.data.MetaContainer
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.ui.components.LocalAnimatedVisibilityScope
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
import com.kana.meta.ui.theme.LucianMotionTokens

private fun NavBackStackEntry.argString(key: String): String? =
    arguments?.read { if (contains(key)) getStringOrNull(key) else null }

private fun NavBackStackEntry.argInt(key: String, default: Int = 0): Int =
    arguments?.read { if (contains(key)) getIntOrNull(key) else null } ?: default

private fun NavBackStackEntry.argBoolean(key: String, default: Boolean = false): Boolean =
    arguments?.read { if (contains(key)) getBooleanOrNull(key) else null } ?: default

private val SingleQualifierDisplayRegex = Regex(
    "^(?:artist|group|parody|character|tag|language|category):\"([^\"]+)\"$",
    RegexOption.IGNORE_CASE
)

private val LucianRoutePushEase = CubicBezierEasing(0.30f, 0.90f, 0.30f, 1.00f)
private const val LUCIAN_ROUTE_PUSH_MS = 500
private const val LUCIAN_ROUTE_PARALLAX_FRACTION = 0.30f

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
    onDeepLinkConsumed: () -> Unit
) {
    val navController = rememberNavController()
    val navScope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val shellViewModel: MainShellViewModel = viewModel(key = "main_shell_vm") {
        MainShellViewModel(container)
    }
    val sharedCoverByEntryId = remember { mutableStateMapOf<String, Int>() }
    val heroVisibleByEntryId = remember { mutableStateMapOf<String, Boolean>() }
    val seenEntryIds = remember { HashSet<String>() }
    val pendingSharedCoverRef = remember { intArrayOf(-1) }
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

    fun clearSharedCover() {
        pendingSharedCoverRef[0] = -1
        activeSharedCoverId = -1
    }

    fun navigateToDetailWithSharedCover(
        targetId: Int,
        localPath: String? = null,
        randomMode: String = "NONE",
        enableShared: Boolean
    ) {
        val chosen = if (enableShared && !settings.reduceMotion && targetId > 0) targetId else -1
        pendingSharedCoverRef[0] = chosen
        activeSharedCoverId = chosen
        navController.navigate(MetaRoutes.galleryDetail(targetId, localPath, randomMode))
    }

    fun isSharedCoverPush(targetState: NavBackStackEntry): Boolean {
        if (settings.reduceMotion) return false
        if (targetState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val targetId = targetState.argInt("id", -1)
        val saved = sharedCoverByEntryId[targetState.id] ?: -1
        return targetId > 0 && (pendingSharedCoverRef[0] == targetId || saved == targetId || activeSharedCoverId == targetId)
    }

    fun isSharedCoverReturn(initialState: NavBackStackEntry): Boolean {
        if (settings.reduceMotion) return false
        if (initialState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val poppedId = initialState.argInt("id", -1)
        val savedShared = sharedCoverByEntryId[initialState.id] ?: -1
        val heroVisible = heroVisibleByEntryId[initialState.id] ?: true
        return savedShared > 0 && savedShared == poppedId && heroVisible
    }

    fun isScaleFadeDetailReturn(initialState: NavBackStackEntry): Boolean {
        if (settings.reduceMotion) return false
        if (initialState.destination.route != MetaRoutes.GALLERY_DETAIL) return false
        val randomModeArg = initialState.argString("randomMode").orEmpty().ifBlank { "NONE" }
        val savedShared = sharedCoverByEntryId[initialState.id] ?: -1
        return randomModeArg != "NONE" || savedShared > 0
    }

    val startDestination = remember {
        if (!settings.onboardingCompleted) MetaRoutes.ONBOARDING else MetaRoutes.MAIN_SHELL
    }
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    LaunchedEffect(pendingDeepLink, isSessionLocked) {
        if (isSessionLocked) return@LaunchedEffect
        val action = pendingDeepLink ?: return@LaunchedEffect
        when (action) {
            is DeepLinkTarget.Home -> {
                shellViewModel.selectTab(MainShellTab.HOME)
                navController.navigate(MetaRoutes.MAIN_SHELL) { launchSingleTop = true }
            }
            is DeepLinkTarget.Favorites -> {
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
                navController.navigate(MetaRoutes.feedSub(action.query, action.sort, cleanFeedDisplayTitle(action.query)))
            }
            is DeepLinkTarget.TagFeed -> {
                val q = "${action.tagType.single}:\"${action.tagSlug}\""
                navController.navigate(MetaRoutes.feedSub(q, action.sort, action.tagSlug))
            }
            is DeepLinkTarget.Random -> {
                navigateToDetailWithSharedCover(0, randomMode = "RANDOM", enableShared = false)
            }
            is DeepLinkTarget.ManageTags -> {
                navController.navigate(MetaRoutes.MANAGE_TAGS)
            }
        }
        onDeepLinkConsumed()
    }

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
        val isRtlNav = LocalLayoutDirection.current == LayoutDirection.Rtl
        val navDirSign = if (isRtlNav) -1 else 1
        LaunchedEffect(navController, settings.reduceMotion) {
            navController.currentBackStackEntryFlow.collectLatest { topEntry ->
                val isNewPush = seenEntryIds.add(topEntry.id)
                val route = topEntry.destination.route
                if (route == MetaRoutes.GALLERY_DETAIL) {
                    val entryArgId = topEntry.argInt("id", -1)
                    if (isNewPush) {
                        val existing = sharedCoverByEntryId[topEntry.id] ?: -1
                        val resolved = if (existing > 0) {
                            existing
                        } else {
                            val picked = pendingSharedCoverRef[0]
                            pendingSharedCoverRef[0] = -1
                            if (picked > 0 && picked == entryArgId && !settings.reduceMotion) picked else -1
                        }
                        sharedCoverByEntryId[topEntry.id] = resolved
                        activeSharedCoverId = resolved
                    } else {
                        topEntry.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                        snapshotFlow { isTransitionActive }.first { !it }
                        val saved = sharedCoverByEntryId[topEntry.id] ?: -1
                        if (pendingSharedCoverRef[0] <= 0) {
                            activeSharedCoverId = if (!settings.reduceMotion && saved > 0 && saved == entryArgId) saved else -1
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
        CompositionLocalProvider(
            LocalSharedTransitionScope provides this,
            LocalSharedCoverGalleryId provides activeSharedCoverId
        ) {
            NavHost(
                navController = navController,
                startDestination = startDestination,
                enterTransition = {
                    if (settings.reduceMotion) fadeIn(animationSpec = tween(110))
                    else slideInHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> navDirSign * fullWidth }
                },
                exitTransition = {
                    if (settings.reduceMotion) fadeOut(animationSpec = tween(110))
                    else slideOutHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -navDirSign * (fullWidth * LUCIAN_ROUTE_PARALLAX_FRACTION).roundToInt() } +
                        fadeOut(animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase), targetAlpha = 0.88f)
                },
                popEnterTransition = {
                    if (settings.reduceMotion) fadeIn(animationSpec = tween(110))
                    else slideInHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> -navDirSign * (fullWidth * LUCIAN_ROUTE_PARALLAX_FRACTION).roundToInt() } +
                        fadeIn(animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase), initialAlpha = 0.88f)
                },
                popExitTransition = {
                    if (settings.reduceMotion) fadeOut(animationSpec = tween(110))
                    else slideOutHorizontally(
                        animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                    ) { fullWidth -> navDirSign * fullWidth }
                }
            ) {
                composable(MetaRoutes.PIN_LOCK) {
                    PinLockScreen(
                        disguiseActive = settings.isCalculatorDisguiseActive,
                        slideToUnlockEnabled = settings.slideToUnlockEnabled,
                        onUnlocked = {
                            container.setSessionLocked(false)
                            val next = if (!settings.onboardingCompleted) MetaRoutes.ONBOARDING else MetaRoutes.MAIN_SHELL
                            navController.navigate(next) {
                                popUpTo(MetaRoutes.PIN_LOCK) { inclusive = true }
                            }
                        }
                    )
                }

                composable(MetaRoutes.ONBOARDING) {
                    OnboardingScreen(
                        container = container,
                        onOpenLogin = { navController.navigate(MetaRoutes.login()) },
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

                composable(MetaRoutes.MAIN_SHELL) {
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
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
                                clearSharedCover()
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                            },
                            onOpenRandomGallery = { rolledId ->
                                navigateToDetailWithSharedCover(
                                    targetId = if (rolledId > 0) rolledId else 0,
                                    randomMode = "RANDOM",
                                    enableShared = false
                                )
                            },
                            onOpenRandomFavorite = { id ->
                                navigateToDetailWithSharedCover(id, randomMode = "RANDOM_FAVORITE", enableShared = false)
                            },
                            onOpenSearch = {
                                container.clearChainedSearches()
                                navController.navigate(MetaRoutes.search())
                            },
                            onOpenSearchOfflineScope = {
                                container.clearChainedSearches()
                                navController.navigate(
                                    MetaRoutes.search(
                                        "",
                                        SortType.RECENT_ALL_TIME,
                                        initialScope = "OFFLINE"
                                    )
                                )
                            },
                            onOpenRelated = { gId, title ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                            },
                            onSearchOnlineQuery = { q ->
                                val label = q.trim().ifEmpty { "Search" }
                                navController.navigate(
                                    MetaRoutes.feedSub(
                                        q,
                                        SortType.RECENT_ALL_TIME,
                                        cleanFeedDisplayTitle(label)
                                    )
                                )
                            },
                            onOpenLogin = { navController.navigate(MetaRoutes.login(register = false)) },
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

                composable(
                    route = MetaRoutes.SEARCH,
                    arguments = listOf(
                        navArgument("query") { type = NavType.StringType; defaultValue = "" },
                        navArgument("sort") { type = NavType.StringType; defaultValue = SortType.RECENT_ALL_TIME.prefValue },
                        navArgument("advanced") { type = NavType.BoolType; defaultValue = false },
                        navArgument("scope") { type = NavType.StringType; defaultValue = "ONLINE" }
                    ),
                    enterTransition = { fadeIn(tween(if (settings.reduceMotion) 60 else 110)) },
                    exitTransition = { fadeOut(tween(if (settings.reduceMotion) 60 else 90)) },
                    popEnterTransition = { fadeIn(tween(if (settings.reduceMotion) 60 else 110)) },
                    popExitTransition = { fadeOut(tween(if (settings.reduceMotion) 60 else 110)) }
                ) { entry ->
                    val q = MetaRoutes.decodeArg(entry.argString("query"))
                    val s = SortType.fromPreferenceValue(entry.argString("sort"))
                    val adv = entry.argBoolean("advanced")
                    val sc = MetaRoutes.decodeArg(entry.argString("scope")).ifBlank { "ONLINE" }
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
                            clearSharedCover()
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        },
                        onOpenRelated = { gId, title ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                        },
                        onSearchOnlineQuery = { q, label ->
                            navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, label))
                        }
                    )
                }

                composable(
                    route = MetaRoutes.FEED_SUB,
                    arguments = listOf(
                        navArgument("query") { type = NavType.StringType; defaultValue = "" },
                        navArgument("sort") { type = NavType.StringType; defaultValue = SortType.RECENT_ALL_TIME.prefValue },
                        navArgument("title") { type = NavType.StringType; defaultValue = "" }
                    ),
                    enterTransition = {
                        if (settings.reduceMotion) {
                            fadeIn(tween(110))
                        } else {
                            slideInHorizontally(tween(310, easing = LucianMotionTokens.Ease)) { (it * 0.22f * navDirSign).roundToInt() } +
                                fadeIn(tween(240, easing = LucianMotionTokens.Ease))
                        }
                    },
                    exitTransition = {
                        if (settings.reduceMotion) {
                            fadeOut(tween(90))
                        } else if (targetState.destination.route?.startsWith("search") == true) {
                            fadeOut(tween(110))
                        } else {
                            slideOutHorizontally(tween(310, easing = LucianMotionTokens.Ease)) { -(it * 0.08f * navDirSign).roundToInt() } +
                                fadeOut(tween(220, easing = LucianMotionTokens.Ease))
                        }
                    },
                    popEnterTransition = {
                        if (settings.reduceMotion) {
                            fadeIn(tween(110))
                        } else if (initialState.destination.route?.startsWith("search") == true) {
                            fadeIn(tween(110))
                        } else {
                            slideInHorizontally(tween(300, easing = LucianMotionTokens.Ease)) { -(it * 0.08f * navDirSign).roundToInt() } +
                                fadeIn(tween(220, easing = LucianMotionTokens.Ease))
                        }
                    },
                    popExitTransition = {
                        if (settings.reduceMotion) {
                            fadeOut(tween(90))
                        } else {
                            slideOutHorizontally(tween(290, easing = LucianMotionTokens.Ease)) { (it * 0.22f * navDirSign).roundToInt() } +
                                fadeOut(tween(200, easing = LucianMotionTokens.Ease))
                        }
                    }
                ) { entry ->
                    PlatformBackHandler(enabled = true) {
                        container.clearChainedSearches()
                        safePopBack(entry)
                    }
                    val q = MetaRoutes.decodeArg(entry.argString("query"))
                    val s = SortType.fromPreferenceValue(entry.argString("sort"))
                    val t = cleanFeedDisplayTitle(MetaRoutes.decodeArg(entry.argString("title")))
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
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
                                navController.navigate(MetaRoutes.search(curQ, curSort))
                            },
                            onOpenGallery = { g ->
                                container.rememberGalleryPreview(g)
                                navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                            },
                            onOpenOfflineLibrary = {
                                shellViewModel.selectTab(MainShellTab.DOWNLOADED)
                                navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)
                            },
                            onOpenReaderDirect = { gId, page, lp ->
                                clearSharedCover()
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                            },
                            onOpenRelated = { gId, title ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                            },
                            onOpenManageTags = { navController.navigate(MetaRoutes.MANAGE_TAGS) },
                            onOpenHistory = { navController.navigate(MetaRoutes.HISTORY) },
                            onOpenSearchOfflineScope = {
                                navController.navigate(MetaRoutes.search("", SortType.RECENT_ALL_TIME, initialScope = "OFFLINE"))
                            },
                            onOpenGalleryById = { gId ->
                                navigateToDetailWithSharedCover(gId, enableShared = false)
                            }
                        )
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
                        when {
                            settings.reduceMotion -> fadeIn(tween(110))
                            isSharedCoverPush(targetState) -> fadeIn(animationSpec = tween(260, easing = SmoothOutEasing))
                            else -> slideInHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> navDirSign * fullWidth }
                        }
                    },
                    popExitTransition = {
                        when {
                            settings.reduceMotion -> ExitTransition.None
                            isSharedCoverReturn(initialState) -> fadeOut(animationSpec = tween(260, easing = SmoothOutEasing))
                            isScaleFadeDetailReturn(initialState) -> scaleOut(
                                animationSpec = tween(200, easing = SmoothOutEasing),
                                targetScale = 0.92f
                            ) + fadeOut(animationSpec = tween(180, easing = SmoothOutEasing))
                            else -> slideOutHorizontally(
                                animationSpec = tween(LUCIAN_ROUTE_PUSH_MS, easing = LucianRoutePushEase)
                            ) { fullWidth -> navDirSign * fullWidth }
                        }
                    }
                ) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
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
                    val id = entry.argInt("id", 0)
                    val localPath = MetaRoutes.decodeArg(entry.argString("localPath"))
                    val randomMode = entry.argString("randomMode").orEmpty()
                    val entrySharedId = remember(entry.id) {
                        sharedCoverByEntryId.getOrPut(entry.id) {
                            val picked = pendingSharedCoverRef[0]
                            pendingSharedCoverRef[0] = -1
                            picked
                        }
                    }
                    val effectiveSharedId = sharedCoverByEntryId[entry.id] ?: entrySharedId
                    val allowSharedCover = effectiveSharedId > 0 && effectiveSharedId == id
                    LaunchedEffect(entry.id, allowSharedCover, effectiveSharedId) {
                        activeSharedCoverId = if (allowSharedCover) effectiveSharedId else -1
                    }
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                        GalleryDetailScreen(
                            container = container,
                            initialGalleryId = id,
                            initialLocalPath = localPath.ifBlank { null },
                            randomMode = randomMode,
                            allowSharedCover = allowSharedCover,
                            onBack = { safePopBack(entry) },
                            onOpenReader = { gId, page, lp, protectedJump ->
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump))
                            },
                            onOpenComments = { gId, title ->
                                navController.navigate(MetaRoutes.comments(gId, title))
                            },
                            onOpenRelated = { gId, title ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                            },
                            onOpenGallery = { g ->
                                container.rememberGalleryPreview(g)
                                navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = false)
                            },
                            onOpenTagSearch = { tagQuery, label ->
                                navController.navigate(MetaRoutes.feedSub(tagQuery, SortType.RECENT_ALL_TIME, label))
                            },
                            onOpenSearchOffline = { tagQuery ->
                                navController.navigate(MetaRoutes.search(tagQuery, SortType.RECENT_ALL_TIME, initialScope = "OFFLINE"))
                            },
                            onSearchOnlineQuery = { q, label ->
                                navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, label))
                            },
                            onHeroCoverVisibilityChanged = { visible ->
                                heroVisibleByEntryId[entry.id] = visible
                            },
                            onSharedCoverInvalidated = {
                                sharedCoverByEntryId[entry.id] = -1
                                activeSharedCoverId = -1
                            }
                        )
                    }
                }

                composable(
                    route = MetaRoutes.RELATED_GALLERIES,
                    arguments = listOf(
                        navArgument("id") { type = NavType.IntType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "Related" }
                    )
                ) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    val id = entry.argInt("id", 0)
                    val title = MetaRoutes.decodeArg(entry.argString("title"))
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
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
                                clearSharedCover()
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                            },
                            onOpenRelated = { gId, relTitle ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, relTitle))
                            },
                            onSearchOnlineQuery = { q ->
                                navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, q))
                            }
                        )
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
                    val id = entry.argInt("id", 0)
                    val page = entry.argInt("page", 1)
                    val localPath = MetaRoutes.decodeArg(entry.argString("localPath"))
                    val protectedJump = entry.argBoolean("protectedJump")
                    ReaderScreen(
                        container = container,
                        galleryId = id,
                        startPageOneBased = page,
                        localPath = localPath.ifBlank { null },
                        protectedJump = protectedJump,
                        onBack = { safePopBack(entry) },
                        onReadGalleryNow = { targetSummary ->
                            navScope.launch {
                                val resumePg = if (targetSummary.id > 0) {
                                    container.database.getResumePage(targetSummary.id).coerceAtLeast(1)
                                } else {
                                    container.archiveResumeStore.getResumePage(targetSummary.localFolderPath).coerceAtLeast(1)
                                }
                                if (targetSummary.id > 0) {
                                    container.rememberGalleryPreview(targetSummary)
                                }
                                navController.navigate(
                                    MetaRoutes.reader(
                                        id = targetSummary.id,
                                        page = resumePg,
                                        localPath = targetSummary.localFolderPath
                                    )
                                ) {
                                    popUpTo(MetaRoutes.READER) { inclusive = true }
                                }
                            }
                        },
                        onOpenGalleryDetail = { targetSummary ->
                            if (targetSummary.id > 0) {
                                container.rememberGalleryPreview(targetSummary)
                            }
                            navigateToDetailWithSharedCover(
                                targetId = targetSummary.id,
                                localPath = targetSummary.localFolderPath,
                                enableShared = false
                            )
                        }
                    )
                }

                composable(MetaRoutes.MANAGE_TAGS) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    ManageTagsScreen(
                        container = container,
                        onBack = { safePopBack(entry) },
                        onGoHome = {
                            shellViewModel.selectTab(MainShellTab.HOME)
                            shellViewModel.requestHomeScrollToTop()
                            shellViewModel.syncHomeWithTagFilterRevisionIfNeeded()
                            navController.popBackStack(MetaRoutes.MAIN_SHELL, inclusive = false)
                        },
                        onOpenHistory = { navController.navigate(MetaRoutes.HISTORY) },
                        onOpenSearchOffline = {
                            navController.navigate(MetaRoutes.search("", SortType.RECENT_ALL_TIME, initialScope = "OFFLINE"))
                        },
                        onOpenGalleryById = { gId ->
                            navigateToDetailWithSharedCover(gId, enableShared = false)
                        }
                    )
                }

                composable(
                    route = MetaRoutes.COMMENTS,
                    arguments = listOf(
                        navArgument("id") { type = NavType.IntType },
                        navArgument("title") { type = NavType.StringType; defaultValue = "Comments" }
                    )
                ) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    val id = entry.argInt("id", 0)
                    val title = MetaRoutes.decodeArg(entry.argString("title"))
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
                        onOpenReaderAtPage = { targetId, pg ->
                            navController.navigate(MetaRoutes.reader(targetId, pg, null, protectedJump = false))
                        },
                        onOpenLogin = {
                            navController.navigate(MetaRoutes.login())
                        }
                    )
                }

                composable(
                    route = MetaRoutes.USER_PROFILE,
                    arguments = listOf(
                        navArgument("userId") { type = NavType.IntType },
                        navArgument("slug") { type = NavType.StringType; defaultValue = "" },
                        navArgument("username") { type = NavType.StringType; defaultValue = "" }
                    )
                ) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    val uid = entry.argInt("userId", 0)
                    val slug = MetaRoutes.decodeArg(entry.argString("slug"))
                    val username = MetaRoutes.decodeArg(entry.argString("username"))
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
                        onOpenSearchOffline = { tagQuery ->
                            navController.navigate(MetaRoutes.search(tagQuery, SortType.RECENT_ALL_TIME, initialScope = "OFFLINE"))
                        },
                        onOpenGallery = { g ->
                            container.rememberGalleryPreview(g)
                            navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = false)
                        },
                        onOpenRelated = { gId, title ->
                            navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                        },
                        onSearchOnlineQuery = { q, label ->
                            navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, label))
                        },
                        onOpenReaderDirect = { gId, page, lp ->
                            clearSharedCover()
                            navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                        }
                    )
                }

                composable(
                    route = MetaRoutes.STATUS_VIEWER,
                    arguments = listOf(
                        navArgument("statusName") { type = NavType.StringType; defaultValue = "" }
                    )
                ) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    val statusName = MetaRoutes.decodeArg(entry.argString("statusName"))
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
                        StatusViewerScreen(
                            container = container,
                            initialStatusName = statusName,
                            onBack = { safePopBack(entry) },
                            onOpenGallery = { g ->
                                container.rememberGalleryPreview(g)
                                navigateToDetailWithSharedCover(g.id, g.localFolderPath, enableShared = true)
                            },
                            onOpenGalleryById = { gId ->
                                navigateToDetailWithSharedCover(gId, enableShared = false)
                            },
                            onOpenManageTags = { navController.navigate(MetaRoutes.MANAGE_TAGS) },
                            onOpenHistory = { navController.navigate(MetaRoutes.HISTORY) },
                            onOpenStatusManager = { navController.navigate(MetaRoutes.STATUS_MANAGER) },
                            onOpenReaderDirect = { gId, page, lp ->
                                clearSharedCover()
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                            },
                            onOpenRelated = { gId, title ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                            },
                            onSearchOnlineQuery = { q, label ->
                                navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, label))
                            }
                        )
                    }
                }

                composable(MetaRoutes.STATUS_MANAGER) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    StatusManagerScreen(
                        container = container,
                        onBack = { safePopBack(entry) },
                        onOpenStatusViewer = { name ->
                            navController.navigate(MetaRoutes.statusViewer(name))
                        }
                    )
                }

                composable(MetaRoutes.HISTORY) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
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
                            onOpenManageTags = { navController.navigate(MetaRoutes.MANAGE_TAGS) },
                            onOpenReaderDirect = { gId, page, lp ->
                                clearSharedCover()
                                navController.navigate(MetaRoutes.reader(gId, page, lp, protectedJump = false))
                            },
                            onOpenReadingInsights = {
                                navController.navigate(MetaRoutes.READING_INSIGHTS)
                            },
                            onOpenRelated = { gId, title ->
                                navController.navigate(MetaRoutes.relatedGalleries(gId, title))
                            },
                            onSearchOnlineQuery = { q, label ->
                                navController.navigate(MetaRoutes.feedSub(q, SortType.RECENT_ALL_TIME, label))
                            }
                        )
                    }
                }

                composable(MetaRoutes.READING_INSIGHTS) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    ReadingInsightsScreen(
                        container = container,
                        onBack = { safePopBack(entry) },
                        onDrillDownEntity = { tagQuery, label ->
                            navController.navigate(MetaRoutes.feedSub(tagQuery, SortType.RECENT_ALL_TIME, label))
                        }
                    )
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
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    val initialRegister = entry.argBoolean("register", default = false)
                    LoginScreen(
                        container = container,
                        onBack = { safePopBack(entry) },
                        initialRegisterMode = initialRegister
                    )
                }

                composable(MetaRoutes.API_KEY) { entry ->
                    PlatformBackHandler(enabled = true) { safePopBack(entry) }
                    ApiKeyScreen(
                        container = container,
                        onBack = { safePopBack(entry) }
                    )
                }
            }
        }
    }
}
