package com.kana.meta.ui.screens.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.ViewStream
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kana.meta.R
import com.kana.meta.core.model.GalleryDetail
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
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.SaveImageResult
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private data class LongPressedPageTarget(
    val page: Page,
    val isReady: Boolean,
    val isFailed: Boolean
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    container: MetaContainer,
    galleryId: Int,
    startPageOneBased: Int,
    localPath: String?,
    protectedJump: Boolean = false,
    volumeKeyEvents: SharedFlow<Int>,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()

    val cachedInitial = remember(galleryId, localPath) {
        val cached = container.galleryDetailCache.get(galleryId)?.detail?.takeIf { d ->
            localPath.isNullOrBlank() || d.localFolderPath == localPath
        }
        val knownLocal = if (galleryId > 0) container.localLibraryIndex.getRecord(galleryId) else null
        when {
            cached != null && knownLocal != null -> LocalLibraryIndex.mergeLocalPagesIntoDetail(cached, knownLocal)
            cached != null && cached.isLocal && knownLocal == null && localPath.isNullOrBlank() -> null
            cached != null -> cached
            knownLocal != null && knownLocal.isComplete -> knownLocal.localGalleryItem?.detail
            else -> null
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
            val localRecord = if (galleryId > 0) {
                container.localLibraryIndex.findOrProbe(galleryId)
            } else {
                null
            }
            detail?.takeIf { it.pages.isNotEmpty() }?.let { existing ->
                val merged = if (localRecord != null) {
                    LocalLibraryIndex.mergeLocalPagesIntoDetail(existing, localRecord)
                } else {
                    existing
                }
                return@runCatching merged
            }
            if (!localPath.isNullOrBlank()) {
                val local = withContext(Dispatchers.IO) {
                    container.localScanner.parseLocalFolder(File(localPath), settings.titleType)
                }
                if (local?.detail != null) {
                    val effectiveRecord = localRecord ?: LocalLibraryIndex.buildRecordFromItem(local)
                    if (effectiveRecord != null && effectiveRecord.isPartial && local.id > 0) {
                        val full = withContext(Dispatchers.IO) {
                            container.apiCache.getDetail(local.id).value
                        } ?: container.database.getGalleryById(local.id)?.takeIf { it.pages.isNotEmpty() }
                            ?: runCatching {
                                container.api.fetchGalleryDetail(local.id, includeRelatedAndFav = false)
                            }.getOrNull()
                            ?: local.detail
                        return@runCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(full, effectiveRecord)
                    }
                    return@runCatching local.detail
                }
            }
            val cachedDetail = withContext(Dispatchers.IO) {
                container.apiCache.getDetail(galleryId).value
            }
            if (localRecord != null && localRecord.isComplete) {
                val base = cachedDetail?.takeIf { it.pages.isNotEmpty() }
                    ?: container.database.getGalleryById(galleryId)?.takeIf { it.pages.isNotEmpty() }
                    ?: localRecord.localGalleryItem?.detail
                if (base != null) {
                    return@runCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(base, localRecord)
                }
            }
            val baseDetail = cachedDetail?.takeIf { it.pages.isNotEmpty() }
                ?: container.database.getGalleryById(galleryId)?.takeIf { it.pages.isNotEmpty() }
                ?: runCatching {
                    container.api.fetchGalleryDetail(galleryId, includeRelatedAndFav = false).also { fetched ->
                        withContext(Dispatchers.IO) { container.apiCache.putDetail(fetched) }
                    }
                }.getOrElse { err ->
                    localRecord?.localGalleryItem?.detail ?: throw err
                }
            if (localRecord != null) {
                LocalLibraryIndex.mergeLocalPagesIntoDetail(baseDetail, localRecord)
            } else {
                baseDetail
            }
        }
        loaded.onSuccess { d ->
            detail = d
            loading = false
            val dbResume = container.database.getResumePage(d.id)
            bookmarkedPage = dbResume
            val clamped = (startPageOneBased - 1).coerceIn(0, (d.pages.size - 1).coerceAtLeast(0))
            currentPageZero = clamped
            resumeSession = ResumeProgressPolicy.initialSession(
                savedResumePage = dbResume,
                openedPage = clamped + 1,
                startInProtectedJump = protectedJump
            )
            hudState = hudMachine.reset(isWebtoon = isWebtoon, startsInTopSpacer = clamped == 0)
            container.chapterPreloadManager.onEnterReader(d.id, d, clamped + 1)
            if (d.id > 0) {
                container.database.upsertGalleryAndAddHistory(
                    detail = d,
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
        val activity = context.findActivity()
        if (activity != null && settings.disableLock) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(hudState.immersiveSystemBars) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hudState.immersiveSystemBars) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val activity = context.findActivity()
            if (activity != null) {
                WindowCompat.getInsetsController(activity.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
            val d = detail
            val session = resumeSession
            if (d != null && d.id > 0) {
                container.chapterPreloadManager.onLeaveReader(d.id)
                if (session != null) {
                    val savePage = ResumeProgressPolicy.resolveFinalResumeOnExit(session)
                        .coerceIn(1, d.pages.size.coerceAtLeast(1))
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = savePage)
                    container.persistResumePageAsync(d.id, savePage)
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
        if (d.id > 0 && !isScrubbing) {
            val decision = ResumeProgressPolicy.evaluateInReaderPageChange(
                state = session,
                newPage = newPageOneBased,
                isExplicitBookmark = false,
                isUserScrubbing = false
            )
            resumeSession = decision.nextState
            if (decision is ResumeUpdateDecision.CommitNewResume) {
                bookmarkedPage = decision.newResumePage
                container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = decision.newResumePage)
                delay(450L)
                container.database.setResumePage(d.id, decision.newResumePage)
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
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { firstIdx ->
                val pageIdx = if (isWebtoon) (firstIdx - 1).coerceAtLeast(0) else firstIdx
                currentPageZero = pageIdx.coerceIn(0, pages.lastIndex)
            }
    }

    LaunchedEffect(listState, isWebtoon, pages.size) {
        if (!isWebtoon || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            val dragging = listState.isScrollInProgress
            val inSpacer = ReaderHudScrollStateMachine.isInTopSpacerZone(
                firstVisibleIndex = firstIdx,
                firstVisibleScrollOffsetPx = firstOffset,
                measuredTopBarHeightPx = measuredTopBarPx
            )
            val pastThreshold = dragging && firstOffset > 20
            (if (inSpacer) 1 else 0) or
                (if (dragging) 2 else 0) or
                (if (pastThreshold) 4 else 0)
        }.distinctUntilChanged().collect { flags ->
            val inSpacer = (flags and 1) != 0
            val dragging = (flags and 2) != 0
            val pastThreshold = (flags and 4) != 0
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

    LaunchedEffect(volumeKeyEvents, settings.volumeOverride, settings.volumeSide, pages.size) {
        volumeKeyEvents.collect { keyCode ->
            if (!settings.volumeOverride || pages.isEmpty()) return@collect
            val forward = if (settings.volumeSide) {
                keyCode == KeyEvent.KEYCODE_VOLUME_UP
            } else {
                keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            }
            val next = if (forward) currentPageZero + 1 else currentPageZero - 1
            jumpToPageZero(next)
        }
    }

    val initialScale = (settings.defaultZoomPercent / 100f).coerceIn(1f, 4f)
    val readerBg = if (fluent.isAmoled) Color.Black else fluent.canvas
    val topBarHeightDp = with(density) { measuredTopBarPx.toDp() }.coerceAtLeast(64.dp)

    fun exitReaderCleanly() {
        val activity = context.findActivity()
        if (activity != null) {
            WindowCompat.getInsetsController(activity.window, view)
                .show(WindowInsetsCompat.Type.systemBars())
        }
        onBack()
    }

    BackHandler(onBack = ::exitReaderCleanly)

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
                    onAction = ::exitReaderCleanly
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
                        if (size.height > 0 && kotlin.math.abs(size.height - measuredTopBarPx) > 2) {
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
                        iconRes = R.drawable.ic_arrow_back,
                        contentDescription = "Back",
                        onClick = ::exitReaderCleanly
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
                            modifier = Modifier.combinedClickable(
                                onClick = {},
                                onLongClick = {
                                    ClipboardFeedbackHelper.copyWithFeedback(
                                        context = context,
                                        haptic = haptic,
                                        statusFeedback = container.statusFeedback,
                                        label = "Gallery Title",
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
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            ClipboardFeedbackHelper.copyWithFeedback(
                                                context = context,
                                                haptic = haptic,
                                                statusFeedback = container.statusFeedback,
                                                label = "Creator",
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
                        iconRes = if (isCurrentBookmarked) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border,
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
                            scope.launch {
                                container.database.setResumePage(detail?.id ?: galleryId, p)
                            }
                            container.statusFeedback.show("Bookmarked page $p")
                        }
                    )
                    Box {
                        val modeIcon = when (settings.readingMode) {
                            ReadingMode.PAGED -> Icons.Rounded.ViewCarousel
                            ReadingMode.VERTICAL -> Icons.Rounded.ViewDay
                            ReadingMode.WEBTOON -> Icons.Rounded.ViewStream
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
        val saveDestinationLabel = when (settings.savedImageMode) {
            SavedImageConfig.Destination.PUBLIC_GALLERY -> SavedImageConfig.PUBLIC_DISPLAY_LABEL
            SavedImageConfig.Destination.CUSTOM_SAF -> settings.savedImageTreeLabel.ifBlank { "Custom folder" }
            SavedImageConfig.Destination.APP_PRIVATE -> SavedImageConfig.PRIVATE_DISPLAY_LABEL
        }
        val resolvedLocalFile = container.localLibraryIndex.getPageFile(
            activeGalleryId,
            activeTarget.page.index + 1
        )
        ReaderPageActionSheet(
            container = container,
            target = activeTarget,
            resolvedLocalFile = resolvedLocalFile,
            totalPages = totalPages,
            saveDestinationLabel = saveDestinationLabel,
            onDismiss = { actionSheetTarget = null },
            onSavePage = {
                val pageToSave = activeTarget.page
                actionSheetTarget = null
                scope.launch {
                    when (val res = container.pageImageSaver.savePage(activeGalleryId, pageToSave, resolvedLocalFile)) {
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
                    val prepared = container.pageImageSaver.prepareShareFile(activeGalleryId, pageToShare, resolvedLocalFile)
                    if (prepared != null) {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = prepared.mimeType
                            putExtra(Intent.EXTRA_STREAM, prepared.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share page"))
                    } else {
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
    resolvedLocalFile: File?,
    totalPages: Int,
    saveDestinationLabel: String,
    onDismiss: () -> Unit,
    onSavePage: () -> Unit,
    onSharePage: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sourceResolution by remember(target.page, resolvedLocalFile) { mutableStateOf<PageSourceResolution?>(null) }

    LaunchedEffect(target.page, resolvedLocalFile) {
        sourceResolution = container.pageImageSaver.inspectPageSource(target.page, resolvedLocalFile)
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
                iconRes = R.drawable.ic_save,
                title = "Save Page",
                subtitle = "Save to $saveDestinationLabel",
                enabled = target.isReady,
                onClick = onSavePage
            )

            ReaderPageSheetActionRow(
                iconRes = R.drawable.ic_share,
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
    iconRes: Int,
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
                                iconRes = R.drawable.ic_keyboard_arrow_left,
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
                                iconRes = R.drawable.ic_keyboard_arrow_right,
                                contentDescription = "Next page",
                                enabled = currentPageOneBased < totalPages,
                                onClick = onNextPage
                            )
                            FluentIconButton(
                                iconRes = R.drawable.ic_meta_eye_off,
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
                            painter = painterResource(R.drawable.ic_meta_eye),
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
