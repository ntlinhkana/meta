package com.kana.meta.ui.screens.reader

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ReaderLongPressPolicy
import com.kana.meta.data.storage.LocalLibraryIndex
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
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
    localLibraryIndex: LocalLibraryIndex? = null,
    onTapLeftEdge: () -> Unit,
    onTapRightEdge: () -> Unit,
    onTapCenter: () -> Unit,
    onLongPressPage: (isReady: Boolean, isFailed: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnTapLeft by rememberUpdatedState(onTapLeftEdge)
    val currentOnTapRight by rememberUpdatedState(onTapRightEdge)
    val currentOnTapCenter by rememberUpdatedState(onTapCenter)
    val currentOnLongPressPage by rememberUpdatedState(onLongPressPage)

    val minAspectRatio = if (webtoonMode) 0.05f else 0.25f
    val resolvedSource = remember(galleryId, page.index, page.imageUrl, page.thumbUrl, page.localPath, dataUsageType, localLibraryIndex) {
        ReaderPageSourceResolver.resolve(galleryId, page, dataUsageType, localLibraryIndex)
    }
    val resolvedLocalFile = resolvedSource.localFile
    val resolvedLocalPath = resolvedLocalFile?.absolutePath
    val hasLocalPath = !resolvedLocalPath.isNullOrBlank()

    var retryNonce by remember(galleryId, page.index) { mutableIntStateOf(0) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var imageState by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    var decodedTallStrip by remember(galleryId, page.index, retryNonce) {
        mutableStateOf<DecodedTallStrip?>(null)
    }
    var localTallCheckDone by remember(galleryId, page.index, webtoonMode, hasLocalPath, retryNonce) {
        mutableStateOf(!(webtoonMode && hasLocalPath))
    }
    var resolvedRatio by remember(galleryId, page.index, page.width, page.height, minAspectRatio) {
        val initial = if (page.width > 0 && page.height > 0) {
            (page.width.toFloat() / page.height.toFloat()).coerceIn(minAspectRatio, 3.0f)
        } else {
            FALLBACK_PAGE_ASPECT_RATIO
        }
        mutableFloatStateOf(initial)
    }

    var currentScale by remember(galleryId, page.index) { mutableFloatStateOf(initialScale.coerceIn(1f, 4f)) }
    var offsetX by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    var offsetY by remember(galleryId, page.index) { mutableFloatStateOf(0f) }
    val zoomAnimJobHolder = remember(galleryId, page.index) { arrayOfNulls<Job>(1) }
    val longPressDisqualified = remember(galleryId, page.index) { AtomicBoolean(false) }

    LaunchedEffect(initialScale) {
        val target = initialScale.coerceIn(1f, 4f)
        if (abs(currentScale - target) > 0.05f && currentScale <= 1.05f) {
            zoomAnimJobHolder[0]?.cancel()
            currentScale = target
        }
    }

    fun clampX(rawX: Float, s: Float): Float {
        val maxX = ((viewportSize.width * (s - 1f)) / 2f).coerceAtLeast(0f)
        return rawX.coerceIn(-maxX, maxX)
    }

    fun clampY(rawY: Float, s: Float): Float {
        val maxY = ((viewportSize.height * (s - 1f)) / 2f).coerceAtLeast(0f)
        return rawY.coerceIn(-maxY, maxY)
    }

    val overrideUrl = resolvedSource.remoteUrl

    val cacheKey = remember(galleryId, page.index, page.imageUrl, resolvedLocalPath, overrideUrl) {
        ReaderImageRequestFactory.cacheKeyFor(
            galleryId = galleryId,
            page = if (resolvedLocalPath != null && page.localPath != resolvedLocalPath) {
                page.copy(localPath = resolvedLocalPath)
            } else {
                page
            },
            overrideUrl = overrideUrl
        )
    }

    LaunchedEffect(webtoonMode, galleryId, page.index, resolvedLocalPath, cacheKey, imageState, retryNonce) {
        if (!webtoonMode) return@LaunchedEffect
        if (decodedTallStrip != null) return@LaunchedEffect
        val readyToInspect = hasLocalPath || imageState is AsyncImagePainter.State.Success
        if (!readyToInspect) return@LaunchedEffect
        val maybeTall = WebtoonTileDecoder.decodeTilesIfTall(
            localPath = resolvedLocalPath,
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
        if (hasLocalPath) {
            localTallCheckDone = true
        }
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
            .pointerInput(galleryId, page.index, inVerticalList) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPosition = firstDown.position
                    val primaryPointerId = firstDown.id
                    longPressDisqualified.set(false)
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
                            (currentScale > 1.02f && panChange != Offset.Zero)

                        if (ReaderLongPressPolicy.shouldCancelLongPress(
                                pointerCount = pointerCount,
                                displacementPx = displacement,
                                touchSlopPx = viewConfiguration.touchSlop,
                                isTransformActive = transformActive
                            )
                        ) {
                            longPressDisqualified.set(true)
                        }

                        if (pointerCount >= 2 || zoomChange != 1f) {
                            zoomAnimJobHolder[0]?.cancel()
                            val prevScale = currentScale
                            val nextScale = (prevScale * zoomChange).coerceIn(1f, 8f)
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val cx = viewportSize.width / 2f
                            val cy = viewportSize.height / 2f
                            val scaleRatio = nextScale / prevScale.coerceAtLeast(0.01f)
                            val targetX = (offsetX + panChange.x) * scaleRatio + (cx - centroid.x) * (scaleRatio - 1f)
                            val targetY = (offsetY + panChange.y) * scaleRatio + (cy - centroid.y) * (scaleRatio - 1f)
                            offsetX = if (nextScale <= 1.02f) 0f else clampX(targetX, nextScale)
                            offsetY = if (nextScale <= 1.02f) 0f else clampY(targetY, nextScale)
                            currentScale = nextScale
                            for (i in event.changes.indices) {
                                val c = event.changes[i]
                                if (pointerCount >= 2 || c.positionChanged()) c.consume()
                            }
                        } else if (currentScale > 1.02f && panChange != Offset.Zero) {
                            val s = currentScale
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
                                offsetX = clampX(offsetX + panChange.x, s)
                                offsetY = clampY(offsetY + panChange.y, s)
                                for (i in event.changes.indices) {
                                    val c = event.changes[i]
                                    if (c.positionChanged()) c.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(galleryId, page.index, edgeTapZonesEnabled, inVerticalList) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        zoomAnimJobHolder[0]?.cancel()
                        zoomAnimJobHolder[0] = scope.launch {
                            val start = currentScale
                            if (start > 1.25f) {
                                offsetX = 0f
                                offsetY = 0f
                                animate(
                                    initialValue = start,
                                    targetValue = 1f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                ) { value, _ ->
                                    currentScale = value
                                }
                            } else {
                                val target = 2.4f
                                val cx = viewportSize.width / 2f
                                val cy = viewportSize.height / 2f
                                val nx = (cx - tapOffset.x) * (target - 1f)
                                val ny = (cy - tapOffset.y) * (target - 1f)
                                offsetX = clampX(nx, target)
                                offsetY = clampY(ny, target)
                                animate(
                                    initialValue = start,
                                    targetValue = target,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                ) { value, _ ->
                                    currentScale = value
                                }
                            }
                        }
                    },
                    onLongPress = {
                        if (!longPressDisqualified.get()) {
                            val isReady = decodedTallStrip != null || imageState is AsyncImagePainter.State.Success
                            val isFailed = decodedTallStrip == null && imageState is AsyncImagePainter.State.Error
                            currentOnLongPressPage(isReady, isFailed)
                        }
                    },
                    onTap = { tapOffset ->
                        val w = viewportSize.width.toFloat().coerceAtLeast(1f)
                        val relX = tapOffset.x / w
                        if (edgeTapZonesEnabled && currentScale <= 1.05f && !inVerticalList) {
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
            },
        contentAlignment = Alignment.Center
    ) {
        val activeStrip = decodedTallStrip
        if (activeStrip != null && activeStrip.tiles.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = currentScale
                        scaleX = s
                        scaleY = s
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
        } else if (localTallCheckDone) {
            AsyncImage(
                model = request,
                contentDescription = "Page ${page.index + 1}",
                contentScale = if (webtoonMode) ContentScale.FillWidth else ContentScale.Fit,
                onState = { state ->
                    imageState = state
                    if (inVerticalList && state is AsyncImagePainter.State.Success) {
                        val intrinsic = state.painter.intrinsicSize
                        if (intrinsic.width > 0f && intrinsic.height > 0f && page.width <= 0) {
                            val measured = (intrinsic.width / intrinsic.height).coerceIn(minAspectRatio, 3.0f)
                            if (abs(measured - resolvedRatio) > 0.03f) {
                                resolvedRatio = measured
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = currentScale
                        scaleX = s
                        scaleY = s
                        translationX = offsetX
                        translationY = offsetY
                    }
            )
        }

        if (activeStrip == null && (!localTallCheckDone || imageState is AsyncImagePainter.State.Loading || imageState is AsyncImagePainter.State.Empty)) {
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
