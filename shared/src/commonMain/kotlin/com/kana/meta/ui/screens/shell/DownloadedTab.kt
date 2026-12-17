package com.kana.meta.ui.screens.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.GalleryDownloadFormat
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.tags.PascalGallerySearchIndex
import com.kana.meta.platform.PlatformCoilSupport
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_archive
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_first_page
import com.kana.meta.resources.ic_open_in_new
import com.kana.meta.resources.ic_pause
import com.kana.meta.resources.ic_pdf
import com.kana.meta.resources.ic_play
import com.kana.meta.resources.ic_refresh
import com.kana.meta.resources.ic_select_all
import com.kana.meta.resources.ic_sort
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectGalleryCodeBanner
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.LocalSortAndFolderSheet
import com.kana.meta.ui.components.SpinningRefreshIconButton
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
fun DownloadedTab(
    viewModel: MainShellViewModel,
    isActiveTab: Boolean,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenOriginalGallery: (Int) -> Unit,
    searchFocusNonce: Int = 0
) {
    val fluent = LocalFluentColors.current
    val tabOverlayActive = LocalTabActive.current && isActiveTab
    val state by viewModel.downloadedState.collectAsState()
    val activeDownloadsMap = if (isActiveTab) {
        viewModel.container.downloadRepository.downloads.collectAsState().value
    } else {
        emptyMap()
    }
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandDownload else settings.colPortDownload).coerceIn(1, 6)

    val activeDownloads = remember(activeDownloadsMap) {
        activeDownloadsMap.values
            .filter {
                it.status == DownloadStatus.NOT_STARTED ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PAUSED
            }
            .sortedWith(compareBy<ActiveDownloadState> { it.queueOrder }.thenBy { it.galleryId })
    }

    var filterText by remember { mutableStateOf(state.query) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = viewModel.savedDownloadedScrollIndex,
        initialFirstVisibleItemScrollOffset = viewModel.savedDownloadedScrollOffset
    )

    LaunchedEffect(gridState) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }.distinctUntilChanged().collect { (idx, off) ->
            viewModel.saveDownloadedScrollPosition(idx, off)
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

    LaunchedEffect(searchOpen) {
        if (!searchOpen && filterText.isNotEmpty()) {
            filterText = ""
            viewModel.updateDownloadedQuery("")
        }
    }

    LaunchedEffect(filterText) {
        delay(80)
        if (filterText != state.query) {
            viewModel.updateDownloadedQuery(filterText)
        }
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = viewModel.savedDownloadedScrollIndex
        var prevOffset = viewModel.savedDownloadedScrollOffset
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
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .renderTopChromeAboveSharedCover(enabled = tabOverlayActive, zIndex = 2f)
                .background(fluent.canvas)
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
                                onClick = { viewModel.selectAllDownloaded() }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_pdf,
                                contentDescription = "Export PDF",
                                onClick = { viewModel.exportSelectedDownloaded(asPdf = true) }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_archive,
                                contentDescription = "Export ZIP",
                                onClick = { viewModel.exportSelectedDownloaded(asPdf = false) }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_delete,
                                contentDescription = "Delete selected",
                                tint = fluent.danger,
                                onClick = { showDeleteConfirm = true }
                            )
                        }
                    )
                } else {
                    FluentTopBar(
                        title = "Downloaded",
                        subtitle = "${state.items.size} offline${if (activeDownloads.isNotEmpty()) " · ${activeDownloads.size} active" else ""}",
                        actions = {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_sort,
                                contentDescription = "Sort downloaded",
                                onClick = { showSortSheet = true }
                            )
                            SpinningRefreshIconButton(
                                refreshing = state.loading,
                                contentDescription = "Rescan library",
                                onClick = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) }
                            )
                        }
                    )
                }

                FluentInlineSearchBar(
                    visible = searchOpen && !state.selectionMode,
                    query = filterText,
                    onQueryChange = { filterText = it },
                    placeholder = "Search downloaded title, artist, tag, #ID...",
                    onClose = onCloseSearch,
                    focusRequestNonce = searchFocusNonce
                )

                val directCodeId = remember(searchOpen, state.selectionMode, filterText) {
                    if (searchOpen && !state.selectionMode) {
                        GalleryCodeJumpPolicy.parseDirectGalleryCode(filterText)
                    } else {
                        null
                    }
                }
                DirectGalleryCodeBanner(
                    galleryId = directCodeId,
                    onOpenGalleryById = onOpenOriginalGallery
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .inlineSearchContentDismiss(
                    searchOpen = searchOpen && !state.selectionMode,
                    queryIsBlank = filterText.isBlank(),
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
                    FluentEmptyState(
                        title = "No downloaded galleries",
                        subtitle = "Downloaded galleries and copied NClientV3/Download folders in Files (On My iPhone → Meta) appear here automatically.",
                        actionLabel = "Rescan Storage",
                        emptyKind = FluentEmptyKind.DOWNLOADED,
                        onAction = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) }
                    )
                }
                else -> {
                    val bottomPadding = rememberMainShellBottomPadding(extra = 8.dp)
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

                            items(state.items, key = { it.folderPath }, contentType = { "local_gallery_card" }) { localItem ->
                                val isSelected = localItem.folderPath in state.selectedPaths
                                FluentGalleryCard(
                                    gallery = localItem.toSummary(),
                                    showTitles = settings.showTitles,
                                    selectionMode = state.selectionMode,
                                    selected = isSelected,
                                    onClick = {
                                        if (state.selectionMode) {
                                            viewModel.toggleDownloadedSelection(localItem.folderPath)
                                        } else {
                                            onOpenLocalGallery(localItem)
                                        }
                                    },
                                    onLongClick = {
                                        viewModel.toggleDownloadedSelection(localItem.folderPath)
                                    }
                                )
                            }
                        }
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

    if (showSortSheet) {
        LocalSortAndFolderSheet(
            currentSort = state.sortConfig,
            availableFolders = state.availableFolders,
            selectedFolder = state.selectedFolder,
            onDismiss = { showSortSheet = false },
            onApplySort = { viewModel.updateDownloadedSort(it) },
            onSelectFolder = { viewModel.updateDownloadedFolderFilter(it) }
        )
    }

    if (showDeleteConfirm) {
        ConfirmActionSheet(
            title = "Delete Downloaded Galleries",
            message = "Permanently remove ${state.selectedPaths.size} selected gallery folder(s) from storage?",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = { viewModel.deleteSelectedDownloaded() }
        )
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
                    FluentIconButton(
                        iconRes = Res.drawable.ic_first_page,
                        contentDescription = "Move to top of queue",
                        onClick = onMoveToTop,
                        size = 36.dp,
                        iconSize = 18.dp,
                        containerColor = fluent.surface
                    )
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
