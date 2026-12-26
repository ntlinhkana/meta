package com.kana.meta.ui.screens.shell

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.VerticalAlignTop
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kana.meta.R
import com.kana.meta.core.model.ActiveDownloadState
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.LibraryDisplayMode
import com.kana.meta.core.policy.LibraryFilterState
import com.kana.meta.core.policy.LibraryGroupBy
import com.kana.meta.core.policy.LibraryShelfPolicy
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.policy.SmartShelfPreset
import com.kana.meta.core.policy.TriStateFilterChipState
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.archive.GalleryExportFormat
import com.kana.meta.data.archive.LocalContainerFormat
import com.kana.meta.data.prefs.SettingsStore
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
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.LibraryFilterGroupDisplaySheet
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LocalLucianUndoController
import com.kana.meta.ui.components.LocalShellOverlayBridge
import com.kana.meta.ui.components.MainShellTab
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.LucianFileExportModal
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.lucianStaggeredFloatIn
import com.kana.meta.ui.components.lucianUndoableItemMotion
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import com.kana.meta.ui.theme.collectAsStateWhenActive
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private val DownloadedSiblingPlacementSpec = tween<IntOffset>(
    durationMillis = 420,
    delayMillis = 120,
    easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
)

private data class DownloadedCoverArcSnapshot(
    val rect: Rect,
    val coverModel: Any?,
    val isMasked: Boolean
)

private data class ActiveDownloadedBatchExportState(
    val items: List<LocalGalleryItem>,
    val format: GalleryExportFormat,
    val workIds: List<UUID>,
    val titleSummary: String
)

