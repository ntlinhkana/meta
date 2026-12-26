package com.kana.meta.ui.screens.reader

import android.os.SystemClock
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.LocalAdaptiveScanRescueEnabled
import com.kana.meta.core.policy.LocalDisplayAdjustmentParams
import com.kana.meta.core.policy.LocalPageColorFilter
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.CustomTapZoneConfig
import com.kana.meta.core.policy.ReaderTapAction
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderTapZonePolicy
import com.kana.meta.core.policy.SpreadSliceHalf
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val FALLBACK_PAGE_ASPECT_RATIO: Float = 100f / 141f
private const val DOUBLE_TAP_TIMEOUT_MS: Long = 220L
private const val MAX_INTENTIONAL_TAP_DURATION_MS: Long = 300L
private const val POST_SCROLL_TAP_COOLDOWN_MS: Long = 120L
private const val BEZEL_EXCLUSION_DP: Float = 24f
private const val PAGED_MAX_SCALE: Float = 8.0f
private const val VERTICAL_MAX_SCALE: Float = 5.0f
private const val WEBTOON_MAX_SCALE: Float = 3.0f
private const val WEBTOON_DOUBLE_TAP_SCALE: Float = 2.0f
private const val FAST_DRAG_SPEED_THRESHOLD_PX_PER_SEC: Float = 1200f

private data class PagedViewportSnapshot(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val tileDecodePaused: Boolean
)

private data class PdfViewportSnapshot(
    val scale: Float,
    val offsetX: Float,
    val offsetY: Float,
    val paused: Boolean,
    val cropU0: Float,
    val cropV0: Float,
    val cropU1: Float,
    val cropV1: Float
)

private fun resolveSafeCentroid(event: PointerEvent): Offset? {
    val raw = event.calculateCentroid(useCurrent = true)
    if (raw.isSpecified && raw.x.isFinite() && raw.y.isFinite()) {
        return raw
    }
    var sumX = 0f
    var sumY = 0f
    var count = 0
    for (i in event.changes.indices) {
        val c = event.changes[i]
        if (c.pressed && c.position.x.isFinite() && c.position.y.isFinite()) {
            sumX += c.position.x
            sumY += c.position.y
            count++
        }
    }
    if (count <= 0) return null
    val avgX = sumX / count.toFloat()
    val avgY = sumY / count.toFloat()
    return if (avgX.isFinite() && avgY.isFinite()) Offset(avgX, avgY) else null
}

private fun Modifier.subRegionCropFrame(
    u0: Float,
    v0: Float,
    u1: Float,
    v1: Float,
    fillWidthLayout: Boolean,
    effectiveAspectRatio: Float
): Modifier {
    val spanU = (u1 - u0).coerceIn(0.10f, 1f)
    val spanV = (v1 - v0).coerceIn(0.10f, 1f)
    val isIdentity = spanU >= 0.995f && spanV >= 0.995f
    if (isIdentity) return this
    val safeAspect = if (effectiveAspectRatio.isFinite()) {
        effectiveAspectRatio.coerceAtLeast(0.015f)
    } else {
        1f
    }
    return this
        .drawWithContent {
            if (size.width <= 0f || size.height <= 0f) return@drawWithContent
            val maxW = size.width.roundToInt().coerceAtLeast(1)
            val layoutH = size.height.roundToInt().coerceAtLeast(1)
            val frameW: Int
            val frameH: Int
            if (fillWidthLayout) {
                frameW = maxW
                frameH = layoutH
            } else {
                val viewRatio = maxW.toFloat() / layoutH.toFloat()
                if (safeAspect >= viewRatio) {
                    frameW = maxW
                    frameH = (maxW / safeAspect).roundToInt().coerceIn(1, layoutH)
                } else {
                    frameH = layoutH
                    frameW = (layoutH * safeAspect).roundToInt().coerceIn(1, maxW)
                }
            }
            val frameLeft = (maxW - frameW) / 2
            val frameTop = (layoutH - frameH) / 2
            clipRect(
                left = frameLeft.toFloat(),
                top = frameTop.toFloat(),
                right = (frameLeft + frameW).toFloat(),
                bottom = (frameTop + frameH).toFloat()
            ) {
                this@drawWithContent.drawContent()
            }
        }
        .layout { measurable, constraints ->
            val maxW = constraints.maxWidth.coerceAtLeast(1)
            val maxH = constraints.maxHeight.coerceAtLeast(1)
            val frameW: Int
            val frameH: Int
            if (fillWidthLayout) {
                frameW = maxW
                frameH = if (constraints.hasBoundedHeight && maxH < Constraints.Infinity) {
                    maxH
                } else {
                    (maxW / safeAspect).roundToInt().coerceAtLeast(1)
                }
            } else {
                val viewRatio = maxW.toFloat() / maxH.toFloat()
                if (safeAspect >= viewRatio) {
                    frameW = maxW
                    frameH = (maxW / safeAspect).roundToInt().coerceIn(1, maxH)
                } else {
                    frameH = maxH
                    frameW = (maxH * safeAspect).roundToInt().coerceIn(1, maxW)
                }
            }
            val fullW = (frameW / spanU).roundToInt().coerceAtLeast(1)
            val fullH = (frameH / spanV).roundToInt().coerceAtLeast(1)
            val placeable = measurable.measure(Constraints.fixed(fullW, fullH))
            val layoutH = if (fillWidthLayout) frameH else maxH
            val frameLeft = (maxW - frameW) / 2
            val frameTop = (layoutH - frameH) / 2
            val innerX = (-u0 * fullW).roundToInt()
            val innerY = (-v0 * fullH).roundToInt()
            layout(maxW, layoutH) {
                placeable.place(frameLeft + innerX, frameTop + innerY)
            }
        }
}

