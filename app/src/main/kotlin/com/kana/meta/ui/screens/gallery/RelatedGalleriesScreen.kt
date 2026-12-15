package com.kana.meta.ui.screens.gallery

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.sync.RelatedGalleryPager
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RelatedGalleriesScreen(
    container: MetaContainer,
    seedGalleryId: Int,
    seedTitle: String,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit
) {
    val fluent = LocalFluentColors.current
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain.coerceIn(1, 8) else settings.colPortMain.coerceIn(1, 6))

    var pager by remember(seedGalleryId) { mutableStateOf<RelatedGalleryPager?>(null) }
    var items by remember(seedGalleryId) { mutableStateOf<ImmutableList<GallerySummary>>(persistentListOf()) }
    var loading by remember(seedGalleryId) { mutableStateOf(true) }
    var loadingMore by remember(seedGalleryId) { mutableStateOf(false) }
    var hasMore by remember(seedGalleryId) { mutableStateOf(true) }
    var errorMessage by remember(seedGalleryId) { mutableStateOf<String?>(null) }
    var retryNonce by remember(seedGalleryId) { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()

    DisposableEffect(Unit) {
        onDispose {
            container.feedThumbnailPrefetcher.cancelScope("related")
        }
    }

    fun loadMore(initial: Boolean = false) {
        val activePager = pager ?: return
        if (!initial && (loadingMore || !hasMore)) return
        scope.launch {
            if (initial) loading = true else loadingMore = true
            runCatching { activePager.loadNextPage() }
                .onSuccess { batch ->
                    if (batch.isEmpty()) {
                        hasMore = false
                    } else {
                        val merged = (items + batch).distinctBy { it.id }
                        items = merged.toImmutableList()
                        withContext(Dispatchers.IO) {
                            container.apiCache.putRelated(seedGalleryId, merged)
                        }
                        container.feedThumbnailPrefetcher.prefetchCovers("related", batch)
                    }
                    loading = false
                    loadingMore = false
                }
                .onFailure { err ->
                    errorMessage = NhentaiApi.friendlyErrorMessage(err, "Unable to load related galleries")
                    loading = false
                    loadingMore = false
                }
        }
    }

    LaunchedEffect(seedGalleryId, retryNonce) {
        loading = true
        errorMessage = null
        val cachedRelated = withContext(Dispatchers.IO) {
            container.apiCache.getRelated(seedGalleryId)
        }
        val cachedDetail = withContext(Dispatchers.IO) {
            container.apiCache.getDetail(seedGalleryId)
        }
        val seedDetail = if (cachedDetail.freshness == CacheFreshness.FRESH && cachedDetail.value != null) {
            cachedDetail.value
        } else {
            runCatching {
                container.api.fetchGalleryDetail(seedGalleryId, includeRelatedAndFav = true).also { loaded ->
                    withContext(Dispatchers.IO) { container.apiCache.putDetail(loaded) }
                }
            }.getOrNull() ?: cachedDetail.value ?: container.database.getGalleryById(seedGalleryId)
        }

        if (seedDetail == null) {
            loading = false
            errorMessage = "Could not resolve seed gallery #$seedGalleryId"
            return@LaunchedEffect
        }
        val initialRelated = (if (cachedRelated.freshness == CacheFreshness.FRESH && !cachedRelated.value.isNullOrEmpty()) {
            cachedRelated.value
        } else {
            seedDetail.related
        }).distinctBy { it.id }
        val avoided = container.database.getAvoidedTags(settings.useAccountTags)
        val created = RelatedGalleryPager(
            api = container.api,
            sourceGalleryId = seedDetail.id,
            initialSeeds = initialRelated,
            initialSourceTags = seedDetail.tags.allTags,
            sourceLanguage = seedDetail.language,
            userOnlyLanguage = settings.feedLanguage,
            globalAvoidedTags = avoided,
            removeAvoided = settings.removeAvoidedGalleries,
            titleType = settings.titleType
        )
        pager = created
        items = initialRelated.toImmutableList()
        container.feedThumbnailPrefetcher.prefetchCovers("related", initialRelated)
        if (cachedRelated.freshness == CacheFreshness.FRESH && !cachedRelated.value.isNullOrEmpty()) {
            loading = false
            return@LaunchedEffect
        }
        val firstBatch = runCatching { created.loadNextPage() }.getOrDefault(emptyList())
        if (firstBatch.isNotEmpty()) {
            container.feedThumbnailPrefetcher.prefetchCovers("related", firstBatch)
            val merged = (items + firstBatch).distinctBy { it.id }
            items = merged.toImmutableList()
            withContext(Dispatchers.IO) {
                container.apiCache.putRelated(seedGalleryId, merged)
            }
        } else if (initialRelated.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                container.apiCache.putRelated(seedGalleryId, initialRelated)
            }
        }
        loading = false
    }

    LaunchedEffect(gridState, hasMore, loadingMore) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            (last.toLong() shl 32) or (info.totalItemsCount.toLong() and 0xFFFFFFFFL)
        }.distinctUntilChanged().collect { packed ->
            val last = (packed ushr 32).toInt()
            val total = packed.toInt()
            if (total > 0 && last >= total - 4 && hasMore && !loadingMore && !loading) {
                loadMore(initial = false)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "Related Galleries",
            subtitle = seedTitle.ifBlank { "#$seedGalleryId" },
            onBack = onBack
        )

        when {
            loading && items.isEmpty() -> {
                FluentGalleryGridShimmer(columns = columns, modifier = Modifier.weight(1f))
            }
            errorMessage != null && items.isEmpty() -> {
                FluentEmptyState(
                    title = "Unable to load related galleries",
                    subtitle = errorMessage ?: "Try again later.",
                    actionLabel = "Retry",
                    emptyKind = FluentEmptyKind.HOME_OFFLINE,
                    onAction = {
                        if (pager == null) {
                            retryNonce += 1
                        } else {
                            loadMore(initial = true)
                        }
                    }
                )
            }
            items.isEmpty() -> {
                FluentEmptyState(
                    title = "No related galleries",
                    subtitle = "No matching tags or related recommendations were found.",
                    emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY
                )
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.id }, contentType = { "gallery_card" }) { gallery ->
                        val localCover = localCovers[gallery.id]
                        FluentGalleryCard(
                            gallery = gallery,
                            showTitles = settings.showTitles,
                            isDownloaded = localCover != null,
                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                            onClick = { onOpenGallery(gallery) }
                        )
                    }
                    if (loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "rel_loading", contentType = "loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = fluent.accent)
                            }
                        }
                    } else if (hasMore) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "rel_more_btn", contentType = "load_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Button(
                                    onClick = { loadMore(initial = false) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text("Load More Related")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
