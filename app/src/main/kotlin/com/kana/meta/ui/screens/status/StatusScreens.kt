package com.kana.meta.ui.screens.status

import com.kana.meta.core.util.runSuspendCatching

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.TitleType
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.ProvideLucianArcOverlay
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class StatusPaneSnapshot(
    var galleries: List<GallerySummary> = emptyList()
)

@Composable
fun StatusViewerScreen(
    container: MetaContainer,
    initialStatusName: String,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenGalleryById: ((Int) -> Unit)? = null,
    onOpenManageTags: () -> Unit = {},
    onOpenHistory: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandStatus.coerceIn(1, 8) else settings.colPortStatus.coerceIn(1, 6))

    val offlineItemById = remember(offlineItems) {
        val map = HashMap<Int, LocalGalleryItem>(offlineItems.size)
        for (item in offlineItems) {
            if (item.id > 0 && !map.containsKey(item.id)) {
                map[item.id] = item
            }
        }
        map
    }

    var statuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var statusCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var activeStatus by rememberSaveable(initialStatusName) { mutableStateOf(initialStatusName) }
    var galleries by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadedOnce by remember { mutableStateOf(false) }
    var lastLoadedStatusKey by remember { mutableStateOf<Pair<String, TitleType>?>(null) }
    var showColdLoader by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var showJumpCodeDialog by remember { mutableStateOf(false) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var lastSelectedCount by remember { mutableIntStateOf(0) }
    if (selectedIds.isNotEmpty()) {
        lastSelectedCount = selectedIds.size
    }
    var pendingStatusGalleryIds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var showBatchRemoveConfirm by remember { mutableStateOf(false) }

    val statusScrollTracker = remember { ScrollViewportTracker() }
    var statusScrollCommand by remember { mutableStateOf(ScrollTopCommand()) }
    val statusGridState = rememberDeterministicGridState(
        tracker = statusScrollTracker,
        command = statusScrollCommand,
        datasetVersion = Pair(activeStatus, searchQuery.trim())
    )
    var lastStatusSnapKey by remember { mutableStateOf(Pair(activeStatus, searchQuery.trim())) }
    LaunchedEffect(activeStatus, searchQuery) {
        val next = Pair(activeStatus, searchQuery.trim())
        if (next != lastStatusSnapKey) {
            lastStatusSnapKey = next
            statusScrollCommand = statusScrollTracker.nextCommand(ScrollTopDispatchMode.SNAP)
        }
    }

    val activeStatusIndex = remember(statuses, activeStatus) {
        statuses.indexOfFirst { it.name.equals(activeStatus, ignoreCase = true) }.coerceAtLeast(0)
    }

    val filteredGalleries = remember(galleries, searchQuery) {
        val needle = searchQuery.trim()
        if (needle.isEmpty()) {
            galleries
        } else {
            val lower = needle.lowercase()
            galleries.filter { g ->
                g.title.lowercase().contains(lower) ||
                    g.id.toString().contains(lower) ||
                    g.tags.allTags.any { t -> t.name.lowercase().contains(lower) }
            }
        }
    }

    suspend fun reloadStatusData() {
        val loaded = container.database.getAllStatuses().distinctBy { it.name }
        statusCounts = container.database.getStatusCounts()
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
        statuses = loaded
        val matched = loaded.firstOrNull { it.name.equals(activeStatus, ignoreCase = true) }
        val resolvedStatus = when {
            activeStatus.isNotBlank() && matched != null -> matched.name
            loaded.isNotEmpty() -> loaded.first().name
            else -> ""
        }
        if (resolvedStatus != activeStatus) {
            activeStatus = resolvedStatus
        }
        if (resolvedStatus.isBlank()) {
            galleries = emptyList()
        } else {
            galleries = container.database.getGalleriesForStatus(resolvedStatus, settings.titleType).distinctBy { it.id }
        }
        lastLoadedStatusKey = resolvedStatus to settings.titleType
        loading = false
        loadedOnce = true
    }

    BackHandler(enabled = contextMenuTarget != null || selectionMode || searchOpen) {
        when {
            contextMenuTarget != null -> contextMenuTarget = null
            selectionMode -> {
                selectionMode = false
                selectedIds = emptySet()
            }
            searchOpen -> {
                searchQuery = ""
                searchOpen = false
            }
        }
    }

    LaunchedEffect(loading, loadedOnce) {
        if (!loadedOnce && loading) {
            delay(160L)
            showColdLoader = !loadedOnce && loading
        } else {
            showColdLoader = false
        }
    }

    LaunchedEffect(Unit) {
        reloadStatusData()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (loadedOnce) {
            scope.launch { reloadStatusData() }
        }
    }

    LaunchedEffect(activeStatus, settings.titleType) {
        if (!loadedOnce) return@LaunchedEffect
        val targetKey = activeStatus to settings.titleType
        if (lastLoadedStatusKey == targetKey) {
            loading = false
            return@LaunchedEffect
        }
        if (activeStatus.isBlank()) {
            galleries = emptyList()
            lastLoadedStatusKey = targetKey
            loading = false
            return@LaunchedEffect
        }
        loading = true
        selectionMode = false
        selectedIds = emptySet()
        try {
            galleries = container.database.getGalleriesForStatus(activeStatus, settings.titleType).distinctBy { it.id }
            statusCounts = container.database.getStatusCounts()
            lastLoadedStatusKey = targetKey
        } finally {
            loading = false
        }
    }

    LaunchedEffect(selectionMode, contextMenuTarget) {
        if (selectionMode || contextMenuTarget != null) {
            showQuickFabMenu = false
        }
    }

    fun openGalleryCode(code: Int) {
        val existingMatch = galleries.firstOrNull { it.id == code }
        val localMatch = offlineItemById[code]?.toSummary()
        val resolved = existingMatch ?: localMatch
        if (code > 0 && onOpenGalleryById != null) {
            if (resolved != null) {
                container.rememberGalleryPreview(resolved)
            }
            onOpenGalleryById(code)
        } else {
            onOpenGallery(
                resolved ?: GallerySummary(
                    id = code,
                    title = "#$code",
                    thumbnailUrl = ""
                )
            )
        }
    }

    val backdropState = rememberContentBackdropState()

    ProvideLucianArcOverlay(
        bottomClearanceDp = 24.dp,
        modifier = Modifier.fillMaxSize()
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .renderTopChromeAboveSharedCover(zIndex = 2f)
                .background(fluent.canvas)
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null || showQuickFabMenu,
                    onDismiss = {
                        contextMenuTarget = null
                        showQuickFabMenu = false
                    }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateTopChromeFade()
            ) {
                AnimatedContent(
                    targetState = selectionMode,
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
                    label = "statusViewerTopBarMode"
                ) { inSelectionMode ->
                    if (inSelectionMode) {
                        val allSelected = filteredGalleries.isNotEmpty() && selectedIds.size >= filteredGalleries.size
                        val displayedSelectedCount = if (selectedIds.isNotEmpty()) selectedIds.size else lastSelectedCount
                        FluentTopBar(
                            title = "$displayedSelectedCount selected",
                            subtitle = activeStatus.ifBlank { null },
                            onBack = {
                                selectionMode = false
                                selectedIds = emptySet()
                            },
                            actions = {
                                TextButton(
                                    onClick = {
                                        selectedIds = if (allSelected) {
                                            emptySet()
                                        } else {
                                            filteredGalleries.map { it.id }.toSet()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = if (allSelected) "None" else "All",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (selectedIds.isNotEmpty()) {
                                    FluentIconButton(
                                        iconRes = R.drawable.ic_meta_status_shelf,
                                        contentDescription = "Move to status",
                                        onClick = { pendingStatusGalleryIds = selectedIds.toList() }
                                    )
                                    FluentIconButton(
                                        iconRes = R.drawable.ic_delete,
                                        contentDescription = "Remove from status",
                                        tint = fluent.danger,
                                        onClick = { showBatchRemoveConfirm = true }
                                    )
                                }
                            }
                        )
                    } else {
                        FluentTopBar(
                            title = "Status Viewer",
                            subtitle = activeStatus.ifBlank { null },
                            onBack = onBack
                        )
                    }
                }

                FluentExpandableSection(
                    visible = statuses.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val statusSegments = remember(statuses, statusCounts) {
                        statuses.map { st ->
                            FluentTabSegment(
                                key = "status_tab_${st.name}",
                                label = st.name,
                                badgeCount = statusCounts[st.name] ?: 0,
                                accentDotColor = Color(st.colorArgb)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FluentSegmentedTabPill(
                            segments = statusSegments,
                            selectedIndex = activeStatusIndex,
                            onSelectIndex = { idx ->
                                statuses.getOrNull(idx)?.let { picked ->
                                    activeStatus = picked.name
                                }
                            },
                            modifier = Modifier.weight(1f),
                            scrollable = true,
                            compact = true
                        )
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { onOpenStatusManager() },
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.surfaceElevated,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Text(
                                text = "Manage",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                FluentInlineSearchBar(
                    visible = searchOpen,
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    placeholder = "Filter ${activeStatus.ifBlank { "status" }}...",
                    onClose = {
                        searchQuery = ""
                        searchOpen = false
                    },
                    focusRequestNonce = searchFocusNonce
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .inlineSearchContentDismiss(
                    searchOpen = searchOpen,
                    queryIsBlank = searchQuery.isBlank(),
                    onCollapseBlankSearch = {
                        searchQuery = ""
                        searchOpen = false
                    }
                )
                .recordAndSoftenContentBackdrop(
                    backdropState = backdropState,
                    active = contextMenuTarget != null || showQuickFabMenu,
                    blurRadius = 6.dp,
                    canvasColor = fluent.canvas
                )
        ) {
        when {
            !loadedOnce && showColdLoader -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            !loadedOnce -> {
                Box(Modifier.fillMaxSize())
            }
            statuses.isEmpty() -> {
                FluentEmptyState(
                    title = "No statuses created",
                    subtitle = "Create reading statuses like Reading, Completed, or Plan to Read.",
                    actionLabel = "Manage Statuses",
                    onAction = onOpenStatusManager
                )
            }
            else -> {
                DirectionalContentTransition(
                    targetState = activeStatus,
                    orderSelector = { statusName ->
                        statuses.indexOfFirst { it.name.equals(statusName, ignoreCase = true) }
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "statusViewerTabTransition"
                ) { paneStatusName ->
                    val isActivePane = paneStatusName.equals(activeStatus, ignoreCase = true)
                    val paneSnapshot = remember(paneStatusName) { StatusPaneSnapshot() }
                    val matchesLoaded = lastLoadedStatusKey?.first.equals(paneStatusName, ignoreCase = true)
                    if (isActivePane && matchesLoaded) {
                        paneSnapshot.galleries = filteredGalleries
                    }
                    val isAwaitingStatus = isActivePane && !matchesLoaded
                    val paneGalleries = if (isActivePane) {
                        if (matchesLoaded) filteredGalleries else emptyList()
                    } else {
                        paneSnapshot.galleries
                    }
                    when {
                        isAwaitingStatus -> {
                            Box(modifier = Modifier.fillMaxSize())
                        }
                        paneGalleries.isEmpty() -> {
                            if (!isActivePane) {
                                Box(modifier = Modifier.fillMaxSize())
                            } else {
                                FluentEmptyState(
                                    title = if (searchQuery.isNotBlank()) "No matching galleries" else "No galleries in $paneStatusName",
                                    subtitle = if (searchQuery.isNotBlank()) {
                                        "No galleries in $paneStatusName matched \"${searchQuery.trim()}\"."
                                    } else {
                                        "Assign galleries to this status from any Gallery Detail page."
                                    },
                                    actionLabel = if (searchQuery.isNotBlank()) "Clear Filter" else null,
                                    onAction = if (searchQuery.isNotBlank()) {
                                        {
                                            searchQuery = ""
                                            searchOpen = false
                                        }
                                    } else null
                                )
                            }
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = statusGridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 148.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(paneGalleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                    val localCover = localCovers[gallery.id]
                                    val savedResume = resumeById[gallery.id] ?: 0
                                    val isSelected = gallery.id in selectedIds
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        modifier = lucianAnimateGridItem(),
                                        showTitles = settings.showTitles,
                                        enableSharedCover = isActivePane && !selectionMode,
                                        enableSelection = selectionMode,
                                        selectionMode = selectionMode,
                                        selected = isSelected,
                                        isDownloaded = localCover != null,
                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                        resumePage = savedResume,
                                        isHiddenForPeek = isActivePane && (backdropState.isPeekingCard(gallery.id) || contextMenuTarget?.matchesCard(gallery.id) == true),
                                        onResumeClick = if (!selectionMode && onOpenReaderDirect != null) {
                                            {
                                                if (isActivePane) {
                                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                                }
                                            }
                                        } else null,
                                        onLongClickWithBounds = { bounds ->
                                            if (isActivePane) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                if (selectionMode) {
                                                    selectedIds = if (isSelected) selectedIds - gallery.id else selectedIds + gallery.id
                                                    if (selectedIds.isEmpty()) selectionMode = false
                                                } else {
                                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                                        ?: gallery.localFolderPath
                                                    contextMenuTarget = GalleryContextMenuTarget(
                                                        gallery = gallery,
                                                        anchorBoundsInRoot = bounds,
                                                        localPath = lp,
                                                        isDownloaded = localCover != null,
                                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                        isFavorite = gallery.id in favIdsSnapshot,
                                                        resumePage = savedResume,
                                                        canSelectMultiple = true,
                                                        onSelectMultiple = {
                                                            selectionMode = true
                                                            selectedIds = setOf(gallery.id)
                                                        },
                                                        showTitles = settings.showTitles,
                                                        localItemForExport = offlineItemById[gallery.id],
                                                        onChangeStatus = {
                                                            pendingStatusGalleryIds = listOf(gallery.id)
                                                        },
                                                        destructiveLabel = "Remove from Status",
                                                        destructiveIconRes = R.drawable.ic_delete,
                                                        onDestructiveAction = {
                                                            container.setGalleryStatusFromOverlay(gallery.id, null) {
                                                                scope.launch { reloadStatusData() }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            if (isActivePane) {
                                                if (selectionMode) {
                                                    selectedIds = if (isSelected) selectedIds - gallery.id else selectedIds + gallery.id
                                                    if (selectedIds.isEmpty()) selectionMode = false
                                                } else {
                                                    onOpenGallery(gallery)
                                                }
                                            }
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
        LucianBackToTopButton(
            visible = statusScrollTracker.isScrolledDown &&
                statuses.isNotEmpty() &&
                !selectionMode &&
                !searchOpen &&
                !showQuickFabMenu &&
                !backdropState.isOverlayMounted &&
                contextMenuTarget == null &&
                !isSessionLocked,
            progressProvider = { statusScrollTracker.scrollProgress },
            onClick = {
                statusScrollCommand = statusScrollTracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
            },
            isScrollingProvider = { statusScrollTracker.isScrollInProgress },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 21.dp, bottom = 84.dp)
        )
        if (statuses.isNotEmpty() && !selectionMode) {
            FloatingMonetActionButton(
                visible = !backdropState.isOverlayMounted && contextMenuTarget == null,
                iconRes = if (searchOpen) R.drawable.ic_close else R.drawable.ic_search,
                contentDescription = if (searchOpen) "Close filter" else "Filter galleries",
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 18.dp),
                onClick = {
                    if (searchOpen) {
                        searchQuery = ""
                        searchOpen = false
                    } else {
                        searchOpen = true
                        searchFocusNonce++
                    }
                },
                onLongClickWithBounds = { fabBounds ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    quickFabClipboardCode = readSafeClipboardGalleryCode(context)
                    quickFabBounds = fabBounds
                    showQuickFabMenu = true
                },
                hiddenForOverlay = showQuickFabMenu
            )
        }
        GalleryContextMenuOverlay(
            target = contextMenuTarget,
            backdropState = backdropState,
            container = container,
            onDismiss = { contextMenuTarget = null },
            onReadNow = { gId, page, lp -> onOpenReaderDirect?.invoke(gId, page, lp) },
            onOpenDetail = { g -> onOpenGallery(g) },
            onFindSimilar = onOpenRelated,
            onSearchArtist = if (onSearchOnlineQuery != null) {
                { q, _ -> onSearchOnlineQuery(q) }
            } else null,
            onFavoriteChanged = { gId, nowFav ->
                favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
            }
        )
        QuickSearchFabMenuOverlay(
            visible = showQuickFabMenu,
            backdropState = backdropState,
            clipboardCode = quickFabClipboardCode,
            onDismiss = { showQuickFabMenu = false },
            onOpenFilterTags = onOpenManageTags,
            onOpenHistory = onOpenHistory,
            onOpenCodeDialog = { showJumpCodeDialog = true },
            fabBoundsInRoot = quickFabBounds,
            isSessionLocked = isSessionLocked
        )
        }
    }
    }

    JumpToGalleryCodeDialog(
        visible = showJumpCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpCodeDialog = false },
        onOpenGalleryById = { code -> openGalleryCode(code) },
        isSessionLocked = isSessionLocked,
        container = container
    )

    if (pendingStatusGalleryIds.isNotEmpty()) {
        val targetIds = pendingStatusGalleryIds
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = activeStatus.ifBlank { null },
            onDismiss = { pendingStatusGalleryIds = emptyList() },
            onSelectStatus = { picked ->
                pendingStatusGalleryIds = emptyList()
                scope.launch {
                    if (picked == null) {
                        container.database.removeGalleryStatusByIds(targetIds)
                        for (gid in targetIds) {
                            container.galleryDetailCache.updateBadges(gid, readingStatus = null, updateStatus = true)
                        }
                        container.statusFeedback.show(
                            if (targetIds.size == 1) "Removed from status" else "Removed ${targetIds.size} from status"
                        )
                    } else {
                        for (gid in targetIds) {
                            container.database.setGalleryStatusById(gid, picked)
                            container.galleryDetailCache.updateBadges(gid, readingStatus = picked, updateStatus = true)
                        }
                        container.statusFeedback.show(
                            if (targetIds.size == 1) "Status: ${picked.name}" else "Moved ${targetIds.size} to ${picked.name}"
                        )
                    }
                    selectionMode = false
                    selectedIds = emptySet()
                    reloadStatusData()
                }
            },
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    val created = ReadingStatus(name, colorArgb)
                    container.database.upsertStatus(created)
                    for (gid in targetIds) {
                        container.database.setGalleryStatusById(gid, created)
                        container.galleryDetailCache.updateBadges(gid, readingStatus = created, updateStatus = true)
                    }
                    pendingStatusGalleryIds = emptyList()
                    selectionMode = false
                    selectedIds = emptySet()
                    container.statusFeedback.show("Created \"$name\"")
                    reloadStatusData()
                }
            }
        )
    }

    if (showBatchRemoveConfirm) {
        val count = selectedIds.size
        ConfirmActionSheet(
            title = "Remove from Status",
            message = "Remove $count selected ${if (count == 1) "gallery" else "galleries"} from $activeStatus?",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { showBatchRemoveConfirm = false },
            onConfirm = {
                val idsToRemove = selectedIds.toList()
                scope.launch {
                    container.database.removeGalleryStatusByIds(idsToRemove)
                    for (gid in idsToRemove) {
                        container.galleryDetailCache.updateBadges(gid, readingStatus = null, updateStatus = true)
                    }
                    selectionMode = false
                    selectedIds = emptySet()
                    container.statusFeedback.show("Removed $count from status")
                    reloadStatusData()
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StatusManagerScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenStatusViewer: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var statuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var counts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var loadedOnce by remember { mutableStateOf(false) }
    var showColdLoader by remember { mutableStateOf(false) }
    var showCreateSheet by remember { mutableStateOf(false) }
    var editingStatus by remember { mutableStateOf<ReadingStatus?>(null) }
    var pendingDelete by remember { mutableStateOf<ReadingStatus?>(null) }

    suspend fun reload() {
        statuses = container.database.getAllStatuses().distinctBy { it.name }
        counts = container.database.getStatusCounts()
        loadedOnce = true
    }

    LaunchedEffect(loadedOnce) {
        if (!loadedOnce) {
            delay(160L)
            showColdLoader = !loadedOnce
        } else {
            showColdLoader = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        FluentTopBar(
            title = "Manage Statuses",
            onBack = onBack
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
        when {
            !loadedOnce && showColdLoader -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            !loadedOnce -> {
                Box(Modifier.fillMaxSize())
            }
            statuses.isEmpty() -> {
                FluentEmptyState(
                    title = "No reading statuses",
                    subtitle = "Tap + to create your first custom reading status with a Fluent color.",
                    actionLabel = "Create Status",
                    onAction = { showCreateSheet = true }
                )
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(statuses, key = { it.name }, contentType = { "status_row" }) { status ->
                        Surface(
                            modifier = lucianAnimateItem()
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .combinedClickable(
                                    onClick = { onOpenStatusViewer(status.name) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        editingStatus = status
                                    }
                                ),
                            shape = RoundedCornerShape(14.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(Color(status.colorArgb))
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = status.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${counts[status.name] ?: 0} galleries",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = fluent.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FluentIconButton(
                                    iconRes = R.drawable.ic_mode_edit,
                                    contentDescription = "Rename or recolor status",
                                    tint = fluent.accent,
                                    onClick = { editingStatus = status }
                                )
                                FluentIconButton(
                                    iconRes = R.drawable.ic_delete,
                                    contentDescription = "Delete status",
                                    tint = fluent.danger,
                                    onClick = { pendingDelete = status }
                                )
                            }
                        }
                    }
                }
            }
        }
        FloatingMonetActionButton(
            visible = true,
            iconRes = R.drawable.ic_add,
            contentDescription = "New status",
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 20.dp),
            onClick = { showCreateSheet = true }
        )
        }
    }

    if (showCreateSheet || editingStatus != null) {
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = null,
            editingStatus = editingStatus,
            initialCreateMode = showCreateSheet && editingStatus == null,
            onDismiss = {
                showCreateSheet = false
                editingStatus = null
            },
            onSelectStatus = { picked ->
                if (picked != null) onOpenStatusViewer(picked.name)
            },
            onCreateStatus = { name, colorArgb ->
                showCreateSheet = false
                scope.launch {
                    container.database.upsertStatus(ReadingStatus(name, colorArgb))
                    reload()
                    container.statusFeedback.show("Created status \"$name\"")
                }
            },
            onUpdateStatus = { oldName, newName, colorArgb ->
                scope.launch {
                    container.database.upsertStatus(ReadingStatus(newName, colorArgb), oldName = oldName)
                    reload()
                    container.statusFeedback.show("Updated status \"$newName\"")
                }
            }
        )
    }

    pendingDelete?.let { target ->
        ConfirmActionSheet(
            title = "Delete Status",
            message = "Delete \"${target.name}\" and unassign it from all galleries?",
            confirmLabel = "Delete",
            destructive = true,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                scope.launch {
                    container.database.deleteStatus(target.name)
                    reload()
                }
            }
        )
    }
}
