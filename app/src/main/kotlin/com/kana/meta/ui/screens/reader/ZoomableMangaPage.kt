package com.kana.meta.ui.screens.reader

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ReaderTapAction
import com.kana.meta.core.policy.ReaderTapInvertMode
import com.kana.meta.core.policy.ReaderTapZoneLayout
import com.kana.meta.core.policy.ReaderTapZonePolicy
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val FALLBACK_PAGE_ASPECT_RATIO: Float = 100f / 141f
private const val DOUBLE_TAP_TIMEOUT_MS: Long = 220L
private const val PAGED_MAX_SCALE: Float = 8.0f
private const val VERTICAL_MAX_SCALE: Float = 5.0f
private const val WEBTOON_MAX_SCALE: Float = 3.0f
private const val PAGED_DOUBLE_TAP_SCALE: Float = 2.4f
private const val WEBTOON_DOUBLE_TAP_SCALE: Float = 2.0f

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
    useRtl: Boolean = false,
    dataUsageType: DataUsageType = DataUsageType.FULL,
    localLibraryIndex: LocalLibraryIndex? = null,
    isParentScrolling: () -> Boolean = { false },
    externalTransformPaused: () -> Boolean = { false },
    onLongPressPage: (isReady: Boolean, isFailed: Boolean) -> Unit = { _, _ -> },
    onPageLoadStateChanged: ((pageIndex: Int, isReady: Boolean, isFailed: Boolean) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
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
    val currentIsParentScrolling by rememberUpdatedState(isParentScrolling)
    val currentExternalTransformPaused by rememberUpdatedState(externalTransformPaused)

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
    val resolvedLocalPath = resolvedLocalFile?.absolutePath
    val hasLocalPath = !resolvedLocalPath.isNullOrBlank()
    val overrideUrl = resolvedSource.remoteUrl

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var tallPlan by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<TallStripPlan?>(null)
    }
    var resolvedRatio by remember(galleryId, page.index, page.width, page.height, minAspectRatio) {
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
                if (abs(measured - resolvedRatio) > 0.01f) {
                    resolvedRatio = measured
                }
            }
        }
    }

    val clampedInitialScale = if (webtoonMode) 1f else initialScale.coerceIn(1f, 4f)
    var currentScale by remember(galleryId, page.index) { mutableFloatStateOf(clampedInitialScale) }
    var offsetX by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    var localTransformFlags by remember(galleryId, page.index) { mutableIntStateOf(ReaderGestureMath.TRANSFORM_FLAG_NONE) }
    val activeAnimJobHolder = remember(galleryId, page.index) { arrayOfNulls<Job>(1) }
    val activeFlingJobHolder = remember(galleryId, page.index) { arrayOfNulls<Job>(1) }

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
            val bounds = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, clampedInitialScale)
            offsetX = bounds.clampX(offsetX)
            offsetY = bounds.clampY(offsetY)
        }
    }

    LaunchedEffect(viewportSize, resolvedRatio, fillWidthLayout) {
        if (viewportSize.width > 0 && viewportSize.height > 0 && !webtoonMode) {
            if (currentScale <= 1.005f) {
                offsetX = 0f
                offsetY = 0f
            } else {
                val bounds = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, currentScale)
                offsetX = bounds.clampX(offsetX)
                offsetY = bounds.clampY(offsetY)
            }
        }
    }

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

    val zoomedDeepInPaged = !webtoonMode && currentScale >= 1.85f
    LaunchedEffect(webtoonMode, zoomedDeepInPaged, galleryId, page.index, resolvedLocalPath, cacheKey, imageState, retryNonce) {
        val shouldInspect = webtoonMode || zoomedDeepInPaged
        if (!shouldInspect) {
            if (!webtoonMode && tallPlan != null && tallPlan!!.sourceHeight <= TallStripTilingPolicy.TALL_STRIP_THRESHOLD_PX) {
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
            zoomedDeep = zoomedDeepInPaged
        )
        if (plan != null) {
            tallPlan = plan
            if (inVerticalList) {
                val nextRatio = plan.aspectRatio.coerceIn(minAspectRatio, 4.0f)
                if (abs(nextRatio - resolvedRatio) > 0.01f) {
                    resolvedRatio = nextRatio
                }
            }
        }
    }

    val loadedTiles = remember(galleryId, page.index, retryNonce) { mutableStateMapOf<Int, androidx.compose.ui.graphics.ImageBitmap>() }
    var visibleSliceRangePacked by remember(galleryId, page.index, retryNonce) { mutableIntStateOf(0) }
    var lifecycleResumeEpoch by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> loadedTiles.clear()
                Lifecycle.Event.ON_START -> lifecycleResumeEpoch++
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val activePlan = tallPlan
    val isTransformPausedNow = localTransformFlags != ReaderGestureMath.TRANSFORM_FLAG_NONE || currentExternalTransformPaused()

    LaunchedEffect(activePlan, visibleSliceRangePacked, isTransformPausedNow, lifecycleResumeEpoch) {
        val plan = activePlan ?: return@LaunchedEffect
        if (plan.slices.isEmpty() || isTransformPausedNow) return@LaunchedEffect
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
                    localTransformFlags != ReaderGestureMath.TRANSFORM_FLAG_NONE || currentExternalTransformPaused()
                },
                isCancelled = { cancelled || !coroutineContext.isActive }
            )
            for ((idx, bmp) in decoded) {
                if (idx in retainFirst..retainLast) {
                    loadedTiles[idx] = bmp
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

    val request = remember(context, galleryId, page.index, page.imageUrl, resolvedLocalFile, overrideUrl, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            context = context,
            galleryId = galleryId,
            page = page,
            overrideUrl = overrideUrl,
            bypassMemoryCache = retryNonce > 0,
            resolvedLocalFile = resolvedLocalFile
        )
    }

    val backBezelPx = with(density) { 24.dp.toPx() }
    val doubleTapSlopPx = with(density) { 42.dp.toPx() }
    val quickScaleSpanPx = with(density) { 200.dp.toPx() }
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }

    val baseContainerModifier = if (inVerticalList) {
        modifier
            .fillMaxWidth()
            .aspectRatio(resolvedRatio)
            .heightIn(min = if (webtoonMode) 120.dp else 240.dp)
    } else {
        modifier.fillMaxSize()
    }

    val positionedModifier = baseContainerModifier
        .onSizeChanged { newSize ->
            if (newSize != viewportSize) viewportSize = newSize
        }
        .onGloballyPositioned { coords ->
            val plan = tallPlan ?: return@onGloballyPositioned
            if (plan.slices.isEmpty()) return@onGloballyPositioned
            val windowH = hostView.height.toFloat().coerceAtLeast(1f)
            val rect = coords.boundsInWindow()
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
            inVerticalList,
            tapZoneLayout,
            tapInvertMode,
            useRtl
        ) {
            var lastArmedTapUptimeMs = -1000L
            var lastArmedTapPos = Offset.Zero
            var pendingMenuTapJob: Job? = null

            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                val downPos = firstDown.position
                val downUptime = firstDown.uptimeMillis
                val primaryId = firstDown.id
                val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                val inBackBezel = downPos.x < backBezelPx || downPos.x > (vw - backBezelPx)

                val wasFlingingOnDown = (activeFlingJobHolder[0]?.isActive == true) || currentIsParentScrolling()
                if (activeFlingJobHolder[0]?.isActive == true) {
                    activeFlingJobHolder[0]?.cancel()
                    localTransformFlags = localTransformFlags and ReaderGestureMath.TRANSFORM_FLAG_FLING.inv()
                }

                val isSecondTapCandidate = !inBackBezel &&
                    !wasFlingingOnDown &&
                    (downUptime - lastArmedTapUptimeMs) in 1L..DOUBLE_TAP_TIMEOUT_MS &&
                    (downPos - lastArmedTapPos).getDistance() <= doubleTapSlopPx

                if (isSecondTapCandidate) {
                    pendingMenuTapJob?.cancel()
                    lastArmedTapUptimeMs = -1000L
                }

                val quickScaleFocal = if (isSecondTapCandidate) lastArmedTapPos else downPos
                val quickScaleAnchorScale = currentScale
                val quickScaleAnchorOffset = Offset(offsetX, offsetY)

                var movedPastSlop = false
                var hadMultiTouch = false
                var isQuickScaling = false
                var notInterceptEventsUntilUp = false
                var longPressFired = false
                var externalConsumed = false
                val touchSlop = viewConfiguration.touchSlop
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(downUptime, downPos)

                val longPressJob: Job? = if (!inBackBezel && !wasFlingingOnDown && !isSecondTapCandidate) {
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

                try {
                    do {
                        val event = awaitPointerEvent()
                        var pressedCount = 0
                        var primaryPos = downPos
                        for (i in event.changes.indices) {
                            val c = event.changes[i]
                            if (c.isConsumed) {
                                externalConsumed = true
                            }
                            if (c.pressed) {
                                pressedCount++
                                if (c.id == primaryId) {
                                    primaryPos = c.position
                                    velocityTracker.addPosition(c.uptimeMillis, c.position)
                                }
                            } else if (c.id == primaryId) {
                                lastUpUptime = c.uptimeMillis
                            }
                        }

                        if (pressedCount >= 2) {
                            hadMultiTouch = true
                            notInterceptEventsUntilUp = false
                            longPressJob?.cancel()
                            pendingMenuTapJob?.cancel()
                        }

                        val disp = (primaryPos - downPos).getDistance()
                        if (disp > touchSlop) {
                            movedPastSlop = true
                            longPressJob?.cancel()
                        }
                        if (externalConsumed) {
                            longPressJob?.cancel()
                        }

                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (pressedCount >= 2 || zoomChange != 1f) {
                            activeAnimJobHolder[0]?.cancel()
                            localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                            val prevScale = currentScale
                            val nextScale = (prevScale * zoomChange).coerceIn(1f, maxAllowedScale)
                            val centroid = event.calculateCentroid(useCurrent = true)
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
                                val bounds = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, nextScale)
                                val clamped = bounds.clamp(rawOffset)
                                currentScale = nextScale
                                offsetX = clamped.x
                                offsetY = clamped.y
                            }
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (pressedCount >= 2 || c.positionChanged()) c.consume()
                            }
                        } else if (isSecondTapCandidate && !hadMultiTouch && (isQuickScaling || abs(primaryPos.y - downPos.y) > touchSlop)) {
                            isQuickScaling = true
                            activeAnimJobHolder[0]?.cancel()
                            localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_OFFSET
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
                                val bounds = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, nextScale)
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
                            val bounds = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, currentScale)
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
                                localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_OFFSET
                                offsetX = bounds.clampX(offsetX + panChange.x)
                                offsetY = bounds.clampY(offsetY + panChange.y)
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                } finally {
                    longPressJob?.cancel()
                }

                localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_NONE

                if (!hadMultiTouch && !isQuickScaling && !notInterceptEventsUntilUp && movedPastSlop && currentScale > 1.01f) {
                    val vel = velocityTracker.calculateVelocity()
                    val vx = vel.x.coerceIn(-7000f, 7000f)
                    val vy = vel.y.coerceIn(-7000f, 7000f)
                    if (abs(vx) > 140f || abs(vy) > 140f) {
                        activeFlingJobHolder[0]?.cancel()
                        activeFlingJobHolder[0] = scope.launch {
                            localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_FLING
                            try {
                                val jobX = launch {
                                    var lastVal = 0f
                                    AnimationState(0f, vx).animateDecay(decaySpec) {
                                        val delta = value - lastVal
                                        lastVal = value
                                        val b = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, currentScale)
                                        val nextX = b.clampX(offsetX + delta)
                                        val hitBound = abs(nextX - (offsetX + delta)) > 0.5f
                                        offsetX = nextX
                                        if (hitBound) cancelAnimation()
                                    }
                                }
                                val jobY = launch {
                                    var lastVal = 0f
                                    AnimationState(0f, vy).animateDecay(decaySpec) {
                                        val delta = value - lastVal
                                        lastVal = value
                                        val b = ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, currentScale)
                                        val nextY = b.clampY(offsetY + delta)
                                        val hitBound = abs(nextY - (offsetY + delta)) > 0.5f
                                        offsetY = nextY
                                        if (hitBound) cancelAnimation()
                                    }
                                }
                                jobX.join()
                                jobY.join()
                            } finally {
                                localTransformFlags = localTransformFlags and ReaderGestureMath.TRANSFORM_FLAG_FLING.inv()
                            }
                        }
                    }
                }

                val cleanStationaryTap = !movedPastSlop &&
                    !hadMultiTouch &&
                    !isQuickScaling &&
                    !longPressFired &&
                    !externalConsumed &&
                    !inBackBezel &&
                    !wasFlingingOnDown

                if (cleanStationaryTap) {
                    if (isSecondTapCandidate) {
                        activeAnimJobHolder[0]?.cancel()
                        val startScale = currentScale
                        val startOx = offsetX
                        val startOy = offsetY
                        val targetScale = if (startScale > 1.18f) 1f else PAGED_DOUBLE_TAP_SCALE
                        val targetOffset = if (targetScale <= 1.005f) {
                            Offset.Zero
                        } else {
                            val rawTarget = ReaderGestureMath.computeFocalOffset(
                                focalPoint = quickScaleFocal,
                                previousOffset = Offset(startOx, startOy),
                                previousScale = startScale,
                                nextScale = targetScale
                            )
                            ReaderGestureMath.computeBounds(viewportSize, resolvedRatio, fillWidthLayout, targetScale)
                                .clamp(rawTarget)
                        }
                        activeAnimJobHolder[0] = scope.launch {
                            localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_SCALE or ReaderGestureMath.TRANSFORM_FLAG_ROLLBACK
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
                                localTransformFlags = ReaderGestureMath.TRANSFORM_FLAG_NONE
                            }
                        }
                    } else {
                        val action = ReaderTapZonePolicy.resolveAction(
                            relX = downPos.x / vw,
                            relY = downPos.y / vh,
                            layout = tapZoneLayout,
                            useRtl = useRtl && !inVerticalList,
                            invertMode = tapInvertMode
                        )
                        if (currentScale <= 1.01f && (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT)) {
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

        val showBaseAsyncImage = activePlan == null || loadedTiles.size < activePlan.slices.size
        if (showBaseAsyncImage) {
            AsyncImage(
                model = request,
                contentDescription = "Page ${page.index + 1}",
                contentScale = if (fillWidthLayout) ContentScale.FillWidth else ContentScale.Fit,
                onState = { state ->
                    imageState = state
                    if (state is AsyncImagePainter.State.Success) {
                        val intrinsic = state.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f && page.width <= 0) {
                            val measured = (intrinsic.width / intrinsic.height).coerceIn(minAspectRatio, 4.0f)
                            if (abs(measured - resolvedRatio) > 0.02f) {
                                resolvedRatio = measured
                            }
                        }
                    }
                },
                modifier = transformLayerModifier
            )
        }

        if (activePlan != null && activePlan.slices.isNotEmpty()) {
            Column(
                modifier = transformLayerModifier
            ) {
                activePlan.slices.forEach { slice ->
                    val sliceRatio = (slice.width.toFloat() / slice.height.toFloat()).coerceIn(0.05f, 16.0f)
                    val bmp = loadedTiles[slice.index]
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "Page ${page.index + 1} slice ${slice.index + 1}",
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
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Failed to load page ${page.index + 1}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fluent.textSecondary
                )
                OutlinedButton(
                    onClick = { retryNonce++ },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Retry")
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
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentOnTapPrev by rememberUpdatedState(onTapPrev)
    val currentOnTapNext by rememberUpdatedState(onTapNext)
    val currentOnTapMenu by rememberUpdatedState(onTapMenu)
    val currentOnLongPressIdx by rememberUpdatedState(onLongPressPageIndex)
    val currentOnTransformChanged by rememberUpdatedState(onTransformActiveChanged)

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var currentScale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    val animJobHolder = remember { arrayOfNulls<Job>(1) }
    val flingJobHolder = remember { arrayOfNulls<Job>(1) }
    var lastScrollStopMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (!listState.isScrollInProgress) {
            lastScrollStopMs = android.os.SystemClock.uptimeMillis()
        }
    }

    fun clampWebtoonX(rawX: Float, s: Float): Float {
        val vw = viewportSize.width.toFloat()
        if (vw <= 1f || s <= 1.005f) return 0f
        val minX = vw * (1f - s)
        return rawX.coerceIn(minX, 0f)
    }

    LaunchedEffect(viewportSize) {
        offsetX = clampWebtoonX(offsetX, currentScale)
    }

    val backBezelPx = with(density) { 24.dp.toPx() }
    val doubleTapSlopPx = with(density) { 42.dp.toPx() }
    val quickScaleSpanPx = with(density) { 200.dp.toPx() }
    val decaySpec = remember(density) { splineBasedDecay<Float>(density) }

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
            .pointerInput(pageCount, hasTopSpacerItem, tapZoneLayout, tapInvertMode) {
                var lastArmedTapUptimeMs = -1000L
                var lastArmedTapPos = Offset.Zero
                var pendingMenuTapJob: Job? = null

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPos = firstDown.position
                    val downUptime = firstDown.uptimeMillis
                    val primaryId = firstDown.id
                    val vw = viewportSize.width.toFloat().coerceAtLeast(1f)
                    val vh = viewportSize.height.toFloat().coerceAtLeast(1f)
                    val inBackBezel = downPos.x < backBezelPx || downPos.x > (vw - backBezelPx)

                    val recentlyStoppedScrolling = (downUptime - lastScrollStopMs) in 0L..48L
                    val wasFlingingOnDown = (flingJobHolder[0]?.isActive == true) ||
                        listState.isScrollInProgress ||
                        recentlyStoppedScrolling
                    if (flingJobHolder[0]?.isActive == true) {
                        flingJobHolder[0]?.cancel()
                        currentOnTransformChanged(false)
                    }

                    val isSecondTapCandidate = !inBackBezel &&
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
                    var isQuickScaling = false
                    var longPressFired = false
                    var externalConsumed = false
                    val touchSlop = viewConfiguration.touchSlop
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(downUptime, downPos)

                    val longPressJob: Job? = if (!inBackBezel && !wasFlingingOnDown && !isSecondTapCandidate) {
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
                            var primaryPos = downPos
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (c.isConsumed) {
                                    externalConsumed = true
                                }
                                if (c.pressed) {
                                    pressedCount++
                                    if (c.id == primaryId) {
                                        primaryPos = c.position
                                        velocityTracker.addPosition(c.uptimeMillis, c.position)
                                    }
                                } else if (c.id == primaryId) {
                                    lastUpUptime = c.uptimeMillis
                                }
                            }

                            if (pressedCount >= 2) {
                                hadMultiTouch = true
                                longPressJob?.cancel()
                                pendingMenuTapJob?.cancel()
                            }

                            val disp = (primaryPos - downPos).getDistance()
                            if (disp > touchSlop) {
                                movedPastSlop = true
                                longPressJob?.cancel()
                            }
                            if (externalConsumed) {
                                longPressJob?.cancel()
                            }

                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (pressedCount >= 2 || zoomChange != 1f) {
                                animJobHolder[0]?.cancel()
                                currentOnTransformChanged(true)
                                val prevScale = currentScale
                                val nextScale = (prevScale * zoomChange).coerceIn(1f, WEBTOON_MAX_SCALE)
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val ratio = nextScale / prevScale.coerceAtLeast(0.01f)
                                val rawOx = (centroid.x + panChange.x) - (centroid.x - offsetX) * ratio
                                val focalContentDeltaY = (centroid.y / prevScale.coerceAtLeast(1f)) -
                                    ((centroid.y + panChange.y) / nextScale.coerceAtLeast(1f))
                                if (abs(focalContentDeltaY) > 0.1f) {
                                    listState.dispatchRawDelta(focalContentDeltaY)
                                }
                                currentScale = if (nextScale <= 1.005f) 1f else nextScale
                                offsetX = clampWebtoonX(rawOx, currentScale)
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (pressedCount >= 2 || c.positionChanged()) c.consume()
                                }
                            } else if (isSecondTapCandidate && !hadMultiTouch && (isQuickScaling || abs(primaryPos.y - downPos.y) > touchSlop)) {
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
                                if (abs(focalDeltaY) > 0.1f) {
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
                    }

                    currentOnTransformChanged(false)

                    if (!hadMultiTouch && !isQuickScaling && movedPastSlop && currentScale > 1.01f) {
                        val vel = velocityTracker.calculateVelocity()
                        val vx = vel.x.coerceIn(-7000f, 7000f)
                        val vy = vel.y.coerceIn(-8500f, 8500f)
                        if (abs(vx) > 140f || abs(vy) > 140f) {
                            flingJobHolder[0]?.cancel()
                            flingJobHolder[0] = scope.launch {
                                currentOnTransformChanged(true)
                                try {
                                    val jobX = launch {
                                        var lastVal = 0f
                                        AnimationState(0f, vx).animateDecay(decaySpec) {
                                            val delta = value - lastVal
                                            lastVal = value
                                            val nextOx = clampWebtoonX(offsetX + delta, currentScale)
                                            val hitBound = abs(nextOx - (offsetX + delta)) > 0.5f
                                            offsetX = nextOx
                                            if (hitBound) cancelAnimation()
                                        }
                                    }
                                    val jobY = launch {
                                        var lastVal = 0f
                                        AnimationState(0f, vy).animateDecay(decaySpec) {
                                            val delta = value - lastVal
                                            lastVal = value
                                            val consumed = listState.dispatchRawDelta(-delta / currentScale.coerceAtLeast(1f))
                                            if (abs(consumed) < 0.05f && abs(delta) > 0.5f) {
                                                cancelAnimation()
                                            }
                                        }
                                    }
                                    jobX.join()
                                    jobY.join()
                                } finally {
                                    currentOnTransformChanged(false)
                                }
                            }
                        }
                    }

                    val cleanStationaryTap = !movedPastSlop &&
                        !hadMultiTouch &&
                        !isQuickScaling &&
                        !longPressFired &&
                        !externalConsumed &&
                        !inBackBezel &&
                        !wasFlingingOnDown

                    if (cleanStationaryTap) {
                        if (isSecondTapCandidate) {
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
                                invertMode = tapInvertMode
                            )
                            if (currentScale <= 1.01f && (action == ReaderTapAction.PREV || action == ReaderTapAction.NEXT)) {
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