@Composable
fun ZoomableMangaPage(
    galleryId: Int,
    page: Page,
    initialScale: Float,
    inVerticalList: Boolean,
    webtoonMode: Boolean,
    tapZoneLayout: ReaderTapZoneLayout,
    onTapPrev: () -> Unit,
    onTapNext: () -> Unit,
    onTapMenu: () -> Unit,
    modifier: Modifier = Modifier,
    tapInvertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
    customTapZoneConfig: CustomTapZoneConfig = CustomTapZoneConfig.DEFAULT,
    zoomEnabled: Boolean = false,
    centerTapHudEnabled: Boolean = false,
    useRtl: Boolean = false,
    navigateToPan: Boolean = true,
    autoCropBorders: Boolean = false,
    sliceHalf: SpreadSliceHalf? = null,
    cropRepository: ReaderCropRepository? = null,
    stabilizedCropMetrics: PageCropMetrics? = null,
    onRawCropAnalyzed: ((pageIndex: Int, metrics: PageCropMetrics) -> Unit)? = null,
    dataUsageType: DataUsageType = DataUsageType.FULL,
    localLibraryIndex: LocalLibraryIndex? = null,
    isParentScrolling: () -> Boolean = { false },
    externalTransformPaused: () -> Boolean = { false },
    onUserTouchChanged: ((Boolean) -> Unit)? = null,
    onLongPressPage: (isReady: Boolean, isFailed: Boolean) -> Unit = { _, _ -> },
    onPageLoadStateChanged: ((pageIndex: Int, isReady: Boolean, isFailed: Boolean) -> Unit)? = null,
    memoryTrimEpoch: Int = 0
) {
    val fluent = LocalFluentColors.current
    val basePageColorFilter = LocalPageColorFilter.current
    val displayAdjustmentParams = LocalDisplayAdjustmentParams.current
    val adaptiveScanRescue = LocalAdaptiveScanRescueEnabled.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val currentOnTapPrev by rememberUpdatedState(onTapPrev)
    val currentOnTapNext by rememberUpdatedState(onTapNext)
    val currentOnTapMenu by rememberUpdatedState(onTapMenu)
    val currentOnLongPressPage by rememberUpdatedState(onLongPressPage)
    val currentOnLoadStateChanged by rememberUpdatedState(onPageLoadStateChanged)
    val currentOnRawCropAnalyzed by rememberUpdatedState(onRawCropAnalyzed)
    val currentOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val currentIsParentScrolling by rememberUpdatedState(isParentScrolling)
    val currentExternalTransformPaused by rememberUpdatedState(externalTransformPaused)
    val currentTapZoneLayout by rememberUpdatedState(tapZoneLayout)
    val currentTapInvertMode by rememberUpdatedState(tapInvertMode)
    val currentCustomTapZoneConfig by rememberUpdatedState(customTapZoneConfig)
    val currentZoomEnabled by rememberUpdatedState(zoomEnabled)
    val currentCenterTapHudEnabled by rememberUpdatedState(centerTapHudEnabled)
    val currentUseRtl by rememberUpdatedState(useRtl)
    val currentNavigateToPan by rememberUpdatedState(navigateToPan)

    val minAspectRatio = if (webtoonMode) {
        TallStripTilingPolicy.MIN_WEBTOON_ASPECT_RATIO
    } else {
        TallStripTilingPolicy.MIN_PAGED_ASPECT_RATIO
    }
    val maxAllowedScale = if (inVerticalList) VERTICAL_MAX_SCALE else PAGED_MAX_SCALE

    val resolvedSource = remember(galleryId, page.index, page.imageUrl, page.thumbUrl, page.localPath, dataUsageType, localLibraryIndex) {
        ReaderPageSourceResolver.resolve(galleryId, page, dataUsageType, localLibraryIndex)
    }
    val resolvedLocalFile = resolvedSource.localFile
    val resolvedArchiveUri = resolvedSource.archiveUri
    val resolvedLocalPath = resolvedLocalFile?.absolutePath ?: resolvedArchiveUri
    val hasLocalPath = !resolvedLocalPath.isNullOrBlank()
    val overrideUrl = resolvedSource.remoteUrl
    val cacheKey = remember(galleryId, page.index, page.imageUrl, resolvedLocalPath, overrideUrl) {
        ReaderImageRequestFactory.cacheKeyFor(
            galleryId = galleryId,
            page = if (resolvedLocalPath != null && page.localPath != resolvedLocalPath) {
                page.copy(localPath = resolvedLocalPath)
            } else {
                page
            },
            overrideUrl = overrideUrl,
            resolvedLocalFile = resolvedLocalFile
        )
    }

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var tallPlan by remember(galleryId, page.index, cacheKey, retryNonce) {
        mutableStateOf<TallStripPlan?>(null)
    }
    var baseRatio by remember(galleryId, page.index, page.width, page.height, minAspectRatio) {
        val initial = if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(minAspectRatio, 4.0f)
        } else {
            FALLBACK_PAGE_ASPECT_RATIO
        }
        mutableFloatStateOf(initial)
    }

    LaunchedEffect(galleryId, page.index, resolvedLocalFile, page.width, page.height, minAspectRatio) {
        if (page.width <= 0 && page.height <= 0 && resolvedLocalFile != null) {
            val probed = withContext(Dispatchers.IO) {
                ImageHeaderProber.probeFile(resolvedLocalFile, verifyTail = false)
            }
            if (probed != null && probed.hasValidDimensions) {
                val measured = (probed.width.toFloat() / probed.height.toFloat()).coerceIn(minAspectRatio, 4.0f)
                if (abs(measured - baseRatio) > 0.01f) {
                    baseRatio = measured
                }
            }
        }
    }

    var localCropMetrics by remember(galleryId, page.index, cacheKey, retryNonce) {
        mutableStateOf(cropRepository?.peekCachedRaw(resolvedLocalPath ?: cacheKey))
    }
    val needCropInspection = cropRepository != null &&
        (autoCropBorders || sliceHalf != null || adaptiveScanRescue || currentOnRawCropAnalyzed != null)

    val readyForCrop = hasLocalPath || imageState is AsyncImagePainter.State.Success
    LaunchedEffect(needCropInspection, galleryId, page.index, resolvedLocalFile, resolvedArchiveUri, cacheKey, readyForCrop) {
        if (!needCropInspection || !readyForCrop) return@LaunchedEffect
        val activeRepo = cropRepository ?: return@LaunchedEffect
        val analyzed = activeRepo.analyzePageSource(resolvedLocalFile, cacheKey, context.cacheDir)
        localCropMetrics = analyzed
        currentOnRawCropAnalyzed?.invoke(page.index, analyzed)
    }

    val activeCrop = stabilizedCropMetrics ?: localCropMetrics
    val pageColorFilter = remember(basePageColorFilter, adaptiveScanRescue, activeCrop, displayAdjustmentParams) {
        if (adaptiveScanRescue && activeCrop != null) {
            ReaderVisualPolicy.buildCombinedAdaptiveDisplayFilter(
                activeCrop.blackPoint,
                activeCrop.whitePoint,
                displayAdjustmentParams
            )
        } else {
            basePageColorFilter
        }
    }
    val cropU0Base = if (autoCropBorders && activeCrop != null && activeCrop.isCropped) activeCrop.leftFrac else 0f
    val cropU1Base = if (autoCropBorders && activeCrop != null && activeCrop.isCropped) activeCrop.rightFrac else 1f
    val cropV0 = if (autoCropBorders && activeCrop != null && activeCrop.isCropped && !webtoonMode) activeCrop.topFrac else 0f
    val cropV1 = if (autoCropBorders && activeCrop != null && activeCrop.isCropped && !webtoonMode) activeCrop.bottomFrac else 1f
    val seamU = (activeCrop?.takeIf { it.hasCleanGutter }?.gutterXFrac ?: 0.5f).coerceIn(0.38f, 0.62f)
    val cropU0 = when (sliceHalf) {
        SpreadSliceHalf.LEFT_HALF -> cropU0Base
        SpreadSliceHalf.RIGHT_HALF -> seamU.coerceAtLeast(cropU0Base)
        null -> cropU0Base
    }
    val cropU1 = when (sliceHalf) {
        SpreadSliceHalf.LEFT_HALF -> seamU.coerceAtMost(cropU1Base)
        SpreadSliceHalf.RIGHT_HALF -> cropU1Base
        null -> cropU1Base
    }
    val effectiveRatio = remember(baseRatio, cropU0, cropU1, cropV0, cropV1, minAspectRatio) {
        val uSpan = (cropU1 - cropU0).coerceIn(0.15f, 1f)
        val vSpan = (cropV1 - cropV0).coerceIn(0.15f, 1f)
        (baseRatio * (uSpan / vSpan)).coerceIn(minAspectRatio, 4.0f)
    }

    val clampedInitialScale = if (webtoonMode) 1f else initialScale.coerceIn(1f, 4f)
    var currentScale by remember(galleryId, page.index, sliceHalf) { mutableFloatStateOf(clampedInitialScale) }
    var offsetX by remember(galleryId, page.index, sliceHalf) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index, sliceHalf) { mutableFloatStateOf(0f) }
    var localTransformFlags by remember(galleryId, page.index, sliceHalf) {
        mutableIntStateOf(ReaderGestureMath.TRANSFORM_FLAG_NONE)
    }
    val activeAnimJobHolder = remember(galleryId, page.index, sliceHalf) { arrayOfNulls<Job>(1) }
    val activeFlingJobHolder = remember(galleryId, page.index, sliceHalf) { arrayOfNulls<Job>(1) }

    DisposableEffect(galleryId, page.index, sliceHalf) {
        onDispose {
            activeAnimJobHolder[0]?.cancel()
            activeFlingJobHolder[0]?.cancel()
        }
    }

    val fillWidthLayout = inVerticalList || webtoonMode

    LaunchedEffect(clampedInitialScale, webtoonMode) {
        if (webtoonMode) {
            activeAnimJobHolder[0]?.cancel()
            activeFlingJobHolder[0]?.cancel()
            currentScale = 1f
            offsetX = 0f
            offsetY = 0f
            return@LaunchedEffect
        }
        if (abs(currentScale - clampedInitialScale) > 0.05f && currentScale <= 1.05f) {
            activeAnimJobHolder[0]?.cancel()
            activeFlingJobHolder[0]?.cancel()
            currentScale = clampedInitialScale
            val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, clampedInitialScale)
            offsetX = bounds.clampX(offsetX)
            offsetY = bounds.clampY(offsetY)
        }
    }

    LaunchedEffect(viewportSize, effectiveRatio, fillWidthLayout) {
        if (viewportSize.width > 0 && viewportSize.height > 0 && !webtoonMode) {
            if (currentScale <= 1.005f) {
                offsetX = 0f
                offsetY = 0f
            } else {
                val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, currentScale)
                offsetX = bounds.clampX(offsetX)
                offsetY = bounds.clampY(offsetY)
            }
        }
    }

    val pdfRef = remember(resolvedArchiveUri) {
        ArchivePageUri.parse(resolvedArchiveUri) as? ParsedArchiveUri.PdfPageRef
    }

    LaunchedEffect(webtoonMode, galleryId, page.index, resolvedLocalPath, cacheKey, imageState, retryNonce) {
        if (!webtoonMode) {
            if (tallPlan != null) {
                tallPlan = null
            }
            return@LaunchedEffect
        }
        if (tallPlan != null) return@LaunchedEffect
        val readyToInspect = hasLocalPath || imageState is AsyncImagePainter.State.Success
        if (!readyToInspect) return@LaunchedEffect
        val plan = WebtoonTileDecoder.inspectPlan(
            localPath = resolvedLocalPath,
            diskCacheKey = cacheKey,
            imageLoader = SingletonImageLoader.get(context),
            zoomedDeep = false,
            cacheDir = context.cacheDir
        )
        if (plan != null) {
            tallPlan = plan
            if (inVerticalList) {
                val nextRatio = plan.aspectRatio.coerceIn(minAspectRatio, 4.0f)
                if (abs(nextRatio - baseRatio) > 0.01f) {
                    baseRatio = nextRatio
                }
            }
        }
    }

    val loadedTiles = remember(galleryId, page.index, cacheKey, retryNonce) {
        mutableStateMapOf<Int, androidx.compose.ui.graphics.ImageBitmap>()
    }
    var visibleSliceRangePacked by remember(galleryId, page.index, retryNonce) { mutableIntStateOf(0) }
    var lifecycleResumeEpoch by remember { mutableIntStateOf(0) }
    var pdfZoomOverlay by remember(galleryId, page.index, cacheKey, retryNonce) { mutableStateOf<ImageBitmap?>(null) }
    var pagedZoomSource by remember(galleryId, page.index, cacheKey, retryNonce) { mutableStateOf<PagedZoomSource?>(null) }
    var pagedTile by remember(galleryId, page.index, cacheKey, retryNonce) { mutableStateOf<DecodedPagedTile?>(null) }

    LaunchedEffect(zoomEnabled) {
        if (!zoomEnabled) {
            activeAnimJobHolder[0]?.cancel()
            activeFlingJobHolder[0]?.cancel()
            currentScale = 1f
            offsetX = 0f
            offsetY = 0f
            pdfZoomOverlay = null
            pagedTile = null
        }
    }

    fun trimOffViewportTiles() {
        pdfZoomOverlay = null
        if (currentScale <= 1.15f) {
            pagedTile = null
        }
        val plan = tallPlan
        if (plan != null && plan.slices.isNotEmpty()) {
            val lastIdx = plan.slices.lastIndex
            val firstVis = ((visibleSliceRangePacked ushr 16) and 0xFFFF).coerceIn(0, lastIdx)
            val lastVis = (visibleSliceRangePacked and 0xFFFF).coerceIn(firstVis, lastIdx)
            val toDrop = loadedTiles.keys.filter { it < firstVis || it > lastVis }
            for (dropIdx in toDrop) {
                loadedTiles.remove(dropIdx)
            }
        } else {
            loadedTiles.clear()
        }
    }

    val currentTrimOffViewportTiles by rememberUpdatedState(::trimOffViewportTiles)

    LaunchedEffect(Unit) {
        var initialized = false
        WebtoonTileDecoder.trimEpoch.collect {
            if (!initialized) {
                initialized = true
            } else {
                currentTrimOffViewportTiles()
            }
        }
    }

    LaunchedEffect(memoryTrimEpoch) {
        if (memoryTrimEpoch > 0) {
            currentTrimOffViewportTiles()
        }
    }

    var isLifecycleStarted by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner, loadedTiles) {
        isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    isLifecycleStarted = false
                    loadedTiles.clear()
                    pdfZoomOverlay = null
                    pagedTile = null
                }
                Lifecycle.Event.ON_START -> {
                    isLifecycleStarted = true
                    lifecycleResumeEpoch++
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val activePlan = tallPlan
    val isTransformPausedNow by remember(galleryId, page.index, sliceHalf) {
        derivedStateOf {
            localTransformFlags != ReaderGestureMath.TRANSFORM_FLAG_NONE || currentExternalTransformPaused()
        }
    }
    val isTileDecodePausedNow by remember(galleryId, page.index, sliceHalf) {
        derivedStateOf {
            (localTransformFlags and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0 ||
                currentExternalTransformPaused()
        }
    }

    val shouldUsePaged2DTiles by remember(galleryId, page.index, sliceHalf, webtoonMode, pdfRef) {
        derivedStateOf {
            !webtoonMode && pdfRef == null && currentScale >= 1.55f
        }
    }
    val shouldReleasePagedTile by remember(galleryId, page.index, sliceHalf, webtoonMode) {
        derivedStateOf {
            !webtoonMode && currentScale <= 1.35f
        }
    }
    LaunchedEffect(shouldReleasePagedTile) {
        if (shouldReleasePagedTile) {
            pagedTile = null
        }
    }
    LaunchedEffect(shouldUsePaged2DTiles, galleryId, page.index, resolvedLocalPath, cacheKey, imageState, retryNonce) {
        if (!shouldUsePaged2DTiles) {
            return@LaunchedEffect
        }
        if (pagedZoomSource != null) return@LaunchedEffect
        val readyToInspect = hasLocalPath || imageState is AsyncImagePainter.State.Success
        if (!readyToInspect) return@LaunchedEffect
        pagedZoomSource = WebtoonTileDecoder.inspectPagedZoomSource(
            localPath = resolvedLocalPath,
            diskCacheKey = cacheKey,
            imageLoader = SingletonImageLoader.get(context),
            cacheDir = context.cacheDir
        )
    }

    LaunchedEffect(
        pagedZoomSource,
        shouldUsePaged2DTiles,
        viewportSize,
        effectiveRatio,
        fillWidthLayout,
        cropU0,
        cropV0,
        cropU1,
        cropV1,
        lifecycleResumeEpoch,
        isLifecycleStarted
    ) {
        if (!isLifecycleStarted) {
            pagedTile = null
            return@LaunchedEffect
        }
        if (!shouldUsePaged2DTiles) {
            if (currentScale <= 1.35f) {
                pagedTile = null
            }
            return@LaunchedEffect
        }
        val source = pagedZoomSource ?: return@LaunchedEffect
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        if (vw < 32f || vh < 32f) return@LaunchedEffect

        val spanU = (cropU1 - cropU0).coerceIn(0.10f, 1f)
        val spanV = (cropV1 - cropV0).coerceIn(0.10f, 1f)
        val frameW: Float
        val frameH: Float
        val frameLeft: Float
        val frameTop: Float
        if (fillWidthLayout) {
            frameW = vw
            frameH = vh
            frameLeft = 0f
            frameTop = 0f
        } else {
            val viewRatio = vw / vh
            if (effectiveRatio >= viewRatio) {
                frameW = vw
                frameH = (vw / effectiveRatio).coerceAtLeast(1f)
                frameLeft = 0f
                frameTop = (vh - frameH) * 0.5f
            } else {
                frameH = vh
                frameW = (vh * effectiveRatio).coerceAtLeast(1f)
                frameLeft = (vw - frameW) * 0.5f
                frameTop = 0f
            }
        }

        snapshotFlow {
            PagedViewportSnapshot(
                scale = currentScale,
                offsetX = offsetX,
                offsetY = offsetY,
                tileDecodePaused = (localTransformFlags and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0 ||
                    currentExternalTransformPaused()
            )
        }
            .distinctUntilChanged()
            .conflate()
            .collect { snap ->
                if (!isLifecycleStarted) return@collect
                if (snap.scale < 1.55f) {
                    if (snap.scale <= 1.35f) {
                        pagedTile = null
                    }
                    return@collect
                }
                if (snap.tileDecodePaused) return@collect

                val visLeft = ((0f - snap.offsetX) / snap.scale).coerceIn(frameLeft, frameLeft + frameW)
                val visTop = ((0f - snap.offsetY) / snap.scale).coerceIn(frameTop, frameTop + frameH)
                val visRight = ((vw - snap.offsetX) / snap.scale).coerceIn(visLeft, frameLeft + frameW)
                val visBottom = ((vh - snap.offsetY) / snap.scale).coerceIn(visTop, frameTop + frameH)
                val visSpanW = visRight - visLeft
                val visSpanH = visBottom - visTop
                if (visSpanW < 2f || visSpanH < 2f) return@collect

                val visU0 = cropU0 + ((visLeft - frameLeft) / frameW) * spanU
                val visU1 = cropU0 + ((visRight - frameLeft) / frameW) * spanU
                val visV0 = cropV0 + ((visTop - frameTop) / frameH) * spanV
                val visV1 = cropV0 + ((visBottom - frameTop) / frameH) * spanV

                val visSrcL = (visU0 * source.sourceWidth).toInt().coerceIn(0, source.sourceWidth - 1)
                val visSrcT = (visV0 * source.sourceHeight).toInt().coerceIn(0, source.sourceHeight - 1)
                val visSrcR = ceil(visU1 * source.sourceWidth).toInt().coerceIn(visSrcL + 1, source.sourceWidth)
                val visSrcB = ceil(visV1 * source.sourceHeight).toInt().coerceIn(visSrcT + 1, source.sourceHeight)

                val padW = visSpanW * 0.18f
                val padH = visSpanH * 0.18f
                val reqLeft = (visLeft - padW).coerceIn(frameLeft, frameLeft + frameW)
                val reqRight = (visRight + padW).coerceIn(reqLeft, frameLeft + frameW)
                val reqTop = (visTop - padH).coerceIn(frameTop, frameTop + frameH)
                val reqBottom = (visBottom + padH).coerceIn(reqTop, frameTop + frameH)

                val reqU0 = cropU0 + ((reqLeft - frameLeft) / frameW) * spanU
                val reqU1 = cropU0 + ((reqRight - frameLeft) / frameW) * spanU
                val reqV0 = cropV0 + ((reqTop - frameTop) / frameH) * spanV
                val reqV1 = cropV0 + ((reqBottom - frameTop) / frameH) * spanV

                val reqSrcL = (reqU0 * source.sourceWidth).toInt().coerceIn(0, source.sourceWidth - 1)
                val reqSrcT = (reqV0 * source.sourceHeight).toInt().coerceIn(0, source.sourceHeight - 1)
                val reqSrcR = ceil(reqU1 * source.sourceWidth).toInt().coerceIn(reqSrcL + 1, source.sourceWidth)
                val reqSrcB = ceil(reqV1 * source.sourceHeight).toInt().coerceIn(reqSrcT + 1, source.sourceHeight)

                val targetScreenW = ((reqRight - reqLeft) * snap.scale).coerceAtLeast(64f)
                val targetScreenH = ((reqBottom - reqTop) * snap.scale).coerceAtLeast(64f)
                val neededSample = TallStripTilingPolicy.computeDynamicSampleSize(
                    regionWidthPx = reqSrcR - reqSrcL,
                    regionHeightPx = reqSrcB - reqSrcT,
                    targetScreenWidthPx = targetScreenW,
                    targetScreenHeightPx = targetScreenH
                )

                val existing = pagedTile
                if (existing != null &&
                    existing.srcWidth == source.sourceWidth &&
                    existing.srcHeight == source.sourceHeight &&
                    existing.srcLeft <= visSrcL &&
                    existing.srcTop <= visSrcT &&
                    existing.srcRight >= visSrcR &&
                    existing.srcBottom >= visSrcB &&
                    existing.sampleSize <= neededSample
                ) {
                    return@collect
                }

                var cancelled = false
                try {
                    val decoded = WebtoonTileDecoder.decodePagedViewportRegion(
                        source = source,
                        srcLeft = reqSrcL,
                        srcTop = reqSrcT,
                        srcRight = reqSrcR,
                        srcBottom = reqSrcB,
                        sampleSize = neededSample,
                        imageLoader = SingletonImageLoader.get(context),
                        isTransformPaused = {
                            (localTransformFlags and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0 ||
                                currentExternalTransformPaused()
                        },
                        isCancelled = { cancelled || !isLifecycleStarted || !coroutineContext.isActive },
                        cacheDir = context.cacheDir
                    )
                    if (decoded != null && isLifecycleStarted && currentScale >= 1.50f) {
                        pagedTile = decoded
                    }
                } finally {
                    cancelled = true
                }
            }
    }

    LaunchedEffect(activePlan, visibleSliceRangePacked, isTileDecodePausedNow, lifecycleResumeEpoch, isLifecycleStarted) {
        if (!isLifecycleStarted) return@LaunchedEffect
        val plan = activePlan ?: return@LaunchedEffect
        if (plan.slices.isEmpty() || isTileDecodePausedNow) return@LaunchedEffect
        val lastIdx = plan.slices.lastIndex
        val firstVis = ((visibleSliceRangePacked ushr 16) and 0xFFFF).coerceIn(0, lastIdx)
        val lastVis = (visibleSliceRangePacked and 0xFFFF).coerceIn(firstVis, lastIdx)

        val retainFirst = (firstVis - 2).coerceAtLeast(0)
        val retainLast = (lastVis + 2).coerceAtMost(lastIdx)
        val toDrop = loadedTiles.keys.filter { it < retainFirst || it > retainLast }
        for (dropIdx in toDrop) {
            loadedTiles.remove(dropIdx)
        }

        val missing = ArrayList<Int>(lastVis - firstVis + 1)
        for (idx in firstVis..lastVis) {
            if (!loadedTiles.containsKey(idx)) {
                missing.add(idx)
            }
        }
        if (missing.isEmpty()) return@LaunchedEffect

        var cancelled = false
        try {
            val decoded = WebtoonTileDecoder.decodeSliceBatch(
                plan = plan,
                requestedIndices = missing,
                imageLoader = SingletonImageLoader.get(context),
                isTransformPaused = {
                    (localTransformFlags and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0 ||
                        currentExternalTransformPaused()
                },
                isCancelled = { cancelled || !isLifecycleStarted || !coroutineContext.isActive },
                cacheDir = context.cacheDir
            )
            if (isLifecycleStarted) {
                for ((idx, bmp) in decoded) {
                    if (idx in retainFirst..retainLast) {
                        loadedTiles[idx] = bmp
                    }
                }
            }
        } finally {
            cancelled = true
        }
    }

    val isReady = (activePlan != null && loadedTiles.isNotEmpty()) || imageState is AsyncImagePainter.State.Success
    val isFailed = activePlan == null && imageState is AsyncImagePainter.State.Error
    LaunchedEffect(page.index, isReady, isFailed) {
        currentOnLoadStateChanged?.invoke(page.index, isReady, isFailed)
    }

    val request = remember(context, galleryId, page.index, page.imageUrl, resolvedLocalFile, resolvedArchiveUri, overrideUrl, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            context = context,
            galleryId = galleryId,
            page = page,
            overrideUrl = overrideUrl,
            bypassMemoryCache = retryNonce > 0,
            resolvedLocalFile = resolvedLocalFile,
            resolvedArchiveUri = resolvedArchiveUri
        )
    }

    var pdfZoomScale by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(1f) }
    var pdfZoomOx by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(0f) }
    var pdfZoomOy by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(0f) }
    var pdfZoomU0 by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(0f) }
    var pdfZoomV0 by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(0f) }
    var pdfZoomU1 by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(1f) }
    var pdfZoomV1 by remember(galleryId, page.index, retryNonce) { mutableFloatStateOf(1f) }

    if (pdfRef != null && !webtoonMode) {
        val latestCropU0 by rememberUpdatedState(cropU0)
        val latestCropV0 by rememberUpdatedState(cropV0)
        val latestCropU1 by rememberUpdatedState(cropU1)
        val latestCropV1 by rememberUpdatedState(cropV1)
        LaunchedEffect(pdfRef, viewportSize, fillWidthLayout, lifecycleResumeEpoch, isLifecycleStarted) {
            if (!isLifecycleStarted) {
                pdfZoomOverlay = null
                return@LaunchedEffect
            }
            snapshotFlow {
                PdfViewportSnapshot(
                    scale = currentScale,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    paused = localTransformFlags != ReaderGestureMath.TRANSFORM_FLAG_NONE ||
                        currentExternalTransformPaused(),
                    cropU0 = latestCropU0,
                    cropV0 = latestCropV0,
                    cropU1 = latestCropU1,
                    cropV1 = latestCropV1
                )
            }
                .distinctUntilChanged()
                .collectLatest { snap ->
                    if (snap.scale <= 1.55f) {
                        pdfZoomOverlay = null
                        return@collectLatest
                    }
                    if (snap.paused || viewportSize.width < 32 || viewportSize.height < 32) {
                        return@collectLatest
                    }
                    delay(90L)
                    val rendered = ArchiveDocumentEngine.renderPdfZoomViewport(
                        pdfFile = File(pdfRef.filePath),
                        pageZeroBased = pdfRef.pageZeroBased,
                        viewportWidth = viewportSize.width,
                        viewportHeight = viewportSize.height,
                        scale = snap.scale,
                        offsetX = snap.offsetX,
                        offsetY = snap.offsetY,
                        fillWidthLayout = fillWidthLayout,
                        cropU0 = snap.cropU0,
                        cropV0 = snap.cropV0,
                        cropU1 = snap.cropU1,
                        cropV1 = snap.cropV1
                    )
                    if (rendered != null && isLifecycleStarted && currentCoroutineContext().isActive) {
                        pdfZoomScale = snap.scale
                        pdfZoomOx = snap.offsetX
                        pdfZoomOy = snap.offsetY
                        pdfZoomU0 = snap.cropU0
                        pdfZoomV0 = snap.cropV0
                        pdfZoomU1 = snap.cropU1
                        pdfZoomV1 = snap.cropV1
                        pdfZoomOverlay = rendered.asImageBitmap()
                    } else if (rendered != null && !rendered.isRecycled) {
                        rendered.recycle()
                    }
                }
        }
    }

    val bezelExclusionPx = with(density) { BEZEL_EXCLUSION_DP.dp.toPx() }
    val doubleTapSlopPx = with(density) { 42.dp.toPx() }
    val quickScaleSpanPx = with(density) { 200.dp.toPx() }
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }
    val windowLeftPxRef = remember { FloatArray(1) }
    val velocityTracker = remember(galleryId, page.index, sliceHalf) { VelocityTracker() }
    var lastScrollStopMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var wasScrolling = false
        snapshotFlow { currentIsParentScrolling() }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (wasScrolling && !scrolling) {
                    lastScrollStopMs = SystemClock.uptimeMillis()
                }
                wasScrolling = scrolling
            }
    }

    fun handleZoomedPanOrTurn(action: ReaderTapAction) {
        if (!currentNavigateToPan || currentScale <= 1.08f) {
            if (action == ReaderTapAction.PREV) currentOnTapPrev() else currentOnTapNext()
            return
        }
        val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
        val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, currentScale)
        val edgeX = bounds.edgeX(offsetX)
        val forwardStepSign = if (currentUseRtl && !inVerticalList) 1f else -1f
        val stepSign = if (action == ReaderTapAction.NEXT) forwardStepSign else -forwardStepSign
        val canPanMore = (stepSign < 0f && edgeX != ScrollEdge.END && edgeX != ScrollEdge.BOTH) ||
            (stepSign > 0f && edgeX != ScrollEdge.START && edgeX != ScrollEdge.BOTH)
        if (canPanMore) {
            activeAnimJobHolder[0]?.cancel()
            val startOx = offsetX
            val targetOx = bounds.clampX(startOx + stepSign * vw * 0.75f)
            activeAnimJobHolder[0] = scope.launch {
                val ownedMask = ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                localTransformFlags = localTransformFlags or ownedMask
                try {
                    animate(
                        initialValue = startOx,
                        targetValue = targetOx,
                        animationSpec = tween(durationMillis = 230, easing = FastOutSlowInEasing)
                    ) { v, _ ->
                        offsetX = v
                    }
                } finally {
                    localTransformFlags = localTransformFlags and ownedMask.inv()
                }
            }
        } else {
            currentScale = clampedInitialScale
            offsetX = 0f
            offsetY = 0f
            if (action == ReaderTapAction.PREV) currentOnTapPrev() else currentOnTapNext()
        }
    }

    val baseContainerModifier = if (inVerticalList) {
        modifier
            .fillMaxWidth()
            .aspectRatio(effectiveRatio)
            .heightIn(min = if (webtoonMode) 120.dp else 240.dp)
    } else {
        modifier.fillMaxSize()
    }

    val positionedModifier = baseContainerModifier
        .onSizeChanged { newSize ->
            if (newSize != viewportSize) viewportSize = newSize
        }
        .onGloballyPositioned { coords ->
            if (!coords.isAttached) return@onGloballyPositioned
            val rect = coords.boundsInWindow()
            windowLeftPxRef[0] = rect.left
            val plan = tallPlan ?: return@onGloballyPositioned
            if (plan.slices.isEmpty()) return@onGloballyPositioned
            val windowH = hostView.height.toFloat().coerceAtLeast(1f)
            val stripH = rect.height.coerceAtLeast(1f)
            val margin = (windowH * 0.30f).coerceAtLeast(512f)
            val visTop = (-rect.top - margin).coerceIn(0f, stripH)
            val visBottom = (windowH - rect.top + margin).coerceIn(visTop, stripH)
            val last = plan.slices.lastIndex
            val firstSlice = ((visTop / stripH) * plan.slices.size).toInt().coerceIn(0, last)
            val lastSlice = ((visBottom / stripH) * plan.slices.size).toInt().coerceIn(firstSlice, last)
            val packed = (firstSlice shl 16) or lastSlice
            if (packed != visibleSliceRangePacked) {
                visibleSliceRangePacked = packed
            }
        }

    val interactiveModifier = if (webtoonMode) {
        positionedModifier
    } else {
        positionedModifier.pointerInput(
            galleryId,
            page.index,
            sliceHalf,
            inVerticalList
        ) {
            var lastArmedTapUptimeMs = -1000L
            var lastArmedTapPos = Offset.Zero
            var pendingSingleTapJob: Job? = null
            val gestureFlagsMask = ReaderGestureMath.TRANSFORM_FLAG_SCALE or
                ReaderGestureMath.TRANSFORM_FLAG_OFFSET or
                ReaderGestureMath.TRANSFORM_FLAG_DRAG or
                ReaderGestureMath.TRANSFORM_FLAG_FAST_DRAG

            try {
                awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                currentOnUserTouchChanged?.invoke(true)
                val downPos = firstDown.position
                val downUptime = firstDown.uptimeMillis
                val primaryId = firstDown.id
                val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                val screenW = hostView.width.toFloat().coerceAtLeast(vw)
                val screenX = windowLeftPxRef[0] + downPos.x
                val inOuterBezel = downPos.x < bezelExclusionPx ||
                    downPos.x > (vw - bezelExclusionPx) ||
                    screenX < bezelExclusionPx ||
                    screenX > (screenW - bezelExclusionPx)

                val recentlyStoppedScrolling = (downUptime - lastScrollStopMs) in 0L..POST_SCROLL_TAP_COOLDOWN_MS
                val wasFlingingOnDown = (activeFlingJobHolder[0]?.isActive == true) ||
                    currentIsParentScrolling() ||
                    recentlyStoppedScrolling
                if (activeFlingJobHolder[0]?.isActive == true) {
                    activeFlingJobHolder[0]?.cancel()
                    localTransformFlags = localTransformFlags and ReaderGestureMath.TRANSFORM_FLAG_FLING.inv()
                }

                val isSecondTapCandidate = currentZoomEnabled &&
                    !inOuterBezel &&
                    !wasFlingingOnDown &&
                    (downUptime - lastArmedTapUptimeMs) in 1L..DOUBLE_TAP_TIMEOUT_MS &&
                    (downPos - lastArmedTapPos).getDistance() <= doubleTapSlopPx

                if (isSecondTapCandidate) {
                    pendingSingleTapJob?.cancel()
                    lastArmedTapUptimeMs = -1000L
                }

                val quickScaleFocal = if (isSecondTapCandidate) lastArmedTapPos else downPos
                val quickScaleAnchorScale = currentScale
                val quickScaleAnchorOffset = Offset(offsetX, offsetY)

                var movedPastSlop = false
                var hadMultiTouch = false
                var maxPointersSeen = 1
                var isQuickScaling = false
                var notInterceptEventsUntilUp = false
                var longPressFired = false
                var externalConsumed = false
                var prevPrimaryPos = downPos
                var maxExcursionPx = 0f
                var cumulativePathPx = 0f
                val touchSlop = viewConfiguration.touchSlop
                velocityTracker.resetTracking()
                velocityTracker.addPosition(downUptime, downPos)

                val longPressJob: Job? = if (!inOuterBezel && !wasFlingingOnDown && !isSecondTapCandidate) {
                    scope.launch {
                        delay(viewConfiguration.longPressTimeoutMillis)
                        if (!movedPastSlop && !hadMultiTouch && !externalConsumed) {
                            longPressFired = true
                            val readyNow = (tallPlan != null && loadedTiles.isNotEmpty()) ||
                                imageState is AsyncImagePainter.State.Success
                            val failedNow = tallPlan == null && imageState is AsyncImagePainter.State.Error
                            currentOnLongPressPage(readyNow, failedNow)
                        }
                    }
                } else {
                    null
                }

                var lastUpUptime = downUptime
                var prevPanUptimeMs = downUptime
                var smoothedDragSpeed = 0f

                try {
                    do {
                        val event = awaitPointerEvent()
                        var pressedCount = 0
                        var primaryPos = prevPrimaryPos
                        var primaryUptimeMs = prevPanUptimeMs
                        if (event.changes.size > maxPointersSeen) {
                            maxPointersSeen = event.changes.size
                        }
                        for (i in event.changes.indices) {
                            val c = event.changes[i]
                            if (c.isConsumed) {
                                externalConsumed = true
                            }
                            if (c.id == primaryId) {
                                primaryPos = c.position
                                primaryUptimeMs = c.uptimeMillis
                                cumulativePathPx += (c.position - prevPrimaryPos).getDistance()
                                prevPrimaryPos = c.position
                                val exc = (c.position - downPos).getDistance()
                                if (exc > maxExcursionPx) maxExcursionPx = exc
                            }
                            if (c.pressed) {
                                pressedCount++
                                if (c.id == primaryId) {
                                    velocityTracker.addPosition(c.uptimeMillis, c.position)
                                }
                            } else if (c.id == primaryId) {
                                lastUpUptime = c.uptimeMillis
                            }
                        }

                        if (pressedCount >= 2 || maxPointersSeen >= 2) {
                            hadMultiTouch = true
                            notInterceptEventsUntilUp = false
                            longPressJob?.cancel()
                            pendingSingleTapJob?.cancel()
                        }

                        if (maxExcursionPx > touchSlop) {
                            movedPastSlop = true
                            longPressJob?.cancel()
                        }
                        if (externalConsumed) {
                            longPressJob?.cancel()
                        }

                        val rawZoom = event.calculateZoom()
                        val zoomChange = if (rawZoom.isFinite() && rawZoom > 0f) rawZoom else 1f
                        val rawPan = event.calculatePan()
                        val panChange = if (rawPan.x.isFinite() && rawPan.y.isFinite()) rawPan else Offset.Zero

                        if (currentZoomEnabled && (pressedCount >= 2 || zoomChange != 1f)) {
                            activeAnimJobHolder[0]?.cancel()
                            localTransformFlags = (localTransformFlags and gestureFlagsMask.inv()) or
                                ReaderGestureMath.TRANSFORM_FLAG_SCALE or
                                ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                            val prevScale = currentScale
                            val nextScale = (prevScale * zoomChange).coerceIn(1f, maxAllowedScale)
                            val centroid = resolveSafeCentroid(event)
                            if (centroid != null) {
                                val rawOffset = ReaderGestureMath.computeFocalOffset(
                                    focalPoint = centroid,
                                    previousOffset = Offset(offsetX, offsetY),
                                    previousScale = prevScale,
                                    nextScale = nextScale,
                                    panDelta = panChange
                                )
                                if (nextScale <= 1.005f) {
                                    currentScale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, nextScale)
                                    val clamped = bounds.clamp(rawOffset)
                                    currentScale = nextScale
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                }
                            } else if (nextScale <= 1.005f) {
                                currentScale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            }
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (pressedCount >= 2 || c.positionChanged()) c.consume()
                            }
                        } else if (currentZoomEnabled && isSecondTapCandidate && !hadMultiTouch && (isQuickScaling || abs(primaryPos.y - downPos.y) > touchSlop)) {
                            isQuickScaling = true
                            activeAnimJobHolder[0]?.cancel()
                            localTransformFlags = (localTransformFlags and gestureFlagsMask.inv()) or
                                ReaderGestureMath.TRANSFORM_FLAG_SCALE or
                                ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                            val totalPanY = primaryPos.y - downPos.y
                            val factor = (1f + totalPanY / quickScaleSpanPx).coerceAtLeast(0.20f)
                            val nextScale = (quickScaleAnchorScale * factor).coerceIn(1f, maxAllowedScale)
                            val rawOffset = ReaderGestureMath.computeFocalOffset(
                                focalPoint = quickScaleFocal,
                                previousOffset = quickScaleAnchorOffset,
                                previousScale = quickScaleAnchorScale,
                                nextScale = nextScale
                            )
                            if (nextScale <= 1.005f) {
                                currentScale = 1f
                                offsetX = 0f
                                offsetY = 0f
                            } else {
                                val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, nextScale)
                                val clamped = bounds.clamp(rawOffset)
                                currentScale = nextScale
                                offsetX = clamped.x
                                offsetY = clamped.y
                            }
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (c.positionChanged()) c.consume()
                            }
                        } else if (!hadMultiTouch && !isQuickScaling && currentScale > 1.01f && !notInterceptEventsUntilUp && panChange != Offset.Zero) {
                            val bounds = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, currentScale)
                            val edgeX = bounds.edgeX(offsetX)
                            val edgeY = bounds.edgeY(offsetY)
                            val release = ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                                dx = panChange.x,
                                dy = panChange.y,
                                edgeX = edgeX,
                                edgeY = edgeY,
                                parentScrollsVertically = inVerticalList
                            )
                            if (release) {
                                notInterceptEventsUntilUp = true
                            } else {
                                activeAnimJobHolder[0]?.cancel()
                                val dtMs = (primaryUptimeMs - prevPanUptimeMs).coerceIn(4L, 64L)
                                prevPanUptimeMs = primaryUptimeMs
                                val instSpeed = (panChange.getDistance() * 1000f) / dtMs.toFloat()
                                smoothedDragSpeed = if (smoothedDragSpeed <= 1f) {
                                    instSpeed
                                } else {
                                    smoothedDragSpeed * 0.65f + instSpeed * 0.35f
                                }
                                val dragFlags = if (smoothedDragSpeed >= FAST_DRAG_SPEED_THRESHOLD_PX_PER_SEC) {
                                    ReaderGestureMath.TRANSFORM_FLAG_DRAG or ReaderGestureMath.TRANSFORM_FLAG_FAST_DRAG
                                } else {
                                    ReaderGestureMath.TRANSFORM_FLAG_DRAG
                                }
                                localTransformFlags = (localTransformFlags and gestureFlagsMask.inv()) or dragFlags
                                offsetX = bounds.clampX(offsetX + panChange.x)
                                offsetY = bounds.clampY(offsetY + panChange.y)
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            }
                        } else if (!hadMultiTouch && !isQuickScaling && pressedCount == 1 &&
                            (localTransformFlags and ReaderGestureMath.TRANSFORM_FLAG_FAST_DRAG) != 0
                        ) {
                            smoothedDragSpeed = 0f
                            localTransformFlags = (localTransformFlags and ReaderGestureMath.TRANSFORM_FLAG_FAST_DRAG.inv()) or
                                ReaderGestureMath.TRANSFORM_FLAG_DRAG
                        }
                    } while (event.changes.any { it.pressed })
                } finally {
                    longPressJob?.cancel()
                    localTransformFlags = localTransformFlags and gestureFlagsMask.inv()
                    currentOnUserTouchChanged?.invoke(false)
                }

                if (!hadMultiTouch && !isQuickScaling && !notInterceptEventsUntilUp && movedPastSlop && currentScale > 1.01f) {
                    val vel = velocityTracker.calculateVelocity()
                    val vx = if (vel.x.isFinite()) vel.x.coerceIn(-7000f, 7000f) else 0f
                    val vy = if (vel.y.isFinite()) vel.y.coerceIn(-7000f, 7000f) else 0f
                    val speed = hypot(vx, vy)
                    if (speed > 140f) {
                        val dirX = vx / speed
                        val dirY = vy / speed
                        activeFlingJobHolder[0]?.cancel()
                        activeFlingJobHolder[0] = scope.launch {
                            val flingMask = ReaderGestureMath.TRANSFORM_FLAG_FLING
                            localTransformFlags = localTransformFlags or flingMask
                            try {
                                var lastDist = 0f
                                AnimationState(0f, speed).animateDecay(decaySpec) {
                                    val deltaDist = value - lastDist
                                    lastDist = value
                                    val dx = deltaDist * dirX
                                    val dy = deltaDist * dirY
                                    val b = ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, currentScale)
                                    val nextX = b.clampX(offsetX + dx)
                                    val nextY = b.clampY(offsetY + dy)
                                    val movedX = abs(nextX - offsetX)
                                    val movedY = abs(nextY - offsetY)
                                    offsetX = nextX
                                    offsetY = nextY
                                    if (abs(deltaDist) > 0.5f && movedX < 0.05f && movedY < 0.05f) {
                                        cancelAnimation()
                                    }
                                }
                            } finally {
                                localTransformFlags = localTransformFlags and flingMask.inv()
                            }
                        }
                    }
                }

                val pressDurationMs = (lastUpUptime - downUptime).coerceAtLeast(0L)
                val withinIntentionalTapSlop = maxExcursionPx < touchSlop &&
                    cumulativePathPx < touchSlop * 1.25f
                val cleanStationaryTap = !movedPastSlop &&
                    withinIntentionalTapSlop &&
                    pressDurationMs in 0L..MAX_INTENTIONAL_TAP_DURATION_MS &&
                    !hadMultiTouch &&
                    maxPointersSeen == 1 &&
                    !isQuickScaling &&
                    !longPressFired &&
                    !externalConsumed &&
                    !inOuterBezel &&
                    !wasFlingingOnDown &&
                    !currentIsParentScrolling()

                if (cleanStationaryTap) {
                    if (currentZoomEnabled && isSecondTapCandidate) {
                        activeAnimJobHolder[0]?.cancel()
                        val startScale = currentScale
                        val startOx = offsetX
                        val startOy = offsetY
                        val targetScale = if (startScale > 1.18f) {
                            1f
                        } else {
                            ReaderGestureMath.computeDoubleTapFillScale(
                                viewport = viewportSize,
                                contentAspectRatio = effectiveRatio,
                                fillWidthLayout = fillWidthLayout
                            )
                        }
                        val targetOffset = if (targetScale <= 1.005f) {
                            Offset.Zero
                        } else {
                            val rawTarget = ReaderGestureMath.computeFocalOffset(
                                focalPoint = quickScaleFocal,
                                previousOffset = Offset(startOx, startOy),
                                previousScale = startScale,
                                nextScale = targetScale
                            )
                            ReaderGestureMath.computeBounds(viewportSize, effectiveRatio, fillWidthLayout, targetScale)
                                .clamp(rawTarget)
                        }
                        activeAnimJobHolder[0] = scope.launch {
                            val animMask = ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_ROLLBACK
                            localTransformFlags = localTransformFlags or animMask
                            try {
                                animate(
                                    initialValue = 0f,
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                ) { frac, _ ->
                                    currentScale = startScale + (targetScale - startScale) * frac
                                    offsetX = startOx + (targetOffset.x - startOx) * frac
                                    offsetY = startOy + (targetOffset.y - startOy) * frac
                                }
                            } finally {
                                localTransformFlags = localTransformFlags and animMask.inv()
                            }
                        }
                    } else {
                        val action = ReaderTapZonePolicy.resolveAction(
                            relX = downPos.x / vw,
                            relY = downPos.y / vh,
                            layout = currentTapZoneLayout,
                            useRtl = currentUseRtl && !inVerticalList,
                            invertMode = currentTapInvertMode,
                            readingMode = if (inVerticalList) ReadingMode.VERTICAL else ReadingMode.PAGED,
                            customConfig = currentCustomTapZoneConfig,
                            enableCenterTapHudToggle = currentCenterTapHudEnabled
                        )
                        if (action == ReaderTapAction.NONE) {
                            pendingSingleTapJob?.cancel()
                            lastArmedTapUptimeMs = -1000L
                        } else if (!currentZoomEnabled) {
                            pendingSingleTapJob?.cancel()
                            lastArmedTapUptimeMs = -1000L
                            when (action) {
                                ReaderTapAction.PREV -> currentOnTapPrev()
                                ReaderTapAction.NEXT -> currentOnTapNext()
                                ReaderTapAction.MENU -> currentOnTapMenu()
                                ReaderTapAction.NONE -> Unit
                            }
                        } else if (currentScale <= 1.01f && (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT)) {
                            pendingSingleTapJob?.cancel()
                            lastArmedTapUptimeMs = -1000L
                            if (action == ReaderTapAction.PREV) {
                                currentOnTapPrev()
                            } else {
                                currentOnTapNext()
                            }
                        } else {
                            lastArmedTapUptimeMs = lastUpUptime
                            lastArmedTapPos = downPos
                            pendingSingleTapJob?.cancel()
                            pendingSingleTapJob = scope.launch {
                                delay(DOUBLE_TAP_TIMEOUT_MS)
                                lastArmedTapUptimeMs = -1000L
                                if (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT) {
                                    if (currentNavigateToPan && currentScale > 1.08f) {
                                        handleZoomedPanOrTurn(action)
                                    } else if (action == ReaderTapAction.PREV) {
                                        currentOnTapPrev()
                                    } else {
                                        currentOnTapNext()
                                    }
                                } else if (action == ReaderTapAction.MENU) {
                                    currentOnTapMenu()
                                }
                            }
                        }
                    }
                }
                }
            } finally {
                pendingSingleTapJob?.cancel()
            }
        }
    }

    Box(
        modifier = interactiveModifier,
        contentAlignment = Alignment.Center
    ) {
        val transformLayerModifier = if (webtoonMode) {
            Modifier.fillMaxSize()
        } else {
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    val s = currentScale
                    scaleX = s
                    scaleY = s
                    translationX = offsetX
                    translationY = offsetY
                }
        }

        val hasSubCrop = (cropU1 - cropU0) < 0.995f || (cropV1 - cropV0) < 0.995f
        val artworkFrameModifier = transformLayerModifier.subRegionCropFrame(
            u0 = cropU0,
            v0 = cropV0,
            u1 = cropU1,
            v1 = cropV1,
            fillWidthLayout = fillWidthLayout,
            effectiveAspectRatio = effectiveRatio
        )

        val asyncImageModifier = if (!webtoonMode) {
            artworkFrameModifier.drawWithContent {
                drawContent()
                val tile = pagedTile
                if (tile != null &&
                    currentScale >= 1.40f &&
                    size.width > 1f &&
                    size.height > 1f &&
                    tile.bitmap.width > 0 &&
                    tile.bitmap.height > 0
                ) {
                    val imgLeft: Float
                    val imgTop: Float
                    val imgW: Float
                    val imgH: Float
                    if (fillWidthLayout || hasSubCrop) {
                        imgLeft = 0f
                        imgTop = 0f
                        imgW = size.width
                        imgH = size.height
                    } else {
                        val srcRatio = (tile.srcWidth.toFloat() / tile.srcHeight.toFloat()).coerceAtLeast(0.01f)
                        val boxRatio = size.width / size.height
                        if (srcRatio >= boxRatio) {
                            imgW = size.width
                            imgH = size.width / srcRatio
                            imgLeft = 0f
                            imgTop = (size.height - imgH) * 0.5f
                        } else {
                            imgH = size.height
                            imgW = size.height * srcRatio
                            imgLeft = (size.width - imgW) * 0.5f
                            imgTop = 0f
                        }
                    }
                    val dstLeftF = imgLeft + (tile.srcLeft.toFloat() / tile.srcWidth.toFloat()) * imgW
                    val dstTopF = imgTop + (tile.srcTop.toFloat() / tile.srcHeight.toFloat()) * imgH
                    val dstWF = ((tile.srcRight - tile.srcLeft).toFloat() / tile.srcWidth.toFloat()) * imgW
                    val dstHF = ((tile.srcBottom - tile.srcTop).toFloat() / tile.srcHeight.toFloat()) * imgH
                    if (dstWF > 0.5f && dstHF > 0.5f) {
                        val bmpSize = IntSize(tile.bitmap.width, tile.bitmap.height)
                        withTransform({
                            translate(left = dstLeftF, top = dstTopF)
                            scale(
                                scaleX = dstWF / tile.bitmap.width.toFloat(),
                                scaleY = dstHF / tile.bitmap.height.toFloat(),
                                pivot = Offset.Zero
                            )
                        }) {
                            drawImage(
                                image = tile.bitmap,
                                srcOffset = IntOffset.Zero,
                                srcSize = bmpSize,
                                dstOffset = IntOffset.Zero,
                                dstSize = bmpSize,
                                colorFilter = pageColorFilter,
                                filterQuality = FilterQuality.Medium
                            )
                        }
                    }
                }
            }
        } else {
            artworkFrameModifier
        }

        val showBaseAsyncImage = activePlan == null || loadedTiles.size < activePlan.slices.size
        if (showBaseAsyncImage) {
            AsyncImage(
                model = request,
                contentDescription = "Page ${page.index + 1}",
                colorFilter = pageColorFilter,
                contentScale = if (fillWidthLayout || hasSubCrop) ContentScale.FillBounds else ContentScale.Fit,
                onState = { state ->
                    imageState = state
                    if (state is AsyncImagePainter.State.Success) {
                        val intrinsic = state.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f &&
                            intrinsic.width.isFinite() && intrinsic.height.isFinite()
                        ) {
                            val measured = (intrinsic.width / intrinsic.height).coerceIn(minAspectRatio, 4.0f)
                            if (abs(measured - baseRatio) > 0.02f) {
                                baseRatio = measured
                            }
                        }
                    }
                },
                modifier = asyncImageModifier
            )
        }

        if (activePlan != null && activePlan.slices.isNotEmpty()) {
            Column(
                modifier = artworkFrameModifier
            ) {
                activePlan.slices.forEach { slice ->
                    val sliceRatio = (slice.width.toFloat() / slice.height.toFloat()).coerceIn(0.05f, 16.0f)
                    val bmp = loadedTiles[slice.index]
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "Page ${page.index + 1} slice ${slice.index + 1}",
                            colorFilter = pageColorFilter,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(sliceRatio)
                        )
                    } else {
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(sliceRatio)
                        )
                    }
                }
            }
        }

        val activePdfZoom = pdfZoomOverlay
        if (pdfRef != null && !webtoonMode && activePdfZoom != null) {
            PdfZoomOverlayImage(
                overlay = activePdfZoom,
                pageNumberOneBased = page.index + 1,
                colorFilter = pageColorFilter,
                pdfZoomScale = pdfZoomScale,
                pdfZoomOx = pdfZoomOx,
                pdfZoomOy = pdfZoomOy,
                pdfZoomU0 = pdfZoomU0,
                pdfZoomV0 = pdfZoomV0,
                pdfZoomU1 = pdfZoomU1,
                pdfZoomV1 = pdfZoomV1,
                cropU0 = cropU0,
                cropV0 = cropV0,
                cropU1 = cropU1,
                cropV1 = cropV1,
                scaleProvider = { currentScale },
                offsetXProvider = { offsetX },
                offsetYProvider = { offsetY },
                isTransformPausedProvider = { isTransformPausedNow }
            )
        }

        val showLoadingOverlay = activePlan == null &&
            (imageState is AsyncImagePainter.State.Loading || imageState is AsyncImagePainter.State.Empty)
        if (showLoadingOverlay) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(color = fluent.accent, strokeWidth = 2.5.dp)
                Text(
                    text = "Page ${page.index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = fluent.textSecondary
                )
            }
        } else if (activePlan == null && imageState is AsyncImagePainter.State.Error) {
            PageLoadFailureRetryCard(
                pageNumberOneBased = page.index + 1,
                onRetry = { retryNonce++ }
            )
        }
    }
}

