package com.kana.meta.ui.screens.gallery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.CacheFreshness
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.sync.BlendedRelatedEntry
import com.kana.meta.data.sync.BlendedRelatedSnapshot
import com.kana.meta.data.sync.RelatedGalleryPager
import com.kana.meta.ui.components.DirectionalContentTransition
import com.kana.meta.ui.components.FloatingBookLoader
import com.kana.meta.ui.components.FluentChip
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentGalleryGridShimmer
import com.kana.meta.ui.components.FluentPullToRefreshBox
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.components.rememberIsLandscape
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RelatedGalleriesScreen(
    container: MetaContainer,
    seedGalleryId: Int,
    seedTitle: String,
    onBack: () -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onSearchOnlineQuery: ((String) -> Unit)? = null,
    onOpenReaderDirect: ((galleryId: Int, page: Int, localPath: String?) -> Unit)? = null,
    onOpenRelated: ((galleryId: Int, title: String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val settings by container.settingsStore.state.collectAsState()
    val tagFilterRevision by container.tagFilterRevision.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val archiveResumeByPath by container.archiveResumeStore.pagesByPath.collectAsState()
    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
    val canOfferIspBypassRescue = !settings.ispBypassEnabled && !isVpnActive
    val scope = rememberCoroutineScope()
    val isLandscape = rememberIsLandscape()
    val columns = (if (isLandscape) settings.colLandMain else settings.colPortMain).coerceIn(1, 6)

    var filterMode by remember(seedGalleryId) { mutableIntStateOf(0) }
    var resolvedSeedDetail by remember(seedGalleryId) { mutableStateOf<GalleryDetail?>(null) }
    var onlinePool by remember(seedGalleryId) { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var blendedSnapshot by remember(seedGalleryId) { mutableStateOf(BlendedRelatedSnapshot(anchorId = seedGalleryId)) }
    var pager by remember(seedGalleryId) { mutableStateOf<RelatedGalleryPager?>(null) }
    var activeTagSig by remember(seedGalleryId) { mutableStateOf("") }
    var loading by remember(seedGalleryId) { mutableStateOf(true) }
    var loadingMore by remember(seedGalleryId) { mutableStateOf(false) }
    var computingBlended by remember(seedGalleryId) { mutableStateOf(false) }
    var lastComputedSignature by remember(seedGalleryId) { mutableStateOf<Any?>(null) }
    var loadMoreJob by remember(seedGalleryId) { mutableStateOf<Job?>(null) }
    var didAutoFallbackOffline by remember(seedGalleryId) { mutableStateOf(false) }
    var hasMore by remember(seedGalleryId) { mutableStateOf(true) }
    var errorMessage by remember(seedGalleryId) { mutableStateOf<String?>(null) }
    var retryNonce by remember(seedGalleryId) { mutableIntStateOf(0) }
    var pendingPullScrollTop by remember(seedGalleryId) { mutableStateOf(false) }
    var lastFilterMode by remember(seedGalleryId) { mutableIntStateOf(filterMode) }
    var revealedIds by remember(seedGalleryId) { mutableStateOf<Set<Int>>(emptySet()) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var resumeNonce by remember { mutableIntStateOf(0) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = { contextMenuTarget = null }
    val navBarInset = rememberMainShellNavBarInset()
    val scrollTracker = remember(seedGalleryId) { ScrollViewportTracker() }
    var scrollCommand by remember(seedGalleryId) { mutableStateOf(ScrollTopCommand()) }

    fun requestGridScrollToTop(animated: Boolean) {
        val mode = if (animated && !reduceMotion) {
            ScrollTopDispatchMode.ANIMATE
        } else {
            ScrollTopDispatchMode.SNAP
        }
        scrollCommand = scrollTracker.nextCommand(mode)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        resumeNonce += 1
    }

    LaunchedEffect(favRevision, resumeNonce) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        contextMenuTarget = null
    }

    LaunchedEffect(filterMode) {
        contextMenuTarget = null
        if (filterMode != lastFilterMode) {
            lastFilterMode = filterMode
            requestGridScrollToTop(animated = false)
        }
    }

    LaunchedEffect(loading, pendingPullScrollTop) {
        if (!loading && pendingPullScrollTop) {
            pendingPullScrollTop = false
            requestGridScrollToTop(animated = true)
        }
    }

    val offlineSeriesEntries = remember(blendedSnapshot.offlineOnlyItems) {
        blendedSnapshot.offlineOnlyItems.filter { it.isSeries }
    }
    val offlineSimilarEntries = remember(blendedSnapshot.offlineOnlyItems) {
        blendedSnapshot.offlineOnlyItems.filter { !it.isSeries }
    }
    val totalOfflineMatches = blendedSnapshot.offlineOnlyItems.size
    val activeGridEntries: List<BlendedRelatedEntry> = remember(blendedSnapshot, filterMode) {
        when (filterMode) {
            1 -> blendedSnapshot.offlineOnlyItems
            2 -> blendedSnapshot.onlineOnlyItems
            else -> blendedSnapshot.allBlendedItems
        }
    }
    val gridState = rememberDeterministicGridState(
        tracker = scrollTracker,
        command = scrollCommand,
        datasetVersion = Triple(filterMode, retryNonce, activeGridEntries.firstOrNull()?.summary?.id)
    )

    DisposableEffect(Unit) {
        onDispose {
            container.feedThumbnailPrefetcher.cancelScope("related")
        }
    }

    LaunchedEffect(
        resolvedSeedDetail,
        onlinePool,
        offlineItems,
        settings.titleType,
        settings.feedLanguage,
        settings.useAccountTags,
        settings.removeAvoidedGalleries,
        tagFilterRevision
    ) {
        val anchor = resolvedSeedDetail ?: run {
            computingBlended = false
            return@LaunchedEffect
        }
        val effectivePool = onlinePool.takeIf { it.isNotEmpty() }
        val sig = listOf(
            anchor,
            effectivePool,
            offlineItems,
            settings.titleType,
            settings.feedLanguage,
            settings.useAccountTags,
            settings.removeAvoidedGalleries,
            tagFilterRevision
        )
        if (sig == lastComputedSignature) {
            computingBlended = false
            return@LaunchedEffect
        }
        computingBlended = true
        try {
            blendedSnapshot = container.relatedBlendedRepository.computeBlended(
                anchor = anchor,
                rawSeeds = anchor.related,
                offlineLibrary = offlineItems,
                feedLanguage = settings.feedLanguage,
                titleType = settings.titleType,
                useAccountTags = settings.useAccountTags,
                removeAvoided = settings.removeAvoidedGalleries,
                maxSeries = 16,
                maxSimilar = 32,
                explicitOnlinePool = effectivePool
            )
            lastComputedSignature = sig
        } finally {
            computingBlended = false
        }
    }

    LaunchedEffect(errorMessage, totalOfflineMatches, activeGridEntries.size, loading, didAutoFallbackOffline) {
        if (!didAutoFallbackOffline &&
            !loading &&
            errorMessage != null &&
            activeGridEntries.isEmpty() &&
            totalOfflineMatches > 0 &&
            filterMode != 1
        ) {
            didAutoFallbackOffline = true
            filterMode = 1
        }
    }

    fun loadMore(initial: Boolean = false) {
        val activePager = pager ?: return
        if (!initial && (loading || loadingMore || !hasMore)) return
        loadMoreJob?.cancel()
        if (initial) loading = true else loadingMore = true
        errorMessage = null
        val capturedTagSig = activeTagSig
        val capturedFeedLang = settings.feedLanguage
        loadMoreJob = scope.launch {
            val res = try {
                Result.success(activePager.loadNextPage(maxRequests = 2))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                container.relatedBlendedRepository.recordRateLimitIfApplicable(t)
                Result.failure(t)
            }
            if (pager !== activePager) return@launch
            res
                .onSuccess { batch ->
                    hasMore = activePager.hasMore
                    if (batch.isNotEmpty()) {
                        val merged = (onlinePool + batch).distinctBy { it.id }
                        if (merged != onlinePool) {
                            computingBlended = true
                            onlinePool = merged
                        }
                        container.relatedBlendedRepository.persistExpandedPool(
                            galleryId = seedGalleryId,
                            feedLanguage = capturedFeedLang,
                            tagSignature = capturedTagSig,
                            onlineItems = merged
                        )
                        container.feedThumbnailPrefetcher.prefetchCovers(
                            scopeKey = "related",
                            summaries = batch,
                            retainExisting = true
                        )
                    }
                    loading = false
                    loadingMore = false
                }
                .onFailure { err ->
                    val friendly = NhentaiApi.friendlyErrorMessage(err, "Cannot reach nhentai. Check your network or VPN.")
                    errorMessage = friendly
                    if (activeGridEntries.isNotEmpty()) {
                        container.statusFeedback.show(friendly, 2200L)
                    }
                    loading = false
                    loadingMore = false
                }
        }
    }

    LaunchedEffect(
        seedGalleryId,
        retryNonce,
        tagFilterRevision,
        settings.feedLanguage,
        settings.useAccountTags,
        settings.removeAvoidedGalleries
    ) {
        loadMoreJob?.cancel()
        loadMoreJob = null
        loadingMore = false
        if (seedGalleryId <= 0) {
            loading = false
            errorMessage = "External archives do not have an online gallery ID."
            return@LaunchedEffect
        }
        loading = true
        hasMore = true
        errorMessage = null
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
        if (seedDetail == null) {
            resolvedSeedDetail = null
            loading = false
            errorMessage = "Could not resolve seed gallery #$seedGalleryId"
            return@LaunchedEffect
        }

        val immediate = container.relatedBlendedRepository.computeBlended(
            anchor = seedDetail,
            rawSeeds = seedDetail.related,
            offlineLibrary = offlineItems,
            feedLanguage = settings.feedLanguage,
            titleType = settings.titleType,
            useAccountTags = settings.useAccountTags,
            removeAvoided = settings.removeAvoidedGalleries,
            maxSeries = 16,
            maxSimilar = 32
        )
        blendedSnapshot = immediate
        onlinePool = immediate.rawOnlinePool
        lastComputedSignature = listOf(
            seedDetail,
            immediate.rawOnlinePool.takeIf { it.isNotEmpty() },
            offlineItems,
            settings.titleType,
            settings.feedLanguage,
            settings.useAccountTags,
            settings.removeAvoidedGalleries,
            tagFilterRevision
        )
        resolvedSeedDetail = seedDetail
        if (immediate.rawOnlinePool.isNotEmpty()) {
            container.feedThumbnailPrefetcher.prefetchCovers(
                scopeKey = "related",
                summaries = immediate.rawOnlinePool,
                retainExisting = true
            )
        }

        val (created, tagSig) = container.relatedBlendedRepository.createFullPager(
            anchor = seedDetail,
            initialSeeds = if (immediate.hasExpandedOnline) emptyList() else seedDetail.related,
            feedLanguage = settings.feedLanguage,
            titleType = settings.titleType,
            useAccountTags = settings.useAccountTags,
            removeAvoided = settings.removeAvoidedGalleries
        )
        if (immediate.rawOnlinePool.isNotEmpty()) {
            created.seedAlreadyShown(immediate.rawOnlinePool.map { it.id })
        }
        pager = created
        activeTagSig = tagSig
        hasMore = created.hasMore

        val distinctCrossArtists = RelatedQueryPlanner.countDistinctCrossArtists(
            anchor = seedDetail,
            summaries = immediate.nonSeriesBlendedItems.map { it.summary }
        )
        if (immediate.hasExpandedOnline &&
            immediate.nonSeriesBlendedItems.size >= 16 &&
            distinctCrossArtists >= 8
        ) {
            loading = false
            loadingMore = false
            return@LaunchedEffect
        }

        if (immediate.allBlendedItems.isNotEmpty()) {
            loading = false
            loadingMore = true
        }

        val firstBatchResult = runSuspendCatching { created.loadNextPage(maxRequests = 2) }
        hasMore = created.hasMore
        val firstBatch = firstBatchResult.getOrDefault(emptyList())
        if (firstBatch.isNotEmpty()) {
            container.feedThumbnailPrefetcher.prefetchCovers(
                scopeKey = "related",
                summaries = firstBatch,
                retainExisting = true
            )
            val merged = (onlinePool + firstBatch).distinctBy { it.id }
            if (merged != onlinePool) {
                computingBlended = true
                onlinePool = merged
            }
            container.relatedBlendedRepository.persistExpandedPool(
                galleryId = seedGalleryId,
                feedLanguage = settings.feedLanguage,
                tagSignature = tagSig,
                onlineItems = merged
            )
        } else if (firstBatchResult.isFailure) {
            val err = firstBatchResult.exceptionOrNull()
            container.relatedBlendedRepository.recordRateLimitIfApplicable(err)
            errorMessage = NhentaiApi.friendlyErrorMessage(
                err ?: Exception(),
                "Unable to load online related galleries"
            )
        }
        loading = false
        loadingMore = false
    }

    val lookaheadCount = maxOf(8, columns * 3)
    LaunchedEffect(
        gridState,
        lookaheadCount,
        hasMore,
        loading,
        loadingMore,
        activeGridEntries.size,
        errorMessage,
        filterMode
    ) {
        if (filterMode == 1 || !hasMore || loading || loadingMore || errorMessage != null) return@LaunchedEffect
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateTopChromeFade()
                .chromeTapToDismissIfActive(
                    active = contextMenuTarget != null,
                    onDismiss = dismissOverlay
                )
        ) {
            FluentTopBar(
                title = "Related Galleries",
                subtitle = seedTitle.ifBlank { "#$seedGalleryId" },
                onBack = onBack
            )

            FluentExpandableSection(
                visible = offlineItems.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                val filterSegments = remember(totalOfflineMatches) {
                    listOf(
                        FluentTabSegment(key = "related_all", label = "All Blended"),
                        FluentTabSegment(
                            key = "related_local",
                            label = "In Library",
                            badgeCount = totalOfflineMatches
                        ),
                        FluentTabSegment(key = "related_online", label = "Online Only")
                    )
                }
                FluentSegmentedTabPill(
                    segments = filterSegments,
                    selectedIndex = filterMode.coerceIn(0, 2),
                    onSelectIndex = { idx -> filterMode = idx.coerceIn(0, 2) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    scrollable = false,
                    compact = true
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            FluentPullToRefreshBox(
                isRefreshing = filterMode != 1 && loading && activeGridEntries.isNotEmpty(),
                onRefresh = {
                    requestGridScrollToTop(animated = true)
                    pendingPullScrollTop = true
                    retryNonce += 1
                },
                enabled = filterMode != 1,
                modifier = Modifier
                    .fillMaxSize()
                    .recordAndSoftenContentBackdrop(
                        backdropState = backdropState,
                        active = contextMenuTarget != null,
                        blurRadius = 6.dp,
                        canvasColor = fluent.canvas
                    )
            ) {
            DirectionalContentTransition(
                targetState = filterMode,
                orderSelector = { it },
                modifier = Modifier.fillMaxSize(),
                label = "relatedFilterMode"
            ) { currentFilterMode ->
            Column(modifier = Modifier.fillMaxSize()) {
                if (currentFilterMode == 1) {
                    if (totalOfflineMatches == 0) {
                        FluentEmptyState(
                            title = "No similar offline galleries",
                            subtitle = "No matching series or similar creators/tags were found in your offline library.",
                            emptyKind = FluentEmptyKind.DOWNLOADED,
                            actionLabel = "View Blended Related",
                            onAction = { filterMode = 0 },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (offlineSeriesEntries.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "off_series_hdr") {
                                    val currentPartNum = remember(resolvedSeedDetail) {
                                        resolvedSeedDetail?.let {
                                            SeriesStemPolicy.extractBestPartNumber(
                                                titleJapanese = it.titleJapanese,
                                                titlePretty = it.titlePretty,
                                                titleEnglish = it.titleEnglish
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (currentPartNum != null) {
                                            "Series in Library (Parts · ${offlineSeriesEntries.size} · Current: Part $currentPartNum)"
                                        } else {
                                            "Series in Library (Parts · ${offlineSeriesEntries.size})"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary,
                                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                    )
                                }
                                items(
                                    items = offlineSeriesEntries,
                                    key = { "off_ser_${it.summary.localFolderPath?.takeIf { p -> p.isNotBlank() } ?: it.summary.id}" },
                                    contentType = { "gallery_card" }
                                ) { entry ->
                                    val gallery = entry.summary
                                    val resolvedCover = localCovers[gallery.id]?.takeIf { it.isNotBlank() }
                                        ?: offlineRecords[gallery.id]?.coverFile?.toString()
                                        ?: gallery.thumbnailUrl.takeIf { it.isNotBlank() }
                                    val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                    val savedResume = if (gallery.id > 0) {
                                        resumeById[gallery.id] ?: 0
                                    } else {
                                        gallery.localFolderPath?.let { archiveResumeByPath[it] } ?: 0
                                    }
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        isAvoided = isAvoidedCard,
                                        avoidedRevealed = gallery.id in revealedIds,
                                        onRevealAvoided = { revealedIds = revealedIds + gallery.id },
                                        isDownloaded = true,
                                        localCoverPath = resolvedCover,
                                        relationBadge = entry.relationBadge ?: "Series",
                                        resumePage = savedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                val lp = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString()
                                                onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                            }
                                        } else null,
                                        onClick = { onOpenGallery(gallery) },
                                        onLongClickWithBounds = { bounds ->
                                            contextMenuTarget = GalleryContextMenuTarget(
                                                gallery = gallery,
                                                anchorBoundsInRoot = bounds,
                                                localPath = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString(),
                                                isDownloaded = true,
                                                localCoverPath = resolvedCover,
                                                isFavorite = gallery.id in favIdsSet,
                                                resumePage = savedResume,
                                                showTitles = settings.showTitles,
                                                isAvoided = isAvoidedCard,
                                                avoidedRevealed = gallery.id in revealedIds,
                                                relationBadge = entry.relationBadge ?: "Series"
                                            )
                                        }
                                    )
                                }
                            }

                            if (offlineSimilarEntries.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "off_sim_hdr") {
                                    Text(
                                        text = "Similar in Your Library (${offlineSimilarEntries.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                    )
                                }
                                items(
                                    items = offlineSimilarEntries,
                                    key = { "off_sim_${it.summary.localFolderPath?.takeIf { p -> p.isNotBlank() } ?: it.summary.id}" },
                                    contentType = { "gallery_card" }
                                ) { entry ->
                                    val gallery = entry.summary
                                    val resolvedCover = localCovers[gallery.id]?.takeIf { it.isNotBlank() }
                                        ?: offlineRecords[gallery.id]?.coverFile?.toString()
                                        ?: gallery.thumbnailUrl.takeIf { it.isNotBlank() }
                                    val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                    val savedResume = if (gallery.id > 0) {
                                        resumeById[gallery.id] ?: 0
                                    } else {
                                        gallery.localFolderPath?.let { archiveResumeByPath[it] } ?: 0
                                    }
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        isAvoided = isAvoidedCard,
                                        avoidedRevealed = gallery.id in revealedIds,
                                        onRevealAvoided = { revealedIds = revealedIds + gallery.id },
                                        isDownloaded = true,
                                        localCoverPath = resolvedCover,
                                        relationBadge = entry.relationBadge,
                                        resumePage = savedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                val lp = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString()
                                                onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                            }
                                        } else null,
                                        onClick = { onOpenGallery(gallery) },
                                        onLongClickWithBounds = { bounds ->
                                            contextMenuTarget = GalleryContextMenuTarget(
                                                gallery = gallery,
                                                anchorBoundsInRoot = bounds,
                                                localPath = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString(),
                                                isDownloaded = true,
                                                localCoverPath = resolvedCover,
                                                isFavorite = gallery.id in favIdsSet,
                                                resumePage = savedResume,
                                                showTitles = settings.showTitles,
                                                isAvoided = isAvoidedCard,
                                                avoidedRevealed = gallery.id in revealedIds,
                                                relationBadge = entry.relationBadge
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else {
                    when {
                        (loading || loadingMore || computingBlended) && activeGridEntries.isEmpty() -> {
                            FluentGalleryGridShimmer(columns = columns, modifier = Modifier.weight(1f))
                        }
                        errorMessage != null && activeGridEntries.isEmpty() -> {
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
                                secondaryActionLabel = if (canOfferIspBypassRescue) "Enable ISP Bypass" else null,
                                onSecondaryAction = if (canOfferIspBypassRescue) {
                                    {
                                        container.enableIspBypassAndRetry {
                                            if (pager == null) {
                                                retryNonce += 1
                                            } else {
                                                loadMore(initial = true)
                                            }
                                        }
                                    }
                                } else null,
                                tertiaryActionLabel = if (totalOfflineMatches > 0) {
                                    "Show Similar in Offline Library ($totalOfflineMatches)"
                                } else null,
                                onTertiaryAction = if (totalOfflineMatches > 0) {
                                    { filterMode = 1 }
                                } else null,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        activeGridEntries.isEmpty() -> {
                            FluentEmptyState(
                                title = "No related galleries",
                                subtitle = "No matching tags or related recommendations were found.",
                                emptyKind = FluentEmptyKind.SEARCH_TAGS_HISTORY,
                                actionLabel = if (totalOfflineMatches > 0) {
                                    "Show Similar in Offline Library ($totalOfflineMatches)"
                                } else null,
                                onAction = if (totalOfflineMatches > 0) {
                                    { filterMode = 1 }
                                } else null,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> {
                            if (errorMessage != null) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = fluent.surfaceElevated,
                                    border = BorderStroke(1.dp, fluent.borderStrong),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = errorMessage.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = fluent.textSecondary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = fluent.accentContainer,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { loadMore(initial = false) }
                                        ) {
                                            Text(
                                                text = "Retry",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.accent,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        if (canOfferIspBypassRescue) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = fluent.sunken,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        container.enableIspBypassAndRetry {
                                                            loadMore(initial = false)
                                                        }
                                                    }
                                            ) {
                                                Text(
                                                    text = "ISP Bypass",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = fluent.textPrimary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            val activeSeriesEntries = remember(activeGridEntries) {
                                activeGridEntries.filter { it.isSeries }
                            }
                            val activeNonSeriesEntries = remember(activeGridEntries) {
                                activeGridEntries.filter { !it.isSeries }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = gridState,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (activeSeriesEntries.isNotEmpty()) {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "blend_ser_hdr", contentType = "section_header") {
                                        val currentPartNum = remember(resolvedSeedDetail) {
                                            resolvedSeedDetail?.let {
                                                SeriesStemPolicy.extractBestPartNumber(
                                                    titleJapanese = it.titleJapanese,
                                                    titlePretty = it.titlePretty,
                                                    titleEnglish = it.titleEnglish
                                                )
                                            }
                                        }
                                        Text(
                                            text = if (currentPartNum != null) {
                                                "Series (Parts · ${activeSeriesEntries.size} · Current: Part $currentPartNum)"
                                            } else {
                                                "Series (Parts · ${activeSeriesEntries.size})"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = fluent.textPrimary,
                                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                        )
                                    }
                                    items(
                                        items = activeSeriesEntries,
                                        key = { entry ->
                                            val g = entry.summary
                                            "blend_ser_${g.localFolderPath?.takeIf { it.isNotBlank() } ?: g.id}"
                                        },
                                        contentType = { "gallery_card" }
                                    ) { entry ->
                                        val gallery = entry.summary
                                        val localCover = localCovers[gallery.id]?.takeIf { it.isNotBlank() }
                                            ?: offlineRecords[gallery.id]?.coverFile?.toString()
                                            ?: gallery.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                        val isSavedLocal = entry.isOffline || localCover != null
                                        val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                        val savedResume = if (gallery.id > 0) {
                                            resumeById[gallery.id] ?: 0
                                        } else {
                                            gallery.localFolderPath?.let { archiveResumeByPath[it] } ?: 0
                                        }
                                        FluentGalleryCard(
                                            gallery = gallery,
                                            showTitles = settings.showTitles,
                                            isAvoided = isAvoidedCard,
                                            avoidedRevealed = gallery.id in revealedIds,
                                            onRevealAvoided = { revealedIds = revealedIds + gallery.id },
                                            isDownloaded = isSavedLocal,
                                            localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                            relationBadge = entry.relationBadge ?: "Series",
                                            resumePage = savedResume,
                                            isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                            onResumeClick = if (onOpenReaderDirect != null) {
                                                {
                                                    val lp = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString()
                                                    onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                                }
                                            } else null,
                                            onClick = { onOpenGallery(gallery) },
                                            onLongClickWithBounds = { bounds ->
                                                contextMenuTarget = GalleryContextMenuTarget(
                                                    gallery = gallery,
                                                    anchorBoundsInRoot = bounds,
                                                    localPath = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString(),
                                                    isDownloaded = isSavedLocal,
                                                    localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                    isFavorite = gallery.id in favIdsSet,
                                                    resumePage = savedResume,
                                                    showTitles = settings.showTitles,
                                                    isAvoided = isAvoidedCard,
                                                    avoidedRevealed = gallery.id in revealedIds,
                                                    relationBadge = entry.relationBadge ?: "Series"
                                                )
                                            }
                                        )
                                    }
                                    if (activeNonSeriesEntries.isNotEmpty()) {
                                        item(span = { GridItemSpan(maxLineSpan) }, key = "blend_rel_hdr", contentType = "section_header") {
                                            Text(
                                                text = "More Related (${activeNonSeriesEntries.size})",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = fluent.textPrimary,
                                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                            )
                                        }
                                    }
                                }
                                items(
                                    items = activeNonSeriesEntries,
                                    key = { entry ->
                                        val g = entry.summary
                                        if (entry.isOffline) {
                                            "blend_off_${g.localFolderPath?.takeIf { it.isNotBlank() } ?: g.id}"
                                        } else {
                                            "blend_on_${g.id}"
                                        }
                                    },
                                    contentType = { "gallery_card" }
                                ) { entry ->
                                    val gallery = entry.summary
                                    val localCover = localCovers[gallery.id]?.takeIf { it.isNotBlank() }
                                        ?: offlineRecords[gallery.id]?.coverFile?.toString()
                                        ?: gallery.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                    val isSavedLocal = entry.isOffline || localCover != null
                                    val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                    val savedResume = if (gallery.id > 0) {
                                        resumeById[gallery.id] ?: 0
                                    } else {
                                        gallery.localFolderPath?.let { archiveResumeByPath[it] } ?: 0
                                    }
                                    FluentGalleryCard(
                                        gallery = gallery,
                                        showTitles = settings.showTitles,
                                        isAvoided = isAvoidedCard,
                                        avoidedRevealed = gallery.id in revealedIds,
                                        onRevealAvoided = { revealedIds = revealedIds + gallery.id },
                                        isDownloaded = isSavedLocal,
                                        localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                        relationBadge = entry.relationBadge,
                                        resumePage = savedResume,
                                        isHiddenForPeek = contextMenuTarget?.matchesCard(gallery.id, gallery.localFolderPath) == true,
                                        onResumeClick = if (onOpenReaderDirect != null) {
                                            {
                                                val lp = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString()
                                                onOpenReaderDirect(gallery.id.coerceAtLeast(0), savedResume.coerceAtLeast(1), lp)
                                            }
                                        } else null,
                                        onClick = { onOpenGallery(gallery) },
                                        onLongClickWithBounds = { bounds ->
                                            contextMenuTarget = GalleryContextMenuTarget(
                                                gallery = gallery,
                                                anchorBoundsInRoot = bounds,
                                                localPath = gallery.localFolderPath ?: offlineRecords[gallery.id]?.directory?.toString(),
                                                isDownloaded = isSavedLocal,
                                                localCoverPath = localCover?.takeIf { it.isNotEmpty() },
                                                isFavorite = gallery.id in favIdsSet,
                                                resumePage = savedResume,
                                                showTitles = settings.showTitles,
                                                isAvoided = isAvoidedCard,
                                                avoidedRevealed = gallery.id in revealedIds,
                                                relationBadge = entry.relationBadge
                                            )
                                        }
                                    )
                                }
                                if (loading || loadingMore) {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "rel_loading", contentType = "loading") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 18.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            FloatingBookLoader(label = "Loading more related...")
                                        }
                                    }
                                }
                                val seedForExplore = resolvedSeedDetail
                                if (!loading && !loadingMore && onSearchOnlineQuery != null && seedForExplore != null) {
                                    val primaryCreator = seedForExplore.tags.forType(TagType.ARTIST).firstOrNull()
                                        ?: seedForExplore.tags.forType(TagType.GROUP).firstOrNull()
                                    val exploreTag = seedForExplore.tags.forType(TagType.PARODY)
                                        .firstOrNull { !it.name.equals("original", ignoreCase = true) }
                                        ?: seedForExplore.tags.forType(TagType.CHARACTER).firstOrNull()
                                        ?: seedForExplore.tags.forType(TagType.TAG)
                                            .firstOrNull { it.name.lowercase() !in setOf("translated", "english", "chinese", "japanese", "sole female", "sole male") }
                                    if (primaryCreator != null || exploreTag != null) {
                                        item(span = { GridItemSpan(maxLineSpan) }, key = "rel_explore_further", contentType = "explore_footer") {
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = fluent.surfaceElevated,
                                                border = BorderStroke(1.dp, fluent.border),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 6.dp, bottom = 12.dp)
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = "Explore Further",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = fluent.textPrimary
                                                    )
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        if (primaryCreator != null) {
                                                            FluentChip(
                                                                label = "More by ${primaryCreator.name}",
                                                                selected = false,
                                                                onClick = { onSearchOnlineQuery(primaryCreator.toQueryTag(TagStatus.ACCEPTED)) }
                                                            )
                                                        }
                                                        if (exploreTag != null) {
                                                            FluentChip(
                                                                label = "Explore ${exploreTag.name}",
                                                                selected = false,
                                                                onClick = { onSearchOnlineQuery(exploreTag.toQueryTag(TagStatus.ACCEPTED)) }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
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
                backdropState = backdropState,
                container = container,
                onDismiss = dismissOverlay,
                onReadNow = { galleryId, startPage, localPath ->
                    val lp = localPath ?: offlineRecords[galleryId]?.directory?.toString()
                    if (onOpenReaderDirect != null) {
                        onOpenReaderDirect(galleryId.coerceAtLeast(0), startPage.coerceAtLeast(1), lp)
                    } else {
                        activeGridEntries.firstOrNull { it.summary.id == galleryId }?.summary?.let(onOpenGallery)
                    }
                },
                onOpenDetail = { gallery -> onOpenGallery(gallery) },
                onFindSimilar = onOpenRelated,
                onSearchArtist = if (onSearchOnlineQuery != null) {
                    { artistQuery, _ -> onSearchOnlineQuery(artistQuery) }
                } else null,
                bottomSafeInset = navBarInset
            )
        }
    }
}
