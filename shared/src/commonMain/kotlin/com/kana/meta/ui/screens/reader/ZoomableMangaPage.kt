package com.kana.meta.ui.screens.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.model.ReadingMode
import com.kana.meta.core.policy.LocalAdaptiveScanRescueEnabled
import com.kana.meta.core.policy.LocalDisplayAdjustmentParams
import com.kana.meta.core.policy.LocalPageColorFilter
import com.kana.meta.core.policy.ReaderTapAction
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderTapZonePolicy
import com.kana.meta.core.policy.ReaderVisualPolicy
import com.kana.meta.core.policy.SpreadSliceHalf
import com.kana.meta.data.archive.ArchiveDocumentEngine
import com.kana.meta.data.archive.ArchivePageUri
import com.kana.meta.data.archive.ParsedArchiveUri
import com.kana.meta.data.reader.PageCropMetrics
import com.kana.meta.data.reader.ReaderCropRepository
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformTime
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.Path
import okio.Path.Companion.toPath
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val PAGE_MAX_ZOOM = 8.0f
private const val WEBTOON_MAX_ZOOM = 4.0f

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
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    initialScale: Float = 1f,
    inVerticalList: Boolean = false,
    webtoonMode: Boolean = false,
    externalZoomManaged: Boolean = false,
    edgeTapZonesEnabled: Boolean = true,
    readingMode: ReadingMode = if (webtoonMode) ReadingMode.WEBTOON else if (inVerticalList) ReadingMode.VERTICAL else ReadingMode.PAGED,
    tapZoneLayout: ReaderTapZoneLayout = ReaderTapZoneLayout.RIGHT_AND_LEFT,
    tapInvertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
    useRtl: Boolean = false,
    navigateToPan: Boolean = true,
    autoCropBorders: Boolean = false,
    sliceHalf: SpreadSliceHalf? = null,
    cropRepository: ReaderCropRepository? = null,
    stabilizedCropMetrics: PageCropMetrics? = null,
    onRawCropAnalyzed: ((pageIndex: Int, metrics: PageCropMetrics) -> Unit)? = null,
    dataUsageType: DataUsageType = DataUsageType.FULL,
    localLibraryIndex: LocalLibraryIndex? = null,
    resolvedLocalPath: Path? = null,
    resolvedArchiveUri: String? = null,
    overrideUrl: String? = null,
    initialAspectRatio: Float? = null,
    onTapLeftEdge: () -> Unit = {},
    onTapRightEdge: () -> Unit = {},
    onTapCenter: () -> Unit,
    onLongPressPage: (imageReady: Boolean, imageFailed: Boolean) -> Unit = { _, _ -> },
    onTransformActiveChanged: (Boolean) -> Unit = {},
    onUserTouchChanged: ((Boolean) -> Unit)? = null,
    onPageLoadStateChanged: ((pageIndex: Int, isReady: Boolean, isFailed: Boolean) -> Unit)? = null,
    onImageFailed: () -> Unit = {},
    onImageLoaded: () -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val basePageColorFilter = LocalPageColorFilter.current
    val adaptiveScanRescue = LocalAdaptiveScanRescueEnabled.current
    val displayAdjustmentParams = LocalDisplayAdjustmentParams.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val flingDecay = rememberSplineBasedDecay<Float>()
    val trimEpoch by WebtoonTileDecoder.trimEpoch.collectAsState()

    val resolvedSource = remember(
        galleryId,
        page.index,
        page.imageUrl,
        page.thumbUrl,
        page.localPath,
        dataUsageType,
        localLibraryIndex,
        resolvedLocalPath,
        resolvedArchiveUri,
        overrideUrl
    ) {
        if (resolvedLocalPath != null || resolvedArchiveUri != null || overrideUrl != null) {
            ResolvedReaderPageSource(
                localPath = resolvedLocalPath,
                remoteUrl = resolvedArchiveUri ?: overrideUrl,
                diskCacheKey = resolvedArchiveUri ?: overrideUrl ?: page.imageUrl
            )
        } else {
            ReaderPageSourceResolver.resolve(galleryId, page, dataUsageType, localLibraryIndex)
        }
    }
    val effectiveLocalPath = resolvedSource.localPath
    val effectiveRemoteOrArchive = resolvedSource.remoteUrl
    val effectiveArchiveUri = remember(effectiveRemoteOrArchive, page.localPath, page.imageUrl) {
        effectiveRemoteOrArchive?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
            ?: page.imageUrl.takeIf { ArchivePageUri.isArchiveUri(it) }
    }
    val effectiveOverrideUrl = effectiveRemoteOrArchive?.takeIf { !ArchivePageUri.isArchiveUri(it) }
    val pdfRef = remember(effectiveArchiveUri) {
        ArchivePageUri.parse(effectiveArchiveUri) as? ParsedArchiveUri.PdfPageRef
    }
    val isArchivePdf = pdfRef != null

    val fs = PlatformFs.fileSystem
    val hasLocalFile = remember(effectiveLocalPath, page.localPath) {
        val candidate = effectiveLocalPath
            ?: page.localPath?.takeIf { it.isNotBlank() && !ArchivePageUri.isArchiveUri(it) }?.toPath()
        candidate != null && runCatching { fs.metadataOrNull(candidate)?.isRegularFile == true }.getOrDefault(false)
    }
    val cacheKey = remember(
        galleryId,
        page.index,
        page.imageUrl,
        effectiveLocalPath,
        effectiveArchiveUri,
        effectiveOverrideUrl
    ) {
        effectiveArchiveUri ?: ReaderImageRequestFactory.cacheKeyFor(
            galleryId = galleryId,
            page = page,
            overrideUrl = effectiveOverrideUrl,
            resolvedLocalPath = effectiveLocalPath
        )
    }

    val initialClampedScale = initialScale.coerceIn(1f, 4f)
    var scale by remember(galleryId, page.index, webtoonMode) { mutableFloatStateOf(initialClampedScale) }
    var offsetX by remember(galleryId, page.index, webtoonMode) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index, webtoonMode) { mutableFloatStateOf(0f) }
    var transformFlags by remember(galleryId, page.index) { mutableIntStateOf(ReaderGestureMath.TRANSFORM_FLAG_NONE) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var activeGestureJob by remember(galleryId, page.index) { mutableStateOf<Job?>(null) }
    var lastTransformEndMs by remember(galleryId, page.index) { mutableStateOf(0L) }

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var appStopped by remember { mutableStateOf(false) }
    var resumeNonce by remember { mutableIntStateOf(0) }

    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    var stripPlan by remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateOf<TallStripPlan?>(null)
    }
    var planInspectionDone by remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateOf(false)
    }
    val decodedSlices = remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateMapOf<Int, ImageBitmap>()
    }
    val sliceVisibilityTopY = remember(galleryId, page.index) { mutableStateMapOf<Int, Float>() }

    var pagedZoomSource by remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateOf<PagedZoomSource?>(null)
    }
    var pagedZoomTile by remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateOf<DecodedPagedTile?>(null)
    }
    var pdfZoomBitmap by remember(galleryId, page.index, cacheKey, webtoonMode, retryNonce) {
        mutableStateOf<ImageBitmap?>(null)
    }

    val initialKnownRatio = remember(page.width, page.height, initialAspectRatio, webtoonMode) {
        val raw = when {
            initialAspectRatio != null && initialAspectRatio > 0f -> initialAspectRatio
            page.width > 0 && page.height > 0 -> page.width.toFloat() / page.height.toFloat()
            else -> if (webtoonMode) 0.55f else 0.707f
        }
        val minRatio = if (webtoonMode) {
            TallStripTilingPolicy.MIN_WEBTOON_ASPECT_RATIO
        } else {
            TallStripTilingPolicy.MIN_PAGED_ASPECT_RATIO
        }
        raw.coerceIn(minRatio, 6.0f)
    }
    var resolvedRatio by remember(galleryId, page.index, webtoonMode) {
        mutableFloatStateOf(initialKnownRatio)
    }

    val knownTall = remember(page.width, page.height, webtoonMode, isArchivePdf) {
        !isArchivePdf && webtoonMode && TallStripTilingPolicy.shouldTile(page.width, page.height, webtoonMode = true)
    }

    var localCropMetrics by remember(galleryId, page.index, cacheKey, retryNonce) {
        mutableStateOf(
            cropRepository?.peekCachedRaw(
                effectiveLocalPath?.toString() ?: cacheKey
            )
        )
    }
    val needCropInspection = cropRepository != null &&
        (autoCropBorders || sliceHalf != null || adaptiveScanRescue || onRawCropAnalyzed != null)
    val readyForCrop = hasLocalFile || effectiveArchiveUri != null || imageState is AsyncImagePainter.State.Success
    LaunchedEffect(
        needCropInspection,
        galleryId,
        page.index,
        effectiveLocalPath,
        effectiveArchiveUri,
        resolvedSource.diskCacheKey,
        readyForCrop
    ) {
        if (!needCropInspection || !readyForCrop) return@LaunchedEffect
        val repo = cropRepository ?: return@LaunchedEffect
        val analyzed = repo.analyzePageSource(
            localFile = effectiveLocalPath,
            diskCacheKey = effectiveArchiveUri ?: ReaderImageRequestFactory.resolveDiskCacheKey(
                page = page,
                overrideUrl = effectiveOverrideUrl,
                resolvedLocalPath = effectiveLocalPath
            )
        )
        localCropMetrics = analyzed
        onRawCropAnalyzed?.invoke(page.index, analyzed)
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
        SpreadSliceHalf.LEFT_HALF -> seamU.coerceAtMost(cropU1Base).coerceAtLeast(cropU0 + 0.10f)
        SpreadSliceHalf.RIGHT_HALF -> cropU1Base.coerceAtLeast(cropU0 + 0.10f)
        null -> cropU1Base.coerceAtLeast(cropU0 + 0.10f)
    }
    val cropSpanU = (cropU1 - cropU0).coerceIn(0.10f, 1f)
    val cropSpanV = (cropV1 - cropV0).coerceIn(0.10f, 1f)
    val effectiveAspectRatio = TallStripTilingPolicy.clampPageAspectRatio(
        width = ((resolvedRatio * cropSpanU / cropSpanV) * 1000f).roundToInt().coerceAtLeast(1),
        height = 1000,
        webtoonMode = webtoonMode
    )

    LaunchedEffect(stripPlan, imageState) {
        val ready = stripPlan != null || imageState is AsyncImagePainter.State.Success
        val failed = stripPlan == null && imageState is AsyncImagePainter.State.Error
        onPageLoadStateChanged?.invoke(page.index, ready, failed)
    }

    val latestTapLayout by rememberUpdatedState(
        if (!edgeTapZonesEnabled) ReaderTapZoneLayout.DISABLED else tapZoneLayout
    )
    val latestTapInvert by rememberUpdatedState(tapInvertMode)
    val latestUseRtl by rememberUpdatedState(useRtl)
    val latestReadingMode by rememberUpdatedState(readingMode)
    val latestNavigateToPan by rememberUpdatedState(navigateToPan)
    val latestInVerticalList by rememberUpdatedState(inVerticalList)
    val latestOnTapLeft by rememberUpdatedState(onTapLeftEdge)
    val latestOnTapRight by rememberUpdatedState(onTapRightEdge)
    val latestOnTapCenter by rememberUpdatedState(onTapCenter)
    val latestOnLongPress by rememberUpdatedState(onLongPressPage)
    val latestOnTransformActive by rememberUpdatedState(onTransformActiveChanged)
    val latestOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val latestWindowSize by rememberUpdatedState(windowSize)
    val latestTransformPaused by rememberUpdatedState(
        (transformFlags and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0
    )

    LaunchedEffect(initialClampedScale) {
        if (abs(scale - initialClampedScale) > 0.05f && scale <= 1.05f) {
            scale = initialClampedScale
            offsetX = 0f
            offsetY = 0f
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        appStopped = true
        decodedSlices.clear()
        pagedZoomTile = null
        pdfZoomBitmap = null
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (appStopped) {
            appStopped = false
            resumeNonce += 1
        }
    }

    DisposableEffect(galleryId, page.index) {
        onDispose {
            activeGestureJob?.cancel()
            decodedSlices.clear()
            pagedZoomTile = null
            pdfZoomBitmap = null
            latestOnTransformActive(false)
        }
    }

    LaunchedEffect(trimEpoch) {
        if (trimEpoch > 0) {
            if (scale <= 1.05f) {
                pagedZoomTile = null
                pdfZoomBitmap = null
            }
            if (decodedSlices.size > 4) {
                val keys = decodedSlices.keys.toList()
                for (i in 0 until (keys.size - 4)) {
                    decodedSlices.remove(keys[i])
                }
            }
        }
    }

    LaunchedEffect(
        galleryId,
        page.index,
        webtoonMode,
        imageState,
        effectiveLocalPath,
        effectiveArchiveUri,
        effectiveOverrideUrl,
        isArchivePdf,
        appStopped,
        resumeNonce,
        viewportSize.width
    ) {
        if (appStopped || isArchivePdf) {
            planInspectionDone = true
            return@LaunchedEffect
        }
        val imageDone = imageState is AsyncImagePainter.State.Success ||
            imageState is AsyncImagePainter.State.Error ||
            knownTall ||
            hasLocalFile
        if (!imageDone) return@LaunchedEffect

        val targetW = max(viewportSize.width, windowSize.width).coerceAtLeast(1080)
        val plan = WebtoonTileDecoder.inspectPlan(
            diskCache = imageLoader.diskCache,
            galleryId = galleryId,
            page = page,
            resolvedLocalPath = effectiveLocalPath,
            resolvedArchiveUri = effectiveArchiveUri,
            overrideUrl = effectiveOverrideUrl,
            webtoonMode = webtoonMode,
            zoomedDeep = scale >= TallStripTilingPolicy.ZOOM_TILE_ACTIVATION_SCALE,
            targetViewportWidthPx = targetW
        )
        stripPlan = plan
        planInspectionDone = true
        if (plan != null && plan.sourceWidth > 0 && plan.sourceHeight > 0) {
            resolvedRatio = TallStripTilingPolicy.clampPageAspectRatio(
                width = plan.sourceWidth,
                height = plan.sourceHeight,
                webtoonMode = webtoonMode
            )
            onImageLoaded()
        }

        if (!webtoonMode && plan == null) {
            pagedZoomSource = WebtoonTileDecoder.inspectPagedZoomSource(
                diskCache = imageLoader.diskCache,
                galleryId = galleryId,
                page = page,
                resolvedLocalPath = effectiveLocalPath,
                resolvedArchiveUri = effectiveArchiveUri,
                overrideUrl = effectiveOverrideUrl
            )
        }
    }

    LaunchedEffect(
        stripPlan,
        appStopped,
        resumeNonce,
        latestTransformPaused,
        viewportSize.height,
        windowSize.height,
        sliceVisibilityTopY.size,
        offsetY,
        scale
    ) {
        val plan = stripPlan ?: return@LaunchedEffect
        if (appStopped || latestTransformPaused || plan.sliceTops.isEmpty()) return@LaunchedEffect

        val screenH = max(windowSize.height, viewportSize.height).coerceAtLeast(1200).toFloat()
        val overscan = screenH * TallStripTilingPolicy.VIEWPORT_TILE_OVERSCAN_RATIO
        val visibleIndices = ArrayList<Int>(plan.sliceTops.size)

        if (sliceVisibilityTopY.isEmpty()) {
            val initialCount = min(3, plan.sliceTops.size)
            for (i in 0 until initialCount) visibleIndices.add(i)
        } else {
            val pageRenderW = max(viewportSize.width, 1).toFloat()
            val imgScale = pageRenderW / plan.sourceWidth.toFloat().coerceAtLeast(1f)
            for (idx in plan.sliceTops.indices) {
                val topY = sliceVisibilityTopY[idx]
                if (topY == null) {
                    if (idx < 2) visibleIndices.add(idx)
                    continue
                }
                val sliceDisplayH = plan.sliceHeights[idx] * imgScale * scale
                val bottomY = topY + sliceDisplayH
                if (bottomY >= -overscan && topY <= screenH + overscan) {
                    visibleIndices.add(idx)
                }
            }
            if (visibleIndices.isEmpty()) {
                visibleIndices.add(0)
                if (plan.sliceTops.size > 1) visibleIndices.add(1)
            }
        }

        if (decodedSlices.size > TallStripTilingPolicy.MAX_VIEWPORT_TILES_CACHED) {
            val visibleSet = visibleIndices.toHashSet()
            val evictKeys = decodedSlices.keys.filter { it !in visibleSet }
            for (k in evictKeys) {
                decodedSlices.remove(k)
                if (decodedSlices.size <= TallStripTilingPolicy.MAX_VIEWPORT_TILES_CACHED) break
            }
        }

        val missing = visibleIndices.filter { it !in decodedSlices }
        if (missing.isNotEmpty()) {
            val batch = WebtoonTileDecoder.decodeSliceBatch(
                plan = plan,
                sliceIndices = missing,
                shouldAbort = { appStopped || latestTransformPaused }
            )
            for ((idx, bmp) in batch) {
                decodedSlices[idx] = bmp
            }
        }
    }

    val pagedDeepZoomActive = !webtoonMode && scale >= TallStripTilingPolicy.ZOOM_TILE_ACTIVATION_SCALE
    val pdfZoomActive = isArchivePdf && scale >= TallStripTilingPolicy.PDF_ZOOM_ACTIVATION_SCALE
    val quantScale = (scale * 10f).roundToInt()
    val quantOx = (offsetX / 32f).roundToInt()
    val quantOy = (offsetY / 32f).roundToInt()

    LaunchedEffect(
        pagedDeepZoomActive,
        pdfZoomActive,
        quantScale,
        quantOx,
        quantOy,
        viewportSize,
        pagedZoomSource,
        pdfRef,
        appStopped,
        resumeNonce,
        latestTransformPaused
    ) {
        if (appStopped || latestTransformPaused) return@LaunchedEffect
        if (scale <= 1.25f) {
            pagedZoomTile = null
            pdfZoomBitmap = null
            return@LaunchedEffect
        }
        if (viewportSize.width < 32 || viewportSize.height < 32) return@LaunchedEffect

        if (isArchivePdf) {
            val activePdfRef = pdfRef
            if (!pdfZoomActive || activePdfRef == null) return@LaunchedEffect
            delay(100L)
            val rendered = ArchiveDocumentEngine.renderPdfZoomViewport(
                pdfPath = activePdfRef.filePath.toPath(),
                pageZeroBased = activePdfRef.pageZeroBased,
                viewportWidth = viewportSize.width,
                viewportHeight = viewportSize.height,
                scale = scale,
                offsetX = offsetX,
                offsetY = offsetY,
                fillWidthLayout = webtoonMode,
                cropU0 = cropU0,
                cropV0 = cropV0,
                cropU1 = cropU1,
                cropV1 = cropV1
            )
            if (rendered != null) {
                pdfZoomBitmap = rendered
            }
            return@LaunchedEffect
        }

        if (!pagedDeepZoomActive) return@LaunchedEffect
        delay(120L)

        val source = pagedZoomSource ?: WebtoonTileDecoder.inspectPagedZoomSource(
            diskCache = imageLoader.diskCache,
            galleryId = galleryId,
            page = page,
            resolvedLocalPath = effectiveLocalPath,
            resolvedArchiveUri = effectiveArchiveUri,
            overrideUrl = effectiveOverrideUrl
        )?.also { pagedZoomSource = it } ?: return@LaunchedEffect

        if (source.isArchivePdf) return@LaunchedEffect

        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        val imgW = source.sourceWidth.toFloat().coerceAtLeast(1f)
        val imgH = source.sourceHeight.toFloat().coerceAtLeast(1f)
        val effRatio = effectiveAspectRatio.coerceAtLeast(0.05f)
        val viewRatio = vw / vh.coerceAtLeast(1f)
        val frameW: Float
        val frameH: Float
        val frameLeft: Float
        val frameTop: Float
        if (effRatio >= viewRatio) {
            frameW = vw
            frameH = vw / effRatio
            frameLeft = 0f
            frameTop = (vh - frameH) * 0.5f
        } else {
            frameH = vh
            frameW = vh * effRatio
            frameTop = 0f
            frameLeft = (vw - frameW) * 0.5f
        }
        val fitScale = frameW / (imgW * cropSpanU)

        val uLeft = cropU0 + ((0f - offsetX) / scale - frameLeft) / frameW.coerceAtLeast(1f) * cropSpanU
        val uRight = cropU0 + ((vw - offsetX) / scale - frameLeft) / frameW.coerceAtLeast(1f) * cropSpanU
        val vTop = cropV0 + ((0f - offsetY) / scale - frameTop) / frameH.coerceAtLeast(1f) * cropSpanV
        val vBottom = cropV0 + ((vh - offsetY) / scale - frameTop) / frameH.coerceAtLeast(1f) * cropSpanV

        val contentLeft = uLeft * imgW
        val contentTop = vTop * imgH
        val contentRight = uRight * imgW
        val contentBottom = vBottom * imgH

        val visW = (contentRight - contentLeft).coerceAtLeast(1f)
        val visH = (contentBottom - contentTop).coerceAtLeast(1f)
        val padX = visW * 0.25f
        val padY = visH * 0.25f

        val minCropX = (cropU0 * imgW).toInt().coerceIn(0, max(0, source.sourceWidth - 1))
        val minCropY = (cropV0 * imgH).toInt().coerceIn(0, max(0, source.sourceHeight - 1))
        val maxCropX = (cropU1 * imgW).roundToInt().coerceIn(minCropX + 1, source.sourceWidth)
        val maxCropY = (cropV1 * imgH).roundToInt().coerceIn(minCropY + 1, source.sourceHeight)

        val rLeft = (contentLeft - padX).roundToInt().coerceIn(minCropX, max(minCropX, maxCropX - 1))
        val rTop = (contentTop - padY).roundToInt().coerceIn(minCropY, max(minCropY, maxCropY - 1))
        val rRight = (contentRight + padX).roundToInt().coerceIn(rLeft + 1, maxCropX)
        val rBottom = (contentBottom + padY).roundToInt().coerceIn(rTop + 1, maxCropY)

        val visibleScreenPixelsPerImgPx = fitScale * scale
        val targetSample = when {
            visibleScreenPixelsPerImgPx >= 0.85f -> 1
            visibleScreenPixelsPerImgPx >= 0.42f -> 2
            else -> 4
        }

        val existing = pagedZoomTile
        val stillCovered = existing != null &&
            existing.sampleSize <= targetSample &&
            rLeft >= existing.regionLeft &&
            rTop >= existing.regionTop &&
            rRight <= existing.regionRight &&
            rBottom <= existing.regionBottom
        if (stillCovered) return@LaunchedEffect

        val tile = WebtoonTileDecoder.decodePagedViewportRegion(
            source = source,
            viewportLeft = rLeft,
            viewportTop = rTop,
            viewportRight = rRight,
            viewportBottom = rBottom,
            sampleSize = targetSample
        )
        if (tile != null) {
            pagedZoomTile = tile
        }
    }

    val request = remember(
        galleryId,
        page.index,
        page.imageUrl,
        page.localPath,
        effectiveLocalPath,
        effectiveArchiveUri,
        effectiveOverrideUrl,
        retryNonce
    ) {
        ReaderImageRequestFactory.buildRequest(
            galleryId = galleryId,
            page = page,
            overrideUrl = effectiveOverrideUrl,
            memoryCachePolicy = CachePolicy.ENABLED,
            bypassMemoryCache = retryNonce > 0 && !hasLocalFile,
            resolvedLocalPath = effectiveLocalPath,
            resolvedArchiveUri = effectiveArchiveUri
        )
    }

    val containerModifier = if (inVerticalList) {
        modifier
            .fillMaxWidth()
            .aspectRatio(effectiveAspectRatio)
            .heightIn(min = 240.dp)
            .clipToBounds()
    } else {
        modifier
            .fillMaxSize()
            .clipToBounds()
    }

    val bezelPx = with(density) { 24.dp.toPx() }
    val longPressEdgePx = with(density) { 18.dp.toPx() }
    val doubleTapSlopPx = with(density) { 48.dp.toPx() }
    val quickScaleStepPx = with(density) { 200.dp.toPx() }
    val doubleTapWindowMs = 240L
    val intentionalTapTimeoutMs = 220L
    val postScrollCooldownMs = 120L

    fun triggerTurnAction(action: ReaderTapAction) {
        when (action) {
            ReaderTapAction.PREV -> {
                if (latestUseRtl) latestOnTapRight() else latestOnTapLeft()
            }
            ReaderTapAction.NEXT -> {
                if (latestUseRtl) latestOnTapLeft() else latestOnTapRight()
            }
            ReaderTapAction.MENU -> latestOnTapCenter()
        }
    }

    fun updateTransformFlags(mask: Int) {
        transformFlags = mask
        latestOnTransformActive((mask and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0)
    }

    fun animateZoomTo(targetScale: Float, focalPoint: Offset) {
        activeGestureJob?.cancel()
        activeGestureJob = scope.launch {
            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_ROLLBACK)
            try {
                val startScale = scale
                val startOffset = Offset(offsetX, offsetY)
                val clampedTarget = targetScale.coerceIn(1f, PAGE_MAX_ZOOM)
                val rawTargetOffset = if (clampedTarget <= 1.02f) {
                    Offset.Zero
                } else {
                    ReaderGestureMath.computeFocalOffset(
                        focalPoint = focalPoint,
                        previousOffset = startOffset,
                        previousScale = startScale,
                        nextScale = clampedTarget
                    )
                }
                val endBounds = ReaderGestureMath.computeBounds(
                    viewport = viewportSize,
                    contentAspectRatio = effectiveAspectRatio,
                    fillWidthLayout = webtoonMode,
                    scale = clampedTarget
                ).clamp(rawTargetOffset)

                val progress = Animatable(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                ) {
                    val t = value
                    scale = startScale + (clampedTarget - startScale) * t
                    offsetX = startOffset.x + (endBounds.x - startOffset.x) * t
                    offsetY = startOffset.y + (endBounds.y - startOffset.y) * t
                }
            } finally {
                lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
            }
        }
    }

    fun animatePanBy(deltaX: Float, deltaY: Float): Boolean {
        val bounds = ReaderGestureMath.computeBounds(
            viewport = viewportSize,
            contentAspectRatio = effectiveAspectRatio,
            fillWidthLayout = webtoonMode,
            scale = scale
        )
        val clamped = bounds.clamp(Offset(offsetX + deltaX, offsetY + deltaY))
        if (abs(clamped.x - offsetX) < 2f && abs(clamped.y - offsetY) < 2f) {
            return false
        }
        activeGestureJob?.cancel()
        activeGestureJob = scope.launch {
            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_OFFSET)
            try {
                val startX = offsetX
                val startY = offsetY
                val progress = Animatable(0f)
                progress.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) {
                    val t = value
                    offsetX = startX + (clamped.x - startX) * t
                    offsetY = startY + (clamped.y - startY) * t
                }
            } finally {
                lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
            }
        }
        return true
    }

    Box(
        modifier = containerModifier
            .onGloballyPositioned { coords -> rootCoords = coords }
            .onSizeChanged { newSize ->
                if (newSize != viewportSize) viewportSize = newSize
            }
            .pointerInput(galleryId, page.index) {
                var pendingSingleTapJob: Job? = null
                var lastTapUpTimeMs = 0L
                var lastTapUpPos = Offset.Zero

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val coords = rootCoords
                    val winW = latestWindowSize.width
                    val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                    val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                    if (coords != null && coords.isAttached && winW > 0) {
                        val winPos = coords.localToWindow(down.position)
                        if (winPos.x < bezelPx || winPos.x > winW.toFloat() - bezelPx) {
                            return@awaitEachGesture
                        }
                    }

                    activeGestureJob?.cancel()
                    latestOnUserTouchChanged?.invoke(true)
                    val downTimeMs = PlatformTime.elapsedRealtimeMillis()
                    if ((downTimeMs - lastTransformEndMs) < postScrollCooldownMs && scale <= 1.02f) {
                        lastTapUpTimeMs = 0L
                    }

                    val nearLastTap = (downTimeMs - lastTapUpTimeMs) <= doubleTapWindowMs &&
                        (down.position - lastTapUpPos).getDistance() <= doubleTapSlopPx
                    if (nearLastTap) {
                        pendingSingleTapJob?.cancel()
                        pendingSingleTapJob = null
                    }

                    val downPos = down.position
                    val touchSlop = viewConfiguration.touchSlop
                    val maxExcursionLimit = touchSlop * 0.45f
                    val maxCumulativeLimit = touchSlop * 0.55f
                    var hadMultiTouch = false
                    var movedBeyondSlop = false
                    var maxExcursion = 0f
                    var cumulativePath = 0f
                    var lastSamplePos = downPos
                    var isQuickScaling = false
                    var pannedWhileZoomed = false
                    var longPressTriggered = false
                    var releasedToParent = false
                    var lastQuickScaleY = downPos.y
                    val quickScaleAnchor = if (nearLastTap) lastTapUpPos else downPos
                    val velocityTracker = VelocityTracker()
                    val inLongPressEdge = downPos.x < longPressEdgePx || downPos.x > vw - longPressEdgePx

                    val longPressJob = if (!nearLastTap && !inLongPressEdge) {
                        scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            if (!hadMultiTouch && !movedBeyondSlop && !isQuickScaling) {
                                longPressTriggered = true
                                val ready = stripPlan != null || imageState is AsyncImagePainter.State.Success
                                val failed = stripPlan == null && imageState is AsyncImagePainter.State.Error
                                latestOnLongPress(ready, failed)
                            }
                        }
                    } else {
                        null
                    }

                    var lastPointerUpPos = downPos
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val changes = event.changes
                            val pressedCount = changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                hadMultiTouch = true
                                longPressJob?.cancel()
                            }

                            var primaryChange: PointerInputChange? = null
                            for (c in changes) {
                                if (c.id == down.id) {
                                    primaryChange = c
                                    break
                                }
                            }
                            if (primaryChange != null) {
                                lastPointerUpPos = primaryChange.position
                                val stepDelta = (primaryChange.position - lastSamplePos).getDistance()
                                if (stepDelta.isFinite()) cumulativePath += stepDelta
                                lastSamplePos = primaryChange.position
                                val exc = (primaryChange.position - downPos).getDistance()
                                if (exc.isFinite() && exc > maxExcursion) maxExcursion = exc
                                if (exc > touchSlop) {
                                    movedBeyondSlop = true
                                    longPressJob?.cancel()
                                }
                            }

                            if (pressedCount >= 2 && !externalZoomManaged) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (
                                    zoomChange.isFinite() &&
                                    centroid.isSpecified &&
                                    centroid.x.isFinite() &&
                                    centroid.y.isFinite() &&
                                    panChange.x.isFinite() &&
                                    panChange.y.isFinite() &&
                                    (zoomChange != 1f || panChange != Offset.Zero)
                                ) {
                                    updateTransformFlags(
                                        ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                                    )
                                    val prevScale = scale
                                    val nextScale = (prevScale * zoomChange).coerceIn(1f, PAGE_MAX_ZOOM)
                                    val focalOffset = ReaderGestureMath.computeFocalOffset(
                                        focalPoint = centroid,
                                        previousOffset = Offset(offsetX, offsetY),
                                        previousScale = prevScale,
                                        nextScale = nextScale,
                                        panDelta = panChange
                                    )
                                    if (nextScale <= 1.02f) {
                                        scale = nextScale
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        val clamped = ReaderGestureMath.computeBounds(
                                            viewport = viewportSize,
                                            contentAspectRatio = effectiveAspectRatio,
                                            fillWidthLayout = webtoonMode,
                                            scale = nextScale
                                        ).clamp(focalOffset)
                                        scale = nextScale
                                        offsetX = clamped.x
                                        offsetY = clamped.y
                                    }
                                    changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } else if (pressedCount == 1) {
                                val active = primaryChange ?: changes.firstOrNull { it.pressed }
                                if (active != null) {
                                    if (!externalZoomManaged && nearLastTap && !hadMultiTouch && movedBeyondSlop && !latestInVerticalList) {
                                        isQuickScaling = true
                                    }

                                    if (!externalZoomManaged && isQuickScaling) {
                                        val dy = active.position.y - lastQuickScaleY
                                        lastQuickScaleY = active.position.y
                                        if (abs(dy) > 0.5f) {
                                            updateTransformFlags(
                                                ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                                            )
                                            val factor = (1f + dy / quickScaleStepPx).coerceIn(0.6f, 1.8f)
                                            val prevScale = scale
                                            val nextScale = (prevScale * factor).coerceIn(1f, PAGE_MAX_ZOOM)
                                            val focalOffset = ReaderGestureMath.computeFocalOffset(
                                                focalPoint = quickScaleAnchor,
                                                previousOffset = Offset(offsetX, offsetY),
                                                previousScale = prevScale,
                                                nextScale = nextScale
                                            )
                                            if (nextScale <= 1.02f) {
                                                scale = nextScale
                                                offsetX = 0f
                                                offsetY = 0f
                                            } else {
                                                val clamped = ReaderGestureMath.computeBounds(
                                                    viewport = viewportSize,
                                                    contentAspectRatio = effectiveAspectRatio,
                                                    fillWidthLayout = webtoonMode,
                                                    scale = nextScale
                                                ).clamp(focalOffset)
                                                scale = nextScale
                                                offsetX = clamped.x
                                                offsetY = clamped.y
                                            }
                                            active.consume()
                                        }
                                    } else if (!externalZoomManaged && scale > 1.02f && !releasedToParent && active.positionChanged()) {
                                        val pan = active.position - active.previousPosition
                                        if (pan != Offset.Zero) {
                                            val bounds = ReaderGestureMath.computeBounds(
                                                viewport = viewportSize,
                                                contentAspectRatio = effectiveAspectRatio,
                                                fillWidthLayout = webtoonMode,
                                                scale = scale
                                            )
                                            val edgeX = bounds.edgeX(offsetX)
                                            val edgeY = bounds.edgeY(offsetY)
                                            val release = ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                                                dx = pan.x,
                                                dy = pan.y,
                                                edgeX = edgeX,
                                                edgeY = edgeY,
                                                parentScrollsVertically = latestInVerticalList
                                            )
                                            if (release) {
                                                releasedToParent = true
                                            } else {
                                                updateTransformFlags(
                                                    ReaderGestureMath.TRANSFORM_FLAG_OFFSET or ReaderGestureMath.TRANSFORM_FLAG_DRAG
                                                )
                                                val clamped = bounds.clamp(Offset(offsetX + pan.x, offsetY + pan.y))
                                                offsetX = clamped.x
                                                offsetY = clamped.y
                                                velocityTracker.addPosition(active.uptimeMillis, active.position)
                                                pannedWhileZoomed = true
                                                active.consume()
                                            }
                                        }
                                    } else {
                                        lastQuickScaleY = active.position.y
                                    }
                                }
                            }

                            if (!changes.any { it.pressed }) {
                                break
                            }
                        }
                    } finally {
                        longPressJob?.cancel()
                        latestOnUserTouchChanged?.invoke(false)
                        if ((transformFlags and ReaderGestureMath.TRANSFORM_FLAG_FLING) == 0) {
                            lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
                        }
                    }

                    if (scale <= 1.02f) {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                    }

                    val upTimeMs = PlatformTime.elapsedRealtimeMillis()
                    if (longPressTriggered || isQuickScaling || hadMultiTouch || releasedToParent) {
                        lastTapUpTimeMs = 0L
                        return@awaitEachGesture
                    }

                    if (!externalZoomManaged && pannedWhileZoomed && scale > 1.02f) {
                        val vel = velocityTracker.calculateVelocity()
                        val speed = hypot(vel.x, vel.y)
                        if (speed.isFinite() && speed > 180f) {
                            val dirX = vel.x / speed
                            val dirY = vel.y / speed
                            activeGestureJob = scope.launch {
                                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_FLING)
                                try {
                                    var prevDist = 0f
                                    AnimationState(initialValue = 0f, initialVelocity = speed)
                                        .animateDecay(flingDecay) {
                                            val deltaDist = value - prevDist
                                            prevDist = value
                                            val curScale = scale
                                            if (curScale <= 1.02f) {
                                                cancelAnimation()
                                                return@animateDecay
                                            }
                                            val next = ReaderGestureMath.computeBounds(
                                                viewport = viewportSize,
                                                contentAspectRatio = effectiveAspectRatio,
                                                fillWidthLayout = webtoonMode,
                                                scale = curScale
                                            ).clamp(Offset(offsetX + dirX * deltaDist, offsetY + dirY * deltaDist))
                                            val dx = abs(next.x - offsetX)
                                            val dy = abs(next.y - offsetY)
                                            offsetX = next.x
                                            offsetY = next.y
                                            if (dx < 0.05f && dy < 0.05f && abs(deltaDist) > 0.5f) {
                                                cancelAnimation()
                                            }
                                        }
                                } finally {
                                    lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                                    updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
                                }
                            }
                        }
                        lastTapUpTimeMs = 0L
                        return@awaitEachGesture
                    }

                    val isIntentionalTap = !movedBeyondSlop &&
                        maxExcursion < maxExcursionLimit &&
                        cumulativePath < maxCumulativeLimit &&
                        (upTimeMs - downTimeMs) < intentionalTapTimeoutMs

                    if (isIntentionalTap) {
                        if (!externalZoomManaged && nearLastTap) {
                            lastTapUpTimeMs = 0L
                            if (scale > 1.25f) {
                                animateZoomTo(1f, Offset.Zero)
                            } else {
                                val doubleTapTarget = ReaderGestureMath.computeDoubleTapFillScale(
                                    viewport = viewportSize,
                                    contentAspectRatio = effectiveAspectRatio,
                                    fillWidthLayout = webtoonMode,
                                    minScale = 2.4f,
                                    maxScale = 3.6f
                                )
                                animateZoomTo(doubleTapTarget, lastPointerUpPos)
                            }
                        } else {
                            lastTapUpTimeMs = upTimeMs
                            lastTapUpPos = lastPointerUpPos
                            val relX = (lastPointerUpPos.x / vw).coerceIn(0f, 1f)
                            val relY = (lastPointerUpPos.y / vh).coerceIn(0f, 1f)
                            val action = ReaderTapZonePolicy.resolveAction(
                                relX = relX,
                                relY = relY,
                                layout = latestTapLayout,
                                useRtl = latestUseRtl,
                                invertMode = latestTapInvert,
                                readingMode = latestReadingMode
                            )
                            val curScale = scale
                            if (curScale <= 1.02f && !latestInVerticalList && action != ReaderTapAction.MENU) {
                                triggerTurnAction(action)
                            } else {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = scope.launch {
                                    delay(doubleTapWindowMs)
                                    if (scale > 1.02f && latestNavigateToPan && action != ReaderTapAction.MENU) {
                                        val stepX = vw * 0.65f
                                        val dirSign = if (action == ReaderTapAction.NEXT) {
                                            if (latestUseRtl) 1f else -1f
                                        } else {
                                            if (latestUseRtl) -1f else 1f
                                        }
                                        val panned = animatePanBy(dirSign * stepX, 0f)
                                        if (!panned) {
                                            if (!latestInVerticalList) {
                                                triggerTurnAction(action)
                                            } else {
                                                latestOnTapCenter()
                                            }
                                        }
                                    } else if (!latestInVerticalList && scale <= 1.02f && action != ReaderTapAction.MENU) {
                                        triggerTurnAction(action)
                                    } else {
                                        latestOnTapCenter()
                                    }
                                }
                            }
                        }
                    } else {
                        lastTapUpTimeMs = 0L
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val hasSubCrop = cropSpanU < 0.995f || cropSpanV < 0.995f
        val activePlan = stripPlan
        if (activePlan != null && activePlan.sliceTops.isNotEmpty()) {
            val baseRatio = effectiveAspectRatio
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(baseRatio)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
                    .subRegionCropFrame(
                        u0 = cropU0,
                        v0 = 0f,
                        u1 = cropU1,
                        v1 = 1f,
                        fillWidthLayout = true,
                        effectiveAspectRatio = baseRatio
                    )
            ) {
                for (idx in activePlan.sliceTops.indices) {
                    val sliceW = activePlan.sourceWidth.toFloat().coerceAtLeast(1f)
                    val sliceH = activePlan.sliceHeights[idx].toFloat().coerceAtLeast(1f)
                    val sliceRatio = (sliceW / sliceH).coerceIn(0.05f, 12.0f)
                    val tileBitmap = decodedSlices[idx]
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(sliceRatio)
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) {
                                    sliceVisibilityTopY[idx] = coords.localToWindow(Offset.Zero).y
                                }
                            }
                    ) {
                        if (tileBitmap != null) {
                            Image(
                                bitmap = tileBitmap,
                                contentDescription = "Page ${page.index + 1} slice ${idx + 1}",
                                colorFilter = pageColorFilter,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        } else {
            val showBase = !knownTall || planInspectionDone
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            ) {
                if (showBase) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .subRegionCropFrame(
                                u0 = cropU0,
                                v0 = cropV0,
                                u1 = cropU1,
                                v1 = cropV1,
                                fillWidthLayout = webtoonMode,
                                effectiveAspectRatio = effectiveAspectRatio
                            )
                    ) {
                        AsyncImage(
                            model = request,
                            imageLoader = imageLoader,
                            contentDescription = "Page ${page.index + 1}",
                            colorFilter = pageColorFilter,
                            contentScale = if (webtoonMode || hasSubCrop) ContentScale.FillBounds else ContentScale.Fit,
                            onState = { state ->
                                imageState = state
                                if (state is AsyncImagePainter.State.Success) {
                                    onImageLoaded()
                                    if (inVerticalList) {
                                        val intrinsic = state.painter.intrinsicSize
                                        if (intrinsic.width > 0f && intrinsic.height > 0f && page.width <= 0) {
                                            val measured = TallStripTilingPolicy.clampPageAspectRatio(
                                                width = intrinsic.width.roundToInt(),
                                                height = intrinsic.height.roundToInt(),
                                                webtoonMode = webtoonMode
                                            )
                                            if (abs(measured - resolvedRatio) > 0.03f) {
                                                resolvedRatio = measured
                                            }
                                        }
                                    }
                                } else if (state is AsyncImagePainter.State.Error) {
                                    onImageFailed()
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                val activeZoomTile = pagedZoomTile
                val activeZoomSource = pagedZoomSource
                if (
                    pagedDeepZoomActive &&
                    !isArchivePdf &&
                    activeZoomTile != null &&
                    activeZoomSource != null &&
                    viewportSize.width > 0 &&
                    viewportSize.height > 0
                ) {
                    val vw = viewportSize.width.toFloat()
                    val vh = viewportSize.height.toFloat()
                    val imgW = activeZoomSource.sourceWidth.toFloat().coerceAtLeast(1f)
                    val imgH = activeZoomSource.sourceHeight.toFloat().coerceAtLeast(1f)
                    val effRatio = effectiveAspectRatio.coerceAtLeast(0.05f)
                    val viewRatio = vw / vh.coerceAtLeast(1f)
                    val frameW: Float
                    val frameH: Float
                    val frameLeft: Float
                    val frameTop: Float
                    if (effRatio >= viewRatio) {
                        frameW = vw
                        frameH = vw / effRatio
                        frameLeft = 0f
                        frameTop = (vh - frameH) * 0.5f
                    } else {
                        frameH = vh
                        frameW = vh * effRatio
                        frameTop = 0f
                        frameLeft = (vw - frameW) * 0.5f
                    }

                    val drawLeft = frameLeft + ((activeZoomTile.regionLeft / imgW - cropU0) / cropSpanU) * frameW
                    val drawTop = frameTop + ((activeZoomTile.regionTop / imgH - cropV0) / cropSpanV) * frameH
                    val drawW = ((activeZoomTile.regionRight - activeZoomTile.regionLeft) / (imgW * cropSpanU)) * frameW
                    val drawH = ((activeZoomTile.regionBottom - activeZoomTile.regionTop) / (imgH * cropSpanV)) * frameH

                    Image(
                        bitmap = activeZoomTile.bitmap,
                        contentDescription = null,
                        colorFilter = pageColorFilter,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset { IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()) }
                            .size(
                                width = with(density) { drawW.toDp() },
                                height = with(density) { drawH.toDp() }
                            )
                    )
                }
            }
        }

        val activePdfZoom = pdfZoomBitmap
        if (isArchivePdf && pdfZoomActive && activePdfZoom != null) {
            Image(
                bitmap = activePdfZoom,
                contentDescription = null,
                colorFilter = pageColorFilter,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
        }

        val anyDecoded = activePlan != null && decodedSlices.isNotEmpty()
        if (!anyDecoded && activePlan == null && (imageState is AsyncImagePainter.State.Loading || imageState is AsyncImagePainter.State.Empty)) {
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
                pageNumber = page.index + 1,
                onRetry = { retryNonce += 1 }
            )
        }
    }
}

@Composable
fun WebtoonZoomContainer(
    modifier: Modifier = Modifier,
    onZoomStateChanged: (Boolean) -> Unit = {},
    onUserTouchChanged: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    val bezelPx = with(density) { 24.dp.toPx() }
    val doubleTapSlopPx = with(density) { 48.dp.toPx() }
    val doubleTapWindowMs = 240L
    val latestOnZoomChanged by rememberUpdatedState(onZoomStateChanged)
    val latestOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val latestWindowSize by rememberUpdatedState(windowSize)

    LaunchedEffect(scale) {
        latestOnZoomChanged(scale > 1.02f)
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onGloballyPositioned { rootCoords = it }
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                var lastUpTimeMs = 0L
                var lastUpPos = Offset.Zero

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val coords = rootCoords
                    val winW = latestWindowSize.width
                    if (coords != null && coords.isAttached && winW > 0) {
                        val winX = coords.localToWindow(down.position).x
                        if (winX < bezelPx || winX > winW.toFloat() - bezelPx) {
                            return@awaitEachGesture
                        }
                    }

                    val now = PlatformTime.elapsedRealtimeMillis()
                    val nearLastTap = (now - lastUpTimeMs) <= doubleTapWindowMs &&
                        (down.position - lastUpPos).getDistance() <= doubleTapSlopPx
                    val touchSlop = viewConfiguration.touchSlop
                    var movedBeyondSlop = false
                    var hadMultiTouch = false
                    var lastPos = down.position
                    latestOnUserTouchChanged?.invoke(true)

                    try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes
                        val pressedCount = changes.count { it.pressed }
                        if (pressedCount >= 2 && changes.none { it.isConsumed }) {
                            hadMultiTouch = true
                            animJob?.cancel()
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            if (
                                zoomChange.isFinite() &&
                                centroid.isSpecified &&
                                centroid.x.isFinite() &&
                                centroid.y.isFinite() &&
                                panChange.x.isFinite() &&
                                panChange.y.isFinite() &&
                                (zoomChange != 1f || panChange != Offset.Zero)
                            ) {
                                val prevScale = scale
                                val nextScale = (prevScale * zoomChange).coerceIn(1f, WEBTOON_MAX_ZOOM)
                                val focalOffset = ReaderGestureMath.computeFocalOffset(
                                    focalPoint = centroid,
                                    previousOffset = Offset(offsetX, offsetY),
                                    previousScale = prevScale,
                                    nextScale = nextScale,
                                    panDelta = panChange
                                )
                                if (nextScale <= 1.02f) {
                                    scale = nextScale
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val ratio = viewportSize.width.toFloat().coerceAtLeast(1f) /
                                        viewportSize.height.toFloat().coerceAtLeast(1f)
                                    val clamped = ReaderGestureMath.computeBounds(
                                        viewport = viewportSize,
                                        contentAspectRatio = ratio,
                                        fillWidthLayout = true,
                                        scale = nextScale
                                    ).clamp(focalOffset)
                                    scale = nextScale
                                    offsetX = clamped.x
                                    offsetY = clamped.y
                                }
                                changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else if (pressedCount == 1) {
                            val active = changes.firstOrNull { it.pressed }
                            if (active != null) {
                                lastPos = active.position
                                if ((active.position - down.position).getDistance() > touchSlop) {
                                    movedBeyondSlop = true
                                }
                                if (scale > 1.02f && active.positionChanged() && !active.isConsumed) {
                                    val pan = active.position - active.previousPosition
                                    if (abs(pan.x) > 0.5f) {
                                        val ratio = viewportSize.width.toFloat().coerceAtLeast(1f) /
                                            viewportSize.height.toFloat().coerceAtLeast(1f)
                                        val clamped = ReaderGestureMath.computeBounds(
                                            viewport = viewportSize,
                                            contentAspectRatio = ratio,
                                            fillWidthLayout = true,
                                            scale = scale
                                        ).clamp(Offset(offsetX + pan.x, offsetY))
                                        offsetX = clamped.x
                                        if (abs(pan.x) > abs(pan.y)) {
                                            active.consume()
                                        }
                                    }
                                }
                            }
                        }
                        if (!changes.any { it.pressed }) break
                    }
                    } finally {
                        latestOnUserTouchChanged?.invoke(false)
                    }

                    if (scale <= 1.02f) {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                    }

                    if (!movedBeyondSlop && !hadMultiTouch) {
                        if (nearLastTap) {
                            lastUpTimeMs = 0L
                            animJob?.cancel()
                            animJob = scope.launch {
                                val startScale = scale
                                val startOx = offsetX
                                val startOy = offsetY
                                val targetScale = if (startScale > 1.25f) 1f else 2.0f
                                val ratio = viewportSize.width.toFloat().coerceAtLeast(1f) /
                                    viewportSize.height.toFloat().coerceAtLeast(1f)
                                val clamped = if (targetScale <= 1.02f) {
                                    Offset.Zero
                                } else {
                                    val rawFocal = ReaderGestureMath.computeFocalOffset(
                                        focalPoint = lastPos,
                                        previousOffset = Offset(startOx, startOy),
                                        previousScale = startScale,
                                        nextScale = targetScale
                                    )
                                    ReaderGestureMath.computeBounds(
                                        viewport = viewportSize,
                                        contentAspectRatio = ratio,
                                        fillWidthLayout = true,
                                        scale = targetScale
                                    ).clamp(rawFocal)
                                }
                                val progress = Animatable(0f)
                                progress.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) {
                                    val t = value
                                    scale = startScale + (targetScale - startScale) * t
                                    offsetX = startOx + (clamped.x - startOx) * t
                                    offsetY = startOy + (clamped.y - startOy) * t
                                }
                            }
                        } else {
                            lastUpTimeMs = PlatformTime.elapsedRealtimeMillis()
                            lastUpPos = lastPos
                        }
                    } else {
                        lastUpTimeMs = 0L
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                },
            content = content
        )
    }
}

