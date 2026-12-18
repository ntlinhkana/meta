package com.kana.meta.ui.screens.status

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.data.MetaContainer
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_add
import com.kana.meta.resources.ic_delete
import com.kana.meta.resources.ic_mode_edit
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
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
    onSearchOnlineQuery: ((query: String, label: String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val statusRevision by container.statusRevision.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandStatus else settings.colPortStatus).coerceIn(1, 6)

    var statuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var activeStatus by remember { mutableStateOf(initialStatusName) }
    var galleries by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var loadedOnce by remember { mutableStateOf(false) }
    var showColdLoader by remember { mutableStateOf(false) }
    var resumeNonce by remember { mutableIntStateOf(0) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var statusTargetGallery by remember { mutableStateOf<GallerySummary?>(null) }
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = { contextMenuTarget = null }

    LaunchedEffect(favRevision, resumeNonce) {
        favIdsSet = runCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeNonce++
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        contextMenuTarget = null
    }

    LaunchedEffect(activeStatus) {
        contextMenuTarget = null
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
        statuses = loaded
        if (loaded.isEmpty()) {
            activeStatus = ""
        } else if (activeStatus.isBlank() || loaded.none { it.name.equals(activeStatus, ignoreCase = true) }) {
            activeStatus = loaded.first().name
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
        galleries = container.database.getGalleriesForStatus(activeStatus, settings.titleType).distinctBy { it.id }
        loading = false
        loadedOnce = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null,
                    onDismiss = dismissOverlay
                )
        ) {
            FluentTopBar(
                title = "Status Viewer",
                subtitle = activeStatus.ifBlank { null },
                onBack = onBack,
                actions = {
                    FluentIconButton(
                        iconRes = Res.drawable.ic_mode_edit,
                        contentDescription = "Manage statuses",
                        onClick = onOpenStatusManager
                    )
                }
            )

            if (statuses.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(statuses, key = { it.name }, contentType = { "status_chip" }) { st ->
                        FluentChip(
                            label = st.name,
                            selected = activeStatus.equals(st.name, ignoreCase = true),
                            onClick = { activeStatus = st.name }
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = contextMenuTarget != null,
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
                    galleries.isEmpty() -> {
                        FluentEmptyState(
                            title = "No galleries in $activeStatus",
                            subtitle = "Assign galleries to this status from any Gallery Detail page."
                        )
                    }
                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(galleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                                val offlineRec = offlineRecords[gallery.id]
                                val savedResume = resumeById[gallery.id] ?: 0
                                FluentGalleryCard(
                                    gallery = gallery,
                                    showTitles = settings.showTitles,
                                    isDownloaded = offlineRec != null,
                                    localCoverPath = offlineRec?.coverFile?.toString(),
                                    resumePage = savedResume,
                                    isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                    onResumeClick = if (onOpenReaderDirect != null) {
                                        {
                                            val lp = offlineRec?.directory?.toString()
                                            onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                        }
                                    } else null,
                                    onClick = { onOpenGallery(gallery) },
                                    onLongClickWithBounds = { bounds ->
                                        contextMenuTarget = GalleryContextMenuTarget(
                                            gallery = gallery,
                                            anchorBoundsInRoot = bounds,
                                            localPath = offlineRec?.directory?.toString(),
                                            isDownloaded = offlineRec != null,
                                            localCoverPath = offlineRec?.coverFile?.toString(),
                                            isFavorite = gallery.id in favIdsSet,
                                            resumePage = savedResume,
                                            showTitles = settings.showTitles,
                                            destructiveLabel = "Remove from Status",
                                            onDestructiveAction = {
                                                scope.launch {
                                                    container.setGalleryStatusFromOverlay(gallery.id, null)
                                                    galleries = galleries.filterNot { it.id == gallery.id }
                                                    container.statusFeedback.show("Removed from \"$activeStatus\"")
                                                }
                                            },
                                            onChangeStatus = { statusTargetGallery = gallery }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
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
        }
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

@Composable
fun StatusManagerScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenStatusViewer: (String) -> Unit
) {
    val fluent = LocalFluentColors.current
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
    ) {
        FluentTopBar(
            title = "Manage Statuses",
            onBack = onBack,
            actions = {
                FluentIconButton(
                    iconRes = Res.drawable.ic_add,
                    contentDescription = "New status",
                    onClick = { showCreateSheet = true }
                )
            }
        )

        if (statuses.isEmpty()) {
            FluentEmptyState(
                title = "No reading statuses",
                subtitle = "Tap + to create your first custom reading status with a Fluent color.",
                actionLabel = "Create Status",
                onAction = { showCreateSheet = true }
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(statuses, key = { it.name }, contentType = { "status_row" }) { status ->
                    Surface(
                        onClick = { onOpenStatusViewer(status.name) },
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
                                    color = fluent.textPrimary
                                )
                                Text(
                                    text = "${counts[status.name] ?: 0} galleries",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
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
