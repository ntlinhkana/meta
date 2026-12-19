package com.kana.meta.ui.screens.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_meta_download
import com.kana.meta.resources.ic_select_all
import com.kana.meta.resources.ic_shuffle
import com.kana.meta.resources.ic_sync
import com.kana.meta.ui.components.BookPageTurnStage
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.FavoriteSyncSheet
import com.kana.meta.ui.components.FloatingPagerListClearance
import com.kana.meta.ui.components.FluentBottomBarContentClearance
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
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.lucianUndoableItemMotion
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.collectAsStateWhenActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun FavoriteTab(
    viewModel: MainShellViewModel,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenRandomFavorite: (Int) -> Unit,
    onOpenGalleryById: (Int) -> Unit = {},
    onOpenReaderDirect: (Int, Int, String?) -> Unit = { _, _, _ -> },
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenRelated: ((Int, String) -> Unit)? = null,
    onCardPeekActiveChanged: (Boolean) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    searchFocusNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val reduceMotion = com.kana.meta.ui.theme.LocalReduceMotion.current
    val flyingArcController = LocalFlyingArcController.current
    val undoController = LocalLucianUndoController.current
    val isTabActive = LocalTabActive.current
    val shellBridge = LocalShellOverlayBridge.current
    val cardBackdropState = rememberContentBackdropState()
    val state by viewModel.favoriteState.collectAsState()
    val pendingHiddenKeys by remember(undoController) {
        derivedStateOf {
            undoController?.hiddenKeys.orEmpty()
        }
    }
    val exitingKeys by remember(undoController) {
        derivedStateOf {
            undoController?.exitingKeys.orEmpty()
        }
    }
    val restoredKeys by remember(undoController) {
        derivedStateOf {
            undoController?.restoredBounceKeys.orEmpty()
        }
    }
    val cardBoundsInRoot = remember { mutableStateMapOf<Int, Rect>() }
    val visibleGalleries = remember(state.galleries, pendingHiddenKeys) {
        if (pendingHiddenKeys.isEmpty()) {
            state.galleries
        } else {
            state.galleries.filterNot { "fav:${it.id}" in pendingHiddenKeys }
        }
    }
    var pendingSingleRemoveGallery by remember { mutableStateOf<GallerySummary?>(null) }
    var pendingSingleRemoveRect by remember { mutableStateOf(Rect.Zero) }
    var floatInRevealActive by remember { mutableStateOf(false) }

    LaunchedEffect(floatInRevealActive, visibleGalleries.isNotEmpty()) {
        if (floatInRevealActive && visibleGalleries.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }
    var pendingSingleRemoveCover by remember { mutableStateOf<String?>(null) }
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
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val syncState by viewModel.container.favoriteSyncEngine.state.collectAsState()
    val account by viewModel.container.loginManager.accountState.collectAsState()
    val offlineRecords = viewModel.container.localLibraryIndex.records.collectAsStateWhenActive(isTabActive)
    val resumeById = viewModel.container.resumePagesById.collectAsStateWhenActive(isTabActive)
    val favScrollCommand by viewModel.favoriteScrollCommand.collectAsState()
    val scope = rememberCoroutineScope()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandFavorite else settings.colPortFavorite).coerceIn(1, 6)
    val lookaheadCount = maxOf(8, columns * 3)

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

    val searchDraft by viewModel.favoriteSearchDraft.collectAsState()
    var showSyncSheet by remember { mutableStateOf(false) }
    var showRemoveConfirm by remember { mutableStateOf(false) }
    var showDownloadAllConfirm by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }
    val pageKey = if (settings.infiniteScrollFavorite) "${state.query}_inf" else "${state.query}_${state.page}"
    val gridState = rememberDeterministicGridState(
        tracker = viewModel.favoriteScrollTracker,
        command = favScrollCommand,
        datasetVersion = pageKey
    )

    LaunchedEffect(state.loading, state.loadedOnce) {
        if (!state.loadedOnce && state.loading) {
            delay(160L)
            showColdShimmer = !state.loadedOnce && state.loading
        } else {
            showColdShimmer = false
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
                val pendingSuffix = if (syncState.pendingCount > 0) " (${syncState.pendingCount} queued)" else ""
                "Synced: +${r.downloaded} pulled, +${r.uploaded} pushed$pendingSuffix"
            }
            syncState.pendingCount > 0 ->
                "${syncState.pendingCount} offline favorite change(s) queued for sync"
            else -> ""
        }
    }

    LaunchedEffect(gridState, isTabActive) {
        if (!isTabActive) return@LaunchedEffect
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = viewModel.favoriteScrollTracker.currentIndex
        var prevOffset = viewModel.favoriteScrollTracker.currentOffset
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
                viewModel.setSearchFabVisible(controller.isVisible)
            }
    }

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
                if (state.selectionMode) {
                    FluentTopBar(
                        title = "${state.selectedIds.size} selected",
                        onBack = { viewModel.clearFavoriteSelection() },
                        actions = {
                            if (state.selectedIds.size >= 2) {
                                Surface(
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
                                iconRes = Res.drawable.ic_select_all,
                                contentDescription = "Select all visible",
                                onClick = { viewModel.selectAllVisibleFavorites() }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_meta_download,
                                contentDescription = "Download selected favorites",
                                onClick = { viewModel.downloadSelectedFavorites() }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_delete,
                                contentDescription = "Remove selected favorites",
                                tint = fluent.danger,
                                onClick = { showRemoveConfirm = true }
                            )
                        }
                    )
                } else {
                    FluentTopBar(
                        title = "Favorites",
                        subtitle = if (state.totalCount > 0) "${state.totalCount} saved" else null,
                        actions = {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_shuffle,
                                contentDescription = "Random favorite",
                                onClick = {
                                    scope.launch {
                                        val id = viewModel.pickRandomFavoriteId()
                                        if (id != null) {
                                            onOpenRandomFavorite(id)
                                        } else {
                                            viewModel.showToast("No favorites yet")
                                        }
                                    }
                                }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_meta_download,
                                contentDescription = "Download all favorites",
                                onClick = { showDownloadAllConfirm = true }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_sync,
                                contentDescription = "Sync favorites",
                                onClick = { showSyncSheet = true }
                            )
                        }
                    )
                }

                FluentExpandableSection(visible = !searchOpen && !state.selectionMode && state.query.isNotBlank()) {
                    ShellActiveFilterPill(
                        query = state.query,
                        onEdit = onOpenSearch,
                        onClear = { viewModel.setFavoriteSearchDraft("", immediate = true) }
                    )
                }

                val directCodeId = remember(searchOpen, searchDraft) {
                    if (searchOpen) GalleryCodeJumpPolicy.parseDirectGalleryCode(searchDraft) else null
                }
                DirectGalleryCodeBanner(
                    galleryId = directCodeId,
                    onOpenGalleryById = { id ->
                        if (searchOpen) onCloseSearch()
                        onOpenGalleryById(id)
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = syncState.running || syncStatusText.isNotBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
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
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (syncState.errorMessage != null) {
                                TextButton(onClick = { viewModel.triggerFavoriteTwoWaySync() }) {
                                    Text("Retry")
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
            modifier = Modifier.fillMaxSize()
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .recordAndSoftenContentBackdrop(
                    backdropState = activeBackdropState,
                    active = anyOverlayActive,
                    blurRadius = contentBlurRadius,
                    canvasColor = fluent.canvas,
                    recordBackdrop = contextMenuTarget != null,
                    onBoundsInRootChanged = { rect ->
                        if (isTabActive) {
                            shellBridge?.activeTabContentBoundsInRoot = rect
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
                state.galleries.isEmpty() -> {
                    val activeQuery = state.query.trim()
                    if (activeQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = rememberMainShellBottomPadding(extra = 12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            LucianEmptySearchRecovery(
                                title = "No matching favorites",
                                subtitle = "No saved favorite matched \"$activeQuery\". Remove the filter or run an online search.",
                                activeFilters = listOf(
                                    LucianActiveFilterChip(
                                        key = "fav_query",
                                        label = "Search: $activeQuery",
                                        onRemove = {
                                            floatInRevealActive = true
                                            viewModel.setFavoriteSearchDraft("", immediate = true)
                                        }
                                    )
                                ),
                                onClearAll = {
                                    floatInRevealActive = true
                                    viewModel.setFavoriteSearchDraft("", immediate = true)
                                },
                                clearAllLabel = "Clear Filter",
                                secondaryActionLabel = if (onSearchOnlineQuery != null) "Search Online" else null,
                                onSecondaryAction = if (onSearchOnlineQuery != null) {
                                    { onSearchOnlineQuery(activeQuery) }
                                } else null
                            )
                        }
                    } else {
                        FluentEmptyState(
                            title = "No favorites yet",
                            subtitle = "Tap the heart icon on any gallery, or sync your nhentai account favorites.",
                            modifier = Modifier.fillMaxSize(),
                            emptyKind = FluentEmptyKind.FAVORITES,
                            actionLabel = if (account.canSyncFavorites) "Sync Account Favorites" else null,
                            onAction = if (account.canSyncFavorites) {
                                { viewModel.triggerFavoriteTwoWaySync() }
                            } else null,
                            bottomPadding = rememberMainShellBottomPadding(extra = 12.dp)
                        )
                    }
                }
                else -> {
                    val bottomPadding = rememberMainShellBottomPadding(
                        extra = FloatingPagerListClearance
                    )
                    BookPageTurnStage(
                        pageKey = pageKey,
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
                                itemsIndexed(visibleGalleries, key = { _, it -> it.id }, contentType = { _, _ -> "gallery_card" }) { itemIdx, gallery ->
                                    val offlineRec = offlineRecords[gallery.id]
                                    val savedResume = resumeById[gallery.id] ?: 0
                                    val isSelected = gallery.id in state.selectedIds
                                    val itemUndoKey = "fav:${gallery.id}"
                                    val coverForArc = offlineRec?.coverFile?.toString() ?: gallery.thumbnailUrl
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        modifier = Modifier
                                            .lucianStaggeredFloatIn(
                                                index = itemIdx,
                                                enabled = floatInRevealActive && itemIdx <= 8
                                            )
                                            .lucianUndoableItemMotion(
                                                itemKey = itemUndoKey,
                                                exitingKeys = exitingKeys,
                                                restoredBounceKeys = restoredKeys
                                            )
                                            .onGloballyPositioned { coords ->
                                                if (coords.isAttached) {
                                                    val pos = coords.positionInRoot()
                                                    cardBoundsInRoot[gallery.id] = Rect(
                                                        left = pos.x,
                                                        top = pos.y,
                                                        right = pos.x + coords.size.width.toFloat(),
                                                        bottom = pos.y + coords.size.height.toFloat()
                                                    )
                                                }
                                            },
                                        showTitles = settings.showTitles,
                                        selectionMode = state.selectionMode,
                                        selected = isSelected,
                                        isDownloaded = offlineRec != null,
                                        localCoverPath = offlineRec?.coverFile?.toString(),
                                        resumePage = savedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id) == true,
                                        onResumeClick = {
                                            if (searchOpen) onCloseSearch()
                                            val lp = offlineRec?.directory?.toString()
                                            onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                        },
                                        onClick = {
                                            if (state.selectionMode) {
                                                viewModel.toggleFavoriteSelection(gallery.id)
                                            } else {
                                                if (searchOpen) onCloseSearch()
                                                onOpenGallery(gallery)
                                            }
                                        },
                                        onLongClickWithBounds = if (!state.selectionMode) {
                                            { bounds ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val lp = offlineRec?.directory?.toString() ?: gallery.localFolderPath
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = gallery,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = lp,
                                                    isDownloaded = offlineRec != null,
                                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                                    isFavorite = true,
                                                    resumePage = savedResume,
                                                    canSelectMultiple = true,
                                                    onSelectMultiple = { viewModel.toggleFavoriteSelection(gallery.id) },
                                                    showTitles = settings.showTitles,
                                                    destructiveLabel = "Remove Favorite",
                                                    isArcMasked = false,
                                                    onDestructiveActionWithCoverRect = { fallbackRect ->
                                                        pendingSingleRemoveGallery = gallery
                                                        pendingSingleRemoveRect = fallbackRect.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: cardBoundsInRoot[gallery.id]
                                                            ?: bounds
                                                        pendingSingleRemoveCover = coverForArc
                                                    },
                                                    onConfirmUnfavorite = { targetGallery, fallbackRect ->
                                                        pendingSingleRemoveGallery = targetGallery
                                                        pendingSingleRemoveRect = fallbackRect.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: cardBoundsInRoot[targetGallery.id]
                                                            ?: bounds
                                                        pendingSingleRemoveCover = coverForArc
                                                    }
                                                )
                                            }
                                        } else null,
                                        onLongClick = if (state.selectionMode) {
                                            {
                                                viewModel.toggleFavoriteSelection(gallery.id)
                                                viewModel.extendFavoriteSelectionBetweenBounds()
                                            }
                                        } else null
                                    )
                                }
                                if (settings.infiniteScrollFavorite && (state.appendingNextPage || state.appendErrorMessage != null)) {
                                    item(
                                        key = "favorite_infinite_footer",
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
                                itemCount = state.galleries.size,
                                bottomPadding = bottomPadding,
                                bubbleLabelForIndex = { idx ->
                                    state.galleries.getOrNull(idx)?.title?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
                                },
                                modifier = Modifier.align(Alignment.CenterEnd)
                            )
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
            onReadNow = { gId, page, lp ->
                if (searchOpen) onCloseSearch()
                onOpenReaderDirect(gId, page, lp)
            },
            onOpenDetail = { g ->
                if (searchOpen) onCloseSearch()
                onOpenGallery(g)
            },
            onFindSimilar = onOpenRelated,
            onSearchArtist = if (onSearchOnlineQuery != null) {
                { q, _ -> onSearchOnlineQuery(q) }
            } else null,
            onFavoriteChanged = { gId, nowFav ->
                if (!nowFav) {
                    viewModel.removeFavoriteInMemory(gId)
                } else {
                    viewModel.refreshFavoriteIdsSet()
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

    if (showRemoveConfirm) {
        val selectedIdsSnapshot = state.selectedIds.toList()
        ConfirmActionSheet(
            title = "Remove Favorites",
            message = "Remove ${selectedIdsSnapshot.size} selected gallery(ies) from Favorites?",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { showRemoveConfirm = false },
            onConfirm = {
                showRemoveConfirm = false
                if (flyingArcController != null && selectedIdsSnapshot.isNotEmpty()) {
                    val snapshots = selectedIdsSnapshot.take(LucianFlyingArcController.MAX_CONCURRENT_ARCS).map { id ->
                        val g = visibleGalleries.firstOrNull { it.id == id }
                        val cover = offlineRecords[id]?.coverFile?.toString() ?: g?.thumbnailUrl
                        Triple(cardBoundsInRoot[id] ?: Rect.Zero, cover, false)
                    }
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.first,
                        coverModel = first.second,
                        isMasked = first.third,
                        targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
                    )
                    if (snapshots.size > 1) {
                        scope.launch {
                            for (idx in 1 until snapshots.size) {
                                delay(55L)
                                val snap = snapshots[idx]
                                flyingArcController.launchArc(
                                    sourceRectInRoot = snap.first,
                                    coverModel = snap.second,
                                    isMasked = snap.third,
                                    targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
                                )
                            }
                        }
                    }
                }
                if (undoController != null && selectedIdsSnapshot.isNotEmpty()) {
                    viewModel.clearFavoriteSelection()
                    val keys = selectedIdsSnapshot.mapTo(LinkedHashSet(selectedIdsSnapshot.size)) { id -> "fav:$id" }
                    val singleTitle = if (selectedIdsSnapshot.size == 1) {
                        visibleGalleries.firstOrNull { it.id == selectedIdsSnapshot.first() }?.title
                    } else {
                        null
                    }
                    val description = if (selectedIdsSnapshot.size == 1) {
                        singleTitle?.takeIf { it.isNotBlank() }?.let { "Removed \"$it\" from Favorites" }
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

    pendingSingleRemoveGallery?.let { targetGallery ->
        ConfirmActionSheet(
            title = "Remove from Favorites",
            message = "Remove \"${targetGallery.title}\" from Favorites? Downloaded offline files will not be deleted.",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = {
                pendingSingleRemoveGallery = null
                pendingSingleRemoveRect = Rect.Zero
                pendingSingleRemoveCover = null
            },
            onConfirm = {
                val rect = pendingSingleRemoveRect
                val cover = pendingSingleRemoveCover
                pendingSingleRemoveGallery = null
                pendingSingleRemoveRect = Rect.Zero
                pendingSingleRemoveCover = null
                flyingArcController?.launchArc(
                    sourceRectInRoot = rect,
                    coverModel = cover,
                    isMasked = false,
                    targetKind = FlyingArcTargetKind.FAVORITE_REMOVE
                )
                if (undoController != null) {
                    val label = targetGallery.title.takeIf { it.isNotBlank() }
                        ?.let { "Removed \"$it\" from Favorites" }
                        ?: "Removed from Favorites"
                    undoController.stageDelete(
                        scopeKey = "favorite",
                        itemKeys = setOf("fav:${targetGallery.id}"),
                        description = label,
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            viewModel.container.galleryDetailCache.updateBadges(
                                galleryId = targetGallery.id,
                                isFavorite = false
                            )
                            viewModel.removeFavoriteInMemory(targetGallery.id)
                            viewModel.container.database.removeFavorite(targetGallery.id)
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
                                    galleryIds = listOf(targetGallery.id),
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
                        galleryId = targetGallery.id,
                        nextFavorite = false,
                        onCompleted = { nowFav ->
                            if (!nowFav) {
                                viewModel.removeFavoriteInMemory(targetGallery.id)
                            }
                        }
                    )
                }
            }
        )
    }

    if (showDownloadAllConfirm) {
        ConfirmActionSheet(
            title = "Download All Favorites",
            message = "Queue all synced favorites for offline download?",
            confirmLabel = "Download All",
            destructive = false,
            onDismiss = { showDownloadAllConfirm = false },
            onConfirm = { viewModel.downloadAllFavorites() }
        )
    }
}