@Composable
fun DownloadedTab(
    viewModel: MainShellViewModel,
    isActiveTab: Boolean,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenLocalGallery: (LocalGalleryItem) -> Unit,
    onOpenOriginalGallery: (Int) -> Unit,
    onOpenReaderDirect: (galleryId: Int, page: Int, localPath: String?) -> Unit,
    onSearchOnlineQuery: (String) -> Unit,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    externalOpenStudioNonce: Int = 0,
    onOpenSearch: () -> Unit = {},
    onCardPeekActiveChanged: (Boolean) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tabOverlayActive = LocalTabActive.current && isActiveTab
    val shellBridge = LocalShellOverlayBridge.current
    val flyingArcController = LocalFlyingArcController.current
    val undoController = LocalLucianUndoController.current
    val fallbackBackdropState = rememberContentBackdropState()
    val cardBackdropState = shellBridge?.backdropForTab(MainShellTab.DOWNLOADED.ordinal) ?: fallbackBackdropState
    val state by viewModel.downloadedState.collectAsState()
    val avoidedIds by viewModel.avoidedTagIds.collectAsState()
    val revealedIds by viewModel.revealedGalleryIds.collectAsState()
    val isSessionLocked by viewModel.container.isSessionLocked.collectAsState()
    val favIdsSet = viewModel.favoriteIdsSet.collectAsStateWhenActive(isActiveTab)
    val coverBoundsByPath = remember { HashMap<String, Rect>() }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val shellFabMenuOnThisTab = tabOverlayActive && shellBridge?.searchFabMenuActive == true
    val peekMounted = tabOverlayActive && (contextMenuTarget != null || cardBackdropState.hasPeekingCard)
    val anyOverlayActive = peekMounted || shellFabMenuOnThisTab
    LaunchedEffect(tabOverlayActive) {
        if (!tabOverlayActive) contextMenuTarget = null
    }
    LaunchedEffect(peekMounted, tabOverlayActive) {
        onCardPeekActiveChanged(peekMounted)
        if (tabOverlayActive && peekMounted) {
            shellBridge?.dismissActiveCardPeek = { contextMenuTarget = null }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            onCardPeekActiveChanged(false)
            shellBridge?.dismissActiveCardPeek = null
        }
    }
    val diagnostics by viewModel.container.localLibraryIndex.diagnostics.collectAsState()
    val activeDownloadsMap = if (isActiveTab) {
        viewModel.container.downloadRepository.downloads.collectAsState().value
    } else {
        emptyMap()
    }
    val resumeById = viewModel.container.resumePagesById.collectAsStateWhenActive(isActiveTab)
    val archiveResumeByPath = viewModel.container.archiveResumeStore.pagesByPath.collectAsStateWhenActive(isActiveTab)
    val allLibraryItems = viewModel.container.localLibraryIndex.items.collectAsStateWhenActive(isActiveTab)
    var floatInRevealActive by remember { mutableStateOf(false) }

    LaunchedEffect(floatInRevealActive, state.items.isNotEmpty()) {
        if (floatInRevealActive && state.items.isNotEmpty()) {
            delay(1200L)
            floatInRevealActive = false
        }
    }

    fun launchAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = "package:${context.packageName}".toUri()
            }
            runCatching { context.startActivity(specific) }.onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }
        }
    }

    val settings by viewModel.container.settingsStore.state.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val rawColumns = if (isLandscape) settings.colLandDownload.coerceIn(1, 8) else settings.colPortDownload.coerceIn(1, 6)
    val effectiveColumns = if (settings.libraryDisplayMode == LibraryDisplayMode.DETAILED_LIST) 1 else rawColumns

    val activeDownloads = remember(activeDownloadsMap) {
        activeDownloadsMap.values
            .filter {
                it.status == DownloadStatus.NOT_STARTED ||
                    it.status == DownloadStatus.DOWNLOADING ||
                    it.status == DownloadStatus.PAUSED
            }
            .sortedWith(
                compareBy<ActiveDownloadState> { if (it.status == DownloadStatus.DOWNLOADING) 0 else 1 }
                    .thenBy { it.queueOrder }
                    .thenBy { it.galleryId }
            )
    }

    val pendingHiddenKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.hiddenKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("dl:") }
        }
    }.value
    val exitingKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.exitingKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("dl:") }
        }
    }.value
    val restoredKeys = remember(undoController) {
        derivedStateOf<Set<String>> {
            val keys = undoController?.restoredBounceKeys.orEmpty()
            if (keys.isEmpty()) emptySet() else keys.filterTo(HashSet()) { it.startsWith("dl:") }
        }
    }.value
    var committingPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(state.items) {
        if (committingPaths.isNotEmpty()) {
            val present = state.items.mapTo(HashSet(state.items.size)) { it.folderPath }
            val remaining = committingPaths.filterTo(HashSet()) { it in present }
            if (remaining.size != committingPaths.size) {
                committingPaths = remaining
            }
        }
    }
    val visibleItems = remember(state.items, pendingHiddenKeys, committingPaths) {
        if (pendingHiddenKeys.isEmpty() && committingPaths.isEmpty()) {
            state.items
        } else {
            state.items.filterNot {
                "dl:${it.folderPath}" in pendingHiddenKeys || it.folderPath in committingPaths
            }
        }
    }

    val groupedSections = remember(visibleItems, settings.libraryGroupBy, settings.collapsedLibraryGroupKeys) {
        LibraryShelfPolicy.buildGroupedSections(
            items = visibleItems,
            groupBy = settings.libraryGroupBy,
            collapsedKeys = settings.collapsedLibraryGroupKeys
        )
    }

    val searchDraft by viewModel.downloadedSearchDraft.collectAsState()
    var showShelfStudioSheet by remember { mutableStateOf(false) }
    LaunchedEffect(externalOpenStudioNonce) {
        if (externalOpenStudioNonce > 0) {
            showShelfStudioSheet = true
        }
    }
    var showExportMenu by remember { mutableStateOf(false) }
    var activeBatchExport by remember { mutableStateOf<ActiveDownloadedBatchExportState?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingBatchDeleteSnapshots by remember { mutableStateOf<List<DownloadedCoverArcSnapshot>>(emptyList()) }
    var pendingSingleDeleteItem by remember { mutableStateOf<LocalGalleryItem?>(null) }
    var pendingSingleDeleteSnapshot by remember { mutableStateOf<DownloadedCoverArcSnapshot?>(null) }
    var downloadQueueExpanded by rememberSaveable { mutableStateOf(true) }
    var lastSelectedPathsCount by remember { mutableIntStateOf(0) }
    if (state.selectedPaths.isNotEmpty()) {
        lastSelectedPathsCount = state.selectedPaths.size
    }
    var showColdShimmer by remember { mutableStateOf(false) }

    LaunchedEffect(isSessionLocked) {
        if (isSessionLocked) {
            activeBatchExport = null
        }
    }

    fun isLocalItemMasked(item: LocalGalleryItem): Boolean {
        return avoidedIds.isNotEmpty() &&
            item.tags.hasAnyId(avoidedIds) &&
            (item.id <= 0 || item.id !in revealedIds)
    }

    fun triggerBatchExport(format: GalleryExportFormat) {
        showExportMenu = false
        val targets = state.items.filter { it.folderPath in state.selectedPaths }
        if (targets.isEmpty()) return
        val summary = if (targets.size == 1) {
            targets.first().title
        } else {
            "${targets.size} galleries"
        }
        val workIds = viewModel.exportSelectedDownloaded(format)
        if (workIds.isNotEmpty()) {
            activeBatchExport = ActiveDownloadedBatchExportState(
                items = targets,
                format = format,
                workIds = workIds,
                titleSummary = summary
            )
        }
    }
    val scrollCommand by viewModel.downloadedScrollCommand.collectAsState()
    val gridState = rememberDeterministicGridState(
        tracker = viewModel.downloadedScrollTracker,
        command = scrollCommand,
        datasetVersion = Triple(state.query, state.selectedFolder, state.items.firstOrNull()?.folderPath)
    )

    LaunchedEffect(state.loading, state.backgroundSyncing, state.loadedOnce, state.items.isEmpty()) {
        val coldScanning = !state.loadedOnce && (state.loading || state.backgroundSyncing) && state.items.isEmpty()
        if (coldScanning) {
            delay(160L)
            showColdShimmer = !state.loadedOnce && (state.loading || state.backgroundSyncing) && state.items.isEmpty()
        } else {
            showColdShimmer = false
        }
    }

    LaunchedEffect(gridState, tabOverlayActive) {
        if (!tabOverlayActive) return@LaunchedEffect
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

    val activeFilterBadgeCount = state.filterState.activeChipCount +
        (if (settings.libraryGroupBy != LibraryGroupBy.NONE) 1 else 0) +
        (if (state.selectedFolder != null) 1 else 0)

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
                    label = "downloadedTopBarMode"
                ) { inSelectionMode ->
                    if (inSelectionMode) {
                        val displayedSelectedCount = if (state.selectedPaths.isNotEmpty()) {
                            state.selectedPaths.size
                        } else {
                            lastSelectedPathsCount
                        }
                        FluentTopBar(
                            title = "$displayedSelectedCount selected",
                            onBack = { viewModel.clearDownloadedSelection() },
                            actions = {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_select_all,
                                    contentDescription = "Select all",
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                    onClick = { viewModel.selectAllDownloaded() }
                                )
                                Box {
                                    FluentIconButton(
                                        iconRes = R.drawable.ic_archive,
                                        contentDescription = "Export PDF, CBZ, or ZIP",
                                        size = 40.dp,
                                        iconSize = 20.dp,
                                        onClick = { showExportMenu = true }
                                    )
                                    androidx.compose.material3.DropdownMenu(
                                        expanded = showExportMenu && !isSessionLocked,
                                        onDismissRequest = { showExportMenu = false }
                                    ) {
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Export as PDF (.pdf)") },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_pdf),
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                triggerBatchExport(GalleryExportFormat.PDF)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Export as CBZ (.cbz)") },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_archive),
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                triggerBatchExport(GalleryExportFormat.CBZ)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Export as ZIP (.zip)") },
                                            leadingIcon = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_archive),
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            },
                                            onClick = {
                                                triggerBatchExport(GalleryExportFormat.ZIP)
                                            }
                                        )
                                    }
                                }
                                FluentIconButton(
                                    iconRes = R.drawable.ic_delete,
                                    contentDescription = "Delete selected",
                                    tint = fluent.danger,
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                    onClick = {
                                        val selectedItems = visibleItems.filter { it.folderPath in state.selectedPaths }
                                        val visibleSnapshots = selectedItems
                                            .mapNotNull { item ->
                                                val rect = coverBoundsByPath[item.folderPath] ?: return@mapNotNull null
                                                if (rect.width <= 1f || rect.height <= 1f) return@mapNotNull null
                                                DownloadedCoverArcSnapshot(
                                                    rect = rect,
                                                    coverModel = item.coverFilePath.takeIf { it.isNotBlank() },
                                                    isMasked = isLocalItemMasked(item)
                                                )
                                            }
                                            .take(4)
                                        pendingBatchDeleteSnapshots = visibleSnapshots.ifEmpty {
                                            selectedItems.take(1).map { item ->
                                                DownloadedCoverArcSnapshot(
                                                    rect = Rect.Zero,
                                                    coverModel = item.coverFilePath.takeIf { it.isNotBlank() },
                                                    isMasked = isLocalItemMasked(item)
                                                )
                                            }
                                        }
                                        showDeleteConfirm = true
                                    }
                                )
                            }
                        )
                    } else {
                        val isFilteredView = state.query.isNotBlank() || state.filterState.isActive
                        val subtitleText = when {
                            !state.loadedOnce && state.items.isEmpty() && (state.loading || state.backgroundSyncing) ->
                                "Scanning library..."
                            state.selectedFolder != null ->
                                "${visibleItems.size} in folder${if (activeDownloads.isNotEmpty()) " · ${activeDownloads.size} active" else ""}"
                            isFilteredView && state.totalUnfilteredCount > 0 ->
                                "${visibleItems.size} of ${state.totalUnfilteredCount} offline"
                            else ->
                                "${visibleItems.size} offline${if (activeDownloads.isNotEmpty()) " · ${activeDownloads.size} active" else ""}"
                        }
                        FluentTopBar(
                            title = "Downloaded",
                            subtitle = subtitleText,
                            actions = {
                                Box {
                                    FluentIconButton(
                                        iconRes = R.drawable.ic_sort,
                                        contentDescription = if (activeFilterBadgeCount > 0) {
                                            "Filter, group & display ($activeFilterBadgeCount active)"
                                        } else {
                                            "Filter, group & display"
                                        },
                                        containerColor = if (activeFilterBadgeCount > 0) fluent.accentContainer else Color.Transparent,
                                        tint = if (activeFilterBadgeCount > 0) fluent.accent else fluent.textPrimary,
                                        onClick = { showShelfStudioSheet = true }
                                    )
                                    if (activeFilterBadgeCount > 0) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                                .clip(CircleShape)
                                                .background(fluent.accent)
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                                .clearAndSetSemantics {},
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = activeFilterBadgeCount.toString(),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                                color = fluent.onAccent,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        )
                    }
                }

                FluentExpandableSection(
                    visible = state.selectionMode && state.selectedPaths.size >= 2,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val displayedRangeCount = if (state.selectedPaths.isNotEmpty()) {
                        state.selectedPaths.size
                    } else {
                        lastSelectedPathsCount
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "$displayedRangeCount of ${visibleItems.size} offline",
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
                                        viewModel.setDownloadedSearchDraft("", immediate = true)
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

                val directJumpTarget = remember(searchOpen, state.selectionMode, searchDraft) {
                    if (searchOpen && !state.selectionMode && searchDraft.isNotBlank()) {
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
                            onOpenOriginalGallery(id)
                        }
                    }
                )

                FluentExpandableSection(
                    visible = !state.selectionMode && (state.filterState.isActive || settings.libraryGroupBy != LibraryGroupBy.NONE),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ActiveShelfSummaryBar(
                        filterState = state.filterState,
                        groupBy = settings.libraryGroupBy,
                        onOpenStudio = { showShelfStudioSheet = true },
                        onClear = {
                            viewModel.updateDownloadedFilter(LibraryFilterState.EMPTY)
                            viewModel.container.settingsStore.setLibraryGroupBy(LibraryGroupBy.NONE)
                        }
                    )
                }

                val warningBanner = diagnostics.warningMessage
                var lastWarningBanner by remember { mutableStateOf("") }
                if (!warningBanner.isNullOrBlank()) {
                    lastWarningBanner = warningBanner
                }
                val needsAllFilesGrant = diagnostics.hasAccessDeniedRoot &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    !viewModel.container.storageTree.isExternalStorageManager()
                FluentExpandableSection(
                    visible = !warningBanner.isNullOrBlank() && state.items.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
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
                                text = warningBanner?.takeIf { it.isNotBlank() } ?: lastWarningBanner,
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

        val contentBlurRadius = if (peekMounted) 6.dp else 5.dp
        val navBarInset = rememberMainShellNavBarInset()

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .recordAndSoftenContentBackdrop(
                    backdropState = cardBackdropState,
                    active = anyOverlayActive,
                    blurRadius = contentBlurRadius,
                    canvasColor = fluent.canvas,
                    isTabActive = tabOverlayActive,
                    onBoundsInRootChanged = { rect ->
                        if (tabOverlayActive) {
                            shellBridge?.reportTabContentBounds(MainShellTab.DOWNLOADED.ordinal, rect)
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
                        columns = rawColumns,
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
                visibleItems.isEmpty() && activeDownloads.isEmpty() -> {
                    val hasActiveFilter = state.query.isNotBlank() ||
                        state.selectedFolder != null ||
                        state.filterState.isActive
                    val needsAllFilesGrant = diagnostics.hasAccessDeniedRoot &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        !viewModel.container.storageTree.isExternalStorageManager()
                    when {
                        hasActiveFilter -> {
                            val trimmedQuery = state.query.trim()
                            var looseningSuggestions by remember(
                                state.query,
                                state.filterState,
                                state.selectedFolder,
                                allLibraryItems.size
                            ) { mutableStateOf<List<LucianFilterLooseningSuggestion>>(emptyList()) }
                            var typoSuggestion by remember(
                                state.query,
                                state.filterState,
                                state.selectedFolder,
                                allLibraryItems.size
                            ) { mutableStateOf<Pair<String, String>?>(null) }

                            val activeFilterChips = remember(
                                trimmedQuery,
                                state.filterState,
                                state.selectedFolder
                            ) {
                                buildDownloadedActiveFilterChips(
                                    trimmedQuery = trimmedQuery,
                                    filterState = state.filterState,
                                    selectedFolder = state.selectedFolder,
                                    onUpdateQuery = { nextQuery ->
                                        floatInRevealActive = true
                                        viewModel.setDownloadedSearchDraft(nextQuery, immediate = true)
                                    },
                                    onUpdateFilter = { nextFilter ->
                                        floatInRevealActive = true
                                        viewModel.updateDownloadedFilter(nextFilter)
                                    },
                                    onClearFolder = {
                                        floatInRevealActive = true
                                        viewModel.updateDownloadedFolderFilter(null)
                                    }
                                )
                            }

                            LaunchedEffect(
                                allLibraryItems,
                                trimmedQuery,
                                state.filterState,
                                state.selectedFolder,
                                resumeById,
                                archiveResumeByPath,
                                favIdsSet
                            ) {
                                if (allLibraryItems.isEmpty()) {
                                    looseningSuggestions = emptyList()
                                    typoSuggestion = null
                                    return@LaunchedEffect
                                }
                                val computed = computeDownloadedRecoveryPlan(
                                    allLibraryItems = allLibraryItems,
                                    trimmedQuery = trimmedQuery,
                                    filterState = state.filterState,
                                    selectedFolder = state.selectedFolder,
                                    resumeById = resumeById,
                                    archiveByPath = archiveResumeByPath,
                                    favIds = favIdsSet,
                                    container = viewModel.container,
                                    onUpdateQuery = { nextQuery ->
                                        floatInRevealActive = true
                                        viewModel.setDownloadedSearchDraft(nextQuery, immediate = true)
                                    },
                                    onUpdateFilter = { nextFilter ->
                                        floatInRevealActive = true
                                        viewModel.updateDownloadedFilter(nextFilter)
                                    },
                                    onClearFolder = {
                                        floatInRevealActive = true
                                        viewModel.updateDownloadedFolderFilter(null)
                                    }
                                )
                                looseningSuggestions = computed.first
                                typoSuggestion = computed.second
                            }

                            val clearAllFilters: () -> Unit = {
                                floatInRevealActive = true
                                viewModel.setDownloadedSearchDraft("", immediate = true)
                                viewModel.updateDownloadedFilter(LibraryFilterState.EMPTY)
                                if (state.selectedFolder != null) {
                                    viewModel.updateDownloadedFolderFilter(null)
                                }
                            }
                            val sub = when {
                                looseningSuggestions.isNotEmpty() && state.totalUnfilteredCount > 0 ->
                                    "0 of ${state.totalUnfilteredCount} offline galleries match. Remove one filter to reveal matches."
                                state.totalUnfilteredCount > 0 ->
                                    "0 of ${state.totalUnfilteredCount} offline galleries match the active search or shelf filter."
                                else ->
                                    "No offline galleries match the active search or shelf filter."
                            }
                            LucianEmptySearchRecovery(
                                headline = "No matching offline galleries",
                                subtitle = sub,
                                modifier = Modifier.fillMaxSize(),
                                activeFilters = activeFilterChips,
                                looseningSuggestions = looseningSuggestions,
                                typoSuggestionLabel = typoSuggestion?.first,
                                onApplyTypoSuggestion = typoSuggestion?.second?.let { suggestedQuery ->
                                    {
                                        floatInRevealActive = true
                                        viewModel.setDownloadedSearchDraft(suggestedQuery, immediate = true)
                                    }
                                },
                                fallbackActionLabel = "Clear Filters",
                                onFallbackAction = clearAllFilters,
                                secondaryActionLabel = if (trimmedQuery.isNotEmpty()) {
                                    "Search Online for \"$trimmedQuery\""
                                } else {
                                    null
                                },
                                onSecondaryAction = if (trimmedQuery.isNotEmpty()) {
                                    { onSearchOnlineQuery(trimmedQuery) }
                                } else {
                                    null
                                },
                                onResetFilters = if (activeFilterChips.size >= 2) clearAllFilters else null,
                                bottomPadding = rememberMainShellBottomPadding(extra = 12.dp)
                            )
                        }
                        needsAllFilesGrant -> {
                            FluentEmptyState(
                                title = "Storage permission required",
                                subtitle = diagnostics.warningMessage
                                    ?: "Grant All Files Access so Meta can read your shared NClientV3/Download library.",
                                actionLabel = "Grant All Files Access",
                                emptyKind = FluentEmptyKind.DOWNLOADED,
                                bottomPadding = rememberMainShellBottomPadding(extra = 12.dp),
                                onAction = { launchAllFilesAccessSettings() }
                            )
                        }
                        else -> {
                            FluentEmptyState(
                                title = "No downloaded galleries",
                                subtitle = diagnostics.warningMessage
                                    ?: "Downloaded galleries, CBZ/ZIP/PDF archives, and copied NClientV3/Download folders appear here automatically.",
                                actionLabel = "Rescan Storage",
                                emptyKind = FluentEmptyKind.DOWNLOADED,
                                bottomPadding = rememberMainShellBottomPadding(extra = 12.dp),
                                onAction = { viewModel.loadDownloaded(forceRescan = true, userInitiated = true) }
                            )
                        }
                    }
                }
                else -> {
                    val bottomPadding = rememberMainShellBottomPadding(extra = 128.dp)
                    val fastScrollerBottomPadding = rememberMainShellBottomPadding(extra = 182.dp)
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(effectiveColumns),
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
                                item(
                                    key = "active_download_queue_header",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "active_download_header"
                                ) {
                                    ActiveDownloadQueueHeaderBar(
                                        items = activeDownloads,
                                        expanded = downloadQueueExpanded,
                                        onToggleExpand = { downloadQueueExpanded = !downloadQueueExpanded },
                                        onPauseAll = { viewModel.container.downloadRepository.pauseAll() },
                                        onResumeAll = { viewModel.container.downloadRepository.resumeAll() },
                                        modifier = lucianAnimateGridItem()
                                    )
                                }
                                if (downloadQueueExpanded) {
                                    items(
                                        items = activeDownloads,
                                        key = { "active_${it.galleryId}" },
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = { "active_download" }
                                    ) { active ->
                                        val isHead = activeDownloads.firstOrNull()?.galleryId == active.galleryId
                                        ActiveDownloadCompactCard(
                                            item = active,
                                            canMoveToTop = activeDownloads.size > 1 && !isHead,
                                            onOpenOriginal = {
                                                if (searchOpen) onCloseSearch()
                                                onOpenOriginalGallery(active.galleryId)
                                            },
                                            onMoveToTop = { viewModel.container.downloadRepository.moveToTop(active.galleryId) },
                                            onRetry = { viewModel.container.downloadRepository.retryDownload(active.galleryId) },
                                            onTogglePause = { viewModel.container.downloadRepository.togglePause(active.galleryId) },
                                            onCancel = { viewModel.container.downloadRepository.cancel(active.galleryId) },
                                            modifier = lucianAnimateGridItem()
                                        )
                                    }
                                }
                            }

                            if (settings.libraryGroupBy != LibraryGroupBy.NONE && groupedSections.isNotEmpty()) {
                                groupedSections.forEach { section ->
                                    item(
                                        key = "group_hdr_${section.groupKey}",
                                        span = { GridItemSpan(maxLineSpan) },
                                        contentType = "group_header"
                                    ) {
                                        CollapsibleLibraryGroupHeader(
                                            title = section.title,
                                            count = section.totalCount,
                                            collapsed = section.collapsed,
                                            onToggle = { viewModel.toggleCollapsedLibraryGroup(section.groupKey) },
                                            modifier = if (reduceMotion) {
                                                Modifier
                                            } else {
                                                Modifier.animateItem(
                                                    fadeInSpec = tween(durationMillis = 220, easing = LucianMotionTokens.Ease),
                                                    placementSpec = DownloadedSiblingPlacementSpec,
                                                    fadeOutSpec = null
                                                )
                                            }
                                        )
                                    }
                                    if (!section.collapsed) {
                                        itemsIndexed(
                                            items = section.items,
                                            key = { _, it -> "grp_${section.groupKey}_${it.folderPath}" },
                                            contentType = { _, _ -> "local_gallery_card" }
                                        ) { itemIdx, localItem ->
                                            val itemUndoKey = "dl:${localItem.folderPath}"
                                            val isSelected = localItem.folderPath in state.selectedPaths
                                            val summary = remember(localItem) { localItem.toSummary() }
                                            val subtitleMeta = remember(localItem) {
                                                LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                                            }
                                            val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                                localItem,
                                                resumeById,
                                                archiveResumeByPath
                                            )
                                            val itemPlacementModifier = if (reduceMotion) {
                                                Modifier
                                            } else {
                                                Modifier.animateItem(
                                                    fadeInSpec = if (itemUndoKey in restoredKeys) {
                                                        null
                                                    } else {
                                                        tween(durationMillis = 220, easing = LucianMotionTokens.Ease)
                                                    },
                                                    placementSpec = DownloadedSiblingPlacementSpec,
                                                    fadeOutSpec = null
                                                )
                                            }
                                            FluentGalleryCard(
                                                gallery = summary,
                                                modifier = itemPlacementModifier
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
                                                        coverBoundsByPath[localItem.folderPath] = Rect(
                                                            left = pos.x,
                                                            top = pos.y,
                                                            right = pos.x + coords.size.width.toFloat(),
                                                            bottom = pos.y + coords.size.height.toFloat()
                                                        )
                                                    }
                                                },
                                                showTitles = settings.showTitles,
                                                displayMode = settings.libraryDisplayMode,
                                                subtitleMeta = subtitleMeta,
                                                enableSelection = true,
                                                selectionMode = state.selectionMode,
                                                selected = isSelected,
                                                resumePage = resolvedResume,
                                                isHiddenForPeek = cardBackdropState.isPeekingCard(localItem.id, localItem.folderPath) ||
                                    contextMenuTarget?.matchesCard(localItem.id, localItem.folderPath) == true,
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
                                                            showDownloadedBadgeOnCard = false,
                                                            localCoverPath = localItem.coverFilePath,
                                                            isFavorite = localItem.id > 0 && localItem.id in favIdsSet,
                                                            resumePage = resolvedResume,
                                                            canSelectMultiple = true,
                                                            onSelectMultiple = { viewModel.toggleDownloadedSelection(localItem.folderPath) },
                                                            displayMode = settings.libraryDisplayMode,
                                                            showTitles = settings.showTitles,
                                                            subtitleMeta = subtitleMeta,
                                                            localItemForExport = localItem,
                                                            destructiveLabel = "Delete",
                                                            onDestructiveActionWithCoverRect = { fallbackCoverRect ->
                                                                val snappedRect = coverBoundsByPath[localItem.folderPath]
                                                                    ?.takeIf { it.width > 1f && it.height > 1f }
                                                                    ?: fallbackCoverRect
                                                                val snap = DownloadedCoverArcSnapshot(
                                                                    rect = snappedRect,
                                                                    coverModel = localItem.coverFilePath.takeIf { it.isNotBlank() },
                                                                    isMasked = isLocalItemMasked(localItem)
                                                                )
                                                                if (undoController != null) {
                                                                    flyingArcController?.launchArc(
                                                                        sourceRectInRoot = snap.rect,
                                                                        coverModel = snap.coverModel,
                                                                        isMasked = snap.isMasked,
                                                                        targetKind = FlyingArcTargetKind.DELETE_TRASH
                                                                    )
                                                                    val itemKey = "dl:${localItem.folderPath}"
                                                                    val label = localItem.title.takeIf { it.isNotBlank() }?.let { "Deleted \"$it\"" }
                                                                        ?: "Deleted gallery"
                                                                    undoController.stageDelete(
                                                                        scopeKey = "downloaded",
                                                                        itemKeys = setOf(itemKey),
                                                                        description = label,
                                                                        exitDelayMs = if (reduceMotion) 0L else 320L,
                                                                        onUndo = {},
                                                                        onCommit = {
                                                                            val targetPath = localItem.folderPath
                                                                            committingPaths = committingPaths + targetPath
                                                                            val (removed, _) = viewModel.deleteLocalDownloadedItems(listOf(localItem))
                                                                            if (removed == 0) {
                                                                                committingPaths = committingPaths - targetPath
                                                                                viewModel.showToast("Could not delete gallery from storage")
                                                                            }
                                                                        }
                                                                    )
                                                                } else {
                                                                    pendingSingleDeleteSnapshot = snap
                                                                    pendingSingleDeleteItem = localItem
                                                                }
                                                            },
                                                            isArcMasked = isLocalItemMasked(localItem)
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
                                itemsIndexed(
                                    items = visibleItems,
                                    key = { _, it -> it.folderPath },
                                    contentType = { _, _ -> "local_gallery_card" }
                                ) { itemIdx, localItem ->
                                    val itemUndoKey = "dl:${localItem.folderPath}"
                                    val isSelected = localItem.folderPath in state.selectedPaths
                                    val summary = remember(localItem) { localItem.toSummary() }
                                    val subtitleMeta = remember(localItem) {
                                        LibraryShelfPolicy.formatLocalItemSubtitle(localItem)
                                    }
                                    val resolvedResume = LibraryShelfPolicy.resolveResumePageForLocalItem(
                                        localItem,
                                        resumeById,
                                        archiveResumeByPath
                                    )
                                    val itemPlacementModifier = if (reduceMotion) {
                                        Modifier
                                    } else {
                                        Modifier.animateItem(
                                            fadeInSpec = if (itemUndoKey in restoredKeys) {
                                                null
                                            } else {
                                                tween(durationMillis = 220, easing = LucianMotionTokens.Ease)
                                            },
                                            placementSpec = DownloadedSiblingPlacementSpec,
                                            fadeOutSpec = null
                                        )
                                    }
                                    FluentGalleryCard(
                                        gallery = summary,
                                        modifier = itemPlacementModifier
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
                                                coverBoundsByPath[localItem.folderPath] = Rect(
                                                    left = pos.x,
                                                    top = pos.y,
                                                    right = pos.x + coords.size.width.toFloat(),
                                                    bottom = pos.y + coords.size.height.toFloat()
                                                )
                                            }
                                        },
                                        showTitles = settings.showTitles,
                                        displayMode = settings.libraryDisplayMode,
                                        subtitleMeta = subtitleMeta,
                                        enableSelection = true,
                                        selectionMode = state.selectionMode,
                                        selected = isSelected,
                                        resumePage = resolvedResume,
                                        isHiddenForPeek = cardBackdropState.isPeekingCard(localItem.id, localItem.folderPath) ||
                                    contextMenuTarget?.matchesCard(localItem.id, localItem.folderPath) == true,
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
                                                    showDownloadedBadgeOnCard = false,
                                                    localCoverPath = localItem.coverFilePath,
                                                    isFavorite = localItem.id > 0 && localItem.id in favIdsSet,
                                                    resumePage = resolvedResume,
                                                    canSelectMultiple = true,
                                                    onSelectMultiple = { viewModel.toggleDownloadedSelection(localItem.folderPath) },
                                                    displayMode = settings.libraryDisplayMode,
                                                    showTitles = settings.showTitles,
                                                    subtitleMeta = subtitleMeta,
                                                    localItemForExport = localItem,
                                                    destructiveLabel = "Delete",
                                                    onDestructiveActionWithCoverRect = { fallbackCoverRect ->
                                                        val snappedRect = coverBoundsByPath[localItem.folderPath]
                                                            ?.takeIf { it.width > 1f && it.height > 1f }
                                                            ?: fallbackCoverRect
                                                        val snap = DownloadedCoverArcSnapshot(
                                                            rect = snappedRect,
                                                            coverModel = localItem.coverFilePath.takeIf { it.isNotBlank() },
                                                            isMasked = isLocalItemMasked(localItem)
                                                        )
                                                        if (undoController != null) {
                                                            flyingArcController?.launchArc(
                                                                sourceRectInRoot = snap.rect,
                                                                coverModel = snap.coverModel,
                                                                isMasked = snap.isMasked,
                                                                targetKind = FlyingArcTargetKind.DELETE_TRASH
                                                            )
                                                            val itemKey = "dl:${localItem.folderPath}"
                                                            val label = localItem.title.takeIf { it.isNotBlank() }?.let { "Deleted \"$it\"" }
                                                                ?: "Deleted gallery"
                                                            undoController.stageDelete(
                                                                scopeKey = "downloaded",
                                                                itemKeys = setOf(itemKey),
                                                                description = label,
                                                                exitDelayMs = if (reduceMotion) 0L else 320L,
                                                                onUndo = {},
                                                                onCommit = {
                                                                    val targetPath = localItem.folderPath
                                                                    committingPaths = committingPaths + targetPath
                                                                    val (removed, _) = viewModel.deleteLocalDownloadedItems(listOf(localItem))
                                                                    if (removed == 0) {
                                                                        committingPaths = committingPaths - targetPath
                                                                        viewModel.showToast("Could not delete gallery from storage")
                                                                    }
                                                                }
                                                            )
                                                        } else {
                                                            pendingSingleDeleteSnapshot = snap
                                                            pendingSingleDeleteItem = localItem
                                                        }
                                                    },
                                                    isArcMasked = isLocalItemMasked(localItem)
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

                        if (settings.libraryGroupBy == LibraryGroupBy.NONE) {
                            val visibleQueueItems = if (downloadQueueExpanded) activeDownloads.size else 0
                            val queueHeaderSlots = if (activeDownloads.isNotEmpty()) 1 else 0
                            FluentGridFastScroller(
                                gridState = gridState,
                                itemCount = visibleItems.size + visibleQueueItems + queueHeaderSlots,
                                bottomPadding = fastScrollerBottomPadding,
                                bubbleLabelForIndex = { idx ->
                                    val headerOffset = visibleQueueItems + queueHeaderSlots
                                    val localIdx = (idx - headerOffset).coerceAtLeast(0)
                                    visibleItems.getOrNull(localIdx)?.title?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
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
            onSearchArtist = { q, _ -> onSearchOnlineQuery(q) },
            onFavoriteChanged = { _, _ -> viewModel.refreshFavoriteIdsSet() },
            bottomSafeInset = FluentBottomBarContentClearance + navBarInset
        )
        }
    }

    if (showShelfStudioSheet) {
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
            onDismiss = { showShelfStudioSheet = false },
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
        ConfirmActionSheet(
            title = "Delete Downloaded Galleries",
            message = "Permanently remove ${state.selectedPaths.size} selected gallery item(s) from storage?",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = {
                showDeleteConfirm = false
                pendingBatchDeleteSnapshots = emptyList()
            },
            onConfirm = {
                val selectedPathsSnapshot = state.selectedPaths
                val targetsToDelete = visibleItems.filter { it.folderPath in selectedPathsSnapshot }
                val snapshots = pendingBatchDeleteSnapshots
                showDeleteConfirm = false
                pendingBatchDeleteSnapshots = emptyList()
                if (flyingArcController != null && snapshots.isNotEmpty()) {
                    val first = snapshots.first()
                    flyingArcController.launchArc(
                        sourceRectInRoot = first.rect,
                        coverModel = first.coverModel,
                        isMasked = first.isMasked,
                        targetKind = FlyingArcTargetKind.DELETE_TRASH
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
                                    targetKind = FlyingArcTargetKind.DELETE_TRASH
                                )
                            }
                        }
                    }
                }
                if (undoController != null && targetsToDelete.isNotEmpty()) {
                    viewModel.clearDownloadedSelection()
                    val keys = targetsToDelete.mapTo(LinkedHashSet(targetsToDelete.size)) {
                        "dl:${it.folderPath}"
                    }
                    val count = targetsToDelete.size
                    val description = if (count == 1) {
                        targetsToDelete.first().title.takeIf { it.isNotBlank() }?.let { "Deleted \"$it\"" }
                            ?: "Deleted gallery"
                    } else {
                        "Deleted $count galleries"
                    }
                    undoController.stageDelete(
                        scopeKey = "downloaded",
                        itemKeys = keys,
                        description = description,
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            val targetPaths = targetsToDelete.mapTo(HashSet(targetsToDelete.size)) { it.folderPath }
                            committingPaths = committingPaths + targetPaths
                            val (removed, _) = viewModel.deleteLocalDownloadedItems(targetsToDelete)
                            if (removed == 0) {
                                committingPaths = committingPaths - targetPaths
                                viewModel.showToast("Could not delete gallery from storage")
                            } else if (removed < targetsToDelete.size) {
                                delay(400L)
                                committingPaths = committingPaths - targetPaths
                            }
                        }
                    )
                } else {
                    viewModel.deleteSelectedDownloaded()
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
                pendingSingleDeleteSnapshot = null
            },
            onConfirm = {
                val snap = pendingSingleDeleteSnapshot
                pendingSingleDeleteItem = null
                pendingSingleDeleteSnapshot = null
                if (snap != null) {
                    flyingArcController?.launchArc(
                        sourceRectInRoot = snap.rect,
                        coverModel = snap.coverModel,
                        isMasked = snap.isMasked,
                        targetKind = FlyingArcTargetKind.DELETE_TRASH
                    )
                }
                if (undoController != null) {
                    val itemKey = "dl:${targetItem.folderPath}"
                    val label = targetItem.title.takeIf { it.isNotBlank() }?.let { "Deleted \"$it\"" }
                        ?: "Deleted gallery"
                    undoController.stageDelete(
                        scopeKey = "downloaded",
                        itemKeys = setOf(itemKey),
                        description = label,
                        exitDelayMs = if (reduceMotion) 0L else 320L,
                        onUndo = {},
                        onCommit = {
                            val targetPath = targetItem.folderPath
                            committingPaths = committingPaths + targetPath
                            val (removed, _) = viewModel.deleteLocalDownloadedItems(listOf(targetItem))
                            if (removed == 0) {
                                committingPaths = committingPaths - targetPath
                                viewModel.showToast("Could not delete gallery from storage")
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

    val batchExportState = activeBatchExport
    if (batchExportState != null) {
        LucianFileExportModal(
            exportWorkIds = batchExportState.workIds,
            formatLabel = batchExportState.format.code.uppercase(),
            titleSummary = batchExportState.titleSummary,
            onDismiss = { activeBatchExport = null },
            onRetry = {
                val retryIds = viewModel.container.downloadRepository.enqueueExportBatch(
                    batchExportState.items,
                    batchExportState.format
                )
                if (retryIds.isNotEmpty()) {
                    activeBatchExport = batchExportState.copy(workIds = retryIds)
                } else {
                    activeBatchExport = null
                    viewModel.showToast("Could not queue export")
                }
            }
        )
    }
}

@Composable
private fun ActiveShelfSummaryBar(
    filterState: LibraryFilterState,
    groupBy: LibraryGroupBy,
    onOpenStudio: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val computedLabel = buildString {
        if (filterState.activePreset != null) {
            append(filterState.activePreset.label)
        } else if (filterState.isActive) {
            append("${filterState.activeChipCount} active filter(s)")
        }
        if (groupBy != LibraryGroupBy.NONE) {
            if (isNotEmpty()) append(" · ")
            append("Grouped by ${groupBy.label}")
        }
    }
    var lastLabel by remember { mutableStateOf("") }
    if (computedLabel.isNotEmpty()) {
        lastLabel = computedLabel
    }
    val label = computedLabel.ifEmpty { lastLabel }
    Surface(
        modifier = modifier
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
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (collapsed) -180f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "libraryGroupChevronRotation"
    )
    Surface(
        modifier = modifier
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
                imageVector = Icons.Rounded.ExpandLess,
                contentDescription = if (collapsed) "Expand group" else "Collapse group",
                tint = fluent.textSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveDownloadQueueHeaderBar(
    items: List<ActiveDownloadState>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -180f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "downloadQueueChevronRotation"
    )
    val runningCount = items.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.NOT_STARTED }
    val pausedCount = items.count { it.status == DownloadStatus.PAUSED }
    val totalSpeedBps = items.sumOf { if (it.status == DownloadStatus.DOWNLOADING) it.bytesPerSecond.coerceAtLeast(0L) else 0L }
    val showBothActions = pausedCount > 0 && runningCount > 0
    val statusSummary = buildString {
        append("$runningCount active")
        if (pausedCount > 0) append(" · $pausedCount paused")
        if (totalSpeedBps > 0L) append(" · ${FormattingUtils.formatByteSize(totalSpeedBps)}/s")
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onToggleExpand),
        shape = RoundedCornerShape(12.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.borderStrong)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Download Queue (${items.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = statusSummary,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!showBothActions) {
                    if (pausedCount > 0) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(onClick = onResumeAll),
                            shape = RoundedCornerShape(9.dp),
                            color = fluent.accentContainer,
                            border = BorderStroke(1.dp, fluent.accent)
                        ) {
                            Text(
                                text = "Resume All",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    } else if (runningCount > 0) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable(onClick = onPauseAll),
                            shape = RoundedCornerShape(9.dp),
                            color = fluent.surfaceElevated,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Text(
                                text = "Pause All",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.ExpandLess,
                    contentDescription = if (expanded) "Collapse download queue" else "Expand download queue",
                    tint = fluent.textSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }
            if (showBothActions) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onResumeAll),
                        shape = RoundedCornerShape(9.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Text(
                            text = "Resume All",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onPauseAll),
                        shape = RoundedCornerShape(9.dp),
                        color = fluent.surfaceElevated,
                        border = BorderStroke(1.dp, fluent.borderStrong)
                    ) {
                        Text(
                            text = "Pause All",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun formatEtaCompact(etaSeconds: Int): String {
    if (etaSeconds <= 0) return ""
    return when {
        etaSeconds < 60 -> "~${etaSeconds}s"
        etaSeconds < 3600 -> "~${etaSeconds / 60}m ${etaSeconds % 60}s"
        else -> "~${etaSeconds / 3600}h ${(etaSeconds % 3600) / 60}m"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveDownloadCompactCard(
    item: ActiveDownloadState,
    canMoveToTop: Boolean,
    onOpenOriginal: () -> Unit,
    onMoveToTop: () -> Unit,
    onRetry: () -> Unit,
    onTogglePause: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val hasError = !item.errorMessage.isNullOrBlank()
    val statusText = when (item.status) {
        DownloadStatus.NOT_STARTED -> "Queued"
        DownloadStatus.DOWNLOADING -> buildString {
            append("${item.progressPercent}% · ${item.downloadedPages}/${item.totalPages}")
            if (item.bytesPerSecond > 0L) {
                append(" · ${FormattingUtils.formatByteSize(item.bytesPerSecond)}/s")
            }
            val etaLabel = formatEtaCompact(item.etaSeconds)
            if (etaLabel.isNotEmpty()) {
                append(" · $etaLabel")
            }
        }
        DownloadStatus.PAUSED -> if (hasError) {
            "Paused · ${item.downloadedPages}/${item.totalPages}"
        } else {
            "Paused · ${item.downloadedPages}/${item.totalPages}"
        }
        DownloadStatus.FINISHED -> "Completed"
        DownloadStatus.CANCELED -> "Canceled"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surfaceElevated,
        border = BorderStroke(1.dp, if (hasError) fluent.danger.copy(alpha = 0.65f) else fluent.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 44.dp, height = 60.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(fluent.sunken)
                        .clickable(onClick = onOpenOriginal)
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
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (hasError) {
                        Text(
                            text = item.errorMessage.orEmpty(),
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
                                hasError -> fluent.danger
                                item.status == DownloadStatus.PAUSED -> fluent.warning
                                else -> fluent.accent
                            },
                            trackColor = fluent.border
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (canMoveToTop) {
                    Surface(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onMoveToTop),
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.VerticalAlignTop,
                                contentDescription = "Move to top of queue",
                                tint = fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                if (hasError) {
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onRetry),
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "Retry",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else {
                    FluentIconButton(
                        iconRes = if (item.status == DownloadStatus.PAUSED) R.drawable.ic_play else R.drawable.ic_pause,
                        contentDescription = if (item.status == DownloadStatus.PAUSED) "Resume" else "Pause",
                        onClick = onTogglePause,
                        size = 36.dp,
                        iconSize = 18.dp,
                        containerColor = fluent.surface
                    )
                }
                FluentIconButton(
                    iconRes = R.drawable.ic_close,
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

private fun formatContainerFilterLabel(format: LocalContainerFormat): String {
    return format.badgeLabel ?: "Folder"
}

private fun matchesDownloadedFolderScope(item: LocalGalleryItem, selectedFolder: String?): Boolean {
    if (selectedFolder.isNullOrBlank()) return true
    val normalizedRoot = selectedFolder.trimEnd('/', '\\')
    val path = item.folderPath
    return path.equals(normalizedRoot, ignoreCase = true) ||
        path.startsWith("$normalizedRoot/", ignoreCase = true) ||
        path.startsWith("$normalizedRoot\\", ignoreCase = true)
}

private fun countDownloadedFilteredMatches(
    pool: List<LocalGalleryItem>,
    selectedFolder: String?,
    filter: LibraryFilterState,
    resumeById: Map<Int, Int>,
    archiveByPath: Map<String, Int>,
    favIds: Set<Int>
): Int {
    var count = 0
    for (item in pool) {
        if (!matchesDownloadedFolderScope(item, selectedFolder)) continue
        val resume = LibraryShelfPolicy.resolveResumePageForLocalItem(item, resumeById, archiveByPath)
        if (LibraryShelfPolicy.matchesFilter(item, filter, resume, favIds)) {
            count++
        }
    }
    return count
}

private fun buildDownloadedActiveFilterChips(
    trimmedQuery: String,
    filterState: LibraryFilterState,
    selectedFolder: String?,
    onUpdateQuery: (String) -> Unit,
    onUpdateFilter: (LibraryFilterState) -> Unit,
    onClearFolder: () -> Unit
): List<LucianActiveFilterChip> {
    val chips = ArrayList<LucianActiveFilterChip>()
    if (!selectedFolder.isNullOrBlank()) {
        val folderName = File(selectedFolder).name.ifBlank { selectedFolder }
        chips.add(
            LucianActiveFilterChip(
                key = "folder_$selectedFolder",
                label = "Folder: $folderName",
                onRemove = onClearFolder
            )
        )
    }
    if (filterState.favoritesOnly) {
        chips.add(
            LucianActiveFilterChip(
                key = "fav_only",
                label = "Favorites Only",
                onRemove = { onUpdateFilter(filterState.copy(favoritesOnly = false, activePreset = null)) }
            )
        )
    }
    val includedFormats = filterState.formats.filterValues { it == TriStateFilterChipState.INCLUDE }.keys
    for ((fmt, st) in filterState.formats) {
        if (st == TriStateFilterChipState.OFF) continue
        val base = formatContainerFilterLabel(fmt)
        val label = when {
            st == TriStateFilterChipState.EXCLUDE -> "Exclude $base"
            includedFormats.size == 1 -> "$base Only"
            else -> base
        }
        chips.add(
            LucianActiveFilterChip(
                key = "fmt_${fmt.name}_${st.name}",
                label = label,
                onRemove = { onUpdateFilter(filterState.withFormat(fmt, TriStateFilterChipState.OFF)) }
            )
        )
    }
    for ((bucket, st) in filterState.progress) {
        if (st == TriStateFilterChipState.OFF) continue
        val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${bucket.label}" else bucket.label
        chips.add(
            LucianActiveFilterChip(
                key = "prog_${bucket.name}_${st.name}",
                label = label,
                onRemove = { onUpdateFilter(filterState.withProgress(bucket, TriStateFilterChipState.OFF)) }
            )
        )
    }
    for ((lang, st) in filterState.languages) {
        if (st == TriStateFilterChipState.OFF) continue
        val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${lang.displayName}" else lang.displayName
        chips.add(
            LucianActiveFilterChip(
                key = "lang_${lang.name}_${st.name}",
                label = label,
                onRemove = { onUpdateFilter(filterState.withLanguage(lang, TriStateFilterChipState.OFF)) }
            )
        )
    }
    for ((len, st) in filterState.lengths) {
        if (st == TriStateFilterChipState.OFF) continue
        val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${len.label}" else len.label
        chips.add(
            LucianActiveFilterChip(
                key = "len_${len.name}_${st.name}",
                label = label,
                onRemove = { onUpdateFilter(filterState.withLength(len, TriStateFilterChipState.OFF)) }
            )
        )
    }
    if (trimmedQuery.isNotEmpty()) {
        val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmedQuery)
        if (clauses.isNotEmpty()) {
            clauses.forEachIndexed { idx, clause ->
                chips.add(
                    LucianActiveFilterChip(
                        key = "q_${idx}_${clause.rawClause}",
                        label = clause.displayLabel,
                        onRemove = { onUpdateQuery(clause.remainingQuery) }
                    )
                )
            }
        } else {
            chips.add(
                LucianActiveFilterChip(
                    key = "query_all",
                    label = "\"$trimmedQuery\"",
                    onRemove = { onUpdateQuery("") }
                )
            )
        }
    }
    return chips
}

private suspend fun computeDownloadedRecoveryPlan(
    allLibraryItems: List<LocalGalleryItem>,
    trimmedQuery: String,
    filterState: LibraryFilterState,
    selectedFolder: String?,
    resumeById: Map<Int, Int>,
    archiveByPath: Map<String, Int>,
    favIds: Set<Int>,
    container: com.kana.meta.data.MetaContainer,
    onUpdateQuery: (String) -> Unit,
    onUpdateFilter: (LibraryFilterState) -> Unit,
    onClearFolder: () -> Unit
): Pair<List<LucianFilterLooseningSuggestion>, Pair<String, String>?> = withContext(Dispatchers.Default) {
    val searchLimit = allLibraryItems.size.coerceAtLeast(500)
    val queryMatchedPool = if (trimmedQuery.isBlank()) {
        allLibraryItems
    } else {
        container.gallerySearchIndex.searchLocalGalleries(
            query = trimmedQuery,
            items = allLibraryItems,
            limit = searchLimit
        )
    }

    val candidates = ArrayList<LucianFilterLooseningSuggestion>()

    if (!selectedFolder.isNullOrBlank()) {
        val countWithoutFolder = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = null,
            filter = filterState,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (countWithoutFolder > 0) {
            val folderName = File(selectedFolder).name.ifBlank { selectedFolder }
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_folder_$selectedFolder",
                    filterLabel = "Folder: $folderName",
                    predictedCount = countWithoutFolder,
                    onApply = onClearFolder
                )
            )
        }
    }

    if (filterState.favoritesOnly) {
        val nextFilter = filterState.copy(favoritesOnly = false, activePreset = null)
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_fav_only",
                    filterLabel = "Favorites Only",
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }

    val includedFormats = filterState.formats.filterValues { it == TriStateFilterChipState.INCLUDE }.keys
    for ((fmt, st) in filterState.formats) {
        if (st == TriStateFilterChipState.OFF) continue
        if (st == TriStateFilterChipState.INCLUDE && includedFormats.size > 1) continue
        val nextFilter = filterState.withFormat(fmt, TriStateFilterChipState.OFF)
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            val base = formatContainerFilterLabel(fmt)
            val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude $base" else "$base Only"
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_fmt_${fmt.name}_${st.name}",
                    filterLabel = label,
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }
    if (includedFormats.size > 1) {
        val nextFilter = filterState.copy(
            formats = filterState.formats.filterValues { it == TriStateFilterChipState.EXCLUDE },
            activePreset = null
        )
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            val label = if (filterState.activePreset == SmartShelfPreset.ARCHIVES_ONLY) {
                "Archives Only"
            } else {
                includedFormats.joinToString(" / ") { formatContainerFilterLabel(it) }
            }
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_fmt_includes",
                    filterLabel = label,
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }

    val includedProgress = filterState.progress.filterValues { it == TriStateFilterChipState.INCLUDE }.keys
    for ((bucket, st) in filterState.progress) {
        if (st == TriStateFilterChipState.OFF) continue
        if (st == TriStateFilterChipState.INCLUDE && includedProgress.size > 1) continue
        val nextFilter = filterState.withProgress(bucket, TriStateFilterChipState.OFF)
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${bucket.label}" else bucket.label
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_prog_${bucket.name}_${st.name}",
                    filterLabel = label,
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }
    if (includedProgress.size > 1) {
        val nextFilter = filterState.copy(
            progress = filterState.progress.filterValues { it == TriStateFilterChipState.EXCLUDE },
            activePreset = null
        )
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_prog_includes",
                    filterLabel = includedProgress.joinToString(" / ") { it.label },
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }

    val includedLanguages = filterState.languages.filterValues { it == TriStateFilterChipState.INCLUDE }.keys
    for ((lang, st) in filterState.languages) {
        if (st == TriStateFilterChipState.OFF) continue
        if (st == TriStateFilterChipState.INCLUDE && includedLanguages.size > 1) continue
        val nextFilter = filterState.withLanguage(lang, TriStateFilterChipState.OFF)
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${lang.displayName}" else lang.displayName
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_lang_${lang.name}_${st.name}",
                    filterLabel = label,
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }
    if (includedLanguages.size > 1) {
        val nextFilter = filterState.copy(
            languages = filterState.languages.filterValues { it == TriStateFilterChipState.EXCLUDE },
            activePreset = null
        )
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_lang_includes",
                    filterLabel = includedLanguages.joinToString(" / ") { it.displayName },
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }

    val includedLengths = filterState.lengths.filterValues { it == TriStateFilterChipState.INCLUDE }.keys
    for ((len, st) in filterState.lengths) {
        if (st == TriStateFilterChipState.OFF) continue
        if (st == TriStateFilterChipState.INCLUDE && includedLengths.size > 1) continue
        val nextFilter = filterState.withLength(len, TriStateFilterChipState.OFF)
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            val label = if (st == TriStateFilterChipState.EXCLUDE) "Exclude ${len.label}" else len.label
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_len_${len.name}_${st.name}",
                    filterLabel = label,
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }
    if (includedLengths.size > 1) {
        val nextFilter = filterState.copy(
            lengths = filterState.lengths.filterValues { it == TriStateFilterChipState.EXCLUDE },
            activePreset = null
        )
        val count = countDownloadedFilteredMatches(
            pool = queryMatchedPool,
            selectedFolder = selectedFolder,
            filter = nextFilter,
            resumeById = resumeById,
            archiveByPath = archiveByPath,
            favIds = favIds
        )
        if (count > 0) {
            candidates.add(
                LucianFilterLooseningSuggestion(
                    key = "drop_len_includes",
                    filterLabel = includedLengths.joinToString(" / ") { it.label },
                    predictedCount = count,
                    onApply = { onUpdateFilter(nextFilter) }
                )
            )
        }
    }

    var addedQueryClauseSuggestion = false
    if (trimmedQuery.isNotEmpty()) {
        val clauses = OnlineQueryCompiler.splitRemovableQueryClauses(trimmedQuery)
        if (clauses.isNotEmpty()) {
            clauses.forEachIndexed { idx, clause ->
                val matched = container.gallerySearchIndex.searchLocalGalleries(
                    query = clause.remainingQuery,
                    items = allLibraryItems,
                    limit = searchLimit
                )
                val count = countDownloadedFilteredMatches(
                    pool = matched,
                    selectedFolder = selectedFolder,
                    filter = filterState,
                    resumeById = resumeById,
                    archiveByPath = archiveByPath,
                    favIds = favIds
                )
                if (count > 0) {
                    addedQueryClauseSuggestion = true
                    candidates.add(
                        LucianFilterLooseningSuggestion(
                            key = "drop_q_${idx}_${clause.rawClause}",
                            filterLabel = clause.displayLabel,
                            predictedCount = count,
                            onApply = { onUpdateQuery(clause.remainingQuery) }
                        )
                    )
                }
            }
        }
        if (!addedQueryClauseSuggestion) {
            val countWithoutQuery = countDownloadedFilteredMatches(
                pool = allLibraryItems,
                selectedFolder = selectedFolder,
                filter = filterState,
                resumeById = resumeById,
                archiveByPath = archiveByPath,
                favIds = favIds
            )
            if (countWithoutQuery > 0) {
                candidates.add(
                    LucianFilterLooseningSuggestion(
                        key = "drop_query_all",
                        filterLabel = "\"$trimmedQuery\"",
                        predictedCount = countWithoutQuery,
                        onApply = { onUpdateQuery("") }
                    )
                )
            }
        }
    }

    var resolvedTypo: Pair<String, String>? = null
    if (trimmedQuery.isNotEmpty()) {
        val recovery = runSuspendCatching {
            OnlineQueryCompiler.buildZeroResultRecovery(
                rawQuery = trimmedQuery,
                tagSearchIndex = container.tagSearchIndex,
                limit = 4
            )
        }.getOrNull()
        if (recovery != null) {
            val typoCandidates = LinkedHashSet<String>()
            recovery.combinedQuery?.compiledQuery?.let { typoCandidates.add(it) }
            recovery.suggestedTags.forEach { typoCandidates.add(it.name) }
            for (cand in typoCandidates) {
                if (cand.equals(trimmedQuery, ignoreCase = true)) continue
                val matched = container.gallerySearchIndex.searchLocalGalleries(
                    query = cand,
                    items = allLibraryItems,
                    limit = searchLimit
                )
                val count = countDownloadedFilteredMatches(
                    pool = matched,
                    selectedFolder = selectedFolder,
                    filter = filterState,
                    resumeById = resumeById,
                    archiveByPath = archiveByPath,
                    favIds = favIds
                )
                if (count > 0) {
                    resolvedTypo = "Did you mean \"$cand\"? ($count)" to cand
                    break
                }
            }
        }
    }

    val topTwo = candidates
        .filter { (it.predictedCount ?: 0) > 0 }
        .sortedByDescending { it.predictedCount ?: 0 }
        .take(2)
    topTwo to resolvedTypo
}
