package com.kana.meta.ui.screens.gallery

import com.kana.meta.core.util.runSuspendCatching

import android.content.res.Configuration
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.sync.RelatedGalleryPager
import com.kana.meta.data.tags.OfflineSimilarityRecommendations
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.contextualBlurIfActive
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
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
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null,
    onSearchOnlineQuery: ((String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val archiveResumeByPath by container.archiveResumeStore.pagesByPath.collectAsState()
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(Unit) {
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val columns = (if (isLandscape) settings.colLandMain.coerceIn(1, 8) else settings.colPortMain.coerceIn(1, 6))

    var filterMode by remember { mutableIntStateOf(0) }
    var resolvedSeedDetail by remember(seedGalleryId) { mutableStateOf<GalleryDetail?>(null) }
    var offlineRecs by remember(seedGalleryId) { mutableStateOf(OfflineSimilarityRecommendations()) }
    var pager by remember(seedGalleryId) { mutableStateOf<RelatedGalleryPager?>(null) }
    var items by remember(seedGalleryId) { mutableStateOf<ImmutableList<GallerySummary>>(persistentListOf()) }
    var loading by remember(seedGalleryId) { mutableStateOf(true) }
    var loadingMore by remember(seedGalleryId) { mutableStateOf(false) }
    var hasMore by remember(seedGalleryId) { mutableStateOf(true) }
    var errorMessage by remember(seedGalleryId) { mutableStateOf<String?>(null) }
    var retryNonce by remember(seedGalleryId) { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()

    val totalOfflineMatches = offlineRecs.seriesInLibrary.size + offlineRecs.similarInLibrary.size

    DisposableEffect(Unit) {
        onDispose {
            container.feedThumbnailPrefetcher.cancelScope("related")
        }
    }

    LaunchedEffect(resolvedSeedDetail, offlineItems, settings.titleType) {
        val anchor = resolvedSeedDetail ?: return@LaunchedEffect
        if (offlineItems.isEmpty()) {
            offlineRecs = OfflineSimilarityRecommendations()
            return@LaunchedEffect
        }
        offlineRecs = withContext(Dispatchers.Default) {
            runSuspendCatching { container.tagSearchIndex.ensureLoaded() }
            container.gallerySearchIndex.recommendFromLocalLibrary(
                anchorDetail = anchor,
                localItems = offlineItems,
                preferredTitle = settings.titleType,
                maxSeries = 16,
                maxSimilar = 32
            )
        }
    }

    fun loadMore(initial: Boolean = false) {
        val activePager = pager ?: return
        if (!initial && (loadingMore || !hasMore)) return
        scope.launch {
            if (initial) loading = true else loadingMore = true
            errorMessage = null
            val res = try {
                Result.success(activePager.loadNextPage())
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            res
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
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network or VPN.")
                    errorMessage = friendly
                    if (items.isNotEmpty()) {
                        container.statusFeedback.show(friendly, 2200L)
                    }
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
        val localDetail = container.localLibraryIndex.getRecord(seedGalleryId)?.localGalleryItem?.detail
        val seedDetail = if (cachedDetail.freshness == CacheFreshness.FRESH && cachedDetail.value != null) {
            cachedDetail.value
        } else {
            runSuspendCatching {
                container.api.fetchGalleryDetail(seedGalleryId, includeRelatedAndFav = true).also { loaded ->
                    withContext(Dispatchers.IO) { container.apiCache.putDetail(loaded) }
                }
            }.getOrNull() ?: cachedDetail.value ?: container.database.getGalleryById(seedGalleryId) ?: localDetail
        }
        resolvedSeedDetail = seedDetail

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
        val firstBatchResult = runSuspendCatching { created.loadNextPage() }
        val firstBatch = firstBatchResult.getOrDefault(emptyList())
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
        } else if (firstBatchResult.isFailure) {
            errorMessage = NhentaiApi.friendlyErrorMessage(
                firstBatchResult.exceptionOrNull() ?: Exception(),
                "Unable to load online related galleries"
            )
            if (totalOfflineMatches > 0) {
                filterMode = 1
            }
        }
        loading = false
    }

    val lookaheadCount = maxOf(8, columns * 3)
    LaunchedEffect(gridState, lookaheadCount, hasMore, loadingMore, errorMessage, filterMode) {
        if (filterMode == 1) return@LaunchedEffect
        snapshotFlow {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            (last.toLong() shl 32) or (info.totalItemsCount.toLong() and 0xFFFFFFFFL)
        }.distinctUntilChanged().collect { packed ->
            val last = (packed ushr 32).toInt()
            val total = packed.toInt()
            if (total > 0 &&
                last >= (total - lookaheadCount).coerceAtLeast(0) &&
                hasMore &&
                !loadingMore &&
                !loading &&
                errorMessage == null
            ) {
                loadMore(initial = false)
            }
        }
    }

    val blendedOnlineAndOffline = remember(offlineRecs, items, filterMode, seedGalleryId) {
        if (filterMode == 2) {
            items.map { Triple(it, false, false) }
        } else {
            val seen = HashSet<Int>()
            val out = ArrayList<Triple<GallerySummary, Boolean, Boolean>>(
                offlineRecs.seriesInLibrary.size + offlineRecs.similarInLibrary.size + items.size
            )
            for (ser in offlineRecs.seriesInLibrary) {
                if (ser.id > 0) seen.add(ser.id)
                out.add(Triple(ser, true, true))
            }
            for (sim in offlineRecs.similarInLibrary) {
                if (sim.id <= 0 || seen.add(sim.id)) {
                    out.add(Triple(sim, true, false))
                }
            }
            for (rel in items) {
                if (rel.id != seedGalleryId && (rel.id <= 0 || seen.add(rel.id))) {
                    out.add(Triple(rel, false, false))
                }
            }
            out
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
            .contextualBlurIfActive(contextMenuTarget != null)
    ) {
        FluentTopBar(
            title = "Related Galleries",
            subtitle = seedTitle.ifBlank { "#$seedGalleryId" },
            onBack = onBack
        )

        if (offlineItems.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FluentChip(
                    label = "All Blended",
                    selected = filterMode == 0,
                    onClick = { filterMode = 0 }
                )
                FluentChip(
                    label = "In Library ($totalOfflineMatches)",
                    selected = filterMode == 1,
                    onClick = { filterMode = 1 }
                )
                FluentChip(
                    label = "Online Only",
                    selected = filterMode == 2,
                    onClick = { filterMode = 2 }
                )
            }
        }

        if (filterMode == 1) {
            if (totalOfflineMatches == 0) {
                FluentEmptyState(
                    title = "No similar offline galleries",
                    subtitle = "No matching series or similar creators/tags were found in your offline library.",
                    emptyKind = FluentEmptyKind.DOWNLOADED,
                    actionLabel = "View Blended Related",
                    onAction = { filterMode = 0 }
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (offlineRecs.seriesInLibrary.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "off_series_hdr") {
                            Text(
                                text = "Series in Your Library (${offlineRecs.seriesInLibrary.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                            )
                        }
                        items(
                            items = offlineRecs.seriesInLibrary,
                            key = { "off_ser_${it.localFolderPath ?: it.id}" },
                            contentType = { "gallery_card" }
                        ) { gallery ->
                            val savedResume = if (gallery.id > 0) {
                                resumeById[gallery.id] ?: 0
                            } else {
                                archiveResumeByPath[gallery.localFolderPath.orEmpty()] ?: 0
                            }
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                isDownloaded = true,
                                localCoverPath = gallery.thumbnailUrl,
                                resumePage = savedResume,
                                relationBadge = "Series",
                                onResumeClick = if (onOpenReaderDirect != null) {
                                    { onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), gallery.localFolderPath) }
                                } else null,
                                onLongClickWithBounds = { bounds ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    contextMenuTarget = GalleryContextMenuTarget(
                                        gallery = gallery,
                                        anchorBoundsInRoot = bounds,
                                        localPath = gallery.localFolderPath,
                                        isDownloaded = true,
                                        localCoverPath = gallery.thumbnailUrl,
                                        isFavorite = gallery.id > 0 && gallery.id in favIdsSnapshot,
                                        resumePage = savedResume
                                    )
                                },
                                onClick = { onOpenGallery(gallery) }
                            )
                        }
                    }

                    if (offlineRecs.similarInLibrary.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "off_sim_hdr") {
                            Text(
                                text = "Similar in Your Library (${offlineRecs.similarInLibrary.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                            )
                        }
                        items(
                            items = offlineRecs.similarInLibrary,
                            key = { "off_sim_${it.localFolderPath ?: it.id}" },
                            contentType = { "gallery_card" }
                        ) { gallery ->
                            val savedResume = if (gallery.id > 0) {
                                resumeById[gallery.id] ?: 0
                            } else {
                                archiveResumeByPath[gallery.localFolderPath.orEmpty()] ?: 0
                            }
                            val badge = remember(resolvedSeedDetail?.id, gallery.id, gallery.localFolderPath) {
                                RelatedQueryPlanner.describeRelationBadge(
                                    anchor = resolvedSeedDetail,
                                    candidate = gallery,
                                    isSeriesMatch = false,
                                    isOfflineSaved = true
                                )
                            }
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                isDownloaded = true,
                                localCoverPath = gallery.thumbnailUrl,
                                resumePage = savedResume,
                                relationBadge = badge,
                                onResumeClick = if (onOpenReaderDirect != null) {
                                    { onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), gallery.localFolderPath) }
                                } else null,
                                onLongClickWithBounds = { bounds ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    contextMenuTarget = GalleryContextMenuTarget(
                                        gallery = gallery,
                                        anchorBoundsInRoot = bounds,
                                        localPath = gallery.localFolderPath,
                                        isDownloaded = true,
                                        localCoverPath = gallery.thumbnailUrl,
                                        isFavorite = gallery.id > 0 && gallery.id in favIdsSnapshot,
                                        resumePage = savedResume
                                    )
                                },
                                onClick = { onOpenGallery(gallery) }
                            )
                        }
                    }
                }
            }
        } else {
            when {
                loading && blendedOnlineAndOffline.isEmpty() -> {
                    FluentGalleryGridShimmer(columns = columns, modifier = Modifier.weight(1f))
                }
                errorMessage != null && blendedOnlineAndOffline.isEmpty() -> {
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
                        },
                        secondaryActionLabel = if (totalOfflineMatches > 0) {
                            "Show Similar in Offline Library ($totalOfflineMatches)"
                        } else null,
                        onSecondaryAction = if (totalOfflineMatches > 0) {
                            { filterMode = 1 }
                        } else null
                    )
                }
                blendedOnlineAndOffline.isEmpty() -> {
                    FluentEmptyState(
                        title = "No related galleries",
                        subtitle = "No matching tags or related recommendations were found.",
                        emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY,
                        actionLabel = if (totalOfflineMatches > 0) {
                            "Show Similar in Offline Library ($totalOfflineMatches)"
                        } else null,
                        onAction = if (totalOfflineMatches > 0) {
                            { filterMode = 1 }
                        } else null
                    )
                }
                else -> {
                    FluentInlineNetworkBanner(
                        visible = errorMessage != null && blendedOnlineAndOffline.isNotEmpty(),
                        message = errorMessage.orEmpty(),
                        onRetry = { loadMore(initial = false) },
                        offlineLabel = if (totalOfflineMatches > 0 && filterMode != 1) "In Library ($totalOfflineMatches)" else null,
                        onOpenOffline = if (totalOfflineMatches > 0 && filterMode != 1) {
                            {
                                errorMessage = null
                                filterMode = 1
                            }
                        } else null,
                        onDismiss = { errorMessage = null }
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        state = gridState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = blendedOnlineAndOffline,
                            key = { (g, isOff, isSer) ->
                                when {
                                    isSer -> "blend_ser_${g.localFolderPath ?: g.id}"
                                    isOff -> "blend_off_${g.localFolderPath ?: g.id}"
                                    else -> "blend_on_${g.id}"
                                }
                            },
                            contentType = { "gallery_card" }
                        ) { (gallery, isFromLibrary, isSeriesHit) ->
                            val localCover = if (isFromLibrary) gallery.thumbnailUrl else localCovers[gallery.id]
                            val isSavedLocal = isFromLibrary || localCover != null
                            val savedResume = if (gallery.id > 0) {
                                resumeById[gallery.id] ?: 0
                            } else {
                                archiveResumeByPath[gallery.localFolderPath.orEmpty()] ?: 0
                            }
                            val badge = remember(resolvedSeedDetail?.id, gallery.id, gallery.localFolderPath, isSeriesHit, isSavedLocal) {
                                RelatedQueryPlanner.describeRelationBadge(
                                    anchor = resolvedSeedDetail,
                                    candidate = gallery,
                                    isSeriesMatch = isSeriesHit,
                                    isOfflineSaved = isSavedLocal
                                )
                            }
                            FluentGalleryCard(
                                gallery = gallery,
                                showTitles = settings.showTitles,
                                isDownloaded = isSavedLocal,
                                localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                resumePage = savedResume,
                                relationBadge = badge,
                                onResumeClick = if (onOpenReaderDirect != null) {
                                    {
                                        val lp = gallery.localFolderPath
                                            ?: (if (gallery.id > 0) container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath else null)
                                        onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                    }
                                } else null,
                                onLongClickWithBounds = { bounds ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val lp = gallery.localFolderPath
                                        ?: (if (gallery.id > 0) container.localLibraryIndex.getRecord(gallery.id)?.directory?.absolutePath else null)
                                    contextMenuTarget = GalleryContextMenuTarget(
                                        gallery = gallery,
                                        anchorBoundsInRoot = bounds,
                                        localPath = lp,
                                        isDownloaded = isSavedLocal,
                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                        isFavorite = gallery.id > 0 && gallery.id in favIdsSnapshot,
                                        resumePage = savedResume
                                    )
                                },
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

    GalleryContextMenuOverlay(
        target = contextMenuTarget,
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
