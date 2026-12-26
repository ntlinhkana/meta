package com.kana.meta.ui.screens.shell

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LocalSharedCoverClearer
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.PaginatedFeedKeyPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FavoriteSyncSheet
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInfiniteScrollFooter
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.lucianUndoableItemMotion
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import com.kana.meta.ui.theme.collectAsStateWhenActive
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FavoriteSiblingPlacementSpec = tween<IntOffset>(
    durationMillis = 420,
    delayMillis = 120,
    easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
)

private data class FavoriteCoverArcSnapshot(
    val rect: Rect,
    val coverModel: Any?,
    val isMasked: Boolean
)

@Composable
fun FavoriteTab(
    viewModel: MainShellViewModel,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenGalleryById: (Int) -> Unit,
    onOpenRandomFavorite: (Int) -> Unit,
    onOpenReaderDirect: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onSearchOnlineQuery: (String) -> Unit,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onOpenSearch: () -> Unit = {},
    onCardPeekActiveChanged: (Boolean) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isTabActive = LocalTabActive.current
    val clearSharedCover = LocalSharedCoverClearer.current
    val shellBridge = LocalShellOverlayBridge.current
    val flyingArcController = LocalFlyingArcController.current
    val undoController = LocalLucianUndoController.current
    val fallbackBackdropState = rememberContentBackdropState()
    val cardBackdropState = shellBridge?.backdropForTab(MainShellTab.FAVORITE.ordinal) ?: fallbackBackdropState
    val state by viewModel.favoriteState.collectAsState()
    val pendingHiddenKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.hiddenKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("fav:") }
        }
    }.value
    val exitingKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.exitingKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("fav:") }
        }
    }.value
    val restoredKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.restoredBounceKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("fav:") }
        }
    }.value
    val visibleGalleries = remember(state.galleries, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            state.galleries
        } else {
            state.galleries.filterNot { "fav:${it.id}" in pendingHiddenKeys }
        }
    }
    val uniqueVisibleGalleries = remember(visibleGalleries) {
        visibleGalleries.distinctBy { it.id }
    }
    val hasUndoAnimation = exitingKeys.isNotEmpty() || pendingHiddenKeys.isNotEmpty() || restoredKeys.isNotEmpty()
    val avoidedIds by viewModel.avoidedTagIds.collectAsState()
    val revealedIds by viewModel.revealedGalleryIds.collectAsState()
    val coverBoundsById = remember { HashMap<Int, Rect>() }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val shellFabMenuOnThisTab = isTabActive && shellBridge?.searchFabMenuActive == true
    val peekMounted = isTabActive && (contextMenuTarget != null || cardBackdropState.hasPeekingCard)
    val anyOverlayActive = peekMounted || shellFabMenuOnThisTab
    LaunchedEffect(isTabActive) {
        if (!isTabActive) contextMenuTarget = null
    }
    LaunchedEffect(peekMounted, isTabActive) {
        onCardPeekActiveChanged(peekMounted)
        if (isTabActive && peekMounted) {
            shellBridge?.dismissActiveCardPeek = { contextMenuTarget = null }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            onCardPeekActiveChanged(false)
            shellBridge?.dismissActiveCardPeek = null
        }
    }
    var showRemoveSelectedConfirm by remember { mutableStateOf(false) }
    var pendingBatchRemoveSnapshots by remember { mutableStateOf<List<FavoriteCoverArcSnapshot>>(emptyList()) }
    var pendingSingleRemoveGallery by remember { mutableStateOf<GallerySummary?>(null) }
    var pendingSingleRemoveSnapshot by remember { mutableStateOf<FavoriteCoverArcSnapshot?>(null) }
    var lastSelectionCount by remember { mutableIntStateOf(0) }
    if (state.selectedIds.isNotEmpty()) {
        lastSelectionCount = state.selectedIds.size
    }
    var showDownloadAllConfirm by remember { mutableStateOf(false) }
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val localCovers = viewModel.container.localLibraryIndex.coverPathsById.collectAsStateWhenActive(isTabActive)
    val resumeById = viewModel.container.resumePagesById.collectAsStateWhenActive(isTabActive)

    fun stageSingleFavoriteRemoveWithUndo(gallery: GallerySummary, snap: FavoriteCoverArcSnapshot) {
        flyingArcController?.launchArc(
            sourceRectInRoot = snap.rect,
            coverModel = snap.coverModel,
            isMasked = snap.isMasked,
            targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
        )
        val controller = undoController
        if (controller != null) {
            val itemKey = "fav:${gallery.id}"
            val label = gallery.title.takeIf { it.isNotBlank() }
                ?.let { "Removed \"$it\" from Favorites" }
                ?: "Removed from Favorites"
            controller.stageDelete(
                scopeKey = "favorite",
                itemKeys = setOf(itemKey),
                description = label,
                exitDelayMs = if (reduceMotion) 0L else 320L,
                onUndo = {},
                onCommit = {
                    viewModel.container.galleryDetailCache.updateBadges(
                        galleryId = gallery.id,
                        isFavorite = false
                    )
                    viewModel.removeFavoriteInMemory(gallery.id)
                    viewModel.container.database.removeFavorite(gallery.id)
                    val latestState = viewModel.favoriteState.value
                    val isInfinite = viewModel.container.settingsStore.current.infiniteScrollFavorite
                    if (!isInfinite || latestState.galleries.isEmpty()) {
                        viewModel.loadFavorites(
                            page = if (isInfinite) 1 else latestState.page,
                            query = latestState.query,
                            scrollToTop = false
                        )
                    }
                    try {
                        viewModel.container.favoriteSyncEngine.syncOrQueueSingleFavorite(
                            galleryId = gallery.id,
                            favorite = false
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    }
                }
            )
        } else {
            viewModel.container.toggleFavoriteFromOverlay(
                galleryId = gallery.id,
                nextFavorite = false,
                onCompleted = {
                    viewModel.removeFavoriteInMemory(gallery.id)
                    if (!settings.infiniteScrollFavorite) {
                        viewModel.loadFavorites(
                            page = state.page,
                            query = state.query,
                            scrollToTop = false
                        )
                    }
                }
            )
        }
    }

    fun launchStaggeredDownloadArcs(candidates: List<GallerySummary>) {
        val arcCtrl = flyingArcController ?: return
        val unDownloaded = candidates.filter { g -> g.id > 0 && localCovers[g.id] == null }
        if (unDownloaded.isEmpty()) return
        val visibleSnapshots = unDownloaded
            .mapNotNull { gallery ->
                val rect = coverBoundsById[gallery.id] ?: return@mapNotNull null
                if (rect.width <= 1f || rect.height <= 1f) return@mapNotNull null
                val masked = avoidedIds.isNotEmpty() &&
                    gallery.tags.hasAnyId(avoidedIds) &&
                    gallery.id !in revealedIds
                FavoriteCoverArcSnapshot(
                    rect = rect,
                    coverModel = gallery.thumbnailUrl,
                    isMasked = masked
                )
            }
            .take(4)
        val snapshots = visibleSnapshots.ifEmpty {
            unDownloaded.take(1).map { gallery ->
                val masked = avoidedIds.isNotEmpty() &&
                    gallery.tags.hasAnyId(avoidedIds) &&
                    gallery.id !in revealedIds
                FavoriteCoverArcSnapshot(
                    rect = Rect.Zero,
                    coverModel = gallery.thumbnailUrl,
                    isMasked = masked
                )
            }
        }
        val first = snapshots.first()
        arcCtrl.launchArc(
            sourceRectInRoot = first.rect,
            coverModel = first.coverModel,
            isMasked = first.isMasked,
            targetKind = FlyingArcTargetKind.DOWNLOAD_ADD
        )
        if (snapshots.size > 1) {
            scope.launch {
                for (idx in 1 until snapshots.size) {
                    delay(60L)
                    val snap = snapshots[idx]
                    arcCtrl.launchArc(
                        sourceRectInRoot = snap.rect,
                        coverModel = snap.coverModel,
                        isMasked = snap.isMasked,
                        targetKind = FlyingArcTargetKind.DOWNLOAD_ADD
                    )
                }
            }
        }
    }

    fun requestConfirmSingleRemove(gallery: GallerySummary, fallbackCoverRect: Rect) {
        val snappedRect = coverBoundsById[gallery.id]
            ?.takeIf { it.width > 1f && it.height > 1f }
            ?: fallbackCoverRect
        val localCoverPath = localCovers[gallery.id]?.takeIf { it.isNotEmpty() }
        val isMasked = avoidedIds.isNotEmpty() &&
            gallery.tags.hasAnyId(avoidedIds) &&
            gallery.id !in revealedIds
        val snap = FavoriteCoverArcSnapshot(
            rect = snappedRect,
            coverModel = localCoverPath ?: gallery.thumbnailUrl,
            isMasked = isMasked
        )
        if (undoController != null) {
            stageSingleFavoriteRemoveWithUndo(gallery, snap)
        } else {
            pendingSingleRemoveSnapshot = snap
            pendingSingleRemoveGallery = gallery
        }
    }
    val syncState by viewModel.container.favoriteSyncEngine.state.collectAsState()
    val account by viewModel.container.loginManager.accountState.collectAsState()
    val scrollCommand by viewModel.favoriteScrollCommand.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandFavorite.coerceIn(1, 8) else settings.colPortFavorite.coerceIn(1, 6))

    val searchDraft by viewModel.favoriteSearchDraft.collectAsState()
    var showSyncSheet by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }
    var floatInRevealActive by remember { mutableStateOf(false) }
    LaunchedEffect(floatInRevealActive, state.galleries.isNotEmpty()) {
        if (floatInRevealActive && state.galleries.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }
    val gridState = rememberDeterministicGridState(
        tracker = viewModel.favoriteScrollTracker,
        command = scrollCommand,
        datasetVersion = Triple(state.loadedPage, state.loadedQuery, state.galleries.firstOrNull()?.id)
    )

    val committedFavKey = remember(state.loadedPage, state.loadedQuery) {
        state.loadedPage to state.loadedQuery
    }
    var lastCommittedFavKey by remember { mutableStateOf(committedFavKey) }
    LaunchedEffect(committedFavKey) {
        if (committedFavKey != lastCommittedFavKey) {
            lastCommittedFavKey = committedFavKey
            if (isTabActive) {
                clearSharedCover()
            }
        }
    }

    LaunchedEffect(state.loading, state.loadedOnce) {
        if (!state.loadedOnce && state.loading) {
            delay(160L)
            showColdShimmer = !state.loadedOnce && state.loading
        } else {
            showColdShimmer = false
        }
    }

    val lookaheadCount = maxOf(8, columns * 3)
    LaunchedEffect(
        gridState,
        settings.infiniteScrollFavorite,
        lookaheadCount,
        state.page,
        state.totalPages,
        state.loading,
        state.appendingNextPage,
        state.appendErrorMessage
    ) {
        if (!settings.infiniteScrollFavorite) return@LaunchedEffect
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
                viewModel.loadFavorites(
                    page = state.page + 1,
                    query = state.query,
                    append = true,
                    scrollToTop = false
                )
            }
        }
    }

    val syncStatusText = remember(syncState) {
        when {
            syncState.running && syncState.writing && syncState.total > 0 ->
                "Updating favorites (${syncState.completed}/${syncState.total})..."
            syncState.running -> "Syncing favorites with nhentai..."
            syncState.errorMessage != null -> syncState.errorMessage ?: ""
            syncState.lastResult != null -> {
                val r = syncState.lastResult!!
                val queuedSuffix = if (syncState.pendingCount > 0) " · ${syncState.pendingCount} queued" else ""
                "Synced: +${r.downloaded} pulled, +${r.uploaded} pushed$queuedSuffix"
            }
            syncState.pendingCount > 0 -> {
                val n = syncState.pendingCount
                "$n offline favorite ${if (n == 1) "change" else "changes"} queued for sync"
            }
            else -> ""
        }
    }

    LaunchedEffect(gridState, isTabActive) {
        if (!isTabActive) return@LaunchedEffect
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = gridState.firstVisibleItemIndex
        var prevOffset = gridState.firstVisibleItemScrollOffset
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
                viewModel.setSearchFabVisible(controller.isVisible)
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .imePadding()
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
                AnimatedContent(
                    targetState = state.selectionMode,
                    transitionSpec = {
                        if (reduceMotion) {
                            (fadeIn(tween(1)) togetherWith fadeOut(tween(1)))
                                .using(SizeTransform(clip = false))
                        } else {
                            (fadeIn(tween(200, easing = LucianMotionTokens.Ease)) +
                                slideInVertically(tween(220, easing = LucianMotionTokens.Ease)) { h ->
                                    if (targetState) -h / 3 else h / 3
                                } togetherWith
                                fadeOut(tween(140, easing = LucianMotionTokens.Ease)) +
                                slideOutVertically(tween(160, easing = LucianMotionTokens.Ease)) { h ->
                                    if (targetState) h / 3 else -h / 3
                                }).using(SizeTransform(clip = false))
                        }
                    },
                    label = "favoriteTopBarMode"
                ) { inSelectionMode ->
                    if (inSelectionMode) {
                        val displayedSelectedCount = if (state.selectedIds.isNotEmpty()) {
                            state.selectedIds.size
                        } else {
                            lastSelectionCount
                        }
                        FluentTopBar(
                            title = "$displayedSelectedCount selected",
                            onBack = { viewModel.clearFavoriteSelection() },
                            actions = {
                                if (state.selectedIds.size >= 2) {
                                    androidx.compose.material3.Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { viewModel.extendFavoriteSelectionBetweenBounds() },
                                        shape = RoundedCornerShape(10.dp),
                                        color = fluent.accentContainer,
                                        border = BorderStroke(1.dp, fluent.accent)
                                    ) {
                                        Text(
                                            text = "Range",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.accent,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                                FluentIconButton(
                                    iconRes = R.drawable.ic_select_all,
                                    contentDescription = "Select all visible favorites",
                                    onClick = { viewModel.selectAllVisibleFavorites() }
                                )
                                FluentIconButton(
                                    iconRes = R.drawable.ic_meta_download,
                                    contentDescription = "Download selected favorites",
                                    onClick = {
                                        val selectedGalleries = visibleGalleries.filter { it.id in state.selectedIds }
                                        launchStaggeredDownloadArcs(selectedGalleries)
                                        viewModel.downloadSelectedFavorites()
                                    }
                                )
                                FluentIconButton(
                                    iconRes = R.drawable.ic_delete,
                                    contentDescription = "Remove selected favorites",
                                    tint = fluent.danger,
                                    onClick = {
                                        val selectedGalleries = visibleGalleries.filter { it.id in state.selectedIds }
                                        val visibleSnapshots = selectedGalleries
                                            .mapNotNull { gallery ->
                                                val rect = coverBoundsById[gallery.id] ?: return@mapNotNull null
                                                if (rect.width <= 1f || rect.height <= 1f) return@mapNotNull null
                                                val localCover = localCovers[gallery.id]?.takeIf { it.isNotEmpty() }
                                                val masked = avoidedIds.isNotEmpty() &&
                                                    gallery.tags.hasAnyId(avoidedIds) &&
                                                    gallery.id !in revealedIds
                                                FavoriteCoverArcSnapshot(
                                                    rect = rect,
                                                    coverModel = localCover ?: gallery.thumbnailUrl,
                                                    isMasked = masked
                                                )
                                            }
                                            .take(4)
                                        pendingBatchRemoveSnapshots = visibleSnapshots.ifEmpty {
                                            selectedGalleries.take(1).map { gallery ->
                                                val localCover = localCovers[gallery.id]?.takeIf { it.isNotEmpty() }
                                                val masked = avoidedIds.isNotEmpty() &&
                                                    gallery.tags.hasAnyId(avoidedIds) &&
                                                    gallery.id !in revealedIds
                                                FavoriteCoverArcSnapshot(
                                                    rect = Rect.Zero,
                                                    coverModel = localCover ?: gallery.thumbnailUrl,
                                                    isMasked = masked
                                                )
                                            }
                                        }
                                        showRemoveSelectedConfirm = true
                                    }
                                )
                            }
                        )
                    } else {
                        val displayedTotalCount = (state.totalCount - pendingHiddenKeys.size)
                            .coerceAtLeast(visibleGalleries.size)
                        FluentTopBar(
                            title = "Favorites",
                            subtitle = if (displayedTotalCount > 0) "$displayedTotalCount saved" else null,
                            actions = {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_meta_download,
                                    contentDescription = "Download all favorites",
                                    onClick = {
                                        if (displayedTotalCount > 0) {
                                            showDownloadAllConfirm = true
                                        } else {
                                            viewModel.showToast("No favorites to download")
                                        }
                                    }
                                )
                                FluentIconButton(
                                    iconRes = R.drawable.ic_sync,
                                    contentDescription = "Sync favorites",
                                    onClick = { showSyncSheet = true }
                                )
                            }
                        )
                    }
                }

                FluentExpandableSection(
                    visible = !searchOpen && !state.selectionMode && state.query.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val activeQueryLabel = state.query.trim()
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button, onClick = onOpenSearch),
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.accentContainer.copy(alpha = 0.60f),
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
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Filter: \"$activeQueryLabel\"",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        viewModel.setFavoriteSearchDraft("", immediate = true)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_close),
                                    contentDescription = "Clear search filter",
                                    tint = fluent.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                val directJumpTarget = remember(searchOpen, searchDraft) {
                    if (searchOpen && searchDraft.isNotBlank()) {
                        GalleryCodeJumpPolicy.parseJumpTarget(searchDraft)
                    } else {
                        null
                    }
                }
                DirectGalleryCodeBanner(
                    galleryId = directJumpTarget?.galleryId,
                    pageOneBased = directJumpTarget?.pageOneBased,
                    onOpenGalleryById = { id ->
                        val target = directJumpTarget ?: com.kana.meta.core.policy.GalleryCodeJumpTarget(galleryId = id)
                        if (!viewModel.container.incognitoActive.value) {
                            viewModel.container.searchHistoryStore.addSearch(
                                query = GalleryCodeJumpPolicy.formatHistoryToken(target),
                                keepHistory = settings.keepSearchHistory
                            )
                        }
                        if (searchOpen) onCloseSearch()
                        val page = target.pageOneBased
                        if (page != null && page > 1) {
                            val localDir = viewModel.container.localLibraryIndex.getRecord(target.galleryId)?.directory?.absolutePath
                            onOpenReaderDirect(target.galleryId, page, localDir)
                        } else {
                            onOpenGalleryById(id)
                        }
                    }
                )
            }
        }

        FluentExpandableSection(
            visible = syncState.running || syncStatusText.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .chromeTapToDismissIfActive(
                    active = anyOverlayActive,
                    onDismiss = {
                        contextMenuTarget = null
                        shellBridge?.onDismissSearchFabMenu?.invoke()
                    }
                )
        ) {
            FluentCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                backgroundColor = fluent.surfaceElevated
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = syncStatusText.ifBlank { "Syncing favorites..." },
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (!syncState.running) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (syncState.errorMessage != null) {
                                TextButton(onClick = { viewModel.triggerFavoriteTwoWaySync() }) {
                                    Text("Retry", color = fluent.accent)
                                }
                            }
                            TextButton(onClick = { viewModel.container.favoriteSyncEngine.dismissBanner() }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
                if (syncState.running) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        color = fluent.accent
                    )
                }
            }
        }

        val contentBlurRadius = if (peekMounted) 6.dp else 5.dp
        val navBarInset = rememberMainShellNavBarInset()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            FluentPullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = {
                    val targetPage = if (settings.infiniteScrollFavorite) 1 else state.page
                    viewModel.loadFavorites(
                        page = targetPage,
                        query = state.query,
                        scrollToTop = true,
                        isPullRefresh = true
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = cardBackdropState,
                        active = anyOverlayActive,
                        blurRadius = contentBlurRadius,
                        canvasColor = fluent.canvas,
                        isTabActive = isTabActive,
                        onBoundsInRootChanged = { rect ->
                            if (isTabActive) {
                                shellBridge?.reportTabContentBounds(MainShellTab.FAVORITE.ordinal, rect)
                            }
                        }
                    )
                    .inlineSearchContentDismiss(
                        searchOpen = searchOpen,
                        queryIsBlank = searchDraft.isBlank(),
                        onCollapseBlankSearch = onCloseSearch
                    )
            ) {
                when {
                    !state.loadedOnce && showColdShimmer && state.galleries.isEmpty() -> {
                        FluentGalleryGridShimmer(
                            columns = columns,
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 4.dp,
                                bottom = rememberMainShellBottomPadding(extra = 8.dp)
                            )
                        )
                    }
                    !state.loadedOnce && state.loading && state.galleries.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                    visibleGalleries.isEmpty() -> {
                        val activeQuery = state.query.trim()
                        if (activeQuery.isNotEmpty()) {
                            var looseningSuggestions by remember(activeQuery, settings.titleType) {
                                mutableStateOf<List<LucianFilterLooseningSuggestion>>(emptyList())
                            }
                            var typoSuggestion by remember(activeQuery, settings.titleType) {
                                mutableStateOf<Pair<String, String>?>(null)
                            }
                            var totalFavoritesPoolSize by remember(settings.titleType) {
                                mutableIntStateOf(0)
                            }

                            val activeFilterChips = remember(activeQuery) {
                                val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(activeQuery)
                                if (clauses.isNotEmpty()) {
                                    clauses.mapIndexed { idx, clause ->
                                        LucianActiveFilterChip(
                                            key = "fav_q_${idx}_${clause.rawClause}",
                                            label = clause.displayLabel,
                                            onRemove = {
                                                floatInRevealActive = true
                                                viewModel.setFavoriteSearchDraft(clause.remainingQuery, immediate = true)
                                            }
                                        )
                                    }
                                } else {
                                    listOf(
                                        LucianActiveFilterChip(
                                            key = "fav_query_all",
                                            label = "\"$activeQuery\"",
                                            onRemove = {
                                                floatInRevealActive = true
                                                viewModel.setFavoriteSearchDraft("", immediate = true)
                                            }
                                        )
                                    )
                                }
                            }

                            LaunchedEffect(activeQuery, settings.titleType, syncState.lastResult) {
                                val loadedFavorites = runSuspendCatching {
                                    viewModel.container.database.getFavoritesPage(
                                        query = "",
                                        sortByTitle = false,
                                        titleType = settings.titleType,
                                        limit = 5000,
                                        offset = 0
                                    )
                                }.getOrDefault(emptyList())
                                totalFavoritesPoolSize = loadedFavorites.size
                                if (loadedFavorites.isEmpty()) {
                                    looseningSuggestions = emptyList()
                                    typoSuggestion = null
                                    return@LaunchedEffect
                                }
                                val computed = withContext(Dispatchers.Default) {
                                    val candidates = ArrayList<LucianFilterLooseningSuggestion>()
                                    val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(activeQuery)
                                    var addedClauseMatch = false
                                    if (clauses.isNotEmpty()) {
                                        clauses.forEachIndexed { idx, clause ->
                                            val matches = viewModel.container.gallerySearchIndex.searchSummaries(
                                                corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                                                query = clause.remainingQuery,
                                                items = loadedFavorites,
                                                limit = 5000
                                            )
                                            if (matches.isNotEmpty()) {
                                                addedClauseMatch = true
                                                candidates.add(
                                                    LucianFilterLooseningSuggestion(
                                                        key = "drop_fav_q_${idx}_${clause.rawClause}",
                                                        filterLabel = clause.displayLabel,
                                                        predictedCount = matches.size,
                                                        onApply = {
                                                            floatInRevealActive = true
                                                            viewModel.setFavoriteSearchDraft(
                                                                clause.remainingQuery,
                                                                immediate = true
                                                            )
                                                        }
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    if (!addedClauseMatch) {
                                        candidates.add(
                                            LucianFilterLooseningSuggestion(
                                                key = "drop_fav_query_all",
                                                filterLabel = "\"$activeQuery\"",
                                                predictedCount = loadedFavorites.size,
                                                onApply = {
                                                    floatInRevealActive = true
                                                    viewModel.setFavoriteSearchDraft("", immediate = true)
                                                }
                                            )
                                        )
                                    }

                                    var resolvedTypo: Pair<String, String>? = null
                                    val recovery = runSuspendCatching {
                                        OnlineQueryCompiler.buildZeroResultRecovery(
                                            rawQuery = activeQuery,
                                            tagSearchIndex = viewModel.container.tagSearchIndex,
                                            limit = 4
                                        )
                                    }.getOrNull()
                                    if (recovery != null) {
                                        val typoCandidates = LinkedHashSet<String>()
                                        recovery.combinedQuery?.compiledQuery?.let { typoCandidates.add(it) }
                                        recovery.suggestedTags.forEach { typoCandidates.add(it.name) }
                                        for (cand in typoCandidates) {
                                            if (cand.equals(activeQuery, ignoreCase = true)) continue
                                            val hits = viewModel.container.gallerySearchIndex.searchSummaries(
                                                corpusId = PascalGallerySearchIndex.CORPUS_FAVORITES,
                                                query = cand,
                                                items = loadedFavorites,
                                                limit = 5000
                                            )
                                            if (hits.isNotEmpty()) {
                                                resolvedTypo = "Did you mean \"$cand\"? (${hits.size})" to cand
                                                break
                                            }
                                        }
                                    }

                                    val topTwo = candidates
                                        .filter { (it.predictedCount ?: 0) > 0 }
                                        .sortedByDescending { it.predictedCount ?: 0 }
                                        .take(2)
                                    topTwo to resolvedTypo
                                }
                                looseningSuggestions = computed.first
                                typoSuggestion = computed.second
                            }

                            val clearQueryFilter: () -> Unit = {
                                floatInRevealActive = true
                                viewModel.setFavoriteSearchDraft("", immediate = true)
                            }
                            val subtitle = if (looseningSuggestions.isNotEmpty() && totalFavoritesPoolSize > 0) {
                                "0 of $totalFavoritesPoolSize saved favorites match. Remove one filter to reveal matches."
                            } else {
                                "No saved favorites matched \"$activeQuery\"."
                            }
                            LucianEmptySearchRecovery(
                                headline = "No matching favorites",
                                subtitle = subtitle,
                                modifier = Modifier.fillMaxSize(),
                                activeFilters = activeFilterChips,
                                looseningSuggestions = looseningSuggestions,
                                typoSuggestionLabel = typoSuggestion?.first,
                                onApplyTypoSuggestion = typoSuggestion?.second?.let { suggested ->
                                    {
                                        floatInRevealActive = true
                                        viewModel.setFavoriteSearchDraft(suggested, immediate = true)
                                    }
                                },
                                fallbackActionLabel = "Clear Filters",
                                onFallbackAction = clearQueryFilter,
                                secondaryActionLabel = "Search Online for \"$activeQuery\"",
                                onSecondaryAction = { onSearchOnlineQuery(activeQuery) },
                                onResetFilters = if (activeFilterChips.size >= 2) clearQueryFilter else null,
                                bottomPadding = rememberMainShellBottomPadding(extra = 12.dp)
                            )
                        } else {
                            FluentEmptyState(
                                title = "No favorites yet",
                                subtitle = "Tap the heart icon on any gallery, or sync your nhentai account favorites.",
                                modifier = Modifier.fillMaxSize(),
                                emptyKind = FluentEmptyKind.FAVORITES,
                                actionLabel = if (account.canSyncFavorites) "Sync Account Favorites" else null,
                                onAction = if (account.canSyncFavorites) {
                                    { viewModel.triggerFavoriteTwoWaySync() }
                                } else null
                            )
                        }
                    }
                    else -> {
                        val bottomPadding = rememberMainShellBottomPadding(
                            extra = FloatingPagerListClearance
                        )
                        val fastScrollerBottomPadding = rememberMainShellBottomPadding(extra = 126.dp)
                        val favoritePageKey = if (settings.infiniteScrollFavorite) {
                            "${state.loadedQuery}_infinite"
                        } else {
                            "${state.loadedQuery}_${state.loadedPage}"
                        }
                        BookPageTurnStage(
                            pageKey = favoritePageKey,
                            pageDirection = state.pageDirection,
                            isLoadingPage = false,
                            loadingLabel = "Loading...",
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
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
                                    itemsIndexed(
                                        items = uniqueVisibleGalleries,
                                        key = { _, gallery ->
                                            PaginatedFeedKeyPolicy.itemKey(
                                                infiniteScroll = settings.infiniteScrollFavorite,
                                                loadedPage = state.loadedPage,
                                                sortPref = "fav",
                                                languageOrdinal = 0,
                                                queryHash = state.loadedQuery.hashCode(),
                                                galleryId = gallery.id
                                            )
                                        },
                                        contentType = { _, _ -> "gallery_card" }
                                    ) { itemIdx, gallery ->
                                        val itemUndoKey = "fav:${gallery.id}"
                                        val localCover = localCovers[gallery.id]
                                        val savedResume = resumeById[gallery.id] ?: 0
                                        val isSelected = gallery.id in state.selectedIds
                                        val isMaskedForArc = avoidedIds.isNotEmpty() &&
                                            gallery.tags.hasAnyId(avoidedIds) &&
                                            gallery.id !in revealedIds
                                        val cardAnimModifier = if (reduceMotion || (!settings.infiniteScrollFavorite && !hasUndoAnimation)) {
                                            Modifier
                                        } else {
                                            Modifier.animateItem(
                                                fadeInSpec = if (settings.infiniteScrollFavorite && itemUndoKey !in restoredKeys) {
                                                    tween(durationMillis = 220, easing = LucianMotionTokens.Ease)
                                                } else {
                                                    null
                                                },
                                                placementSpec = FavoriteSiblingPlacementSpec,
                                                fadeOutSpec = null
                                            )
                                        }
                                        FluentGalleryCard(
                                            gallery = gallery,
                                            modifier = cardAnimModifier
                                                .lucianUndoableItemMotion(
                                                    itemKey = itemUndoKey,
                                                    exitingKeys = exitingKeys,
                                                    restoredBounceKeys = restoredKeys
                                                )
                                                .lucianStaggeredFloatIn(
                                                    index = itemIdx,
                                                    enabled = floatInRevealActive && itemIdx <= 8
                                                ),
                                            coverModifier = Modifier.onGloballyPositioned { coords ->
                                                if (coords.isAttached) {
                                                    val pos = coords.positionInRoot()
                                                    coverBoundsById[gallery.id] = Rect(
                                                        left = pos.x,
                                                        top = pos.y,
                                                        right = pos.x + coords.size.width.toFloat(),
                                                        bottom = pos.y + coords.size.height.toFloat()
                                                    )
                                                }
                                            },
                                            showTitles = settings.showTitles,
                                            enableSharedCover = !state.selectionMode,
                                            enableSelection = true,
                                            selectionMode = state.selectionMode,
                                            selected = isSelected,
                                            isDownloaded = localCover != null,
                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                            resumePage = savedResume,
                                            isHiddenForPeek = cardBackdropState.isPeekingCard(gallery.id) ||
                                                contextMenuTarget?.matchesCard(gallery.id) == true,
                                            onResumeClick = {
                                                if (searchOpen) onCloseSearch()
                                                val lp = viewModel.container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                    ?: gallery.localFolderPath
                                                onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                            },
                                            onLongClickWithBounds = if (!state.selectionMode) {
                                                { bounds ->
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    val lp = viewModel.container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    contextMenuTarget = GalleryContextMenuTarget(
                                                        gallery = gallery,
                                                        anchorBoundsInRoot = bounds,
                                                        localPath = lp,
                                                        isDownloaded = localCover != null,
                                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                        isFavorite = true,
                                                        resumePage = savedResume,
                                                        canSelectMultiple = true,
                                                        onSelectMultiple = { viewModel.toggleFavoriteSelection(gallery.id) },
                                                        showTitles = settings.showTitles,
                                                        destructiveLabel = "Remove from Favorites",
                                                        onDestructiveActionWithCoverRect = { fallbackRect ->
                                                            requestConfirmSingleRemove(gallery, fallbackRect)
                                                        },
                                                        onConfirmUnfavorite = { targetGallery, fallbackRect ->
                                                            requestConfirmSingleRemove(targetGallery, fallbackRect)
                                                        },
                                                        isArcMasked = isMaskedForArc
                                                    )
                                                }
                                            } else null,
                                            onLongClick = if (state.selectionMode) {
                                                {
                                                    viewModel.toggleFavoriteSelection(gallery.id)
                                                    viewModel.extendFavoriteSelectionBetweenBounds()
                                                }
                                            } else null,
                                            onClick = {
                                                if (state.selectionMode) {
                                                    viewModel.toggleFavoriteSelection(gallery.id)
                                                } else {
                                                    if (searchOpen) onCloseSearch()
                                                    onOpenGallery(gallery)
                                                }
                                            }
                                        )
                                    }
                                    if (settings.infiniteScrollFavorite && (state.appendingNextPage || state.appendErrorMessage != null)) {
                                        item(
                                            key = "fav_infinite_footer",
                                            span = { GridItemSpan(maxLineSpan) },
                                            contentType = "infinite_footer"
                                        ) {
                                            FluentInfiniteScrollFooter(
                                                loading = state.appendingNextPage,
                                                nextPage = state.page + 1,
                                                totalPages = state.totalPages,
                                                errorMessage = state.appendErrorMessage,
                                                onRetry = {
                                                    viewModel.loadFavorites(
                                                        page = state.page + 1,
                                                        query = state.query,
                                                        append = true,
                                                        scrollToTop = false
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                                FluentGridFastScroller(
                                    gridState = gridState,
                                    itemCount = uniqueVisibleGalleries.size,
                                    bottomPadding = fastScrollerBottomPadding,
                                    bubbleLabelForIndex = { idx ->
                                        uniqueVisibleGalleries.getOrNull(idx)?.title?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
                                    },
                                    modifier = Modifier.align(Alignment.CenterEnd)
                                )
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
                onReadNow = { gId, page, lp ->
                    if (searchOpen) onCloseSearch()
                    onOpenReaderDirect(gId, page, lp)
                },
                onOpenDetail = { g ->
                    if (searchOpen) onCloseSearch()
                    onOpenGallery(g)
                },
                onFindSimilar = onOpenRelated,
                onSearchArtist = { q, _ -> onSearchOnlineQuery(q) },
                onFavoriteChanged = { gId, nowFav ->
                    if (!nowFav) {
                        viewModel.removeFavoriteInMemory(gId)
                        if (!settings.infiniteScrollFavorite) {
                            viewModel.loadFavorites(page = state.page, query = state.query, scrollToTop = false)
                        }
                    } else {
                        viewModel.refreshFavoriteIdsSet()
                        val targetPage = if (settings.infiniteScrollFavorite) 1 else state.page
                        viewModel.loadFavorites(page = targetPage, query = state.query, scrollToTop = false)
                    }
                },
                bottomSafeInset = FluentBottomBarContentClearance + navBarInset
            )
        }
    }

    if (showSyncSheet) {
        FavoriteSyncSheet(
            loggedIn = account.canSyncFavorites,
            syncing = syncState.running,
            statusMessage = syncStatusText,
            onDismiss = { showSyncSheet = false },
            onRunTwoWaySync = { viewModel.triggerFavoriteTwoWaySync() }
        )
    }

    if (showRemoveSelectedConfirm && state.selectedIds.isNotEmpty()) {
        val count = state.selectedIds.size
        ConfirmActionSheet(
            title = "Remove Selected Favorites",
            message = "Remove $count selected ${if (count == 1) "gallery" else "galleries"} from Favorites? Downloaded offline files will not be deleted.",
            confirmLabel = "Remove ($count)",
            destructive = true,
            onDismiss = {
                showRemoveSelectedConfirm = false
                pendingBatchRemoveSnapshots = emptyList()
            },
            onConfirm = {
                val selectedIdsSnapshot = state.selectedIds.toList()
                val singleSelectedTitle = if (selectedIdsSnapshot.size == 1) {
                    visibleGalleries.firstOrNull { it.id == selectedIdsSnapshot.first() }?.title
                } else {
                    null
                }
                val snapshots = pendingBatchRemoveSnapshots
                showRemoveSelectedConfirm = false
                pendingBatchRemoveSnapshots = emptyList()
                if (flyingArcController != null && snapshots.isNotEmpty()) {
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.rect,
                        coverModel = first.coverModel,
                        isMasked = first.isMasked,
                        targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
                    )
                    if (snapshots.size > 1) {
                        scope.launch {
                            for (idx in 1 until snapshots.size) {
                                delay(55L)
                                val snap = snapshots[idx]
                                flyingArcController.launchArc(
                                    sourceRectInRoot = snap.rect,
                                    coverModel = snap.coverModel,
                                    isMasked = snap.isMasked,
                                    targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
                                )
                            }
                        }
                    }
                }
                if (undoController != null && selectedIdsSnapshot.isNotEmpty()) {
                    viewModel.clearFavoriteSelection()
                    val keys = selectedIdsSnapshot.mapTo(LinkedHashSet(selectedIdsSnapshot.size)) { id ->
                        "fav:$id"
                    }
                    val description = if (selectedIdsSnapshot.size == 1) {
                        singleSelectedTitle?.takeIf { it.isNotBlank() }?.let { "Removed \"$it\" from Favorites" }
                            ?: "Removed 1 favorite"
                    } else {
                        "Removed ${selectedIdsSnapshot.size} favorites"
                    }
                    undoController.stageDelete(
                        scopeKey = "favorite",
                        itemKeys = keys,
                        description = description,
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            for (id in selectedIdsSnapshot) {
                                viewModel.container.galleryDetailCache.updateBadges(
                                    galleryId = id,
                                    isFavorite = false
                                )
                                viewModel.removeFavoriteInMemory(id)
                            }
                            viewModel.container.database.removeFavorites(selectedIdsSnapshot)
                            viewModel.refreshFavoriteIdsSet()
                            val latestState = viewModel.favoriteState.value
                            val isInfinite = viewModel.container.settingsStore.current.infiniteScrollFavorite
                            if (!isInfinite || latestState.galleries.isEmpty()) {
                                viewModel.loadFavorites(
                                    page = if (isInfinite) 1 else latestState.page,
                                    query = latestState.query,
                                    scrollToTop = false
                                )
                            }
                            try {
                                viewModel.container.favoriteSyncEngine.enqueueBatchFavoriteIntents(
                                    galleryIds = selectedIdsSnapshot,
                                    favorite = false
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                    )
                } else {
                    viewModel.removeSelectedFavorites()
                }
            }
        )
    }

    if (pendingSingleRemoveGallery != null) {
        val targetGallery = pendingSingleRemoveGallery!!
        ConfirmActionSheet(
            title = "Remove from Favorites",
            message = "Remove \"${targetGallery.title}\" from Favorites? Downloaded offline files will not be deleted.",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = {
                pendingSingleRemoveGallery = null
                pendingSingleRemoveSnapshot = null
            },
            onConfirm = {
                val snap = pendingSingleRemoveSnapshot
                pendingSingleRemoveGallery = null
                pendingSingleRemoveSnapshot = null
                if (snap != null) {
                    stageSingleFavoriteRemoveWithUndo(targetGallery, snap)
                } else {
                    stageSingleFavoriteRemoveWithUndo(
                        targetGallery,
                        FavoriteCoverArcSnapshot(
                            rect = Rect.Zero,
                            coverModel = localCovers[targetGallery.id]?.takeIf { it.isNotEmpty() }
                                ?: targetGallery.thumbnailUrl,
                            isMasked = avoidedIds.isNotEmpty() &&
                                targetGallery.tags.hasAnyId(avoidedIds) &&
                                targetGallery.id !in revealedIds
                        )
                    )
                }
            }
        )
    }

    if (showDownloadAllConfirm) {
        val alreadySavedCount = remember(state.galleries, localCovers) {
            localCovers.size
        }
        ConfirmActionSheet(
            title = "Download All Favorites?",
            message = "Queue all ${state.totalCount} favorite galleries that are not already saved offline ($alreadySavedCount total offline items on device)? Downloads run sequentially in the background queue.",
            confirmLabel = "Queue Favorites",
            destructive = false,
            onDismiss = { showDownloadAllConfirm = false },
            onConfirm = {
                showDownloadAllConfirm = false
                launchStaggeredDownloadArcs(visibleGalleries)
                viewModel.downloadAllFavorites()
            }
        )
    }
}
