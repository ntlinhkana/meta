package com.kana.meta.ui.screens.status

import com.kana.meta.core.util.runSuspendCatching

import android.content.res.Configuration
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.ConfirmActionSheet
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
    onSearchOnlineQuery: ((String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandStatus.coerceIn(1, 8) else settings.colPortStatus.coerceIn(1, 6))

    var statuses by remember { mutableStateOf<List<ReadingStatus>>(emptyList()) }
    var statusCounts by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var activeStatus by remember { mutableStateOf(initialStatusName) }
    var galleries by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadedOnce by remember { mutableStateOf(false) }
    var showColdLoader by remember { mutableStateOf(false) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(loading, loadedOnce) {
        if (!loadedOnce && loading) {
            delay(160L)
            showColdLoader = !loadedOnce && loading
        } else {
            showColdLoader = false
        }
    }

    LaunchedEffect(Unit) {
        val loaded = container.database.getAllStatuses().distinctBy { it.name }
        statusCounts = container.database.getStatusCounts()
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
        statuses = loaded
        if (activeStatus.isBlank() && loaded.isNotEmpty()) {
            activeStatus = loaded.first().name
        }
    }

    LaunchedEffect(activeStatus, settings.titleType) {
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

    val backdropState = rememberContentBackdropState()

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
                    onDismiss = { contextMenuTarget = null }
                )
        ) {
            FluentTopBar(
                title = "Status Viewer",
                subtitle = activeStatus.ifBlank { null },
                onBack = onBack,
                actions = {
                    FluentIconButton(
                        iconRes = R.drawable.ic_mode_edit,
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
                        val selected = activeStatus.equals(st.name, ignoreCase = true)
                        val stColor = Color(st.colorArgb)
                        val stCount = statusCounts[st.name] ?: 0
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { activeStatus = st.name },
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
                                    text = "$st.name".let { "${st.name} ($stCount)" },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = fluent.textPrimary
                                )
                            }
                        }
                    }
                }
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
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(galleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                        val localCover = localCovers[gallery.id]
                        val savedResume = resumeById[gallery.id] ?: 0
                        FluentGalleryCard(
                            gallery = gallery,
                            showTitles = settings.showTitles,
                            isDownloaded = localCover != null,
                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                            resumePage = savedResume,
                            isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id) == true,
                            onResumeClick = if (onOpenReaderDirect != null) {
                                {
                                    val lp = container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath
                                        ?: gallery.localFolderPath
                                    onOpenReaderDirect(gallery.id, savedResume.coerceAtLeast(1), lp)
                                }
                            } else null,
                            onLongClickWithBounds = { bounds ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
                                    showTitles = settings.showTitles
                                )
                            },
                            onClick = { onOpenGallery(gallery) }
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
        }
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
    ) {
        FluentTopBar(
            title = "Manage Statuses",
            onBack = onBack,
            actions = {
                FluentIconButton(
                    iconRes = R.drawable.ic_add,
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
                        modifier = Modifier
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
                                    color = fluent.textPrimary
                                )
                                Text(
                                    text = "${counts[status.name] ?: 0} galleries",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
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

    if (showCreateSheet || editingStatus != null) {
        ReadingStatusSheet(
            statuses = statuses,
            currentStatusName = null,
            editingStatus = editingStatus,
            onDismiss = {
                showCreateSheet = false
                editingStatus = null
            },
            onSelectStatus = { picked ->
                if (picked != null) onOpenStatusViewer(picked.name)
            },
            onCreateStatus = { name, colorArgb ->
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
