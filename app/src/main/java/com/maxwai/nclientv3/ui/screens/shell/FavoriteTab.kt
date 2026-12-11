package com.maxwai.nclientv3.ui.screens.shell

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.model.GallerySummary
import com.maxwai.nclientv3.core.policy.ScrollFabVisibilityController
import com.maxwai.nclientv3.ui.components.ChangePageSheet
import com.maxwai.nclientv3.ui.components.ErgonomicPageSwitcher
import com.maxwai.nclientv3.ui.components.FavoriteSyncSheet
import com.maxwai.nclientv3.ui.components.FluentCard
import com.maxwai.nclientv3.ui.components.FluentEmptyState
import com.maxwai.nclientv3.ui.components.FluentGalleryCard
import com.maxwai.nclientv3.ui.components.FluentGridFastScroller
import com.maxwai.nclientv3.ui.components.FluentIconButton
import com.maxwai.nclientv3.ui.components.FluentTopBar
import com.maxwai.nclientv3.ui.components.rememberMainShellBottomPadding
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun FavoriteTab(
    viewModel: MainShellViewModel,
    searchOpen: Boolean,
    onCloseSearch: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenRandomFavorite: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val state by viewModel.favoriteState.collectAsState()
    val settings by viewModel.container.settingsStore.state.collectAsState()
    val syncState by viewModel.container.favoriteSyncEngine.state.collectAsState()
    val account by viewModel.container.loginManager.accountState.collectAsState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandFavorite else settings.colPortFavorite).coerceIn(1, 6)

    var filterText by remember { mutableStateOf(state.query) }
    var showSyncSheet by remember { mutableStateOf(false) }
    var showJumpSheet by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()

    LaunchedEffect(searchOpen) {
        if (!searchOpen && filterText.isNotEmpty()) {
            filterText = ""
            viewModel.loadFavorites(page = 1, query = "")
        }
    }

    LaunchedEffect(filterText) {
        delay(140)
        if (filterText != state.query) {
            viewModel.loadFavorites(page = 1, query = filterText)
        }
    }

    val syncStatusText = remember(syncState) {
        when {
            syncState.running && syncState.writing && syncState.total > 0 ->
                "Updating favorites (${syncState.completed}/${syncState.total})..."
            syncState.running -> "Syncing favorites with nhentai..."
            syncState.errorMessage != null -> syncState.errorMessage ?: ""
            syncState.lastResult != null -> {
                val r = syncState.lastResult!!
                "Synced: +${r.downloaded} pulled, +${r.uploaded} pushed"
            }
            else -> ""
        }
    }

    LaunchedEffect(gridState) {
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = 0
        var prevOffset = 0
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
        FluentTopBar(
            title = "Favorites",
            subtitle = if (state.totalCount > 0) "${state.totalCount} saved" else null,
            actions = {
                FluentIconButton(
                    iconRes = R.drawable.ic_shuffle,
                    contentDescription = "Random favorite",
                    onClick = {
                        scope.launch {
                            val id = viewModel.pickRandomFavoriteId()
                            if (id != null) {
                                onOpenRandomFavorite(id)
                            } else {
                                viewModel.showToast("No favorites yet")
                            }
                        }
                    }
                )
                FluentIconButton(
                    iconRes = R.drawable.ic_meta_download,
                    contentDescription = "Download all favorites",
                    onClick = { viewModel.downloadAllFavorites() }
                )
                FluentIconButton(
                    iconRes = R.drawable.ic_sync,
                    contentDescription = "Sync favorites",
                    onClick = { showSyncSheet = true }
                )
            }
        )

        AnimatedVisibility(
            visible = searchOpen,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                placeholder = { Text("Search favorites...") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        tint = fluent.accent
                    )
                },
                trailingIcon = {
                    FluentIconButton(
                        iconRes = R.drawable.ic_close,
                        contentDescription = "Clear or close search",
                        onClick = {
                            if (filterText.isNotEmpty()) {
                                filterText = ""
                            } else {
                                onCloseSearch()
                            }
                        },
                        size = 36.dp,
                        iconSize = 18.dp
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        AnimatedVisibility(
            visible = syncState.running || syncStatusText.isNotBlank(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            FluentCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                backgroundColor = fluent.surfaceElevated
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = syncStatusText.ifBlank { "Syncing favorites..." },
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    if (!syncState.running) {
                        TextButton(onClick = { viewModel.container.favoriteSyncEngine.dismissBanner() }) {
                            Text("Dismiss")
                        }
                    }
                }
                if (syncState.running) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        color = fluent.accent
                    )
                }
            }
        }

        when {
            state.loading && state.galleries.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            state.galleries.isEmpty() -> {
                FluentEmptyState(
                    title = if (state.query.isNotBlank()) "No matching favorites" else "No favorites yet",
                    subtitle = if (state.query.isNotBlank()) {
                        "Try a different keyword or clear the filter."
                    } else {
                        "Tap the heart icon on any gallery, or sync your nhentai account favorites."
                    },
                    actionLabel = if (account.canSyncFavorites && state.query.isBlank()) "Sync Account Favorites" else null,
                    onAction = if (account.canSyncFavorites && state.query.isBlank()) {
                        { viewModel.triggerFavoriteTwoWaySync() }
                    } else null
                )
            }
            else -> {
                val bottomPadding = rememberMainShellBottomPadding(extra = 8.dp)
                Box(modifier = Modifier.weight(1f)) {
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
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                onClick = { onOpenGallery(gallery) }
                            )
                        }
                        if (!settings.infiniteScrollFavorite && state.totalPages > 1) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "fav_pager", contentType = "pager") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ErgonomicPageSwitcher(
                                        currentPage = state.page,
                                        totalPages = state.totalPages,
                                        onSelectPage = { p -> viewModel.loadFavorites(page = p) },
                                        onOpenJumpSheet = { showJumpSheet = true }
                                    )
                                }
                            }
                        }
                    }
                    FluentGridFastScroller(
                        gridState = gridState,
                        itemCount = state.galleries.size,
                        bottomPadding = bottomPadding,
                        bubbleLabelForIndex = { idx ->
                            state.galleries.getOrNull(idx)?.title?.firstOrNull()?.uppercaseChar()?.toString() ?: ""
                        },
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                }
            }
        }
    }

    if (showSyncSheet) {
        FavoriteSyncSheet(
            loggedIn = account.canSyncFavorites,
            syncing = syncState.running,
            statusMessage = syncStatusText,
            onDismiss = { showSyncSheet = false },
            onRunTwoWaySync = { viewModel.triggerFavoriteTwoWaySync() }
        )
    }

    if (showJumpSheet) {
        ChangePageSheet(
            currentPage = state.page,
            totalPages = state.totalPages,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { p -> viewModel.loadFavorites(page = p) }
        )
    }
}
