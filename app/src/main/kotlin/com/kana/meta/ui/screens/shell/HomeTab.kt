package com.kana.meta.ui.screens.shell

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInfiniteScrollFooter
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.ThemeCycleIconButton
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private class HomeSortPaneSnapshot(
    var galleries: ImmutableList<GallerySummary> = persistentListOf()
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
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.homeState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val isSessionLocked by viewModel.container.isSessionLocked.collectAsState()
    val isTabActive = LocalTabActive.current
    val shellBridge = LocalShellOverlayBridge.current
    val cardBackdropState = rememberContentBackdropState()
    val favIdsSet = viewModel.favoriteIdsSet.collectAsStateWhenActive(isTabActive)
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var langMenuOpen by remember { mutableStateOf(false) }
    var homeRootOriginInRoot by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var langPillBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true
    val anyOverlayActive = contextMenuTarget != null || shellFabMenuOnThisTab
    LaunchedEffect(isTabActive, isSessionLocked, anyOverlayActive) {
        if (!isTabActive) contextMenuTarget = null
        if (!isTabActive || isSessionLocked || anyOverlayActive) langMenuOpen = false
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                langMenuOpen = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = langMenuOpen && isTabActive) {
        langMenuOpen = false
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
        datasetVersion = Triple(state.loadedPage, state.loadedSort, state.galleries.firstOrNull()?.id)
    )

    LaunchedEffect(Unit) {
        viewModel.ensureHomeInitialized()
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
                    val langShortCode = homeLanguageShortCode(settings.feedLanguage)
                    val chevronRotation by animateFloatAsState(
                        targetValue = if (langMenuOpen) 180f else 0f,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = 300,
                            easing = LucianMotionTokens.Spring,
                            reduceMotion = reduceMotion
                        ),
                        label = "homeLangChevron"
                    )
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) {
                                    langPillBoundsInRoot = coords.boundsInRoot()
                                }
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.DropdownList) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                langMenuOpen = !langMenuOpen
                            }
                            .semantics {
                                contentDescription = "Feed language: ${settings.feedLanguage.displayName}"
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = if (langMenuOpen || settings.feedLanguage != Language.ALL) {
                            fluent.accentContainer
                        } else {
                            fluent.surfaceElevated
                        },
                        border = BorderStroke(
                            1.dp,
                            if (langMenuOpen || settings.feedLanguage != Language.ALL) {
                                fluent.accent.copy(alpha = 0.55f)
                            } else {
                                fluent.border
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = langShortCode,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (langMenuOpen || settings.feedLanguage != Language.ALL) {
                                    fluent.accent
                                } else {
                                    fluent.textPrimary
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = if (langMenuOpen || settings.feedLanguage != Language.ALL) {
                                    fluent.accent
                                } else {
                                    fluent.textSecondary
                                },
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = chevronRotation }
                            )
                        }
                    }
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

                FluentInlineNetworkBanner(
                    visible = state.errorMessage != null && state.galleries.isNotEmpty(),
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
        val sortEnterShiftPx = with(density) { 36.dp.toPx().roundToInt() }
        val sortExitShiftPx = with(density) { 24.dp.toPx().roundToInt() }

        val activeBackdropState = if (shellFabMenuOnThisTab) {
            shellBridge?.searchFabBackdropState ?: cardBackdropState
        } else {
            cardBackdropState
        }
        val contentBlurRadius = if (contextMenuTarget != null) 6.dp else 5.dp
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
                AnimatedContent(
                    targetState = state.sort,
                    transitionSpec = {
                        if (reduceMotion) {
                            (fadeIn(tween(120, easing = LucianMotionTokens.Ease)) togetherWith
                                fadeOut(tween(90, easing = LucianMotionTokens.Ease)))
                                .using(SizeTransform(clip = false))
                        } else {
                            val movingRight = targetState.ordinal >= initialState.ordinal
                            val enterOffset = if (movingRight) sortEnterShiftPx else -sortEnterShiftPx
                            val exitOffset = if (movingRight) -sortExitShiftPx else sortExitShiftPx
                            (fadeIn(tween(260, easing = LucianMotionTokens.Ease)) +
                                slideInHorizontally(tween(260, easing = LucianMotionTokens.Ease)) { enterOffset }
                                togetherWith
                                fadeOut(tween(180, easing = LucianMotionTokens.Ease)) +
                                slideOutHorizontally(tween(180, easing = LucianMotionTokens.Ease)) { exitOffset })
                                .using(SizeTransform(clip = false))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "sortFeedTransition"
                ) { animatedSort ->
                    val isActiveSortPane = animatedSort == state.sort
                    val paneSnapshot = remember(animatedSort) { HomeSortPaneSnapshot() }
                    if (isActiveSortPane && state.loadedSort == animatedSort) {
                        paneSnapshot.galleries = state.galleries
                    }
                    val isAwaitingSort = isActiveSortPane && state.loadedSort != animatedSort && state.errorMessage == null
                    val paneGalleries = if (isActiveSortPane) {
                        if (state.loadedSort == animatedSort) state.galleries else persistentListOf()
                    } else {
                        paneSnapshot.galleries
                    }
                    val paneGridState = if (isActiveSortPane) {
                        gridState
                    } else {
                        rememberLazyGridState(
                            initialFirstVisibleItemIndex = viewModel.homeScrollTracker.currentIndex,
                            initialFirstVisibleItemScrollOffset = viewModel.homeScrollTracker.currentOffset
                        )
                    }
                    val paneFetching = if (isActiveSortPane) {
                        isFetchingPage || isAwaitingSort
                    } else {
                        false
                    }
                    val settledPageKey = if (settings.infiniteScrollHome) {
                        "${animatedSort.prefValue}_infinite"
                    } else {
                        "${animatedSort.prefValue}_${state.loadedPage}"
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
                            !isActiveSortPane && paneGalleries.isEmpty() -> {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                            isAwaitingSort -> {
                                Box(modifier = Modifier.fillMaxSize())
                            }
                            isActiveSortPane && state.errorMessage != null && paneGalleries.isEmpty() -> {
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
                                if (isActiveSortPane && state.loadedOnce) {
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
                                    items(paneGalleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                        val hasAvoided = avoidedIds.isNotEmpty() && gallery.tags.hasAnyId(avoidedIds)
                                        val localCover = localCovers[gallery.id]
                                        val savedResume = resumeById[gallery.id] ?: 0
                                        val avoidedRevealed = gallery.id in revealedIds
                                        FluentGalleryCard(
                                            gallery = gallery,
                                            showTitles = settings.showTitles,
                                            enableSharedCover = isActiveSortPane,
                                            isAvoided = hasAvoided,
                                            avoidedRevealed = avoidedRevealed,
                                            onRevealAvoided = {
                                                if (isActiveSortPane) {
                                                    viewModel.revealAvoidedGallery(gallery.id)
                                                }
                                            },
                                            isDownloaded = localCover != null,
                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                            resumePage = savedResume,
                                            isHiddenForPeek = isActiveSortPane && contextMenuTarget?.matchesCard(gallery.id) == true,
                                            onResumeClick = {
                                                if (isActiveSortPane) {
                                                    val lp = viewModel.container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            },
                                            onLongClickWithBounds = { bounds ->
                                                if (isActiveSortPane) {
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
                                                if (isActiveSortPane) {
                                                    onOpenGallery(gallery)
                                                }
                                            }
                                        )
                                    }
                                    if (isActiveSortPane && settings.infiniteScrollHome && (state.appendingNextPage || state.appendErrorMessage != null)) {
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

    HomeFeedLanguageDropdownOverlay(
        expanded = langMenuOpen,
        selectedLanguage = settings.feedLanguage,
        anchorBoundsInRoot = langPillBoundsInRoot,
        rootOriginInRoot = homeRootOriginInRoot,
        reduceMotion = reduceMotion,
        density = density,
        onDismiss = { langMenuOpen = false },
        onSelectLanguage = { lang ->
            langMenuOpen = false
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.selectHomeFeedLanguage(lang)
            viewModel.showToast("Feed language: ${lang.displayName}")
        }
    )
    }
}

private fun homeLanguageShortCode(language: Language): String = when (language) {
    Language.ENGLISH -> "EN"
    Language.JAPANESE -> "JP"
    Language.CHINESE -> "CN"
    Language.ALL, Language.UNKNOWN -> "All"
}

@Composable
private fun HomeFeedLanguageDropdownOverlay(
    expanded: Boolean,
    selectedLanguage: Language,
    anchorBoundsInRoot: Rect,
    rootOriginInRoot: androidx.compose.ui.geometry.Offset,
    reduceMotion: Boolean,
    density: androidx.compose.ui.unit.Density,
    onDismiss: () -> Unit,
    onSelectLanguage: (Language) -> Unit
) {
    val fluent = LocalFluentColors.current
    var mounted by remember { mutableStateOf(expanded) }
    val scaleAnim = remember { Animatable(if (expanded) 1f else 0.16f) }
    val alphaAnim = remember { Animatable(if (expanded) 1f else 0f) }

    LaunchedEffect(expanded, reduceMotion) {
        if (expanded) {
            mounted = true
            if (reduceMotion) {
                scaleAnim.snapTo(1f)
                alphaAnim.snapTo(1f)
            } else {
                launch {
                    alphaAnim.animateTo(1f, tween(150, easing = LucianMotionTokens.Ease))
                }
                scaleAnim.animateTo(1f, tween(550, easing = LucianMotionTokens.Spring))
            }
        } else if (mounted) {
            if (reduceMotion) {
                scaleAnim.snapTo(0.16f)
                alphaAnim.snapTo(0f)
            } else {
                launch {
                    alphaAnim.animateTo(0f, tween(200, easing = LucianMotionTokens.Ease))
                }
                scaleAnim.animateTo(0.16f, tween(280, easing = LucianMotionTokens.Ease))
            }
            mounted = false
        }
    }

    if (!mounted) return

    val menuWidthDp = 196.dp
    val menuWidthPx = with(density) { menuWidthDp.toPx() }
    val gapPx = with(density) { 8.dp.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val localAnchorRight = (anchorBoundsInRoot.right - rootOriginInRoot.x).coerceAtLeast(menuWidthPx + marginPx)
    val localAnchorBottom = (anchorBoundsInRoot.bottom - rootOriginInRoot.y).coerceAtLeast(marginPx)
    val menuLeftPx = (localAnchorRight - menuWidthPx).coerceAtLeast(marginPx)
    val menuTopPx = localAnchorBottom + gapPx
    val anchorCenterX = (anchorBoundsInRoot.center.x - rootOriginInRoot.x)
    val pivotFractionX = ((anchorCenterX - menuLeftPx) / menuWidthPx).coerceIn(0.15f, 0.90f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(8f)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        )
        Surface(
            modifier = Modifier
                .offset { IntOffset(menuLeftPx.roundToInt(), menuTopPx.roundToInt()) }
                .width(menuWidthDp)
                .graphicsLayer {
                    val s = scaleAnim.value
                    scaleX = s
                    scaleY = s
                    alpha = alphaAnim.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(pivotFractionX, -0.10f)
                },
            shape = RoundedCornerShape(16.dp),
            color = fluent.surfaceElevated,
            border = BorderStroke(1.dp, fluent.borderStrong),
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Language.selectable.forEachIndexed { index, lang ->
                    val rowAlpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
                    val rowShiftY = remember { Animatable(if (reduceMotion) 0f else -6f) }
                    LaunchedEffect(expanded, reduceMotion) {
                        if (expanded) {
                            if (reduceMotion) {
                                rowAlpha.snapTo(1f)
                                rowShiftY.snapTo(0f)
                            } else {
                                rowAlpha.snapTo(0f)
                                rowShiftY.snapTo(-6f)
                                delay(50L + index * 35L)
                                launch {
                                    rowAlpha.animateTo(1f, tween(150, easing = LucianMotionTokens.Ease))
                                }
                                rowShiftY.animateTo(0f, tween(350, easing = LucianMotionTokens.Spring))
                            }
                        }
                    }
                    val isSelected = selectedLanguage == lang
                    val shortTag = homeLanguageShortCode(lang)
                    val rowShiftPx = with(density) { rowShiftY.value.dp.toPx() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .graphicsLayer {
                                alpha = rowAlpha.value.coerceIn(0f, 1f)
                                translationY = rowShiftPx
                            }
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) fluent.accentContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable(role = Role.RadioButton) { onSelectLanguage(lang) }
                            .semantics { selected = isSelected }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = shortTag,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) fluent.accent else fluent.textTertiary,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            text = lang.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) fluent.accent else fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