@Composable
fun PageLoadFailureRetryCard(
    pageNumber: Int,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    Surface(
        modifier = modifier
            .padding(24.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!down.isConsumed) down.consume()
                }
            },
        shape = RoundedCornerShape(14.dp),
        color = fluent.surfaceElevated.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, fluent.borderStrong)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Page $pageNumber failed to load",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Check your connection or Cloudflare session, then retry.",
                style = MaterialTheme.typography.bodySmall,
                color = fluent.textSecondary,
                textAlign = TextAlign.Center
            )
            OutlinedButton(
                onClick = onRetry,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Retry")
            }
        }
    }
}

@Composable
fun DoublePairMangaSpread(
    galleryId: Int,
    leftPage: Page,
    rightPage: Page,
    imageLoader: ImageLoader,
    dataUsageType: DataUsageType,
    localLibraryIndex: LocalLibraryIndex,
    overrideUrls: Map<Int, String> = emptyMap(),
    autoCropBorders: Boolean = false,
    cropRepository: ReaderCropRepository? = null,
    cropMetricsByPage: Map<Int, PageCropMetrics> = emptyMap(),
    onRawCropAnalyzed: ((Int, PageCropMetrics) -> Unit)? = null,
    useRtl: Boolean = false,
    readingMode: ReadingMode = ReadingMode.PAGED,
    tapZoneLayout: ReaderTapZoneLayout = ReaderTapZoneLayout.L_SHAPED,
    tapInvertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
    edgeTapZonesEnabled: Boolean = true,
    navigateToPan: Boolean = true,
    onTapLeftEdge: () -> Unit = {},
    onTapRightEdge: () -> Unit = {},
    onTapCenter: () -> Unit,
    onLongPressPage: (pageIndex: Int, imageReady: Boolean, imageFailed: Boolean) -> Unit = { _, _, _ -> },
    onTransformActiveChanged: (Boolean) -> Unit = {},
    onUserTouchChanged: ((Boolean) -> Unit)? = null,
    onPageLoadStateChanged: ((pageIndex: Int, isReady: Boolean, isFailed: Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val basePageColorFilter = LocalPageColorFilter.current
    val adaptiveScanRescue = LocalAdaptiveScanRescueEnabled.current
    val displayAdjustmentParams = LocalDisplayAdjustmentParams.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    val flingDecay = rememberSplineBasedDecay<Float>()
    val fs = PlatformFs.fileSystem

    val leftSource = remember(galleryId, leftPage.index, leftPage.imageUrl, dataUsageType, localLibraryIndex, overrideUrls[leftPage.index]) {
        val ov = overrideUrls[leftPage.index]
        if (ov != null) {
            ResolvedReaderPageSource(localPath = null, remoteUrl = ov, diskCacheKey = ov)
        } else {
            ReaderPageSourceResolver.resolve(galleryId, leftPage, dataUsageType, localLibraryIndex)
        }
    }
    val rightSource = remember(galleryId, rightPage.index, rightPage.imageUrl, dataUsageType, localLibraryIndex, overrideUrls[rightPage.index]) {
        val ov = overrideUrls[rightPage.index]
        if (ov != null) {
            ResolvedReaderPageSource(localPath = null, remoteUrl = ov, diskCacheKey = ov)
        } else {
            ReaderPageSourceResolver.resolve(galleryId, rightPage, dataUsageType, localLibraryIndex)
        }
    }

    var retryNonce by remember(galleryId, leftPage.index, rightPage.index) { mutableIntStateOf(0) }
    var leftState by remember(galleryId, leftPage.index, retryNonce) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    var rightState by remember(galleryId, rightPage.index, retryNonce) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    var leftAspect by remember(galleryId, leftPage.index) {
        mutableFloatStateOf(
            if (leftPage.width > 0 && leftPage.height > 0) {
                TallStripTilingPolicy.clampPageAspectRatio(leftPage.width, leftPage.height, webtoonMode = false)
            } else 0.707f
        )
    }
    var rightAspect by remember(galleryId, rightPage.index) {
        mutableFloatStateOf(
            if (rightPage.width > 0 && rightPage.height > 0) {
                TallStripTilingPolicy.clampPageAspectRatio(rightPage.width, rightPage.height, webtoonMode = false)
            } else 0.707f
        )
    }

    val leftArchiveUri = leftSource.remoteUrl?.takeIf { ArchivePageUri.isArchiveUri(it) }
        ?: leftPage.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
    val rightArchiveUri = rightSource.remoteUrl?.takeIf { ArchivePageUri.isArchiveUri(it) }
        ?: rightPage.localPath?.takeIf { ArchivePageUri.isArchiveUri(it) }
    val leftLocalFile = leftSource.localPath?.takeIf { runCatching { fs.metadataOrNull(it)?.isRegularFile == true }.getOrDefault(false) }
    val rightLocalFile = rightSource.localPath?.takeIf { runCatching { fs.metadataOrNull(it)?.isRegularFile == true }.getOrDefault(false) }

    val leftCacheKey = leftArchiveUri ?: ReaderImageRequestFactory.cacheKeyFor(
        galleryId = galleryId,
        page = leftPage,
        overrideUrl = leftSource.remoteUrl,
        resolvedLocalPath = leftLocalFile
    )
    val rightCacheKey = rightArchiveUri ?: ReaderImageRequestFactory.cacheKeyFor(
        galleryId = galleryId,
        page = rightPage,
        overrideUrl = rightSource.remoteUrl,
        resolvedLocalPath = rightLocalFile
    )

    var leftCropLocal by remember(galleryId, leftPage.index, leftCacheKey, retryNonce) {
        mutableStateOf(cropRepository?.peekCachedRaw(leftLocalFile?.toString() ?: leftCacheKey))
    }
    var rightCropLocal by remember(galleryId, rightPage.index, rightCacheKey, retryNonce) {
        mutableStateOf(cropRepository?.peekCachedRaw(rightLocalFile?.toString() ?: rightCacheKey))
    }

    val needCrop = cropRepository != null && (autoCropBorders || adaptiveScanRescue || onRawCropAnalyzed != null)
    val leftReadyCrop = leftLocalFile != null || leftArchiveUri != null || leftState is AsyncImagePainter.State.Success
    val rightReadyCrop = rightLocalFile != null || rightArchiveUri != null || rightState is AsyncImagePainter.State.Success

    LaunchedEffect(needCrop, galleryId, leftPage.index, leftLocalFile, leftArchiveUri, leftReadyCrop) {
        if (!needCrop || !leftReadyCrop) return@LaunchedEffect
        val repo = cropRepository ?: return@LaunchedEffect
        val m = repo.analyzePageSource(
            localFile = leftLocalFile,
            diskCacheKey = leftArchiveUri ?: ReaderImageRequestFactory.resolveDiskCacheKey(
                page = leftPage,
                overrideUrl = leftSource.remoteUrl,
                resolvedLocalPath = leftLocalFile
            )
        )
        leftCropLocal = m
        onRawCropAnalyzed?.invoke(leftPage.index, m)
    }

    LaunchedEffect(needCrop, galleryId, rightPage.index, rightLocalFile, rightArchiveUri, rightReadyCrop) {
        if (!needCrop || !rightReadyCrop) return@LaunchedEffect
        val repo = cropRepository ?: return@LaunchedEffect
        val m = repo.analyzePageSource(
            localFile = rightLocalFile,
            diskCacheKey = rightArchiveUri ?: ReaderImageRequestFactory.resolveDiskCacheKey(
                page = rightPage,
                overrideUrl = rightSource.remoteUrl,
                resolvedLocalPath = rightLocalFile
            )
        )
        rightCropLocal = m
        onRawCropAnalyzed?.invoke(rightPage.index, m)
    }

    LaunchedEffect(leftState) {
        onPageLoadStateChanged?.invoke(
            leftPage.index,
            leftState is AsyncImagePainter.State.Success,
            leftState is AsyncImagePainter.State.Error
        )
    }
    LaunchedEffect(rightState) {
        onPageLoadStateChanged?.invoke(
            rightPage.index,
            rightState is AsyncImagePainter.State.Success,
            rightState is AsyncImagePainter.State.Error
        )
    }

    val leftActiveCrop = cropMetricsByPage[leftPage.index] ?: leftCropLocal
    val rightActiveCrop = cropMetricsByPage[rightPage.index] ?: rightCropLocal

    val leftColorFilter = remember(basePageColorFilter, adaptiveScanRescue, leftActiveCrop, displayAdjustmentParams) {
        if (adaptiveScanRescue && leftActiveCrop != null) {
            ReaderVisualPolicy.buildCombinedAdaptiveDisplayFilter(
                leftActiveCrop.blackPoint,
                leftActiveCrop.whitePoint,
                displayAdjustmentParams
            )
        } else {
            basePageColorFilter
        }
    }
    val rightColorFilter = remember(basePageColorFilter, adaptiveScanRescue, rightActiveCrop, displayAdjustmentParams) {
        if (adaptiveScanRescue && rightActiveCrop != null) {
            ReaderVisualPolicy.buildCombinedAdaptiveDisplayFilter(
                rightActiveCrop.blackPoint,
                rightActiveCrop.whitePoint,
                displayAdjustmentParams
            )
        } else {
            basePageColorFilter
        }
    }

    val lU0 = if (autoCropBorders && leftActiveCrop?.isCropped == true) leftActiveCrop.leftFrac else 0f
    val lV0 = if (autoCropBorders && leftActiveCrop?.isCropped == true) leftActiveCrop.topFrac else 0f
    val lU1 = if (autoCropBorders && leftActiveCrop?.isCropped == true) leftActiveCrop.rightFrac else 1f
    val lV1 = if (autoCropBorders && leftActiveCrop?.isCropped == true) leftActiveCrop.bottomFrac else 1f

    val rU0 = if (autoCropBorders && rightActiveCrop?.isCropped == true) rightActiveCrop.leftFrac else 0f
    val rV0 = if (autoCropBorders && rightActiveCrop?.isCropped == true) rightActiveCrop.topFrac else 0f
    val rU1 = if (autoCropBorders && rightActiveCrop?.isCropped == true) rightActiveCrop.rightFrac else 1f
    val rV1 = if (autoCropBorders && rightActiveCrop?.isCropped == true) rightActiveCrop.bottomFrac else 1f

    val lEffAspect = (leftAspect * ((lU1 - lU0) / (lV1 - lV0)).coerceIn(0.25f, 4f)).coerceIn(0.2f, 4.0f)
    val rEffAspect = (rightAspect * ((rU1 - rU0) / (rV1 - rV0)).coerceIn(0.25f, 4f)).coerceIn(0.2f, 4.0f)
    val spreadRatio = (lEffAspect + rEffAspect).coerceIn(0.4f, 6.0f)

    val leftRequest = remember(galleryId, leftPage.index, leftSource, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            galleryId = galleryId,
            page = leftPage,
            overrideUrl = leftSource.remoteUrl?.takeIf { !ArchivePageUri.isArchiveUri(it) },
            memoryCachePolicy = CachePolicy.ENABLED,
            bypassMemoryCache = retryNonce > 0 && leftLocalFile == null,
            resolvedLocalPath = leftSource.localPath,
            resolvedArchiveUri = leftArchiveUri
        )
    }
    val rightRequest = remember(galleryId, rightPage.index, rightSource, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            galleryId = galleryId,
            page = rightPage,
            overrideUrl = rightSource.remoteUrl?.takeIf { !ArchivePageUri.isArchiveUri(it) },
            memoryCachePolicy = CachePolicy.ENABLED,
            bypassMemoryCache = retryNonce > 0 && rightLocalFile == null,
            resolvedLocalPath = rightSource.localPath,
            resolvedArchiveUri = rightArchiveUri
        )
    }

    var scale by remember(galleryId, leftPage.index, rightPage.index) { mutableFloatStateOf(1f) }
    var offsetX by remember(galleryId, leftPage.index, rightPage.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, leftPage.index, rightPage.index) { mutableFloatStateOf(0f) }
    var transformFlags by remember(galleryId, leftPage.index, rightPage.index) { mutableIntStateOf(ReaderGestureMath.TRANSFORM_FLAG_NONE) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var activeGestureJob by remember(galleryId, leftPage.index, rightPage.index) { mutableStateOf<Job?>(null) }
    var lastTransformEndMs by remember(galleryId, leftPage.index, rightPage.index) { mutableStateOf(0L) }

    val bezelPx = with(density) { 24.dp.toPx() }
    val longPressEdgePx = with(density) { 18.dp.toPx() }
    val doubleTapSlopPx = with(density) { 48.dp.toPx() }
    val quickScaleStepPx = with(density) { 200.dp.toPx() }
    val doubleTapWindowMs = 240L
    val intentionalTapTimeoutMs = 220L
    val postScrollCooldownMs = 120L

    val latestTapLayout by rememberUpdatedState(if (!edgeTapZonesEnabled) ReaderTapZoneLayout.DISABLED else tapZoneLayout)
    val latestTapInvert by rememberUpdatedState(tapInvertMode)
    val latestUseRtl by rememberUpdatedState(useRtl)
    val latestReadingMode by rememberUpdatedState(readingMode)
    val latestNavigateToPan by rememberUpdatedState(navigateToPan)
    val latestOnTapLeft by rememberUpdatedState(onTapLeftEdge)
    val latestOnTapRight by rememberUpdatedState(onTapRightEdge)
    val latestOnTapCenter by rememberUpdatedState(onTapCenter)
    val latestOnLongPress by rememberUpdatedState(onLongPressPage)
    val latestOnTransformActive by rememberUpdatedState(onTransformActiveChanged)
    val latestOnUserTouchChanged by rememberUpdatedState(onUserTouchChanged)
    val latestWindowSize by rememberUpdatedState(windowSize)

    DisposableEffect(galleryId, leftPage.index, rightPage.index) {
        onDispose {
            activeGestureJob?.cancel()
            latestOnTransformActive(false)
        }
    }

    fun updateTransformFlags(mask: Int) {
        transformFlags = mask
        latestOnTransformActive((mask and ReaderGestureMath.TRANSFORM_MASK_PAUSE_TILES) != 0)
    }

    fun triggerTurnAction(action: ReaderTapAction) {
        when (action) {
            ReaderTapAction.PREV -> if (latestUseRtl) latestOnTapRight() else latestOnTapLeft()
            ReaderTapAction.NEXT -> if (latestUseRtl) latestOnTapLeft() else latestOnTapRight()
            ReaderTapAction.MENU -> latestOnTapCenter()
        }
    }

    fun animateZoomTo(targetScale: Float, focalPoint: Offset) {
        activeGestureJob?.cancel()
        activeGestureJob = scope.launch {
            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_ROLLBACK)
            try {
                val startScale = scale
                val startOffset = Offset(offsetX, offsetY)
                val clampedTarget = targetScale.coerceIn(1f, PAGE_MAX_ZOOM)
                val rawTargetOffset = if (clampedTarget <= 1.02f) {
                    Offset.Zero
                } else {
                    ReaderGestureMath.computeFocalOffset(focalPoint, startOffset, startScale, clampedTarget)
                }
                val endBounds = ReaderGestureMath.computeBounds(
                    viewport = viewportSize,
                    contentAspectRatio = spreadRatio,
                    fillWidthLayout = false,
                    scale = clampedTarget
                ).clamp(rawTargetOffset)
                val progress = Animatable(0f)
                progress.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) {
                    val t = value
                    scale = startScale + (clampedTarget - startScale) * t
                    offsetX = startOffset.x + (endBounds.x - startOffset.x) * t
                    offsetY = startOffset.y + (endBounds.y - startOffset.y) * t
                }
            } finally {
                lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
            }
        }
    }

    fun animatePanBy(deltaX: Float, deltaY: Float): Boolean {
        val bounds = ReaderGestureMath.computeBounds(viewportSize, spreadRatio, fillWidthLayout = false, scale = scale)
        val clamped = bounds.clamp(Offset(offsetX + deltaX, offsetY + deltaY))
        if (abs(clamped.x - offsetX) < 2f && abs(clamped.y - offsetY) < 2f) return false
        activeGestureJob?.cancel()
        activeGestureJob = scope.launch {
            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_OFFSET)
            try {
                val startX = offsetX
                val startY = offsetY
                val progress = Animatable(0f)
                progress.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow)) {
                    val t = value
                    offsetX = startX + (clamped.x - startX) * t
                    offsetY = startY + (clamped.y - startY) * t
                }
            } finally {
                lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
            }
        }
        return true
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onGloballyPositioned { rootCoords = it }
            .onSizeChanged { if (it != viewportSize) viewportSize = it }
            .pointerInput(galleryId, leftPage.index, rightPage.index) {
                var pendingSingleTapJob: Job? = null
                var lastTapUpTimeMs = 0L
                var lastTapUpPos = Offset.Zero

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val coords = rootCoords
                    val winW = latestWindowSize.width
                    val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                    val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                    if (coords != null && coords.isAttached && winW > 0) {
                        val winX = coords.localToWindow(down.position).x
                        if (winX < bezelPx || winX > winW.toFloat() - bezelPx) {
                            return@awaitEachGesture
                        }
                    }

                    activeGestureJob?.cancel()
                    latestOnUserTouchChanged?.invoke(true)
                    val downTimeMs = PlatformTime.elapsedRealtimeMillis()
                    if ((downTimeMs - lastTransformEndMs) < postScrollCooldownMs && scale <= 1.02f) {
                        lastTapUpTimeMs = 0L
                    }
                    val nearLastTap = (downTimeMs - lastTapUpTimeMs) <= doubleTapWindowMs &&
                        (down.position - lastTapUpPos).getDistance() <= doubleTapSlopPx
                    if (nearLastTap) {
                        pendingSingleTapJob?.cancel()
                        pendingSingleTapJob = null
                    }

                    val downPos = down.position
                    val touchSlop = viewConfiguration.touchSlop
                    var hadMultiTouch = false
                    var movedBeyondSlop = false
                    var maxExcursion = 0f
                    var cumulativePath = 0f
                    var lastSamplePos = downPos
                    var isQuickScaling = false
                    var pannedWhileZoomed = false
                    var longPressTriggered = false
                    var releasedToParent = false
                    var lastQuickScaleY = downPos.y
                    val quickScaleAnchor = if (nearLastTap) lastTapUpPos else downPos
                    val velocityTracker = VelocityTracker()
                    val inLongPressEdge = downPos.x < longPressEdgePx || downPos.x > vw - longPressEdgePx

                    val longPressJob = if (!nearLastTap && !inLongPressEdge) {
                        scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            if (!hadMultiTouch && !movedBeyondSlop && !isQuickScaling) {
                                longPressTriggered = true
                                val onLeftHalf = downPos.x < vw * 0.5f
                                val targetPage = if (onLeftHalf) leftPage else rightPage
                                val targetState = if (onLeftHalf) leftState else rightState
                                latestOnLongPress(
                                    targetPage.index,
                                    targetState is AsyncImagePainter.State.Success,
                                    targetState is AsyncImagePainter.State.Error
                                )
                            }
                        }
                    } else null

                    var lastPointerUpPos = downPos
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val changes = event.changes
                            val pressedCount = changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                hadMultiTouch = true
                                longPressJob?.cancel()
                            }
                            val primaryChange = changes.firstOrNull { it.id == down.id }
                            if (primaryChange != null) {
                                lastPointerUpPos = primaryChange.position
                                val stepDelta = (primaryChange.position - lastSamplePos).getDistance()
                                if (stepDelta.isFinite()) cumulativePath += stepDelta
                                lastSamplePos = primaryChange.position
                                val exc = (primaryChange.position - downPos).getDistance()
                                if (exc.isFinite() && exc > maxExcursion) maxExcursion = exc
                                if (exc > touchSlop) {
                                    movedBeyondSlop = true
                                    longPressJob?.cancel()
                                }
                            }

                            if (pressedCount >= 2) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                if (
                                    zoomChange.isFinite() &&
                                    centroid.isSpecified &&
                                    centroid.x.isFinite() &&
                                    centroid.y.isFinite() &&
                                    panChange.x.isFinite() &&
                                    panChange.y.isFinite() &&
                                    (zoomChange != 1f || panChange != Offset.Zero)
                                ) {
                                    updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET)
                                    val prevScale = scale
                                    val nextScale = (prevScale * zoomChange).coerceIn(1f, PAGE_MAX_ZOOM)
                                    val focalOffset = ReaderGestureMath.computeFocalOffset(centroid, Offset(offsetX, offsetY), prevScale, nextScale, panChange)
                                    if (nextScale <= 1.02f) {
                                        scale = nextScale
                                        offsetX = 0f
                                        offsetY = 0f
                                    } else {
                                        val clamped = ReaderGestureMath.computeBounds(viewportSize, spreadRatio, false, nextScale).clamp(focalOffset)
                                        scale = nextScale
                                        offsetX = clamped.x
                                        offsetY = clamped.y
                                    }
                                    changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } else if (pressedCount == 1) {
                                val active = primaryChange ?: changes.firstOrNull { it.pressed }
                                if (active != null) {
                                    if (nearLastTap && !hadMultiTouch && movedBeyondSlop) isQuickScaling = true
                                    if (isQuickScaling) {
                                        val dy = active.position.y - lastQuickScaleY
                                        lastQuickScaleY = active.position.y
                                        if (abs(dy) > 0.5f) {
                                            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET)
                                            val factor = (1f + dy / quickScaleStepPx).coerceIn(0.6f, 1.8f)
                                            val prevScale = scale
                                            val nextScale = (prevScale * factor).coerceIn(1f, PAGE_MAX_ZOOM)
                                            val focalOffset = ReaderGestureMath.computeFocalOffset(quickScaleAnchor, Offset(offsetX, offsetY), prevScale, nextScale)
                                            if (nextScale <= 1.02f) {
                                                scale = nextScale
                                                offsetX = 0f
                                                offsetY = 0f
                                            } else {
                                                val clamped = ReaderGestureMath.computeBounds(viewportSize, spreadRatio, false, nextScale).clamp(focalOffset)
                                                scale = nextScale
                                                offsetX = clamped.x
                                                offsetY = clamped.y
                                            }
                                            active.consume()
                                        }
                                    } else if (scale > 1.02f && !releasedToParent && active.positionChanged()) {
                                        val pan = active.position - active.previousPosition
                                        if (pan != Offset.Zero) {
                                            val bounds = ReaderGestureMath.computeBounds(viewportSize, spreadRatio, false, scale)
                                            val release = ReaderGestureMath.shouldReleaseSingleFingerPanToParent(
                                                dx = pan.x,
                                                dy = pan.y,
                                                edgeX = bounds.edgeX(offsetX),
                                                edgeY = bounds.edgeY(offsetY),
                                                parentScrollsVertically = false
                                            )
                                            if (release) {
                                                releasedToParent = true
                                            } else {
                                                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_OFFSET or ReaderGestureMath.TRANSFORM_FLAG_DRAG)
                                                val clamped = bounds.clamp(Offset(offsetX + pan.x, offsetY + pan.y))
                                                offsetX = clamped.x
                                                offsetY = clamped.y
                                                velocityTracker.addPosition(active.uptimeMillis, active.position)
                                                pannedWhileZoomed = true
                                                active.consume()
                                            }
                                        }
                                    } else {
                                        lastQuickScaleY = active.position.y
                                    }
                                }
                            }
                            if (!changes.any { it.pressed }) break
                        }
                    } finally {
                        longPressJob?.cancel()
                        latestOnUserTouchChanged?.invoke(false)
                        if ((transformFlags and ReaderGestureMath.TRANSFORM_FLAG_FLING) == 0) {
                            lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                            updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
                        }
                    }

                    if (scale <= 1.02f) {
                        scale = 1f
                        offsetX = 0f
                        offsetY = 0f
                    }
                    val upTimeMs = PlatformTime.elapsedRealtimeMillis()
                    if (longPressTriggered || isQuickScaling || hadMultiTouch || releasedToParent) {
                        lastTapUpTimeMs = 0L
                        return@awaitEachGesture
                    }
                    if (pannedWhileZoomed && scale > 1.02f) {
                        val vel = velocityTracker.calculateVelocity()
                        val speed = hypot(vel.x, vel.y)
                        if (speed.isFinite() && speed > 180f) {
                            val dirX = vel.x / speed
                            val dirY = vel.y / speed
                            activeGestureJob = scope.launch {
                                updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_FLING)
                                try {
                                    var prevDist = 0f
                                    AnimationState(0f, speed).animateDecay(flingDecay) {
                                        val deltaDist = value - prevDist
                                        prevDist = value
                                        val curScale = scale
                                        if (curScale <= 1.02f) {
                                            cancelAnimation()
                                            return@animateDecay
                                        }
                                        val next = ReaderGestureMath.computeBounds(viewportSize, spreadRatio, false, curScale)
                                            .clamp(Offset(offsetX + dirX * deltaDist, offsetY + dirY * deltaDist))
                                        val dx = abs(next.x - offsetX)
                                        val dy = abs(next.y - offsetY)
                                        offsetX = next.x
                                        offsetY = next.y
                                        if (dx < 0.05f && dy < 0.05f && abs(deltaDist) > 0.5f) cancelAnimation()
                                    }
                                } finally {
                                    lastTransformEndMs = PlatformTime.elapsedRealtimeMillis()
                                    updateTransformFlags(ReaderGestureMath.TRANSFORM_FLAG_NONE)
                                }
                            }
                        }
                        lastTapUpTimeMs = 0L
                        return@awaitEachGesture
                    }

                    val isIntentionalTap = !movedBeyondSlop &&
                        maxExcursion < touchSlop * 0.45f &&
                        cumulativePath < touchSlop * 0.55f &&
                        (upTimeMs - downTimeMs) < intentionalTapTimeoutMs

                    if (isIntentionalTap) {
                        if (nearLastTap) {
                            lastTapUpTimeMs = 0L
                            if (scale > 1.25f) {
                                animateZoomTo(1f, Offset.Zero)
                            } else {
                                val target = ReaderGestureMath.computeDoubleTapFillScale(
                                    viewport = viewportSize,
                                    contentAspectRatio = spreadRatio,
                                    fillWidthLayout = false,
                                    minScale = 2.0f,
                                    maxScale = 3.2f
                                )
                                animateZoomTo(target, lastPointerUpPos)
                            }
                        } else {
                            lastTapUpTimeMs = upTimeMs
                            lastTapUpPos = lastPointerUpPos
                            val relX = (lastPointerUpPos.x / vw).coerceIn(0f, 1f)
                            val relY = (lastPointerUpPos.y / vh).coerceIn(0f, 1f)
                            val action = ReaderTapZonePolicy.resolveAction(
                                relX = relX,
                                relY = relY,
                                layout = latestTapLayout,
                                useRtl = latestUseRtl,
                                invertMode = latestTapInvert,
                                readingMode = latestReadingMode
                            )
                            if (scale <= 1.02f && action != ReaderTapAction.MENU) {
                                triggerTurnAction(action)
                            } else {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = scope.launch {
                                    delay(doubleTapWindowMs)
                                    if (scale > 1.02f && latestNavigateToPan && action != ReaderTapAction.MENU) {
                                        val stepX = vw * 0.65f
                                        val dirSign = if (action == ReaderTapAction.NEXT) {
                                            if (latestUseRtl) 1f else -1f
                                        } else {
                                            if (latestUseRtl) -1f else 1f
                                        }
                                        if (!animatePanBy(dirSign * stepX, 0f)) triggerTurnAction(action)
                                    } else {
                                        latestOnTapCenter()
                                    }
                                }
                            }
                        }
                    } else {
                        lastTapUpTimeMs = 0L
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val leftWeight = lEffAspect.coerceAtLeast(0.15f)
        val rightWeight = rEffAspect.coerceAtLeast(0.15f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(spreadRatio)
                    .heightIn(max = with(density) { viewportSize.height.coerceAtLeast(1).toDp() }),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(leftWeight)
                        .fillMaxHeight()
                        .subRegionCropFrame(lU0, lV0, lU1, lV1, fillWidthLayout = false, effectiveAspectRatio = lEffAspect),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = leftRequest,
                        imageLoader = imageLoader,
                        contentDescription = "Page ${leftPage.index + 1}",
                        colorFilter = leftColorFilter,
                        contentScale = if (lU0 > 0f || lV0 > 0f || lU1 < 1f || lV1 < 1f) ContentScale.FillBounds else ContentScale.Fit,
                        onState = { st ->
                            leftState = st
                            if (st is AsyncImagePainter.State.Success) {
                                val intr = st.painter.intrinsicSize
                                if (intr.width > 0f && intr.height > 0f && leftPage.width <= 0) {
                                    val m = TallStripTilingPolicy.clampPageAspectRatio(intr.width.roundToInt(), intr.height.roundToInt(), false)
                                    if (abs(m - leftAspect) > 0.03f) leftAspect = m
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (leftState is AsyncImagePainter.State.Loading || leftState is AsyncImagePainter.State.Empty) {
                        CircularProgressIndicator(color = fluent.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    } else if (leftState is AsyncImagePainter.State.Error) {
                        PageLoadFailureRetryCard(pageNumber = leftPage.index + 1, onRetry = { retryNonce += 1 })
                    }
                }
                Spacer(modifier = Modifier.width(1.dp))
                Box(
                    modifier = Modifier
                        .weight(rightWeight)
                        .fillMaxHeight()
                        .subRegionCropFrame(rU0, rV0, rU1, rV1, fillWidthLayout = false, effectiveAspectRatio = rEffAspect),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = rightRequest,
                        imageLoader = imageLoader,
                        contentDescription = "Page ${rightPage.index + 1}",
                        colorFilter = rightColorFilter,
                        contentScale = if (rU0 > 0f || rV0 > 0f || rU1 < 1f || rV1 < 1f) ContentScale.FillBounds else ContentScale.Fit,
                        onState = { st ->
                            rightState = st
                            if (st is AsyncImagePainter.State.Success) {
                                val intr = st.painter.intrinsicSize
                                if (intr.width > 0f && intr.height > 0f && rightPage.width <= 0) {
                                    val m = TallStripTilingPolicy.clampPageAspectRatio(intr.width.roundToInt(), intr.height.roundToInt(), false)
                                    if (abs(m - rightAspect) > 0.03f) rightAspect = m
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (rightState is AsyncImagePainter.State.Loading || rightState is AsyncImagePainter.State.Empty) {
                        CircularProgressIndicator(color = fluent.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                    } else if (rightState is AsyncImagePainter.State.Error) {
                        PageLoadFailureRetryCard(pageNumber = rightPage.index + 1, onRetry = { retryNonce += 1 })
                    }
                }
            }
        }
    }
}
