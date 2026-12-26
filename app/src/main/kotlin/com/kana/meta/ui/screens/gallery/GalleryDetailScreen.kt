package com.kana.meta.ui.screens.gallery

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kana.meta.core.policy.ScrollTopCommand
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.components.LucianBackToTopButton
import com.kana.meta.ui.components.rememberDeterministicGridState
import com.kana.meta.ui.theme.LocalSessionLocked
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kana.meta.R
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.DownloadStatus
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryDownloadTileState
import com.kana.meta.core.policy.GalleryTagClassifier
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.ResumeProgressPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.GalleryExportFormat
import com.kana.meta.data.download.DownloadRepository
import com.kana.meta.data.download.PartialDownloadDiagnostic
import com.kana.meta.data.prefs.GalleryAnnotation
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.sync.BlendedRelatedSnapshot
import com.kana.meta.data.sync.RelatedBlendedRepository
import com.kana.meta.ui.components.AnnotationSheetSection
import com.kana.meta.ui.components.GalleryNotesAndBookmarksSheet
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentDetailSkeleton
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentInlineNetworkBanner
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.LocalFlyingArcController
import com.kana.meta.ui.components.LucianArcFeedbackOverlay
import com.kana.meta.ui.components.LucianBookmarkRibbonButton
import com.kana.meta.ui.components.LucianFileExportModal
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianHeartBurstButton
import com.kana.meta.ui.components.OtherVersionsSheet
import com.kana.meta.ui.components.RandomHistorySheet
import com.kana.meta.ui.components.RangeDownloadSheet
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.ResumeOrJumpSheet
import com.kana.meta.ui.components.SharedGalleryCoverShape
import com.kana.meta.ui.components.VectorLanguageFlag
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.lucianAnimateGridItem
import com.kana.meta.ui.components.metaSharedGalleryCover
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.components.EditorialScreentoneSurface
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

private val OrderedTagTypes = listOf(
    TagType.PARODY to "Parodies",
    TagType.CHARACTER to "Characters",
    TagType.TAG to "Tags",
    TagType.ARTIST to "Artists",
    TagType.GROUP to "Groups",
    TagType.LANGUAGE to "Languages",
    TagType.CATEGORY to "Categories"
)
private val ActionTileShape = RoundedCornerShape(14.dp)
private val PageThumbShape = RoundedCornerShape(10.dp)
private val TagChipShape = RoundedCornerShape(8.dp)
private val PreviewColChoices = listOf(1, 2, 3, 4)
private val StartReadingCtaShape = RoundedCornerShape(14.dp)

