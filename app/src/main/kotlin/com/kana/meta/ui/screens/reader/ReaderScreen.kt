package com.kana.meta.ui.screens.reader

import com.kana.meta.core.util.runSuspendCatching

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import com.kana.meta.ui.components.registerFocusedTextFieldBounds
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.ViewStream
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kana.meta.R
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.CornerPillReadoutMode
import com.kana.meta.core.policy.DisplayAdjustmentParams
import com.kana.meta.core.policy.GalleryTagClassifier
import com.kana.meta.core.policy.LocalAdaptiveScanRescueEnabled
import com.kana.meta.core.policy.LocalDisplayAdjustmentParams
import com.kana.meta.core.policy.LocalPageColorFilter
import com.kana.meta.core.policy.PageImageSourceKind
import com.kana.meta.core.policy.PageSourceResolution
import com.kana.meta.core.policy.ReaderBackgroundMode
import com.kana.meta.core.policy.ReaderColorPreset
import com.kana.meta.core.policy.ReaderHudScrollStateMachine
import com.kana.meta.core.policy.ReaderLocationState
import com.kana.meta.core.policy.ReaderLocationTracker
import com.kana.meta.core.policy.ReaderSpreadMode
import com.kana.meta.core.policy.ReaderVirtualSlot
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.ResumeProgressPolicy
import com.kana.meta.core.policy.ResumeSessionState
import com.kana.meta.core.policy.ResumeUpdateDecision
import com.kana.meta.core.policy.SavedImageConfig
import com.kana.meta.core.policy.SpreadSliceHalf
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.prefs.GalleryReaderOverride
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.data.storage.LocalLibraryIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.data.prefs.GalleryNotesAndBookmarksStore
import com.kana.meta.data.storage.SaveImageResult
import com.kana.meta.ui.components.ClipboardFeedbackHelper
import com.kana.meta.ui.components.FluentEmptyState
import com.kana.meta.ui.components.FluentExpandableSection
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentSheetDragHandle
import com.kana.meta.ui.components.GalleryNotesAndBookmarksSheet
import com.kana.meta.ui.components.LucianBookmarkRibbonButton
import com.kana.meta.ui.components.LucianVerticalTextSwap
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private data class LongPressedPageTarget(
    val page: Page,
    val isReady: Boolean,
    val isFailed: Boolean
)

