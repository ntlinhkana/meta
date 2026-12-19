package com.kana.meta.ui.screens.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.snap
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalWindowInfo
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.policy.CornerPillReadoutMode
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.LocalAdaptiveScanRescueEnabled
import com.kana.meta.core.policy.LocalDisplayAdjustmentParams
import com.kana.meta.core.policy.LocalPageColorFilter
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderLocationState
import com.kana.meta.core.policy.ReaderLocationTracker
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderVirtualSlot
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SpreadSliceHalf
import com.kana.meta.platform.TransportKind
import com.kana.meta.data.prefs.GalleryReaderOverride
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.platform.PlatformScreenBrightness
import com.kana.meta.platform.PlatformTime
import com.kana.meta.ui.components.ChangePageSheet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.data.storage.SaveImageResult
import com.kana.meta.platform.PlatformBackHandler
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformScreenKeeper
import com.kana.meta.platform.PlatformSystemChrome
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_arrow_back
import com.kana.meta.resources.ic_meta_eye
import com.kana.meta.resources.ic_meta_eye_off
import com.kana.meta.resources.ic_save
import com.kana.meta.resources.ic_share
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.GalleryNotesAndBookmarksSheet
import com.kana.meta.ui.components.LucianBookmarkRibbonButton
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
    onBack: () -> Unit,
    onReadGalleryNow: (GallerySummary) -> Unit = {},
    onOpenGalleryDetail: (GallerySummary) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = com.kana.meta.ui.theme.LocalReduceMotion.current
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val overridesMap by container.readerOverridesStore.overrides.collectAsState()
    val transport by container.networkMonitor.transport.collectAsState()
    val favoritesRev by container.favoritesRevision.collectAsState()
    val statusRev by container.statusRevision.collectAsState()
    val incognitoActive by container.incognitoActive.collectAsState()
    val annotationsByKey by container.notesAndBookmarksStore.annotationsByKey.collectAsState()

    val cachedInitial = remember(galleryId, localPath) {
        container.galleryDetailCache.get(galleryId)?.detail?.takeIf { d ->
            localPath.isNullOrBlank() || d.localFolderPath == localPath
        }
    }
    var detail by remember(galleryId, localPath) { mutableStateOf(cachedInitial) }
    var loading by remember(galleryId, localPath) { mutableStateOf(cachedInitial == null) }
    var errorMessage by remember(galleryId, localPath) { mutableStateOf<String?>(null) }
    var currentPageZero by rememberSaveable(galleryId, localPath, startPageOneBased) {
        mutableIntStateOf((startPageOneBased - 1).coerceAtLeast(0))
    }
    var hasInitializedStartPage by rememberSaveable(galleryId, localPath, startPageOneBased) {
        mutableStateOf(cachedInitial != null)
    }
    val readerSessionToken = remember(galleryId, localPath) { container.claimReaderSession() }
    var locationState by remember(galleryId, localPath) { mutableStateOf(ReaderLocationState()) }
    var cornerReadoutMode by remember { mutableStateOf(CornerPillReadoutMode.PAGE_FRACTION) }
    var scrubSpeedRatio by remember { mutableFloatStateOf(1f) }
    var scrubOriginPageOneBased by remember(galleryId, localPath) { mutableStateOf<Int?>(null) }
    var liveClockText by remember { mutableStateOf(ReaderLocationTracker.currentClockText()) }
    var showJumpToPageSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }
    var pendingExitTapAtMs by remember { mutableStateOf(0L) }
    var confirmExitHintVisible by remember { mutableStateOf(false) }
    var isWebtoonZoomed by remember(galleryId, localPath) { mutableStateOf(false) }
    var bookmarkedPage by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var resumeSession by remember(galleryId, localPath) { mutableStateOf<ResumeSessionState?>(null) }
    var isScrubbing by remember { mutableStateOf(false) }
    var readingModeMenuExpanded by remember { mutableStateOf(false) }
    var actionSheetTarget by remember { mutableStateOf<LongPressedPageTarget?>(null) }
    var visualStudioVisible by remember(galleryId, localPath) { mutableStateOf(false) }
    var autoScrollActive by remember(galleryId, localPath) { mutableStateOf(false) }
    var isUserTouchingCanvas by remember(galleryId, localPath) { mutableStateOf(false) }
    var tapZonePreviewVisible by remember(galleryId, localPath) { mutableStateOf(false) }
    var currentSliceHalf by remember(galleryId, localPath) { mutableStateOf<SpreadSliceHalf?>(null) }
    val rawCropByPage = remember(galleryId, localPath) { mutableStateMapOf<Int, PageCropMetrics>() }

    var continuityFavorited by remember(galleryId, localPath) { mutableStateOf(false) }
    var continuityCompleted by remember(galleryId, localPath) { mutableStateOf(false) }
    var prevPartCandidate by remember(galleryId, localPath) { mutableStateOf<GallerySummary?>(null) }
    var prevPartNumber by remember(galleryId, localPath) { mutableStateOf<Int?>(null) }
    var nextPartCandidate by remember(galleryId, localPath) { mutableStateOf<GallerySummary?>(null) }
    var nextPartNumber by remember(galleryId, localPath) { mutableStateOf<Int?>(null) }
    var similarInLibrary by remember(galleryId, localPath) { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var continuityLocalCovers by remember(galleryId, localPath) { mutableStateOf<Map<Int, String>>(emptyMap()) }

    val hudMachine = remember { ReaderHudScrollStateMachine() }
    var hudState by remember { mutableStateOf(hudMachine.state) }
    var measuredTopBarPx by remember { mutableIntStateOf(0) }
    val dataUsageType = remember(settings.wifiUsage, settings.mobileUsage, transport) {
        container.networkMonitor.currentDataUsagePolicy()
    }

    val pages = remember(detail) { detail?.pages.orEmpty().distinctBy { it.index } }
    val totalPages = pages.size.coerceAtLeast(1)
    val activeGalleryIdForOverride = detail?.id ?: galleryId
    val activeLocalPathForNotes = detail?.localFolderPath ?: localPath
    val activeAnnotation = remember(activeGalleryIdForOverride, activeLocalPathForNotes, annotationsByKey) {
        GalleryNotesAndBookmarksStore.canonicalKey(activeGalleryIdForOverride, activeLocalPathForNotes)
            ?.let { annotationsByKey[it] }
    }
    val namedBookmarkPages = remember(activeAnnotation) {
        activeAnnotation?.bookmarks?.map { it.pageOneBased }.orEmpty()
    }
    var lastReaderInteractionMs by remember(galleryId, localPath) {
        mutableStateOf(PlatformTime.elapsedRealtimeMillis())
    }
    var lastObservedAnalyticsPage by remember(galleryId, localPath) { mutableIntStateOf(-1) }

    LaunchedEffect(activeGalleryIdForOverride, activeLocalPathForNotes, pages.isNotEmpty()) {
        if (pages.isNotEmpty()) {
            container.readingAnalyticsStore.recordSessionOpened(incognito = container.incognitoActive.value)
            if (!container.incognitoActive.value) {
                container.settingsStore.setLastReadTarget(activeGalleryIdForOverride, activeLocalPathForNotes)
            }
        }
    }

    LaunchedEffect(isUserTouchingCanvas, currentPageZero, autoScrollActive) {
        lastReaderInteractionMs = PlatformTime.elapsedRealtimeMillis()
    }

    LaunchedEffect(incognitoActive) {
        if (incognitoActive) return@LaunchedEffect
        while (!incognitoActive) {
            delay(5000L)
            val idleMs = PlatformTime.elapsedRealtimeMillis() - lastReaderInteractionMs
            if (idleMs <= 45_000L || autoScrollActive || isUserTouchingCanvas) {
                container.readingAnalyticsStore.recordActiveDelta(
                    deltaSeconds = 5L,
                    deltaPagesTurned = 0,
                    incognito = container.incognitoActive.value
                )
            }
        }
    }
    val galleryOverride = if (activeGalleryIdForOverride > 0) overridesMap[activeGalleryIdForOverride] else null
    val autoDetectedWebtoon = remember(pages, settings.readerAutoWebtoonDetect) {
        settings.readerAutoWebtoonDetect && ReaderVisualPolicy.shouldAutoDetectWebtoon(pages)
    }
    val effectiveReadingMode = galleryOverride?.readingMode ?: if (
        autoDetectedWebtoon && settings.readingMode == ReadingMode.PAGED
    ) {
        ReadingMode.WEBTOON
    } else {
        settings.readingMode
    }
    val effectiveUseRtl = galleryOverride?.useRtl ?: settings.useRtl
    val effectiveAutoCrop = galleryOverride?.autoCropBorders ?: settings.readerAutoCropBorders
    val effectiveSpreadMode = galleryOverride?.spreadMode ?: settings.readerSpreadMode
    val effectiveCoverSingle = galleryOverride?.coverSingleInSpread ?: settings.readerSpreadCoverSingle
    val globalDisplayParams = settings.readerDisplayParams
    val effectiveDisplayParams = remember(galleryOverride, globalDisplayParams) {
        if (galleryOverride == null) {
            globalDisplayParams
        } else {
            DisplayAdjustmentParams(
                colorPreset = galleryOverride.colorPreset ?: globalDisplayParams.colorPreset,
                customFilterArgb = galleryOverride.customFilterArgb ?: globalDisplayParams.customFilterArgb,
                brightnessLevel = galleryOverride.brightnessLevel ?: globalDisplayParams.brightnessLevel,
                contrast = galleryOverride.contrast ?: globalDisplayParams.contrast,
                saturation = galleryOverride.saturation ?: globalDisplayParams.saturation,
                warmth = galleryOverride.warmth ?: globalDisplayParams.warmth,
                backgroundMode = galleryOverride.backgroundMode ?: globalDisplayParams.backgroundMode
            )
        }
    }

    val isWebtoon = effectiveReadingMode == ReadingMode.WEBTOON
    val isVertical = effectiveReadingMode == ReadingMode.VERTICAL
    val isListMode = isWebtoon || isVertical

    val isLandscapeViewport = windowSize.width > windowSize.height && windowSize.width > 0
    val widePageIndices by remember(pages, effectiveSpreadMode) {
        derivedStateOf {
            if (effectiveSpreadMode == ReaderSpreadMode.SINGLE || pages.isEmpty()) {
                emptySet()
            } else {
                val out = HashSet<Int>()
                for (p in pages) {
                    val cropWide = rawCropByPage[p.index]?.isWideSpread == true
                    val dimWide = p.width > 0 && p.height > 0 && p.width.toFloat() / p.height.toFloat() >= 1.15f
                    if (cropWide || dimWide) out.add(p.index)
                }
                out
            }
        }
    }
    val virtualSlots = remember(
        pages,
        effectiveSpreadMode,
        isLandscapeViewport,
        effectiveCoverSingle,
        effectiveUseRtl,
        widePageIndices,
        isListMode
    ) {
        if (isListMode || pages.isEmpty()) {
            emptyList()
        } else {
            ReaderVisualPolicy.buildVirtualSlots(
                pages = pages,
                spreadMode = effectiveSpreadMode,
                isLandscapeViewport = isLandscapeViewport,
                coverAsSingle = effectiveCoverSingle,
                useRtl = effectiveUseRtl,
                widePageFlags = widePageIndices,
                appendContinuitySlot = true
            )
        }
    }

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
            if (!hasInitializedStartPage) {
                currentPageZero = clamped
                hasInitializedStartPage = true
            }
            val activePageZero = currentPageZero.coerceIn(0, (d.pages.size - 1).coerceAtLeast(0))
            resumeSession = ResumeProgressPolicy.initialSession(
                savedResumePage = dbResume,
                openedPage = activePageZero + 1,
                startInProtectedJump = protectedJump
            )
            hudState = hudMachine.reset(isWebtoon = isWebtoon, startsInTopSpacer = activePageZero == 0)
            if (container.isCurrentReaderSession(readerSessionToken)) {
                container.registerActiveReaderPage(d.id, activePageZero + 1)
                if (d.id > 0) {
                    container.downloadRepository.prioritizeActiveReaderPage(d.id, activePageZero)
                }
            }
            container.chapterPreloadManager.onEnterReader(d.id, d, activePageZero + 1)
            if (d.id > 0) {
                container.database.upsertGalleryAndRecordHistory(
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
        PlatformScreenKeeper.setKeepScreenOn(settings.disableLock)
        onDispose {
            PlatformScreenKeeper.setKeepScreenOn(false)
        }
    }

    LaunchedEffect(hudState.immersiveSystemBars) {
        PlatformSystemChrome.setImmersiveStatusBar(hudState.immersiveSystemBars)
    }

    LaunchedEffect(confirmExitHintVisible) {
        if (confirmExitHintVisible) {
            delay(1800L)
            confirmExitHintVisible = false
        }
    }

    LaunchedEffect(cornerReadoutMode) {
        if (cornerReadoutMode == CornerPillReadoutMode.PAGE_AND_CLOCK) {
            while (true) {
                liveClockText = ReaderLocationTracker.currentClockText()
                delay(30_000L)
            }
        }
    }

    LaunchedEffect(effectiveDisplayParams.brightnessLevel, readerSessionToken) {
        if (container.isCurrentReaderSession(readerSessionToken)) {
            PlatformScreenBrightness.setOverrideBrightness(
                ReaderVisualPolicy.resolveWindowBrightnessOverride(effectiveDisplayParams.brightnessLevel)
            )
        }
    }

    LaunchedEffect(tapZonePreviewVisible) {
        if (tapZonePreviewVisible) {
            delay(2200L)
            tapZonePreviewVisible = false
        }
    }

    LaunchedEffect(detail, favoritesRev, statusRev) {
        val d = detail ?: return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            val badges = if (d.id > 0) container.database.loadGalleryBadges(d.id) else null
            val fav = badges?.isFavorite ?: d.onlineFavorite
            val comp = badges?.currentStatus?.name?.equals("Completed", ignoreCase = true) == true
            val localItems = container.localLibraryIndex.items.value
            val localRecs = container.gallerySearchIndex.recommendFromLocalLibrary(
                anchorDetail = d,
                localItems = localItems,
                preferredTitle = settings.titleType,
                maxSeries = 6,
                maxSimilar = 6
            )
            val cachedOnline = if (d.id > 0) {
                container.relatedBlendedRepository.getCachedExpandedOnlineForGallery(d.id)
            } else {
                emptyList()
            }
            val mergedCandidates = (localRecs.seriesInLibrary + localRecs.similarInLibrary + cachedOnline)
                .distinctBy { if (it.id > 0) "id:${it.id}" else "p:${it.localFolderPath}" }
            val offlineIds = localItems.mapNotNullTo(HashSet()) { it.id.takeIf { gid -> gid > 0 } }
            val adj = ReaderVisualPolicy.detectAdjacentSeriesParts(
                anchor = d,
                candidates = mergedCandidates,
                preferredLanguage = settings.feedLanguage,
                offlineIds = offlineIds
            )
            val excludeIds = HashSet<Int>().apply {
                if (adj.previousPart != null && adj.previousPart.id > 0) add(adj.previousPart.id)
                if (adj.nextPart != null && adj.nextPart.id > 0) add(adj.nextPart.id)
            }
            val similar = (localRecs.similarInLibrary + localRecs.seriesInLibrary)
                .filter { cand -> cand.id !in excludeIds && cand.id != d.id }
                .distinctBy { if (it.id > 0) "id:${it.id}" else "p:${it.localFolderPath}" }
                .take(6)
            val coverMap = HashMap<Int, String>()
            for (item in localItems) {
                if (item.id > 0) {
                    val coverPath = container.localLibraryIndex.getCoverPath(item.id)?.toString()
                    if (!coverPath.isNullOrBlank()) coverMap[item.id] = coverPath
                }
            }
            Triple(
                fav to comp,
                adj,
                similar to coverMap
            )
        }
        continuityFavorited = loaded.first.first
        continuityCompleted = loaded.first.second
        prevPartCandidate = loaded.second.previousPart
        prevPartNumber = loaded.second.previousPartNumber
        nextPartCandidate = loaded.second.nextPart
        nextPartNumber = loaded.second.nextPartNumber
        similarInLibrary = loaded.third.first
        continuityLocalCovers = loaded.third.second
    }

    val isOfflineLocalSession = !activeLocalPathForNotes.isNullOrBlank() || detail?.isLocal == true
    DisposableEffect(container, readerSessionToken, isOfflineLocalSession) {
        container.cloudflareBridge.setOfflineReaderSessionActive(readerSessionToken, isOfflineLocalSession)
        onDispose {
            container.cloudflareBridge.setOfflineReaderSessionActive(readerSessionToken, false)
        }
    }

    DisposableEffect(galleryId, localPath, readerSessionToken) {
        container.onReaderSessionEntered()
        onDispose {
            container.onReaderSessionExited()
            if (container.isCurrentReaderSession(readerSessionToken)) {
                PlatformSystemChrome.setImmersiveStatusBar(false)
                PlatformScreenKeeper.setKeepScreenOn(false)
                PlatformScreenBrightness.setOverrideBrightness(null)
                container.clearActiveReaderPageIfSession(readerSessionToken)
            }
            val d = detail
            val session = resumeSession
            if (d != null && session != null && !container.incognitoActive.value) {
                if (d.id > 0) {
                    container.chapterPreloadManager.onLeaveReader(d.id)
                    container.downloadRepository.clearActiveReaderPagePriority(d.id)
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
            } else if (d != null && d.id > 0) {
                container.chapterPreloadManager.onLeaveReader(d.id)
                container.downloadRepository.clearActiveReaderPagePriority(d.id)
            }
        }
    }

    val pagerState = rememberPagerState(
        initialPage = if (virtualSlots.isNotEmpty()) {
            ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, currentPageZero, currentSliceHalf)
        } else {
            currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        },
        pageCount = {
            if (isListMode || pages.isEmpty()) pages.size.coerceAtLeast(1) else virtualSlots.size.coerceAtLeast(1)
        }
    )
    val webtoonListState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    )
    val verticalListState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    )
    val listState = if (isWebtoon) webtoonListState else verticalListState

    LaunchedEffect(pages.size, startPageOneBased, isListMode) {
        if (pages.isEmpty()) return@LaunchedEffect
        val target = currentPageZero.coerceIn(0, pages.lastIndex)
        if (isListMode) {
            listState.scrollToItem(if (isWebtoon) target + 1 else target)
        } else if (virtualSlots.isNotEmpty()) {
            val targetSlot = ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, target, currentSliceHalf)
            pagerState.scrollToPage(targetSlot)
        } else {
            pagerState.scrollToPage(target)
        }
    }

    val settledLayoutSignature = Triple(effectiveSpreadMode, effectiveCoverSingle, effectiveUseRtl)
    LaunchedEffect(settledLayoutSignature, isLandscapeViewport, virtualSlots.size, isListMode) {
        if (isListMode || virtualSlots.isEmpty()) return@LaunchedEffect
        val targetSlot = ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, currentPageZero, currentSliceHalf)
        if (pagerState.currentPage != targetSlot) {
            pagerState.scrollToPage(targetSlot)
        }
    }

    LaunchedEffect(
        autoScrollActive,
        isListMode,
        isUserTouchingCanvas,
        visualStudioVisible,
        showJumpToPageSheet,
        actionSheetTarget,
        isScrubbing,
        settings.readerAutoScrollSpeedDp
    ) {
        if (!autoScrollActive || !isListMode || isUserTouchingCanvas || visualStudioVisible ||
            showJumpToPageSheet || actionSheetTarget != null || isScrubbing
        ) {
            return@LaunchedEffect
        }
        val pxPerSec = with(density) { settings.readerAutoScrollSpeedDp.dp.toPx() }
        var lastFrameNs = 0L
        while (autoScrollActive) {
            val frameNs = withFrameNanos { it }
            if (lastFrameNs != 0L) {
                val dtSec = ((frameNs - lastFrameNs).coerceIn(0L, 50_000_000L)) / 1_000_000_000f
                if (dtSec > 0f) {
                    val consumed = listState.dispatchRawDelta(pxPerSec * dtSec)
                    if (!listState.canScrollForward && consumed < 0.05f) {
                        autoScrollActive = false
                        break
                    }
                }
            }
            lastFrameNs = frameNs
        }
    }

    LaunchedEffect(currentPageZero, pages.size, isScrubbing) {
        val d = detail ?: return@LaunchedEffect
        if (pages.isEmpty()) return@LaunchedEffect
        if (!isScrubbing && lastObservedAnalyticsPage >= 0 && currentPageZero != lastObservedAnalyticsPage) {
            val stepCount = abs(currentPageZero - lastObservedAnalyticsPage).coerceIn(1, 4)
            val completedId = if (currentPageZero >= pages.lastIndex && d.id > 0) d.id else 0
            container.readingAnalyticsStore.recordActiveDelta(
                deltaSeconds = 0L,
                deltaPagesTurned = stepCount,
                completedGalleryId = completedId,
                incognito = container.incognitoActive.value
            )
        }
        lastObservedAnalyticsPage = currentPageZero
        val newPageOneBased = (currentPageZero + 1).coerceIn(1, pages.size)
        if (!isScrubbing) {
            container.chapterPreloadManager.onPageChanged(d.id, newPageOneBased)
            if (d.id > 0 && container.isCurrentReaderSession(readerSessionToken)) {
                container.downloadRepository.prioritizeActiveReaderPage(d.id, currentPageZero)
            }
        }
        val session = resumeSession ?: return@LaunchedEffect
        if (!isScrubbing) {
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
            if (decision is ResumeUpdateDecision.CommitNewResume && !container.incognitoActive.value) {
                bookmarkedPage = decision.newResumePage
                if (d.id > 0) {
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = decision.newResumePage)
                    delay(240L)
                    if (!container.incognitoActive.value) {
                        container.database.setResumePage(d.id, decision.newResumePage)
                    }
                } else {
                    val archPath = d.localFolderPath ?: localPath
                    if (!archPath.isNullOrBlank()) {
                        delay(240L)
                        if (!container.incognitoActive.value) {
                            container.archiveResumeStore.setResumePage(archPath, decision.newResumePage)
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(pagerState, isListMode, pages.size, virtualSlots) {
        if (isListMode || pages.isEmpty() || virtualSlots.isEmpty()) return@LaunchedEffect
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { slotIdx ->
                val slot = virtualSlots.getOrNull(slotIdx)
                when (slot) {
                    is ReaderVirtualSlot.Single -> {
                        currentPageZero = slot.page.index.coerceIn(0, pages.lastIndex)
                        currentSliceHalf = slot.sliceHalf
                    }
                    is ReaderVirtualSlot.DoublePair -> {
                        currentPageZero = slot.firstPage.index.coerceIn(0, pages.lastIndex)
                        currentSliceHalf = null
                    }
                    ReaderVirtualSlot.EndContinuity, null -> {
                        currentPageZero = pages.lastIndex
                        currentSliceHalf = null
                    }
                }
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

    fun jumpToPageZero(targetZero: Int, animate: Boolean = true, recordInUndoStack: Boolean = false) {
        if (pages.isEmpty()) return
        val prevOneBased = currentPageZero + 1
        val clamped = targetZero.coerceIn(0, pages.lastIndex)
        if (recordInUndoStack) {
            locationState = ReaderLocationTracker.recordJump(
                state = locationState,
                fromPageOneBased = prevOneBased,
                toPageOneBased = clamped + 1,
                totalPages = pages.size
            )
        }
        currentPageZero = clamped
        scope.launch {
            if (isListMode) {
                listState.scrollToItem(if (isWebtoon) clamped + 1 else clamped)
            } else {
                val targetSlot = if (virtualSlots.isNotEmpty()) {
                    ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, clamped, null)
                } else {
                    clamped
                }
                if (animate) {
                    pagerState.animateScrollToPage(targetSlot)
                } else {
                    pagerState.scrollToPage(targetSlot)
                }
            }
        }
    }

    val initialScale = (settings.defaultZoomPercent / 100f).coerceIn(1f, 4f)
    val pageColorFilter = remember(effectiveDisplayParams) {
        ReaderVisualPolicy.buildDisplayColorFilter(effectiveDisplayParams)
    }
    val detectedBgArgb = rawCropByPage[currentPageZero]?.bgArgb
    val targetCanvasBg = ReaderVisualPolicy.resolveCanvasBackground(
        mode = effectiveDisplayParams.backgroundMode,
        isAmoledTheme = fluent.isAmoled,
        themeCanvas = fluent.canvas,
        detectedPageBgArgb = detectedBgArgb
    )
    val animatedCanvasBg by animateColorAsState(
        targetValue = targetCanvasBg,
        animationSpec = if (reduceMotion) snap() else tween(220),
        label = "reader_canvas_bg"
    )
    val subZeroDimAlpha = ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(effectiveDisplayParams.brightnessLevel)
    val topBarHeightDp = with(density) { measuredTopBarPx.toDp() }.coerceAtLeast(64.dp)

    fun toggleContinuityFavorite() {
        val d = detail ?: return
        val next = !continuityFavorited
        continuityFavorited = next
        val updated = d.copy(onlineFavorite = next)
        detail = updated
        if (d.id > 0) {
            container.galleryDetailCache.updateBadges(galleryId = d.id, isFavorite = next)
            scope.launch {
                if (next) container.database.addFavorite(updated) else container.database.removeFavorite(d.id)
                if (!updated.isLocal) {
                    withContext(Dispatchers.IO) { container.apiCache.putDetail(updated) }
                }
                container.notifyFavoritesChanged()
                if (container.loginManager.accountState.value.canSyncFavorites) {
                    runCatching { container.api.setOnlineFavorite(d.id, next) }
                }
            }
        }
        container.statusFeedback.show(if (next) "Added to Favorites" else "Removed from Favorites")
    }

    fun toggleContinuityCompleted() {
        val d = detail ?: return
        if (d.id <= 0) return
        val next = !continuityCompleted
        continuityCompleted = next
        val targetStatus = if (next) ReadingStatus("Completed", 0xFF2E7D32.toInt()) else null
        container.galleryDetailCache.updateBadges(
            galleryId = d.id,
            readingStatus = targetStatus,
            updateStatus = true
        )
        scope.launch {
            container.database.setGalleryStatus(d, targetStatus)
            container.notifyStatusChanged()
        }
        container.statusFeedback.show(if (next) "Marked Completed" else "Cleared Completed status")
    }

    fun saveOrUpdateGalleryOverride(transform: (GalleryReaderOverride) -> GalleryReaderOverride) {
        val aid = detail?.id ?: galleryId
        if (aid <= 0) return
        val cur = container.readerOverridesStore.getForGallery(aid) ?: GalleryReaderOverride(galleryId = aid)
        container.readerOverridesStore.upsert(transform(cur))
    }

    PlatformBackHandler(onBack = {
        if (visualStudioVisible) {
            visualStudioVisible = false
            return@PlatformBackHandler
        }
        if (readingModeMenuExpanded) {
            readingModeMenuExpanded = false
            return@PlatformBackHandler
        }
        if (!settings.readerConfirmExitOnBack || (errorMessage != null && pages.isEmpty())) {
            onBack()
            return@PlatformBackHandler
        }
        val now = PlatformTime.elapsedRealtimeMillis()
        if (confirmExitHintVisible || (now - pendingExitTapAtMs) <= 1800L) {
            confirmExitHintVisible = false
            onBack()
        } else {
            pendingExitTapAtMs = now
            confirmExitHintVisible = true
        }
    })

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind { drawRect(animatedCanvasBg) }
            .then(if (settings.readerBleedCutout) Modifier else Modifier.displayCutoutPadding())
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
                val cropStabilizedMap = remember(rawCropByPage.size, effectiveAutoCrop, isWebtoon) {
                    if (!effectiveAutoCrop) {
                        emptyMap()
                    } else {
                        val m = HashMap<Int, PageCropMetrics>(rawCropByPage.size * 2)
                        for (k in rawCropByPage.keys) {
                            container.readerCropRepository.stabilizeForPage(
                                pageIndex = k,
                                rawByPageIndex = rawCropByPage,
                                stabilizeVertical = !isWebtoon
                            )?.let { m[k] = it }
                        }
                        m
                    }
                }
                CompositionLocalProvider(
                    LocalPageColorFilter provides pageColorFilter,
                    LocalAdaptiveScanRescueEnabled provides (effectiveDisplayParams.colorPreset == ReaderColorPreset.SCAN_RESCUE),
                    LocalDisplayAdjustmentParams provides effectiveDisplayParams
                ) {
                    if (isListMode) {
                        val listContent: @Composable () -> Unit = {
                            LazyColumn(
                                state = listState,
                                userScrollEnabled = !isWebtoonZoomed,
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
                                        externalZoomManaged = isWebtoon,
                                        edgeTapZonesEnabled = settings.edgeTapZones,
                                        readingMode = effectiveReadingMode,
                                        tapZoneLayout = settings.readerTapZoneLayout,
                                        tapInvertMode = settings.readerTapInvertMode,
                                        useRtl = false,
                                        navigateToPan = settings.readerNavigateToPan,
                                        dataUsageType = dataUsageType,
                                        localLibraryIndex = container.localLibraryIndex,
                                        autoCropBorders = effectiveAutoCrop,
                                        cropRepository = container.readerCropRepository,
                                        stabilizedCropMetrics = cropStabilizedMap[pageItem.index],
                                        onRawCropAnalyzed = { pIdx, metrics -> rawCropByPage[pIdx] = metrics },
                                        onUserTouchChanged = { touching -> isUserTouchingCanvas = touching },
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
                                item(key = "reader_continuity_footer", contentType = "reader_continuity") {
                                    ReaderContinuityCard(
                                        galleryTitle = detail?.displayTitle(settings.titleType) ?: "Gallery #$activeGalleryId",
                                        totalPages = pages.size,
                                        isFavorited = continuityFavorited,
                                        isCompletedStatus = continuityCompleted,
                                        nextPartCandidate = nextPartCandidate,
                                        similarInLibrary = similarInLibrary,
                                        localCoverPathsById = continuityLocalCovers,
                                        imageLoader = container.imageLoader,
                                        onToggleFavorite = ::toggleContinuityFavorite,
                                        onToggleCompleted = ::toggleContinuityCompleted,
                                        onReadGalleryNow = onReadGalleryNow,
                                        onOpenGalleryDetail = onOpenGalleryDetail,
                                        onFinishAndExit = onBack,
                                        previousPartCandidate = prevPartCandidate,
                                        previousPartNumber = prevPartNumber,
                                        nextPartNumber = nextPartNumber,
                                        isOnline = transport != TransportKind.OFFLINE,
                                        embeddedInLazyList = true
                                    )
                                }
                            }
                        }
                        if (isWebtoon) {
                            WebtoonZoomContainer(
                                modifier = Modifier.fillMaxSize(),
                                onZoomStateChanged = { zoomed -> isWebtoonZoomed = zoomed },
                                onUserTouchChanged = { touching -> isUserTouchingCanvas = touching }
                            ) {
                                listContent()
                            }
                        } else {
                            listContent()
                        }
                    } else {
                        HorizontalPager(
                            state = pagerState,
                            reverseLayout = effectiveUseRtl,
                            beyondViewportPageCount = settings.offscreenLimit.coerceIn(1, 3),
                            flingBehavior = PagerDefaults.flingBehavior(
                                state = pagerState,
                                pagerSnapDistance = PagerSnapDistance.atMost(1),
                                snapPositionalThreshold = 0.35f
                            ),
                            modifier = Modifier.fillMaxSize()
                        ) { slotIndex ->
                            when (val slot = virtualSlots.getOrNull(slotIndex)) {
                                is ReaderVirtualSlot.DoublePair -> {
                                    val leftPg = if (slot.rtlOrder) slot.secondPage else slot.firstPage
                                    val rightPg = if (slot.rtlOrder) slot.firstPage else slot.secondPage
                                    DoublePairMangaSpread(
                                        galleryId = activeGalleryId,
                                        leftPage = leftPg,
                                        rightPage = rightPg,
                                        imageLoader = container.imageLoader,
                                        dataUsageType = dataUsageType,
                                        localLibraryIndex = container.localLibraryIndex,
                                        autoCropBorders = effectiveAutoCrop,
                                        cropRepository = container.readerCropRepository,
                                        cropMetricsByPage = cropStabilizedMap,
                                        onRawCropAnalyzed = { pIdx, metrics -> rawCropByPage[pIdx] = metrics },
                                        useRtl = effectiveUseRtl,
                                        readingMode = effectiveReadingMode,
                                        tapZoneLayout = settings.readerTapZoneLayout,
                                        tapInvertMode = settings.readerTapInvertMode,
                                        edgeTapZonesEnabled = settings.edgeTapZones,
                                        navigateToPan = settings.readerNavigateToPan,
                                        onTapLeftEdge = {
                                            val curSlot = pagerState.currentPage
                                            val targetSlot = (if (effectiveUseRtl) curSlot + 1 else curSlot - 1)
                                                .coerceIn(0, virtualSlots.lastIndex.coerceAtLeast(0))
                                            scope.launch { pagerState.animateScrollToPage(targetSlot) }
                                        },
                                        onTapRightEdge = {
                                            val curSlot = pagerState.currentPage
                                            val targetSlot = (if (effectiveUseRtl) curSlot - 1 else curSlot + 1)
                                                .coerceIn(0, virtualSlots.lastIndex.coerceAtLeast(0))
                                            scope.launch { pagerState.animateScrollToPage(targetSlot) }
                                        },
                                        onTapCenter = { hudState = hudMachine.onCenterImageTapped() },
                                        onLongPressPage = { targetIdx, isReady, isFailed ->
                                            val targetPage = pages.firstOrNull { it.index == targetIdx } ?: leftPg
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            actionSheetTarget = LongPressedPageTarget(
                                                page = targetPage,
                                                isReady = isReady,
                                                isFailed = isFailed
                                            )
                                        }
                                    )
                                }
                                is ReaderVirtualSlot.EndContinuity -> {
                                    ReaderContinuityCard(
                                        galleryTitle = detail?.displayTitle(settings.titleType) ?: "Gallery #$activeGalleryId",
                                        totalPages = pages.size,
                                        isFavorited = continuityFavorited,
                                        isCompletedStatus = continuityCompleted,
                                        nextPartCandidate = nextPartCandidate,
                                        similarInLibrary = similarInLibrary,
                                        localCoverPathsById = continuityLocalCovers,
                                        imageLoader = container.imageLoader,
                                        onToggleFavorite = ::toggleContinuityFavorite,
                                        onToggleCompleted = ::toggleContinuityCompleted,
                                        onReadGalleryNow = onReadGalleryNow,
                                        onOpenGalleryDetail = onOpenGalleryDetail,
                                        onFinishAndExit = onBack,
                                        previousPartCandidate = prevPartCandidate,
                                        previousPartNumber = prevPartNumber,
                                        nextPartNumber = nextPartNumber,
                                        isOnline = transport != TransportKind.OFFLINE,
                                        embeddedInLazyList = false
                                    )
                                }
                                else -> {
                                    val singleSlot = slot as? ReaderVirtualSlot.Single
                                    val pageItem = singleSlot?.page ?: pages[slotIndex.coerceIn(0, pages.lastIndex)]
                                    ZoomableMangaPage(
                                        galleryId = activeGalleryId,
                                        page = pageItem,
                                        imageLoader = container.imageLoader,
                                        initialScale = initialScale,
                                        inVerticalList = false,
                                        webtoonMode = false,
                                        edgeTapZonesEnabled = settings.edgeTapZones,
                                        readingMode = effectiveReadingMode,
                                        tapZoneLayout = settings.readerTapZoneLayout,
                                        tapInvertMode = settings.readerTapInvertMode,
                                        useRtl = effectiveUseRtl,
                                        navigateToPan = settings.readerNavigateToPan,
                                        dataUsageType = dataUsageType,
                                        localLibraryIndex = container.localLibraryIndex,
                                        autoCropBorders = effectiveAutoCrop,
                                        sliceHalf = singleSlot?.sliceHalf,
                                        cropRepository = container.readerCropRepository,
                                        stabilizedCropMetrics = cropStabilizedMap[pageItem.index],
                                        onRawCropAnalyzed = { pIdx, metrics -> rawCropByPage[pIdx] = metrics },
                                        onTapLeftEdge = {
                                            val curSlot = pagerState.currentPage
                                            val targetSlot = (if (effectiveUseRtl) curSlot + 1 else curSlot - 1)
                                                .coerceIn(0, virtualSlots.lastIndex.coerceAtLeast(0))
                                            scope.launch { pagerState.animateScrollToPage(targetSlot) }
                                        },
                                        onTapRightEdge = {
                                            val curSlot = pagerState.currentPage
                                            val targetSlot = (if (effectiveUseRtl) curSlot - 1 else curSlot + 1)
                                                .coerceIn(0, virtualSlots.lastIndex.coerceAtLeast(0))
                                            scope.launch { pagerState.animateScrollToPage(targetSlot) }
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
                }
            }
        }

        AnimatedVisibility(
            visible = hudState.topBarVisible,
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(170)) + slideInVertically(tween(190)) { -it },
            exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(150)) + slideOutVertically(tween(160)) { -it },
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
                    val isCurrentPinned = locationState.pinnedPageOneBased == currentPageZero + 1
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val p = currentPageZero + 1
                                val updated = ReaderLocationTracker.togglePin(locationState, p, totalPages)
                                locationState = updated
                                container.statusFeedback.show(
                                    if (updated.pinnedPageOneBased == p) "Pinned page $p" else "Reference pin cleared"
                                )
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCurrentPinned) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(1.dp, if (isCurrentPinned) fluent.accent else fluent.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MetaIcons.PushPin,
                                contentDescription = "Toggle reference page pin",
                                tint = if (isCurrentPinned) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    val currentOneBased = (currentPageZero + 1).coerceIn(1, totalPages)
                    val isCurrentBookmarked = currentOneBased in namedBookmarkPages
                    key(currentOneBased) {
                        LucianBookmarkRibbonButton(
                            isSaved = isCurrentBookmarked,
                            compactIconOnly = true,
                            iconSize = 20.dp,
                            onClick = {
                                if (isCurrentBookmarked) {
                                    container.notesAndBookmarksStore.removeBookmark(
                                        activeGalleryIdForOverride,
                                        activeLocalPathForNotes,
                                        currentOneBased
                                    )
                                    container.statusFeedback.show("Removed bookmark on page $currentOneBased")
                                } else {
                                    container.notesAndBookmarksStore.upsertBookmark(
                                        activeGalleryIdForOverride,
                                        activeLocalPathForNotes,
                                        currentOneBased,
                                        ""
                                    )
                                    bookmarkedPage = currentOneBased
                                    resumeSession?.let { cur ->
                                        if (cur.protectedJumpMode) {
                                            val dec = ResumeProgressPolicy.evaluateInReaderPageChange(
                                                state = cur,
                                                newPage = currentOneBased,
                                                isExplicitBookmark = true
                                            )
                                            resumeSession = dec.nextState
                                            val activeId = detail?.id ?: galleryId
                                            if (!container.incognitoActive.value) {
                                                if (activeId > 0) {
                                                    container.registerActiveReaderPage(activeId, currentOneBased)
                                                    container.updateResumePageInMemory(activeId, currentOneBased)
                                                    scope.launch {
                                                        container.database.setResumePage(activeId, currentOneBased)
                                                    }
                                                } else {
                                                    val archPath = detail?.localFolderPath ?: localPath
                                                    if (!archPath.isNullOrBlank()) {
                                                        container.archiveResumeStore.setResumePage(archPath, currentOneBased)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    container.statusFeedback.show("Bookmarked page $currentOneBased (hold for notes)")
                                }
                            },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showNotesSheet = true
                            },
                            contentDescriptionText = if (isCurrentBookmarked) {
                                "Remove bookmark on page $currentOneBased or hold for notes"
                            } else {
                                "Bookmark page $currentOneBased or hold for notes"
                            },
                            modifier = Modifier.size(44.dp)
                        )
                    }
                    Box {
                        val modeIcon = when (effectiveReadingMode) {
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
                                    contentDescription = "Reading mode: ${effectiveReadingMode.displayLabel}",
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
                                            text = "Mode: ${mode.displayLabel}${if (effectiveReadingMode == mode) " ✓" else ""}"
                                        )
                                    },
                                    onClick = {
                                        readingModeMenuExpanded = false
                                        if (galleryOverride != null) {
                                            saveOrUpdateGalleryOverride { it.copy(readingMode = mode) }
                                        } else {
                                            container.settingsStore.setReadingMode(mode)
                                        }
                                    }
                                )
                            }
                        }
                    }
                    val studioHighlight = galleryOverride != null ||
                        !effectiveDisplayParams.isDefaultVisuals ||
                        effectiveAutoCrop ||
                        effectiveSpreadMode != ReaderSpreadMode.SINGLE ||
                        autoScrollActive
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { visualStudioVisible = !visualStudioVisible },
                        shape = RoundedCornerShape(12.dp),
                        color = if (visualStudioVisible || studioHighlight) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(
                            1.dp,
                            if (visualStudioVisible || studioHighlight) fluent.accent else fluent.border
                        )
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MetaIcons.Tune,
                                contentDescription = "Visual Studio",
                                tint = if (visualStudioVisible || studioHighlight) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }

        if (subZeroDimAlpha > 0.005f) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = subZeroDimAlpha))
            )
        }

        TapZonePreviewOverlay(
            visible = tapZonePreviewVisible,
            layout = settings.readerTapZoneLayout,
            useRtl = effectiveUseRtl,
            invertMode = settings.readerTapInvertMode,
            readingMode = effectiveReadingMode
        )

        if (isListMode && autoScrollActive && !visualStudioVisible) {
            AutoScrollFloatingPill(
                active = autoScrollActive,
                speedDpPerSec = settings.readerAutoScrollSpeedDp,
                onToggleActive = { autoScrollActive = !autoScrollActive },
                onStepSpeed = { delta ->
                    container.settingsStore.setReaderAutoScrollSpeedDp(
                        settings.readerAutoScrollSpeedDp + delta
                    )
                },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(start = 16.dp, bottom = 78.dp)
            )
        }

        if (confirmExitHintVisible) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 86.dp),
                shape = RoundedCornerShape(20.dp),
                color = fluent.surfaceElevated.copy(alpha = 0.96f),
                border = BorderStroke(1.dp, fluent.borderStrong),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = "Swipe back again to exit",
                    style = MaterialTheme.typography.labelLarge,
                    color = fluent.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }

        if (pages.isNotEmpty() && (hudState.bottomBarVisible || hudState.cornerPillVisible)) {
            val dockAlign = if (settings.readerLeftHandedControls) {
                Alignment.BottomStart
            } else {
                Alignment.BottomEnd
            }
            val dockHorizontalAlign = if (settings.readerLeftHandedControls) {
                Alignment.Start
            } else {
                Alignment.End
            }
            val curPageOne = currentPageZero + 1
            val cornerReadoutLabel = ReaderLocationTracker.formatCornerPillText(
                mode = cornerReadoutMode,
                currentPageOneBased = curPageOne,
                totalPages = totalPages,
                secondsPerPage = 7.5f,
                clockText = liveClockText
            )

            Column(
                modifier = Modifier
                    .align(dockAlign)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = dockHorizontalAlign,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isScrubbing && scrubSpeedRatio < 0.9f) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = fluent.accentContainer,
                        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.55f))
                    ) {
                        val fineLabel = if (scrubSpeedRatio <= 0.30f) "¼× Precision" else "½× Fine"
                        Text(
                            text = fineLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                val undoTarget = locationState.lastUndoPageOneBased?.takeIf { it != curPageOne }
                val redoTarget = locationState.lastRedoPageOneBased?.takeIf { it != curPageOne }
                val pinTarget = locationState.pinnedPageOneBased.takeIf { it > 0 && it != curPageOne }
                if (undoTarget != null || redoTarget != null || pinTarget != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (undoTarget != null) {
                            Surface(
                                shape = CircleShape,
                                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, fluent.borderStrong),
                                modifier = Modifier.clip(CircleShape).clickable {
                                    val res = ReaderLocationTracker.undo(locationState, curPageOne, totalPages)
                                    if (res != null) {
                                        locationState = res.second
                                        jumpToPageZero(res.first - 1, animate = false, recordInUndoStack = false)
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = MetaIcons.Undo,
                                        contentDescription = "Return to page $undoTarget",
                                        tint = fluent.accent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Return to P.$undoTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = fluent.textPrimary
                                    )
                                }
                            }
                        }
                        if (redoTarget != null) {
                            Surface(
                                shape = CircleShape,
                                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, fluent.borderStrong),
                                modifier = Modifier.clip(CircleShape).clickable {
                                    val res = ReaderLocationTracker.redo(locationState, curPageOne, totalPages)
                                    if (res != null) {
                                        locationState = res.second
                                        jumpToPageZero(res.first - 1, animate = false, recordInUndoStack = false)
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = MetaIcons.Redo,
                                        contentDescription = "Redo jump to page $redoTarget",
                                        tint = fluent.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "P.$redoTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = fluent.textPrimary
                                    )
                                }
                            }
                        }
                        if (pinTarget != null) {
                            Surface(
                                shape = CircleShape,
                                color = fluent.accentContainer,
                                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.6f)),
                                modifier = Modifier.clip(CircleShape).clickable {
                                    jumpToPageZero(pinTarget - 1, animate = false, recordInUndoStack = true)
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = MetaIcons.PushPin,
                                        contentDescription = "Jump to pinned page $pinTarget",
                                        tint = fluent.accent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Pin P.$pinTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.accent
                                    )
                                }
                            }
                        }
                    }
                }

                MorphingReaderDock(
                    expanded = hudState.bottomBarVisible,
                    currentPageOneBased = curPageOne,
                    totalPages = totalPages,
                    isCurrentBookmarked = bookmarkedPage == curPageOne,
                    bookmarkedPageOneBased = bookmarkedPage,
                    pinnedPageOneBased = locationState.pinnedPageOneBased,
                    namedBookmarkPagesOneBased = namedBookmarkPages,
                    useRtl = effectiveUseRtl && !isListMode,
                    leftHanded = settings.readerLeftHandedControls,
                    cornerReadoutLabel = cornerReadoutLabel,
                    onPreviousPage = { jumpToPageZero(currentPageZero - 1) },
                    onNextPage = { jumpToPageZero(currentPageZero + 1) },
                    onScrubStart = {
                        scrubOriginPageOneBased = currentPageZero + 1
                        isScrubbing = true
                    },
                    onPagePreview = { targetOneBased ->
                        resumeSession?.let { cur ->
                            resumeSession = ResumeProgressPolicy.evaluateInReaderPageChange(
                                state = cur,
                                newPage = targetOneBased,
                                isUserScrubbing = true
                            ).nextState
                        }
                        jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = false)
                    },
                    onScrubEnd = { targetOneBased ->
                        isScrubbing = false
                        scrubSpeedRatio = 1f
                        val origin = scrubOriginPageOneBased
                        scrubOriginPageOneBased = null
                        if (origin != null) {
                            locationState = ReaderLocationTracker.recordJump(
                                state = locationState,
                                fromPageOneBased = origin,
                                toPageOneBased = targetOneBased,
                                totalPages = totalPages
                            )
                        }
                        resumeSession?.let { cur ->
                            resumeSession = ResumeProgressPolicy.evaluateInReaderPageChange(
                                state = cur,
                                newPage = targetOneBased,
                                isUserScrubbing = true
                            ).nextState
                        }
                        jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = false)
                    },
                    onFineScrubTierChanged = { scrubSpeedRatio = it },
                    onHideHud = { hudState = hudMachine.onHideButtonClicked() },
                    onCornerPillClick = { cornerReadoutMode = cornerReadoutMode.next() },
                    onCornerPillLongClick = { showJumpToPageSheet = true },
                    onRestoreHud = { hudState = hudMachine.onCornerPillTapped() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        val currentPreviewUrl = pages.getOrNull(currentPageZero)?.let { curPg ->
            container.localLibraryIndex.getPagePath(activeGalleryIdForOverride, curPg.index + 1)?.toString()
                ?: curPg.localPath?.takeIf { it.isNotBlank() && !ArchivePageUri.isArchiveUri(it) }
                ?: curPg.imageUrl
        }
        var lastResolvedStudioPreview by remember(galleryId, localPath) { mutableStateOf<String?>(null) }
        LaunchedEffect(currentPreviewUrl, visualStudioVisible) {
            if (visualStudioVisible && currentPreviewUrl != null) {
                lastResolvedStudioPreview = currentPreviewUrl
            }
        }
        val effectiveStudioPreview = if (visualStudioVisible) {
            currentPreviewUrl ?: lastResolvedStudioPreview
        } else {
            lastResolvedStudioPreview ?: currentPreviewUrl
        }
        ReaderVisualStudioOverlay(
            visible = visualStudioVisible,
            galleryId = activeGalleryIdForOverride,
            hasLayoutGalleryOverride = galleryOverride?.hasLayoutOverride == true,
            hasVisualGalleryOverride = galleryOverride?.hasVisualOverride == true,
            committedDisplayParams = effectiveDisplayParams,
            effectiveReadingMode = effectiveReadingMode,
            effectiveUseRtl = effectiveUseRtl,
            effectiveAutoCrop = effectiveAutoCrop,
            effectiveSpreadMode = effectiveSpreadMode,
            effectiveCoverSingle = effectiveCoverSingle,
            bleedCutout = settings.readerBleedCutout,
            keepScreenOn = settings.disableLock,
            tapZoneLayout = settings.readerTapZoneLayout,
            tapInvertMode = settings.readerTapInvertMode,
            navigateToPan = settings.readerNavigateToPan,
            leftHandedControls = settings.readerLeftHandedControls,
            confirmExitOnBack = settings.readerConfirmExitOnBack,
            volumeOverride = settings.volumeOverride,
            volumeYieldMedia = settings.volumeYieldToPlayingMedia,
            autoScrollActive = autoScrollActive,
            autoScrollSpeedDp = settings.readerAutoScrollSpeedDp,
            imageLoader = container.imageLoader,
            currentPagePreviewPathOrUrl = effectiveStudioPreview,
            detectedPageBgArgb = detectedBgArgb,
            onDismiss = { visualStudioVisible = false },
            onApplyDisplayParams = { nextDraft, galleryOnly ->
                if (galleryOnly && activeGalleryIdForOverride > 0) {
                    val base = galleryOverride ?: GalleryReaderOverride(galleryId = activeGalleryIdForOverride)
                    container.readerOverridesStore.upsert(
                        base.copy(
                            colorPreset = nextDraft.colorPreset,
                            customFilterArgb = nextDraft.customFilterArgb,
                            brightnessLevel = nextDraft.brightnessLevel,
                            contrast = nextDraft.contrast,
                            saturation = nextDraft.saturation,
                            warmth = nextDraft.warmth,
                            backgroundMode = nextDraft.backgroundMode
                        )
                    )
                    container.statusFeedback.show("Applied display settings to #$activeGalleryIdForOverride")
                } else {
                    container.settingsStore.applyReaderDisplayStudio(nextDraft)
                    if (galleryOverride?.hasVisualOverride == true) {
                        container.readerOverridesStore.upsert(galleryOverride.withoutVisualOverrides())
                    }
                    container.statusFeedback.show("Applied reader display defaults")
                }
            },
            onSelectReadingMode = { mode ->
                if (galleryOverride != null && galleryOverride.hasLayoutOverride && activeGalleryIdForOverride > 0) {
                    saveOrUpdateGalleryOverride { it.copy(readingMode = mode) }
                } else {
                    container.settingsStore.setReadingMode(mode)
                }
            },
            onToggleUseRtl = { rtl ->
                if (galleryOverride != null && galleryOverride.hasLayoutOverride && activeGalleryIdForOverride > 0) {
                    saveOrUpdateGalleryOverride { it.copy(useRtl = rtl) }
                } else {
                    container.settingsStore.setUseRtl(rtl)
                }
            },
            onToggleAutoCrop = { crop ->
                if (galleryOverride != null && galleryOverride.hasLayoutOverride && activeGalleryIdForOverride > 0) {
                    saveOrUpdateGalleryOverride { it.copy(autoCropBorders = crop) }
                } else {
                    container.settingsStore.setReaderAutoCropBorders(crop)
                }
            },
            onSelectSpreadMode = { spread ->
                if (galleryOverride != null && galleryOverride.hasLayoutOverride && activeGalleryIdForOverride > 0) {
                    saveOrUpdateGalleryOverride { it.copy(spreadMode = spread) }
                } else {
                    container.settingsStore.setReaderSpreadMode(spread)
                }
            },
            onToggleCoverSingle = { coverSingle ->
                if (galleryOverride != null && galleryOverride.hasLayoutOverride && activeGalleryIdForOverride > 0) {
                    saveOrUpdateGalleryOverride { it.copy(coverSingleInSpread = coverSingle) }
                } else {
                    container.settingsStore.setReaderSpreadCoverSingle(coverSingle)
                }
            },
            onToggleBleedCutout = { container.settingsStore.setReaderBleedCutout(it) },
            onToggleKeepScreenOn = { container.settingsStore.setDisableLock(it) },
            onSelectTapZoneLayout = { container.settingsStore.setReaderTapZoneLayout(it) },
            onSelectTapInvertMode = { container.settingsStore.setReaderTapInvertMode(it) },
            onPreviewTapZones = {
                visualStudioVisible = false
                tapZonePreviewVisible = true
            },
            onToggleNavigateToPan = { container.settingsStore.setReaderNavigateToPan(it) },
            onToggleLeftHandedControls = { container.settingsStore.setReaderLeftHandedControls(it) },
            onToggleConfirmExitOnBack = { container.settingsStore.setReaderConfirmExitOnBack(it) },
            onToggleVolumeYieldMedia = { container.settingsStore.setVolumeYieldToPlayingMedia(it) },
            onToggleAutoScroll = { autoScrollActive = it },
            onUpdateAutoScrollSpeed = { container.settingsStore.setReaderAutoScrollSpeedDp(it) },
            onSaveGalleryOverride = {
                if (activeGalleryIdForOverride > 0) {
                    val base = galleryOverride ?: GalleryReaderOverride(galleryId = activeGalleryIdForOverride)
                    container.readerOverridesStore.upsert(
                        base.copy(
                            readingMode = effectiveReadingMode,
                            useRtl = effectiveUseRtl,
                            autoCropBorders = effectiveAutoCrop,
                            spreadMode = effectiveSpreadMode,
                            coverSingleInSpread = effectiveCoverSingle
                        )
                    )
                    container.statusFeedback.show("Saved reader layout for #$activeGalleryIdForOverride")
                }
            },
            onClearGalleryOverride = {
                if (activeGalleryIdForOverride > 0 && galleryOverride != null) {
                    container.readerOverridesStore.upsert(galleryOverride.withoutLayoutOverrides())
                    container.statusFeedback.show("Restored global layout defaults")
                }
            }
        )
    }

    if (showNotesSheet && pages.isNotEmpty()) {
        GalleryNotesAndBookmarksSheet(
            annotation = activeAnnotation,
            totalPages = totalPages,
            defaultPageOneBased = (currentPageZero + 1).coerceIn(1, totalPages),
            onDismiss = { showNotesSheet = false },
            onSaveNote = { memo ->
                container.notesAndBookmarksStore.updateNote(activeGalleryIdForOverride, activeLocalPathForNotes, memo)
                container.statusFeedback.show(if (memo.isBlank()) "Cleared memo" else "Saved gallery memo")
            },
            onUpsertBookmark = { pg, label ->
                container.notesAndBookmarksStore.upsertBookmark(activeGalleryIdForOverride, activeLocalPathForNotes, pg, label)
                container.statusFeedback.show("Saved bookmark at Page $pg")
            },
            onDeleteBookmark = { pg ->
                container.notesAndBookmarksStore.removeBookmark(activeGalleryIdForOverride, activeLocalPathForNotes, pg)
                container.statusFeedback.show("Removed Page $pg bookmark")
            },
            onJumpToBookmark = { pg ->
                jumpToPageZero((pg - 1).coerceIn(0, pages.lastIndex), animate = false, recordInUndoStack = true)
            },
            onUpdateRating = { stars ->
                container.notesAndBookmarksStore.updateRating(activeGalleryIdForOverride, activeLocalPathForNotes, stars)
                container.statusFeedback.show(if (stars > 0) "Rated $stars★" else "Cleared rating")
            }
        )
    }

    if (showJumpToPageSheet) {
        ChangePageSheet(
            currentPage = currentPageZero + 1,
            totalPages = totalPages,
            onDismiss = { showJumpToPageSheet = false },
            onJumpToPage = { targetOneBased ->
                showJumpToPageSheet = false
                jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = true)
            }
        )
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
    bookmarkedPageOneBased: Int,
    pinnedPageOneBased: Int,
    namedBookmarkPagesOneBased: List<Int> = emptyList(),
    useRtl: Boolean,
    leftHanded: Boolean,
    cornerReadoutLabel: String,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onScrubStart: () -> Unit,
    onPagePreview: (Int) -> Unit,
    onScrubEnd: (Int) -> Unit,
    onFineScrubTierChanged: (Float) -> Unit,
    onHideHud: () -> Unit,
    onCornerPillClick: () -> Unit,
    onCornerPillLongClick: () -> Unit,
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
        contentAlignment = if (leftHanded) Alignment.BottomStart else Alignment.BottomEnd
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
                contentAlignment = if (leftHanded) Alignment.CenterStart else Alignment.CenterEnd
            ) { isExpanded ->
                if (isExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (leftHanded) {
                                FluentIconButton(
                                    iconRes = Res.drawable.ic_meta_eye_off,
                                    contentDescription = "Hide reader HUD",
                                    onClick = onHideHud
                                )
                            } else {
                                Spacer(Modifier.size(40.dp))
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = fluent.surfaceElevated.copy(alpha = 0.92f),
                                border = BorderStroke(0.75.dp, fluent.border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .combinedClickable(
                                        onClick = onCornerPillClick,
                                        onLongClick = onCornerPillLongClick
                                    )
                            ) {
                                Text(
                                    text = cornerReadoutLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                            if (!leftHanded) {
                                FluentIconButton(
                                    iconRes = Res.drawable.ic_meta_eye_off,
                                    contentDescription = "Hide reader HUD",
                                    onClick = onHideHud
                                )
                            } else {
                                Spacer(Modifier.size(40.dp))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ScrubberPageStepperButton(
                                label = "−1",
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
                                bookmarkedPageOneBased = bookmarkedPageOneBased,
                                pinnedPageOneBased = pinnedPageOneBased,
                                namedBookmarkPagesOneBased = namedBookmarkPagesOneBased,
                                onFineScrubTierChanged = onFineScrubTierChanged,
                                modifier = Modifier.weight(1f)
                            )
                            ScrubberPageStepperButton(
                                label = "+1",
                                enabled = currentPageOneBased < totalPages,
                                onClick = onNextPage
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .combinedClickable(
                                onClick = onCornerPillClick,
                                onLongClick = onCornerPillLongClick
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = cornerReadoutLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = fluent.textPrimary
                        )
                        Icon(
                            painter = painterResource(Res.drawable.ic_meta_eye),
                            contentDescription = "Show HUD",
                            tint = fluent.accent,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onRestoreHud)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScrubberPageStepperButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = fluent.surfaceElevated.copy(alpha = if (enabled) 0.92f else 0.45f),
        border = BorderStroke(1.dp, if (enabled) fluent.borderStrong else fluent.border.copy(alpha = 0.4f)),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) fluent.textPrimary else fluent.textTertiary,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}
