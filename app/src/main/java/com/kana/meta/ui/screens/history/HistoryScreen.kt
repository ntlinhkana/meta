package com.kana.meta.ui.screens.history

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.ConfirmActionSheet
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentGridFastScroller
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class HistoryViewMode {
    READING,
    RANDOM
}

@Composable
fun HistoryScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val localRecords by container.localLibraryIndex.records.collectAsState()
    val randomItems by container.randomHistoryStore.items.collectAsState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandHistory else settings.colPortHistory).coerceIn(1, 6)

    var viewModeName by rememberSaveable { mutableStateOf(HistoryViewMode.READING.name) }
    val viewMode = remember(viewModeName) {
        HistoryViewMode.entries.firstOrNull { it.name == viewModeName } ?: HistoryViewMode.READING
    }
    var readingItems by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadedOnce by remember { mutableStateOf(false) }
    var showColdShimmer by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var pendingDeleteItem by remember { mutableStateOf<GallerySummary?>(null) }

    LaunchedEffect(loading, loadedOnce) {
        if (!loadedOnce && loading) {
            delay(160L)
            showColdShimmer = !loadedOnce && loading
        } else {
            showColdShimmer = false
        }
    }

    val randomSummaries = remember(randomItems) {
        randomItems.distinctBy { it.id }.map { it.toGallerySummary() }
    }

    suspend fun reloadReading() {
        loading = true
        readingItems = container.database.getHistory(limit = 1000).distinctBy { it.id }
        loading = false
        loadedOnce = true
    }

    LaunchedEffect(Unit) { reloadReading() }

    val activeItems = if (viewMode == HistoryViewMode.READING) readingItems else randomSummaries

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = if (viewMode == HistoryViewMode.READING) "Reading History" else "Random History",
            subtitle = if (activeItems.isNotEmpty()) "${activeItems.size} entries" else null,
            onBack = onBack,
            actions = {
                val randomSelected = viewMode == HistoryViewMode.RANDOM
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            viewModeName = if (randomSelected) {
                                HistoryViewMode.READING.name
                            } else {
                                HistoryViewMode.RANDOM.name
                            }
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = if (randomSelected) fluent.accentContainer else fluent.surface,
                    border = BorderStroke(1.dp, if (randomSelected) fluent.accent else fluent.border)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = "Toggle random roll history",
                            tint = if (randomSelected) fluent.accent else fluent.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        if (randomItems.isNotEmpty()) {
                            Text(
                                text = randomItems.size.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (randomSelected) fluent.accent else fluent.textSecondary
                            )
                        }
                    }
                }
                if (activeItems.isNotEmpty()) {
                    FluentIconButton(
                        iconRes = R.drawable.ic_delete,
                        contentDescription = if (viewMode == HistoryViewMode.READING) {
                            "Clear reading history"
                        } else {
                            "Clear random roll history"
                        },
                        tint = fluent.danger,
                        onClick = { showClearConfirm = true }
                    )
                }
            }
        )

        AnimatedContent(
            targetState = viewMode,
            transitionSpec = {
                fadeIn(tween(150)) togetherWith fadeOut(tween(110))
            },
            label = "historyModeContent",
            modifier = Modifier.weight(1f)
        ) { mode ->
            val displayed = if (mode == HistoryViewMode.READING) readingItems else randomSummaries
            when {
                mode == HistoryViewMode.READING && !loadedOnce && showColdShimmer -> {
                    FluentGalleryGridShimmer(columns = columns)
                }
                mode == HistoryViewMode.READING && !loadedOnce && loading -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                displayed.isEmpty() -> {
                    FluentEmptyState(
                        title = if (mode == HistoryViewMode.READING) "No reading history" else "No random rolls yet",
                        subtitle = if (mode == HistoryViewMode.READING) {
                            "Galleries you open in the reader are logged here automatically."
                        } else {
                            "Galleries rolled from the Random button or Shuffle FAB appear here separately."
                        },
                        emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                    )
                }
                else -> {
                    val gridState = rememberLazyGridState()
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(displayed, key = { "${mode.name}_${it.id}" }, contentType = { "gallery_card" }) { gallery ->
                                val localRec = localRecords[gallery.id]
                                FluentGalleryCard(
                                    gallery = gallery,
                                    showTitles = settings.showTitles,
                                    enableSharedCover = mode == viewMode,
                                    isDownloaded = localRec != null,
                                    localCoverPath = localRec?.coverFile?.absolutePath,
                                    onClick = { onOpenGallery(gallery) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        pendingDeleteItem = gallery
                                    }
                                )
                            }
                        }
                        FluentGridFastScroller(
                            gridState = gridState,
                            itemCount = displayed.size,
                            bottomPadding = 16.dp,
                            bubbleLabelForIndex = { idx -> "#${idx + 1}" },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }
    }

    val deleteTarget = pendingDeleteItem
    if (deleteTarget != null) {
        val isReading = viewMode == HistoryViewMode.READING
        ConfirmActionSheet(
            title = if (isReading) "Remove from reading history?" else "Remove from random history?",
            message = "${deleteTarget.title} (#${deleteTarget.id})",
            confirmLabel = "Remove",
            destructive = true,
            onDismiss = { pendingDeleteItem = null },
            onConfirm = {
                pendingDeleteItem = null
                if (isReading) {
                    readingItems = readingItems.filterNot { it.id == deleteTarget.id }
                    scope.launch {
                        container.database.removeHistory(deleteTarget.id)
                    }
                    container.statusFeedback.show("Removed from reading history")
                } else {
                    container.randomHistoryStore.remove(deleteTarget.id)
                    container.statusFeedback.show("Removed from random history")
                }
            }
        )
    }

    if (showClearConfirm) {
        val isReading = viewMode == HistoryViewMode.READING
        ConfirmActionSheet(
            title = if (isReading) "Clear Reading History" else "Clear Random Roll History",
            message = if (isReading) {
                "Remove all ${readingItems.size} reading history entries from Meta?"
            } else {
                "Remove all ${randomItems.size} rolled random entries? Your reading history will not be affected."
            },
            confirmLabel = "Clear All",
            destructive = true,
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                if (isReading) {
                    scope.launch {
                        container.database.clearHistory()
                        reloadReading()
                    }
                } else {
                    container.randomHistoryStore.clearAll()
                }
            }
        )
    }
}
