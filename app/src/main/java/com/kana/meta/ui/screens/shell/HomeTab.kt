package com.kana.meta.ui.screens.shell

import android.content.res.Configuration
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.SortType
import com.kana.meta.ui.components.ChangePageSheet
import com.kana.meta.ui.components.ErgonomicPageSwitcher
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.ThemeCycleIconButton
import com.kana.meta.ui.components.rememberMainShellBottomPadding
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalTabActive
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTab(
    viewModel: MainShellViewModel,
    onOpenGallery: (GallerySummary) -> Unit
) {
    val fluent = LocalFluentColors.current
    val state by viewModel.homeState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val avoidedIds by viewModel.avoidedTagIds.collectAsState()
    val revealedIds by viewModel.revealedGalleryIds.collectAsState()
    val tagFilterRevision by viewModel.container.tagFilterRevision.collectAsState()
    val isTabActive = LocalTabActive.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain else settings.colPortMain).coerceIn(1, 6)

    val gridState = rememberLazyGridState()
    var showJumpSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.ensureHomeInitialized()
    }

    LaunchedEffect(isTabActive, tagFilterRevision) {
        if (isTabActive) {
            viewModel.setSearchFabVisible(true)
            viewModel.syncHomeWithTagFilterRevisionIfNeeded()
        }
    }

    LaunchedEffect(gridState, settings.infiniteScrollHome, state.page, state.totalPages, state.loading) {
        if (!settings.infiniteScrollHome) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.distinctUntilChanged().collect { (last, total) ->
            if (total > 0 && last >= total - 4 && !state.loading && state.page < state.totalPages) {
                viewModel.loadHome(page = state.page + 1, forceNetwork = true, append = true)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Meta",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = fluent.textPrimary,
                modifier = Modifier.weight(1f)
            )
            ThemeCycleIconButton(
                themeMode = settings.themeMode,
                onCycle = {
                    val next = viewModel.container.settingsStore.toggleDarkLightMode()
                    val label = when (next) {
                        com.kana.meta.core.model.ThemeMode.LIGHT -> "Light"
                        com.kana.meta.core.model.ThemeMode.DARK -> "Dark"
                        com.kana.meta.core.model.ThemeMode.AMOLED -> "AMOLED"
                    }
                    viewModel.showToast("Theme: $label")
                }
            )
            FluentIconButton(
                iconRes = R.drawable.ic_refresh,
                contentDescription = "Refresh feed",
                onClick = { viewModel.loadHome(page = state.page, forceNetwork = true) }
            )
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(SortType.entries, key = { it.prefValue }, contentType = { "sort_chip" }) { sort ->
                FluentChip(
                    label = sort.displayLabel,
                    selected = state.sort == sort,
                    onClick = { viewModel.selectHomeSort(sort) }
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        if (state.loading && state.galleries.isNotEmpty()) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp),
                color = fluent.accent,
                trackColor = fluent.border
            )
        }

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = { viewModel.loadHome(page = 1, forceNetwork = true, isPullRefresh = true) },
            modifier = Modifier.weight(1f)
        ) {
            when {
                state.loading && state.galleries.isEmpty() -> {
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
                state.errorMessage != null && state.galleries.isEmpty() -> {
                    FluentEmptyState(
                        title = "Unable to load feed",
                        subtitle = state.errorMessage ?: "Check your connection or Cloudflare status.",
                        actionLabel = "Retry",
                        emptyKind = FluentEmptyKind.HOME_OFFLINE,
                        onAction = { viewModel.loadHome(page = state.page, forceNetwork = true) }
                    )
                }
                state.galleries.isEmpty() -> {
                    FluentEmptyState(
                        title = "No galleries found",
                        subtitle = "Adjust your language or tag filters in Settings to see more results.",
                        actionLabel = "Refresh",
                        emptyKind = FluentEmptyKind.HOME_OFFLINE,
                        onAction = { viewModel.loadHome(page = 1, forceNetwork = true) }
                    )
                }
                else -> {
                    val bottomPadding = rememberMainShellBottomPadding(extra = 8.dp)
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
                        items(state.galleries, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                            val hasAvoided = avoidedIds.isNotEmpty() &&
                                gallery.tags.allTags.any { it.id in avoidedIds }
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                isAvoided = hasAvoided,
                                avoidedRevealed = gallery.id in revealedIds,
                                onRevealAvoided = { viewModel.revealAvoidedGallery(gallery.id) },
                                onClick = { onOpenGallery(gallery) }
                            )
                        }

                        if (!settings.infiniteScrollHome && state.totalPages > 1) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "home_pager", contentType = "pager") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ErgonomicPageSwitcher(
                                        currentPage = state.page,
                                        totalPages = state.totalPages,
                                        onSelectPage = { p ->
                                            viewModel.loadHome(page = p, forceNetwork = true)
                                        },
                                        onOpenJumpSheet = { showJumpSheet = true }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = state.page,
            totalPages = state.totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> viewModel.loadHome(page = p, forceNetwork = true) }
        )
    }
}
