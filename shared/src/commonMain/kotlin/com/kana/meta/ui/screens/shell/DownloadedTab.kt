package com.kana.meta.ui.screens.shell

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryFilterState
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.LibraryShelfPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_archive
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_open_in_new
import com.kana.meta.resources.ic_pause
import com.kana.meta.resources.ic_pdf
import com.kana.meta.resources.ic_play
import com.kana.meta.resources.ic_refresh
import com.kana.meta.resources.ic_select_all
import com.kana.meta.resources.ic_sort
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.FluentBottomBarContentClearance
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.LibraryFilterGroupDisplaySheet
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.MetaIcons
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.lucianAnimateGridItem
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
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.collectAsStateWhenActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun DownloadedTab(
    viewModel: MainShellViewModel,
    isActiveTab: Boolean,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenOriginalGallery: (Int) -> Unit,
    onOpenReaderDirect: (Int, Int, String?) -> Unit = { _, _, _ -> },
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenRelated: ((Int, String) -> Unit)? = null,
    onCardPeekActiveChanged: (Boolean) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    searchFocusNonce: Int = 0,
    externalOpenStudioNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val flyingArcController = LocalFlyingArcController.current
    val undoController = LocalLucianUndoController.current
    val pendingHiddenKeys by remember(undoController) {
        derivedStateOf { undoController?.hiddenKeys.orEmpty() }
    }
    val exitingKeys by remember(undoController) {
        derivedStateOf { undoController?.exitingKeys.orEmpty() }
    }
    val restoredKeys by remember(undoController) {
        derivedStateOf { undoController?.restoredBounceKeys.orEmpty() }
    }
    var floatInRevealActive by remember { mutableStateOf(false) }
    var committingPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    val coverBoundsByPath = remember { HashMap<String, Rect>() }
    val tabOverlayActive = LocalTabActive.current && isActiveTab
    val shellBridge = LocalShellOverlayBridge.current
    val cardBackdropState = rememberContentBackdropState()
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var pendingSingleDeleteItem by remember { mutableStateOf<LocalGalleryItem?>(null) }
    var pendingSingleDeleteRect by remember { mutableStateOf(Rect.Zero) }
    var pendingSingleDeleteCover by remember { mutableStateOf<Any?>(null) }
    var statusTargetItem by remember { mutableStateOf<LocalGalleryItem?>(null) }
    var availableStatuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var currentTargetStatusName by remember { mutableStateOf<String?>(null) }
    val shellFabMenuOnThisTab = tabOverlayActive && shellBridge?.searchFabMenuActive == true
    val anyOverlayActive = contextMenuTarget != null || shellFabMenuOnThisTab
    val activeBackdropState = if (shellFabMenuOnThisTab && shellBridge != null) {
        shellBridge.searchFabBackdropState
    } else {
        cardBackdropState
    }
    val contentBlurRadius = if (shellFabMenuOnThisTab) 18.dp else 22.dp
    val navBarInset = rememberMainShellNavBarInset()
    val favIdsSet = viewModel.favoriteIdsSet.collectAsStateWhenActive(isActiveTab)
    val state by viewModel.downloadedState.collectAsState()
    val downScrollCommand by viewModel.downloadedScrollCommand.collectAsState()
    val resumeById = viewModel.container.resumePagesById.collectAsStateWhenActive(isActiveTab)
    val archiveResumeByPath = viewModel.container.archiveResumeStore.pagesByPath.collectAsStateWhenActive(isActiveTab)
    val activeDownloadsMap = viewModel.container.downloadRepository.downloads.collectAsStateWhenActive(isActiveTab)
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val isLandscape = rememberIsLandscape()
    val rawColumns = (if (isLandscape) settings.colLandDownload else settings.colPortDownload).coerceIn(1, 6)
    val columns = if (settings.libraryDisplayMode == LibraryDisplayMode.DETAILED_LIST) 1 else rawColumns

    val activeDownloads = remember(activeDownloadsMap) {
        activeDownloadsMap.values
            .filter {
                it.status == DownloadStatus.NOT_STARTED ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PAUSED
            }
            .sortedWith(compareBy<ActiveDownloadState> { it.queueOrder }.thenBy { it.galleryId })
    }

    val searchDraft by viewModel.downloadedSearchDraft.collectAsState()
    var showSortSheet by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }

    LaunchedEffect(tabOverlayActive) {
        if (!tabOverlayActive) contextMenuTarget = null
    }
    LaunchedEffect(contextMenuTarget != null, tabOverlayActive) {
        onCardPeekActiveChanged(contextMenuTarget != null)
        if (tabOverlayActive && contextMenuTarget != null) {
            shellBridge?.dismissActiveCardPeek = { contextMenuTarget = null }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            onCardPeekActiveChanged(false)
            shellBridge?.dismissActiveCardPeek = null
        }
    }
    LaunchedEffect(externalOpenStudioNonce) {
        if (externalOpenStudioNonce > 0) {
            showSortSheet = true
        }
    }
    LaunchedEffect(statusTargetItem) {
        val target = statusTargetItem ?: return@LaunchedEffect
        availableStatuses = viewModel.container.database.getAllStatuses()
        currentTargetStatusName = if (target.id > 0) {
            viewModel.container.database.getStatusForGallery(target.id)?.name
        } else {
            null
        }
    }
    val gridState = rememberDeterministicGridState(
        tracker = viewModel.downloadedScrollTracker,
        command = downScrollCommand,
        datasetVersion = state.items
    )

    LaunchedEffect(state.loading, state.loadedOnce) {
        if (!state.loadedOnce && state.loading) {
            delay(160L)
            showColdShimmer = !state.loadedOnce && state.loading
        } else {
            showColdShimmer = false
        }
    }

    LaunchedEffect(gridState, isActiveTab) {
        if (!isActiveTab) return@LaunchedEffect
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = viewModel.downloadedScrollTracker.currentIndex
        var prevOffset = viewModel.downloadedScrollTracker.currentOffset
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .renderTopChromeAboveSharedCover(enabled = tabOverlayActive, zIndex = 2f)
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
                        title = "${state.selectedPaths.size} selected",
                        onBack = { viewModel.clearDownloadedSelection() },
                        actions = {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_select_all,
                                contentDescription = "Select all",
                                size = 40.dp,
                                iconSize = 20.dp,
                                onClick = { viewModel.selectAllDownloaded() }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_pdf,
                                contentDescription = "Export PDF",
                                size = 40.dp,
                                iconSize = 20.dp,
                                onClick = { viewModel.exportSelectedDownloaded(asPdf = true) }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_archive,
                                contentDescription = "Export ZIP",
                                size = 40.dp,
                                iconSize = 20.dp,
                                onClick = { viewModel.exportSelectedDownloaded(asPdf = false) }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_delete,
                                contentDescription = "Delete selected",
                                tint = fluent.danger,
                                size = 40.dp,
                                iconSize = 20.dp,
                                onClick = { showDeleteConfirm = true }
                            )
                        }
                    )
                    if (state.selectedPaths.size >= 2) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${state.selectedPaths.size} of ${state.items.size} offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.extendDownloadedSelectionBetweenBounds() },
                                shape = RoundedCornerShape(10.dp),
                                color = fluent.accentContainer,
                                border = BorderStroke(1.dp, fluent.accent)
                            ) {
                                Text(
                                    text = "Range",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                } else {
                    val activeFilterBadgeCount = state.filterState.activeChipCount
                    FluentTopBar(
                        title = "Downloaded",
                        subtitle = buildString {
                            if (state.filterState.isActive && state.totalUnfilteredCount > 0) {
                                append("${state.items.size}/${state.totalUnfilteredCount} shown")
                            } else {
                                append("${state.items.size} offline")
                            }
                            if (activeDownloads.isNotEmpty()) {
                                append(" · ${activeDownloads.size} active")
                            }
                        },
                        actions = {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_sort,
                                contentDescription = if (activeFilterBadgeCount > 0) {
                                    "Filter, group & display ($activeFilterBadgeCount active)"
                                } else {
                                    "Filter, group & display"
                                },
                                tint = if (state.filterState.isActive || settings.libraryGroupBy != LibraryGroupBy.NONE) {
                                    fluent.accent
                                } else {
                                    fluent.textPrimary
                                },
                                onClick = { showSortSheet = true }
                            )
                        }
                    )
                }

                if (!state.selectionMode && (state.filterState.isActive || settings.libraryGroupBy != LibraryGroupBy.NONE)) {
                    ActiveLibraryFilterSummaryStrip(
                        filterState = state.filterState,
                        groupBy = settings.libraryGroupBy,
                        shownCount = state.items.size,
                        totalCount = state.totalUnfilteredCount,
                        onOpenStudio = { showSortSheet = true },
                        onClear = {
                            viewModel.updateDownloadedFilter(LibraryFilterState.EMPTY)
                            viewModel.container.settingsStore.setLibraryGroupBy(LibraryGroupBy.NONE)
                        }
                    )
                }

                FluentExpandableSection(visible = !searchOpen && !state.selectionMode && state.query.isNotBlank()) {
                    ShellActiveFilterPill(
                        query = state.query,
                        onEdit = onOpenSearch,
                        onClear = { viewModel.setDownloadedSearchDraft("", immediate = true) }
                    )
                }

                val directCodeId = remember(searchOpen, state.selectionMode, searchDraft) {
                    if (searchOpen && !state.selectionMode) {
                        GalleryCodeJumpPolicy.parseDirectGalleryCode(searchDraft)
                    } else {
                        null
                    }
                }
                DirectGalleryCodeBanner(
                    galleryId = directCodeId,
                    onOpenGalleryById = { id ->
                        if (searchOpen) onCloseSearch()
                        onOpenOriginalGallery(id)
                    }
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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
                        if (tabOverlayActive) {
                            shellBridge?.activeTabContentBoundsInRoot = rect
                        }
                    }
                )
                .inlineSearchContentDismiss(
                    searchOpen = searchOpen && !state.selectionMode,
                    queryIsBlank = searchDraft.isBlank(),
                    onCollapseBlankSearch = onCloseSearch
                )
        ) {
            when {
                !state.loadedOnce && showColdShimmer && state.items.isEmpty() && activeDownloads.isEmpty() -> {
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
                !state.loadedOnce && state.loading && state.items.isEmpty() && activeDownloads.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                state.items.isEmpty() && activeDownloads.isEmpty() -> {
                    val hasActiveConstraints = state.filterState.isActive ||
                        state.query.isNotBlank() ||
                        state.selectedFolder != null
                    if (hasActiveConstraints && state.totalUnfilteredCount > 0) {
                        val activeFilterChips = buildList {
                            if (state.query.isNotBlank()) {
                                add(
                                    LucianActiveFilterChip(
                                        key = "dl_query",
                                        label = "Search: ${state.query.trim()}",
                                        onRemove = {
                                            viewModel.setDownloadedSearchDraft("", immediate = true)
                                        }
                                    )
                                )
                            }
                            if (state.selectedFolder != null) {
                                add(
                                    LucianActiveFilterChip(
                                        key = "dl_folder",
                                        label = "Folder: ${state.selectedFolder}",
                                        onRemove = { viewModel.updateDownloadedFolderFilter(null) }
                                    )
                                )
                            }
                            if (state.filterState.isActive) {
                                add(
                                    LucianActiveFilterChip(
                                        key = "dl_shelf",
                                        label = "Shelf filters active",
                                        onRemove = { viewModel.updateDownloadedFilter(LibraryFilterState.EMPTY) }
                                    )
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bottom = rememberMainShellBottomPadding(extra = 12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            LucianEmptySearchRecovery(
                                title = "No matching offline galleries",
                                subtitle = "None of your ${state.totalUnfilteredCount} offline items match the active search, folder, or Library Shelf filter.",
                                activeFilters = activeFilterChips,
                                onClearAll = {
                                    floatInRevealActive = true
                                    viewModel.updateDownloadedFilter(LibraryFilterState.EMPTY)
                                    viewModel.setDownloadedSearchDraft("", immediate = true)
                                    if (state.selectedFolder != null) {
                                        viewModel.updateDownloadedFolderFilter(null)
                                    }
                                },
                                clearAllLabel = "Clear All Filters"
                            )
                        }
                    } else {
                        FluentEmptyState(
                            title = "No downloaded galleries",
                            subtitle = "Downloaded galleries and copied NClientV3/Download folders in Files (On My iPhone → Meta) appear here automatically.",
                            actionLabel = "Rescan Storage",
                            emptyKind = FluentEmptyKind.DOWNLOADED,
                            onAction = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) },
                            bottomPadding = rememberMainShellBottomPadding(extra = 12.dp),
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                else -> {
                    val bottomPadding = rememberMainShellBottomPadding(extra = 128.dp)
                    val visibleItems = remember(state.items, pendingHiddenKeys, committingPaths) {
                        state.items.filterNot { item ->
                            "dl:${item.folderPath}" in pendingHiddenKeys || item.folderPath in committingPaths
                        }
                    }
                    LaunchedEffect(floatInRevealActive, visibleItems.isNotEmpty()) {
                        if (floatInRevealActive && visibleItems.isNotEmpty()) {
                            delay(1200L)
                            floatInRevealActive = false
                        }
                    }
                    val groupedSections = remember(
                        visibleItems,
                        settings.libraryGroupBy,
                        settings.collapsedLibraryGroupKeys,
                        state.query
                    ) {
                        if (settings.libraryGroupBy != LibraryGroupBy.NONE && state.query.isBlank()) {
                            LibraryShelfPolicy.buildGroupedSections(
                                items = visibleItems,
                                groupBy = settings.libraryGroupBy,
                                collapsedKeys = settings.collapsedLibraryGroupKeys
                            )
                        } else {
                            emptyList()
                        }
                    }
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
                            if (activeDownloads.isNotEmpty()) {
                                itemsIndexed(
                                    items = activeDownloads,
                                    key = { _, it -> "active_${it.galleryId}" },
                                    span = { _, _ -> GridItemSpan(maxLineSpan) },
                                    contentType = { _, _ -> "active_download" }
                                ) { idx, active ->
                                    ActiveDownloadCompactCard(
                                        item = active,
                                        canMoveToTop = idx > 0,
                                        onOpenOriginal = { onOpenOriginalGallery(active.galleryId) },
                                        onMoveToTop = { viewModel.container.downloadRepository.moveToTop(active.galleryId) },
                                        onTogglePause = { viewModel.container.downloadRepository.togglePause(active.galleryId) },
                                        onRetry = { viewModel.container.downloadRepository.retryDownload(active.galleryId) },
                                        onCancel = { viewModel.container.downloadRepository.cancel(active.galleryId) }
                                    )
                                }
                            }

                            if (groupedSections.isNotEmpty()) {
                                groupedSections.forEach { section ->
                                    item(
                                        key = "hdr_${section.groupKey}",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "group_header"
                                    ) {
                                        CollapsibleLibraryGroupHeader(
                                            title = section.title,
                                            count = section.totalCount,
                                            collapsed = section.collapsed,
                                            onToggle = { viewModel.toggleCollapsedLibraryGroup(section.groupKey) }
                                        )
                                    }
                                    if (!section.collapsed) {
                                        items(
                                            items = section.items,
                                            key = { "grp_${section.groupKey}_${it.folderPath}" },
                                            contentType = { "local_gallery_card" }
                                        ) { localItem ->
                                            val isSelected = localItem.folderPath in state.selectedPaths
                                            val subtitleMeta = remember(localItem) {
                                                LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                                            }
                                            val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                                localItem,
                                                resumeById,
                                                archiveResumeByPath
                                            )
                                            val summary = remember(localItem) { localItem.toSummary() }
                                            val itemUndoKey = "dl:${localItem.folderPath}"
                                            FluentGalleryCard(
                                                gallery = summary,
                                                modifier = Modifier
                                                    .lucianUndoableItemMotion(
                                                        itemKey = itemUndoKey,
                                                        exitingKeys = exitingKeys,
                                                        restoredBounceKeys = restoredKeys
                                                    )
                                                    .onGloballyPositioned { coords ->
                                                        if (coords.isAttached) {
                                                            val pos = coords.positionInRoot()
                                                            coverBoundsByPath[localItem.folderPath] = Rect(
                                                                left = pos.x,
                                                                top = pos.y,
                                                                right = pos.x + coords.size.width.toFloat(),
                                                                bottom = pos.y + coords.size.height.toFloat()
                                                            )
                                                        }
                                                    },
                                                enableSharedCover = localItem.id > 0 && visibleItems.count { it.id == localItem.id } == 1,
                                                showTitles = settings.showTitles,
                                                displayMode = settings.libraryDisplayMode,
                                                subtitleMeta = subtitleMeta,
                                                isDownloaded = true,
                                                localCoverPath = localItem.coverFilePath,
                                                selectionMode = state.selectionMode,
                                                selected = isSelected,
                                                resumePage = resolvedResume,
                                                isHiddenForPeek = contextMenuTarget?.matchesCard(localItem.id, localItem.folderPath) == true,
                                                onResumeClick = {
                                                    if (searchOpen) onCloseSearch()
                                                    onOpenReaderDirect(
                                                        localItem.id.coerceAtLeast(0),
                                                        resolvedResume.coerceAtLeast(1),
                                                        localItem.folderPath
                                                    )
                                                },
                                                onClick = {
                                                    if (state.selectionMode) {
                                                        viewModel.toggleDownloadedSelection(localItem.folderPath)
                                                    } else {
                                                        if (searchOpen) onCloseSearch()
                                                        onOpenLocalGallery(localItem)
                                                    }
                                                },
                                                onLongClickWithBounds = if (!state.selectionMode) {
                                                    { bounds ->
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenuTarget = GalleryContextMenuTarget(
                                                            gallery = summary,
                                                            anchorBoundsInRoot = bounds,
                                                            localPath = localItem.folderPath,
                                                            isDownloaded = true,
                                                            localCoverPath = localItem.coverFilePath,
                                                            isFavorite = localItem.id > 0 && localItem.id in favIdsSet,
                                                            resumePage = resolvedResume,
                                                            canSelectMultiple = true,
                                                            onSelectMultiple = { viewModel.toggleDownloadedSelection(localItem.folderPath) },
                                                            displayMode = settings.libraryDisplayMode,
                                                            showTitles = settings.showTitles,
                                                            subtitleMeta = subtitleMeta,
                                                            localItemForExport = localItem,
                                                            onChangeStatus = if (localItem.id > 0) {
                                                                { statusTargetItem = localItem }
                                                            } else null,
                                                            destructiveLabel = "Delete",
                                                            isArcMasked = false,
                                                            onDestructiveActionWithCoverRect = { fallbackRect ->
                                                                pendingSingleDeleteItem = localItem
                                                                pendingSingleDeleteRect = coverBoundsByPath[localItem.folderPath]
                                                                    ?.takeIf { it.width > 1f && it.height > 1f }
                                                                    ?: fallbackRect.takeIf { it.width > 1f && it.height > 1f }
                                                                    ?: bounds
                                                                pendingSingleDeleteCover = localItem.coverFilePath
                                                            }
                                                        )
                                                    }
                                                } else null,
                                                onLongClick = if (state.selectionMode) {
                                                    {
                                                        viewModel.toggleDownloadedSelection(localItem.folderPath)
                                                        viewModel.extendDownloadedSelectionBetweenBounds()
                                                    }
                                                } else null
                                            )
                                        }
                                    }
                                }
                            } else {
                                itemsIndexed(visibleItems, key = { _, it -> it.folderPath }, contentType = { _, _ -> "local_gallery_card" }) { itemIdx, localItem ->
                                    val isSelected = localItem.folderPath in state.selectedPaths
                                    val subtitleMeta = remember(localItem) {
                                        LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                                    }
                                    val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                        localItem,
                                        resumeById,
                                        archiveResumeByPath
                                    )
                                    val summary = remember(localItem) { localItem.toSummary() }
                                    val itemUndoKey = "dl:${localItem.folderPath}"
                                    FluentGalleryCard(
                                        gallery = summary,
                                        modifier = Modifier
                                            .then(lucianAnimateGridItem())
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
                                                    coverBoundsByPath[localItem.folderPath] = Rect(
                                                        left = pos.x,
                                                        top = pos.y,
                                                        right = pos.x + coords.size.width.toFloat(),
                                                        bottom = pos.y + coords.size.height.toFloat()
                                                    )
                                                }
                                            },
                                        enableSharedCover = localItem.id > 0 && visibleItems.count { it.id == localItem.id } == 1,
                                        showTitles = settings.showTitles,
                                        displayMode = settings.libraryDisplayMode,
                                        subtitleMeta = subtitleMeta,
                                        isDownloaded = true,
                                        localCoverPath = localItem.coverFilePath,
                                        selectionMode = state.selectionMode,
                                        selected = isSelected,
                                        resumePage = resolvedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(localItem.id, localItem.folderPath) == true,
                                        onResumeClick = {
                                            if (searchOpen) onCloseSearch()
                                            onOpenReaderDirect(
                                                localItem.id.coerceAtLeast(0),
                                                resolvedResume.coerceAtLeast(1),
                                                localItem.folderPath
                                            )
                                        },
                                        onClick = {
                                            if (state.selectionMode) {
                                                viewModel.toggleDownloadedSelection(localItem.folderPath)
                                            } else {
                                                if (searchOpen) onCloseSearch()
                                                onOpenLocalGallery(localItem)
                                            }
                                        },
                                        onLongClickWithBounds = if (!state.selectionMode) {
                                            { bounds ->
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = summary,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = localItem.folderPath,
                                                    isDownloaded = true,
                                                    localCoverPath = localItem.coverFilePath,
                                                    isFavorite = localItem.id > 0 && localItem.id in favIdsSet,
                                                    resumePage = resolvedResume,
                                                    canSelectMultiple = true,
                                                    onSelectMultiple = { viewModel.toggleDownloadedSelection(localItem.folderPath) },
                                                    displayMode = settings.libraryDisplayMode,
                                                    showTitles = settings.showTitles,
                                                    subtitleMeta = subtitleMeta,
                                                    localItemForExport = localItem,
                                                    onChangeStatus = if (localItem.id > 0) {
                                                        { statusTargetItem = localItem }
                                                    } else null,
                                                    destructiveLabel = "Delete",
                                                    isArcMasked = false,
                                                    onDestructiveActionWithCoverRect = { fallbackRect ->
                                                        pendingSingleDeleteItem = localItem
                                                        pendingSingleDeleteRect = coverBoundsByPath[localItem.folderPath]
                                                            ?.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: fallbackRect.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: bounds
                                                        pendingSingleDeleteCover = localItem.coverFilePath
                                                    }
                                                )
                                            }
                                        } else null,
                                        onLongClick = if (state.selectionMode) {
                                            {
                                                viewModel.toggleDownloadedSelection(localItem.folderPath)
                                                viewModel.extendDownloadedSelectionBetweenBounds()
                                            }
                                        } else null
                                    )
                                }
                            }
                        }
                        if (groupedSections.isEmpty()) {
                            FluentGridFastScroller(
                                gridState = gridState,
                                itemCount = state.items.size + activeDownloads.size,
                                bottomPadding = bottomPadding,
                                bubbleLabelForIndex = { idx ->
                                    val localIdx = (idx - activeDownloads.size).coerceAtLeast(0)
                                    state.items.getOrNull(localIdx)?.title?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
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
                val found = state.items.firstOrNull {
                    (!g.localFolderPath.isNullOrBlank() && it.folderPath == g.localFolderPath) ||
                        (g.id > 0 && it.id == g.id)
                }
                if (found != null) {
                    onOpenLocalGallery(found)
                } else if (g.id > 0) {
                    onOpenOriginalGallery(g.id)
                }
            },
            onFindSimilar = onOpenRelated,
            onSearchArtist = if (onSearchOnlineQuery != null) {
                { q, _ -> onSearchOnlineQuery(q) }
            } else null,
            onFavoriteChanged = { _, _ -> viewModel.refreshFavoriteIdsSet() },
            bottomSafeInset = FluentBottomBarContentClearance + navBarInset
        )
        }
    }

    if (showSortSheet) {
        LibraryFilterGroupDisplaySheet(
            filterState = state.filterState,
            sortConfig = state.sortConfig,
            groupBy = settings.libraryGroupBy,
            displayMode = settings.libraryDisplayMode,
            showTitles = settings.showTitles,
            portraitColumns = settings.colPortDownload,
            landscapeColumns = settings.colLandDownload,
            availableFolders = state.availableFolders,
            selectedFolder = state.selectedFolder,
            hasCollapsedGroups = settings.collapsedLibraryGroupKeys.isNotEmpty(),
            onDismiss = { showSortSheet = false },
            onUpdateFilter = { viewModel.updateDownloadedFilter(it) },
            onUpdateSort = { viewModel.updateDownloadedSort(it) },
            onReshuffleRandom = { viewModel.reshuffleDownloadedRandomOrder() },
            onUpdateGroupBy = { viewModel.container.settingsStore.setLibraryGroupBy(it) },
            onExpandAllGroups = { viewModel.expandAllLibraryGroups() },
            onSelectFolder = { viewModel.updateDownloadedFolderFilter(it) },
            onUpdateDisplayMode = { viewModel.container.settingsStore.setLibraryDisplayMode(it) },
            onUpdateShowTitles = { viewModel.container.settingsStore.setShowTitles(it) },
            onUpdatePortraitColumns = {
                viewModel.container.settingsStore.setGridColumn(SettingsStore.KEY_COL_PORT_DOWN, it)
            },
            onUpdateLandscapeColumns = {
                viewModel.container.settingsStore.setGridColumn(SettingsStore.KEY_COL_LAND_DOWN, it)
            }
        )
    }

    if (showDeleteConfirm) {
        val selectedTargets = state.items.filter { it.folderPath in state.selectedPaths }
        ConfirmActionSheet(
            title = "Delete Downloaded Galleries",
            message = "Permanently remove ${selectedTargets.size} selected gallery folder(s) from storage?",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                if (selectedTargets.isEmpty()) return@ConfirmActionSheet
                val targetPaths = selectedTargets.map { it.folderPath }.toSet()
                val keys = targetPaths.mapTo(LinkedHashSet(targetPaths.size)) { "dl:$it" }
                if (flyingArcController != null) {
                    val snapshots = selectedTargets.take(LucianFlyingArcController.MAX_CONCURRENT_ARCS).map { item ->
                        (coverBoundsByPath[item.folderPath] ?: Rect.Zero) to item.coverFilePath
                    }
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.first,
                        coverModel = first.second,
                        isMasked = false,
                        targetKind = FlyingArcTargetKind.DELETE_TRASH
                    )
                    if (snapshots.size > 1) {
                        scope.launch {
                            for (idx in 1 until snapshots.size) {
                                kotlinx.coroutines.delay(55L)
                                val snap = snapshots[idx]
                                flyingArcController.launchArc(
                                    sourceRectInRoot = snap.first,
                                    coverModel = snap.second,
                                    isMasked = false,
                                    targetKind = FlyingArcTargetKind.DELETE_TRASH
                                )
                            }
                        }
                    }
                }
                viewModel.clearDownloadedSelection()
                if (undoController != null) {
                    val label = if (selectedTargets.size == 1) {
                        "Deleted \"${selectedTargets.first().title}\""
                    } else {
                        "Deleted ${selectedTargets.size} downloaded galleries"
                    }
                    undoController.stageDelete(
                        scopeKey = "downloaded",
                        itemKeys = keys,
                        description = label,
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            committingPaths = committingPaths + targetPaths
                            try {
                                val (removed, bytes) = viewModel.deleteLocalDownloadedItems(selectedTargets)
                                if (removed > 0) {
                                    val freed = FormattingUtils.formatByteSize(bytes)
                                    viewModel.showToast("Deleted $removed gallery(ies) · freed $freed")
                                }
                            } finally {
                                committingPaths = committingPaths - targetPaths
                            }
                        }
                    )
                } else {
                    scope.launch {
                        val (removed, bytes) = viewModel.deleteLocalDownloadedItems(selectedTargets)
                        if (removed > 0) {
                            viewModel.showToast("Deleted $removed gallery(ies) · freed ${FormattingUtils.formatByteSize(bytes)}")
                        }
                    }
                }
            }
        )
    }

    if (pendingSingleDeleteItem != null) {
        val targetItem = pendingSingleDeleteItem!!
        ConfirmActionSheet(
            title = "Delete Downloaded Gallery",
            message = "Permanently remove \"${targetItem.title}\" from storage?",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = {
                pendingSingleDeleteItem = null
                pendingSingleDeleteRect = Rect.Zero
                pendingSingleDeleteCover = null
            },
            onConfirm = {
                val rect = pendingSingleDeleteRect
                val cover = pendingSingleDeleteCover
                pendingSingleDeleteItem = null
                pendingSingleDeleteRect = Rect.Zero
                pendingSingleDeleteCover = null
                flyingArcController?.launchArc(
                    sourceRectInRoot = rect,
                    coverModel = cover ?: targetItem.coverFilePath,
                    isMasked = false,
                    targetKind = FlyingArcTargetKind.DELETE_TRASH
                )
                if (undoController != null) {
                    val targetPath = targetItem.folderPath
                    undoController.stageDelete(
                        scopeKey = "downloaded",
                        itemKeys = setOf("dl:$targetPath"),
                        description = "Deleted \"${targetItem.title}\"",
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            committingPaths = committingPaths + targetPath
                            try {
                                val (removed, bytes) = viewModel.deleteLocalDownloadedItems(listOf(targetItem))
                                if (removed > 0) {
                                    val freed = FormattingUtils.formatByteSize(bytes)
                                    viewModel.showToast("Deleted gallery · freed $freed")
                                } else {
                                    viewModel.showToast("Could not delete gallery from storage")
                                }
                            } finally {
                                committingPaths = committingPaths - targetPath
                            }
                        }
                    )
                } else {
                    scope.launch {
                        val (removed, bytes) = viewModel.deleteLocalDownloadedItems(listOf(targetItem))
                        if (removed > 0) {
                            val freed = FormattingUtils.formatByteSize(bytes)
                            viewModel.showToast("Deleted gallery · freed $freed")
                        } else {
                            viewModel.showToast("Could not delete gallery from storage")
                        }
                    }
                }
            }
        )
    }

    if (statusTargetItem != null) {
        val targetItem = statusTargetItem!!
        ReadingStatusSheet(
            statuses = availableStatuses,
            currentStatusName = currentTargetStatusName,
            onDismiss = { statusTargetItem = null },
            onSelectStatus = { picked ->
                statusTargetItem = null
                viewModel.container.setGalleryStatusFromOverlay(
                    galleryId = targetItem.id,
                    targetStatus = picked,
                    fallbackTitle = targetItem.title
                )
            },
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    val created = ReadingStatus(name = name, colorArgb = colorArgb)
                    viewModel.container.database.upsertStatus(created)
                    statusTargetItem = null
                    viewModel.container.setGalleryStatusFromOverlay(
                        galleryId = targetItem.id,
                        targetStatus = created,
                        fallbackTitle = targetItem.title
                    )
                }
            }
        )
    }
}