@Composable
private fun PdfZoomOverlayImage(
    overlay: ImageBitmap,
    pageNumberOneBased: Int,
    colorFilter: ColorFilter?,
    pdfZoomScale: Float,
    pdfZoomOx: Float,
    pdfZoomOy: Float,
    pdfZoomU0: Float,
    pdfZoomV0: Float,
    pdfZoomU1: Float,
    pdfZoomV1: Float,
    cropU0: Float,
    cropV0: Float,
    cropU1: Float,
    cropV1: Float,
    scaleProvider: () -> Float,
    offsetXProvider: () -> Float,
    offsetYProvider: () -> Float,
    isTransformPausedProvider: () -> Boolean
) {
    val matchesViewport by remember(
        overlay,
        pdfZoomScale,
        pdfZoomOx,
        pdfZoomOy,
        pdfZoomU0,
        pdfZoomV0,
        pdfZoomU1,
        pdfZoomV1,
        cropU0,
        cropV0,
        cropU1,
        cropV1
    ) {
        derivedStateOf {
            val s = scaleProvider()
            val ox = offsetXProvider()
            val oy = offsetYProvider()
            !isTransformPausedProvider() &&
                s > 1.55f &&
                abs(s - pdfZoomScale) <= 0.02f &&
                abs(ox - pdfZoomOx) <= 2.5f &&
                abs(oy - pdfZoomOy) <= 2.5f &&
                abs(cropU0 - pdfZoomU0) <= 0.002f &&
                abs(cropV0 - pdfZoomV0) <= 0.002f &&
                abs(cropU1 - pdfZoomU1) <= 0.002f &&
                abs(cropV1 - pdfZoomV1) <= 0.002f
        }
    }
    if (matchesViewport) {
        Image(
            bitmap = overlay,
            contentDescription = "Page $pageNumberOneBased high-DPI PDF render",
            colorFilter = colorFilter,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun PageLoadFailureRetryCard(
    pageNumberOneBased: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val currentOnRetry by rememberUpdatedState(onRetry)
    var buttonSize by remember { mutableStateOf(IntSize.Zero) }

    Column(
        modifier = modifier.padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Page $pageNumberOneBased failed to load",
            style = MaterialTheme.typography.bodyMedium,
            color = fluent.textSecondary
        )
        Surface(
            modifier = Modifier
                .onSizeChanged { buttonSize = it }
                .pointerInput(pageNumberOneBased) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var inside = true
                        do {
                            val ev = awaitPointerEvent()
                            for (c in ev.changes) {
                                if (c.pressed) {
                                    val w = buttonSize.width.toFloat().coerceAtLeast(1f)
                                    val h = buttonSize.height.toFloat().coerceAtLeast(1f)
                                    if (c.position.x < -12f || c.position.y < -12f || c.position.x > w + 12f || c.position.y > h + 12f) {
                                        inside = false
                                    }
                                }
                                c.consume()
                            }
                        } while (ev.changes.any { it.pressed })
                        if (inside) {
                            currentOnRetry()
                        }
                    }
                },
            shape = RoundedCornerShape(12.dp),
            color = fluent.surfaceElevated.copy(alpha = 0.96f),
            border = BorderStroke(1.2.dp, fluent.accent),
            shadowElevation = 4.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = "Retry Page $pageNumberOneBased",
                    tint = fluent.accent
                )
                Text(
                    text = "Retry Page $pageNumberOneBased",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary
                )
            }
        }
    }
}

