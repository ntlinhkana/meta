package com.kana.meta.ui.screens.shell

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.R
import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.data.archive.GalleryExportFormat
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
    val context = LocalContext.current
    val tabOverlayActive = LocalTabActive.current && isActiveTab
    val state by viewModel.downloadedState.collectAsState()
    val diagnostics by viewModel.container.localLibraryIndex.diagnostics.collectAsState()
    val activeDownloadsMap = if (isActiveTab) {
        viewModel.container.downloadRepository.downloads.collectAsState().value
    } else {
        emptyMap()
    }

    fun launchAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            runCatching { context.startActivity(specific) }.onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        }
    }
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandDownload.coerceIn(1, 8) else settings.colPortDownload.coerceIn(1, 6))

    val activeDownloads = remember(activeDownloadsMap) {
        activeDownloadsMap.values
            .filter {
                it.status == DownloadStatus.NOT_STARTED ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PAUSED
            }
            .sortedBy { it.galleryId }
    }

    var filterText by remember { mutableStateOf(state.query) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = viewModel.savedDownloadedScrollIndex,
        initialFirstVisibleItemScrollOffset = viewModel.savedDownloadedScrollOffset
    )

    DisposableEffect(gridState) {
        onDispose {
            viewModel.saveDownloadedScrollPosition(
                gridState.firstVisibleItemIndex,
                gridState.firstVisibleItemScrollOffset
            )
        }
    }

    LaunchedEffect(gridState) {
        snapshotFlow { gridState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (!scrolling) {
                    viewModel.saveDownloadedScrollPosition(
                        gridState.firstVisibleItemIndex,
                        gridState.firstVisibleItemScrollOffset
                    )
                }
            }
    }

    LaunchedEffect(state.loading, state.backgroundSyncing, state.loadedOnce, state.items.isEmpty()) {
        val coldScanning = !state.loadedOnce && (state.loading || state.backgroundSyncing) && state.items.isEmpty()
        if (coldScanning) {
            delay(160L)
            showColdShimmer = !state.loadedOnce && (state.loading || state.backgroundSyncing) && state.items.isEmpty()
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
        delay(140)
        if (filterText != state.query) {
            viewModel.updateDownloadedQuery(filterText)
        }
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = viewModel.savedDownloadedScrollIndex
        var prevOffset = viewModel.savedDownloadedScrollOffset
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
                                iconRes = R.drawable.ic_select_all,
                                contentDescription = "Select all",
                                onClick = { viewModel.selectAllDownloaded() }
                            )
                            FluentIconButton(
                                iconRes = R.drawable.ic_pdf,
                                contentDescription = "Export PDF",
                                onClick = { viewModel.exportSelectedDownloaded(GalleryExportFormat.PDF) }
                            )
                            Box {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_archive,
                                    contentDescription = "Export CBZ or ZIP",
                                    onClick = { showExportMenu = true }
                                )
                                androidx.compose.material3.DropdownMenu(
                                    expanded = showExportMenu,
                                    onDismissRequest = { showExportMenu = false }
                                ) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("Export as CBZ (.cbz)") },
                                        onClick = {
                                            showExportMenu = false
                                            viewModel.exportSelectedDownloaded(GalleryExportFormat.CBZ)
                                        }
                                    )
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text("Export as ZIP (.zip)") },
                                        onClick = {
                                            showExportMenu = false
                                            viewModel.exportSelectedDownloaded(GalleryExportFormat.ZIP)
                                        }
                                    )
                                }
                            }
                            FluentIconButton(
                                iconRes = R.drawable.ic_delete,
                                contentDescription = "Delete selected",
                                tint = fluent.danger,
                                onClick = { showDeleteConfirm = true }
                            )
                        }
                    )
                } else {
                val subtitleText = when {
                    !state.loadedOnce && state.items.isEmpty() && (state.loading || state.backgroundSyncing) ->
                        "Scanning library..."
                    state.selectedFolder != null ->
                        "${state.items.size} in folder${if (activeDownloads.isNotEmpty()) " · ${activeDownloads.size} active" else ""}"
                    state.query.isNotBlank() && state.totalUnfilteredCount > 0 ->
                        "${state.items.size} of ${state.totalUnfilteredCount} offline"
                    else ->
                        "${state.items.size} offline${if (activeDownloads.isNotEmpty()) " · ${activeDownloads.size} active" else ""}"
                }
                    FluentTopBar(
                        title = "Downloaded",
                        subtitle = subtitleText,
                        actions = {
                            FluentIconButton(
                                iconRes = R.drawable.ic_sort,
                                contentDescription = "Sort downloaded",
                                onClick = { showSortSheet = true }
                            )
                            SpinningRefreshIconButton(
                                refreshing = state.loading || state.backgroundSyncing,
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

                val warningBanner = diagnostics.warningMessage
                val needsAllFilesGrant = diagnostics.hasAccessDeniedRoot &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    !viewModel.container.storageTree.isExternalStorageManager()
                if (!warningBanner.isNullOrBlank() && state.items.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (needsAllFilesGrant) {
                                    launchAllFilesAccessSettings()
                                } else {
                                    viewModel.loadDownloaded(forceRescan = true, userInitiated = true)
                                }
                            },
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surfaceElevated,
                        border = BorderStroke(1.dp, fluent.warning)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = warningBanner,
                                style = MaterialTheme.typography.labelMedium,
                                color = fluent.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = if (needsAllFilesGrant) "Grant" else "Retry",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent
                            )
                        }
                    }
                }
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
            !state.loadedOnce && (state.loading || state.backgroundSyncing) && state.items.isEmpty() && activeDownloads.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize())
            }
            state.items.isEmpty() && activeDownloads.isEmpty() -> {
                val hasActiveFilter = state.query.isNotBlank() || state.selectedFolder != null
                val needsAllFilesGrant = diagnostics.hasAccessDeniedRoot &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    !viewModel.container.storageTree.isExternalStorageManager()
                when {
                    hasActiveFilter -> {
                        val sub = if (state.totalUnfilteredCount > 0) {
                            "0 of ${state.totalUnfilteredCount} offline galleries match the active search or folder filter."
                        } else {
                            "No offline galleries match the active search or folder filter."
                        }
                        FluentEmptyState(
                            title = "No matching offline galleries",
                            subtitle = sub,
                            actionLabel = "Clear Filter",
                            emptyKind = FluentEmptyKind.DOWNLOADED,
                            onAction = {
                                filterText = ""
                                viewModel.updateDownloadedQuery("")
                                if (state.selectedFolder != null) {
                                    viewModel.updateDownloadedFolderFilter(null)
                                }
                            }
                        )
                    }
                    needsAllFilesGrant -> {
                        FluentEmptyState(
                            title = "Storage permission required",
                            subtitle = diagnostics.warningMessage
                                ?: "Grant All Files Access so Meta can read your shared NClientV3/Download library.",
                            actionLabel = "Grant All Files Access",
                            emptyKind = FluentEmptyKind.DOWNLOADED,
                            onAction = { launchAllFilesAccessSettings() }
                        )
                    }
                    else -> {
                        FluentEmptyState(
                            title = "No downloaded galleries",
                            subtitle = diagnostics.warningMessage
                                ?: "Downloaded galleries and copied legacy NClientV3/Download folders appear here automatically.",
                            actionLabel = "Rescan Storage",
                            emptyKind = FluentEmptyKind.DOWNLOADED,
                            onAction = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) }
                        )
                    }
                }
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
                            items(
                                items = activeDownloads,
                                key = { "active_${it.galleryId}" },
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = { "active_download" }
                            ) { active ->
                                ActiveDownloadCompactCard(
                                    item = active,
                                    onOpenOriginal = { onOpenOriginalGallery(active.galleryId) },
                                    onTogglePause = { viewModel.container.downloadRepository.togglePause(active.galleryId) },
                                    onCancel = { viewModel.container.downloadRepository.cancel(active.galleryId) }
                                )
                            }
                        }

                        items(state.items, key = { it.folderPath }, contentType = { "local_gallery_card" }) { localItem ->
                            val isSelected = localItem.folderPath in state.selectedPaths
                            val summary = remember(localItem) { localItem.toSummary() }
                            FluentGalleryCard(
                                gallery = summary,
                                showTitles = settings.showTitles,
                                enableSelection = true,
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
    onOpenOriginal: () -> Unit,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val statusText = when (item.status) {
        DownloadStatus.NOT_STARTED -> "Queued"
        DownloadStatus.DOWNLOADING -> "${item.progressPercent}% · ${item.downloadedPages}/${item.totalPages}"
        DownloadStatus.PAUSED -> "Paused · ${item.downloadedPages}/${item.totalPages}"
        DownloadStatus.FINISHED -> "Completed"
        DownloadStatus.CANCELED -> "Canceled"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, fluent.border)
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
                    val thumbReq = remember(context, item.thumbnailUrl) {
                        ImageRequest.Builder(context)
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
                    color = fluent.textSecondary
                )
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
                        color = if (item.status == DownloadStatus.PAUSED) fluent.warning else fluent.accent,
                        trackColor = fluent.border
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                FluentIconButton(
                    iconRes = R.drawable.ic_open_in_new,
                    contentDescription = "Open original gallery",
                    onClick = onOpenOriginal,
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = fluent.surface
                )
                FluentIconButton(
                    iconRes = if (item.status == DownloadStatus.PAUSED) R.drawable.ic_play else R.drawable.ic_pause,
                    contentDescription = if (item.status == DownloadStatus.PAUSED) "Resume" else "Pause",
                    onClick = onTogglePause,
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = fluent.surface
                )
                FluentIconButton(
                    iconRes = R.drawable.ic_close,
                    contentDescription = "Cancel download",
                    tint = fluent.danger,
                    onClick = onCancel,
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = fluent.surface
                )
            }
        }
    }
}