@Composable
private fun ActiveLibraryFilterSummaryStrip(
    filterState: LibraryFilterState,
    groupBy: LibraryGroupBy,
    shownCount: Int,
    totalCount: Int,
    onOpenStudio: () -> Unit,
    onClear: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val label = buildString {
        if (filterState.isActive) {
            append("${filterState.activeChipCount} filter")
            if (filterState.activeChipCount != 1) append("s")
            if (totalCount > 0) append(" ($shownCount/$totalCount)")
        }
        if (groupBy != LibraryGroupBy.NONE) {
            if (isNotEmpty()) append(" · ")
            append("Grouped by ${groupBy.label}")
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onOpenStudio),
        shape = RoundedCornerShape(10.dp),
        color = fluent.accentContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fluent.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onClear,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Clear",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun CollapsibleLibraryGroupHeader(
    title: String,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(11.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = fluent.sunken
                ) {
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            Icon(
                imageVector = if (collapsed) MetaIcons.ExpandMore else MetaIcons.ExpandLess,
                contentDescription = if (collapsed) "Expand group" else "Collapse group",
                tint = fluent.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ActiveDownloadCompactCard(
    item: ActiveDownloadState,
    canMoveToTop: Boolean,
    onOpenOriginal: () -> Unit,
    onMoveToTop: () -> Unit,
    onTogglePause: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val fmtBadge = item.downloadFormat.fileExtension?.uppercase()?.let { " · $it" }.orEmpty()
    val speedBadge = if (item.status == DownloadStatus.DOWNLOADING && item.bytesPerSecond > 0L) {
        " · ${FormattingUtils.formatByteSize(item.bytesPerSecond)}/s"
    } else {
        ""
    }
    val etaBadge = if (item.status == DownloadStatus.DOWNLOADING && item.etaSeconds > 0) {
        val etaStr = if (item.etaSeconds >= 60) "${item.etaSeconds / 60}m" else "${item.etaSeconds}s"
        " · ~$etaStr"
    } else {
        ""
    }
    val statusText = when (item.status) {
        DownloadStatus.NOT_STARTED -> "Queued$fmtBadge"
        DownloadStatus.DOWNLOADING -> "${item.progressPercent}% · ${item.downloadedPages}/${item.totalPages}$fmtBadge$speedBadge$etaBadge"
        DownloadStatus.PAUSED -> "Paused · ${item.downloadedPages}/${item.totalPages}$fmtBadge"
        DownloadStatus.FINISHED -> "Completed"
        DownloadStatus.CANCELED -> "Canceled"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, if (!item.errorMessage.isNullOrBlank()) fluent.danger.copy(alpha = 0.6f) else fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 60.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(fluent.sunken)
            ) {
                if (item.thumbnailUrl.isNotBlank()) {
                    val thumbReq = remember(item.thumbnailUrl) {
                        ImageRequest.Builder(PlatformCoilSupport.platformContext())
                            .data(item.thumbnailUrl)
                            .size(140, 196)
                            .build()
                    }
                    AsyncImage(
                        model = thumbReq,
                        contentDescription = item.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val err = item.errorMessage
                if (!err.isNullOrBlank()) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (item.status == DownloadStatus.NOT_STARTED || item.totalPages <= 0) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = fluent.accent,
                        trackColor = fluent.border
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { (item.progressPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = when {
                            !item.errorMessage.isNullOrBlank() -> fluent.danger
                            item.status == DownloadStatus.PAUSED -> fluent.warning
                            else -> fluent.accent
                        },
                        trackColor = fluent.border
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (canMoveToTop) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surface,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onMoveToTop)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MetaIcons.VerticalAlignTop,
                                contentDescription = "Move to top of queue",
                                tint = fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                FluentIconButton(
                    iconRes = Res.drawable.ic_open_in_new,
                    contentDescription = "Open original gallery",
                    onClick = onOpenOriginal,
                    size = 36.dp,
                    iconSize = 18.dp,
                    containerColor = fluent.surface
                )
                if (item.status == DownloadStatus.PAUSED && !item.errorMessage.isNullOrBlank()) {
                    FluentIconButton(
                        iconRes = Res.drawable.ic_refresh,
                        contentDescription = "Retry download",
                        onClick = onRetry,
                        size = 36.dp,
                        iconSize = 18.dp,
                        containerColor = fluent.surface
                    )
                } else {
                    FluentIconButton(
                        iconRes = if (item.status == DownloadStatus.PAUSED) Res.drawable.ic_play else Res.drawable.ic_pause,
                        contentDescription = if (item.status == DownloadStatus.PAUSED) "Resume" else "Pause",
                        onClick = onTogglePause,
                        size = 36.dp,
                        iconSize = 18.dp,
                        containerColor = fluent.surface
                    )
                }
                FluentIconButton(
                    iconRes = Res.drawable.ic_close,
                    contentDescription = "Cancel download",
                    tint = fluent.danger,
                    onClick = onCancel,
                    size = 36.dp,
                    iconSize = 18.dp,
                    containerColor = fluent.surface
                )
            }
        }
    }
}