@Composable
fun DoublePairMangaSpread(
    galleryId: Int,
    firstPage: Page,
    secondPage: Page,
    rtlOrder: Boolean,
    initialScale: Float,
    tapZoneLayout: ReaderTapZoneLayout,
    tapInvertMode: ReaderTapInvertMode,
    navigateToPan: Boolean,
    dataUsageType: DataUsageType,
    localLibraryIndex: LocalLibraryIndex?,
    isParentScrolling: () -> Boolean,
    onTapPrev: () -> Unit,
    onTapNext: () -> Unit,
    onTapMenu: () -> Unit,
    onLongPressHalf: (page: Page, isReady: Boolean, isFailed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    customTapZoneConfig: CustomTapZoneConfig = CustomTapZoneConfig.DEFAULT,
    zoomEnabled: Boolean = false,
    centerTapHudEnabled: Boolean = false,
    cropRepository: ReaderCropRepository? = null,
    onRawCropAnalyzed: ((Int, PageCropMetrics) -> Unit)? = null,
    onUserTouchChanged: ((Boolean) -> Unit)? = null
) {
    val basePageColorFilter = LocalPageColorFilter.current
    val displayAdjustmentParams = LocalDisplayAdjustmentParams.current
    val adaptiveScanRescue = LocalAdaptiveScanRescueEnabled.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope()

    val leftPage = if (rtlOrder) secondPage else firstPage
    val rightPage = if (rtlOrder) firstPage else secondPage

    val currentOnTapPrev by rememberUpdatedState(onTapPrev)
    val currentOnTapNext by rememberUpdatedState(onTapNext)
    val currentOnTapMenu by rememberUpdatedState(onTapMenu)
    val currentOnLongPressHalf by rememberUpdatedState(onLongPressHalf)
    val currentOnRawCropAnalyzed by rememberUpdatedState(onRawCropAnalyzed)
    val currentIsParentScrolling by rememberUpdatedState(isParentScrolling)
    val currentOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val currentTapZoneLayout by rememberUpdatedState(tapZoneLayout)
    val currentTapInvertMode by rememberUpdatedState(tapInvertMode)
    val currentCustomTapZoneConfig by rememberUpdatedState(customTapZoneConfig)
    val currentZoomEnabled by rememberUpdatedState(zoomEnabled)
    val currentCenterTapHudEnabled by rememberUpdatedState(centerTapHudEnabled)
    val currentRtlOrder by rememberUpdatedState(rtlOrder)
    val currentNavigateToPan by rememberUpdatedState(navigateToPan)

    var leftRetryNonce by remember(galleryId, leftPage.index) { mutableIntStateOf(0) }
    var rightRetryNonce by remember(galleryId, rightPage.index) { mutableIntStateOf(0) }

    val leftSource = remember(galleryId, leftPage.index, leftPage.imageUrl, leftPage.localPath, dataUsageType, localLibraryIndex) {
        ReaderPageSourceResolver.resolve(galleryId, leftPage, dataUsageType, localLibraryIndex)
    }
    val rightSource = remember(galleryId, rightPage.index, rightPage.imageUrl, rightPage.localPath, dataUsageType, localLibraryIndex) {
        ReaderPageSourceResolver.resolve(galleryId, rightPage, dataUsageType, localLibraryIndex)
    }

    val leftReq = remember(context, galleryId, leftPage.index, leftSource, leftRetryNonce) {
        ReaderImageRequestFactory.buildRequest(
            context = context,
            galleryId = galleryId,
            page = leftPage,
            overrideUrl = leftSource.remoteUrl,
            bypassMemoryCache = leftRetryNonce > 0,
            resolvedLocalFile = leftSource.localFile,
            resolvedArchiveUri = leftSource.archiveUri
        )
    }
    val rightReq = remember(context, galleryId, rightPage.index, rightSource, rightRetryNonce) {
        ReaderImageRequestFactory.buildRequest(
            context = context,
            galleryId = galleryId,
            page = rightPage,
            overrideUrl = rightSource.remoteUrl,
            bypassMemoryCache = rightRetryNonce > 0,
            resolvedLocalFile = rightSource.localFile,
            resolvedArchiveUri = rightSource.archiveUri
        )
    }

    var leftState by remember(galleryId, leftPage.index, leftRetryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var rightState by remember(galleryId, rightPage.index, rightRetryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    val leftCacheKey = remember(galleryId, leftPage.index, leftPage.imageUrl, leftSource) {
        val leftResolvedPath = leftSource.localFile?.absolutePath ?: leftSource.archiveUri
        ReaderImageRequestFactory.cacheKeyFor(
            galleryId = galleryId,
            page = if (leftResolvedPath != null && leftPage.localPath != leftResolvedPath) {
                leftPage.copy(localPath = leftResolvedPath)
            } else {
                leftPage
            },
            overrideUrl = leftSource.remoteUrl,
            resolvedLocalFile = leftSource.localFile
        )
    }
    val rightCacheKey = remember(galleryId, rightPage.index, rightPage.imageUrl, rightSource) {
        val rightResolvedPath = rightSource.localFile?.absolutePath ?: rightSource.archiveUri
        ReaderImageRequestFactory.cacheKeyFor(
            galleryId = galleryId,
            page = if (rightResolvedPath != null && rightPage.localPath != rightResolvedPath) {
                rightPage.copy(localPath = rightResolvedPath)
            } else {
                rightPage
            },
            overrideUrl = rightSource.remoteUrl,
            resolvedLocalFile = rightSource.localFile
        )
    }
    var leftCropMetrics by remember(galleryId, leftPage.index, leftCacheKey, leftRetryNonce) {
        mutableStateOf(cropRepository?.peekCachedRaw(leftSource.localFile?.absolutePath ?: leftSource.archiveUri ?: leftCacheKey))
    }
    var rightCropMetrics by remember(galleryId, rightPage.index, rightCacheKey, rightRetryNonce) {
        mutableStateOf(cropRepository?.peekCachedRaw(rightSource.localFile?.absolutePath ?: rightSource.archiveUri ?: rightCacheKey))
    }

    val needSpreadCrop = cropRepository != null && (adaptiveScanRescue || currentOnRawCropAnalyzed != null)
    val leftReadyForCrop = leftSource.localFile != null || leftSource.archiveUri != null || leftState is AsyncImagePainter.State.Success
    val rightReadyForCrop = rightSource.localFile != null || rightSource.archiveUri != null || rightState is AsyncImagePainter.State.Success
    LaunchedEffect(needSpreadCrop, cropRepository, galleryId, leftPage.index, leftSource, leftCacheKey, leftReadyForCrop) {
        if (!needSpreadCrop || !leftReadyForCrop) return@LaunchedEffect
        val repo = cropRepository ?: return@LaunchedEffect
        val analyzed = repo.analyzePageSource(leftSource.localFile, leftCacheKey, context.cacheDir)
        leftCropMetrics = analyzed
        currentOnRawCropAnalyzed?.invoke(leftPage.index, analyzed)
    }
    LaunchedEffect(needSpreadCrop, cropRepository, galleryId, rightPage.index, rightSource, rightCacheKey, rightReadyForCrop) {
        if (!needSpreadCrop || !rightReadyForCrop) return@LaunchedEffect
        val repo = cropRepository ?: return@LaunchedEffect
        val analyzed = repo.analyzePageSource(rightSource.localFile, rightCacheKey, context.cacheDir)
        rightCropMetrics = analyzed
        currentOnRawCropAnalyzed?.invoke(rightPage.index, analyzed)
    }

    val leftColorFilter = remember(basePageColorFilter, adaptiveScanRescue, leftCropMetrics, displayAdjustmentParams) {
        val crop = leftCropMetrics
        if (adaptiveScanRescue && crop != null) {
            ReaderVisualPolicy.buildCombinedAdaptiveDisplayFilter(
                crop.blackPoint,
                crop.whitePoint,
                displayAdjustmentParams
            )
        } else {
            basePageColorFilter
        }
    }
    val rightColorFilter = remember(basePageColorFilter, adaptiveScanRescue, rightCropMetrics, displayAdjustmentParams) {
        val crop = rightCropMetrics
        if (adaptiveScanRescue && crop != null) {
            ReaderVisualPolicy.buildCombinedAdaptiveDisplayFilter(
                crop.blackPoint,
                crop.whitePoint,
                displayAdjustmentParams
            )
        } else {
            basePageColorFilter
        }
    }

    var leftIntrinsicRatio by remember(galleryId, leftPage.index, leftPage.width, leftPage.height) {
        mutableFloatStateOf(
            if (leftPage.width > 0 && leftPage.height > 0) {
                leftPage.width.toFloat() / leftPage.height.toFloat()
            } else {
                FALLBACK_PAGE_ASPECT_RATIO
            }
        )
    }
    var rightIntrinsicRatio by remember(galleryId, rightPage.index, rightPage.width, rightPage.height) {
        mutableFloatStateOf(
            if (rightPage.width > 0 && rightPage.height > 0) {
                rightPage.width.toFloat() / rightPage.height.toFloat()
            } else {
                FALLBACK_PAGE_ASPECT_RATIO
            }
        )
    }
    val combinedRatio = remember(leftIntrinsicRatio, rightIntrinsicRatio) {
        (leftIntrinsicRatio + rightIntrinsicRatio).coerceIn(0.6f, 4.5f)
    }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val clampedInitial = initialScale.coerceIn(1f, 4f)
    var currentScale by remember(galleryId, firstPage.index, secondPage.index) { mutableFloatStateOf(clampedInitial) }
    var offsetX by remember(galleryId, firstPage.index, secondPage.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, firstPage.index, secondPage.index) { mutableFloatStateOf(0f) }
    val animJobHolder = remember(galleryId, firstPage.index, secondPage.index) { arrayOfNulls<Job>(1) }
    val flingJobHolder = remember(galleryId, firstPage.index, secondPage.index) { arrayOfNulls<Job>(1) }

    DisposableEffect(galleryId, firstPage.index, secondPage.index) {
        onDispose {
            animJobHolder[0]?.cancel()
            flingJobHolder[0]?.cancel()
        }
    }

    val bezelExclusionPx = with(density) { BEZEL_EXCLUSION_DP.dp.toPx() }
    val doubleTapSlopPx = with(density) { 42.dp.toPx() }
    val quickScaleSpanPx = with(density) { 200.dp.toPx() }
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }
    val windowLeftPxRef = remember { FloatArray(1) }
    val velocityTracker = remember(galleryId, firstPage.index, secondPage.index) { VelocityTracker() }
    var lastScrollStopMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var wasScrolling = false
        snapshotFlow { currentIsParentScrolling() }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (wasScrolling && !scrolling) {
                    lastScrollStopMs = SystemClock.uptimeMillis()
                }
                wasScrolling = scrolling
            }
    }

    LaunchedEffect(zoomEnabled) {
        if (!zoomEnabled) {
            animJobHolder[0]?.cancel()
            flingJobHolder[0]?.cancel()
            currentScale = 1f
            offsetX = 0f
            offsetY = 0f
        }
    }

    LaunchedEffect(viewportSize, combinedRatio) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            if (currentScale <= 1.005f) {
                offsetX = 0f
                offsetY = 0f
            } else {
                val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, fillWidthLayout = false, scale = currentScale)
                offsetX = b.clampX(offsetX)
                offsetY = b.clampY(offsetY)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { sz ->
                if (sz != viewportSize) viewportSize = sz
            }
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    windowLeftPxRef[0] = coords.boundsInWindow().left
                }
            }
            .pointerInput(galleryId, firstPage.index, secondPage.index) {
                var lastArmedTapUptimeMs = -1000L
                var lastArmedTapPos = Offset.Zero
                var pendingSingleTapJob: Job? = null

                try {
                    awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    currentOnUserTouchChanged?.invoke(true)
                    val downPos = firstDown.position
                    val downUptime = firstDown.uptimeMillis
                    val primaryId = firstDown.id
                    val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                    val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                    val screenW = hostView.width.toFloat().coerceAtLeast(vw)
                    val screenX = windowLeftPxRef[0] + downPos.x
                    val inOuterBezel = downPos.x < bezelExclusionPx ||
                        downPos.x > (vw - bezelExclusionPx) ||
                        screenX < bezelExclusionPx ||
                        screenX > (screenW - bezelExclusionPx)

                    val recentlyStoppedScrolling = (downUptime - lastScrollStopMs) in 0L..POST_SCROLL_TAP_COOLDOWN_MS
                    val wasFlingingOnDown = (flingJobHolder[0]?.isActive == true) ||
                        currentIsParentScrolling() ||
                        recentlyStoppedScrolling
                    if (flingJobHolder[0]?.isActive == true) {
                        flingJobHolder[0]?.cancel()
                    }

                    val isSecondTapCandidate = currentZoomEnabled &&
                        !inOuterBezel &&
                        !wasFlingingOnDown &&
                        (downUptime - lastArmedTapUptimeMs) in 1L..DOUBLE_TAP_TIMEOUT_MS &&
                        (downPos - lastArmedTapPos).getDistance() <= doubleTapSlopPx

                    if (isSecondTapCandidate) {
                        pendingSingleTapJob?.cancel()
                        lastArmedTapUptimeMs = -1000L
                    }

                    val quickScaleFocal = if (isSecondTapCandidate) lastArmedTapPos else downPos
                    val quickScaleAnchorScale = currentScale
                    val quickScaleAnchorOffset = Offset(offsetX, offsetY)

                    var movedPastSlop = false
                    var hadMultiTouch = false
                    var maxPointersSeen = 1
                    var isQuickScaling = false
                    var notInterceptEventsUntilUp = false
                    var longPressFired = false
                    var externalConsumed = false
                    var prevPrimaryPos = downPos
                    var maxExcursionPx = 0f
                    var cumulativePathPx = 0f
                    val touchSlop = viewConfiguration.touchSlop
                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(downUptime, downPos)

                    val longPressJob: Job? = if (!inOuterBezel && !wasFlingingOnDown && !isSecondTapCandidate) {
                        scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            if (!movedPastSlop && !hadMultiTouch && !externalConsumed) {
                                longPressFired = true
                                val unscaledX = (downPos.x - offsetX) / currentScale.coerceAtLeast(1f)
                                val pickedLeft = unscaledX < vw * 0.5f
                                val pickedPage = if (pickedLeft) leftPage else rightPage
                                val pickedState = if (pickedLeft) leftState else rightState
                                currentOnLongPressHalf(
                                    pickedPage,
                                    pickedState is AsyncImagePainter.State.Success,
                                    pickedState is AsyncImagePainter.State.Error
                                )
                            }
                        }
                    } else {
                        null
                    }

                    var lastUpUptime = downUptime

                    try {
                        do {
                            val event = awaitPointerEvent()
                            var pressedCount = 0
                            var primaryPos = prevPrimaryPos
                            if (event.changes.size > maxPointersSeen) {
                                maxPointersSeen = event.changes.size
                            }
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (c.isConsumed) externalConsumed = true
                                if (c.id == primaryId) {
                                    primaryPos = c.position
                                    cumulativePathPx += (c.position - prevPrimaryPos).getDistance()
                                    prevPrimaryPos = c.position
                                    val exc = (c.position - downPos).getDistance()
                                    if (exc > maxExcursionPx) maxExcursionPx = exc
                                }
                                if (c.pressed) {
                                    pressedCount++
                                    if (c.id == primaryId) {
                                        velocityTracker.addPosition(c.uptimeMillis, c.position)
                                    }
                                } else if (c.id == primaryId) {
                                    lastUpUptime = c.uptimeMillis
                                }
                            }
                            if (pressedCount >= 2 || maxPointersSeen >= 2) {
                                hadMultiTouch = true
                                notInterceptEventsUntilUp = false
                                longPressJob?.cancel()
                                pendingSingleTapJob?.cancel()
                            }
                            if (maxExcursionPx > touchSlop) {
                                movedPastSlop = true
                                longPressJob?.cancel()
                            }
                            if (externalConsumed) longPressJob?.cancel()

                            val rawZoom = event.calculateZoom()
                            val zoomChange = if (rawZoom.isFinite() && rawZoom > 0f) rawZoom else 1f
                            val rawPan = event.calculatePan()
                            val panChange = if (rawPan.x.isFinite() && rawPan.y.isFinite()) rawPan else Offset.Zero

                            if (currentZoomEnabled && (pressedCount >= 2 || zoomChange != 1f)) {
                                animJobHolder[0]?.cancel()
                                val prevScale = currentScale
                                val nextScale = (prevScale * zoomChange).coerceIn(1f, PAGED_MAX_SCALE)
                                val centroid = resolveSafeCentroid(event)
                                if (centroid != null) {
                                    val rawOffset = ReaderGestureMath.computeFocalOffset(
                                        focalPoint = centroid,
                                        previousOffset = Offset(offsetX, offsetY),
                                        previousScale = prevScale,
                                        nextScale = nextScale,
                                        panDelta = panChange
                                    )
                                    if (nextScale <= 1.005f) {
                                        currentScale = 1f
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, nextScale)
                                        val clamped = b.clamp(rawOffset)
                                        currentScale = nextScale
                                        offsetX = clamped.x
                                        offsetY = clamped.y
                                    }
                                } else if (nextScale <= 1.005f) {
                                    currentScale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (pressedCount >= 2 || c.positionChanged()) c.consume()
                                }
                            } else if (currentZoomEnabled && isSecondTapCandidate && !hadMultiTouch && (isQuickScaling || abs(primaryPos.y - downPos.y) > touchSlop)) {
                                isQuickScaling = true
                                animJobHolder[0]?.cancel()
                                val totalPanY = primaryPos.y - downPos.y
                                val factor = (1f + totalPanY / quickScaleSpanPx).coerceAtLeast(0.20f)
                                val nextScale = (quickScaleAnchorScale * factor).coerceIn(1f, PAGED_MAX_SCALE)
                                val rawOffset = ReaderGestureMath.computeFocalOffset(
                                    focalPoint = quickScaleFocal,
                                    previousOffset = quickScaleAnchorOffset,
                                    previousScale = quickScaleAnchorScale,
                                    nextScale = nextScale
                                )
                                if (nextScale <= 1.005f) {
                                    currentScale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, nextScale)
                                    val clamped = b.clamp(rawOffset)
                                    currentScale = nextScale
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                }
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            } else if (!hadMultiTouch && !isQuickScaling && currentScale > 1.01f && !notInterceptEventsUntilUp && panChange != Offset.Zero) {
                                val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, currentScale)
                                val release = ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                                    dx = panChange.x,
                                    dy = panChange.y,
                                    edgeX = b.edgeX(offsetX),
                                    edgeY = b.edgeY(offsetY),
                                    parentScrollsVertically = false
                                )
                                if (release) {
                                    notInterceptEventsUntilUp = true
                                } else {
                                    animJobHolder[0]?.cancel()
                                    offsetX = b.clampX(offsetX + panChange.x)
                                    offsetY = b.clampY(offsetY + panChange.y)
                                    for (i in event.changes.indices) {
                                        val c = event.changes[i]
                                        if (c.positionChanged()) c.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        longPressJob?.cancel()
                        currentOnUserTouchChanged?.invoke(false)
                    }

                    if (!hadMultiTouch && !isQuickScaling && !notInterceptEventsUntilUp && movedPastSlop && currentScale > 1.01f) {
                        val vel = velocityTracker.calculateVelocity()
                        val vx = if (vel.x.isFinite()) vel.x.coerceIn(-7000f, 7000f) else 0f
                        val vy = if (vel.y.isFinite()) vel.y.coerceIn(-7000f, 7000f) else 0f
                        val speed = hypot(vx, vy)
                        if (speed > 140f) {
                            val dirX = vx / speed
                            val dirY = vy / speed
                            flingJobHolder[0]?.cancel()
                            flingJobHolder[0] = scope.launch {
                                var lastDist = 0f
                                AnimationState(0f, speed).animateDecay(decaySpec) {
                                    val deltaDist = value - lastDist
                                    lastDist = value
                                    val dx = deltaDist * dirX
                                    val dy = deltaDist * dirY
                                    val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, currentScale)
                                    val nextX = b.clampX(offsetX + dx)
                                    val nextY = b.clampY(offsetY + dy)
                                    val movedX = abs(nextX - offsetX)
                                    val movedY = abs(nextY - offsetY)
                                    offsetX = nextX
                                    offsetY = nextY
                                    if (abs(deltaDist) > 0.5f && movedX < 0.05f && movedY < 0.05f) {
                                        cancelAnimation()
                                    }
                                }
                            }
                        }
                    }

                    val pressDurationMs = (lastUpUptime - downUptime).coerceAtLeast(0L)
                    val withinIntentionalTapSlop = maxExcursionPx < touchSlop &&
                        cumulativePathPx < touchSlop * 1.25f
                    val cleanTap = !movedPastSlop &&
                        withinIntentionalTapSlop &&
                        pressDurationMs in 0L..MAX_INTENTIONAL_TAP_DURATION_MS &&
                        !hadMultiTouch &&
                        maxPointersSeen == 1 &&
                        !isQuickScaling &&
                        !longPressFired &&
                        !externalConsumed &&
                        !inOuterBezel &&
                        !wasFlingingOnDown &&
                        !currentIsParentScrolling()

                    if (cleanTap) {
                        if (currentZoomEnabled && isSecondTapCandidate) {
                            animJobHolder[0]?.cancel()
                            val s0 = currentScale
                            val ox0 = offsetX
                            val oy0 = offsetY
                            val s1 = if (s0 > 1.18f) {
                                1f
                            } else {
                                ReaderGestureMath.computeDoubleTapFillScale(
                                    viewport = viewportSize,
                                    contentAspectRatio = combinedRatio,
                                    fillWidthLayout = false
                                )
                            }
                            val o1 = if (s1 <= 1.005f) {
                                Offset.Zero
                            } else {
                                val raw = ReaderGestureMath.computeFocalOffset(quickScaleFocal, Offset(ox0, oy0), s0, s1)
                                ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, s1).clamp(raw)
                            }
                            animJobHolder[0] = scope.launch {
                                animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { f, _ ->
                                    currentScale = s0 + (s1 - s0) * f
                                    offsetX = ox0 + (o1.x - ox0) * f
                                    offsetY = oy0 + (o1.y - oy0) * f
                                }
                            }
                        } else {
                            val action = ReaderTapZonePolicy.resolveAction(
                                relX = downPos.x / vw,
                                relY = downPos.y / vh,
                                layout = currentTapZoneLayout,
                                useRtl = currentRtlOrder,
                                invertMode = currentTapInvertMode,
                                readingMode = ReadingMode.PAGED,
                                customConfig = currentCustomTapZoneConfig,
                                enableCenterTapHudToggle = currentCenterTapHudEnabled
                            )
                            if (action == ReaderTapAction.NONE) {
                                pendingSingleTapJob?.cancel()
                                lastArmedTapUptimeMs = -1000L
                            } else if (!currentZoomEnabled) {
                                pendingSingleTapJob?.cancel()
                                lastArmedTapUptimeMs = -1000L
                                when (action) {
                                    ReaderTapAction.PREV -> currentOnTapPrev()
                                    ReaderTapAction.NEXT -> currentOnTapNext()
                                    ReaderTapAction.MENU -> currentOnTapMenu()
                                    ReaderTapAction.NONE -> Unit
                                }
                            } else if (currentScale <= 1.01f && (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT)) {
                                pendingSingleTapJob?.cancel()
                                lastArmedTapUptimeMs = -1000L
                                if (action == ReaderTapAction.PREV) currentOnTapPrev() else currentOnTapNext()
                            } else {
                                lastArmedTapUptimeMs = lastUpUptime
                                lastArmedTapPos = downPos
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = scope.launch {
                                    delay(DOUBLE_TAP_TIMEOUT_MS)
                                    lastArmedTapUptimeMs = -1000L
                                    if (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT) {
                                        if (currentNavigateToPan && currentScale > 1.08f) {
                                            val b = ReaderGestureMath.computeBounds(viewportSize, combinedRatio, false, currentScale)
                                            val edgeX = b.edgeX(offsetX)
                                            val fwdSign = if (rtlOrder) 1f else -1f
                                            val sign = if (action == ReaderTapAction.NEXT) fwdSign else -fwdSign
                                            val canPan = (sign < 0f && edgeX != ScrollEdge.END && edgeX != ScrollEdge.BOTH) ||
                                                (sign > 0f && edgeX != ScrollEdge.START && edgeX != ScrollEdge.BOTH)
                                            if (canPan) {
                                                val startOx = offsetX
                                                val targetOx = b.clampX(startOx + sign * vw * 0.75f)
                                                animJobHolder[0]?.cancel()
                                                animJobHolder[0] = scope.launch {
                                                    animate(startOx, targetOx, animationSpec = tween(230, easing = FastOutSlowInEasing)) { v, _ ->
                                                        offsetX = v
                                                    }
                                                }
                                            } else {
                                                currentScale = clampedInitial
                                                offsetX = 0f
                                                offsetY = 0f
                                                if (action == ReaderTapAction.PREV) currentOnTapPrev() else currentOnTapNext()
                                            }
                                        } else {
                                            if (action == ReaderTapAction.PREV) currentOnTapPrev() else currentOnTapNext()
                                        }
                                    } else if (action == ReaderTapAction.MENU) {
                                        currentOnTapMenu()
                                    }
                                }
                            }
                        }
                    }
                    }
                } finally {
                    pendingSingleTapJob?.cancel()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    val s = currentScale
                    scaleX = s
                    scaleY = s
                    translationX = offsetX
                    translationY = offsetY
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterEnd
            ) {
                AsyncImage(
                    model = leftReq,
                    contentDescription = "Page ${leftPage.index + 1}",
                    colorFilter = leftColorFilter,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterEnd,
                    onState = { st ->
                        leftState = st
                        if (st is AsyncImagePainter.State.Success) {
                            val intrinsic = st.painter.intrinsicSize
                            if (intrinsic.width > 0f && intrinsic.height > 0f && intrinsic.width.isFinite() && intrinsic.height.isFinite()) {
                                val nextR = (intrinsic.width / intrinsic.height).coerceIn(0.25f, 3.0f)
                                if (abs(nextR - leftIntrinsicRatio) > 0.01f) {
                                    leftIntrinsicRatio = nextR
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (leftState is AsyncImagePainter.State.Error) {
                    PageLoadFailureRetryCard(
                        pageNumberOneBased = leftPage.index + 1,
                        onRetry = { leftRetryNonce++ },
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.CenterStart
            ) {
                AsyncImage(
                    model = rightReq,
                    contentDescription = "Page ${rightPage.index + 1}",
                    colorFilter = rightColorFilter,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    onState = { st ->
                        rightState = st
                        if (st is AsyncImagePainter.State.Success) {
                            val intrinsic = st.painter.intrinsicSize
                            if (intrinsic.width > 0f && intrinsic.height > 0f && intrinsic.width.isFinite() && intrinsic.height.isFinite()) {
                                val nextR = (intrinsic.width / intrinsic.height).coerceIn(0.25f, 3.0f)
                                if (abs(nextR - rightIntrinsicRatio) > 0.01f) {
                                    rightIntrinsicRatio = nextR
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (rightState is AsyncImagePainter.State.Error) {
                    PageLoadFailureRetryCard(
                        pageNumberOneBased = rightPage.index + 1,
                        onRetry = { rightRetryNonce++ },
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }
    }
}

@Composable
fun WebtoonZoomContainer(
    listState: LazyListState,
    hasTopSpacerItem: Boolean,
    pageCount: Int,
    tapZoneLayout: ReaderTapZoneLayout,
    tapInvertMode: ReaderTapInvertMode,
    onTapPrev: () -> Unit,
    onTapNext: () -> Unit,
    onTapMenu: () -> Unit,
    onLongPressPageIndex: (pageIndexZeroBased: Int) -> Unit,
    onTransformActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    zoomEnabled: Boolean = false,
    centerTapHudEnabled: Boolean = false,
    onUserTouchChanged: ((Boolean) -> Unit)? = null,
    onScaleChanged: ((Float) -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope()
    val currentOnTapPrev by rememberUpdatedState(onTapPrev)
    val currentOnTapNext by rememberUpdatedState(onTapNext)
    val currentOnTapMenu by rememberUpdatedState(onTapMenu)
    val currentOnLongPressIdx by rememberUpdatedState(onLongPressPageIndex)
    val currentOnTransformChanged by rememberUpdatedState(onTransformActiveChanged)
    val currentOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val currentOnScaleChanged by rememberUpdatedState(onScaleChanged)
    val currentZoomEnabled by rememberUpdatedState(zoomEnabled)
    val currentCenterTapHudEnabled by rememberUpdatedState(centerTapHudEnabled)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var currentScale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(currentScale) {
        currentOnScaleChanged?.invoke(currentScale)
    }
    val animJobHolder = remember { arrayOfNulls<Job>(1) }
    val flingJobHolder = remember { arrayOfNulls<Job>(1) }
    var lastScrollStopMs by remember { mutableLongStateOf(0L) }

    DisposableEffect(Unit) {
        onDispose {
            animJobHolder[0]?.cancel()
            flingJobHolder[0]?.cancel()
        }
    }

    LaunchedEffect(zoomEnabled) {
        if (!zoomEnabled) {
            animJobHolder[0]?.cancel()
            flingJobHolder[0]?.cancel()
            currentScale = 1f
            offsetX = 0f
            currentOnTransformChanged(false)
        }
    }

    LaunchedEffect(Unit) {
        var wasScrolling = false
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (wasScrolling && !scrolling) {
                    lastScrollStopMs = SystemClock.uptimeMillis()
                }
                wasScrolling = scrolling
            }
    }

    fun clampWebtoonX(rawX: Float, s: Float): Float {
        val vw = viewportSize.width.toFloat()
        if (!rawX.isFinite() || !s.isFinite() || !vw.isFinite() || vw <= 1f || s <= 1.005f) return 0f
        val minX = vw * (1f - s)
        return if (minX >= 0f) 0f else rawX.coerceIn(minX, 0f)
    }

    LaunchedEffect(viewportSize) {
        offsetX = clampWebtoonX(offsetX, currentScale)
    }

    val bezelExclusionPx = with(density) { BEZEL_EXCLUSION_DP.dp.toPx() }
    val doubleTapSlopPx = with(density) { 42.dp.toPx() }
    val quickScaleSpanPx = with(density) { 200.dp.toPx() }
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }
    val windowLeftPxRef = remember { FloatArray(1) }
    val velocityTracker = remember { VelocityTracker() }

    fun resolvePageIndexAtTouchY(touchY: Float): Int? {
        if (pageCount <= 0) return null
        val unscaledY = touchY / currentScale.coerceAtLeast(1f)
        val visible = listState.layoutInfo.visibleItemsInfo
        for (info in visible) {
            val itemTop = info.offset.toFloat()
            val itemBottom = (info.offset + info.size).toFloat()
            if (unscaledY in itemTop..itemBottom) {
                val pageIdx = if (hasTopSpacerItem) info.index - 1 else info.index
                if (pageIdx in 0 until pageCount) {
                    return pageIdx
                }
            }
        }
        return null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { sz ->
                if (sz != viewportSize) viewportSize = sz
            }
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    windowLeftPxRef[0] = coords.boundsInWindow().left
                }
            }
            .pointerInput(pageCount, hasTopSpacerItem) {
                var lastArmedTapUptimeMs = -1000L
                var lastArmedTapPos = Offset.Zero
                var pendingMenuTapJob: Job? = null

                try {
                    awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    currentOnUserTouchChanged?.invoke(true)
                    val downPos = firstDown.position
                    val downUptime = firstDown.uptimeMillis
                    val primaryId = firstDown.id
                    val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                    val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                    val screenW = hostView.width.toFloat().coerceAtLeast(vw)
                    val screenX = windowLeftPxRef[0] + downPos.x
                    val inOuterBezel = downPos.x < bezelExclusionPx ||
                        downPos.x > (vw - bezelExclusionPx) ||
                        screenX < bezelExclusionPx ||
                        screenX > (screenW - bezelExclusionPx)

                    val recentlyStoppedScrolling = (downUptime - lastScrollStopMs) in 0L..POST_SCROLL_TAP_COOLDOWN_MS
                    val wasFlingingOnDown = (flingJobHolder[0]?.isActive == true) ||
                        listState.isScrollInProgress ||
                        recentlyStoppedScrolling
                    if (flingJobHolder[0]?.isActive == true) {
                        flingJobHolder[0]?.cancel()
                        currentOnTransformChanged(false)
                    }

                    val isSecondTapCandidate = currentZoomEnabled &&
                        !inOuterBezel &&
                        !wasFlingingOnDown &&
                        (downUptime - lastArmedTapUptimeMs) in 1L..DOUBLE_TAP_TIMEOUT_MS &&
                        (downPos - lastArmedTapPos).getDistance() <= doubleTapSlopPx

                    if (isSecondTapCandidate) {
                        pendingMenuTapJob?.cancel()
                        lastArmedTapUptimeMs = -1000L
                    }

                    val quickScaleFocal = if (isSecondTapCandidate) lastArmedTapPos else downPos
                    val quickScaleAnchorScale = currentScale
                    val quickScaleAnchorOx = offsetX

                    var movedPastSlop = false
                    var hadMultiTouch = false
                    var maxPointersSeen = 1
                    var isQuickScaling = false
                    var longPressFired = false
                    var externalConsumed = false
                    var prevPrimaryPos = downPos
                    var maxExcursionPx = 0f
                    var cumulativePathPx = 0f
                    val touchSlop = viewConfiguration.touchSlop
                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(downUptime, downPos)

                    val longPressJob: Job? = if (!inOuterBezel && !wasFlingingOnDown && !isSecondTapCandidate) {
                        scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            if (!movedPastSlop && !hadMultiTouch && !externalConsumed) {
                                val idx = resolvePageIndexAtTouchY(downPos.y)
                                if (idx != null) {
                                    longPressFired = true
                                    currentOnLongPressIdx(idx)
                                }
                            }
                        }
                    } else {
                        null
                    }

                    var lastUpUptime = downUptime

                    try {
                        do {
                            val event = awaitPointerEvent()
                            var pressedCount = 0
                            var primaryPos = prevPrimaryPos
                            if (event.changes.size > maxPointersSeen) {
                                maxPointersSeen = event.changes.size
                            }
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (c.isConsumed) {
                                    externalConsumed = true
                                }
                                if (c.id == primaryId) {
                                    primaryPos = c.position
                                    cumulativePathPx += (c.position - prevPrimaryPos).getDistance()
                                    prevPrimaryPos = c.position
                                    val exc = (c.position - downPos).getDistance()
                                    if (exc > maxExcursionPx) maxExcursionPx = exc
                                }
                                if (c.pressed) {
                                    pressedCount++
                                    if (c.id == primaryId) {
                                        velocityTracker.addPosition(c.uptimeMillis, c.position)
                                    }
                                } else if (c.id == primaryId) {
                                    lastUpUptime = c.uptimeMillis
                                }
                            }

                            if (pressedCount >= 2 || maxPointersSeen >= 2) {
                                hadMultiTouch = true
                                longPressJob?.cancel()
                                pendingMenuTapJob?.cancel()
                            }

                            if (maxExcursionPx > touchSlop) {
                                movedPastSlop = true
                                longPressJob?.cancel()
                            }
                            if (externalConsumed) {
                                longPressJob?.cancel()
                            }

                            val rawZoom = event.calculateZoom()
                            val zoomChange = if (rawZoom.isFinite() && rawZoom > 0f) rawZoom else 1f
                            val rawPan = event.calculatePan()
                            val panChange = if (rawPan.x.isFinite() && rawPan.y.isFinite()) rawPan else Offset.Zero

                            if (currentZoomEnabled && (pressedCount >= 2 || zoomChange != 1f)) {
                                animJobHolder[0]?.cancel()
                                currentOnTransformChanged(true)
                                val prevScale = currentScale
                                val nextScale = (prevScale * zoomChange).coerceIn(1f, WEBTOON_MAX_SCALE)
                                val centroid = resolveSafeCentroid(event)
                                if (centroid != null) {
                                    val ratio = nextScale / prevScale.coerceAtLeast(0.01f)
                                    val rawOx = (centroid.x + panChange.x) - (centroid.x - offsetX) * ratio
                                    val focalContentDeltaY = (centroid.y / prevScale.coerceAtLeast(1f)) -
                                        ((centroid.y + panChange.y) / nextScale.coerceAtLeast(1f))
                                    if (focalContentDeltaY.isFinite() && abs(focalContentDeltaY) > 0.1f) {
                                        listState.dispatchRawDelta(focalContentDeltaY)
                                    }
                                    currentScale = if (nextScale <= 1.005f) 1f else nextScale
                                    offsetX = clampWebtoonX(rawOx, currentScale)
                                } else if (nextScale <= 1.005f) {
                                    currentScale = 1f
                                    offsetX = 0f
                                }
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (pressedCount >= 2 || c.positionChanged()) c.consume()
                                }
                            } else if (currentZoomEnabled && isSecondTapCandidate && !hadMultiTouch && (isQuickScaling || abs(primaryPos.y - downPos.y) > touchSlop)) {
                                isQuickScaling = true
                                animJobHolder[0]?.cancel()
                                currentOnTransformChanged(true)
                                val totalPanY = primaryPos.y - downPos.y
                                val factor = (1f + totalPanY / quickScaleSpanPx).coerceAtLeast(0.20f)
                                val prevScale = currentScale
                                val nextScale = (quickScaleAnchorScale * factor).coerceIn(1f, WEBTOON_MAX_SCALE)
                                val ratio = nextScale / quickScaleAnchorScale.coerceAtLeast(0.01f)
                                val rawOx = quickScaleFocal.x - (quickScaleFocal.x - quickScaleAnchorOx) * ratio
                                val focalDeltaY = (quickScaleFocal.y / prevScale.coerceAtLeast(1f)) -
                                    (quickScaleFocal.y / nextScale.coerceAtLeast(1f))
                                if (focalDeltaY.isFinite() && abs(focalDeltaY) > 0.1f) {
                                    listState.dispatchRawDelta(focalDeltaY)
                                }
                                currentScale = if (nextScale <= 1.005f) 1f else nextScale
                                offsetX = clampWebtoonX(rawOx, currentScale)
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            } else if (!hadMultiTouch && !isQuickScaling && currentScale > 1.01f && panChange != Offset.Zero) {
                                animJobHolder[0]?.cancel()
                                currentOnTransformChanged(true)
                                offsetX = clampWebtoonX(offsetX + panChange.x, currentScale)
                                if (abs(panChange.y) > 0.05f) {
                                    listState.dispatchRawDelta(-panChange.y / currentScale)
                                }
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        longPressJob?.cancel()
                        currentOnTransformChanged(false)
                        currentOnUserTouchChanged?.invoke(false)
                    }

                    if (!hadMultiTouch && !isQuickScaling && movedPastSlop && currentScale > 1.01f) {
                        val vel = velocityTracker.calculateVelocity()
                        val vx = if (vel.x.isFinite()) vel.x.coerceIn(-7000f, 7000f) else 0f
                        val vy = if (vel.y.isFinite()) vel.y.coerceIn(-8500f, 8500f) else 0f
                        val speed = hypot(vx, vy)
                        if (speed > 140f) {
                            val dirX = vx / speed
                            val dirY = vy / speed
                            flingJobHolder[0]?.cancel()
                            flingJobHolder[0] = scope.launch {
                                currentOnTransformChanged(true)
                                try {
                                    var lastDist = 0f
                                    AnimationState(0f, speed).animateDecay(decaySpec) {
                                        val deltaDist = value - lastDist
                                        lastDist = value
                                        val dx = deltaDist * dirX
                                        val dy = deltaDist * dirY
                                        val nextOx = clampWebtoonX(offsetX + dx, currentScale)
                                        val movedX = abs(nextOx - offsetX)
                                        offsetX = nextOx
                                        val consumedY = listState.dispatchRawDelta(-dy / currentScale.coerceAtLeast(1f))
                                        if (abs(deltaDist) > 0.5f && movedX < 0.05f && abs(consumedY) < 0.05f) {
                                            cancelAnimation()
                                        }
                                    }
                                } finally {
                                    currentOnTransformChanged(false)
                                }
                            }
                        }
                    }

                    val pressDurationMs = (lastUpUptime - downUptime).coerceAtLeast(0L)
                    val withinIntentionalTapSlop = maxExcursionPx < touchSlop &&
                        cumulativePathPx < touchSlop * 1.25f
                    val cleanStationaryTap = !movedPastSlop &&
                        withinIntentionalTapSlop &&
                        pressDurationMs in 0L..MAX_INTENTIONAL_TAP_DURATION_MS &&
                        !hadMultiTouch &&
                        maxPointersSeen == 1 &&
                        !isQuickScaling &&
                        !longPressFired &&
                        !externalConsumed &&
                        !inOuterBezel &&
                        !wasFlingingOnDown &&
                        !listState.isScrollInProgress

                    if (cleanStationaryTap) {
                        if (currentZoomEnabled && isSecondTapCandidate) {
                            animJobHolder[0]?.cancel()
                            val startScale = currentScale
                            val startOx = offsetX
                            val targetScale = if (startScale > 1.15f) 1f else WEBTOON_DOUBLE_TAP_SCALE
                            val targetOx = if (targetScale <= 1.005f) {
                                0f
                            } else {
                                val ratio = targetScale / startScale.coerceAtLeast(0.01f)
                                clampWebtoonX(quickScaleFocal.x - (quickScaleFocal.x - startOx) * ratio, targetScale)
                            }
                            animJobHolder[0] = scope.launch {
                                currentOnTransformChanged(true)
                                var prevS = startScale
                                try {
                                    animate(
                                        initialValue = 0f,
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                    ) { frac, _ ->
                                        val nextS = startScale + (targetScale - startScale) * frac
                                        val deltaY = (quickScaleFocal.y / prevS.coerceAtLeast(1f)) -
                                            (quickScaleFocal.y / nextS.coerceAtLeast(1f))
                                        if (abs(deltaY) > 0.05f) {
                                            listState.dispatchRawDelta(deltaY)
                                        }
                                        prevS = nextS
                                        currentScale = nextS
                                        offsetX = startOx + (targetOx - startOx) * frac
                                    }
                                } finally {
                                    currentOnTransformChanged(false)
                                }
                            }
                        } else {
                            val action = ReaderTapZonePolicy.resolveAction(
                                relX = downPos.x / vw,
                                relY = downPos.y / vh,
                                layout = tapZoneLayout,
                                useRtl = false,
                                invertMode = tapInvertMode,
                                readingMode = ReadingMode.WEBTOON,
                                enableCenterTapHudToggle = currentCenterTapHudEnabled
                            )
                            if (!currentZoomEnabled) {
                                pendingMenuTapJob?.cancel()
                                lastArmedTapUptimeMs = -1000L
                                if (action == ReaderTapAction.MENU) {
                                    currentOnTapMenu()
                                }
                            } else if (currentScale <= 1.01f && (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT)) {
                                pendingMenuTapJob?.cancel()
                                lastArmedTapUptimeMs = -1000L
                                if (action == ReaderTapAction.PREV) {
                                    currentOnTapPrev()
                                } else {
                                    currentOnTapNext()
                                }
                            } else {
                                lastArmedTapUptimeMs = lastUpUptime
                                lastArmedTapPos = downPos
                                pendingMenuTapJob?.cancel()
                                pendingMenuTapJob = scope.launch {
                                    delay(DOUBLE_TAP_TIMEOUT_MS)
                                    lastArmedTapUptimeMs = -1000L
                                    currentOnTapMenu()
                                }
                            }
                        }
                    }
                    }
                } finally {
                    pendingMenuTapJob?.cancel()
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    val s = currentScale
                    scaleX = s
                    scaleY = s
                    translationX = offsetX
                    translationY = 0f
                }
        ) {
            content()
        }
    }
}
