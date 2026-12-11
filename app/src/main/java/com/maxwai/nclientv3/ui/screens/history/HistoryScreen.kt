package com.maxwai.nclientv3.ui.screens.history

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.ui.components.ConfirmActionSheet
import com.maxwai.nclientv3.ui.components.FluentEmptyState
import com.maxwai.nclientv3.ui.components.FluentGalleryCard
import com.maxwai.nclientv3.ui.components.FluentGridFastScroller
import com.maxwai.nclientv3.ui.components.FluentIconButton
import com.maxwai.nclientv3.ui.components.FluentTopBar
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(
    container: MetaContainer,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit
) {
    val fluent = LocalFluentColors.current
    val settings by container.settingsStore.state.collectAsState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandHistory else settings.colPortHistory).coerceIn(1, 6)

    var items by remember { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showClearConfirm by remember { mutableStateOf(false) }

    suspend fun reload() {
        loading = true
        items = container.database.getHistory(limit = 1000).distinctBy { it.id }
        loading = false
    }

    LaunchedEffect(Unit) { reload() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "Reading History",
            subtitle = if (items.isNotEmpty()) "${items.size} entries" else null,
            onBack = onBack,
            actions = {
                if (items.isNotEmpty()) {
                    FluentIconButton(
                        iconRes = R.drawable.ic_delete,
                        contentDescription = "Clear history",
                        tint = fluent.danger,
                        onClick = { showClearConfirm = true }
                    )
                }
            }
        )

        when {
            loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            items.isEmpty() -> {
                FluentEmptyState(
                    title = "No reading history",
                    subtitle = "Galleries you open will be logged here automatically."
                )
            }
            else -> {
                val gridState = rememberLazyGridState()
                Box(modifier = Modifier.weight(1f)) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(items, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                onClick = { onOpenGallery(gallery) }
                            )
                        }
                    }
                    FluentGridFastScroller(
                        gridState = gridState,
                        itemCount = items.size,
                        bottomPadding = 16.dp,
                        bubbleLabelForIndex = { idx -> "#${idx + 1}" },
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        ConfirmActionSheet(
            title = "Clear Reading History",
            message = "Remove all ${items.size} history entries from Meta?",
            confirmLabel = "Clear All",
            destructive = true,
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                scope.launch {
                    container.database.clearHistory()
                    reload()
                }
            }
        )
    }
}
