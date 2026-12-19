package com.kana.meta.ui.screens.status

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
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_add
import com.kana.meta.resources.ic_close
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_meta_status_shelf
import com.kana.meta.resources.ic_mode_edit
import com.kana.meta.resources.ic_search
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentInlineSearchBar
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.JumpToGalleryCodeDialog
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianEmptySearchRecovery
import com.kana.meta.ui.components.QuickSearchFabMenuOverlay
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.lucianAnimateItem
import com.kana.meta.ui.components.inlineSearchContentDismiss
import com.kana.meta.ui.components.readSafeClipboardGalleryCode
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun StatusViewerScreen(
    container: MetaContainer,
    initialStatusName: String,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenStatusManager: () -> Unit,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((query: String, label: String) -> Unit)? = null,
    onOpenGalleryById: ((Int) -> Unit)? = null,
    onOpenManageTags: (() -> Unit)? = null,
    onOpenHistory: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val statusRevision by container.statusRevision.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandStatus else settings.colPortStatus).coerceIn(1, 6)

    var statuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var statusCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var activeStatus by rememberSaveable(initialStatusName) { mutableStateOf(initialStatusName) }
    var galleries by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var loadedOnce by remember { mutableStateOf(false) }
    var showColdLoader by remember { mutableStateOf(false) }
    var resumeNonce by remember { mutableIntStateOf(0) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var statusTargetGallery by remember { mutableStateOf<GallerySummary?>(null) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocusNonce by remember { mutableIntStateOf(0) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingStatusGalleryIds by remember { mutableStateOf<List<Int>>(emptyList()) }
    var showBatchRemoveConfirm by remember { mutableStateOf(false) }
    var showQuickFabMenu by remember { mutableStateOf(false) }
    var quickFabBounds by remember { mutableStateOf(Rect.Zero) }
    var quickFabClipboardCode by remember { mutableStateOf<Int?>(null) }
    var showJumpToCodeDialog by remember { mutableStateOf(false) }
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val anyOverlayActive = contextMenuTarget != null || showQuickFabMenu
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = {
        contextMenuTarget = null
        showQuickFabMenu = false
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
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
        statuses = loaded
        val resolvedStatus = when {
            activeStatus.isNotBlank() && loaded.any { it.name.equals(activeStatus, ignoreCase = true) } -> activeStatus
            loaded.isNotEmpty() -> loaded.first().name
            else -> ""
        }
        if (resolvedStatus != activeStatus) {
            activeStatus = resolvedStatus
        }
        galleries = if (resolvedStatus.isBlank()) {
            emptyList()
        } else {
            container.database.getGalleriesForStatus(resolvedStatus, settings.titleType).distinctBy { it.id }
        }
        loading = false
        loadedOnce = true
    }

    PlatformBackHandler(enabled = anyOverlayActive || selectionMode || searchOpen) {
        when {
            showQuickFabMenu -> showQuickFabMenu = false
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

    LaunchedEffect(favRevision, resumeNonce) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeNonce++
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        contextMenuTarget = null
        showQuickFabMenu = false
    }

    LaunchedEffect(activeStatus) {
        contextMenuTarget = null
        showQuickFabMenu = false
    }

    LaunchedEffect(loading, loadedOnce) {
        if (!loadedOnce && loading) {
            delay(160L)
            showColdLoader = !loadedOnce && loading
        } else {
            showColdLoader = false
        }
    }

    LaunchedEffect(resumeNonce, statusRevision) {
        val loaded = container.database.getAllStatuses().distinctBy { it.name }
        statusCounts = container.database.getStatusCounts()
        statuses = loaded
        val matched = loaded.firstOrNull { it.name.equals(activeStatus, ignoreCase = true) }
        if (loaded.isEmpty()) {
            activeStatus = ""
        } else if (activeStatus.isBlank() || matched == null) {
            activeStatus = loaded.first().name
        } else if (activeStatus != matched.name) {
            activeStatus = matched.name
        }
    }

    LaunchedEffect(activeStatus, settings.titleType, resumeNonce, statusRevision) {
        if (activeStatus.isBlank()) {
            galleries = emptyList()
            loading = false
            loadedOnce = true
            return@LaunchedEffect
        }
        loading = true
        selectionMode = false
        selectedIds = emptySet()
        galleries = container.database.getGalleriesForStatus(activeStatus, settings.titleType).distinctBy { it.id }
        statusCounts = container.database.getStatusCounts()
        loading = false
        loadedOnce = true
    }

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
                .animateTopChromeFade()
                .chromeTapToDismissIfActive(
                    active = anyOverlayActive,
                    onDismiss = dismissOverlay
                )
        ) {
            if (selectionMode) {
                val allSelected = filteredGalleries.isNotEmpty() && selectedIds.size >= filteredGalleries.size
                FluentTopBar(
                    title = "${selectedIds.size} selected",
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
                            Text(if (allSelected) "None" else "All")
                        }
                        if (selectedIds.isNotEmpty()) {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_meta_status_shelf,
                                contentDescription = "Move to status",
                                onClick = { pendingStatusGalleryIds = selectedIds.toList() }
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_delete,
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

            if (statuses.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(statuses, key = { it.name }, contentType = { "status_chip" }) { st ->
                        val selected = activeStatus.equals(st.name, ignoreCase = true)
                        val stColor = Color(st.colorArgb)
                        val stCount = statusCounts[st.name] ?: 0
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .semantics(mergeDescendants = true) {
                                    role = Role.Tab
                                    this.selected = selected
                                }
                                .clickable(role = Role.Tab) { activeStatus = st.name },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) stColor.copy(alpha = 0.20f) else fluent.surface,
                            border = BorderStroke(1.dp, if (selected) stColor else fluent.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(stColor)
                                )
                                Text(
                                    text = "${st.name} ($stCount)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = fluent.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    item(key = "manage_statuses_chip", contentType = "action_chip") {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onOpenStatusManager() },
                            shape = RoundedCornerShape(10.dp),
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
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            FluentInlineSearchBar(
                visible = searchOpen && !selectionMode,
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

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .inlineSearchContentDismiss(
                        searchOpen = searchOpen && !selectionMode,
                        queryIsBlank = searchQuery.isBlank(),
                        onCollapseBlankSearch = {
                            searchQuery = ""
                            searchOpen = false
                        }
                    )
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = anyOverlayActive,
                        blurRadius = if (showQuickFabMenu) 18.dp else 6.dp,
                        canvasColor = fluent.canvas,
                        recordBackdrop = contextMenuTarget != null
                    )
            ) {
                when {
                    !loadedOnce && showColdLoader -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = fluent.accent)
                        }
                    }
                    !loadedOnce && loading -> {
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
                    filteredGalleries.isEmpty() && searchQuery.isNotBlank() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            LucianEmptySearchRecovery(
                                title = "No matching galleries",
                                subtitle = "No galleries in $activeStatus matched \"${searchQuery.trim()}\".",
                                activeFilters = listOf(
                                    LucianActiveFilterChip(
                                        key = "status_query",
                                        label = "Search: ${searchQuery.trim()}",
                                        onRemove = {
                                            searchQuery = ""
                                            searchOpen = false
                                        }
                                    )
                                ),
                                onClearAll = {
                                    searchQuery = ""
                                    searchOpen = false
                                },
                                clearAllLabel = "Clear Filter"
                            )
                        }
                    }
                    filteredGalleries.isEmpty() -> {
                        FluentEmptyState(
                            title = "No galleries in $activeStatus",
                            subtitle = "Assign galleries to this status from any Gallery Detail page."
                        )
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(filteredGalleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                val offlineRec = offlineRecords[gallery.id]
                                val savedResume = resumeById[gallery.id] ?: 0
                                val isSelected = gallery.id in selectedIds
                                FluentGalleryCard(
                                    gallery = gallery,
                                    modifier = lucianAnimateGridItem(),
                                    showTitles = settings.showTitles,
                                    enableSelection = selectionMode,
                                    selectionMode = selectionMode,
                                    selected = isSelected,
                                    isDownloaded = offlineRec != null,
                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                    resumePage = savedResume,
                                    isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                    onResumeClick = if (!selectionMode && onOpenReaderDirect != null) {
                                        {
                                            val lp = offlineRec?.directory?.toString()
                                            onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                        }
                                    } else null,
                                    onClick = {
                                        if (selectionMode) {
                                            selectedIds = if (isSelected) selectedIds - gallery.id else selectedIds + gallery.id
                                            if (selectedIds.isEmpty()) selectionMode = false
                                        } else {
                                            onOpenGallery(gallery)
                                        }
                                    },
                                    onLongClickWithBounds = { bounds ->
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (selectionMode) {
                                            selectedIds = if (isSelected) selectedIds - gallery.id else selectedIds + gallery.id
                                            if (selectedIds.isEmpty()) selectionMode = false
                                        } else {
                                            contextMenuTarget = GalleryContextMenuTarget(
                                                gallery = gallery,
                                                anchorBoundsInRoot = bounds,
                                                localPath = offlineRec?.directory?.toString(),
                                                isDownloaded = offlineRec != null,
                                                localCoverPath = offlineRec?.coverFile?.toString(),
                                                isFavorite = gallery.id in favIdsSet,
                                                resumePage = savedResume,
                                                canSelectMultiple = true,
                                                onSelectMultiple = {
                                                    selectionMode = true
                                                    selectedIds = setOf(gallery.id)
                                                },
                                                showTitles = settings.showTitles,
                                                destructiveLabel = "Remove from Status",
                                                onDestructiveAction = {
                                                    scope.launch {
                                                        container.setGalleryStatusFromOverlay(gallery.id, null)
                                                        statusCounts = container.database.getStatusCounts()
                                                        galleries = galleries.filterNot { it.id == gallery.id }
                                                        container.statusFeedback.show("Removed from \"$activeStatus\"")
                                                    }
                                                },
                                                onChangeStatus = { statusTargetGallery = gallery }
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (statuses.isNotEmpty() && !selectionMode) {
                FloatingMonetActionButton(
                    visible = contextMenuTarget == null,
                    iconRes = if (searchOpen) Res.drawable.ic_close else Res.drawable.ic_search,
                    contentDescription = if (searchOpen) "Close filter" else "Filter galleries",
                    hiddenForOverlay = showQuickFabMenu,
                    onLongClickWithBounds = { fabBounds ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        quickFabBounds = fabBounds
                        showQuickFabMenu = true
                        scope.launch {
                            quickFabClipboardCode = readSafeClipboardGalleryCode()
                        }
                    },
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
                    }
                )
            }

            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = backdropState,
                container = container,
                onDismiss = dismissOverlay,
                onReadNow = { galleryId, startPage, localPath ->
                    val lp = localPath ?: offlineRecords[galleryId]?.directory?.toString()
                    if (onOpenReaderDirect != null) {
                        onOpenReaderDirect(galleryId, startPage.coerceAtLeast(1), lp)
                    } else {
                        galleries.firstOrNull { it.id == galleryId }?.let(onOpenGallery)
                    }
                },
                onOpenDetail = { gallery -> onOpenGallery(gallery) },
                onFindSimilar = onOpenRelated,
                onSearchArtist = onSearchOnlineQuery
            )

            QuickSearchFabMenuOverlay(
                visible = showQuickFabMenu,
                backdropState = backdropState,
                clipboardCode = quickFabClipboardCode,
                onDismiss = { showQuickFabMenu = false },
                onOpenFilterTags = { onOpenManageTags?.invoke() },
                onOpenHistory = { onOpenHistory?.invoke() },
                onOpenCodeDialog = { showJumpToCodeDialog = true },
                fabBoundsInRoot = quickFabBounds,
                isSessionLocked = isSessionLocked
            )
        }
    }

    JumpToGalleryCodeDialog(
        visible = showJumpToCodeDialog,
        initialCode = quickFabClipboardCode,
        onDismiss = { showJumpToCodeDialog = false },
        onOpenGalleryById = { code -> onOpenGalleryById?.invoke(code) },
        isSessionLocked = isSessionLocked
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
                        container.notifyStatusChanged()
                        container.statusFeedback.show(
                            if (targetIds.size == 1) "Removed from status" else "Removed ${targetIds.size} from status"
                        )
                    } else {
                        for (gid in targetIds) {
                            container.database.setGalleryStatusById(gid, picked)
                            container.galleryDetailCache.updateBadges(gid, readingStatus = picked, updateStatus = true)
                        }
                        container.notifyStatusChanged()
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
                    container.notifyStatusChanged()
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
                    container.notifyStatusChanged()
                    selectionMode = false
                    selectedIds = emptySet()
                    container.statusFeedback.show("Removed $count from status")
                    reloadStatusData()
                }
            }
        )
    }

    val statusTarget = statusTargetGallery
    if (statusTarget != null) {
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = activeStatus,
            onDismiss = { statusTargetGallery = null },
            onSelectStatus = { picked ->
                statusTargetGallery = null
                scope.launch {
                    container.setGalleryStatusFromOverlay(statusTarget.id, picked, statusTarget.title)
                    if (picked == null || !picked.name.equals(activeStatus, ignoreCase = true)) {
                        galleries = galleries.filterNot { it.id == statusTarget.id }
                    }
                    container.statusFeedback.show(
                        if (picked == null) "Status cleared" else "Moved to \"${picked.name}\""
                    )
                }
            },
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    val created = ReadingStatus(name, colorArgb)
                    container.database.upsertStatus(created)
                    statuses = container.database.getAllStatuses().distinctBy { it.name }
                    container.setGalleryStatusFromOverlay(statusTarget.id, created, statusTarget.title)
                    galleries = galleries.filterNot { it.id == statusTarget.id }
                    container.statusFeedback.show("Moved to \"${created.name}\"")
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
    var showCreateSheet by remember { mutableStateOf(false) }
    var editingStatus by remember { mutableStateOf<ReadingStatus?>(null) }
    var pendingDelete by remember { mutableStateOf<ReadingStatus?>(null) }

    suspend fun reload() {
        statuses = container.database.getAllStatuses().distinctBy { it.name }
        counts = container.database.getStatusCounts()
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
            if (statuses.isEmpty()) {
                FluentEmptyState(
                    title = "No reading statuses",
                    subtitle = "Tap + to create your first custom reading status with a Fluent color.",
                    actionLabel = "Create Status",
                    onAction = { showCreateSheet = true }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(statuses, key = { it.name }, contentType = { "status_row" }) { status ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(lucianAnimateItem())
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
                                    iconRes = Res.drawable.ic_mode_edit,
                                    contentDescription = "Edit status",
                                    tint = fluent.accent,
                                    onClick = { editingStatus = status }
                                )
                                FluentIconButton(
                                    iconRes = Res.drawable.ic_delete,
                                    contentDescription = "Delete status",
                                    tint = fluent.danger,
                                    onClick = { pendingDelete = status }
                                )
                            }
                        }
                    }
                }
            }
            FloatingMonetActionButton(
                visible = true,
                iconRes = Res.drawable.ic_add,
                contentDescription = "New status",
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 20.dp),
                onClick = { showCreateSheet = true }
            )
        }
    }

    if (showCreateSheet) {
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = null,
            initialCreateMode = true,
            onDismiss = { showCreateSheet = false },
            onSelectStatus = { picked ->
                if (picked != null) onOpenStatusViewer(picked.name)
            },
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    container.database.upsertStatus(ReadingStatus(name, colorArgb))
                    container.notifyStatusChanged()
                    reload()
                }
            }
        )
    }

    editingStatus?.let { original ->
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = original.name,
            initialCreateMode = true,
            editingStatus = original,
            onDismiss = { editingStatus = null },
            onSelectStatus = {},
            onCreateStatus = { name, colorArgb ->
                scope.launch {
                    container.database.upsertStatus(ReadingStatus(name, colorArgb), oldName = original.name)
                    container.notifyStatusChanged()
                    reload()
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
                    container.notifyStatusChanged()
                    reload()
                }
            }
        )
    }
}
