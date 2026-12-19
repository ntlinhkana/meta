package com.kana.meta.ui.screens.gallery

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryDownloadTileState
import com.kana.meta.core.policy.GalleryTagClassifier
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.ResumeProgressPolicy
import com.kana.meta.core.policy.ScrollFabVisibilityController
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.TagFilterPolicy
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.data.prefs.GalleryAnnotation
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.sync.BlendedRelatedSnapshot
import com.kana.meta.data.sync.RelatedBlendedRepository
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_archive
import com.kana.meta.resources.ic_chat_bubble
import com.kana.meta.resources.ic_check_circle
import com.kana.meta.resources.ic_content_copy
import com.kana.meta.resources.ic_meta_download
import com.kana.meta.resources.ic_meta_status_shelf
import com.kana.meta.resources.ic_play
import com.kana.meta.resources.ic_refresh
import com.kana.meta.resources.ic_share
import com.kana.meta.resources.ic_shuffle
import com.kana.meta.resources.ic_star
import com.kana.meta.ui.components.AnnotationSheetSection
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.EditorialScreentoneSurface
import com.kana.meta.ui.components.FluentSegmentedTabPill
import com.kana.meta.ui.components.FluentTabSegment
import com.kana.meta.ui.components.LucianBookmarkRibbonButton
import com.kana.meta.ui.components.LucianHeartBurstButton
import com.kana.meta.ui.components.FloatingBookLoader
import com.kana.meta.ui.components.FloatingMonetActionButton
import com.kana.meta.ui.components.FluentCard
import com.kana.meta.ui.components.FluentDetailSkeleton
import com.kana.meta.ui.components.FluentEmptyKind
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentGalleryCard
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.components.GalleryContextMenuOverlay
import com.kana.meta.ui.components.GalleryContextMenuTarget
import com.kana.meta.ui.components.GalleryNotesAndBookmarksSheet
import com.kana.meta.ui.components.LocalGalleryToolsSheet
import com.kana.meta.ui.components.MetaIcons
import com.kana.meta.ui.components.OtherVersionsSheet
import com.kana.meta.ui.components.RandomHistorySheet
import com.kana.meta.ui.components.RangeDownloadSheet
import com.kana.meta.ui.components.ReadingStatusSheet
import com.kana.meta.ui.components.ResumeOrJumpSheet
import com.kana.meta.ui.components.SharedGalleryCoverShape
import com.kana.meta.ui.components.VectorLanguageFlag
import com.kana.meta.ui.components.animateTopChromeFade
import com.kana.meta.ui.components.chromeTapToDismissIfActive
import com.kana.meta.ui.components.metaSharedGalleryCover
import com.kana.meta.ui.components.recordAndSoftenContentBackdrop
import com.kana.meta.ui.components.rememberContentBackdropState
import com.kana.meta.ui.components.rememberMainShellNavBarInset
import com.kana.meta.ui.components.renderTopChromeAboveSharedCover
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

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
    onOpenSearchOffline: ((String) -> Unit)? = null,
    onSearchOnlineQuery: ((artistQuery: String, artistName: String) -> Unit)? = null,
    onHeroCoverVisibilityChanged: (Boolean) -> Unit = {},
    onSharedCoverInvalidated: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val viewModel: GalleryDetailViewModel = viewModel(
        key = "detail_${initialGalleryId}_${initialLocalPath.orEmpty()}_$randomMode"
    ) {
        GalleryDetailViewModel(container, initialGalleryId, initialLocalPath, randomMode)
    }
    val uiState by viewModel.uiState.collectAsState()
    val settings by container.settingsStore.state.collectAsState()
    val tagFilterRevision by container.tagFilterRevision.collectAsState()
    val favRevision by container.favoritesRevision.collectAsState()
    val randomHistory by container.randomHistoryStore.items.collectAsState()
    val offlineRecords by container.localLibraryIndex.records.collectAsState()
    val offlineItems by container.localLibraryIndex.items.collectAsState()
    val localCovers by container.localLibraryIndex.coverPathsById.collectAsState()
    val resumeById by container.resumePagesById.collectAsState()
    val annotationsByKey by container.notesAndBookmarksStore.annotationsByKey.collectAsState()
    val currentActiveId by rememberUpdatedState(uiState.activeId)
    val haptic = LocalHapticFeedback.current

    var showRangeSheet by remember { mutableStateOf(false) }
    var showStatusSheet by remember { mutableStateOf(false) }
    var activeAnnotationSheetSection by remember { mutableStateOf<AnnotationSheetSection?>(null) }
    var showRandomHistorySheet by remember { mutableStateOf(false) }
    var showLocalToolsSheet by remember { mutableStateOf(false) }
    var showOtherVersionsSheet by remember { mutableStateOf(false) }
    var pendingJumpPage by remember { mutableStateOf<Int?>(null) }
    var favIdsSet by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var resumeNonce by remember { mutableIntStateOf(0) }
    var contextMenuTarget by remember { mutableStateOf<GalleryContextMenuTarget?>(null) }
    val backdropState = rememberContentBackdropState()
    val dismissOverlay = { contextMenuTarget = null }
    var shuffleFabVisible by remember { mutableStateOf(true) }
    val navBarInset = rememberMainShellNavBarInset()

    LaunchedEffect(favRevision, resumeNonce) {
        favIdsSet = runSuspendCatching { container.database.getAllFavoriteIds().toSet() }.getOrDefault(emptySet())
    }
    var leavingForReader by remember { mutableStateOf(false) }
    var isLifecycleResumed by remember { mutableStateOf(true) }
    var blendedRelated by remember(initialGalleryId, initialLocalPath) {
        mutableStateOf(BlendedRelatedSnapshot(anchorId = initialGalleryId))
    }
    val attemptedIdleExpandKeys = remember { HashSet<String>() }

    val gridState = rememberLazyGridState()
    val heroCoverVisible by remember(gridState) {
        derivedStateOf { gridState.firstVisibleItemIndex == 0 }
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
        isLifecycleResumed = true
        leavingForReader = false
        resumeNonce++
        if (currentActiveId > 0) {
            container.chapterPreloadManager.onDetailMounted(currentActiveId)
        }
        viewModel.refreshBadgesOnResume()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        isLifecycleResumed = false
        contextMenuTarget = null
    }

    LaunchedEffect(uiState.activeId) {
        contextMenuTarget = null
    }

    DisposableEffect(Unit) {
        onDispose {
            container.chapterPreloadManager.onLeaveDetailWithoutReader(currentActiveId)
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
                shuffleFabVisible = controller.isVisible
            }
    }

    val currentDetail = uiState.detail
    val activeId = uiState.activeId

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
        blendedRelated = container.relatedBlendedRepository.computeBlended(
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
    }

    LaunchedEffect(
        currentDetail?.id,
        blendedRelated.hasExpandedOnline,
        blendedRelated.allBlendedItems.size,
        isLifecycleResumed,
        leavingForReader,
        settings.feedLanguage,
        tagFilterRevision
    ) {
        val anchor = currentDetail ?: return@LaunchedEffect
        val expandKey = "${anchor.id}|${settings.feedLanguage.name}|$tagFilterRevision"
        if (!isLifecycleResumed ||
            leavingForReader ||
            !RelatedBlendedRepository.shouldIdleExpandDetail(anchor, blendedRelated) ||
            expandKey in attemptedIdleExpandKeys
        ) {
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(RelatedBlendedRepository.DETAIL_IDLE_EXPAND_DELAY_MS)
        if (!isLifecycleResumed || leavingForReader || !attemptedIdleExpandKeys.add(expandKey)) {
            return@LaunchedEffect
        }
        val expanded = container.relatedBlendedRepository.maybeExpandDetailTierOne(
            anchor = anchor,
            currentSnapshot = blendedRelated,
            offlineLibrary = offlineItems,
            feedLanguage = settings.feedLanguage,
            titleType = settings.titleType,
            useAccountTags = settings.useAccountTags,
            removeAvoided = settings.removeAvoidedGalleries
        )
        if (expanded != null) {
            blendedRelated = expanded
        }
    }
    val isFavorite = uiState.isFavorite
    val resumePage = uiState.resumePage
    val commentCount = uiState.commentCount
    val currentStatus = uiState.currentStatus
    val allStatuses = uiState.allStatuses
    val related = uiState.related
    val loading = uiState.loading
    val errorMessage = uiState.errorMessage
    val shuffling = uiState.shuffling

    fun toggleFavorite() {
        viewModel.toggleFavorite { msg ->
            container.statusFeedback.show(msg)
        }
    }

    fun shuffleNextGallery() {
        onSharedCoverInvalidated()
        viewModel.shuffleNext(
            onScrolledTop = { scope.launch { gridState.scrollToItem(0) } },
            onToast = { msg -> container.statusFeedback.show(msg) }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .renderTopChromeAboveSharedCover(zIndex = 2f)
                    .background(fluent.canvas)
                    .chromeTapToDismissIfActive(
                        active = contextMenuTarget != null,
                        onDismiss = dismissOverlay
                    )
            ) {
                FluentTopBar(
                    title = if (currentDetail != null) "#${currentDetail.id}" else "Gallery",
                    onBack = onBack,
                    modifier = Modifier.animateTopChromeFade(),
                    actions = {
                        if (currentDetail != null && (currentDetail.isLocal || offlineRecords.containsKey(currentDetail.id))) {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_archive,
                                contentDescription = "Offline verify and export",
                                onClick = { showLocalToolsSheet = true }
                            )
                        }
                        if (isRandomSession) {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { showRandomHistorySheet = true },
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
                                        imageVector = MetaIcons.History,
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
                    }
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            enableSharedCover = true,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        FluentDetailSkeleton(modifier = Modifier.weight(1f))
                    }
                }
                errorMessage != null && currentDetail == null -> {
                    FluentEmptyState(
                        title = "Couldn't load gallery",
                        subtitle = errorMessage,
                        actionLabel = "Retry",
                        emptyKind = FluentEmptyKind.HOME_OFFLINE,
                        onAction = {
                            viewModel.loadGallery(uiState.activeId, uiState.activeLocalPath, uiState.forceOnline)
                        }
                    )
                }
                currentDetail != null -> {
                    val renderDetailGrid: @Composable (GalleryDetail) -> Unit = { shownDetail ->
                        val previewCols = settings.detailPreviewColumns.coerceIn(1, 4)
                        val creator = remember(shownDetail.tags) {
                            GalleryTagClassifier.resolveCreator(shownDetail.tags)
                        }
                        val displayTitle = remember(shownDetail, settings.titleType) {
                            shownDetail.displayTitle(settings.titleType)
                        }

                        LazyVerticalGrid(
                            columns = GridCells.Fixed(previewCols),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 4.dp,
                                bottom = navBarInset + if (isRandomSession) 92.dp else 24.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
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
                                    enableSharedCover = allowSharedCover && !isRandomSession && heroCoverVisible,
                                    onCoverClick = {
                                        val startPage = if (isCompletedAtEnd) 1 else resumePage.coerceAtLeast(1)
                                        openReaderSafely(shownDetail.id, startPage, shownDetail.localFolderPath, false)
                                    },
                                    onSearchCreator = {
                                        val primaryCreatorTag = shownDetail.tags.forType(TagType.ARTIST).firstOrNull()
                                            ?: shownDetail.tags.forType(TagType.GROUP).firstOrNull()
                                        if (primaryCreatorTag != null) {
                                            onOpenTagSearch(primaryCreatorTag.toQueryTag(), primaryCreatorTag.name)
                                        } else if (
                                            creator.isNotBlank() &&
                                            !creator.equals("Jane Doe", ignoreCase = true) &&
                                            !creator.equals("Unknown", ignoreCase = true)
                                        ) {
                                            onOpenTagSearch("artist:\"$creator\"", creator)
                                        }
                                    },
                                    onCopyTitle = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            rawValue = displayTitle,
                                            stripCountSuffix = false
                                        )
                                    },
                                    onCopyCreator = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            rawValue = creator,
                                            stripCountSuffix = false,
                                            rejectPlaceholderCreator = true
                                        )
                                    },
                                    onCopyId = {
                                        PlatformPhotosAndShare.copyToClipboard(shownDetail.id.toString())
                                        container.statusFeedback.show("Copied #${shownDetail.id}")
                                    },
                                    hasAnnotation = run {
                                        val k = GalleryNotesAndBookmarksStore.canonicalKey(shownDetail.id, shownDetail.localFolderPath)
                                        k != null && annotationsByKey[k]?.isEmpty == false
                                    },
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
                                        val targetPage = if (isCompletedAtEnd || resumePage <= 1) 1 else resumePage
                                        openReaderSafely(
                                            shownDetail.id,
                                            targetPage,
                                            shownDetail.localFolderPath,
                                            protectedJump = false
                                        )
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

                            item(span = { GridItemSpan(maxLineSpan) }, key = "engagement_row", contentType = "engagement") {
                                val engKey = GalleryNotesAndBookmarksStore.canonicalKey(shownDetail.id, shownDetail.localFolderPath)
                                val engBookmarks = engKey?.let { annotationsByKey[it]?.bookmarks }.orEmpty()
                                GalleryEngagementRow(
                                    showFavorite = shownDetail.id > 0,
                                    isFavorite = isFavorite,
                                    favoriteCount = shownDetail.favoriteCount,
                                    onToggleFavorite = { toggleFavorite() },
                                    bookmarkCount = engBookmarks.size,
                                    onOpenBookmarks = { activeAnnotationSheetSection = AnnotationSheetSection.BOOKMARKS }
                                )
                            }

                            item(span = { GridItemSpan(maxLineSpan) }, key = "action_tiles", contentType = "actions") {
                                ActionTilesRow(
                                    container = container,
                                    detail = shownDetail,
                                    currentStatus = currentStatus,
                                    hasPendingDbDownload = uiState.hasPendingDbDownload,
                                    onDiskPageCount = uiState.onDiskPageCount,
                                    relatedCount = maxOf(related.size, blendedRelated.allBlendedItems.size),
                                    commentCount = commentCount,
                                    onOpenStatus = { showStatusSheet = true },
                                    onMarkDownloadPending = { viewModel.markDownloadPending() },
                                    onDownloadLongClick = { showRangeSheet = true },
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
                                        PlatformPhotosAndShare.shareText("$displayTitle\n$url")
                                    }
                                )
                            }

                            val activeAnnotation = GalleryNotesAndBookmarksStore
                                .canonicalKey(shownDetail.id, shownDetail.localFolderPath)
                                ?.let { annotationsByKey[it] }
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
                                            scope.launch {
                                                val globalTags = if (settings.ignoreOtherTagsOnClick) {
                                                    emptyList()
                                                } else {
                                                    runCatching {
                                                        container.database.getFilteredTags(
                                                            includeAvoided = settings.removeAvoidedGalleries
                                                        )
                                                    }.getOrDefault(emptyList())
                                                }
                                                val q = TagFilterPolicy.buildClickedTagQuery(
                                                    clickedTag = tag,
                                                    ignoreOtherTags = settings.ignoreOtherTagsOnClick,
                                                    globalFilteredTags = globalTags,
                                                    feedLanguage = settings.feedLanguage
                                                )
                                                onOpenTagSearch(q, tag.name)
                                            }
                                        },
                                        onExcludeTag = { tag ->
                                            val rawTag = tag.toQueryTag().removePrefix("-")
                                            onOpenTagSearch("-$rawTag", "- ${tag.name}")
                                        },
                                        onSearchTagOffline = { tag ->
                                            onOpenSearchOffline?.invoke(tag.name)
                                        },
                                        onCopyTag = { tag ->
                                            ClipboardFeedbackHelper.copyWithFeedback(
                                                haptic = haptic,
                                                statusFeedback = container.statusFeedback,
                                                rawValue = tag.name,
                                                stripCountSuffix = false
                                            )
                                        }
                                    )
                                }
                            }

                            item(span = { GridItemSpan(maxLineSpan) }, key = "preview_header", contentType = "preview_header") {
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
                                            maxLines = 1
                                        )
                                        PreloadReadyBadge(
                                            container = container,
                                            galleryId = shownDetail.id,
                                            isLocal = shownDetail.isLocal,
                                            totalPagesFallback = shownDetail.pages.size
                                        )
                                    }
                                    val colSegments = remember {
                                        listOf(1, 2, 3, 4).map { cols ->
                                            FluentTabSegment(key = "col_$cols", label = "$cols")
                                        }
                                    }
                                    FluentSegmentedTabPill(
                                        segments = colSegments,
                                        selectedIndex = (previewCols - 1).coerceIn(0, 3),
                                        onSelectIndex = { idx ->
                                            container.settingsStore.setDetailPreviewColumns(idx + 1)
                                        },
                                        modifier = Modifier.width(148.dp),
                                        scrollable = false,
                                        compact = true
                                    )
                                }
                            }

                            items(shownDetail.pages.distinctBy { it.index }, key = { "page_${it.index}" }, contentType = { "page_thumb" }) { pageItem ->
                                val targetPageOneBased = pageItem.index + 1
                                val indexedPagePath = offlineRecords[shownDetail.id]
                                    ?.pageFilesByNumber
                                    ?.get(targetPageOneBased)
                                    ?.toString()
                                PagePreviewThumb(
                                    galleryId = shownDetail.id,
                                    page = pageItem,
                                    resolvedLocalPath = indexedPagePath,
                                    allowZoom = previewCols == 1 && settings.zoomOneColumn,
                                    onClick = {
                                        if (ResumeProgressPolicy.shouldPromptBeforeOpeningPage(resumePage, targetPageOneBased)) {
                                            pendingJumpPage = targetPageOneBased
                                        } else {
                                            openReaderSafely(shownDetail.id, targetPageOneBased, shownDetail.localFolderPath, false)
                                        }
                                    }
                                )
                            }

                            val seriesItems = blendedRelated.seriesItems
                            val blendedRelatedItems = blendedRelated.nonSeriesBlendedItems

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
                                                SeriesStemPolicy.extractBestPartNumber(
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
                                                    ?: offlineRecords[item.id]?.coverFile?.toString()
                                                    ?: item.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                                val isSavedLocal = entry.isOffline || relCover != null
                                                val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                                val savedResume = if (item.id > 0) (resumeById[item.id] ?: 0) else 0
                                                FluentGalleryCard(
                                                    gallery = item,
                                                    enableSharedCover = false,
                                                    showTitles = true,
                                                    isAvoided = isAvoidedCard,
                                                    isDownloaded = isSavedLocal,
                                                    localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                    relationBadge = entry.relationBadge ?: "Series",
                                                    resumePage = savedResume,
                                                    isHiddenForPeek = contextMenuTarget?.matchesCard(item.id, item.localFolderPath) == true,
                                                    onClick = { onOpenGallery(item) },
                                                    onLongClickWithBounds = { bounds ->
                                                        contextMenuTarget = GalleryContextMenuTarget(
                                                            gallery = item,
                                                            anchorBoundsInRoot = bounds,
                                                            localPath = item.localFolderPath ?: offlineRecords[item.id]?.directory?.toString(),
                                                            isDownloaded = isSavedLocal,
                                                            localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                            isFavorite = item.id in favIdsSet,
                                                            resumePage = savedResume,
                                                            showTitles = true,
                                                            isAvoided = isAvoidedCard,
                                                            relationBadge = entry.relationBadge ?: "Series"
                                                        )
                                                    },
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
                                                    ?: offlineRecords[rel.id]?.coverFile?.toString()
                                                    ?: rel.thumbnailUrl.takeIf { entry.isOffline && it.isNotBlank() }
                                                val isSavedLocal = entry.isOffline || relCover != null
                                                val isAvoidedCard = entry.isAvoided && !settings.removeAvoidedGalleries
                                                val savedResume = if (rel.id > 0) (resumeById[rel.id] ?: 0) else 0
                                                FluentGalleryCard(
                                                    gallery = rel,
                                                    showTitles = true,
                                                    enableSharedCover = false,
                                                    isAvoided = isAvoidedCard,
                                                    isDownloaded = isSavedLocal,
                                                    localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                    relationBadge = entry.relationBadge,
                                                    resumePage = savedResume,
                                                    isHiddenForPeek = contextMenuTarget?.matchesCard(rel.id, rel.localFolderPath) == true,
                                                    onClick = { onOpenGallery(rel) },
                                                    onLongClickWithBounds = { bounds ->
                                                        contextMenuTarget = GalleryContextMenuTarget(
                                                            gallery = rel,
                                                            anchorBoundsInRoot = bounds,
                                                            localPath = rel.localFolderPath ?: offlineRecords[rel.id]?.directory?.toString(),
                                                            isDownloaded = isSavedLocal,
                                                            localCoverPath = relCover?.takeIf { it.isNotEmpty() },
                                                            isFavorite = rel.id in favIdsSet,
                                                            resumePage = savedResume,
                                                            showTitles = true,
                                                            isAvoided = isAvoidedCard,
                                                            relationBadge = entry.relationBadge
                                                        )
                                                    },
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
                                (fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                                    slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { it / 8 }) togetherWith
                                    (fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                                        slideOutHorizontally(tween(160, easing = FastOutSlowInEasing)) { -it / 8 })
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
                    backdropState = backdropState,
                    container = container,
                    onDismiss = dismissOverlay,
                    onReadNow = { galleryId, startPage, localPath ->
                        val lp = localPath ?: offlineRecords[galleryId]?.directory?.toString()
                        openReaderSafely(galleryId.coerceAtLeast(0), startPage.coerceAtLeast(1), lp, false)
                    },
                    onOpenDetail = { gallery -> onOpenGallery(gallery) },
                    onFindSimilar = { gId, title -> onOpenRelated(gId, title) },
                    onSearchArtist = onSearchOnlineQuery,
                    bottomSafeInset = navBarInset
                )
            }
        }

        if (isRandomSession) {
            FloatingMonetActionButton(
                visible = shuffleFabVisible && !shuffling && contextMenuTarget == null,
                iconRes = Res.drawable.ic_shuffle,
                contentDescription = "Next random gallery",
                onClick = { shuffleNextGallery() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 20.dp)
            )
        }
    }

    if (showRangeSheet && currentDetail != null) {
        RangeDownloadSheet(
            totalPages = currentDetail.pageCount,
            onDismiss = { showRangeSheet = false },
            onConfirmRange = { start, end ->
                container.downloadRepository.enqueue(currentDetail, start, end)
                viewModel.markDownloadPending()
                container.statusFeedback.show("Range download started")
            }
        )
    }

    if (showLocalToolsSheet && currentDetail != null) {
        val displayTitleForTools = currentDetail.displayTitle(settings.titleType)
        LocalGalleryToolsSheet(
            title = displayTitleForTools,
            onDismiss = { showLocalToolsSheet = false },
            onVerifyAndRepair = {
                scope.launch {
                    val report = container.downloadRepository.verifyAndRepairLocalGallery(currentDetail)
                    container.statusFeedback.show(report.message)
                    viewModel.refreshBadgesOnResume()
                }
            },
            onExportFormat = { format ->
                scope.launch {
                    container.statusFeedback.show("Exporting ${format.label}...")
                    val res = container.downloadRepository.exportGallery(currentDetail, format)
                    container.statusFeedback.show(res.message)
                    if (res.success && res.outputPath != null) {
                        PlatformPhotosAndShare.shareFile(res.outputPath, displayTitleForTools)
                    }
                }
            }
        )
    }

    if (showStatusSheet && currentDetail != null) {
        ReadingStatusSheet(
            statuses = allStatuses,
            currentStatusName = currentStatus?.name,
            onDismiss = { showStatusSheet = false },
            onSelectStatus = { picked -> viewModel.updateStatus(picked) },
            onCreateStatus = { name, colorArgb -> viewModel.createStatus(name, colorArgb) }
        )
    }

    val activeSheetSection = activeAnnotationSheetSection
    if (activeSheetSection != null && currentDetail != null) {
        val currentKey = GalleryNotesAndBookmarksStore.canonicalKey(currentDetail.id, currentDetail.localFolderPath)
        val currentAnn = currentKey?.let { annotationsByKey[it] }
        GalleryNotesAndBookmarksSheet(
            annotation = currentAnn,
            totalPages = currentDetail.pageCount.coerceAtLeast(currentDetail.pages.size).coerceAtLeast(1),
            defaultPageOneBased = resumePage.coerceAtLeast(1),
            initialSection = activeSheetSection,
            onDismiss = { activeAnnotationSheetSection = null },
            onSaveNote = { memo ->
                container.notesAndBookmarksStore.updateNote(currentDetail.id, currentDetail.localFolderPath, memo)
                container.statusFeedback.show(if (memo.isBlank()) "Cleared memo" else "Saved gallery memo")
            },
            onUpsertBookmark = { pg, label ->
                container.notesAndBookmarksStore.upsertBookmark(currentDetail.id, currentDetail.localFolderPath, pg, label)
                container.statusFeedback.show("Saved bookmark at Page $pg")
            },
            onDeleteBookmark = { pg ->
                container.notesAndBookmarksStore.removeBookmark(currentDetail.id, currentDetail.localFolderPath, pg)
                container.statusFeedback.show("Removed Page $pg bookmark")
            },
            onJumpToBookmark = { pg ->
                openReaderSafely(currentDetail.id, pg, currentDetail.localFolderPath, protectedJump = false)
            },
            onUpdateRating = { stars ->
                container.notesAndBookmarksStore.updateRating(currentDetail.id, currentDetail.localFolderPath, stars)
                container.statusFeedback.show(if (stars > 0) "Rated $stars★" else "Cleared rating")
            }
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

    if (showRandomHistorySheet) {
        RandomHistorySheet(
            items = randomHistory,
            activeGalleryId = activeId,
            onDismiss = { showRandomHistorySheet = false },
            onSelectItem = { item ->
                viewModel.loadGallery(item.id, localPath = null, onlineOverride = false)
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

    if (showOtherVersionsSheet && currentDetail != null) {
        OtherVersionsSheet(
            anchor = currentDetail,
            titleType = settings.titleType,
            repository = container.otherVersionsRepository,
            onDismiss = { showOtherVersionsSheet = false },
            onOpenGallery = onOpenGallery,
            onFallbackSearch = { q, label ->
                onOpenTagSearch(q, label)
            }
        )
    }
}

@Composable
private fun HeroLoadingPreviewLayout(
    galleryId: Int,
    preview: GallerySummary?,
    enableSharedCover: Boolean = true,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val coverRequest = remember(preview?.thumbnailUrl) {
        val url = preview?.thumbnailUrl.orEmpty()
        if (url.isNotBlank()) CoverImageRequestFactory.build(rawUrl = url) else null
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
                        .metaSharedGalleryCover(galleryId, enabled = enableSharedCover)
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
            FloatingBookLoader(label = "Loading gallery...")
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
    val largeFont = LocalDensity.current.fontScale >= 1.35f
    val ctaShape = RoundedCornerShape(14.dp)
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
                shape = ctaShape,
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
                        imageVector = MetaIcons.PlayArrow,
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
                    .clip(ctaShape)
                    .clickable(onClick = onStartFromFirstPage),
                shape = ctaShape,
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
            shape = ctaShape,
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
                    imageVector = MetaIcons.PlayArrow,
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
                    .clip(ctaShape)
                    .clickable(onClick = onStartFromFirstPage),
                shape = ctaShape,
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
    enableSharedCover: Boolean,
    onCoverClick: () -> Unit,
    onSearchCreator: () -> Unit,
    onCopyTitle: () -> Unit,
    onCopyCreator: () -> Unit,
    onCopyId: () -> Unit,
    hasAnnotation: Boolean = false,
    onOpenNotesSheet: () -> Unit = {},
    onFindOtherVersions: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val coverRequest = remember(detail.thumbnailUrl, detail.coverUrl) {
        CoverImageRequestFactory.build(rawUrl = detail.thumbnailUrl.ifBlank { detail.coverUrl })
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
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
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
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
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
                                    painter = painterResource(Res.drawable.ic_content_copy),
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
                        if (detail.favoriteCount > 0) append(" · ♥ ${detail.favoriteCount}")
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
                        color = if (hasAnnotation) fluent.accentContainer else fluent.sunken,
                        border = BorderStroke(1.dp, if (hasAnnotation) fluent.accent else fluent.border)
                    ) {
                        Text(
                            text = if (hasAnnotation) "Notes & Marks" else "+ Note",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasAnnotation) fluent.accent else fluent.textPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Personal Note & Bookmarks",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
                if (annotation.rating > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        repeat(annotation.rating.coerceIn(1, 5)) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_star),
                                contentDescription = null,
                                tint = fluent.accent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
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
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp)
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
    favoriteCount: Int?,
    onToggleFavorite: () -> Unit,
    bookmarkCount: Int,
    onOpenBookmarks: () -> Unit
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackVertical = LocalDensity.current.fontScale >= 1.35f && maxWidth < 330.dp
        val favPill: @Composable (Modifier) -> Unit = { mod ->
            LucianHeartBurstButton(
                isFavorite = isFavorite,
                count = favoriteCount,
                label = if (isFavorite) "Favorited" else "Favorite",
                onClick = onToggleFavorite,
                iconSize = 20.dp,
                modifier = mod
            )
        }
        val bookmarkPill: @Composable (Modifier) -> Unit = { mod ->
            LucianBookmarkRibbonButton(
                isSaved = bookmarkCount > 0,
                bookmarkCount = bookmarkCount.takeIf { it > 0 },
                idleLabel = "Bookmarks",
                savedLabel = "Bookmarks",
                onClick = onOpenBookmarks,
                iconSize = 20.dp,
                modifier = mod
            )
        }
        if (stackVertical) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showFavorite) favPill(Modifier.fillMaxWidth())
                bookmarkPill(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showFavorite) favPill(Modifier.weight(1f))
                bookmarkPill(Modifier.weight(1f))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ActionTilesRow(
    container: MetaContainer,
    detail: GalleryDetail,
    currentStatus: ReadingStatus?,
    hasPendingDbDownload: Boolean,
    onDiskPageCount: Int,
    relatedCount: Int,
    commentCount: Int,
    onOpenStatus: () -> Unit,
    onMarkDownloadPending: () -> Unit,
    onDownloadLongClick: () -> Unit,
    onRelated: () -> Unit,
    onComments: () -> Unit,
    onShare: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val statusColor = currentStatus?.let { Color(it.colorArgb) }
    val tileShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(tileShape)
                .clickable(onClick = onOpenStatus),
            shape = tileShape,
            color = statusColor?.copy(alpha = 0.16f) ?: fluent.surface,
            border = BorderStroke(1.dp, statusColor ?: fluent.border)
        ) {
            Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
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
                            painter = painterResource(Res.drawable.ic_meta_status_shelf),
                            contentDescription = "Set reading status",
                            tint = fluent.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = currentStatus?.name ?: "Status",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (currentStatus != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        DownloadActionTile(
            container = container,
            detail = detail,
            hasPendingDbDownload = hasPendingDbDownload,
            onDiskPageCount = onDiskPageCount,
            onMarkDownloadPending = onMarkDownloadPending,
            onDownloadLongClick = onDownloadLongClick,
            modifier = Modifier.weight(1f)
        )

        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onRelated),
            shape = RoundedCornerShape(14.dp),
            color = fluent.surface,
            border = BorderStroke(1.dp, fluent.border)
        ) {
            Column(
                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = MetaIcons.AutoAwesomeMosaic,
                    contentDescription = "Related galleries",
                    tint = fluent.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (relatedCount > 0) "Related ($relatedCount)" else "Related",
                    style = MaterialTheme.typography.labelSmall,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        ActionTile(
            label = if (commentCount >= 0) "$commentCount" else "Comments",
            iconRes = Res.drawable.ic_chat_bubble,
            accent = false,
            onClick = onComments,
            modifier = Modifier.weight(1f)
        )
        ActionTile(
            label = "Share",
            iconRes = Res.drawable.ic_share,
            accent = false,
            onClick = onShare,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ActionTile(
    label: String,
    iconRes: DrawableResource,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (accent) fluent.accent else fluent.surface,
        border = BorderStroke(1.dp, if (accent) fluent.accent else fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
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
                style = MaterialTheme.typography.labelSmall,
                color = if (accent) fluent.onAccent else fluent.textPrimary,
                maxLines = 1,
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
    val haptic = LocalHapticFeedback.current
    var activeMenuTagKey by remember(detail.id) { mutableStateOf("") }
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
    val hiddenTagCount = if (shouldCollapseTagWall && !expandedAllTags) {
        (rankedContentTags.size - 12).coerceAtLeast(0)
    } else {
        0
    }

    val orderedTypes = listOf(
        TagType.PARODY to "Parodies",
        TagType.CHARACTER to "Characters",
        TagType.TAG to "Tags",
        TagType.ARTIST to "Artists",
        TagType.GROUP to "Groups",
        TagType.LANGUAGE to "Languages",
        TagType.CATEGORY to "Categories"
    )
    FluentCard {
        Column(
            modifier = Modifier.animateContentSize(
                tween(durationMillis = 260, easing = FastOutSlowInEasing)
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            orderedTypes.forEach { (type, heading) ->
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
                                val menuKey = "${type.name}:${tag.id}:${tag.name}"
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
                                Box {
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .combinedClickable(
                                                onClick = { onTagClick(tag) },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    activeMenuTagKey = menuKey
                                                }
                                            ),
                                        shape = RoundedCornerShape(8.dp),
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
                                    DropdownMenu(
                                        expanded = activeMenuTagKey == menuKey,
                                        onDismissRequest = { activeMenuTagKey = "" }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Search \"${tag.name}\"") },
                                            onClick = {
                                                activeMenuTagKey = ""
                                                onTagClick(tag)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Exclude (- ${tag.name})", color = fluent.danger) },
                                            onClick = {
                                                activeMenuTagKey = ""
                                                onExcludeTag(tag)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Search in Offline Library") },
                                            onClick = {
                                                activeMenuTagKey = ""
                                                onSearchTagOffline(tag)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Copy \"${tag.name}\"") },
                                            onClick = {
                                                activeMenuTagKey = ""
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
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expandedAllTags = !expandedAllTags },
                    shape = RoundedCornerShape(8.dp),
                    color = fluent.accentContainer.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                ) {
                    AnimatedContent(
                        targetState = expandedAllTags,
                        label = "toggleAllTagsLabel"
                    ) { expanded ->
                        Text(
                            text = if (expanded) {
                                "Show top tags"
                            } else {
                                "Show all $totalTagCount tags (+$hiddenTagCount more)"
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
    resolvedLocalPath: String? = null,
    allowZoom: Boolean = false,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    var retryNonce by remember(page.index, page.imageUrl, page.localPath, resolvedLocalPath) { mutableIntStateOf(0) }
    var loadState by remember(page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var zoomScale by remember(page.index, allowZoom) { mutableFloatStateOf(1f) }
    var zoomOffset by remember(page.index, allowZoom) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val rawUrl = remember(resolvedLocalPath, page.localPath, page.thumbUrl, page.imageUrl) {
        resolvedLocalPath?.takeIf { it.isNotBlank() }
            ?: page.localPath?.takeIf { it.isNotBlank() }
            ?: page.thumbUrl?.takeIf { it.isNotBlank() }
            ?: page.imageUrl
    }
    val ratio = remember(page.width, page.height) {
        if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(0.45f, 1.8f)
        } else {
            100f / 140f
        }
    }
    val thumbRequest = remember(galleryId, page.index, rawUrl, retryNonce) {
        val base = CoverImageRequestFactory.buildPreviewThumb(galleryId = galleryId, pageIndex = page.index, rawUrl = rawUrl)
        if (retryNonce > 0 && base != null) {
            base.newBuilder().memoryCachePolicy(CachePolicy.WRITE_ONLY).build()
        } else {
            base
        }
    }
    val interactionModifier = if (allowZoom) {
        Modifier
            .onSizeChanged { boxSize = it }
            .pointerInput(page.index, allowZoom) {
                detectTapGestures(
                    onTap = {
                        if (zoomScale > 1.02f) {
                            zoomScale = 1f
                            zoomOffset = Offset.Zero
                        } else {
                            onClick()
                        }
                    },
                    onDoubleTap = {
                        if (zoomScale > 1.05f) {
                            zoomScale = 1f
                            zoomOffset = Offset.Zero
                        } else {
                            zoomScale = 2.4f
                            zoomOffset = Offset.Zero
                        }
                    }
                )
            }
            .pointerInput(page.index, allowZoom) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2 || zoomScale > 1.01f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val nextScale = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
                            val maxX = ((boxSize.width * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((boxSize.height * (nextScale - 1f)) / 2f).coerceAtLeast(0f)
                            zoomScale = nextScale
                            zoomOffset = if (nextScale <= 1.01f) {
                                Offset.Zero
                            } else {
                                Offset(
                                    x = (zoomOffset.x + panChange.x).coerceIn(-maxX, maxX),
                                    y = (zoomOffset.y + panChange.y).coerceIn(-maxY, maxY)
                                )
                            }
                            if (pressedCount >= 2 || nextScale > 1.01f) {
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(10.dp))
            .background(fluent.sunken)
            .border(1.dp, fluent.border, RoundedCornerShape(10.dp))
            .then(interactionModifier)
    ) {
        val pageNumOneBased = page.index + 1
        AsyncImage(
            model = thumbRequest,
            contentDescription = "Page $pageNumOneBased",
            contentScale = ContentScale.Fit,
            onState = { loadState = it },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoomScale
                    scaleY = zoomScale
                    translationX = zoomOffset.x
                    translationY = zoomOffset.y
                }
        )
        if (loadState is AsyncImagePainter.State.Error) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { retryNonce++ },
                shape = RoundedCornerShape(10.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.accent)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_refresh),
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadActionTile(
    container: MetaContainer,
    detail: GalleryDetail,
    hasPendingDbDownload: Boolean,
    onDiskPageCount: Int,
    onMarkDownloadPending: () -> Unit,
    onDownloadLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val activeDownloadFlow = remember(container, detail.id) {
        container.downloadRepository.downloads
            .map { it[detail.id] }
            .distinctUntilChanged()
    }
    val activeDownload by activeDownloadFlow.collectAsState(initial = container.downloadRepository.downloads.value[detail.id])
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
            .clip(RoundedCornerShape(14.dp))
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
                            container.statusFeedback.show("Gallery is saved offline")
                        }
                    }
                },
                onLongClick = onDownloadLongClick
            ),
        shape = RoundedCornerShape(14.dp),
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
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                when (downloadState.phase) {
                    GalleryDownloadTileState.Phase.IDLE -> {
                        Icon(
                            painter = painterResource(Res.drawable.ic_meta_download),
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
                            painter = painterResource(Res.drawable.ic_check_circle),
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
                style = MaterialTheme.typography.labelSmall,
                color = fluent.textPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PreloadReadyBadge(
    container: MetaContainer,
    galleryId: Int,
    isLocal: Boolean,
    totalPagesFallback: Int
) {
    val fluent = LocalFluentColors.current
    val status by container.chapterPreloadManager.status.collectAsState()
    val showBadge = !isLocal &&
        !status.allOffline &&
        status.galleryId == galleryId &&
        (status.totalPages > 0 || totalPagesFallback > 0) &&
        (status.cachedPagesCount > 0 || status.isActive)
    if (!showBadge) return
    val total = status.totalPages.coerceAtLeast(totalPagesFallback)
    val allReady = status.cachedPagesCount >= total
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (allReady) fluent.accentContainer else fluent.surface,
        border = BorderStroke(
            1.dp,
            if (allReady) fluent.accent.copy(alpha = 0.45f) else fluent.border
        )
    ) {
        Text(
            text = "${status.cachedPagesCount}/$total ready",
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
