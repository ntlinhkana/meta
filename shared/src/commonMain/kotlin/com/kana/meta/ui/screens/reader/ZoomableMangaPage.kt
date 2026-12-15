package com.kana.meta.ui.screens.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ReaderLongPressPolicy
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val FALLBACK_PAGE_ASPECT_RATIO: Float = 100f / 141f

private class LongPressFlag(var disqualified: Boolean = false)

@Composable
fun ZoomableMangaPage(
    galleryId: Int,
    page: Page,
    imageLoader: ImageLoader,
    initialScale: Float,
    inVerticalList: Boolean,
    webtoonMode: Boolean,
    edgeTapZonesEnabled: Boolean,
    dataUsageType: DataUsageType = DataUsageType.FULL,
    localLibraryIndex: LocalLibraryIndex? = null,
    onTapLeftEdge: () -> Unit,
    onTapRightEdge: () -> Unit,
    onTapCenter: () -> Unit,
    onLongPressPage: (isReady: Boolean, isFailed: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val currentOnTapLeft by rememberUpdatedState(onTapLeftEdge)
    val currentOnTapRight by rememberUpdatedState(onTapRightEdge)
    val currentOnTapCenter by rememberUpdatedState(onTapCenter)
    val currentOnLongPressPage by rememberUpdatedState(onLongPressPage)
    val longPressFlag = remember(galleryId, page.index) { LongPressFlag() }

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var decodedTallStrip by remember(galleryId, page.index, webtoonMode, retryNonce) {
        mutableStateOf<DecodedTallStrip?>(null)
    }
    val knownTall = remember(webtoonMode, page.width, page.height) {
        webtoonMode && TallStripTilingPolicy.shouldTile(page.width, page.height)
    }
    var tallTileAttempted by remember(galleryId, page.index, webtoonMode, retryNonce) {
        mutableStateOf(false)
    }
    var tallTileLoading by remember(galleryId, page.index, webtoonMode, retryNonce) {
        mutableStateOf(knownTall)
    }
    var resolvedRatio by remember(galleryId, page.index, page.width, page.height) {
        val initial = if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(0.25f, 3.0f)
        } else {
            FALLBACK_PAGE_ASPECT_RATIO
        }
        mutableFloatStateOf(initial)
    }

    var scale by remember(galleryId, page.index) { mutableFloatStateOf(initialScale.coerceIn(1f, 4f)) }
    var offsetX by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    val doubleTapAnim = remember(galleryId, page.index) { Animatable(initialScale.coerceIn(1f, 4f)) }

    LaunchedEffect(initialScale) {
        val target = initialScale.coerceIn(1f, 4f)
        if (abs(scale - target) > 0.05f && scale <= 1.05f) {
            scale = target
            doubleTapAnim.snapTo(target)
        }
    }

    fun clampOffsets(rawX: Float, rawY: Float, s: Float): Pair<Float, Float> {
        val maxX = ((viewportSize.width * (s - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((viewportSize.height * (s - 1f)) / 2f).coerceAtLeast(0f)
        return rawX.coerceIn(-maxX, maxX) to rawY.coerceIn(-maxY, maxY)
    }

    val resolvedSource = remember(
        galleryId,
        page.index,
        page.imageUrl,
        page.thumbUrl,
        page.localPath,
        dataUsageType,
        localLibraryIndex
    ) {
        ReaderPageSourceResolver.resolve(galleryId, page, dataUsageType, localLibraryIndex)
    }
    val resolvedLocalPath = resolvedSource.localPath
    val overrideUrl = resolvedSource.remoteUrl
    val hasLocal = resolvedLocalPath != null
    val cacheKey = remember(page.index, page.imageUrl, page.localPath, resolvedLocalPath, overrideUrl) {
        ReaderImageRequestFactory.resolveDiskCacheKey(page, overrideUrl, resolvedLocalPath)
    }

    LaunchedEffect(webtoonMode, galleryId, page.index, resolvedLocalPath, cacheKey, knownTall, imageState, retryNonce) {
        if (!webtoonMode) return@LaunchedEffect
        if (decodedTallStrip != null) return@LaunchedEffect
        if (tallTileAttempted && imageState !is AsyncImagePainter.State.Success) return@LaunchedEffect

        val isError = imageState is AsyncImagePainter.State.Error
        val isSuccess = imageState is AsyncImagePainter.State.Success
        val shouldRun = hasLocal || knownTall || isSuccess || isError
        if (!shouldRun) return@LaunchedEffect

        if (!hasLocal && (knownTall || isError)) {
            tallTileLoading = true
            val warmReq = ReaderImageRequestFactory.buildRequest(
                galleryId = galleryId,
                page = page,
                overrideUrl = overrideUrl,
                memoryCachePolicy = CachePolicy.DISABLED,
                diskOnlyPreload = true
            )
            runCatching { imageLoader.execute(warmReq) }
        }

        val maybeTall = WebtoonTileDecoder.decodeTilesIfTall(
            localPath = resolvedLocalPath?.toString(),
            diskCacheKey = cacheKey,
            imageLoader = imageLoader
        )
        tallTileAttempted = true
        tallTileLoading = false
        if (maybeTall != null) {
            decodedTallStrip = maybeTall
            if (maybeTall.sourceWidth > 0 && maybeTall.sourceHeight > 0) {
                resolvedRatio = (maybeTall.sourceWidth.toFloat() / maybeTall.sourceHeight.toFloat())
                    .coerceIn(0.05f, 3.0f)
            }
        }
    }

    val request = remember(galleryId, page.index, page.imageUrl, page.localPath, resolvedLocalPath, overrideUrl, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            galleryId = galleryId,
            page = page,
            overrideUrl = overrideUrl,
            memoryCachePolicy = if (retryNonce > 0 && !hasLocal) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED,
            resolvedLocalPath = resolvedLocalPath
        )
    }

    val containerModifier = if (inVerticalList) {
        modifier
            .fillMaxWidth()
            .aspectRatio(resolvedRatio)
            .heightIn(min = 240.dp)
    } else {
        modifier.fillMaxSize()
    }

    Box(
        modifier = containerModifier
            .onSizeChanged { newSize ->
                if (newSize != viewportSize) viewportSize = newSize
            }
            .pointerInput(galleryId, page.index, edgeTapZonesEnabled, inVerticalList) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        scope.launch {
                            val current = scale
                            doubleTapAnim.snapTo(current)
                            if (current > 1.25f) {
                                offsetX = 0f
                                offsetY = 0f
                                doubleTapAnim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                ) {
                                    scale = value
                                }
                            } else {
                                val target = 2.4f
                                val cx = viewportSize.width / 2f
                                val cy = viewportSize.height / 2f
                                val nx = (cx - tapOffset.x) * (target - 1f)
                                val ny = (cy - tapOffset.y) * (target - 1f)
                                val (clampedX, clampedY) = clampOffsets(nx, ny, target)
                                offsetX = clampedX
                                offsetY = clampedY
                                doubleTapAnim.animateTo(
                                    targetValue = target,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                ) {
                                    scale = value
                                }
                            }
                        }
                    },
                    onLongPress = {
                        if (!longPressFlag.disqualified) {
                            val isReady = decodedTallStrip != null || imageState is AsyncImagePainter.State.Success
                            val isFailed = decodedTallStrip == null && imageState is AsyncImagePainter.State.Error
                            currentOnLongPressPage(isReady, isFailed)
                        }
                    },
                    onTap = { tapOffset ->
                        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
                        val relX = tapOffset.x / w
                        if (edgeTapZonesEnabled && scale <= 1.05f && !inVerticalList) {
                            when {
                                relX < 0.20f -> currentOnTapLeft()
                                relX > 0.80f -> currentOnTapRight()
                                else -> currentOnTapCenter()
                            }
                        } else {
                            currentOnTapCenter()
                        }
                    }
                )
            }
            .pointerInput(galleryId, page.index, inVerticalList) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPosition = firstDown.position
                    val primaryPointerId = firstDown.id
                    longPressFlag.disqualified = false
                    do {
                        val event = awaitPointerEvent()
                        var pointerCount = 0
                        var displacement = 0f
                        for (i in event.changes.indices) {
                            val change = event.changes[i]
                            if (change.pressed) {
                                pointerCount++
                                if (change.id == primaryPointerId) {
                                    displacement = (change.position - downPosition).getDistance()
                                }
                            }
                        }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        val transformActive = pointerCount >= 2 ||
                            zoomChange != 1f ||
                            (scale > 1.02f && panChange != Offset.Zero)

                        if (ReaderLongPressPolicy.shouldCancelLongPress(
                                pointerCount = pointerCount,
                                displacementPx = displacement,
                                touchSlopPx = viewConfiguration.touchSlop,
                                isTransformActive = transformActive
                            )
                        ) {
                            longPressFlag.disqualified = true
                        }

                        if (pointerCount >= 2 || zoomChange != 1f) {
                            val prevScale = scale
                            val nextScale = (prevScale * zoomChange).coerceIn(1f, 8f)
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val cx = viewportSize.width / 2f
                            val cy = viewportSize.height / 2f
                            val scaleRatio = nextScale / prevScale.coerceAtLeast(0.01f)
                            val targetX = (offsetX + panChange.x) * scaleRatio + (cx - centroid.x) * (scaleRatio - 1f)
                            val targetY = (offsetY + panChange.y) * scaleRatio + (cy - centroid.y) * (scaleRatio - 1f)
                            val (clampedX, clampedY) = clampOffsets(targetX, targetY, nextScale)
                            scale = nextScale
                            offsetX = if (nextScale <= 1.02f) 0f else clampedX
                            offsetY = if (nextScale <= 1.02f) 0f else clampedY
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (scale > 1.02f && panChange != Offset.Zero) {
                            val s = scale
                            val maxX = ((viewportSize.width * (s - 1f)) / 2f).coerceAtLeast(0f)
                            val maxY = ((viewportSize.height * (s - 1f)) / 2f).coerceAtLeast(0f)
                            val atLeftEdge = offsetX >= maxX - 1f && panChange.x > 0f
                            val atRightEdge = offsetX <= -maxX + 1f && panChange.x < 0f
                            val atTopEdge = offsetY >= maxY - 1f && panChange.y > 0f
                            val atBottomEdge = offsetY <= -maxY + 1f && panChange.y < 0f
                            val shouldReleaseToParent = if (inVerticalList) {
                                abs(panChange.y) > abs(panChange.x) && (atTopEdge || atBottomEdge)
                            } else {
                                abs(panChange.x) > abs(panChange.y) && (atLeftEdge || atRightEdge)
                            }
                            if (!shouldReleaseToParent) {
                                val (clampedX, clampedY) = clampOffsets(offsetX + panChange.x, offsetY + panChange.y, s)
                                offsetX = clampedX
                                offsetY = clampedY
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val activeStrip = decodedTallStrip
        if (activeStrip != null && activeStrip.tiles.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            ) {
                activeStrip.tiles.forEachIndexed { idx, tileBitmap ->
                    val tileRatio = (tileBitmap.width.toFloat() / tileBitmap.height.toFloat())
                        .coerceIn(0.1f, 6.0f)
                    Image(
                        bitmap = tileBitmap,
                        contentDescription = "Page ${page.index + 1} slice ${idx + 1}",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(tileRatio)
                    )
                }
            }
        } else if (!knownTall || tallTileAttempted) {
            AsyncImage(
                model = request,
                imageLoader = imageLoader,
                contentDescription = "Page ${page.index + 1}",
                contentScale = if (webtoonMode) ContentScale.FillWidth else ContentScale.Fit,
                onState = { state ->
                    imageState = state
                    if (inVerticalList && state is AsyncImagePainter.State.Success) {
                        val intrinsic = state.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f && page.width <= 0) {
                            val measured = (intrinsic.width / intrinsic.height).coerceIn(0.25f, 3.0f)
                            if (abs(measured - resolvedRatio) > 0.03f) {
                                resolvedRatio = measured
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        }

        if (activeStrip == null && (tallTileLoading || imageState is AsyncImagePainter.State.Loading || imageState is AsyncImagePainter.State.Empty)) {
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
        } else if (activeStrip == null && imageState is AsyncImagePainter.State.Error) {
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