private const val COMPLETED_STATUS_NAME: String = "Completed"
private const val COMPLETED_STATUS_DEFAULT_COLOR: Int = 0xFF2E7D32.toInt()

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    container: MetaContainer,
    galleryId: Int,
    startPageOneBased: Int,
    localPath: String?,
    protectedJump: Boolean = false,
    volumeKeyEvents: SharedFlow<Int>,
    onBack: () -> Unit,
    onOpenGalleryDetail: (GallerySummary) -> Unit = {},
    onReadGalleryNow: (GallerySummary) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.state.collectAsState()
    val overridesMap by container.readerOverridesStore.overrides.collectAsState()
    val localCoverPathsById by container.localLibraryIndex.coverPathsById.collectAsState()
    val annotationsByKey by container.galleryNotesStore.annotationsByKey.collectAsState()
    val incognitoActive by container.incognitoActive.collectAsState()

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
    var reloadNonce by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var webtoonZoomScale by remember(galleryId, localPath) { mutableFloatStateOf(1f) }
    val isSessionLocked = com.kana.meta.ui.theme.LocalSessionLocked.current

    var hasInitializedStartPage by rememberSaveable(galleryId, localPath, startPageOneBased) {
        mutableStateOf(cachedInitial != null)
    }
    var currentPageZero by rememberSaveable(galleryId, localPath, startPageOneBased) {
        mutableIntStateOf((startPageOneBased - 1).coerceAtLeast(0))
    }
    var currentSliceHalf by remember(galleryId, localPath) { mutableStateOf<SpreadSliceHalf?>(null) }
    var cornerPillModeKey by rememberSaveable { mutableIntStateOf(CornerPillReadoutMode.PAGE_FRACTION.storageKey) }
    val cornerPillMode = CornerPillReadoutMode.fromStorageKey(cornerPillModeKey)

    var bookmarkedPage by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var resumeSession by remember(galleryId, localPath) { mutableStateOf<ResumeSessionState?>(null) }
    var locationState by remember(galleryId, localPath) { mutableStateOf(ReaderLocationState()) }
    var undoFlashEpoch by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var undoFlashVisible by remember(galleryId, localPath) { mutableStateOf(false) }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubOriginPageOneBased by remember { mutableIntStateOf(1) }
    var scrubPreviewPageOneBased by remember { mutableIntStateOf(0) }
    var lastScrubDispatchUptimeMs by remember { mutableLongStateOf(0L) }
    var fineScrubScale by remember { mutableFloatStateOf(1f) }
    var lastBackSwipeUptimeMs by remember { mutableLongStateOf(0L) }

    var readingModeMenuExpanded by remember { mutableStateOf(false) }
    var showJumpSheet by remember { mutableStateOf(false) }
    var showNotesSheet by remember { mutableStateOf(false) }
    var showVisualStudio by rememberSaveable { mutableStateOf(false) }
    var readerForegrounded by remember { mutableStateOf(true) }
    var lastReaderInteractionMs by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var actionSheetTarget by remember { mutableStateOf<LongPressedPageTarget?>(null) }
    var webtoonTransformActive by remember { mutableStateOf(false) }
    var userTouchingPage by remember { mutableStateOf(false) }
    var autoScrollActive by rememberSaveable(galleryId, localPath) { mutableStateOf(false) }
    var tapZonePreviewEpoch by remember { mutableIntStateOf(0) }
    var tapZonePreviewVisible by remember { mutableStateOf(false) }
    var readerViewportWidthPx by remember { mutableIntStateOf(0) }
    var readerViewportHeightPx by remember { mutableIntStateOf(0) }

    var isFavorited by remember(galleryId, localPath) { mutableStateOf(false) }
    var isCompletedStatus by remember(galleryId, localPath) { mutableStateOf(false) }
    var adjacentSeriesParts by remember(galleryId, localPath) { mutableStateOf(ReaderVisualPolicy.AdjacentSeriesParts()) }
    var similarInLibrary by remember(galleryId, localPath) { mutableStateOf<List<GallerySummary>>(emptyList()) }
    var onEndContinuitySlot by remember(galleryId, localPath) { mutableStateOf(false) }

    var medianSecondsPerPage by remember(galleryId, localPath) { mutableFloatStateOf(8.0f) }
    val paceSamples = remember(galleryId, localPath) { FloatArray(9) }
    var paceSampleCount by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var paceSampleCursor by remember(galleryId, localPath) { mutableIntStateOf(0) }
    var lastPageTurnUptimeMs by remember(galleryId, localPath) { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var lastObservedPacePage by remember(galleryId, localPath) { mutableIntStateOf(-1) }
    var clockText by remember { mutableStateOf(ReaderLocationTracker.currentClockText()) }

    val readerSessionToken = remember(galleryId, localPath) { container.claimReaderSessionToken() }
    val activeGalleryId = detail?.id ?: galleryId
    val activeLocalPathForNotes = detail?.localFolderPath ?: localPath
    val activeAnalyticsGalleryKey = remember(activeGalleryId, activeLocalPathForNotes) {
        com.kana.meta.data.prefs.ReadingAnalyticsStore.canonicalGalleryKey(
            galleryId = activeGalleryId,
            localPath = activeLocalPathForNotes
        )
    }
    var sessionRecordedForKey by rememberSaveable(galleryId, localPath) { mutableStateOf("") }
    var lastRecordedCompletedKey by rememberSaveable(galleryId, localPath) { mutableStateOf("") }
    var activeTimerLastFlushElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var activeTimerRemainderMs by remember { mutableLongStateOf(0L) }
    val activeAnnotation = remember(activeGalleryId, activeLocalPathForNotes, annotationsByKey) {
        GalleryNotesAndBookmarksStore.canonicalKey(activeGalleryId, activeLocalPathForNotes)
            ?.let { annotationsByKey[it] }
    }
    val namedBookmarkPages = remember(activeAnnotation) {
        activeAnnotation?.bookmarks?.map { it.pageOneBased }.orEmpty()
    }

    fun flushActiveReadingElapsed() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val prevElapsed = activeTimerLastFlushElapsedMs
        activeTimerLastFlushElapsedMs = nowElapsed
        if (incognitoActive || isSessionLocked) {
            activeTimerRemainderMs = 0L
            return
        }
        val deltaMs = (nowElapsed - prevElapsed).coerceIn(0L, 300_000L)
        val idleMs = SystemClock.uptimeMillis() - lastReaderInteractionMs
        if (idleMs <= 45_000L || autoScrollActive || userTouchingPage) {
            val totalMs = activeTimerRemainderMs + deltaMs
            val wholeSecs = totalMs / 1000L
            activeTimerRemainderMs = totalMs % 1000L
            if (wholeSecs > 0L) {
                container.readingAnalyticsStore.recordActiveDelta(
                    deltaSeconds = wholeSecs,
                    deltaPagesTurned = 0,
                    incognito = container.incognitoActive.value
                )
            }
        } else {
            activeTimerRemainderMs = 0L
        }
    }

    fun markCurrentGalleryCompletedIfNeeded(d: GalleryDetail) {
        val key = com.kana.meta.data.prefs.ReadingAnalyticsStore.canonicalGalleryKey(
            galleryId = d.id,
            localPath = d.localFolderPath ?: localPath
        )
        if (key.isEmpty() || key == lastRecordedCompletedKey) return
        lastRecordedCompletedKey = key
        container.readingAnalyticsStore.recordGalleryCompleted(
            galleryId = d.id,
            localPath = d.localFolderPath ?: localPath,
            incognito = container.incognitoActive.value
        )
        val finalPage = d.pages.size
        if (finalPage > 0) {
            bookmarkedPage = maxOf(bookmarkedPage, finalPage)
            if (d.id > 0) {
                container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = finalPage)
                container.persistResumePageAsync(d.id, finalPage, d.localFolderPath ?: localPath)
            } else {
                val archivePath = d.localFolderPath ?: localPath
                if (!archivePath.isNullOrBlank()) {
                    container.persistArchiveResumePage(archivePath, finalPage)
                }
            }
        }
    }

    val isOfflineReaderSession = detail?.isLocal == true || !localPath.isNullOrBlank()
    DisposableEffect(isOfflineReaderSession, readerSessionToken) {
        container.cloudflareBridge.setOfflineReaderSessionActive(isOfflineReaderSession)
        onDispose {
            flushActiveReadingElapsed()
            if (container.activeReaderSessionToken.get() == readerSessionToken) {
                container.cloudflareBridge.setOfflineReaderSessionActive(false)
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        readerForegrounded = true
        lastReaderInteractionMs = SystemClock.uptimeMillis()
        activeTimerLastFlushElapsedMs = SystemClock.elapsedRealtime()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        flushActiveReadingElapsed()
        readerForegrounded = false
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        WebtoonTileDecoder.clearPool()
    }

    LaunchedEffect(detail, activeAnalyticsGalleryKey, incognitoActive) {
        val d = detail ?: return@LaunchedEffect
        if (activeAnalyticsGalleryKey.isEmpty() || incognitoActive) return@LaunchedEffect
        if (sessionRecordedForKey != activeAnalyticsGalleryKey) {
            sessionRecordedForKey = activeAnalyticsGalleryKey
            container.readingAnalyticsStore.recordSessionOpened(
                galleryKey = activeAnalyticsGalleryKey,
                incognito = container.incognitoActive.value
            )
        }
        container.readingAnalyticsStore.recordGallerySnapshot(
            snapshot = com.kana.meta.data.prefs.ReadGalleryEntitySnapshot(
                galleryKey = activeAnalyticsGalleryKey,
                galleryId = d.id,
                isOffline = d.isLocal || !activeLocalPathForNotes.isNullOrBlank(),
                artists = d.tags.forType(TagType.ARTIST).map { it.name },
                parodies = d.tags.forType(TagType.PARODY).map { it.name },
                characters = d.tags.forType(TagType.CHARACTER).map { it.name },
                groups = d.tags.forType(TagType.GROUP).map { it.name },
                tags = d.tags.forType(TagType.TAG).map { it.name },
                updatedAtMs = System.currentTimeMillis()
            ),
            incognito = container.incognitoActive.value
        )
        if (d.pages.size == 1) {
            markCurrentGalleryCompletedIfNeeded(d)
        }
    }

    LaunchedEffect(userTouchingPage, currentPageZero, autoScrollActive) {
        lastReaderInteractionMs = SystemClock.uptimeMillis()
    }

    LaunchedEffect(readerForegrounded, isSessionLocked, incognitoActive) {
        if (!readerForegrounded || isSessionLocked || incognitoActive) {
            flushActiveReadingElapsed()
            return@LaunchedEffect
        }
        activeTimerLastFlushElapsedMs = SystemClock.elapsedRealtime()
        while (readerForegrounded && !isSessionLocked && !incognitoActive) {
            delay(5000L)
            flushActiveReadingElapsed()
        }
    }
    val activeOverride = if (activeGalleryId > 0) overridesMap[activeGalleryId] else null
    val autoDetectedWebtoon = remember(detail?.pages, settings.readerAutoWebtoonDetect) {
        settings.readerAutoWebtoonDetect && ReaderVisualPolicy.shouldAutoDetectWebtoon(detail?.pages.orEmpty())
    }
    var manualReadingModeOverride by remember(galleryId, localPath) { mutableStateOf<ReadingMode?>(null) }

    val effectiveReadingMode = activeOverride?.readingMode
        ?: manualReadingModeOverride
        ?: if (autoDetectedWebtoon) ReadingMode.WEBTOON else settings.readingMode

    fun applyReadingModeSelection(mode: ReadingMode) {
        if (activeOverride != null && activeOverride.hasLayoutOverride && activeGalleryId > 0) {
            manualReadingModeOverride = null
            container.readerOverridesStore.upsert(activeOverride.copy(readingMode = mode))
        } else if (autoDetectedWebtoon) {
            manualReadingModeOverride = mode
            if (activeGalleryId > 0 && mode != ReadingMode.WEBTOON) {
                val base = activeOverride ?: GalleryReaderOverride(galleryId = activeGalleryId)
                container.readerOverridesStore.upsert(base.copy(readingMode = mode))
            }
        } else {
            manualReadingModeOverride = null
            container.settingsStore.setReadingMode(mode)
        }
    }
    val effectiveUseRtl = activeOverride?.useRtl ?: settings.useRtl
    val effectiveAutoCrop = activeOverride?.autoCropBorders ?: settings.readerAutoCropBorders
    val effectiveSpreadMode = activeOverride?.spreadMode ?: settings.readerSpreadMode
    val effectiveCoverSingle = activeOverride?.coverSingleInSpread ?: settings.readerSpreadCoverSingle
    val globalDisplayParams = settings.readerDisplayParams
    val effectiveDisplayParams = remember(activeOverride, globalDisplayParams) {
        if (activeOverride == null) {
            globalDisplayParams
        } else {
            DisplayAdjustmentParams(
                colorPreset = activeOverride.colorPreset ?: globalDisplayParams.colorPreset,
                customFilterArgb = activeOverride.customFilterArgb ?: globalDisplayParams.customFilterArgb,
                brightnessLevel = activeOverride.brightnessLevel ?: globalDisplayParams.brightnessLevel,
                contrast = activeOverride.contrast ?: globalDisplayParams.contrast,
                saturation = activeOverride.saturation ?: globalDisplayParams.saturation,
                warmth = activeOverride.warmth ?: globalDisplayParams.warmth,
                backgroundMode = activeOverride.backgroundMode ?: globalDisplayParams.backgroundMode
            )
        }
    }
    val activeTapZoneLayout = settings.readerTapZoneLayout
    val activeTapInvertMode = settings.readerTapInvertMode

    val rawCropByPage = remember(activeGalleryId, activeLocalPathForNotes) { mutableStateMapOf<Int, PageCropMetrics>() }

    LaunchedEffect(undoFlashEpoch) {
        if (undoFlashEpoch <= 0) return@LaunchedEffect
        undoFlashVisible = true
        delay(4500L)
        undoFlashVisible = false
    }

    LaunchedEffect(tapZonePreviewEpoch) {
        if (tapZonePreviewEpoch <= 0) return@LaunchedEffect
        tapZonePreviewVisible = true
        delay(1700L)
        tapZonePreviewVisible = false
    }

    LaunchedEffect(cornerPillMode) {
        if (cornerPillMode != CornerPillReadoutMode.PAGE_AND_CLOCK) return@LaunchedEffect
        while (true) {
            val nowText = ReaderLocationTracker.currentClockText()
            if (nowText != clockText) {
                clockText = nowText
            }
            delay(15_000L)
        }
    }

    val hudMachine = remember { ReaderHudScrollStateMachine() }
    var hudState by remember { mutableStateOf(hudMachine.state) }
    var measuredTopBarPx by remember { mutableIntStateOf(0) }
    val dataUsageType = remember(settings.wifiUsage, settings.mobileUsage) {
        container.networkMonitor.currentDataUsagePolicy()
    }

    val isWebtoon = effectiveReadingMode == ReadingMode.WEBTOON
    val isVertical = effectiveReadingMode == ReadingMode.VERTICAL
    val isListMode = isWebtoon || isVertical

    LaunchedEffect(galleryId, localPath, reloadNonce) {
        if (detail == null) loading = true
        errorMessage = null
        val loaded = runSuspendCatching {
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
                return@runSuspendCatching merged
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
                            ?: runSuspendCatching {
                                container.api.fetchGalleryDetail(local.id, includeRelatedAndFav = false)
                            }.getOrNull()
                            ?: local.detail
                        return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(full, effectiveRecord)
                    }
                    return@runSuspendCatching local.detail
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
                    return@runSuspendCatching LocalLibraryIndex.mergeLocalPagesIntoDetail(base, localRecord)
                }
            }
            val baseDetail = cachedDetail?.takeIf { it.pages.isNotEmpty() }
                ?: container.database.getGalleryById(galleryId)?.takeIf { it.pages.isNotEmpty() }
                ?: runSuspendCatching {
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
            val badges = if (d.id > 0) {
                runSuspendCatching { container.database.loadGalleryBadges(d.id) }.getOrNull()
            } else {
                null
            }
            val dbResume = if (d.id > 0) {
                (badges?.resumePage ?: container.database.getResumePage(d.id)).coerceAtLeast(0)
            } else {
                container.archiveResumeStore.getResumePage(d.localFolderPath ?: localPath).coerceAtLeast(0)
            }
            isFavorited = badges?.isFavorite ?: false
            isCompletedStatus = badges?.currentStatus?.name?.equals(COMPLETED_STATUS_NAME, ignoreCase = true) == true
            bookmarkedPage = dbResume
            val maxIdx = (d.pages.size - 1).coerceAtLeast(0)
            val resolvedZero = if (!hasInitializedStartPage) {
                hasInitializedStartPage = true
                (startPageOneBased - 1).coerceIn(0, maxIdx)
            } else {
                currentPageZero.coerceIn(0, maxIdx)
            }
            currentPageZero = resolvedZero
            lastObservedPacePage = resolvedZero
            lastPageTurnUptimeMs = SystemClock.uptimeMillis()
            resumeSession = ResumeProgressPolicy.initialSession(
                savedResumePage = dbResume,
                openedPage = resolvedZero + 1,
                startInProtectedJump = protectedJump,
                totalPages = d.pages.size
            )
            val startAsWebtoon = (activeOverride?.readingMode
                ?: manualReadingModeOverride
                ?: if (settings.readerAutoWebtoonDetect && ReaderVisualPolicy.shouldAutoDetectWebtoon(d.pages)) {
                    ReadingMode.WEBTOON
                } else {
                    settings.readingMode
                }) == ReadingMode.WEBTOON
            hudState = hudMachine.reset(isWebtoon = startAsWebtoon, startsInTopSpacer = resolvedZero == 0)
            container.chapterPreloadManager.onEnterReader(d.id, d, resolvedZero + 1)
            if (d.id > 0) {
                if (container.incognitoActive.value) {
                    container.database.upsertGallery(d)
                } else {
                    container.database.upsertGalleryAndAddHistory(
                        detail = d,
                        summary = d.toSummary(settings.titleType),
                        configuredCap = settings.effectiveHistoryCap
                    )
                }
            }
        }.onFailure { err ->
            loading = false
            errorMessage = err.message ?: "Unable to load pages"
        }
    }

    LaunchedEffect(
        detail,
        settings.titleType,
        settings.feedLanguage,
        settings.removeAvoidedGalleries,
        settings.useAccountTags
    ) {
        val d = detail ?: return@LaunchedEffect
        val (detectedAdjacent, rankedOut) = withContext(Dispatchers.Default) {
            val offlineItems = container.localLibraryIndex.items.value
            val offlineRecs = container.gallerySearchIndex.recommendFromLocalLibrary(
                anchorDetail = d,
                localItems = offlineItems,
                preferredTitle = settings.titleType,
                maxSeries = 6,
                maxSimilar = 6
            )
            val cachedOnlineExpanded = container.relatedBlendedRepository.getCachedExpandedOnlineForGallery(d.id)
            val combinedSeriesAndOnline = ArrayList<GallerySummary>(
                offlineRecs.seriesInLibrary.size + cachedOnlineExpanded.size + d.related.size
            )
            val seenSeriesCandIds = HashSet<Int>(16)
            for (s in offlineRecs.seriesInLibrary) {
                if (s.id <= 0 || seenSeriesCandIds.add(s.id)) combinedSeriesAndOnline.add(s)
            }
            for (c in cachedOnlineExpanded) {
                if (c.id > 0 && c.id != d.id && seenSeriesCandIds.add(c.id)) combinedSeriesAndOnline.add(c)
            }
            for (r in d.related) {
                if (r.id > 0 && r.id != d.id && seenSeriesCandIds.add(r.id)) combinedSeriesAndOnline.add(r)
            }
            val offlineIdSet = offlineItems.mapNotNullTo(HashSet(offlineItems.size)) { it.id.takeIf { id -> id > 0 } }
            val detected = ReaderVisualPolicy.detectAdjacentSeriesParts(
                anchor = d,
                candidates = combinedSeriesAndOnline,
                preferredLanguage = settings.feedLanguage,
                offlineIds = offlineIdSet
            )
            val effectiveNext = detected.nextPart
            val effectivePrev = detected.previousPart

            val avoidedIds = if (settings.removeAvoidedGalleries) {
                runSuspendCatching { container.database.getAvoidedTags(settings.useAccountTags) }
                    .getOrDefault(emptyList())
                    .mapTo(HashSet()) { it.id }
            } else {
                emptySet()
            }
            val ranked = ArrayList<GallerySummary>(4)
            val seenIds = HashSet<Int>(16).apply {
                if (d.id > 0) add(d.id)
                if (effectiveNext != null && effectiveNext.id > 0) add(effectiveNext.id)
                if (effectivePrev != null && effectivePrev.id > 0) add(effectivePrev.id)
            }
            for (s in offlineRecs.seriesInLibrary) {
                if (ranked.size >= 4) break
                if (effectiveNext != null && s.localFolderPath != null && s.localFolderPath == effectiveNext.localFolderPath) continue
                if (effectivePrev != null && s.localFolderPath != null && s.localFolderPath == effectivePrev.localFolderPath) continue
                if (avoidedIds.isNotEmpty() && s.tags.hasAnyId(avoidedIds)) continue
                if (s.id <= 0 || seenIds.add(s.id)) ranked.add(s)
            }
            for (s in offlineRecs.similarInLibrary) {
                if (ranked.size >= 4) break
                if (avoidedIds.isNotEmpty() && s.tags.hasAnyId(avoidedIds)) continue
                if (s.id <= 0 || seenIds.add(s.id)) ranked.add(s)
            }
            if (ranked.size < 4 && d.related.isNotEmpty()) {
                val plan = RelatedQueryPlanner.buildPlan(
                    sourceGalleryId = d.id,
                    sourceTags = d.tags.allTags,
                    sourceLanguage = d.language,
                    userOnlyLanguage = settings.feedLanguage,
                    globalAvoidedTags = emptyList(),
                    globalCountLookup = container.tagSearchIndex::lookupGlobalCount,
                    anchorTitleJapanese = d.titleJapanese,
                    anchorTitlePretty = d.titlePretty,
                    anchorTitleEnglish = d.titleEnglish
                )
                val extraOnline = RelatedQueryPlanner.filterAndRankCandidates(
                    plan = plan,
                    candidates = d.related,
                    seenIds = seenIds,
                    removeAvoided = false,
                    idOf = { it.id },
                    languageOf = { it.language },
                    tagsOf = { it.tags.allTags },
                    enforceRelevanceGate = true
                )
                for (r in extraOnline) {
                    if (ranked.size >= 4) break
                    if (avoidedIds.isNotEmpty() && r.tags.hasAnyId(avoidedIds)) continue
                    ranked.add(r)
                }
            }
            detected to ranked
        }
        adjacentSeriesParts = detectedAdjacent
        similarInLibrary = rankedOut
    }

    LaunchedEffect(isWebtoon) {
        webtoonTransformActive = false
        hudState = hudMachine.reset(isWebtoon = isWebtoon, startsInTopSpacer = currentPageZero == 0)
    }

    DisposableEffect(settings.disableLock, readerSessionToken, isSessionLocked) {
        val activity = context.findActivity()
        if (activity != null && settings.disableLock && !isSessionLocked) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (container.activeReaderSessionToken.get() == readerSessionToken) {
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    DisposableEffect(effectiveDisplayParams.brightnessLevel, readerSessionToken, isSessionLocked) {
        val activity = context.findActivity()
        val window = activity?.window
        if (window != null) {
            val overrideVal = if (isSessionLocked) {
                null
            } else {
                ReaderVisualPolicy.resolveWindowBrightnessOverride(effectiveDisplayParams.brightnessLevel)
            }
            val attrs = window.attributes
            attrs.screenBrightness = overrideVal ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            window.attributes = attrs
        }
        onDispose {
            if (window != null && container.activeReaderSessionToken.get() == readerSessionToken) {
                val attrs = window.attributes
                attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = attrs
            }
        }
    }

    DisposableEffect(settings.readerBleedCutout, readerSessionToken) {
        val activity = context.findActivity()
        val window = activity?.window
        val prevCutoutMode = applyReaderCutoutMode(window, settings.readerBleedCutout)
        onDispose {
            if (container.activeReaderSessionToken.get() == readerSessionToken) {
                restoreReaderCutoutMode(window, prevCutoutMode)
            }
        }
    }

    LaunchedEffect(hudState.immersiveSystemBars, isSessionLocked) {
        val activity = context.findActivity() ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hudState.immersiveSystemBars && !isSessionLocked) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    DisposableEffect(activeGalleryId) {
        onDispose {
            if (activeGalleryId > 0) {
                container.downloadRepository.clearActiveReaderPagePriority(activeGalleryId)
            }
        }
    }

    LaunchedEffect(activeGalleryId, currentPageZero) {
        if (activeGalleryId > 0 && currentPageZero >= 0) {
            container.downloadRepository.prioritizeActiveReaderPage(activeGalleryId, currentPageZero)
        }
    }

    DisposableEffect(readerSessionToken) {
        container.onReaderSessionEntered()
        onDispose {
            container.onReaderSessionExited()
            val activity = context.findActivity()
            if (container.activeReaderSessionToken.get() == readerSessionToken) {
                WebtoonTileDecoder.clearPool()
                if (activity != null) {
                    WindowCompat.getInsetsController(activity.window, view)
                        .show(WindowInsetsCompat.Type.systemBars())
                }
            }
            val d = detail
            val session = resumeSession
            container.chapterPreloadManager.onLeaveReader(d?.id ?: galleryId.coerceAtLeast(0))
            if (d != null && d.id > 0) {
                if (session != null) {
                    val savePage = ResumeProgressPolicy.resolveFinalResumeOnExit(session)
                        .coerceIn(1, d.pages.size.coerceAtLeast(1))
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = savePage)
                    container.persistResumePageAsync(d.id, savePage, d.localFolderPath ?: localPath)
                }
            } else if (d != null && session != null) {
                val archivePath = d.localFolderPath ?: localPath
                if (!archivePath.isNullOrBlank()) {
                    val savePage = ResumeProgressPolicy.resolveFinalResumeOnExit(session)
                        .coerceIn(1, d.pages.size.coerceAtLeast(1))
                    container.persistArchiveResumePage(archivePath, savePage)
                }
            }
        }
    }

    val pages = remember(detail?.pages) {
        detail?.pages.orEmpty().distinctBy { it.index }
    }
    val totalPages = pages.size.coerceAtLeast(1)
    val isLandscapeViewport = readerViewportWidthPx > (readerViewportHeightPx * 1.08f) && readerViewportHeightPx > 0

    val widePageFlags by remember(pages, rawCropByPage) {
        androidx.compose.runtime.derivedStateOf {
            val wide = HashSet<Int>()
            for ((idx, m) in rawCropByPage) {
                if (m.isWideSpread) wide.add(idx)
            }
            wide
        }
    }

    val effectiveWidePageFlags = if (effectiveSpreadMode == ReaderSpreadMode.SINGLE) {
        emptySet()
    } else {
        widePageFlags
    }

    val virtualSlots = remember(
        pages,
        effectiveSpreadMode,
        isLandscapeViewport,
        effectiveCoverSingle,
        effectiveUseRtl,
        effectiveWidePageFlags,
        isListMode
    ) {
        if (isListMode) {
            emptyList()
        } else {
            ReaderVisualPolicy.buildVirtualSlots(
                pages = pages,
                spreadMode = effectiveSpreadMode,
                isLandscapeViewport = isLandscapeViewport,
                coverAsSingle = effectiveCoverSingle,
                useRtl = effectiveUseRtl,
                widePageFlags = effectiveWidePageFlags,
                appendContinuitySlot = true
            )
        }
    }

    var lastPagedSlots by remember(pages) { mutableStateOf(virtualSlots) }
    if (virtualSlots.isNotEmpty()) {
        lastPagedSlots = virtualSlots
    }

    val initialSlotIndex = remember(virtualSlots) {
        if (virtualSlots.isEmpty()) {
            currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        } else {
            ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, currentPageZero, currentSliceHalf)
        }
    }

    val pagerState = rememberPagerState(
        initialPage = initialSlotIndex,
        pageCount = {
            if (isListMode) lastPagedSlots.size.coerceAtLeast(1) else virtualSlots.size.coerceAtLeast(1)
        }
    )
    val webtoonListState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (currentPageZero == 0) 0 else (currentPageZero + 1).coerceIn(0, pages.size)
    )
    val verticalListState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentPageZero.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    )
    val listState = if (isWebtoon) webtoonListState else verticalListState

    val layoutSignature = remember(isListMode, isWebtoon, virtualSlots) {
        Triple(isListMode, isWebtoon, virtualSlots)
    }
    var settledLayoutSignature by remember { mutableStateOf(layoutSignature) }
    val isSyncingLayoutTransition = pages.isNotEmpty() && settledLayoutSignature != layoutSignature

    LaunchedEffect(pages.size, layoutSignature) {
        if (pages.isEmpty()) {
            settledLayoutSignature = layoutSignature
            return@LaunchedEffect
        }
        val target = currentPageZero.coerceIn(0, pages.lastIndex)
        try {
            if (isListMode) {
                val targetListIndex = when {
                    onEndContinuitySlot -> if (isWebtoon) pages.size + 1 else pages.size
                    target == 0 && isWebtoon -> 0
                    isWebtoon -> target + 1
                    else -> target
                }
                if (listState.firstVisibleItemIndex != targetListIndex ||
                    (target == 0 && isWebtoon && listState.firstVisibleItemScrollOffset != 0)
                ) {
                    listState.scrollToItem(targetListIndex)
                }
            } else if (virtualSlots.isNotEmpty()) {
                val targetSlot = if (onEndContinuitySlot) {
                    virtualSlots.lastIndex
                } else {
                    ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, target, currentSliceHalf)
                }
                if (pagerState.currentPage != targetSlot) {
                    pagerState.scrollToPage(targetSlot)
                }
            }
            withFrameNanos {}
        } finally {
            settledLayoutSignature = layoutSignature
        }
    }

    LaunchedEffect(
        autoScrollActive,
        readerForegrounded,
        isSessionLocked,
        settings.readerAutoScrollSpeedDp,
        isListMode,
        userTouchingPage,
        webtoonTransformActive,
        showVisualStudio,
        showJumpSheet,
        showNotesSheet,
        isScrubbing,
        actionSheetTarget,
        virtualSlots
    ) {
        if (!autoScrollActive || pages.isEmpty()) return@LaunchedEffect
        val paused = !readerForegrounded ||
            isSessionLocked ||
            userTouchingPage ||
            webtoonTransformActive ||
            showVisualStudio ||
            showJumpSheet ||
            showNotesSheet ||
            actionSheetTarget != null ||
            isScrubbing
        if (paused) return@LaunchedEffect

        if (isListMode) {
            val pxPerSec = with(density) { settings.readerAutoScrollSpeedDp.dp.toPx() }
            var lastFrameNs = 0L
            while (autoScrollActive) {
                withFrameNanos { nowNs ->
                    if (lastFrameNs != 0L) {
                        val dtSec = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.08f)
                        val deltaPx = pxPerSec * dtSec
                        if (deltaPx > 0.05f) {
                            val consumed = listState.dispatchRawDelta(deltaPx)
                            if (abs(consumed) < 0.02f && !listState.canScrollForward) {
                                autoScrollActive = false
                            }
                        }
                    }
                    lastFrameNs = nowNs
                }
            }
        } else {
            val intervalMs = (240_000L / settings.readerAutoScrollSpeedDp.coerceIn(30, 360)).coerceIn(900L, 8000L)
            while (autoScrollActive) {
                delay(intervalMs)
                val nextSlot = pagerState.currentPage + 1
                if (nextSlot < virtualSlots.size) {
                    pagerState.animateScrollToPage(nextSlot)
                    if (virtualSlots.getOrNull(nextSlot) is ReaderVirtualSlot.EndContinuity) {
                        autoScrollActive = false
                    }
                } else {
                    autoScrollActive = false
                }
            }
        }
    }

    LaunchedEffect(currentPageZero, pages.size, isScrubbing) {
        val d = detail ?: return@LaunchedEffect
        if (pages.isEmpty()) return@LaunchedEffect

        val nowMs = SystemClock.uptimeMillis()
        if (!isScrubbing && lastObservedPacePage >= 0 && currentPageZero != lastObservedPacePage) {
            val stepCount = abs(currentPageZero - lastObservedPacePage).coerceIn(1, 4)
            container.readingAnalyticsStore.recordActiveDelta(
                deltaSeconds = 0L,
                deltaPagesTurned = stepCount,
                incognito = container.incognitoActive.value
            )
        }
        if (!isScrubbing && currentPageZero >= pages.lastIndex) {
            markCurrentGalleryCompletedIfNeeded(d)
        }
        if (!isScrubbing && lastObservedPacePage >= 0 && abs(currentPageZero - lastObservedPacePage) == 1) {
            val dtSec = (nowMs - lastPageTurnUptimeMs) / 1000f
            if (dtSec in 1.2f..60f) {
                paceSamples[paceSampleCursor] = dtSec
                paceSampleCursor = (paceSampleCursor + 1) % paceSamples.size
                if (paceSampleCount < paceSamples.size) paceSampleCount++
                if (paceSampleCount >= 3) {
                    val sorted = paceSamples.copyOf(paceSampleCount)
                    sorted.sort()
                    medianSecondsPerPage = sorted[paceSampleCount / 2]
                }
            }
        }
        lastObservedPacePage = currentPageZero
        lastPageTurnUptimeMs = nowMs

        val newPageOneBased = (currentPageZero + 1).coerceIn(1, pages.size)
        if (!isScrubbing) {
            container.chapterPreloadManager.onPageChanged(d.id, newPageOneBased)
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
            if (decision is ResumeUpdateDecision.CommitNewResume) {
                bookmarkedPage = decision.newResumePage
                if (d.id > 0) {
                    container.galleryDetailCache.updateBadges(galleryId = d.id, resumePage = decision.newResumePage)
                    delay(450L)
                    container.persistResumePageAsync(d.id, decision.newResumePage, d.localFolderPath ?: localPath)
                } else {
                    val archivePath = d.localFolderPath ?: localPath
                    if (!archivePath.isNullOrBlank()) {
                        delay(450L)
                        container.persistArchiveResumePage(archivePath, decision.newResumePage)
                    }
                }
            }
        }
    }

    val currentSyncingTransition by rememberUpdatedState(isSyncingLayoutTransition)

    val isPagerUserDragged by pagerState.interactionSource.collectIsDraggedAsState()
    var pendingPagedSlot by remember(activeGalleryId, activeLocalPathForNotes) { mutableIntStateOf(-1) }
    var pagedTurnJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    LaunchedEffect(isPagerUserDragged) {
        if (isPagerUserDragged) {
            pagedTurnJob?.cancel()
            pagedTurnJob = null
            pendingPagedSlot = -1
        }
    }

    LaunchedEffect(settings.readerCenterTapHudToggle, settings.readerSeenHudPillHint, pages.isNotEmpty()) {
        if (pages.isNotEmpty() && !settings.readerCenterTapHudToggle && !settings.readerSeenHudPillHint) {
            container.settingsStore.markSeenHudPillHint()
            container.statusFeedback.show("Tap corner pill or hold page for controls", 3000L)
        }
    }

    LaunchedEffect(pagerState, isListMode, virtualSlots, settledLayoutSignature) {
        if (isListMode || virtualSlots.isEmpty() || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { slotIdx ->
                if (currentSyncingTransition || pagerState.currentPage != slotIdx) return@collect
                if (pendingPagedSlot == slotIdx) {
                    pendingPagedSlot = -1
                }
                val slot = virtualSlots.getOrNull(slotIdx)
                if (slot is ReaderVirtualSlot.EndContinuity) {
                    onEndContinuitySlot = true
                    currentSliceHalf = null
                    currentPageZero = pages.lastIndex
                    detail?.let { markCurrentGalleryCompletedIfNeeded(it) }
                } else if (slot != null) {
                    onEndContinuitySlot = false
                    currentSliceHalf = (slot as? ReaderVirtualSlot.Single)?.sliceHalf
                    currentPageZero = slot.primaryPageZero.coerceIn(0, pages.lastIndex)
                    val maxShownZero = when (slot) {
                        is ReaderVirtualSlot.DoublePair -> maxOf(slot.firstPage.index, slot.secondPage.index)
                        else -> slot.primaryPageZero
                    }
                    if (maxShownZero >= pages.lastIndex) {
                        detail?.let { markCurrentGalleryCompletedIfNeeded(it) }
                    }
                }
            }
    }

    LaunchedEffect(isPagerUserDragged, isListMode) {
        if (isListMode) return@LaunchedEffect
        if (isPagerUserDragged) {
            hudState = hudMachine.onPagerDragStarted(suppressed = isScrubbing)
        }
    }

    LaunchedEffect(listState, isListMode, isWebtoon, pages.size) {
        if (!isListMode || pages.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val lastIdx = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: firstIdx
            firstIdx to lastIdx
        }
            .distinctUntilChanged()
            .collect { (firstIdx, lastIdx) ->
                if (currentSyncingTransition) return@collect
                val rawFirstPageIdx = if (isWebtoon) firstIdx - 1 else firstIdx
                val rawLastPageIdx = if (isWebtoon) lastIdx - 1 else lastIdx
                onEndContinuitySlot = rawFirstPageIdx >= pages.size
                currentPageZero = rawFirstPageIdx.coerceIn(0, pages.lastIndex)
                if (rawLastPageIdx >= pages.lastIndex) {
                    detail?.let { markCurrentGalleryCompletedIfNeeded(it) }
                }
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

    fun jumpToPageZero(
        targetZero: Int,
        animate: Boolean = true,
        recordInUndoStack: Boolean = false
    ) {
        if (pages.isEmpty()) return
        val clamped = targetZero.coerceIn(0, pages.lastIndex)
        val originOneBased = currentPageZero + 1
        val targetOneBased = clamped + 1
        if (recordInUndoStack && abs(targetOneBased - originOneBased) >= ReaderLocationTracker.MIN_JUMP_DELTA_PAGES) {
            locationState = ReaderLocationTracker.recordJump(
                state = locationState,
                fromPageOneBased = originOneBased,
                toPageOneBased = targetOneBased,
                totalPages = pages.size
            )
            undoFlashEpoch++
        }
        onEndContinuitySlot = false
        pagedTurnJob?.cancel()
        pagedTurnJob = null
        pendingPagedSlot = -1
        currentPageZero = clamped
        scope.launch {
            if (isListMode) {
                listState.scrollToItem(if (isWebtoon) (if (clamped == 0) 0 else clamped + 1) else clamped)
            } else if (virtualSlots.isNotEmpty()) {
                val targetSlot = ReaderVisualPolicy.slotIndexForPageZero(virtualSlots, clamped)
                if (animate && abs(targetSlot - pagerState.currentPage) <= 2) {
                    pagerState.animateScrollToPage(targetSlot)
                } else {
                    pagerState.scrollToPage(targetSlot)
                }
            }
        }
    }

    fun stepReaderByDirection(forward: Boolean) {
        if (pages.isEmpty()) return
        if (isWebtoon) {
            val stepPx = (readerViewportHeightPx.takeIf { it > 0 } ?: view.height.coerceAtLeast(600)) * 0.78f
            scope.launch {
                listState.animateScrollBy(if (forward) stepPx else -stepPx)
            }
        } else if (isVertical) {
            val next = if (forward) currentPageZero + 1 else currentPageZero - 1
            jumpToPageZero(next, animate = true, recordInUndoStack = false)
        } else if (virtualSlots.isNotEmpty()) {
            val baseSlot = if (pagedTurnJob?.isActive == true && pendingPagedSlot >= 0) {
                pendingPagedSlot
            } else {
                pagerState.currentPage
            }
            val nextSlot = (if (forward) baseSlot + 1 else baseSlot - 1)
                .coerceIn(0, virtualSlots.lastIndex)
            pendingPagedSlot = nextSlot
            val targetSlotObj = virtualSlots.getOrNull(nextSlot)
            if (targetSlotObj is ReaderVirtualSlot.EndContinuity) {
                onEndContinuitySlot = true
                currentSliceHalf = null
                currentPageZero = pages.lastIndex
            } else if (targetSlotObj != null) {
                onEndContinuitySlot = false
                currentSliceHalf = (targetSlotObj as? ReaderVirtualSlot.Single)?.sliceHalf
                currentPageZero = targetSlotObj.primaryPageZero.coerceIn(0, pages.lastIndex)
            }
            val rapidCatchUp = reduceMotion || abs(nextSlot - pagerState.currentPage) >= 2
            pagedTurnJob?.cancel()
            pagedTurnJob = scope.launch {
                try {
                    if (rapidCatchUp) {
                        pagerState.scrollToPage(nextSlot)
                    } else {
                        pagerState.animateScrollToPage(
                            page = nextSlot,
                            animationSpec = tween(
                                durationMillis = 175,
                                easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                            )
                        )
                    }
                } finally {
                    if (pendingPagedSlot == nextSlot) {
                        pendingPagedSlot = -1
                    }
                }
            }
        }
    }

    val shouldInterceptVolumeKeys = settings.volumeOverride &&
        pages.isNotEmpty() &&
        actionSheetTarget == null &&
        !showJumpSheet &&
        !showNotesSheet &&
        !showVisualStudio &&
        !readingModeMenuExpanded &&
        !hudState.topBarVisible &&
        !hudState.bottomBarVisible

    if (shouldInterceptVolumeKeys) {
        LaunchedEffect(volumeKeyEvents, settings.volumeSide, pages.size, isWebtoon, virtualSlots.size) {
            volumeKeyEvents.collect { keyCode ->
                val forward = if (settings.volumeSide) {
                    keyCode == KeyEvent.KEYCODE_VOLUME_UP
                } else {
                    keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                }
                stepReaderByDirection(forward)
            }
        }
    }

    val initialScale = (settings.defaultZoomPercent / 100f).coerceIn(1f, 4f)
    val detectedBgArgb = rawCropByPage[currentPageZero]?.bgArgb
    val targetCanvasBg = ReaderVisualPolicy.resolveCanvasBackground(
        mode = effectiveDisplayParams.backgroundMode,
        isAmoledTheme = fluent.isAmoled,
        themeCanvas = fluent.canvas,
        detectedPageBgArgb = detectedBgArgb
    )
    val animatedCanvasBgState = animateColorAsState(
        targetValue = targetCanvasBg,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "readerSmartCanvasBg"
    )
    val pageColorFilter = remember(effectiveDisplayParams) {
        ReaderVisualPolicy.buildDisplayColorFilter(effectiveDisplayParams)
    }
    val subZeroDimAlpha = ReaderVisualPolicy.resolveSubZeroDimOverlayAlpha(effectiveDisplayParams.brightnessLevel)
    val topBarHeightDp = with(density) { measuredTopBarPx.toDp() }.coerceAtLeast(64.dp)
    val pageLoadStates = remember(activeGalleryId, activeLocalPathForNotes) { mutableStateMapOf<Int, Pair<Boolean, Boolean>>() }

    fun exitReaderCleanly() {
        val activity = context.findActivity()
        if (activity != null) {
            WindowCompat.getInsetsController(activity.window, view)
                .show(WindowInsetsCompat.Type.systemBars())
        }
        onBack()
    }

    BackHandler(enabled = showVisualStudio) {
        showVisualStudio = false
    }
    BackHandler(enabled = !showVisualStudio) {
        if (readingModeMenuExpanded) {
            readingModeMenuExpanded = false
        } else if (settings.readerConfirmExitOnBack) {
            val now = SystemClock.uptimeMillis()
            if (now - lastBackSwipeUptimeMs <= 1800L) {
                exitReaderCleanly()
            } else {
                lastBackSwipeUptimeMs = now
                container.statusFeedback.show("Swipe back again to exit", 1800L)
            }
        } else {
            exitReaderCleanly()
        }
    }

    fun toggleCurrentGalleryFavorite() {
        val d = detail ?: return
        if (d.id <= 0) return
        val nextFav = !isFavorited
        isFavorited = nextFav
        container.galleryDetailCache.updateBadges(galleryId = d.id, isFavorite = nextFav)
        container.appScope.launch {
            if (nextFav) {
                container.database.addFavorite(d)
            } else {
                container.database.removeFavorite(d.id)
            }
            val report = container.favoriteSyncEngine.syncOrQueueSingleFavorite(d.id, nextFav)
            container.statusFeedback.show(report.userMessage)
        }
    }

    fun toggleCurrentGalleryCompleted() {
        val d = detail ?: return
        if (d.id <= 0) return
        val nextDone = !isCompletedStatus
        isCompletedStatus = nextDone
        container.appScope.launch {
            if (nextDone) {
                val existing = container.database.getAllStatuses()
                    .firstOrNull { it.name.equals(COMPLETED_STATUS_NAME, ignoreCase = true) }
                    ?: ReadingStatus(COMPLETED_STATUS_NAME, COMPLETED_STATUS_DEFAULT_COLOR)
                container.database.setGalleryStatus(d, existing)
                container.readingAnalyticsStore.recordGalleryCompleted(
                    galleryId = d.id,
                    localPath = d.localFolderPath ?: localPath,
                    incognito = container.incognitoActive.value
                )
                container.galleryDetailCache.updateBadges(
                    galleryId = d.id,
                    readingStatus = existing,
                    updateStatus = true
                )
                container.statusFeedback.show("Marked as Completed")
            } else {
                container.database.setGalleryStatus(d, null)
                container.readingAnalyticsStore.removeGalleryCompleted(
                    galleryId = d.id,
                    localPath = d.localFolderPath ?: localPath
                )
                container.galleryDetailCache.updateBadges(
                    galleryId = d.id,
                    readingStatus = null,
                    updateStatus = true
                )
                container.statusFeedback.show("Cleared Completed status")
            }
        }
    }

    @Composable
    fun RenderContinuitySlot(embeddedInLazyList: Boolean) {
        val networkTransport by container.networkMonitor.transport.collectAsState()
        val isOnline = networkTransport != com.kana.meta.data.network.TransportKind.OFFLINE
        ReaderContinuityCard(
            galleryTitle = detail?.displayTitle(settings.titleType) ?: "Gallery #$activeGalleryId",
            totalPages = pages.size,
            isFavorited = isFavorited,
            isCompletedStatus = isCompletedStatus,
            nextPartCandidate = adjacentSeriesParts.nextPart,
            previousPartCandidate = adjacentSeriesParts.previousPart,
            previousPartNumber = adjacentSeriesParts.previousPartNumber,
            nextPartNumber = adjacentSeriesParts.nextPartNumber,
            similarInLibrary = similarInLibrary,
            localCoverPathsById = localCoverPathsById,
            onToggleFavorite = ::toggleCurrentGalleryFavorite,
            onToggleCompleted = ::toggleCurrentGalleryCompleted,
            onReadGalleryNow = onReadGalleryNow,
            onOpenGalleryDetail = onOpenGalleryDetail,
            onFinishAndExit = ::exitReaderCleanly,
            isOnline = isOnline,
            embeddedInLazyList = embeddedInLazyList
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind { drawRect(animatedCanvasBgState.value) }
            .onSizeChanged { sz ->
                if (sz.width > 0 && sz.width != readerViewportWidthPx) {
                    readerViewportWidthPx = sz.width
                }
                if (sz.height > 0 && sz.height != readerViewportHeightPx) {
                    readerViewportHeightPx = sz.height
                }
            }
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
                    actionLabel = "Retry",
                    onAction = { reloadNonce++ },
                    secondaryActionLabel = "Go Back",
                    onSecondaryAction = ::exitReaderCleanly
                )
            }
            pages.isNotEmpty() -> {
                val scanRescueActive = effectiveDisplayParams.colorPreset == ReaderColorPreset.SCAN_RESCUE
                val needSmartBackgroundOrLevels = effectiveAutoCrop ||
                    effectiveDisplayParams.backgroundMode == ReaderBackgroundMode.SMART_ADAPTIVE ||
                    scanRescueActive
                CompositionLocalProvider(
                    LocalPageColorFilter provides pageColorFilter,
                    LocalDisplayAdjustmentParams provides effectiveDisplayParams,
                    LocalAdaptiveScanRescueEnabled provides scanRescueActive
                ) {
                    AnimatedContent(
                        targetState = effectiveReadingMode,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            fadeIn(
                                tween(
                                    durationMillis = if (reduceMotion) 110 else 220,
                                    easing = LucianMotionTokens.Ease
                                )
                            ) togetherWith fadeOut(
                                tween(
                                    durationMillis = if (reduceMotion) 90 else 160,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        },
                        label = "readerCanvasModeSwap"
                    ) { shownReadingMode ->
                        when (shownReadingMode) {
                            ReadingMode.WEBTOON -> {
                                WebtoonZoomContainer(
                                    listState = webtoonListState,
                                    hasTopSpacerItem = true,
                                    pageCount = pages.size,
                                    tapZoneLayout = activeTapZoneLayout,
                                    tapInvertMode = activeTapInvertMode,
                                    zoomEnabled = settings.readerEnableZoom,
                                    centerTapHudEnabled = settings.readerCenterTapHudToggle,
                                    onTapPrev = { stepReaderByDirection(forward = false) },
                                    onTapNext = { stepReaderByDirection(forward = true) },
                                    onTapMenu = {
                                        hudState = hudMachine.onCenterImageTapped(
                                            allowOpenFromHidden = settings.readerCenterTapHudToggle
                                        )
                                    },
                                    onLongPressPageIndex = { idx ->
                                        val targetPage = pages.getOrNull(idx) ?: return@WebtoonZoomContainer
                                        val statePair = pageLoadStates[idx]
                                        val ready = statePair?.first ?: true
                                        val failed = statePair?.second ?: false
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        actionSheetTarget = LongPressedPageTarget(
                                            page = targetPage,
                                            isReady = ready,
                                            isFailed = failed
                                        )
                                    },
                                    onTransformActiveChanged = { active ->
                                        webtoonTransformActive = active
                                    },
                                    onUserTouchChanged = { touching ->
                                        userTouchingPage = touching
                                    },
                                    onScaleChanged = { scale ->
                                        webtoonZoomScale = scale
                                    }
                                ) {
                                    val zoomBottomClearanceDp = if (webtoonZoomScale > 1.01f && readerViewportHeightPx > 0) {
                                        with(density) {
                                            (readerViewportHeightPx.toFloat() * (1f - 1f / webtoonZoomScale))
                                                .coerceAtLeast(0f)
                                                .toDp()
                                        }
                                    } else {
                                        0.dp
                                    }
                                    LazyColumn(
                                        state = webtoonListState,
                                        userScrollEnabled = !webtoonTransformActive,
                                        contentPadding = PaddingValues(bottom = zoomBottomClearanceDp),
                                        modifier = Modifier.fillMaxSize(),
                                        verticalArrangement = Arrangement.spacedBy(0.dp)
                                    ) {
                                        item(key = "webtoon_top_spacer", contentType = "webtoon_spacer") {
                                            Spacer(Modifier.height(topBarHeightDp))
                                        }
                                        itemsIndexed(
                                            items = pages,
                                            key = { _, p -> "reader_page_${p.index}" },
                                            contentType = { _, _ -> "reader_page" }
                                        ) { _, pageItem ->
                                            val stabilizedCrop by remember(pageItem.index, effectiveAutoCrop, rawCropByPage) {
                                                androidx.compose.runtime.derivedStateOf {
                                                    if (effectiveAutoCrop) {
                                                        container.readerCropRepository.stabilizeForPage(
                                                            pageIndex = pageItem.index,
                                                            rawByPageIndex = rawCropByPage
                                                        )
                                                    } else {
                                                        rawCropByPage[pageItem.index]
                                                    }
                                                }
                                            }
                                            ZoomableMangaPage(
                                                galleryId = activeGalleryId,
                                                page = pageItem,
                                                initialScale = 1f,
                                                inVerticalList = true,
                                                webtoonMode = true,
                                                tapZoneLayout = activeTapZoneLayout,
                                                onTapPrev = {},
                                                onTapNext = {},
                                                onTapMenu = {},
                                                autoCropBorders = effectiveAutoCrop,
                                                cropRepository = container.readerCropRepository,
                                                stabilizedCropMetrics = stabilizedCrop,
                                                onRawCropAnalyzed = if (needSmartBackgroundOrLevels) {
                                                    { idx, metrics -> rawCropByPage[idx] = metrics }
                                                } else {
                                                    null
                                                },
                                                dataUsageType = dataUsageType,
                                                localLibraryIndex = container.localLibraryIndex,
                                                isParentScrolling = { webtoonListState.isScrollInProgress },
                                                externalTransformPaused = { webtoonTransformActive },
                                                onPageLoadStateChanged = { idx, ready, failed ->
                                                    pageLoadStates[idx] = ready to failed
                                                }
                                            )
                                        }
                                        item(key = "reader_continuity_footer", contentType = "continuity_footer") {
                                            RenderContinuitySlot(embeddedInLazyList = true)
                                        }
                                    }
                                }
                            }

                            ReadingMode.VERTICAL -> {
                                LazyColumn(
                                    state = verticalListState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    itemsIndexed(
                                        items = pages,
                                        key = { _, p -> "reader_page_${p.index}" },
                                        contentType = { _, _ -> "reader_page" }
                                    ) { _, pageItem ->
                                        val stabilizedCrop by remember(pageItem.index, effectiveAutoCrop, rawCropByPage) {
                                            androidx.compose.runtime.derivedStateOf {
                                                if (effectiveAutoCrop) {
                                                    container.readerCropRepository.stabilizeForPage(
                                                        pageIndex = pageItem.index,
                                                        rawByPageIndex = rawCropByPage
                                                    )
                                                } else {
                                                    rawCropByPage[pageItem.index]
                                                }
                                            }
                                        }
                                        ZoomableMangaPage(
                                            galleryId = activeGalleryId,
                                            page = pageItem,
                                            initialScale = if (settings.readerEnableZoom) initialScale else 1f,
                                            inVerticalList = true,
                                            webtoonMode = false,
                                            tapZoneLayout = activeTapZoneLayout,
                                            tapInvertMode = activeTapInvertMode,
                                            customTapZoneConfig = settings.readerCustomTapZoneConfig,
                                            zoomEnabled = settings.readerEnableZoom,
                                            centerTapHudEnabled = settings.readerCenterTapHudToggle,
                                            useRtl = false,
                                            navigateToPan = settings.readerNavigateToPan,
                                            autoCropBorders = effectiveAutoCrop,
                                            cropRepository = container.readerCropRepository,
                                            stabilizedCropMetrics = stabilizedCrop,
                                            onRawCropAnalyzed = if (needSmartBackgroundOrLevels) {
                                                { idx, metrics -> rawCropByPage[idx] = metrics }
                                            } else {
                                                null
                                            },
                                            dataUsageType = dataUsageType,
                                            localLibraryIndex = container.localLibraryIndex,
                                            isParentScrolling = { verticalListState.isScrollInProgress },
                                            onUserTouchChanged = { userTouchingPage = it },
                                            onTapPrev = { stepReaderByDirection(forward = false) },
                                            onTapNext = { stepReaderByDirection(forward = true) },
                                            onTapMenu = {
                                                hudState = hudMachine.onCenterImageTapped(
                                                    allowOpenFromHidden = settings.readerCenterTapHudToggle
                                                )
                                            },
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
                                    item(key = "reader_continuity_footer", contentType = "continuity_footer") {
                                        RenderContinuitySlot(embeddedInLazyList = true)
                                    }
                                }
                            }

                            ReadingMode.PAGED -> {
                                val slotsForPaged = if (virtualSlots.isNotEmpty()) virtualSlots else lastPagedSlots
                                HorizontalPager(
                                    state = pagerState,
                                    reverseLayout = effectiveUseRtl,
                                    beyondViewportPageCount = settings.offscreenLimit.coerceIn(1, 3),
                                    flingBehavior = PagerDefaults.flingBehavior(
                                        state = pagerState,
                                        snapPositionalThreshold = 0.35f
                                    ),
                                    modifier = Modifier.fillMaxSize()
                                ) { slotIdx ->
                                    when (val slot = slotsForPaged.getOrNull(slotIdx)) {
                                        is ReaderVirtualSlot.Single -> {
                                            val pageItem = slot.page
                                            val shouldRunCrop = needSmartBackgroundOrLevels ||
                                                slot.sliceHalf != null ||
                                                effectiveSpreadMode == ReaderSpreadMode.SPLIT_WIDE
                                            val stabilizedCrop by remember(pageItem.index, effectiveAutoCrop, rawCropByPage) {
                                                androidx.compose.runtime.derivedStateOf {
                                                    if (effectiveAutoCrop) {
                                                        container.readerCropRepository.stabilizeForPage(
                                                            pageIndex = pageItem.index,
                                                            rawByPageIndex = rawCropByPage
                                                        )
                                                    } else {
                                                        rawCropByPage[pageItem.index]
                                                    }
                                                }
                                            }
                                            ZoomableMangaPage(
                                                galleryId = activeGalleryId,
                                                page = pageItem,
                                                initialScale = if (settings.readerEnableZoom) initialScale else 1f,
                                                inVerticalList = false,
                                                webtoonMode = false,
                                                tapZoneLayout = activeTapZoneLayout,
                                                tapInvertMode = activeTapInvertMode,
                                                customTapZoneConfig = settings.readerCustomTapZoneConfig,
                                                zoomEnabled = settings.readerEnableZoom,
                                                centerTapHudEnabled = settings.readerCenterTapHudToggle,
                                                useRtl = effectiveUseRtl,
                                                navigateToPan = settings.readerNavigateToPan,
                                                autoCropBorders = effectiveAutoCrop,
                                                sliceHalf = slot.sliceHalf,
                                                cropRepository = container.readerCropRepository,
                                                stabilizedCropMetrics = stabilizedCrop,
                                                onRawCropAnalyzed = if (shouldRunCrop) {
                                                    { idx, metrics -> rawCropByPage[idx] = metrics }
                                                } else {
                                                    null
                                                },
                                                dataUsageType = dataUsageType,
                                                localLibraryIndex = container.localLibraryIndex,
                                                isParentScrolling = { isPagerUserDragged },
                                                onUserTouchChanged = { userTouchingPage = it },
                                                onTapPrev = { stepReaderByDirection(forward = false) },
                                                onTapNext = { stepReaderByDirection(forward = true) },
                                                onTapMenu = {
                                                    hudState = hudMachine.onCenterImageTapped(
                                                        allowOpenFromHidden = settings.readerCenterTapHudToggle
                                                    )
                                                },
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
                                        is ReaderVirtualSlot.DoublePair -> {
                                            DoublePairMangaSpread(
                                                galleryId = activeGalleryId,
                                                firstPage = slot.firstPage,
                                                secondPage = slot.secondPage,
                                                rtlOrder = slot.rtlOrder,
                                                initialScale = if (settings.readerEnableZoom) initialScale else 1f,
                                                tapZoneLayout = activeTapZoneLayout,
                                                tapInvertMode = activeTapInvertMode,
                                                customTapZoneConfig = settings.readerCustomTapZoneConfig,
                                                zoomEnabled = settings.readerEnableZoom,
                                                centerTapHudEnabled = settings.readerCenterTapHudToggle,
                                                navigateToPan = settings.readerNavigateToPan,
                                                dataUsageType = dataUsageType,
                                                localLibraryIndex = container.localLibraryIndex,
                                                cropRepository = container.readerCropRepository,
                                                onRawCropAnalyzed = if (needSmartBackgroundOrLevels) {
                                                    { idx, metrics -> rawCropByPage[idx] = metrics }
                                                } else {
                                                    null
                                                },
                                                isParentScrolling = { isPagerUserDragged },
                                                onUserTouchChanged = { userTouchingPage = it },
                                                onTapPrev = { stepReaderByDirection(forward = false) },
                                                onTapNext = { stepReaderByDirection(forward = true) },
                                                onTapMenu = {
                                                    hudState = hudMachine.onCenterImageTapped(
                                                        allowOpenFromHidden = settings.readerCenterTapHudToggle
                                                    )
                                                },
                                                onLongPressHalf = { pickedPage, isReady, isFailed ->
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    actionSheetTarget = LongPressedPageTarget(
                                                        page = pickedPage,
                                                        isReady = isReady,
                                                        isFailed = isFailed
                                                    )
                                                }
                                            )
                                        }
                                        ReaderVirtualSlot.EndContinuity -> {
                                            RenderContinuitySlot(embeddedInLazyList = false)
                                        }
                                        null -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (subZeroDimAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = subZeroDimAlpha))
            )
        }

        TapZonePreviewOverlay(
            visible = tapZonePreviewVisible,
            layout = activeTapZoneLayout,
            useRtl = effectiveUseRtl && !isListMode,
            invertMode = activeTapInvertMode,
            readingMode = effectiveReadingMode,
            customConfig = settings.readerCustomTapZoneConfig
        )

        AnimatedVisibility(
            visible = hudState.topBarVisible && !showVisualStudio,
            enter = if (reduceMotion) {
                fadeIn(tween(110, easing = LucianMotionTokens.Ease))
            } else {
                fadeIn(tween(170, easing = LucianMotionTokens.Ease)) +
                    slideInVertically(tween(190, easing = LucianMotionTokens.Ease)) { -it }
            },
            exit = if (reduceMotion) {
                fadeOut(tween(90, easing = LucianMotionTokens.Ease))
            } else {
                fadeOut(tween(150, easing = LucianMotionTokens.Ease)) +
                    slideOutVertically(tween(160, easing = LucianMotionTokens.Ease)) { -it }
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            val topBarBgColor = fluent.navBarBg.copy(alpha = 0.94f)
            val topBarStrokeColor = fluent.navBarStroke
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(1f)
                    .background(topBarBgColor)
                    .drawBehind {
                        val strokePx = 0.75.dp.toPx()
                        val y = size.height - strokePx * 0.5f
                        drawLine(
                            color = topBarStrokeColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = strokePx
                        )
                    }
                    .onSizeChanged { size ->
                        if (size.height > 0 && abs(size.height - measuredTopBarPx) > 2) {
                            measuredTopBarPx = size.height
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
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

                    val currentOneBased = currentPageZero + 1
                    val isCurrentPinned = locationState.pinnedPageOneBased == currentOneBased
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = {
                                    locationState = ReaderLocationTracker.togglePin(
                                        state = locationState,
                                        pageOneBased = currentOneBased,
                                        totalPages = totalPages
                                    )
                                    if (locationState.pinnedPageOneBased == currentOneBased) {
                                        container.statusFeedback.show("Pinned reference page $currentOneBased")
                                    } else {
                                        container.statusFeedback.show("Cleared reference pin")
                                    }
                                },
                                onLongClick = {
                                    val pin = locationState.pinnedPageOneBased
                                    if (pin in 1..totalPages && pin != currentOneBased) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        jumpToPageZero(pin - 1, animate = false, recordInUndoStack = true)
                                    }
                                }
                            ),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCurrentPinned) fluent.warning.copy(alpha = 0.16f) else fluent.surface,
                        border = BorderStroke(1.dp, if (isCurrentPinned) fluent.warning else fluent.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = if (isCurrentPinned) "Unpin reference page" else "Pin reference page",
                                tint = if (isCurrentPinned) fluent.warning else fluent.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    val hasNamedBookmarkHere = currentOneBased in namedBookmarkPages
                    key(currentOneBased) {
                        LucianBookmarkRibbonButton(
                            isBookmarked = hasNamedBookmarkHere,
                            onClick = {
                                val p = currentPageZero + 1
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (hasNamedBookmarkHere) {
                                    container.galleryNotesStore.removeBookmark(
                                        galleryId = activeGalleryId,
                                        localPath = activeLocalPathForNotes,
                                        pageOneBased = p
                                    )
                                    container.statusFeedback.show("Removed page $p bookmark (hold for notes)")
                                } else {
                                    container.galleryNotesStore.upsertBookmark(
                                        galleryId = activeGalleryId,
                                        localPath = activeLocalPathForNotes,
                                        pageOneBased = p,
                                        label = ""
                                    )
                                    val curSession = resumeSession
                                    if (curSession != null && curSession.protectedJumpMode) {
                                        val dec = ResumeProgressPolicy.evaluateInReaderPageChange(
                                            state = curSession,
                                            newPage = p,
                                            isExplicitBookmark = true
                                        )
                                        resumeSession = dec.nextState
                                        bookmarkedPage = p
                                        if (activeGalleryId > 0) {
                                            container.galleryDetailCache.updateBadges(
                                                galleryId = activeGalleryId,
                                                resumePage = p
                                            )
                                            container.persistResumePageAsync(activeGalleryId, p, activeLocalPathForNotes)
                                        } else {
                                            container.persistArchiveResumePage(activeLocalPathForNotes, p)
                                        }
                                    }
                                    container.statusFeedback.show("Bookmarked page $p (hold for notes)")
                                }
                            },
                            modifier = Modifier.size(44.dp),
                            compactIconOnly = true,
                            iconSize = 20.dp,
                            contentDescription = if (hasNamedBookmarkHere) {
                                "Remove page $currentOneBased bookmark or hold for notes"
                            } else {
                                "Bookmark page $currentOneBased or hold for notes"
                            },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showNotesSheet = true
                            }
                        )
                    }

                    val hasStudioCustomizations = activeOverride != null ||
                        manualReadingModeOverride != null ||
                        !effectiveDisplayParams.isDefaultVisuals ||
                        effectiveAutoCrop ||
                        effectiveSpreadMode != ReaderSpreadMode.SINGLE ||
                        autoScrollActive
                    Surface(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showVisualStudio = true },
                        shape = RoundedCornerShape(12.dp),
                        color = if (hasStudioCustomizations) fluent.accentContainer else fluent.surface,
                        border = BorderStroke(1.dp, if (hasStudioCustomizations) fluent.accent else fluent.border)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = "Reader visual and layout studio",
                                tint = if (hasStudioCustomizations) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Box {
                        val modeIcon = when (effectiveReadingMode) {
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
                                    contentDescription = "Reading mode: ${effectiveReadingMode.displayLabel}",
                                    tint = fluent.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = readingModeMenuExpanded && !com.kana.meta.ui.theme.LocalSessionLocked.current,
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
                                        applyReadingModeSelection(mode)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (pages.isNotEmpty() && !showVisualStudio && !onEndContinuitySlot) {
            val activeOneBased = if (isScrubbing && scrubPreviewPageOneBased > 0) {
                scrubPreviewPageOneBased
            } else {
                currentPageZero + 1
            }
            val undoTarget = locationState.lastUndoPageOneBased?.takeIf { it != activeOneBased }
            val redoTarget = locationState.lastRedoPageOneBased?.takeIf { it != activeOneBased }
            val pinTarget = locationState.pinnedPageOneBased.takeIf { it in 1..totalPages && it != activeOneBased }
            val showJumpChips = !isScrubbing &&
                (hudState.bottomBarVisible || undoFlashVisible) &&
                (undoTarget != null || redoTarget != null || (hudState.bottomBarVisible && pinTarget != null))

            val leftHandedDock = settings.readerLeftHandedControls

            Column(
                modifier = Modifier
                    .align(if (leftHandedDock) Alignment.BottomStart else Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = if (leftHandedDock) Alignment.Start else Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FluentExpandableSection(visible = autoScrollActive) {
                    AutoScrollFloatingPill(
                        active = autoScrollActive,
                        speedDpPerSec = settings.readerAutoScrollSpeedDp,
                        onToggleActive = { autoScrollActive = !autoScrollActive },
                        onStepSpeed = { step ->
                            container.settingsStore.setReaderAutoScrollSpeedDp(
                                (settings.readerAutoScrollSpeedDp + step).coerceIn(30, 360)
                            )
                        }
                    )
                }

                AnimatedVisibility(
                    visible = showJumpChips,
                    enter = if (reduceMotion) {
                        fadeIn(tween(110, easing = LucianMotionTokens.Ease))
                    } else {
                        fadeIn(tween(150, easing = LucianMotionTokens.Ease)) +
                            slideInVertically(tween(170, easing = LucianMotionTokens.Ease)) { it / 2 }
                    },
                    exit = if (reduceMotion) {
                        fadeOut(tween(90, easing = LucianMotionTokens.Ease))
                    } else {
                        fadeOut(tween(130, easing = LucianMotionTokens.Ease)) +
                            slideOutVertically(tween(140, easing = LucianMotionTokens.Ease)) { it / 2 }
                    }
                ) {
                    Row(
                        modifier = Modifier.animateContentSize(
                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                durationMillis = 220,
                                easing = LucianMotionTokens.Ease,
                                reduceMotion = reduceMotion
                            )
                        ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (pinTarget != null && hudState.bottomBarVisible) {
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        jumpToPageZero(pinTarget - 1, animate = false, recordInUndoStack = true)
                                    },
                                shape = CircleShape,
                                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                                border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.70f)),
                                shadowElevation = 4.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PushPin,
                                        contentDescription = null,
                                        tint = fluent.warning,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "P.$pinTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary
                                    )
                                }
                            }
                        }

                        if (undoTarget != null) {
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val res = ReaderLocationTracker.undo(
                                            state = locationState,
                                            currentPageOneBased = currentPageZero + 1,
                                            totalPages = totalPages
                                        )
                                        if (res != null) {
                                            locationState = res.second
                                            jumpToPageZero(res.first - 1, animate = false, recordInUndoStack = false)
                                            undoFlashEpoch++
                                        }
                                    },
                                shape = CircleShape,
                                color = fluent.surfaceElevated.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.65f)),
                                shadowElevation = 4.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                                        contentDescription = "Return to page $undoTarget",
                                        tint = fluent.accent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Return to P.$undoTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary
                                    )
                                }
                            }
                        }

                        if (redoTarget != null) {
                            Surface(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val res = ReaderLocationTracker.redo(
                                            state = locationState,
                                            currentPageOneBased = currentPageZero + 1,
                                            totalPages = totalPages
                                        )
                                        if (res != null) {
                                            locationState = res.second
                                            jumpToPageZero(res.first - 1, animate = false, recordInUndoStack = false)
                                            undoFlashEpoch++
                                        }
                                    },
                                shape = CircleShape,
                                color = fluent.surfaceElevated.copy(alpha = 0.95f),
                                border = BorderStroke(1.dp, fluent.borderStrong),
                                shadowElevation = 4.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                                        contentDescription = "Forward to page $redoTarget",
                                        tint = fluent.accent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "P.$redoTarget",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = fluent.textPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                if (hudState.bottomBarVisible || hudState.cornerPillVisible) {
                    val cornerPillLabel = ReaderLocationTracker.formatCornerPillText(
                        mode = cornerPillMode,
                        currentPageOneBased = activeOneBased,
                        totalPages = totalPages,
                        secondsPerPage = medianSecondsPerPage,
                        clockText = clockText
                    )
                    MorphingReaderDock(
                        expanded = hudState.bottomBarVisible,
                        currentPageOneBased = activeOneBased,
                        totalPages = totalPages,
                        cornerPillLabel = cornerPillLabel,
                        cornerPillSwapKey = cornerPillMode,
                        isCurrentBookmarked = bookmarkedPage == activeOneBased || activeOneBased in namedBookmarkPages,
                        bookmarkedPageOneBased = bookmarkedPage,
                        pinnedPageOneBased = locationState.pinnedPageOneBased,
                        checkpointPagesOneBased = locationState.undoPagesOneBased,
                        namedBookmarkPagesOneBased = namedBookmarkPages,
                        useRtl = effectiveUseRtl && !isListMode,
                        leftHanded = leftHandedDock,
                        fineScrubScale = if (isScrubbing) fineScrubScale else 1f,
                        onFineScrubScaleChanged = { fineScrubScale = it },
                        onStepExactPage = { delta ->
                            if (pages.isNotEmpty()) {
                                val nextZero = (currentPageZero + delta).coerceIn(0, pages.lastIndex)
                                if (nextZero != currentPageZero) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    jumpToPageZero(nextZero, animate = true, recordInUndoStack = false)
                                }
                            }
                        },
                        onScrubStart = {
                            isScrubbing = true
                            scrubOriginPageOneBased = currentPageZero + 1
                            scrubPreviewPageOneBased = currentPageZero + 1
                        },
                        onPagePreview = { targetOneBased ->
                            scrubPreviewPageOneBased = targetOneBased
                            val now = SystemClock.uptimeMillis()
                            if (now - lastScrubDispatchUptimeMs >= 32L) {
                                lastScrubDispatchUptimeMs = now
                                jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = false)
                            }
                        },
                        onScrubEnd = { targetOneBased ->
                            isScrubbing = false
                            scrubPreviewPageOneBased = 0
                            if (abs(targetOneBased - scrubOriginPageOneBased) >= ReaderLocationTracker.MIN_JUMP_DELTA_PAGES) {
                                locationState = ReaderLocationTracker.recordJump(
                                    state = locationState,
                                    fromPageOneBased = scrubOriginPageOneBased,
                                    toPageOneBased = targetOneBased,
                                    totalPages = totalPages
                                )
                                undoFlashEpoch++
                            }
                            jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = false)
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
                        onCycleCornerPill = {
                            if (!settings.readerCenterTapHudToggle) {
                                hudState = hudMachine.onCornerPillTapped()
                            } else {
                                cornerPillModeKey = cornerPillMode.next().storageKey
                            }
                        },
                        onOpenJumpSheet = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showJumpSheet = true
                        }
                    )
                }
            }
        }

        var lastResolvedStudioPreview by remember(activeGalleryId, activeLocalPathForNotes) {
            mutableStateOf<String?>(null)
        }
        val studioPreviewPathOrUrl = remember(
            showVisualStudio,
            activeGalleryId,
            currentPageZero,
            pages,
            dataUsageType
        ) {
            if (!showVisualStudio) {
                null
            } else {
                pages.getOrNull(currentPageZero)?.let { p ->
                    val resolved = ReaderPageSourceResolver.resolve(
                        galleryId = activeGalleryId,
                        page = p,
                        dataUsageType = dataUsageType,
                        localLibraryIndex = container.localLibraryIndex
                    )
                    resolved.localFile?.absolutePath
                        ?: resolved.archiveUri
                        ?: resolved.remoteUrl
                        ?: p.imageUrl.takeIf { it.isNotBlank() }
                        ?: p.thumbUrl?.takeIf { it.isNotBlank() }
                }
            }
        }
        LaunchedEffect(showVisualStudio, studioPreviewPathOrUrl) {
            if (showVisualStudio) {
                lastResolvedStudioPreview = studioPreviewPathOrUrl
            }
        }
        val effectiveStudioPreviewPathOrUrl = if (showVisualStudio) {
            studioPreviewPathOrUrl
        } else {
            lastResolvedStudioPreview
        }

        ReaderVisualStudioOverlay(
            visible = showVisualStudio,
            galleryId = activeGalleryId,
            hasLayoutGalleryOverride = activeOverride?.hasLayoutOverride == true,
            hasVisualGalleryOverride = activeOverride?.hasVisualOverride == true,
            committedDisplayParams = effectiveDisplayParams,
            effectiveReadingMode = effectiveReadingMode,
            effectiveUseRtl = effectiveUseRtl,
            effectiveAutoCrop = effectiveAutoCrop,
            effectiveSpreadMode = effectiveSpreadMode,
            effectiveCoverSingle = effectiveCoverSingle,
            bleedCutout = settings.readerBleedCutout,
            keepScreenOn = settings.disableLock,
            tapZoneLayout = activeTapZoneLayout,
            tapInvertMode = activeTapInvertMode,
            customTapZoneConfig = settings.readerCustomTapZoneConfig,
            enableReaderZoom = settings.readerEnableZoom,
            enableCenterTapHudToggle = settings.readerCenterTapHudToggle,
            navigateToPan = settings.readerNavigateToPan,
            leftHandedControls = settings.readerLeftHandedControls,
            confirmExitOnBack = settings.readerConfirmExitOnBack,
            volumeOverride = settings.volumeOverride,
            volumeYieldMedia = settings.volumeYieldToPlayingMedia,
            autoScrollActive = autoScrollActive,
            autoScrollSpeedDp = settings.readerAutoScrollSpeedDp,
            currentPagePreviewPathOrUrl = effectiveStudioPreviewPathOrUrl,
            detectedPageBgArgb = detectedBgArgb,
            onDismiss = { showVisualStudio = false },
            onApplyDisplayParams = { nextDraft, galleryOnly ->
                if (galleryOnly && activeGalleryId > 0) {
                    val base = activeOverride ?: GalleryReaderOverride(galleryId = activeGalleryId)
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
                    container.statusFeedback.show("Applied display settings to #$activeGalleryId")
                } else {
                    container.settingsStore.applyReaderDisplayStudio(nextDraft)
                    if (activeOverride?.hasVisualOverride == true) {
                        container.readerOverridesStore.upsert(activeOverride.withoutVisualOverrides())
                    }
                    container.statusFeedback.show("Applied reader display defaults")
                }
            },
            onSelectReadingMode = { nextMode ->
                applyReadingModeSelection(nextMode)
            },
            onToggleUseRtl = { nextRtl ->
                if (activeOverride != null && activeOverride.hasLayoutOverride && activeGalleryId > 0) {
                    container.readerOverridesStore.upsert(activeOverride.copy(useRtl = nextRtl))
                } else {
                    container.settingsStore.setUseRtl(nextRtl)
                }
            },
            onToggleAutoCrop = { nextCrop ->
                if (activeOverride != null && activeOverride.hasLayoutOverride && activeGalleryId > 0) {
                    container.readerOverridesStore.upsert(activeOverride.copy(autoCropBorders = nextCrop))
                } else {
                    container.settingsStore.setReaderAutoCropBorders(nextCrop)
                }
            },
            onSelectSpreadMode = { nextSpread ->
                if (activeOverride != null && activeOverride.hasLayoutOverride && activeGalleryId > 0) {
                    container.readerOverridesStore.upsert(activeOverride.copy(spreadMode = nextSpread))
                } else {
                    container.settingsStore.setReaderSpreadMode(nextSpread)
                }
            },
            onToggleCoverSingle = { nextSingle ->
                if (activeOverride != null && activeOverride.hasLayoutOverride && activeGalleryId > 0) {
                    container.readerOverridesStore.upsert(activeOverride.copy(coverSingleInSpread = nextSingle))
                } else {
                    container.settingsStore.setReaderSpreadCoverSingle(nextSingle)
                }
            },
            onToggleBleedCutout = { container.settingsStore.setReaderBleedCutout(it) },
            onToggleKeepScreenOn = { container.settingsStore.setDisableLock(it) },
            onSelectTapZoneLayout = { layout ->
                container.settingsStore.setReaderTapZoneLayout(layout)
                if (layout.storageKey != 4) {
                    tapZonePreviewEpoch++
                }
            },
            onSelectTapInvertMode = { inv ->
                container.settingsStore.setReaderTapInvertMode(inv)
                tapZonePreviewEpoch++
            },
            onUpdateCustomTapZoneConfig = { cfg ->
                container.settingsStore.setReaderCustomTapZoneConfig(cfg)
            },
            onResetCustomTapZoneConfig = {
                container.settingsStore.resetReaderCustomTapZoneConfig()
            },
            onToggleEnableReaderZoom = { enabled ->
                container.settingsStore.setReaderEnableZoom(enabled)
            },
            onToggleCenterTapHud = { enabled ->
                container.settingsStore.setReaderCenterTapHudToggle(enabled)
            },
            onPreviewTapZones = { tapZonePreviewEpoch++ },
            onToggleNavigateToPan = { container.settingsStore.setReaderNavigateToPan(it) },
            onToggleLeftHandedControls = { container.settingsStore.setReaderLeftHandedControls(it) },
            onToggleConfirmExitOnBack = { container.settingsStore.setReaderConfirmExitOnBack(it) },
            onToggleVolumeYieldMedia = { container.settingsStore.setVolumeYieldToPlayingMedia(it) },
            onToggleAutoScroll = { autoScrollActive = it },
            onUpdateAutoScrollSpeed = { container.settingsStore.setReaderAutoScrollSpeedDp(it) },
            onSaveGalleryOverride = {
                if (activeGalleryId > 0) {
                    val base = activeOverride ?: GalleryReaderOverride(galleryId = activeGalleryId)
                    container.readerOverridesStore.upsert(
                        base.copy(
                            readingMode = effectiveReadingMode,
                            useRtl = effectiveUseRtl,
                            autoCropBorders = effectiveAutoCrop,
                            spreadMode = effectiveSpreadMode,
                            coverSingleInSpread = effectiveCoverSingle
                        )
                    )
                    container.statusFeedback.show("Saved reader layout for #$activeGalleryId")
                }
            },
            onClearGalleryOverride = {
                manualReadingModeOverride = null
                if (activeGalleryId > 0 && activeOverride != null) {
                    container.readerOverridesStore.upsert(activeOverride.withoutLayoutOverrides())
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
                container.galleryNotesStore.updateNote(activeGalleryId, activeLocalPathForNotes, memo)
                container.statusFeedback.show(if (memo.isBlank()) "Cleared memo" else "Saved gallery memo")
            },
            onUpsertBookmark = { pg, label ->
                container.galleryNotesStore.upsertBookmark(activeGalleryId, activeLocalPathForNotes, pg, label)
                container.statusFeedback.show("Saved bookmark at Page $pg")
            },
            onDeleteBookmark = { pg ->
                container.galleryNotesStore.removeBookmark(activeGalleryId, activeLocalPathForNotes, pg)
                container.statusFeedback.show("Removed Page $pg bookmark")
            },
            onJumpToBookmark = { pg ->
                jumpToPageZero((pg - 1).coerceIn(0, pages.lastIndex), animate = false, recordInUndoStack = true)
            }
        )
    }

    if (showJumpSheet && pages.isNotEmpty()) {
        JumpToPageSheet(
            currentPageOneBased = currentPageZero + 1,
            totalPages = totalPages,
            bookmarkedPageOneBased = bookmarkedPage,
            pinnedPageOneBased = locationState.pinnedPageOneBased,
            onDismiss = { showJumpSheet = false },
            onJumpToPage = { targetOneBased ->
                showJumpSheet = false
                jumpToPageZero(targetOneBased - 1, animate = false, recordInUndoStack = true)
            }
        )
    }

    val activeTarget = actionSheetTarget
    if (activeTarget != null) {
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
            onShowControls = {
                actionSheetTarget = null
                hudState = hudMachine.onCornerPillTapped()
            },
            onSavePage = {
                val pageToSave = activeTarget.page
                actionSheetTarget = null
                container.appScope.launch {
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
                        try {
                            context.startActivity(Intent.createChooser(shareIntent, "Share page"))
                        } catch (_: ActivityNotFoundException) {
                            container.statusFeedback.show("No app available to share image")
                        }
                    } else {
                        container.statusFeedback.show("Unable to prepare page for sharing")
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun JumpToPageSheet(
    currentPageOneBased: Int,
    totalPages: Int,
    bookmarkedPageOneBased: Int,
    pinnedPageOneBased: Int,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val fluent = LocalFluentColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var inputText by remember(currentPageOneBased) { mutableStateOf(currentPageOneBased.toString()) }
    val parsedTarget = inputText.trim().toIntOrNull()?.coerceIn(1, totalPages)

    com.kana.meta.ui.components.FluentModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        dragHandle = { FluentSheetDragHandle() },
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        com.kana.meta.ui.components.GlobalImeDismissHost(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Jump to Page (1 – $totalPages)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )

            OutlinedTextField(
                value = inputText,
                onValueChange = { next ->
                    if (next.length <= 6 && next.all { it.isDigit() }) {
                        inputText = next
                    }
                },
                singleLine = true,
                label = { Text("Page number") },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        if (parsedTarget != null) {
                            onJumpToPage(parsedTarget)
                        }
                    }
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .registerFocusedTextFieldBounds()
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                JumpQuickChip(label = "First (1)") { onJumpToPage(1) }
                if (currentPageOneBased > 10) {
                    JumpQuickChip(label = "-10") { onJumpToPage((currentPageOneBased - 10).coerceAtLeast(1)) }
                }
                if (currentPageOneBased + 10 <= totalPages) {
                    JumpQuickChip(label = "+10") { onJumpToPage((currentPageOneBased + 10).coerceAtMost(totalPages)) }
                }
                JumpQuickChip(label = "Last ($totalPages)") { onJumpToPage(totalPages) }
                if (bookmarkedPageOneBased in 2..totalPages && bookmarkedPageOneBased != currentPageOneBased) {
                    JumpQuickChip(label = "Resume (P.$bookmarkedPageOneBased)", accent = true) {
                        onJumpToPage(bookmarkedPageOneBased)
                    }
                }
                if (pinnedPageOneBased in 1..totalPages && pinnedPageOneBased != currentPageOneBased) {
                    JumpQuickChip(label = "Pinned (P.$pinnedPageOneBased)", accent = true) {
                        onJumpToPage(pinnedPageOneBased)
                    }
                }
            }

            Button(
                onClick = {
                    if (parsedTarget != null) {
                        onJumpToPage(parsedTarget)
                    }
                },
                enabled = parsedTarget != null,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (parsedTarget != null) "Go to Page $parsedTarget" else "Enter valid page",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        }
    }
}

@Composable
private fun JumpQuickChip(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (accent) fluent.accentContainer else fluent.surface,
        border = BorderStroke(1.dp, if (accent) fluent.accent.copy(alpha = 0.55f) else fluent.border)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = if (accent) fluent.accent else fluent.textPrimary,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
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
    onShowControls: () -> Unit = {},
    onSavePage: () -> Unit,
    onSharePage: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var sourceResolution by remember(target.page, resolvedLocalFile) { mutableStateOf<PageSourceResolution?>(null) }

    LaunchedEffect(target.page, resolvedLocalFile) {
        sourceResolution = container.pageImageSaver.inspectPageSource(target.page, resolvedLocalFile)
    }

    com.kana.meta.ui.components.FluentModalBottomSheet(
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
                iconRes = R.drawable.ic_meta_eye,
                title = "Show Controls",
                subtitle = "Open reader top bar, scrubber, and quick settings",
                enabled = true,
                onClick = onShowControls
            )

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MorphingReaderDock(
    expanded: Boolean,
    currentPageOneBased: Int,
    totalPages: Int,
    cornerPillLabel: String,
    cornerPillSwapKey: Any,
    isCurrentBookmarked: Boolean,
    bookmarkedPageOneBased: Int,
    pinnedPageOneBased: Int,
    checkpointPagesOneBased: List<Int>,
    namedBookmarkPagesOneBased: List<Int>,
    useRtl: Boolean,
    leftHanded: Boolean,
    fineScrubScale: Float,
    onFineScrubScaleChanged: (Float) -> Unit,
    onStepExactPage: (Int) -> Unit,
    onScrubStart: () -> Unit,
    onPagePreview: (Int) -> Unit,
    onScrubEnd: (Int) -> Unit,
    onHideHud: () -> Unit,
    onRestoreHud: () -> Unit,
    onCycleCornerPill: () -> Unit,
    onOpenJumpSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val transition = updateTransition(targetState = expanded, label = "reader_dock_morph")
    val cornerRadius by transition.animateDp(
        transitionSpec = {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 230,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        },
        label = "dockCorner"
    ) { isExpanded ->
        if (isExpanded) 20.dp else 24.dp
    }
    val surfaceElevation by transition.animateDp(
        transitionSpec = {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 230,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        },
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
                    animationSpec = if (reduceMotion) {
                        LucianMotionTokens.tweenOrInstant(
                            durationMillis = 1,
                            reduceMotion = true
                        )
                    } else {
                        spring(
                            dampingRatio = 0.88f,
                            stiffness = 420f
                        )
                    }
                )
                .then(if (expanded) Modifier.fillMaxWidth() else Modifier),
            shape = RoundedCornerShape(cornerRadius),
            color = if (expanded) fluent.navBarBg.copy(alpha = 0.95f) else fluent.surfaceElevated.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, if (expanded) fluent.navBarStroke else fluent.borderStrong),
            shadowElevation = surfaceElevation
        ) {
            transition.AnimatedContent(
                transitionSpec = {
                    fadeIn(
                        tween(
                            durationMillis = if (reduceMotion) 110 else 120,
                            easing = LucianMotionTokens.Ease
                        )
                    ) togetherWith fadeOut(
                        tween(
                            durationMillis = if (reduceMotion) 90 else 100,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                },
                contentAlignment = if (leftHanded) Alignment.CenterStart else Alignment.CenterEnd
            ) { isExpanded ->
                if (isExpanded) {
                    val fineLabel = when {
                        fineScrubScale <= 0.26f -> " · ¼× Precision"
                        fineScrubScale <= 0.51f -> " · ½× Fine"
                        else -> ""
                    }
                    val leftDelta = if (useRtl) 1 else -1
                    val rightDelta = if (useRtl) -1 else 1
                    val leftLabel = if (leftDelta > 0) "+1" else "−1"
                    val rightLabel = if (rightDelta > 0) "+1" else "−1"
                    val leftEnabled = (currentPageOneBased + leftDelta) in 1..totalPages
                    val rightEnabled = (currentPageOneBased + rightDelta) in 1..totalPages

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onOpenJumpSheet),
                            shape = RoundedCornerShape(12.dp),
                            color = fluent.surfaceElevated.copy(alpha = 0.92f),
                            border = BorderStroke(0.75.dp, if (fineLabel.isNotEmpty()) fluent.accent else fluent.border)
                        ) {
                            Text(
                                text = "$currentPageOneBased / $totalPages$fineLabel",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                color = if (fineLabel.isNotEmpty()) fluent.accent else fluent.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (leftHanded) {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_meta_eye_off,
                                    contentDescription = "Hide reader HUD",
                                    onClick = onHideHud
                                )
                            }
                            ScrubberPageStepperButton(
                                label = leftLabel,
                                enabled = leftEnabled,
                                onClick = { onStepExactPage(leftDelta) }
                            )
                            FluentReaderScrubber(
                                currentPageOneBased = currentPageOneBased,
                                totalPages = totalPages,
                                useRtl = useRtl,
                                bookmarkedPageOneBased = bookmarkedPageOneBased,
                                pinnedPageOneBased = pinnedPageOneBased,
                                checkpointPagesOneBased = checkpointPagesOneBased,
                                namedBookmarkPagesOneBased = namedBookmarkPagesOneBased,
                                onFineScrubScaleChanged = onFineScrubScaleChanged,
                                onScrubStart = onScrubStart,
                                onPagePreview = onPagePreview,
                                onScrubEnd = onScrubEnd,
                                modifier = Modifier.weight(1f)
                            )
                            ScrubberPageStepperButton(
                                label = rightLabel,
                                enabled = rightEnabled,
                                onClick = { onStepExactPage(rightDelta) }
                            )
                            if (!leftHanded) {
                                FluentIconButton(
                                    iconRes = R.drawable.ic_meta_eye_off,
                                    contentDescription = "Hide reader HUD",
                                    onClick = onHideHud
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (leftHanded) {
                            Box(
                                modifier = Modifier
                                    .clickable(onClick = onRestoreHud)
                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_meta_eye),
                                    contentDescription = "Show HUD",
                                    tint = fluent.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .combinedClickable(
                                    onClick = onCycleCornerPill,
                                    onLongClick = onOpenJumpSheet
                                )
                                .padding(
                                    start = if (leftHanded) 8.dp else 13.dp,
                                    end = if (leftHanded) 13.dp else 8.dp,
                                    top = 8.dp,
                                    bottom = 8.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            pinnedPageOneBased == currentPageOneBased -> fluent.warning
                                            isCurrentBookmarked -> fluent.accent
                                            else -> fluent.textTertiary
                                        }
                                    )
                            )
                            LucianVerticalTextSwap(
                                swapKey = cornerPillSwapKey,
                                text = cornerPillLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = fluent.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        if (!leftHanded) {
                            Box(
                                modifier = Modifier
                                    .clickable(onClick = onRestoreHud)
                                    .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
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
    }
}

@Composable
private fun ScrubberPageStepperButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val alpha = if (enabled) 1f else 0.38f
    Surface(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = fluent.surfaceElevated.copy(alpha = if (enabled) 0.92f else 0.55f),
        border = BorderStroke(1.dp, if (enabled) fluent.borderStrong else fluent.border.copy(alpha = 0.5f))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary.copy(alpha = alpha),
                maxLines = 1
            )
        }
    }
}

@SuppressLint("ObsoleteSdkInt")
private fun applyReaderCutoutMode(window: Window?, bleedCutout: Boolean): Int? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || window == null) return null
    val prev = window.attributes.layoutInDisplayCutoutMode
    val attrs = window.attributes
    attrs.layoutInDisplayCutoutMode = if (bleedCutout) {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    } else {
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
    }
    window.attributes = attrs
    return prev
}

@SuppressLint("ObsoleteSdkInt")
private fun restoreReaderCutoutMode(window: Window?, prevMode: Int?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || window == null || prevMode == null) return
    val attrs = window.attributes
    attrs.layoutInDisplayCutoutMode = prevMode
    window.attributes = attrs
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
