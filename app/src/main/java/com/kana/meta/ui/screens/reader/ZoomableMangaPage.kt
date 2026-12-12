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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val FALLBACK_PAGE_ASPECT_RATIO: Float = 100f / 141f

@Composable
fun ZoomableMangaPage(
    galleryId: Int,
    page: Page,
    initialScale: Float,
    inVerticalList: Boolean,
    webtoonMode: Boolean,
    edgeTapZonesEnabled: Boolean,
    dataUsageType: DataUsageType = DataUsageType.FULL,
    onTapLeftEdge: () -> Unit,
    onTapRightEdge: () -> Unit,
    onTapCenter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var decodedTallStrip by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<DecodedTallStrip?>(null)
    }
    var resolvedRatio by remember(galleryId, page.index, page.width, page.height) {
        val initial = if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(0.25f, 3.0f)
        } else {
            FALLBACK_PAGE_ASPECT_RATIO
        }
        mutableFloatStateOf(initial)
    }

    val scaleAnim = remember(galleryId, page.index) { Animatable(initialScale.coerceIn(1f, 4f)) }
    var offsetX by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index) { mutableFloatStateOf(0f) }

    LaunchedEffect(initialScale) {
        val target = initialScale.coerceIn(1f, 4f)
        if (abs(scaleAnim.value - target) > 0.05f && scaleAnim.value <= 1.05f) {
            scaleAnim.snapTo(target)
        }
    }

    fun clampOffsets(rawX: Float, rawY: Float, s: Float): Pair<Float, Float> {
        val maxX = ((viewportSize.width * (s - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((viewportSize.height * (s - 1f)) / 2f).coerceAtLeast(0f)
        return rawX.coerceIn(-maxX, maxX) to rawY.coerceIn(-maxY, maxY)
    }

    val overrideUrl = remember(page.localPath, page.thumbUrl, page.imageUrl, dataUsageType) {
        if (!page.localPath.isNullOrBlank()) null else ChapterPreloadPlanner.resolveTargetUrl(page, dataUsageType)
    }

    val cacheKey = remember(galleryId, page.index, page.imageUrl, page.localPath, overrideUrl) {
        ReaderImageRequestFactory.cacheKeyFor(galleryId, page, overrideUrl)
    }

    LaunchedEffect(webtoonMode, galleryId, page.index, page.localPath, cacheKey, imageState) {
        if (!webtoonMode) return@LaunchedEffect
        if (decodedTallStrip != null) return@LaunchedEffect
        val readyToInspect = !page.localPath.isNullOrBlank() || imageState is AsyncImagePainter.State.Success
        if (!readyToInspect) return@LaunchedEffect
        val maybeTall = WebtoonTileDecoder.decodeTilesIfTall(
            localPath = page.localPath,
            diskCacheKey = cacheKey,
            imageLoader = SingletonImageLoader.get(context)
        )
        if (maybeTall != null) {
            decodedTallStrip = maybeTall
            if (maybeTall.sourceWidth > 0 && maybeTall.sourceHeight > 0) {
                resolvedRatio = (maybeTall.sourceWidth.toFloat() / maybeTall.sourceHeight.toFloat())
                    .coerceIn(0.05f, 3.0f)
            }
        }
    }

    DisposableEffect(decodedTallStrip) {
        val currentStrip = decodedTallStrip
        onDispose {
            currentStrip?.recycleAll()
        }
    }

    val request = remember(context, galleryId, page.index, page.imageUrl, page.localPath, overrideUrl, retryNonce) {
        ReaderImageRequestFactory.buildRequest(
            context = context,
            galleryId = galleryId,
            page = page,
            overrideUrl = overrideUrl,
            bypassMemoryCache = retryNonce > 0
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
                            val current = scaleAnim.value
                            if (current > 1.25f) {
                                offsetX = 0f
                                offsetY = 0f
                                scaleAnim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            } else {
                                val target = 2.4f
                                val cx = viewportSize.width / 2f
                                val cy = viewportSize.height / 2f
                                val nx = (cx - tapOffset.x) * (target - 1f)
                                val ny = (cy - tapOffset.y) * (target - 1f)
                                val (clampedX, clampedY) = clampOffsets(nx, ny, target)
                                offsetX = clampedX
                                offsetY = clampedY
                                scaleAnim.animateTo(
                                    targetValue = target,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            }
                        }
                    },
                    onTap = { tapOffset ->
                        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
                        val relX = tapOffset.x / w
                        if (edgeTapZonesEnabled && scaleAnim.value <= 1.05f && !inVerticalList) {
                            when {
                                relX < 0.20f -> onTapLeftEdge()
                                relX > 0.80f -> onTapRightEdge()
                                else -> onTapCenter()
                            }
                        } else {
                            onTapCenter()
                        }
                    }
                )
            }
            .pointerInput(galleryId, page.index, inVerticalList) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (pointerCount >= 2 || zoomChange != 1f) {
                            val prevScale = scaleAnim.value
                            val nextScale = (prevScale * zoomChange).coerceIn(1f, 8f)
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val cx = viewportSize.width / 2f
                            val cy = viewportSize.height / 2f
                            val scaleRatio = nextScale / prevScale.coerceAtLeast(0.01f)
                            val targetX = (offsetX + panChange.x) * scaleRatio + (cx - centroid.x) * (scaleRatio - 1f)
                            val targetY = (offsetY + panChange.y) * scaleRatio + (cy - centroid.y) * (scaleRatio - 1f)
                            val (clampedX, clampedY) = clampOffsets(targetX, targetY, nextScale)
                            offsetX = if (nextScale <= 1.02f) 0f else clampedX
                            offsetY = if (nextScale <= 1.02f) 0f else clampedY
                            scope.launch { scaleAnim.snapTo(nextScale) }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (scaleAnim.value > 1.02f && panChange != Offset.Zero) {
                            val s = scaleAnim.value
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
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        translationX = offsetX
                        translationY = offsetY
                    }
            ) {
                activeStrip.tiles.forEachIndexed { idx, tileBitmap ->
                    if (!tileBitmap.isRecycled) {
                        val tileRatio = (tileBitmap.width.toFloat() / tileBitmap.height.toFloat())
                            .coerceIn(0.1f, 6.0f)
                        Image(
                            bitmap = tileBitmap.asImageBitmap(),
                            contentDescription = "Page ${page.index + 1} slice ${idx + 1}",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(tileRatio)
                        )
                    }
                }
            }
        } else {
            AsyncImage(
                model = request,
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
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        }

        if (activeStrip == null && (imageState is AsyncImagePainter.State.Loading || imageState is AsyncImagePainter.State.Empty)) {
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
