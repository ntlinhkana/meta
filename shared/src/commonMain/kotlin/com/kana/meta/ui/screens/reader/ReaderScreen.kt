package com.kana.meta.ui.screens.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.GalleryTagClassifier
import com.kana.meta.core.policy.PageImageSourceKind
import com.kana.meta.core.policy.PageSourceResolution
import com.kana.meta.core.policy.ReaderHudScrollStateMachine
import com.kana.meta.core.policy.ResumeProgressPolicy
import com.kana.meta.core.policy.ResumeSessionState
import com.kana.meta.core.policy.ResumeUpdateDecision
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.SaveImageResult
import com.kana.meta.platform.PlatformBackHandler
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformScreenKeeper
import com.kana.meta.platform.PlatformSystemChrome
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_arrow_back
import com.kana.meta.resources.ic_bookmark
import com.kana.meta.resources.ic_bookmark_border
import com.kana.meta.resources.ic_keyboard_arrow_left
import com.kana.meta.resources.ic_keyboard_arrow_right
import com.kana.meta.resources.ic_meta_eye
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.resources.ic_save
import com.kana.meta.resources.ic_share
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.MetaIcons
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.abs

private data class LongPressedPageTarget(
    val page: Page,
    val isReady: Boolean,
    val isFailed: Boolean
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    container: MetaContainer,
    galleryId: Int,
    startPageOneBased: Int,
    localPath: String?,
    protectedJump: Boolean = false,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()

    val cachedInitial = remember(galleryId, localPath) {
        container.galleryDetailCache.get(galleryId)?.detail?.takeIf { d ->
            localPath.isNullOrBlank() || d.localFolderPath == localPath
        }
    }
    var detail by remember(galleryId, localPath) { mutableStateOf(cachedInitial) }
    var loading by remember(galleryId, localPath) { mutableStateOf(cachedInitial == null) }
    var errorMessage by remember(galleryId, localPath) { mutableStateOf<String?>(null) }
    var currentPageZero by rememberSaveable(galleryId, startPageOneBased) {
        mutableIntStateOf((startPageOneBased - 1).coerceAtLeast(0))
    }
    var bookmarkedPage by remember(galleryId) { mutableIntStateOf(0) }
    var resumeSession by remember(galleryId) { mutableStateOf<ResumeSessionState?>(null) }
    var isScrubbing by remember { mutableStateOf(false) }
    var readingModeMenuExpanded by remember { mutableStateOf(false) }
    var actionSheetTarget by remember { mutableStateOf<LongPressedPageTarget?>(null) }

    val hudMachine = remember { ReaderHudScrollStateMachine() }
    var hudState by remember { mutableStateOf(hudMachine.state) }
    var measuredTopBarPx by remember { mutableIntStateOf(0) }
    val dataUsageType = remember(settings.wifiUsage, settings.mobileUsage) {
        container.networkMonitor.currentDataUsagePolicy()
    }

    val isWebtoon = settings.readingMode == ReadingMode.WEBTOON
    val isVertical = settings.readingMode == ReadingMode.VERTICAL
    val isListMode = isWebtoon || isVertical

    LaunchedEffect(galleryId, localPath) {
        if (detail == null) loading = true
        errorMessage = null
        val loaded = runCatching {
            val probedLocal = if (localPath.isNullOrBlank() && galleryId > 0) {
                container.localLibraryIndex.findOrProbe(galleryId)
            } else {
                null
            }
            detail?.takeIf { it.pages.isNotEmpty() }?.let { cachedInMem ->
                return@runCatching if (probedLocal != null) {
                    LocalLibraryIndex.mergeLocalPagesIntoDetail(cachedInMem, probedLocal)
                } else {
                    cachedInMem
                }
            }
            if (!localPath.isNullOrBlank()) {
                val local = withContext(Dispatchers.IO) {
                    if (ArchiveDocumentEngine.isSupportedArchiveFileName(localPath)) {
                        container.localLibraryIndex.getItemByPath(localPath)
                            ?: ArchiveDocumentEngine.scanArchiveFile(
                                archivePath = localPath.toPath(),
                                coverRootDir = container.archiveCoverRootDir,
                                preferredTitle = settings.titleType
                            )?.first
                    } else {
                        container.localScanner.parseLocalFolder(localPath.toPath(), settings.titleType)
                    }
                }
                val parsedDetail = local?.detail
                if (local != null && parsedDetail != null) {
                    val rec = probedLocal ?: LocalLibraryIndex.buildRecordFromItem(local)
                    return@runCatching if (rec != null && rec.isPartial && local.id > 0) {
                        val persistent = withContext(Dispatchers.IO) { container.apiCache.getDetail(local.id).value }
                        val dbEntry = runCatching { container.database.getGalleryById(local.id) }.getOrNull()
                        val remoteBase = persistent?.takeIf { it.pages.isNotEmpty() }
                            ?: dbEntry?.takeIf { it.pages.isNotEmpty() }
                            ?: runCatching { container.api.fetchGalleryDetail(local.id, includeRelatedAndFav = false) }.getOrNull()
                            ?: parsedDetail
                        LocalLibraryIndex.mergeLocalPagesIntoDetail(remoteBase, rec)
                    } else if (rec != null) {
                        val dbEntry = if (local.id > 0) runCatching { container.database.getGalleryById(local.id) }.getOrNull() else null
                        val richerBase = dbEntry?.takeIf { it.pages.isNotEmpty() } ?: parsedDetail
                        LocalLibraryIndex.mergeLocalPagesIntoDetail(richerBase, rec)
                    } else {
                        parsedDetail
                    }
                }
            }
            val cachedDetail = withContext(Dispatchers.IO) {
                container.apiCache.getDetail(galleryId).value
            }
            if (probedLocal != null && probedLocal.isComplete) {
                val dbEntry = runCatching { container.database.getGalleryById(galleryId) }.getOrNull()
                val base = cachedDetail?.takeIf { it.pages.isNotEmpty() }
                    ?: dbEntry?.takeIf { it.pages.isNotEmpty() }
                    ?: probedLocal.localGalleryItem?.detail
                if (base != null) {
                    return@runCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(base, probedLocal)
                }
            }
            val baseDetail = cachedDetail?.takeIf { it.pages.isNotEmpty() }
                ?: container.database.getGalleryById(galleryId)?.takeIf { it.pages.isNotEmpty() }
                ?: container.api.fetchGalleryDetail(galleryId, includeRelatedAndFav = false).also { fetched ->
                    withContext(Dispatchers.IO) { container.apiCache.putDetail(fetched) }
                }
            if (probedLocal != null) {
                LocalLibraryIndex.mergeLocalPagesIntoDetail(baseDetail, probedLocal)
            } else {
                baseDetail
            }
        }
        loaded.onSuccess { d ->
            detail = d
            loading = false
            val dbResume = if (d.id > 0) {
                container.database.getResumePage(d.id)
            } else {
                container.archiveResumeStore.getResumePage(d.localFolderPath ?: localPath)
            }
            bookmarkedPage = dbResume
            val clamped = (startPageOneBased - 1).coerceIn(0, (d.pages.size - 1).coerceAtLeast(0))
            currentPageZero = clamped
            resumeSession = ResumeProgressPolicy.initialSession(
                savedResumePage = dbResume,
                openedPage = clamped + 1,
                startInProtectedJump = protectedJump
            )
            hudState = hudMachine.reset(isWebtoon = isWebtoon, startsInTopSpacer = clamped == 0)
            container.registerActiveReaderPage(d.id, clamped + 1)
            container.chapterPreloadManager.onEnterReader(d.id, d, clamped + 1)
            if (d.id > 0) {
                container.database.upsertGallery(d)
                container.database.addHistory(
                    summary = d.toSummary(settings.titleType),
                    configuredCap = settings.effectiveHistoryCap
                )
            }
        }.onFailure { err ->
            loading = false
            errorMessage = err.message ?: "Unable to load pages"
        }
    }

    LaunchedEffect(isWebtoon) {
        hudState = hudMachine.reset(isWebtoon = isWebtoon, startsInTopSpacer = currentPageZero == 0)
    }

    DisposableEffect(settings.disableLock) {
        PlatformScreenKeeper.setKeepScreenOn(settings.disableLock)
        onDispose {
            PlatformScreenKeeper.setKeepScreenOn(false)
        }
    }

    LaunchedEffect(hudState.immersiveSystemBars) {
        PlatformSystemChrome.setImmersiveStatusBar(hudState.immersiveSystemBars)
    }

    DisposableEffect(Unit) {
        onDispose {
            PlatformSystemChrome.setImmersiveStatusBar(false)
            PlatformScreenKeeper.setKeepScreenOn(false)
            container.clearActiveReaderPage()
            val d = detail
            val session = resumeSession
            if (d != null && session != null) {
                if (d.id > 0) {
                    container.chapterPreloadManager.onLeaveReader(d.id)
                    val savePage = ResumeProgressPolicy.resolveFinalResumeOnExit(session)
                        .coerceIn(1, d.pages.size.coerceAtLeast(1))
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = savePage)
                    container.persistResumePageAsync(d.id, savePage)
                } else {
                    val archPath = d.localFolderPath ?: localPath
                    if (!archPath.isNullOrBlank()) {
                        val savePage = ResumeProgressPolicy.resolveFinalResumeOnExit(session)
                            .coerceIn(1, d.pages.size.coerceAtLeast(1))
                        container.archiveResumeStore.setResumePage(archPath, savePage)
                    }
                }
            }
        }
    }

    val pages = detail?.pages.orEmpty()
    val totalPages = pages.size.coerceAtLeast(1)
    val pagerState = rememberPagerState(
        initialPage = currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size.coerceAtLeast(1) }
    )
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    )

    LaunchedEffect(pages.size, startPageOneBased, isListMode) {
        if (pages.isEmpty()) return@LaunchedEffect
        val target = currentPageZero.coerceIn(0, pages.lastIndex)
        if (isListMode) {
            listState.scrollToItem(if (isWebtoon) target + 1 else target)
        } else {
            pagerState.scrollToPage(target)
        }
    }

    LaunchedEffect(currentPageZero, pages.size, isScrubbing) {
        val d = detail ?: return@LaunchedEffect
        if (pages.isEmpty()) return@LaunchedEffect
        val newPageOneBased = (currentPageZero + 1).coerceIn(1, pages.size)
        if (!isScrubbing) {
            container.chapterPreloadManager.onPageChanged(d.id, newPageOneBased)
        }
        val session = resumeSession ?: return@LaunchedEffect
        if (session != null && !isScrubbing) {
            val decision = ResumeProgressPolicy.evaluateInReaderPageChange(
                state = session,
                newPage = newPageOneBased,
                isExplicitBookmark = false,
                isUserScrubbing = false
            )
            resumeSession = decision.nextState
            val resolvedForBg = ResumeProgressPolicy.resolveFinalResumeOnExit(decision.nextState)
            if (d.id > 0) {
                container.registerActiveReaderPage(d.id, resolvedForBg)
            }
            if (decision is ResumeUpdateDecision.CommitNewResume) {
                bookmarkedPage = decision.newResumePage
                if (d.id > 0) {
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = decision.newResumePage)
                    delay(240L)
                    container.database.setResumePage(d.id, decision.newResumePage)
                } else {
                    val archPath = d.localFolderPath ?: localPath
                    if (!archPath.isNullOrBlank()) {
                        delay(240L)
                        container.archiveResumeStore.setResumePage(archPath, decision.newResumePage)
                    }
                }
            }
        }
    }

    LaunchedEffect(pagerState, isListMode, pages.size) {
        if (isListMode || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { pageIdx ->
                currentPageZero = pageIdx.coerceIn(0, pages.lastIndex)
            }
    }

    LaunchedEffect(pagerState, isListMode) {
        if (isListMode) return@LaunchedEffect
        snapshotFlow { pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) {
                    hudState = hudMachine.onPagerDragStarted(suppressed = isScrubbing)
                }
            }
    }

    LaunchedEffect(listState, isListMode, isWebtoon, pages.size) {
        if (!isListMode || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            val dragging = listState.isScrollInProgress
            val inSpacer = if (isWebtoon) {
                ReaderHudScrollStateMachine.isInTopSpacerZone(
                    firstVisibleIndex = firstIdx,
                    firstVisibleScrollOffsetPx = firstOffset,
                    measuredTopBarHeightPx = measuredTopBarPx
                )
            } else {
                false
            }
            val pastThreshold = isWebtoon && dragging && firstOffset > 20
            val flags = (if (dragging) 1L else 0L) or
                (if (inSpacer) 2L else 0L) or
                (if (pastThreshold) 4L else 0L)
            (firstIdx.toLong() shl 4) or flags
        }.distinctUntilChanged().collect { packed ->
            val firstIdx = (packed ushr 4).toInt()
            val dragging = (packed and 1L) != 0L
            val inSpacer = (packed and 2L) != 0L
            val pastThreshold = (packed and 4L) != 0L
            val pageIdx = if (isWebtoon) (firstIdx - 1).coerceAtLeast(0) else firstIdx
            currentPageZero = pageIdx.coerceIn(0, pages.lastIndex)
            if (isWebtoon) {
                hudState = hudMachine.onSpacerZoneChanged(
                    nowInSpacerZone = inSpacer,
                    isUserDragging = dragging,
                    suppressed = isScrubbing
                )
                if (pastThreshold) {
                    hudState = hudMachine.onWebtoonDragPastThreshold(isDragging = true, suppressed = isScrubbing)
                }
            }
        }
    }

    fun jumpToPageZero(targetZero: Int, animate: Boolean = true) {
        if (pages.isEmpty()) return
        val clamped = targetZero.coerceIn(0, pages.lastIndex)
        currentPageZero = clamped
        scope.launch {
            if (isListMode) {
                listState.scrollToItem(if (isWebtoon) clamped + 1 else clamped)
            } else if (animate) {
                pagerState.animateScrollToPage(clamped)
            } else {
                pagerState.scrollToPage(clamped)
            }
        }
    }

    val initialScale = (settings.defaultZoomPercent / 100f).coerceIn(1f, 4f)
    val readerBg = if (fluent.isAmoled) Color.Black else fluent.canvas
    val topBarHeightDp = with(density) { measuredTopBarPx.toDp() }.coerceAtLeast(64.dp)

    PlatformBackHandler(onBack = onBack)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(readerBg)
    ) {
        when {
            loading && pages.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = fluent.accent)
                }
            }
            errorMessage != null && pages.isEmpty() -> {
                FluentEmptyState(
                    title = "Couldn't open reader",
                    subtitle = errorMessage ?: "No pages available",
                    actionLabel = "Go Back",
                    onAction = onBack
                )
            }
            pages.isNotEmpty() -> {
                val activeGalleryId = detail?.id ?: galleryId
                if (isListMode) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(if (isWebtoon) 0.dp else 10.dp)
                    ) {
                        if (isWebtoon) {
                            item(key = "webtoon_top_spacer", contentType = "webtoon_spacer") {
                                Spacer(Modifier.height(topBarHeightDp))
                            }
                        }
                        itemsIndexed(
                            items = pages,
                            key = { _, p -> "reader_page_${p.index}" },
                            contentType = { _, _ -> "reader_page" }
                        ) { _, pageItem ->
                            ZoomableMangaPage(
                                galleryId = activeGalleryId,
                                page = pageItem,
                                imageLoader = container.imageLoader,
                                initialScale = initialScale,
                                inVerticalList = true,
                                webtoonMode = isWebtoon,
                                edgeTapZonesEnabled = settings.edgeTapZones,
                                dataUsageType = dataUsageType,
                                localLibraryIndex = container.localLibraryIndex,
                                onTapLeftEdge = { jumpToPageZero(currentPageZero - 1) },
                                onTapRightEdge = { jumpToPageZero(currentPageZero + 1) },
                                onTapCenter = { hudState = hudMachine.onCenterImageTapped() },
                                onLongPressPage = { isReady, isFailed ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actionSheetTarget = LongPressedPageTarget(
                                        page = pageItem,
                                        isReady = isReady,
                                        isFailed = isFailed
                                    )
                                }
                            )
                        }
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        reverseLayout = settings.useRtl,
                        beyondViewportPageCount = settings.offscreenLimit.coerceIn(1, 3),
                        modifier = Modifier.fillMaxSize()
                    ) { index ->
                        val pageItem = pages[index]
                        ZoomableMangaPage(
                            galleryId = activeGalleryId,
                            page = pageItem,
                            imageLoader = container.imageLoader,
                            initialScale = initialScale,
                            inVerticalList = false,
                            webtoonMode = false,
                            edgeTapZonesEnabled = settings.edgeTapZones,
                            dataUsageType = dataUsageType,
                            localLibraryIndex = container.localLibraryIndex,
                            onTapLeftEdge = {
                                val step = if (settings.useRtl) 1 else -1
                                jumpToPageZero(currentPageZero + step)
                            },
                            onTapRightEdge = {
                                val step = if (settings.useRtl) -1 else 1
                                jumpToPageZero(currentPageZero + step)
                            },
                            onTapCenter = { hudState = hudMachine.onCenterImageTapped() },
                            onLongPressPage = { isReady, isFailed ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                actionSheetTarget = LongPressedPageTarget(
                                    page = pageItem,
                                    isReady = isReady,
                                    isFailed = isFailed
                                )
                            }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = hudState.topBarVisible,
            enter = fadeIn(tween(170)) + slideInVertically(tween(190)) { -it },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(160)) { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { size ->
                        if (size.height > 0 && abs(size.height - measuredTopBarPx) > 2) {
                            measuredTopBarPx = size.height
                        }
                    },
                color = fluent.navBarBg.copy(alpha = 0.94f),
                border = BorderStroke(0.75.dp, fluent.navBarStroke)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FluentIconButton(
                        iconRes = Res.drawable.ic_arrow_back,
                        contentDescription = "Back",
                        onClick = onBack
                    )
                    val creatorLabel = remember(detail?.tags) {
                        detail?.let { GalleryTagClassifier.resolveCreator(it.tags) }.orEmpty()
                    }
                    val headerTitle = detail?.displayTitle(settings.titleType) ?: "Gallery #$galleryId"
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = {
                                        ClipboardFeedbackHelper.copyWithFeedback(
                                            haptic = haptic,
                                            statusFeedback = container.statusFeedback,
                                            rawValue = headerTitle,
                                            stripCountSuffix = false
                                        )
                                    }
                                )
                        )
                        if (creatorLabel.isNotBlank()) {
                            Text(
                                text = creatorLabel,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                ),
                                color = fluent.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            ClipboardFeedbackHelper.copyWithFeedback(
                                                haptic = haptic,
                                                statusFeedback = container.statusFeedback,
                                                rawValue = creatorLabel,
                                                stripCountSuffix = false,
                                                rejectPlaceholderCreator = true
                                            )
                                        }
                                    )
                                    .padding(bottom = 1.dp)
                            )
                        }
                    }
                    val isCurrentBookmarked = bookmarkedPage == currentPageZero + 1
                    FluentIconButton(
                        iconRes = if (isCurrentBookmarked) Res.drawable.ic_bookmark else Res.drawable.ic_bookmark_border,
                        contentDescription = "Bookmark current page",
                        tint = if (isCurrentBookmarked) fluent.accent else fluent.textPrimary,
                        onClick = {
                            val p = currentPageZero + 1
                            bookmarkedPage = p
                            resumeSession?.let { cur ->
                                val dec = ResumeProgressPolicy.evaluateInReaderPageChange(
                                    state = cur,
                                    newPage = p,
                                    isExplicitBookmark = true
                                )
                                resumeSession = dec.nextState
                            }
                            val activeId = detail?.id ?: galleryId
                            if (activeId > 0) {
                                container.registerActiveReaderPage(activeId, p)
                                scope.launch {
                                    container.database.setResumePage(activeId, p)
                                }
                            } else {
                                val archPath = detail?.localFolderPath ?: localPath
                                if (!archPath.isNullOrBlank()) {
                                    container.archiveResumeStore.setResumePage(archPath, p)
                                }
                            }
                            container.statusFeedback.show("Bookmarked page $p")
                        }
                    )
                    Box {
                        val modeIcon = when (settings.readingMode) {
                            ReadingMode.PAGED -> MetaIcons.ViewCarousel
                            ReadingMode.VERTICAL -> MetaIcons.ViewDay
                            ReadingMode.WEBTOON -> MetaIcons.ViewStream
                        }
                        Surface(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { readingModeMenuExpanded = true },
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.surface,
                            border = BorderStroke(1.dp, fluent.border)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = modeIcon,
                                    contentDescription = "Reading mode: ${settings.readingMode.displayLabel}",
                                    tint = fluent.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = readingModeMenuExpanded,
                            onDismissRequest = { readingModeMenuExpanded = false },
                            containerColor = fluent.surfaceElevated,
                            border = BorderStroke(1.dp, fluent.borderStrong)
                        ) {
                            ReadingMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Mode: ${mode.displayLabel}${if (settings.readingMode == mode) " ✓" else ""}"
                                        )
                                    },
                                    onClick = {
                                        readingModeMenuExpanded = false
                                        container.settingsStore.setReadingMode(mode)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (pages.isNotEmpty() && (hudState.bottomBarVisible || hudState.cornerPillVisible)) {
            MorphingReaderDock(
                expanded = hudState.bottomBarVisible,
                currentPageOneBased = currentPageZero + 1,
                totalPages = totalPages,
                isCurrentBookmarked = bookmarkedPage == currentPageZero + 1,
                useRtl = settings.useRtl && !isListMode,
                onPreviousPage = { jumpToPageZero(currentPageZero - 1) },
                onNextPage = { jumpToPageZero(currentPageZero + 1) },
                onScrubStart = { isScrubbing = true },
                onPagePreview = { targetOneBased ->
                    resumeSession?.let { cur ->
                        resumeSession = ResumeProgressPolicy.evaluateInReaderPageChange(
                            state = cur,
                            newPage = targetOneBased,
                            isUserScrubbing = true
                        ).nextState
                    }
                    jumpToPageZero(targetOneBased - 1, animate = false)
                },
                onScrubEnd = { targetOneBased ->
                    isScrubbing = false
                    resumeSession?.let { cur ->
                        resumeSession = ResumeProgressPolicy.evaluateInReaderPageChange(
                            state = cur,
                            newPage = targetOneBased,
                            isUserScrubbing = true
                        ).nextState
                    }
                },
                onHideHud = { hudState = hudMachine.onHideButtonClicked() },
                onRestoreHud = { hudState = hudMachine.onCornerPillTapped() },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }

    val activeTarget = actionSheetTarget
    if (activeTarget != null) {
        val activeGalleryId = detail?.id ?: galleryId
        val activeTitle = detail?.displayTitle(settings.titleType) ?: "Gallery #$galleryId"
        val resolvedLocalPath = container.localLibraryIndex.getPagePath(
            activeGalleryId,
            activeTarget.page.index + 1
        ) ?: activeTarget.page.localPath
            ?.takeIf { it.isNotBlank() && !ArchivePageUri.isArchiveUri(it) }
            ?.toPath()
        val saveDestinationLabel = when (settings.savedImageMode) {
            SavedImageConfig.Destination.PUBLIC_GALLERY,
            SavedImageConfig.Destination.CUSTOM_SAF -> if (PlatformPaths.isIos) {
                SavedImageConfig.IOS_PUBLIC_DISPLAY_LABEL
            } else {
                settings.savedImageTreeLabel.ifBlank { SavedImageConfig.PUBLIC_DISPLAY_LABEL }
            }
            SavedImageConfig.Destination.APP_PRIVATE -> SavedImageConfig.PRIVATE_DISPLAY_LABEL
        }
        ReaderPageActionSheet(
            container = container,
            target = activeTarget,
            resolvedLocalPath = resolvedLocalPath,
            totalPages = totalPages,
            saveDestinationLabel = saveDestinationLabel,
            onDismiss = { actionSheetTarget = null },
            onSavePage = {
                val pageToSave = activeTarget.page
                actionSheetTarget = null
                scope.launch {
                    when (val res = container.pageImageSaver.savePage(activeGalleryId, pageToSave, resolvedLocalPath)) {
                        is SaveImageResult.Success -> container.statusFeedback.show(
                            "Saved to ${res.destinationLabel}"
                        )
                        is SaveImageResult.Failure -> container.statusFeedback.show(res.message)
                    }
                }
            },
            onSharePage = {
                val pageToShare = activeTarget.page
                actionSheetTarget = null
                scope.launch {
                    val ok = container.pageImageSaver.sharePage(activeGalleryId, pageToShare, activeTitle, resolvedLocalPath)
                    if (!ok) {
                        container.statusFeedback.show("Unable to prepare page for sharing")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderPageActionSheet(
    container: MetaContainer,
    target: LongPressedPageTarget,
    resolvedLocalPath: Path?,
    totalPages: Int,
    saveDestinationLabel: String,
    onDismiss: () -> Unit,
    onSavePage: () -> Unit,
    onSharePage: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sourceResolution by remember(target.page, resolvedLocalPath) {
        mutableStateOf<PageSourceResolution?>(null)
    }

    LaunchedEffect(target.page, resolvedLocalPath) {
        sourceResolution = container.pageImageSaver.inspectPageSource(target.page, resolvedLocalPath)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Page ${target.page.index + 1} / $totalPages",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
                val badge = sourceResolution
                if (badge != null) {
                    val isOffline = badge.kind == PageImageSourceKind.LOCAL_FILE
                    Surface(
                        shape = CircleShape,
                        color = if (isOffline) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isOffline) fluent.accent.copy(alpha = 0.55f) else fluent.border
                        )
                    ) {
                        Text(
                            text = badge.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (isOffline) fluent.accent else fluent.textSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (!target.isReady) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surface,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Text(
                        text = if (target.isFailed) {
                            "This page failed to load. Tap Retry on the page before saving or sharing."
                        } else {
                            "This page is still loading. Wait a moment for the image to finish before saving or sharing."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            ReaderPageSheetActionRow(
                iconRes = Res.drawable.ic_save,
                title = "Save Page",
                subtitle = "Save to $saveDestinationLabel",
                enabled = target.isReady,
                onClick = onSavePage
            )

            ReaderPageSheetActionRow(
                iconRes = Res.drawable.ic_share,
                title = "Share Page",
                subtitle = "Share original image file",
                enabled = target.isReady,
                onClick = onSharePage
            )
        }
    }
}

@Composable
private fun ReaderPageSheetActionRow(
    iconRes: DrawableResource,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val contentAlpha = if (enabled) 1f else 0.45f
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = fluent.accent.copy(alpha = contentAlpha),
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary.copy(alpha = contentAlpha)
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary.copy(alpha = contentAlpha)
                )
            }
        }
    }
}

@Composable
private fun MorphingReaderDock(
    expanded: Boolean,
    currentPageOneBased: Int,
    totalPages: Int,
    isCurrentBookmarked: Boolean,
    useRtl: Boolean,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onScrubStart: () -> Unit,
    onPagePreview: (Int) -> Unit,
    onScrubEnd: (Int) -> Unit,
    onHideHud: () -> Unit,
    onRestoreHud: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val transition = updateTransition(targetState = expanded, label = "reader_dock_morph")
    val cornerRadius by transition.animateDp(
        transitionSpec = { tween(durationMillis = 230, easing = FastOutSlowInEasing) },
        label = "dockCorner"
    ) { isExpanded ->
        if (isExpanded) 20.dp else 24.dp
    }
    val surfaceElevation by transition.animateDp(
        transitionSpec = { tween(durationMillis = 230, easing = FastOutSlowInEasing) },
        label = "dockElevation"
    ) { isExpanded ->
        if (isExpanded) 6.dp else 4.dp
    }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomEnd
    ) {
        Surface(
            modifier = Modifier
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = 0.88f,
                        stiffness = 420f
                    )
                )
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier),
            shape = RoundedCornerShape(cornerRadius),
            color = if (expanded) fluent.navBarBg.copy(alpha = 0.95f) else fluent.surfaceElevated.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, if (expanded) fluent.navBarStroke else fluent.borderStrong),
            shadowElevation = surfaceElevation
        ) {
            transition.AnimatedContent(
                transitionSpec = {
                    fadeIn(tween(120, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(100, easing = FastOutSlowInEasing))
                },
                contentAlignment = Alignment.CenterEnd
            ) { isExpanded ->
                if (isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.surfaceElevated.copy(alpha = 0.92f),
                            border = BorderStroke(0.75.dp, fluent.border)
                        ) {
                            Text(
                                text = "$currentPageOneBased / $totalPages",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FluentIconButton(
                                iconRes = Res.drawable.ic_keyboard_arrow_left,
                                contentDescription = "Previous page",
                                enabled = currentPageOneBased > 1,
                                onClick = onPreviousPage
                            )
                            FluentReaderScrubber(
                                currentPageOneBased = currentPageOneBased,
                                totalPages = totalPages,
                                useRtl = useRtl,
                                onScrubStart = onScrubStart,
                                onPagePreview = onPagePreview,
                                onScrubEnd = onScrubEnd,
                                modifier = Modifier.weight(1f)
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_keyboard_arrow_right,
                                contentDescription = "Next page",
                                enabled = currentPageOneBased < totalPages,
                                onClick = onNextPage
                            )
                            FluentIconButton(
                                iconRes = Res.drawable.ic_meta_eye_off,
                                contentDescription = "Hide reader HUD",
                                onClick = onHideHud
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .clickable(onClick = onRestoreHud)
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isCurrentBookmarked) fluent.accent else fluent.textTertiary)
                        )
                        Text(
                            text = "$currentPageOneBased / $totalPages",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary
                        )
                        Icon(
                            painter = painterResource(Res.drawable.ic_meta_eye),
                            contentDescription = "Show HUD",
                            tint = fluent.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}