private data class ActiveGalleryExportSession(
    val workIds: List<UUID>,
    val format: GalleryExportFormat,
    val titleSummary: String,
    val folderPath: String,
    val cachedItem: LocalGalleryItem?
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun GalleryDetailScreen(
    container: MetaContainer,
    initialGalleryId: Int,
    initialLocalPath: String?,
    randomMode: String,
    allowSharedCover: Boolean = true,
    onBack: () -> Unit,
    onOpenReader: (galleryId: Int, pageOneBased: Int, localPath: String?, protectedJump: Boolean) -> Unit,
    onOpenComments: (galleryId: Int, title: String) -> Unit,
    onOpenRelated: (galleryId: Int, title: String) -> Unit,
    onOpenGallery: (GallerySummary) -> Unit,
    onOpenTagSearch: (String, String) -> Unit,
    onHeroCoverVisibilityChanged: (Boolean) -> Unit = {},
    onSharedCoverInvalidated: () -> Unit = {},
    onOpenOfflineLibrary: (() -> Unit)? = null,
    onSearchOfflineQuery: ((String) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val viewModel: GalleryDetailViewModel = viewModel(
        factory = GalleryDetailViewModel.Factory(container, initialGalleryId, initialLocalPath, randomMode)
    )
    val uiState by viewModel.uiState.collectAsState()
    val settings by container.settingsStore.state.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val archiveResumeByPath by container.archiveResumeStore.pagesByPath.collectAsState()
    val annotationsByKey by container.galleryNotesStore.annotationsByKey.collectAsState()
    val isVpnActive by container.networkMonitor.isVpnActive.collectAsState()
    val canOfferIspBypassRescue = !settings.ispBypassEnabled && !isVpnActive
    val currentActiveId by rememberUpdatedState(uiState.activeId)

    var showRangeSheet by remember { mutableStateOf(false) }
    var showStatusSheet by remember { mutableStateOf(false) }
    var activeAnnotationSheetSection by remember { mutableStateOf<AnnotationSheetSection?>(null) }
    var showOtherVersionsSheet by remember { mutableStateOf(false) }
    var showRandomHistorySheet by remember { mutableStateOf(false) }
    var activeExportSession by remember { mutableStateOf<ActiveGalleryExportSession?>(null) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    var favIdsSnapshot by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingJumpPage by remember { mutableStateOf<Int?>(null) }
    val detailBackdropState = rememberContentBackdropState()
    val navBarInset = rememberMainShellNavBarInset()

    LaunchedEffect(Unit) {
        favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }
    var shuffleFabVisible by remember { mutableStateOf(true) }
    val tagFilterRevision by container.tagFilterRevision.collectAsState()
    var blendedRelated by remember { mutableStateOf(BlendedRelatedSnapshot(anchorId = 0)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var leavingForReader by remember { mutableStateOf(false) }
    val attemptedIdleExpandKeys = remember { HashSet<String>() }

    val detailScrollTracker = remember(uiState.activeId, randomMode) { ScrollViewportTracker() }
    var detailScrollCommand by remember(uiState.activeId, randomMode) { mutableStateOf(ScrollTopCommand()) }
    val gridState = rememberDeterministicGridState(
        tracker = detailScrollTracker,
        command = detailScrollCommand,
        datasetVersion = uiState.activeId
    )
    val isDetailSessionLocked = LocalSessionLocked.current
    val hasLoadedDetail = uiState.detail != null
    val isInitialLoading = uiState.loading
    val heroCoverVisible by remember(gridState, allowSharedCover, hasLoadedDetail, isInitialLoading) {
        derivedStateOf {
            when {
                isInitialLoading && !hasLoadedDetail && allowSharedCover -> true
                hasLoadedDetail -> {
                    val visible = gridState.layoutInfo.visibleItemsInfo
                    if (visible.isEmpty()) {
                        gridState.firstVisibleItemIndex == 0
                    } else {
                        visible.any { it.key == "hero_card" }
                    }
                }
                else -> false
            }
        }
    }
    LaunchedEffect(heroCoverVisible) {
        onHeroCoverVisibilityChanged(heroCoverVisible)
    }
    val isRandomSession = randomMode == "RANDOM" || randomMode == "RANDOM_FAVORITE"

    fun openReaderSafely(galleryId: Int, pageOneBased: Int, localPath: String?, protectedJump: Boolean) {
        leavingForReader = true
        container.chapterPreloadManager.markOpeningReader(galleryId)
        onOpenReader(galleryId, pageOneBased, localPath, protectedJump)
    }

    LaunchedEffect(uiState.activeId) {
        if (uiState.activeId > 0) {
            container.chapterPreloadManager.onDetailMounted(uiState.activeId)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        leavingForReader = false
        if (currentActiveId > 0) {
            container.chapterPreloadManager.onDetailMounted(currentActiveId)
        }
        viewModel.refreshBadgesOnResume()
        scope.launch {
            favIdsSnapshot = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(favIdsSnapshot)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            container.chapterPreloadManager.onLeaveDetailWithoutReader(currentActiveId)
        }
    }

    LaunchedEffect(gridState, isRandomSession) {
        if (!isRandomSession) return@LaunchedEffect
        val controller = ScrollFabVisibilityController(thresholdPx = 28)
        var prevIndex = 0
        var prevOffset = 0
        snapshotFlow {
            (gridState.firstVisibleItemIndex.toLong() shl 32) or
                (gridState.firstVisibleItemScrollOffset.toLong() and 0xFFFFFFFFL)
        }
            .distinctUntilChanged()
            .collect { packed ->
                val idx = (packed ushr 32).toInt()
                val off = packed.toInt()
                if (idx == 0 && off == 0) {
                    controller.forceVisible()
                } else {
                    val dy = if (idx == prevIndex) off - prevOffset else (idx - prevIndex) * 140
                    controller.onScrolled(dy)
                }
                prevIndex = idx
                prevOffset = off
                shuffleFabVisible = controller.isVisible
            }
    }

    val currentDetail = uiState.detail
    val activeId = uiState.activeId
    var partialRepairNonce by remember { mutableIntStateOf(0) }
    val detailActiveDownloadFlow = remember(container, currentDetail?.id) {
        val gid = currentDetail?.id ?: -1
        container.downloadRepository.downloads
            .map { if (gid > 0) it[gid] else null }
            .distinctUntilChanged()
    }
    val detailActiveDownload by detailActiveDownloadFlow.collectAsState(
        initial = currentDetail?.id?.let { container.downloadRepository.downloads.value[it] }
    )
    val partialDownloadDiagnostic by produceState<PartialDownloadDiagnostic?>(
        initialValue = null,
        currentDetail?.id,
        currentDetail?.localFolderPath,
        currentDetail?.pageCount,
        uiState.onDiskPageCount,
        detailActiveDownload?.status,
        detailActiveDownload?.downloadedPages,
        partialRepairNonce
    ) {
        val det = currentDetail
        val activeStatus = detailActiveDownload?.status
        if (det == null ||
            det.id <= 0 ||
            activeStatus == DownloadStatus.DOWNLOADING ||
            activeStatus == DownloadStatus.NOT_STARTED
        ) {
            value = null
            return@produceState
        }
        val mayHavePartialFolder = (uiState.onDiskPageCount in 1 until det.pageCount) ||
            !det.localFolderPath.isNullOrBlank() ||
            activeStatus == DownloadStatus.PAUSED ||
            activeStatus == DownloadStatus.CANCELED ||
            (det.isLocal && det.pages.any { it.localPath.isNullOrBlank() })
        value = if (mayHavePartialFolder) {
            container.downloadRepository.inspectMissingOrCorruptPages(
                detail = det,
                localPathOverride = uiState.activeLocalPath ?: det.localFolderPath
            ).takeIf { it.hasLocalFolder && it.missingOrCorruptPages.isNotEmpty() }
        } else {
            null
        }
    }

    LaunchedEffect(
        currentDetail?.id,
        currentDetail?.localFolderPath,
        currentDetail?.tags,
        uiState.related,
        offlineItems,
        settings.titleType,
        settings.feedLanguage,
        settings.useAccountTags,
        settings.removeAvoidedGalleries,
        tagFilterRevision
    ) {
        val anchor = currentDetail
        if (anchor == null) {
            blendedRelated = BlendedRelatedSnapshot(anchorId = 0)
            return@LaunchedEffect
        }
        val computed = container.relatedBlendedRepository.computeBlended(
            anchor = anchor,
            rawSeeds = uiState.related,
            offlineLibrary = offlineItems,
            feedLanguage = settings.feedLanguage,
            titleType = settings.titleType,
            useAccountTags = settings.useAccountTags,
            removeAvoided = settings.removeAvoidedGalleries,
            maxSeries = 12,
            maxSimilar = 14
        )
        blendedRelated = computed
        val expandKey = "${anchor.id}|${settings.feedLanguage.name}|$tagFilterRevision"
        if (!leavingForReader &&
            RelatedBlendedRepository.shouldIdleExpandDetail(anchor, computed) &&
            expandKey !in attemptedIdleExpandKeys
        ) {
            var completed = false
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (completed || leavingForReader || expandKey in attemptedIdleExpandKeys) {
                    return@repeatOnLifecycle
                }
                kotlinx.coroutines.delay(RelatedBlendedRepository.DETAIL_IDLE_EXPAND_DELAY_MS)
                if (leavingForReader || !attemptedIdleExpandKeys.add(expandKey)) {
                    return@repeatOnLifecycle
                }
                val expanded = container.relatedBlendedRepository.maybeExpandDetailTierOne(
                    anchor = anchor,
                    currentSnapshot = computed,
                    offlineLibrary = offlineItems,
                    feedLanguage = settings.feedLanguage,
                    titleType = settings.titleType,
                    useAccountTags = settings.useAccountTags,
                    removeAvoided = settings.removeAvoidedGalleries
                )
                completed = true
                if (expanded != null) {
                    blendedRelated = expanded
                }
            }
        }
    }
    val isFavorite = uiState.isFavorite
    val resumePage = uiState.resumePage
    val commentCount = uiState.commentCount
    val currentStatus = uiState.currentStatus
    val allStatuses = uiState.allStatuses
    val loading = uiState.loading
    val errorMessage = uiState.errorMessage
    val shuffling = uiState.shuffling

    val activeDetailId = currentDetail?.id ?: 0
    val baseFavoriteCount = (currentDetail?.favoriteCount ?: 0).coerceAtLeast(0)
    var favoriteBaseline by remember(activeDetailId, baseFavoriteCount) {
        mutableStateOf<Boolean?>(null)
    }
    LaunchedEffect(activeDetailId, baseFavoriteCount, loading) {
        if (currentDetail != null && activeDetailId > 0 && !loading && favoriteBaseline == null) {
            favoriteBaseline = isFavorite
        }
    }
    val favoriteCountDelta = when {
        favoriteBaseline == null -> 0
        isFavorite && favoriteBaseline == false -> 1
        !isFavorite && favoriteBaseline == true -> -1
        else -> 0
    }
    val displayedFavoriteCount = (baseFavoriteCount + favoriteCountDelta).coerceAtLeast(0)

    val flyingArcController = remember { LucianFlyingArcController() }
    var heroCoverBoundsInRoot by remember(activeDetailId) { mutableStateOf(Rect.Zero) }

    fun launchHeroCoverArc(detail: GalleryDetail?, targetKind: FlyingArcTargetKind) {
        if (detail == null) return
        val coverModel = detail.thumbnailUrl.ifBlank { detail.coverUrl }.takeIf { it.isNotBlank() }
        flyingArcController.launchArc(
            sourceRectInRoot = heroCoverBoundsInRoot,
            coverModel = coverModel,
            isMasked = false,
            targetKind = targetKind
        )
    }

    fun toggleFavorite() {
        val detailSnapshot = currentDetail
        val nextFav = !isFavorite
        if (detailSnapshot != null && detailSnapshot.id > 0 && favoriteBaseline == null) {
            favoriteBaseline = isFavorite
        }
        launchHeroCoverArc(
            detail = detailSnapshot,
            targetKind = if (nextFav) FlyingArcTargetKind.FAVORITE_ADD else FlyingArcTargetKind.FAVORITE_REMOVE
        )
        viewModel.toggleFavorite { msg ->
            container.statusFeedback.show(msg)
        }
    }

    fun shuffleNextGallery() {
        onSharedCoverInvalidated()
        viewModel.shuffleNext(
            onScrolledTop = {
                detailScrollCommand = detailScrollTracker.nextCommand(ScrollTopDispatchMode.SNAP)
            },
            onToast = { msg -> container.statusFeedback.show(msg) }
        )
    }

    fun startGalleryExport(detail: GalleryDetail, fmt: GalleryExportFormat) {
        val path = detail.localFolderPath
            ?: (if (detail.id > 0) container.localLibraryIndex.getRecord(detail.id)?.directory?.absolutePath else null)
        if (path.isNullOrBlank()) {
            container.statusFeedback.show("Local gallery files not found")
            return
        }
        val resolvedTitle = detail.displayTitle(settings.titleType)
        val cachedItem = container.localLibraryIndex.items.value.firstOrNull { it.folderPath == path }
        if (cachedItem != null) {
            val workId = container.downloadRepository.enqueueExport(cachedItem, fmt)
            if (workId != null) {
                activeExportSession = ActiveGalleryExportSession(
                    workIds = listOf(workId),
                    format = fmt,
                    titleSummary = resolvedTitle,
                    folderPath = path,
                    cachedItem = cachedItem
                )
            } else {
                container.statusFeedback.show("Failed to start ${fmt.code.uppercase(Locale.ROOT)} export")
            }
        } else {
            scope.launch {
                val localItem = withContext(Dispatchers.IO) {
                    container.localScanner.parseLocalFolder(File(path), settings.titleType)
                }
                if (localItem != null) {
                    val workId = container.downloadRepository.enqueueExport(localItem, fmt)
                    if (workId != null) {
                        activeExportSession = ActiveGalleryExportSession(
                            workIds = listOf(workId),
                            format = fmt,
                            titleSummary = resolvedTitle,
                            folderPath = path,
                            cachedItem = localItem
                        )
                    } else {
                        container.statusFeedback.show("Failed to start ${fmt.code.uppercase(Locale.ROOT)} export")
                    }
                } else {
                    container.statusFeedback.show("Unable to read local gallery files")
                }
            }
        }
    }

    CompositionLocalProvider(LocalFlyingArcController provides flyingArcController) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(1f)
                    .renderTopChromeAboveSharedCover(zIndex = 2f)
                    .background(fluent.canvas)
                    .chromeTapToDismissIfActive(
                        active = contextMenuTarget != null,
                        onDismiss = { contextMenuTarget = null }
                    )
            ) {
                FluentTopBar(
                    title = when {
                        currentDetail != null -> {
                            if (currentDetail.id > 0) "#${currentDetail.id}" else currentDetail.displayTitle(settings.titleType)
                        }
                        !isRandomSession && initialGalleryId > 0 -> "#$initialGalleryId"
                        else -> "Gallery"
                    },
                    onBack = onBack,
                    modifier = Modifier.animateTopChromeFade(),
                    actions = {
                        if (isRandomSession) {
                            RandomHistoryBadgeButton(
                                container = container,
                                onClick = { showRandomHistorySheet = true }
                            )
                        }
                    }
                )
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
                        backdropState = detailBackdropState,
                        active = contextMenuTarget != null,
                        blurRadius = 6.dp,
                        canvasColor = fluent.canvas
                    )
            ) {
            when {
                loading && currentDetail == null -> {
                    val previewSummary = remember(initialGalleryId) {
                        if (!isRandomSession && initialGalleryId > 0) {
                            container.getGalleryPreview(initialGalleryId)
                        } else {
                            null
                        }
                    }
                    if (allowSharedCover && !isRandomSession && initialGalleryId > 0) {
                        HeroLoadingPreviewLayout(
                            galleryId = initialGalleryId,
                            preview = previewSummary,
                            localCoverPath = localCovers[initialGalleryId]?.takeIf { it.isNotEmpty() },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        FluentDetailSkeleton(modifier = Modifier.weight(1f))
                    }
                }
                errorMessage != null && currentDetail == null -> {
                    val offerIspRescue = canOfferIspBypassRescue && !uiState.isRateLimitedError
                    FluentEmptyState(
                        title = if (uiState.isRateLimitedError) "Rate limited by nhentai" else "Couldn't load gallery",
                        subtitle = errorMessage,
                        actionLabel = "Retry",
                        emptyKind = FluentEmptyKind.HOME_OFFLINE,
                        onAction = {
                            viewModel.loadGallery(uiState.activeId, uiState.activeLocalPath)
                        },
                        secondaryActionLabel = if (offerIspRescue) "Enable ISP Bypass" else null,
                        onSecondaryAction = if (offerIspRescue) {
                            {
                                container.enableIspBypassAndRetry {
                                    viewModel.loadGallery(uiState.activeId, uiState.activeLocalPath)
                                }
                            }
                        } else null,
                        tertiaryActionLabel = if (offlineItems.isNotEmpty() && onOpenOfflineLibrary != null) {
                            "Open Offline Library (${offlineItems.size})"
                        } else null,
                        onTertiaryAction = if (offlineItems.isNotEmpty() && onOpenOfflineLibrary != null) {
                            { onOpenOfflineLibrary() }
                        } else null
                    )
                }
                currentDetail != null -> {
                    val renderDetailGrid: @Composable (GalleryDetail) -> Unit = { shownDetail ->
                        val previewCols = settings.detailPreviewColumns.coerceIn(1, 4)
                        val previewColSegments = remember {
                            PreviewColChoices.map { cols ->
                                FluentTabSegment(key = "cols_$cols", label = "$cols")
                            }
                        }
                        var prevPreviewCols by remember { mutableIntStateOf(previewCols) }
                        val previewGridAlpha = remember { Animatable(1f) }
                        LaunchedEffect(previewCols, reduceMotion) {
                            if (previewCols != prevPreviewCols) {
                                prevPreviewCols = previewCols
                                if (reduceMotion) {
                                    previewGridAlpha.snapTo(1f)
                                } else {
                                    previewGridAlpha.snapTo(0.45f)
                                    previewGridAlpha.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(220, easing = LucianMotionTokens.Ease)
                                    )
                                }
                            }
                        }
                        val creator = remember(shownDetail.tags) {
                            GalleryTagClassifier.resolveCreator(shownDetail.tags)
                        }
                        val displayTitle = remember(shownDetail, settings.titleType) {
                            shownDetail.displayTitle(settings.titleType)
                        }
                        val distinctPages = remember(shownDetail.pages) {
                            shownDetail.pages.distinctBy { it.index }
                        }
                        val activeBlended = if (blendedRelated.anchorId == shownDetail.id) {
                            blendedRelated
                        } else {
                            BlendedRelatedSnapshot(anchorId = shownDetail.id)
                        }
                        val seriesItems = activeBlended.seriesItems
                        val blendedRelatedItems = activeBlended.nonSeriesBlendedItems
                        val expandedRelatedCount = if (activeBlended.hasExpandedOnline && activeBlended.allBlendedItems.size > 5) {
                            activeBlended.allBlendedItems.size
                        } else {
                            0
                        }
                        val annotationKey = remember(shownDetail.id, shownDetail.localFolderPath) {
                            GalleryNotesAndBookmarksStore.canonicalKey(shownDetail.id, shownDetail.localFolderPath)
                        }
                        val activeAnnotation = annotationKey?.let { annotationsByKey[it] }
                        val bookmarkCount = activeAnnotation?.bookmarks?.size ?: 0
                        val hasNote = activeAnnotation?.note?.isNotBlank() == true
                        val shownFavoriteCount = if (shownDetail.id == activeDetailId) {
                            displayedFavoriteCount
                        } else {
                            shownDetail.favoriteCount.coerceAtLeast(0)
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Fixed(previewCols),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 4.dp,
                                bottom = navBarInset + if (isRandomSession) 148.dp else 84.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (errorMessage != null && !uiState.servingStaleOnRateLimit) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "detail_net_err", contentType = "banner") {
                                    FluentInlineNetworkBanner(
                                        visible = true,
                                        message = errorMessage,
                                        onRetry = {
                                            viewModel.loadGallery(uiState.activeId, uiState.activeLocalPath)
                                        },
                                        onDismiss = { viewModel.dismissError() }
                                    )
                                }
                            }
                            if (uiState.deadUpstream404 && !uiState.servingStaleOnRateLimit) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "detail_dead_404_banner", contentType = "banner") {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = fluent.surfaceElevated,
                                        border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.65f))
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_check_circle),
                                                contentDescription = null,
                                                tint = fluent.warning,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "Removed from nhentai (404) · Showing your preserved local/cached copy.",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = fluent.textPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                            val totalPagesForCta = shownDetail.pageCount
                                .coerceAtLeast(shownDetail.pages.size)
                                .coerceAtLeast(1)
                            val isCompletedAtEnd = resumePage > 0 && resumePage >= totalPagesForCta

                            item(span = { GridItemSpan(maxLineSpan) }, key = "hero_card", contentType = "hero") {
                                val canFindOtherVersions = remember(
                                    shownDetail.id,
                                    shownDetail.titleJapanese,
                                    shownDetail.titlePretty,
                                    shownDetail.titleEnglish,
                                    shownDetail.tags
                                ) {
                                    shownDetail.tags.forType(TagType.ARTIST).isNotEmpty() ||
                                        shownDetail.tags.forType(TagType.GROUP).isNotEmpty() ||
                                        shownDetail.titleJapanese.isNotBlank() ||
                                        shownDetail.titlePretty.isNotBlank() ||
                                        shownDetail.titleEnglish.isNotBlank()
                                }
                                HeroDetailCard(
                                    detail = shownDetail,
                                    displayTitle = displayTitle,
                                    creator = creator,
                                    displayedFavoriteCount = shownFavoriteCount,
                                    enableSharedCover = allowSharedCover && !isRandomSession && heroCoverVisible,
                                    onCoverBoundsChanged = { rect -> heroCoverBoundsInRoot = rect },
                                    onCoverClick = {
                                        val startPage = if (isCompletedAtEnd) 1 else resumePage.coerceAtLeast(1)
                                        openReaderSafely(shownDetail.id, startPage, shownDetail.localFolderPath, false)
                                    },
                                    onSearchCreator = {
                                        val primaryCreatorTag = shownDetail.tags.forType(TagType.ARTIST).firstOrNull()
                                            ?: shownDetail.tags.forType(TagType.GROUP).firstOrNull()
                                        if (primaryCreatorTag != null) {
                                            onOpenTagSearch(primaryCreatorTag.toQueryTag(), primaryCreatorTag.name)
                                        } else if (creator.isNotBlank() && !creator.equals("Jane Doe", ignoreCase = true)) {
                                            onOpenTagSearch("artist:\"$creator\"", creator)
                                        }
                                    },
                                    onCopyTitle = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Gallery Title",
                                            rawValue = displayTitle,
                                            stripCountSuffix = false
                                        )
                                    },
                                    onCopyCreator = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            context = context,
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            label = "Creator",
                                            rawValue = creator,
                                            stripCountSuffix = false,
                                            rejectPlaceholderCreator = true
                                        )
                                    },
                                    onCopyId = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        if (cm != null) {
                                            try {
                                                cm.setPrimaryClip(ClipData.newPlainText("Gallery ID", shownDetail.id.toString()))
                                                container.statusFeedback.show("Copied #${shownDetail.id}")
                                            } catch (_: SecurityException) {
                                                container.statusFeedback.show("Clipboard access denied by system")
                                            } catch (_: RuntimeException) {
                                                container.statusFeedback.show("Unable to copy #${shownDetail.id}")
                                            }
                                        }
                                    },
                                    hasNote = hasNote,
                                    onOpenNotesSheet = { activeAnnotationSheetSection = AnnotationSheetSection.NOTE },
                                    onFindOtherVersions = if (canFindOtherVersions) {
                                        { showOtherVersionsSheet = true }
                                    } else null
                                )
                            }

                            item(span = { GridItemSpan(maxLineSpan) }, key = "read_cta_row", contentType = "read_cta") {
                                StartReadingPrimaryCta(
                                    resumePage = resumePage,
                                    totalPages = totalPagesForCta,
                                    onPrimaryRead = {
                                        if (isCompletedAtEnd) {
                                            openReaderSafely(
                                                shownDetail.id,
                                                1,
                                                shownDetail.localFolderPath,
                                                protectedJump = false
                                            )
                                        } else if (resumePage > 1) {
                                            openReaderSafely(
                                                shownDetail.id,
                                                resumePage,
                                                shownDetail.localFolderPath,
                                                protectedJump = false
                                            )
                                        } else {
                                            openReaderSafely(
                                                shownDetail.id,
                                                1,
                                                shownDetail.localFolderPath,
                                                protectedJump = false
                                            )
                                        }
                                    },
                                    onStartFromFirstPage = {
                                        openReaderSafely(
                                            shownDetail.id,
                                            1,
                                            shownDetail.localFolderPath,
                                            protectedJump = resumePage > 1 && !isCompletedAtEnd
                                        )
                                    }
                                )
                            }

                            item(span = { GridItemSpan(maxLineSpan) }, key = "action_tiles", contentType = "actions") {
                                ActionTilesRow(
                                    container = container,
                                    detail = shownDetail,
                                    isFavorite = isFavorite,
                                    displayedFavoriteCount = shownFavoriteCount,
                                    bookmarkCount = bookmarkCount,
                                    currentStatus = currentStatus,
                                    hasPendingDbDownload = uiState.hasPendingDbDownload,
                                    onDiskPageCount = uiState.onDiskPageCount,
                                    relatedCount = expandedRelatedCount,
                                    commentCount = commentCount,
                                    onToggleFavorite = { toggleFavorite() },
                                    onOpenBookmarks = { activeAnnotationSheetSection = AnnotationSheetSection.BOOKMARKS },
                                    onOpenStatus = { showStatusSheet = true },
                                    onMarkDownloadPending = {
                                        launchHeroCoverArc(shownDetail, FlyingArcTargetKind.DOWNLOAD_ADD)
                                        viewModel.markDownloadPending()
                                    },
                                    onDownloadLongClick = { showRangeSheet = true },
                                    onVerifyAndRepair = {
                                        viewModel.verifyAndRepairCurrentGallery { msg ->
                                            partialRepairNonce++
                                            container.statusFeedback.show(msg, 2600L)
                                        }
                                    },
                                    onExportFormat = { fmt ->
                                        startGalleryExport(shownDetail, fmt)
                                    },
                                    onRelated = {
                                        if (shownDetail.id > 0) {
                                            onOpenRelated(shownDetail.id, displayTitle)
                                        } else {
                                            container.statusFeedback.show("External archive has no online gallery ID")
                                        }
                                    },
                                    onComments = {
                                        onOpenComments(shownDetail.id, displayTitle)
                                    },
                                    onShare = {
                                        val url = "${UrlUtils.baseUrl()}g/${shownDetail.id}/"
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, displayTitle)
                                            putExtra(Intent.EXTRA_TEXT, "$displayTitle\n$url")
                                        }
                                        try {
                                            context.startActivity(Intent.createChooser(send, "Share gallery"))
                                        } catch (_: ActivityNotFoundException) {
                                            container.statusFeedback.show("No app available to share")
                                        }
                                    }
                                )
                            }

                            val activePartialDiag = partialDownloadDiagnostic
                            if (activePartialDiag != null && activePartialDiag.missingOrCorruptPages.isNotEmpty()) {
                                item(
                                    span = { GridItemSpan(maxLineSpan) },
                                    key = "partial_download_repair_card",
                                    contentType = "partial_repair"
                                ) {
                                    PartialDownloadRepairCard(
                                        diagnostic = activePartialDiag,
                                        onDownloadMissing = {
                                            viewModel.verifyAndRepairCurrentGallery { msg ->
                                                partialRepairNonce++
                                                viewModel.markDownloadPending()
                                                container.statusFeedback.show(msg, 2600L)
                                            }
                                        }
                                    )
                                }
                            }

                            if (activeAnnotation != null && !activeAnnotation.isEmpty) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "personal_annotation_card", contentType = "annotation") {
                                    PersonalAnnotationSummaryCard(
                                        annotation = activeAnnotation,
                                        onEdit = {
                                            activeAnnotationSheetSection = if (
                                                activeAnnotation.note.isNotBlank() && activeAnnotation.bookmarks.isEmpty()
                                            ) {
                                                AnnotationSheetSection.NOTE
                                            } else {
                                                AnnotationSheetSection.BOOKMARKS
                                            }
                                        },
                                        onJumpToBookmark = { bmPage ->
                                            openReaderSafely(shownDetail.id, bmPage, shownDetail.localFolderPath, protectedJump = false)
                                        }
                                    )
                                }
                            }

                            if (!shownDetail.tags.isEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "tags_card", contentType = "tags") {
                                    GalleryTagsSection(
                                        detail = shownDetail,
                                        onTagClick = { tag ->
                                            val q = tag.toQueryTag()
                                            onOpenTagSearch(q, tag.name)
                                        },
                                        onExcludeTag = { tag ->
                                            val rawTag = tag.toQueryTag().removePrefix("-")
                                            onOpenTagSearch("-$rawTag", "- ${tag.name}")
                                        },
                                        onSearchTagOffline = { tag ->
                                            if (onSearchOfflineQuery != null) {
                                                onSearchOfflineQuery(tag.name)
                                            } else {
                                                onOpenOfflineLibrary?.invoke()
                                            }
                                        },
                                        onCopyTag = { tag ->
                                            ClipboardFeedbackHelper.copyWithFeedback(
                                                context = context,
                                                haptic = haptic,
                                                statusFeedback = container.statusFeedback,
                                                label = "Tag",
                                                rawValue = tag.name,
                                                stripCountSuffix = false
                                            )
                                        }
                                    )
                                }
                            }

                            item(span = { GridItemSpan(maxLineSpan) }, key = "preview_header", contentType = "preview_header") {
                                val stackPreviewHeader = LocalDensity.current.fontScale >= 1.25f
                                if (stackPreviewHeader) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "Pages (${shownDetail.pages.size})",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = fluent.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            PreloadReadyBadge(
                                                container = container,
                                                galleryId = shownDetail.id,
                                                isLocal = shownDetail.isLocal,
                                                totalPagesFallback = shownDetail.pages.size
                                            )
                                        }
                                        FluentSegmentedTabPill(
                                            segments = previewColSegments,
                                            selectedIndex = PreviewColChoices.indexOf(previewCols).coerceAtLeast(0),
                                            onSelectIndex = { idx ->
                                                PreviewColChoices.getOrNull(idx)?.let { cols ->
                                                    container.settingsStore.setDetailPreviewColumns(cols)
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            scrollable = false,
                                            compact = true
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 6.dp)
                                        ) {
                                            Text(
                                                text = "Pages (${shownDetail.pages.size})",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = fluent.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            PreloadReadyBadge(
                                                container = container,
                                                galleryId = shownDetail.id,
                                                isLocal = shownDetail.isLocal,
                                                totalPagesFallback = shownDetail.pages.size
                                            )
                                        }
                                        FluentSegmentedTabPill(
                                            segments = previewColSegments,
                                            selectedIndex = PreviewColChoices.indexOf(previewCols).coerceAtLeast(0),
                                            onSelectIndex = { idx ->
                                                PreviewColChoices.getOrNull(idx)?.let { cols ->
                                                    container.settingsStore.setDetailPreviewColumns(cols)
                                                }
                                            },
                                            modifier = Modifier.width(140.dp),
                                            scrollable = false,
                                            compact = true
                                        )
                                    }
                                }
                            }

                            items(distinctPages, key = { "page_${it.index}" }, contentType = { "page_thumb" }) { pageItem ->
                                val targetPageOneBased = pageItem.index + 1
                                PagePreviewThumb(
                                    galleryId = shownDetail.id,
                                    page = pageItem,
                                    onClick = {
                                        if (ResumeProgressPolicy.shouldPromptBeforeOpeningPage(resumePage, targetPageOneBased)) {
                                            pendingJumpPage = targetPageOneBased
                                        } else {
                                            val isPreviewJump = resumePage > 1 && targetPageOneBased != resumePage
                                            openReaderSafely(
                                                shownDetail.id,
                                                targetPageOneBased,
                                                shownDetail.localFolderPath,
                                                isPreviewJump
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .then(lucianAnimateGridItem())
                                        .graphicsLayer {
                                            alpha = previewGridAlpha.value.coerceIn(0f, 1f)
                                        }
                                )
                            }

                            if (seriesItems.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "offline_series_section", contentType = "offline_series") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            val currentPartNum = remember(
                                                shownDetail.id,
                                                shownDetail.titleJapanese,
                                                shownDetail.titlePretty,
                                                shownDetail.titleEnglish
                                            ) {
                                                com.kana.meta.core.policy.SeriesStemPolicy.extractBestPartNumber(
                                                    titleJapanese = shownDetail.titleJapanese,
                                                    titlePretty = shownDetail.titlePretty,
                                                    titleEnglish = shownDetail.titleEnglish
                                                )
                                            }
                                            Text(
                                                text = if (currentPartNum != null) {
                                                    "Series (Parts · ${seriesItems.size} · Current: Part $currentPartNum)"
                                                } else {
                                                    "Series (Parts · ${seriesItems.size})"
                                                },
                                                style = MaterialTheme.typography.titleMedium,
                                                color = fluent.textPrimary,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (shownDetail.id > 0) {
                                                TextButton(onClick = { onOpenRelated(shownDetail.id, displayTitle) }) {
                                                    Text("See All")
                                                }
                                            }
                                        }
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            items(
                                                items = seriesItems,
                                                key = { "ser_${it.summary.localFolderPath?.takeIf { p -> p.isNotBlank() } ?: it.summary.id}" },
                                                contentType = { "related_card" }
                                            ) { entry ->
                                                val item = entry.summary
                                                val relCover = localCovers[item.id]?.takeIf { it.isNotBlank() }
                                                    ?: item.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                                val isSavedLocal = entry.isOffline || relCover != null
                                                val savedResume = if (item.id > 0) {
                                                    resumeById[item.id] ?: 0
                                                } else {
                                                    archiveResumeByPath[item.localFolderPath.orEmpty()] ?: 0
                                                }
                                                FluentGalleryCard(
                                                    gallery = item,
                                                    enableSharedCover = false,
                                                    showTitles = true,
                                                    isAvoided = entry.isAvoided && !settings.removeAvoidedGalleries,
                                                    isDownloaded = isSavedLocal,
                                                    localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                    resumePage = savedResume,
                                                    relationBadge = entry.relationBadge ?: "Series",
                                                    isHiddenForPeek = detailBackdropState.isPeekingCard(item.id, item.localFolderPath) ||
                                                contextMenuTarget?.matchesCard(item.id, item.localFolderPath) == true,
                                                    onResumeClick = {
                                                        val lp = item.localFolderPath
                                                            ?: (if (item.id > 0) container.localLibraryIndex.getRecord(item.id)?.directory?.absolutePath else null)
                                                        openReaderSafely(
                                                            item.id.coerceAtLeast(0),
                                                            savedResume.coerceAtLeast(1),
                                                            lp,
                                                            protectedJump = false
                                                        )
                                                    },
                                                    onLongClickWithBounds = { bounds ->
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        val lp = item.localFolderPath
                                                            ?: (if (item.id > 0) container.localLibraryIndex.getRecord(item.id)?.directory?.absolutePath else null)
                                                        contextMenuTarget = GalleryContextMenuTarget(
                                                            gallery = item,
                                                            anchorBoundsInRoot = bounds,
                                                            localPath = lp,
                                                            isDownloaded = isSavedLocal,
                                                            localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                            isFavorite = item.id > 0 && item.id in favIdsSnapshot,
                                                            resumePage = savedResume,
                                                            showTitles = true,
                                                            relationBadge = entry.relationBadge ?: "Series",
                                                            isAvoided = entry.isAvoided && !settings.removeAvoidedGalleries
                                                        )
                                                    },
                                                    onClick = { onOpenGallery(item) },
                                                    modifier = Modifier.width(148.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (blendedRelatedItems.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "related_section", contentType = "related_carousel") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "Related & Similar",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = fluent.textPrimary
                                            )
                                            if (shownDetail.id > 0) {
                                                TextButton(onClick = { onOpenRelated(shownDetail.id, displayTitle) }) {
                                                    Text("See All")
                                                }
                                            }
                                        }
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            items(
                                                items = blendedRelatedItems,
                                                key = { entry ->
                                                    if (entry.isOffline) {
                                                        "bl_off_${entry.summary.localFolderPath?.takeIf { it.isNotBlank() } ?: entry.summary.id}"
                                                    } else {
                                                        "bl_on_${entry.summary.id}"
                                                    }
                                                },
                                                contentType = { "related_card" }
                                            ) { entry ->
                                                val rel = entry.summary
                                                val relCover = localCovers[rel.id]?.takeIf { it.isNotBlank() }
                                                    ?: rel.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                                val isSavedLocal = entry.isOffline || relCover != null
                                                val savedResume = if (rel.id > 0) {
                                                    resumeById[rel.id] ?: 0
                                                } else {
                                                    archiveResumeByPath[rel.localFolderPath.orEmpty()] ?: 0
                                                }
                                                FluentGalleryCard(
                                                    gallery = rel,
                                                    enableSharedCover = false,
                                                    showTitles = true,
                                                    isAvoided = entry.isAvoided && !settings.removeAvoidedGalleries,
                                                    isDownloaded = isSavedLocal,
                                                    localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                    resumePage = savedResume,
                                                    relationBadge = entry.relationBadge,
                                                    isHiddenForPeek = detailBackdropState.isPeekingCard(rel.id, rel.localFolderPath) ||
                                                    contextMenuTarget?.matchesCard(rel.id, rel.localFolderPath) == true,
                                                    onResumeClick = {
                                                        val lp = rel.localFolderPath
                                                            ?: (if (rel.id > 0) container.localLibraryIndex.getRecord(rel.id)?.directory?.absolutePath else null)
                                                        openReaderSafely(
                                                            rel.id.coerceAtLeast(0),
                                                            savedResume.coerceAtLeast(1),
                                                            lp,
                                                            protectedJump = false
                                                        )
                                                    },
                                                    onLongClickWithBounds = { bounds ->
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        val lp = rel.localFolderPath
                                                            ?: (if (rel.id > 0) container.localLibraryIndex.getRecord(rel.id)?.directory?.absolutePath else null)
                                                        contextMenuTarget = GalleryContextMenuTarget(
                                                            gallery = rel,
                                                            anchorBoundsInRoot = bounds,
                                                            localPath = lp,
                                                            isDownloaded = isSavedLocal,
                                                            localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                            isFavorite = rel.id > 0 && rel.id in favIdsSnapshot,
                                                            resumePage = savedResume,
                                                            showTitles = true,
                                                            relationBadge = entry.relationBadge,
                                                            isAvoided = entry.isAvoided && !settings.removeAvoidedGalleries
                                                        )
                                                    },
                                                    onClick = { onOpenGallery(rel) },
                                                    modifier = Modifier.width(148.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isRandomSession) {
                        AnimatedContent(
                            targetState = currentDetail,
                            contentKey = { it.id },
                            transitionSpec = {
                                if (reduceMotion) {
                                    fadeIn(tween(110, easing = LucianMotionTokens.Ease)) togetherWith
                                        fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                                } else {
                                    (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                                        slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 8 }) togetherWith
                                        (fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                            slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 8 })
                                }
                            },
                            label = "galleryDetailSwap",
                            modifier = Modifier.weight(1f)
                        ) { shownDetail ->
                            renderDetailGrid(shownDetail)
                        }
                    } else {
                        Box(modifier = Modifier.weight(1f)) {
                            renderDetailGrid(currentDetail)
                        }
                    }
                }
            }
            }
            GalleryContextMenuOverlay(
                target = contextMenuTarget,
                backdropState = detailBackdropState,
                container = container,
                onDismiss = { contextMenuTarget = null },
                onReadNow = { gId, page, lp ->
                    openReaderSafely(gId, page, lp, protectedJump = false)
                },
                onOpenDetail = { g -> onOpenGallery(g) },
                onFindSimilar = onOpenRelated,
                onSearchArtist = { q, name -> onOpenTagSearch(q, name) },
                onFavoriteChanged = { gId, nowFav ->
                    favIdsSnapshot = if (nowFav) favIdsSnapshot + gId else favIdsSnapshot - gId
                },
                bottomSafeInset = navBarInset
            )
            }
        }

        val detailBackToTopVisible = detailScrollTracker.isScrolledDown &&
            !shuffling &&
            !detailBackdropState.isOverlayMounted &&
            contextMenuTarget == null &&
            !isDetailSessionLocked
        val detailBackToTopBottomDp = if (isRandomSession && shuffleFabVisible && !shuffling) 86.dp else 20.dp
        val detailBackToTopEndDp = if (isRandomSession) 21.dp else 16.dp
        LucianBackToTopButton(
            visible = detailBackToTopVisible,
            progressProvider = { detailScrollTracker.scrollProgress },
            onClick = {
                detailScrollCommand = detailScrollTracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
            },
            isScrollingProvider = { detailScrollTracker.isScrollInProgress },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = detailBackToTopEndDp, bottom = detailBackToTopBottomDp)
        )

        if (isRandomSession) {
            FloatingMonetActionButton(
                visible = shuffleFabVisible && !shuffling && !detailBackdropState.isOverlayMounted && contextMenuTarget == null,
                iconRes = R.drawable.ic_shuffle,
                contentDescription = "Next random gallery",
                onClick = { shuffleNextGallery() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 20.dp)
            )
        }

        LucianArcFeedbackOverlay(
            controller = flyingArcController,
            bottomClearanceDp = navBarInset + 24.dp,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(12f)
        )
    }
    }

    if (showRangeSheet && currentDetail != null) {
        RangeDownloadSheet(
            totalPages = currentDetail.pageCount,
            onDismiss = { showRangeSheet = false },
            onConfirmRange = { start, end ->
                launchHeroCoverArc(currentDetail, FlyingArcTargetKind.DOWNLOAD_ADD)
                container.downloadRepository.enqueue(currentDetail, start, end)
                viewModel.markDownloadPending()
                container.statusFeedback.show("Range download started")
            },
            onVerifyAndRepair = if (uiState.onDiskPageCount > 0 || currentDetail.isLocal) {
                {
                    viewModel.verifyAndRepairCurrentGallery { msg ->
                        container.statusFeedback.show(msg, 2600L)
                    }
                }
            } else null
        )
    }

    if (showStatusSheet && currentDetail != null) {
        ReadingStatusSheet(
            statuses = allStatuses,
            currentStatusName = currentStatus?.name,
            onDismiss = { showStatusSheet = false },
            onSelectStatus = { picked ->
                viewModel.updateStatus(picked)
            },
            onCreateStatus = { name, colorArgb ->
                viewModel.createStatus(name, colorArgb)
            }
        )
    }

    val annotationSheetSection = activeAnnotationSheetSection
    if (annotationSheetSection != null && currentDetail != null) {
        val currentKey = GalleryNotesAndBookmarksStore.canonicalKey(currentDetail.id, currentDetail.localFolderPath)
        val currentAnn = currentKey?.let { annotationsByKey[it] }
        GalleryNotesAndBookmarksSheet(
            annotation = currentAnn,
            totalPages = currentDetail.pageCount.coerceAtLeast(currentDetail.pages.size).coerceAtLeast(1),
            defaultPageOneBased = resumePage.coerceAtLeast(1),
            onDismiss = { activeAnnotationSheetSection = null },
            onSaveNote = { memo ->
                container.galleryNotesStore.updateNote(currentDetail.id, currentDetail.localFolderPath, memo)
                container.statusFeedback.show(if (memo.isBlank()) "Cleared memo" else "Saved gallery memo")
            },
            onUpsertBookmark = { pg, label ->
                container.galleryNotesStore.upsertBookmark(currentDetail.id, currentDetail.localFolderPath, pg, label)
                container.statusFeedback.show("Saved bookmark at Page $pg")
            },
            onDeleteBookmark = { pg ->
                container.galleryNotesStore.removeBookmark(currentDetail.id, currentDetail.localFolderPath, pg)
                container.statusFeedback.show("Removed Page $pg bookmark")
            },
            onJumpToBookmark = { pg ->
                openReaderSafely(currentDetail.id, pg, currentDetail.localFolderPath, protectedJump = false)
            },
            initialSection = annotationSheetSection
        )
    }

    val jumpTarget = pendingJumpPage
    if (jumpTarget != null && currentDetail != null) {
        ResumeOrJumpSheet(
            savedResumePage = resumePage,
            tappedPage = jumpTarget,
            totalPages = currentDetail.pageCount.coerceAtLeast(currentDetail.pages.size),
            onDismiss = { pendingJumpPage = null },
            onContinueSaved = {
                openReaderSafely(currentDetail.id, resumePage, currentDetail.localFolderPath, false)
            },
            onOpenTappedProtected = {
                openReaderSafely(currentDetail.id, jumpTarget, currentDetail.localFolderPath, true)
            }
        )
    }

    if (showOtherVersionsSheet && currentDetail != null) {
        OtherVersionsSheet(
            anchor = currentDetail,
            titleType = settings.titleType,
            repository = container.otherVersionsRepository,
            onDismiss = { showOtherVersionsSheet = false },
            onOpenGallery = { target -> onOpenGallery(target) },
            onFallbackSearch = { query, label -> onOpenTagSearch(query, label) }
        )
    }

    if (showRandomHistorySheet) {
        val randomHistory by container.randomHistoryStore.items.collectAsState()
        RandomHistorySheet(
            items = randomHistory,
            activeGalleryId = activeId,
            onDismiss = { showRandomHistorySheet = false },
            onSelectItem = { item ->
                viewModel.loadGallery(item.id, localPath = null)
            },
            onRemoveItem = { item ->
                container.randomHistoryStore.remove(item.id)
                container.statusFeedback.show("Removed from random history")
            },
            onClearHistory = {
                container.randomHistoryStore.clearAll()
            }
        )
    }

    val exportSession = activeExportSession
    if (exportSession != null) {
        LucianFileExportModal(
            exportWorkIds = exportSession.workIds,
            formatLabel = exportSession.format.displayLabel,
            titleSummary = exportSession.titleSummary,
            onDismiss = { activeExportSession = null },
            onRetry = {
                val existingItem = exportSession.cachedItem
                    ?: container.localLibraryIndex.items.value.firstOrNull { it.folderPath == exportSession.folderPath }
                if (existingItem != null) {
                    val retryId = container.downloadRepository.enqueueExport(existingItem, exportSession.format)
                    if (retryId != null) {
                        activeExportSession = exportSession.copy(
                            workIds = listOf(retryId),
                            cachedItem = existingItem
                        )
                    } else {
                        container.statusFeedback.show(
                            "Failed to retry ${exportSession.format.code.uppercase(Locale.ROOT)} export"
                        )
                    }
                } else {
                    scope.launch {
                        val parsed = withContext(Dispatchers.IO) {
                            container.localScanner.parseLocalFolder(File(exportSession.folderPath), settings.titleType)
                        }
                        if (parsed != null) {
                            val retryId = container.downloadRepository.enqueueExport(parsed, exportSession.format)
                            if (retryId != null) {
                                activeExportSession = exportSession.copy(
                                    workIds = listOf(retryId),
                                    cachedItem = parsed
                                )
                            } else {
                                container.statusFeedback.show(
                                    "Failed to retry ${exportSession.format.code.uppercase(Locale.ROOT)} export"
                                )
                            }
                        } else {
                            container.statusFeedback.show("Unable to read local gallery files")
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun RandomHistoryBadgeButton(
    container: MetaContainer,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val randomHistory by container.randomHistoryStore.items.collectAsState()
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = "Random roll history",
                tint = fluent.accent,
                modifier = Modifier.size(18.dp)
            )
            if (randomHistory.isNotEmpty()) {
                Text(
                    text = randomHistory.size.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textSecondary
                )
            }
        }
    }
}

@Composable
private fun PreloadReadyBadge(
    container: MetaContainer,
    galleryId: Int,
    isLocal: Boolean,
    totalPagesFallback: Int = 0
) {
    val fluent = LocalFluentColors.current
    val preloadStatus by container.chapterPreloadManager.status.collectAsState()
    val matchesGallery = preloadStatus.galleryId == galleryId && preloadStatus.totalPages > 0
    val isAllOffline = (matchesGallery && preloadStatus.allOffline) || (isLocal && totalPagesFallback > 0)
    if (isAllOffline) {
        val total = if (matchesGallery) preloadStatus.totalPages else totalPagesFallback
        Surface(
            shape = CircleShape,
            color = fluent.success.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, fluent.success.copy(alpha = 0.55f))
        ) {
            Text(
                text = "$total/$total offline",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum"
                ),
                color = fluent.success,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
        return
    }
    val showReadyBadge = matchesGallery &&
        (preloadStatus.cachedPagesCount > 0 || preloadStatus.isActive)
    if (!showReadyBadge) return
    val allReady = preloadStatus.cachedPagesCount >= preloadStatus.totalPages
    Surface(
        shape = CircleShape,
        color = if (allReady) fluent.accentContainer else fluent.surface,
        border = BorderStroke(
            1.dp,
            if (allReady) fluent.accent.copy(alpha = 0.45f) else fluent.border
        )
    ) {
        Text(
            text = "${preloadStatus.cachedPagesCount}/${preloadStatus.totalPages} cached",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum"
            ),
            color = if (allReady) fluent.accent else fluent.textSecondary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun HeroLoadingPreviewLayout(
    galleryId: Int,
    preview: GallerySummary?,
    modifier: Modifier = Modifier,
    localCoverPath: String? = null
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val coverRequest = remember(context, localCoverPath, preview?.thumbnailUrl) {
        val url = localCoverPath?.takeIf { it.isNotBlank() } ?: preview?.thumbnailUrl.orEmpty()
        if (url.isNotBlank()) CoverImageRequestFactory.build(context, url) else null
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FluentCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .metaSharedGalleryCover(galleryId, enabled = true)
                        .width(122.dp)
                        .aspectRatio(100f / 140f)
                        .clip(SharedGalleryCoverShape)
                        .background(fluent.sunken)
                        .border(1.dp, fluent.border, SharedGalleryCoverShape)
                ) {
                    if (coverRequest != null) {
                        AsyncImage(
                            model = coverRequest,
                            contentDescription = preview?.title ?: "Gallery #$galleryId",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(SharedGalleryCoverShape)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!preview?.title.isNullOrBlank()) {
                        Text(
                            text = preview!!.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .height(18.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(fluent.sunken)
                        )
                    }
                    val author = preview?.authorDisplay
                    if (!author.isNullOrBlank()) {
                        Text(
                            text = author,
                            style = MaterialTheme.typography.bodyMedium,
                            color = fluent.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(fluent.sunken)
                        )
                    }
                    Text(
                        text = "#$galleryId",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textSecondary
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            com.kana.meta.ui.components.FloatingBookLoader(label = "Loading gallery...")
        }
    }
}

@Composable
private fun StartReadingPrimaryCta(
    resumePage: Int,
    totalPages: Int,
    onPrimaryRead: () -> Unit,
    onStartFromFirstPage: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val largeFont = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.35f
    val clampedTotal = totalPages.coerceAtLeast(resumePage).coerceAtLeast(1)
    val isCompletedAtEnd = resumePage > 0 && resumePage >= clampedTotal
    val hasMidProgressResume = resumePage > 1 && !isCompletedAtEnd
    val ctaLabel = when {
        isCompletedAtEnd -> "Read Again"
        hasMidProgressResume -> "Continue Reading · Page $resumePage / $clampedTotal"
        else -> "Start Reading"
    }

    if (largeFont && hasMidProgressResume) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            EditorialScreentoneSurface(
                shape = StartReadingCtaShape,
                onClick = onPrimaryRead,
                elevation = 4.dp,
                pressedScale = 0.97f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = fluent.onAccent,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = ctaLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.onAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(StartReadingCtaShape)
                    .clickable(onClick = onStartFromFirstPage),
                shape = StartReadingCtaShape,
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Start from Page 1",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        EditorialScreentoneSurface(
            shape = StartReadingCtaShape,
            onClick = onPrimaryRead,
            elevation = 4.dp,
            pressedScale = 0.97f,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = fluent.onAccent,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = ctaLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (hasMidProgressResume) {
            Surface(
                modifier = Modifier
                    .height(50.dp)
                    .clip(StartReadingCtaShape)
                    .clickable(onClick = onStartFromFirstPage),
                shape = StartReadingCtaShape,
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Page 1",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun HeroDetailCard(
    detail: GalleryDetail,
    displayTitle: String,
    creator: String,
    displayedFavoriteCount: Int,
    enableSharedCover: Boolean,
    onCoverClick: () -> Unit,
    onSearchCreator: () -> Unit,
    onCopyTitle: () -> Unit,
    onCopyCreator: () -> Unit,
    onCopyId: () -> Unit,
    hasNote: Boolean = false,
    onOpenNotesSheet: () -> Unit = {},
    onFindOtherVersions: (() -> Unit)? = null,
    onCoverBoundsChanged: ((Rect) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val coverRequest = remember(context, detail.thumbnailUrl, detail.coverUrl) {
        CoverImageRequestFactory.build(context, detail.thumbnailUrl.ifBlank { detail.coverUrl })
    }

    FluentCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .metaSharedGalleryCover(detail.id, enabled = enableSharedCover)
                    .width(122.dp)
                    .aspectRatio(100f / 140f)
                    .then(
                        if (onCoverBoundsChanged != null) {
                            Modifier.onGloballyPositioned { coords ->
                                if (coords.isAttached) {
                                    val sz = coords.size.toSize()
                                    if (sz.width > 1f && sz.height > 1f) {
                                        onCoverBoundsChanged(Rect(coords.positionInRoot(), sz))
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
                    .clip(SharedGalleryCoverShape)
                    .background(fluent.sunken)
                    .border(1.dp, fluent.border, SharedGalleryCoverShape)
                    .clickable(onClick = onCoverClick)
            ) {
                AsyncImage(
                    model = coverRequest,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(SharedGalleryCoverShape)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    modifier = Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = onCopyTitle
                    )
                )
                Text(
                    text = creator,
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.combinedClickable(
                        onClick = onSearchCreator,
                        onLongClick = onCopyCreator
                    )
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VectorLanguageFlag(language = detail.language)
                    if (detail.id > 0) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onCopyId),
                            shape = RoundedCornerShape(8.dp),
                            color = fluent.sunken,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "#${detail.id}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fluent.textSecondary
                                )
                                Icon(
                                    painter = painterResource(R.drawable.ic_content_copy),
                                    contentDescription = "Copy ID",
                                    tint = fluent.textTertiary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
                Text(
                    text = buildString {
                        append("${detail.pageCount} pages")
                        if (displayedFavoriteCount > 0) append(" · ♥ $displayedFavoriteCount")
                        if (detail.uploadDateMillis > 0L) {
                            append(" · ${FormattingUtils.formatShortDate(detail.uploadDateMillis)}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textSecondary
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenNotesSheet),
                        shape = RoundedCornerShape(8.dp),
                        color = if (hasNote) fluent.accentContainer else fluent.sunken,
                        border = BorderStroke(1.dp, if (hasNote) fluent.accent else fluent.border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_mode_edit),
                                contentDescription = null,
                                tint = if (hasNote) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (hasNote) "Edit Note" else "+ Note",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasNote) fluent.accent else fluent.textPrimary
                            )
                        }
                    }

                    if (onFindOtherVersions != null) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onFindOtherVersions),
                            shape = RoundedCornerShape(8.dp),
                            color = fluent.sunken,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            Text(
                                text = "Other versions",
                                style = MaterialTheme.typography.labelSmall,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonalAnnotationSummaryCard(
    annotation: GalleryAnnotation,
    onEdit: () -> Unit,
    onJumpToBookmark: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    FluentCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Personal Note & Bookmarks",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )
            TextButton(onClick = onEdit) {
                Text("Edit")
            }
        }
        if (annotation.note.isNotBlank()) {
            Text(
                text = annotation.note,
                style = MaterialTheme.typography.bodyMedium,
                color = fluent.textSecondary
            )
        }
        if (annotation.bookmarks.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                annotation.bookmarks.forEach { bm ->
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { onJumpToBookmark(bm.pageOneBased) },
                        shape = RoundedCornerShape(9.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = if (bm.label.isNotBlank()) {
                                "P.${bm.pageOneBased} · ${bm.label} ▶"
                            } else {
                                "P.${bm.pageOneBased} ▶"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryEngagementRow(
    showFavorite: Boolean,
    isFavorite: Boolean,
    displayedFavoriteCount: Int,
    bookmarkCount: Int,
    onToggleFavorite: () -> Unit,
    onOpenBookmarks: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fontScale = LocalDensity.current.fontScale
    val largeFont = fontScale >= 1.35f
    val isBookmarked = bookmarkCount > 0
    val bookmarkDescription = if (isBookmarked) {
        "Saved page bookmarks ($bookmarkCount)"
    } else {
        "Manage page bookmarks"
    }

    if (!showFavorite) {
        LucianBookmarkRibbonButton(
            isBookmarked = isBookmarked,
            onClick = onOpenBookmarks,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            bookmarkCount = bookmarkCount,
            iconSize = 22.dp,
            idleLabel = "Bookmark",
            savedLabel = "Saved",
            contentDescription = bookmarkDescription
        )
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stackVertically = largeFont && maxWidth < 330.dp
        if (stackVertically) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LucianHeartBurstButton(
                    isFavorited = isFavorite,
                    onToggle = onToggleFavorite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    favoriteCount = displayedFavoriteCount,
                    iconSize = 22.dp
                )
                LucianBookmarkRibbonButton(
                    isBookmarked = isBookmarked,
                    onClick = onOpenBookmarks,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    bookmarkCount = bookmarkCount,
                    iconSize = 22.dp,
                    idleLabel = "Bookmark",
                    savedLabel = "Saved",
                    contentDescription = bookmarkDescription
                )
            }
        } else {
            val favWeight = if (largeFont) 0.40f else 1f
            val bookmarkWeight = if (largeFont) 0.60f else 1f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LucianHeartBurstButton(
                    isFavorited = isFavorite,
                    onToggle = onToggleFavorite,
                    modifier = Modifier
                        .weight(favWeight)
                        .heightIn(min = 44.dp),
                    favoriteCount = displayedFavoriteCount,
                    iconSize = 22.dp
                )
                LucianBookmarkRibbonButton(
                    isBookmarked = isBookmarked,
                    onClick = onOpenBookmarks,
                    modifier = Modifier
                        .weight(bookmarkWeight)
                        .heightIn(min = 44.dp),
                    bookmarkCount = bookmarkCount,
                    iconSize = 22.dp,
                    idleLabel = "Bookmark",
                    savedLabel = "Saved",
                    contentDescription = bookmarkDescription
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionTilesRow(
    container: MetaContainer,
    detail: GalleryDetail,
    isFavorite: Boolean,
    displayedFavoriteCount: Int,
    bookmarkCount: Int,
    currentStatus: ReadingStatus?,
    hasPendingDbDownload: Boolean,
    onDiskPageCount: Int,
    relatedCount: Int,
    commentCount: Int,
    onToggleFavorite: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenStatus: () -> Unit,
    onMarkDownloadPending: () -> Unit,
    onDownloadLongClick: () -> Unit,
    onVerifyAndRepair: () -> Unit,
    onExportFormat: (GalleryExportFormat) -> Unit,
    onRelated: () -> Unit,
    onComments: () -> Unit,
    onShare: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val fontScale = LocalDensity.current.fontScale
    val useTwoRowTiles = fontScale >= 1.3f
    val compactTileLabels = !useTwoRowTiles && fontScale >= 1.15f
    val tileHorizontalPad = if (useTwoRowTiles) 6.dp else 2.dp
    val tileLabelStyle = if (compactTileLabels) {
        MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
    } else {
        MaterialTheme.typography.labelSmall
    }
    val statusColor = currentStatus?.let { Color(it.colorArgb) }

    val statusTile: @Composable (Modifier) -> Unit = { tileModifier ->
        Surface(
            modifier = tileModifier
                .clip(ActionTileShape)
                .clickable(onClick = onOpenStatus),
            shape = ActionTileShape,
            color = statusColor?.copy(alpha = 0.16f) ?: fluent.surface,
            border = BorderStroke(1.dp, statusColor ?: fluent.border)
        ) {
            Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = tileHorizontalPad),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    if (statusColor != null) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                                .border(1.dp, fluent.borderStrong.copy(alpha = 0.45f), CircleShape)
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_meta_status_shelf),
                            contentDescription = "Set reading status",
                            tint = fluent.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = currentStatus?.name ?: "Status",
                    style = tileLabelStyle,
                    fontWeight = if (currentStatus != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    val downloadTile: @Composable (Modifier) -> Unit = { tileModifier ->
        DownloadActionTile(
            container = container,
            detail = detail,
            hasPendingDbDownload = hasPendingDbDownload,
            onDiskPageCount = onDiskPageCount,
            onMarkDownloadPending = onMarkDownloadPending,
            onDownloadLongClick = onDownloadLongClick,
            onVerifyAndRepair = onVerifyAndRepair,
            onExportFormat = onExportFormat,
            compactLabel = compactTileLabels,
            modifier = tileModifier
        )
    }

    val relatedTile: @Composable (Modifier) -> Unit = { tileModifier ->
        Surface(
            modifier = tileModifier
                .clip(ActionTileShape)
                .clickable(onClick = onRelated),
            shape = ActionTileShape,
            color = fluent.surface,
            border = BorderStroke(1.dp, fluent.border)
        ) {
            Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = tileHorizontalPad),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesomeMosaic,
                    contentDescription = "Related galleries",
                    tint = fluent.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (relatedCount > 5 && !useTwoRowTiles && !compactTileLabels) "Related ($relatedCount)" else "Related",
                    style = tileLabelStyle,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    val commentsTile: @Composable (Modifier) -> Unit = { tileModifier ->
        ActionTile(
            label = if (commentCount >= 0) "$commentCount" else "Comments",
            iconRes = R.drawable.ic_chat_bubble,
            accent = false,
            onClick = onComments,
            compactLabel = compactTileLabels,
            modifier = tileModifier
        )
    }

    val shareTile: @Composable (Modifier) -> Unit = { tileModifier ->
        ActionTile(
            label = "Share",
            iconRes = R.drawable.ic_share,
            accent = false,
            onClick = onShare,
            compactLabel = compactTileLabels,
            modifier = tileModifier
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GalleryEngagementRow(
            showFavorite = detail.id > 0,
            isFavorite = isFavorite,
            displayedFavoriteCount = displayedFavoriteCount,
            bookmarkCount = bookmarkCount,
            onToggleFavorite = onToggleFavorite,
            onOpenBookmarks = onOpenBookmarks,
            modifier = Modifier.zIndex(1f)
        )
        if (useTwoRowTiles) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    statusTile(Modifier.weight(1f))
                    downloadTile(Modifier.weight(1f))
                    relatedTile(Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    commentsTile(Modifier.weight(1f))
                    shareTile(Modifier.weight(1f))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                statusTile(Modifier.weight(1f))
                downloadTile(Modifier.weight(1f))
                relatedTile(Modifier.weight(1f))
                commentsTile(Modifier.weight(1f))
                shareTile(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadActionTile(
    container: MetaContainer,
    detail: GalleryDetail,
    hasPendingDbDownload: Boolean,
    onDiskPageCount: Int,
    onMarkDownloadPending: () -> Unit,
    onDownloadLongClick: () -> Unit,
    onVerifyAndRepair: () -> Unit,
    onExportFormat: (GalleryExportFormat) -> Unit,
    modifier: Modifier = Modifier,
    compactLabel: Boolean = false
) {
    val fluent = LocalFluentColors.current
    var showExportMenu by remember { mutableStateOf(false) }
    val activeDownloadFlow = remember(container, detail.id) {
        container.downloadRepository.downloads
            .map { it[detail.id] }
            .distinctUntilChanged()
    }
    val activeDownload by activeDownloadFlow.collectAsState(initial = container.downloadRepository.currentDownload(detail.id))
    val downloadState = remember(
        detail.isLocal,
        activeDownload,
        hasPendingDbDownload,
        onDiskPageCount,
        detail.pageCount
    ) {
        GalleryDownloadTileState.resolve(
            isLocalGallery = detail.isLocal,
            activeQueueStatus = activeDownload?.status,
            activeDownloadedPages = activeDownload?.downloadedPages ?: 0,
            activeTotalPages = activeDownload?.totalPages ?: 0,
            hasPendingDbDownload = hasPendingDbDownload,
            onDiskPageCount = onDiskPageCount,
            expectedPageCount = detail.pageCount
        )
    }
    Surface(
        modifier = modifier
            .clip(ActionTileShape)
            .combinedClickable(
                onClick = {
                    when (downloadState.phase) {
                        GalleryDownloadTileState.Phase.IDLE -> {
                            container.downloadRepository.enqueue(detail)
                            onMarkDownloadPending()
                            container.statusFeedback.show("Download started")
                        }
                        GalleryDownloadTileState.Phase.QUEUED,
                        GalleryDownloadTileState.Phase.DOWNLOADING,
                        GalleryDownloadTileState.Phase.PAUSED -> {
                            container.downloadRepository.togglePause(detail.id)
                        }
                        GalleryDownloadTileState.Phase.SAVED -> {
                            val localPath = detail.localFolderPath
                                ?: (if (detail.id > 0) container.localLibraryIndex.getRecord(detail.id)?.directory?.absolutePath else null)
                            if (!localPath.isNullOrBlank()) {
                                showExportMenu = true
                            } else {
                                container.statusFeedback.show("Gallery is saved offline")
                            }
                        }
                    }
                },
                onLongClick = onDownloadLongClick
            ),
        shape = ActionTileShape,
        color = if (downloadState.phase == GalleryDownloadTileState.Phase.SAVED) {
            fluent.success.copy(alpha = 0.14f)
        } else {
            fluent.surface
        },
        border = BorderStroke(
            1.dp,
            when (downloadState.phase) {
                GalleryDownloadTileState.Phase.SAVED -> fluent.success
                GalleryDownloadTileState.Phase.DOWNLOADING,
                GalleryDownloadTileState.Phase.QUEUED -> fluent.accent
                GalleryDownloadTileState.Phase.PAUSED -> fluent.warning
                GalleryDownloadTileState.Phase.IDLE -> fluent.border
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                when (downloadState.phase) {
                    GalleryDownloadTileState.Phase.IDLE -> {
                        Icon(
                            painter = painterResource(R.drawable.ic_meta_download),
                            contentDescription = "Download",
                            tint = fluent.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GalleryDownloadTileState.Phase.QUEUED -> {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = fluent.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GalleryDownloadTileState.Phase.DOWNLOADING -> {
                        CircularProgressIndicator(
                            progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                            strokeWidth = 2.2.dp,
                            color = fluent.accent,
                            trackColor = fluent.border,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GalleryDownloadTileState.Phase.PAUSED -> {
                        CircularProgressIndicator(
                            progress = { (downloadState.progressPercent / 100f).coerceIn(0f, 1f) },
                            strokeWidth = 2.2.dp,
                            color = fluent.warning,
                            trackColor = fluent.border,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    GalleryDownloadTileState.Phase.SAVED -> {
                        Icon(
                            painter = painterResource(R.drawable.ic_check_circle),
                            contentDescription = "Saved",
                            tint = fluent.success,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Text(
                text = when (downloadState.phase) {
                    GalleryDownloadTileState.Phase.IDLE -> {
                        if (downloadState.downloadedPages > 0 && downloadState.totalPages > 0) {
                            "${downloadState.downloadedPages}/${downloadState.totalPages}"
                        } else {
                            "Download"
                        }
                    }
                    GalleryDownloadTileState.Phase.QUEUED -> "Queued"
                    GalleryDownloadTileState.Phase.DOWNLOADING -> "${downloadState.progressPercent}%"
                    GalleryDownloadTileState.Phase.PAUSED -> "Paused"
                    GalleryDownloadTileState.Phase.SAVED -> "Saved"
                },
                style = if (compactLabel) {
                    MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
                } else {
                    MaterialTheme.typography.labelSmall
                },
                color = fluent.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            androidx.compose.material3.DropdownMenu(
                expanded = showExportMenu && !com.kana.meta.ui.theme.LocalSessionLocked.current,
                onDismissRequest = { showExportMenu = false }
            ) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("Verify & Repair Pages") },
                    onClick = {
                        showExportMenu = false
                        onVerifyAndRepair()
                    }
                )
                GalleryExportFormat.entries.forEach { fmt ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Export as ${fmt.displayLabel}") },
                        onClick = {
                            showExportMenu = false
                            onExportFormat(fmt)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PartialDownloadRepairCard(
    diagnostic: PartialDownloadDiagnostic,
    onDownloadMissing: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val missingCount = diagnostic.missingOrCorruptPages.size
    val summaryLine = remember(diagnostic.missingOrCorruptPages) {
        DownloadRepository.formatMissingPagesSummary(diagnostic.missingOrCorruptPages, maxListed = 8)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = fluent.warning.copy(alpha = 0.11f),
        border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val statusHeader = buildString {
                append("Partial offline download (${diagnostic.intactCount}/${diagnostic.expectedTotal} intact")
                if (diagnostic.corruptCount > 0) {
                    append(" · ${diagnostic.corruptCount} damaged")
                }
                append(")")
            }
            Text(
                text = statusHeader,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fluent.warning
            )
            if (summaryLine.isNotEmpty()) {
                Text(
                    text = summaryLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textPrimary
                )
            }
            Button(
                onClick = onDownloadMissing,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(11.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(
                    text = "Download Missing ($missingCount)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ActionTile(
    label: String,
    iconRes: Int,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compactLabel: Boolean = false
) {
    val fluent = LocalFluentColors.current
    val tileHorizontalPad = if (LocalDensity.current.fontScale >= 1.3f) 6.dp else 2.dp
    val tileLabelStyle = if (compactLabel) {
        MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp)
    } else {
        MaterialTheme.typography.labelSmall
    }
    Surface(
        modifier = modifier
            .clip(ActionTileShape)
            .clickable(onClick = onClick),
        shape = ActionTileShape,
        color = if (accent) fluent.accent else fluent.surface,
        border = BorderStroke(1.dp, if (accent) fluent.accent else fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = tileHorizontalPad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = if (accent) fluent.onAccent else fluent.textPrimary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                style = tileLabelStyle,
                color = if (accent) fluent.onAccent else fluent.textPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun GalleryTagsSection(
    detail: GalleryDetail,
    onTagClick: (Tag) -> Unit,
    onExcludeTag: (Tag) -> Unit,
    onSearchTagOffline: (Tag) -> Unit,
    onCopyTag: (Tag) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    var activeMenuTagId by remember { mutableIntStateOf(-1) }
    var expandedAllTags by remember(detail.id, detail.localFolderPath) { mutableStateOf(false) }

    val totalTagCount = remember(detail.tags) { detail.tags.allTags.size }
    val allContentTags = remember(detail.tags) { detail.tags.forType(TagType.TAG) }
    val rankedContentTags = remember(allContentTags) {
        if (allContentTags.size <= 12) {
            allContentTags
        } else {
            allContentTags.sortedByDescending { RelatedQueryPlanner.computeTagWeight(it) }
        }
    }
    val shouldCollapseTagWall = totalTagCount > 15 && rankedContentTags.size > 12
    val collapsedHiddenCount = (rankedContentTags.size - 12).coerceAtLeast(0)

    FluentCard(
        modifier = Modifier.animateContentSize(
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 260,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        )
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OrderedTagTypes.forEach { (type, heading) ->
                val rawList = detail.tags.forType(type)
                val list = if (type == TagType.TAG && shouldCollapseTagWall && !expandedAllTags) {
                    rankedContentTags.take(12)
                } else {
                    rawList
                }
                if (list.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (type == TagType.TAG && rawList.size > 1) "$heading (${rawList.size})" else heading,
                            style = MaterialTheme.typography.labelMedium,
                            color = fluent.textSecondary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            list.forEach { tag ->
                                val tone = GalleryTagClassifier.classify(tag)
                                val bg = when (tone) {
                                    GalleryTagClassifier.TagVisualTone.FORMAT -> fluent.accentContainer
                                    GalleryTagClassifier.TagVisualTone.WARNING -> fluent.warning.copy(alpha = 0.16f)
                                    GalleryTagClassifier.TagVisualTone.AVOIDED -> fluent.danger.copy(alpha = 0.16f)
                                    GalleryTagClassifier.TagVisualTone.NEUTRAL -> fluent.surfaceElevated
                                }
                                val border = when (tone) {
                                    GalleryTagClassifier.TagVisualTone.FORMAT -> fluent.accent.copy(alpha = 0.45f)
                                    GalleryTagClassifier.TagVisualTone.WARNING -> fluent.warning.copy(alpha = 0.5f)
                                    GalleryTagClassifier.TagVisualTone.AVOIDED -> fluent.danger.copy(alpha = 0.55f)
                                    GalleryTagClassifier.TagVisualTone.NEUTRAL -> fluent.border
                                }
                                val menuKey = if (tag.id != 0) tag.id else tag.name.hashCode()
                                Box {
                                    Surface(
                                        modifier = Modifier
                                            .clip(TagChipShape)
                                            .combinedClickable(
                                                onClick = { onTagClick(tag) },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                                    activeMenuTagId = menuKey
                                                }
                                            ),
                                        shape = TagChipShape,
                                        color = bg,
                                        border = BorderStroke(1.dp, border)
                                    ) {
                                        Text(
                                            text = if (tag.count > 0) "${tag.name} (${tag.count})" else tag.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = fluent.textPrimary,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                    androidx.compose.material3.DropdownMenu(
                                        expanded = activeMenuTagId == menuKey && !com.kana.meta.ui.theme.LocalSessionLocked.current,
                                        onDismissRequest = { activeMenuTagId = -1 }
                                    ) {
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Search \"${tag.name}\"") },
                                            onClick = {
                                                activeMenuTagId = -1
                                                onTagClick(tag)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Exclude (- ${tag.name})", color = fluent.danger) },
                                            onClick = {
                                                activeMenuTagId = -1
                                                onExcludeTag(tag)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Search in Offline Library") },
                                            onClick = {
                                                activeMenuTagId = -1
                                                onSearchTagOffline(tag)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Copy \"${tag.name}\"") },
                                            onClick = {
                                                activeMenuTagId = -1
                                                onCopyTag(tag)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (shouldCollapseTagWall) {
                Surface(
                    modifier = Modifier
                        .clip(TagChipShape)
                        .clickable { expandedAllTags = !expandedAllTags },
                    shape = TagChipShape,
                    color = fluent.accentContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                ) {
                    AnimatedContent(
                        targetState = expandedAllTags,
                        transitionSpec = {
                            fadeIn(
                                tween(
                                    durationMillis = if (reduceMotion) 110 else 180,
                                    easing = LucianMotionTokens.Ease
                                )
                            ) togetherWith fadeOut(
                                tween(
                                    durationMillis = if (reduceMotion) 90 else 140,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        },
                        label = "galleryTagsExpandToggleLabel"
                    ) { isExpanded ->
                        Text(
                            text = if (isExpanded) {
                                "Show fewer tags"
                            } else {
                                "Show all $totalTagCount tags (+$collapsedHiddenCount more)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PagePreviewThumb(
    galleryId: Int,
    page: Page,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    var retryNonce by remember(page.index, page.imageUrl, page.localPath) { mutableIntStateOf(0) }
    var hasError by remember(page.index, retryNonce) { mutableStateOf(false) }
    val rawUrl = remember(page.localPath, page.thumbUrl, page.imageUrl) {
        page.localPath ?: page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl
    }
    val ratio = remember(page.width, page.height) {
        if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(0.45f, 1.8f)
        } else {
            100f / 140f
        }
    }
    val thumbRequest = remember(context, galleryId, page.index, rawUrl, retryNonce) {
        val base = CoverImageRequestFactory.buildPreviewThumb(context, galleryId, page.index, rawUrl)
        if (retryNonce > 0 && base != null) {
            base.newBuilder().memoryCachePolicy(CachePolicy.WRITE_ONLY).build()
        } else {
            base
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(PageThumbShape)
            .background(fluent.sunken)
            .border(1.dp, fluent.border, PageThumbShape)
            .clickable(onClick = onClick)
    ) {
        val pageNumOneBased = page.index + 1
        AsyncImage(
            model = thumbRequest,
            contentDescription = "Page $pageNumOneBased",
            contentScale = ContentScale.Fit,
            onSuccess = { if (hasError) hasError = false },
            onError = { hasError = true },
            modifier = Modifier.fillMaxSize()
        )
        if (hasError) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(PageThumbShape)
                    .clickable { retryNonce++ },
                shape = PageThumbShape,
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.accent)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = "Retry page $pageNumOneBased",
                        tint = fluent.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelSmall,
                        color = fluent.textPrimary
                    )
                }
            }
        }
        Surface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp),
            shape = CircleShape,
            color = Color(0xB80E1117)
        ) {
            Text(
                text = "$pageNumOneBased",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
