package com.kana.meta.ui.screens.reader

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import kotlin.math.roundToInt

@Composable
fun FluentReaderScrubber(
    currentPageOneBased: Int,
    totalPages: Int,
    useRtl: Boolean,
    onScrubStart: () -> Unit,
    onPagePreview: (Int) -> Unit,
    onScrubEnd: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val clampedPage = currentPageOneBased.coerceIn(1, safeTotal)

    var widthPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val thumbDiameter by animateDpAsState(
        targetValue = if (dragging) 20.dp else 16.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "scrubberThumbSize"
    )

    val externalFraction = if (safeTotal <= 1) {
        0f
    } else {
        (clampedPage - 1).toFloat() / (safeTotal - 1).toFloat()
    }

    val horizontalPadPx = with(density) { 12.dp.toPx() }
    val trackHeightPx = with(density) { 4.dp.toPx() }

    fun xToFraction(x: Float): Float {
        val usable = (widthPx - horizontalPadPx * 2f).coerceAtLeast(1f)
        val raw = ((x - horizontalPadPx) / usable).coerceIn(0f, 1f)
        return if (useRtl) 1f - raw else raw
    }

    fun fractionToPage(frac: Float): Int {
        if (safeTotal <= 1) return 1
        return (1 + (frac.coerceIn(0f, 1f) * (safeTotal - 1)).roundToInt()).coerceIn(1, safeTotal)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .semantics {
                stateDescription = "Page $clampedPage of $safeTotal"
            }
            .onSizeChanged { sz ->
                if (sz.width != widthPx) widthPx = sz.width
            }
            .pointerInput(safeTotal, useRtl, widthPx) {
                if (safeTotal <= 1 || widthPx <= 0) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    onScrubStart()
                    var lastPage = fractionToPage(xToFraction(down.position.x))
                    dragFraction = xToFraction(down.position.x)
                    onPagePreview(lastPage)
                    down.consume()

                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            val frac = xToFraction(change.position.x)
                            dragFraction = frac
                            val nextPage = fractionToPage(frac)
                            if (nextPage != lastPage) {
                                lastPage = nextPage
                                onPagePreview(nextPage)
                            }
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })

                    dragging = false
                    onScrubEnd(lastPage)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            val cy = size.height / 2f
            val startX = horizontalPadPx
            val endX = (size.width - horizontalPadPx).coerceAtLeast(startX + 1f)
            val trackW = endX - startX
            val radius = trackHeightPx / 2f
            val corner = CornerRadius(radius, radius)

            drawRoundRect(
                color = fluent.borderStrong,
                topLeft = Offset(startX, cy - radius),
                size = Size(trackW, trackHeightPx),
                cornerRadius = corner
            )

            val displayFraction = (if (dragging) dragFraction else externalFraction).coerceIn(0f, 1f)
            val visualXFraction = if (useRtl) 1f - displayFraction else displayFraction
            val thumbX = startX + trackW * visualXFraction
            val activeLeft = if (useRtl) thumbX else startX
            val activeWidth = if (useRtl) (endX - thumbX) else (thumbX - startX)
            if (activeWidth > 0.5f) {
                drawRoundRect(
                    color = fluent.accent,
                    topLeft = Offset(activeLeft, cy - radius),
                    size = Size(activeWidth, trackHeightPx),
                    cornerRadius = corner
                )
            }

            val thumbRadius = thumbDiameter.toPx() / 2f
            if (dragging) {
                drawCircle(
                    color = fluent.accent.copy(alpha = 0.24f),
                    radius = thumbRadius + 6.dp.toPx(),
                    center = Offset(thumbX, cy)
                )
            } else {
                drawCircle(
                    color = fluent.accent.copy(alpha = 0.14f),
                    radius = thumbRadius + 3.dp.toPx(),
                    center = Offset(thumbX, cy)
                )
            }
            drawCircle(
                color = fluent.onAccent,
                radius = thumbRadius + 1.2.dp.toPx(),
                center = Offset(thumbX, cy)
            )
            drawCircle(
                color = fluent.accent,
                radius = thumbRadius,
                center = Offset(thumbX, cy)
            )
        }
    }
}
