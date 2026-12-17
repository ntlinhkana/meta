package com.kana.meta.ui.screens.reader

import android.os.SystemClock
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.kana.meta.ui.theme.LocalFluentColors
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun FluentReaderScrubber(
    currentPageOneBased: Int,
    totalPages: Int,
    useRtl: Boolean,
    onScrubStart: () -> Unit,
    onPagePreview: (Int) -> Unit,
    onScrubEnd: (Int) -> Unit,
    modifier: Modifier = Modifier,
    bookmarkedPageOneBased: Int = 0,
    pinnedPageOneBased: Int = 0,
    checkpointPagesOneBased: List<Int> = emptyList(),
    namedBookmarkPagesOneBased: List<Int> = emptyList(),
    onFineScrubScaleChanged: ((Float) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val clampedPage = currentPageOneBased.coerceIn(1, safeTotal)

    val currentOnScrubStart by rememberUpdatedState(onScrubStart)
    val currentOnPagePreview by rememberUpdatedState(onPagePreview)
    val currentOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val currentOnFineScaleChanged by rememberUpdatedState(onFineScrubScaleChanged)
    val currentBookmarkedPage by rememberUpdatedState(bookmarkedPageOneBased)
    val currentPinnedPage by rememberUpdatedState(pinnedPageOneBased)
    val currentCheckpointPages by rememberUpdatedState(checkpointPagesOneBased)
    val currentNamedBookmarkPages by rememberUpdatedState(namedBookmarkPagesOneBased)

    val widthPxState = remember { mutableIntStateOf(0) }
    val heightPxState = remember { mutableIntStateOf(0) }
    val draggingState = remember { mutableStateOf(false) }
    val dragFractionState = remember { mutableFloatStateOf(0f) }

    val thumbDiameterState = animateDpAsState(
        targetValue = if (draggingState.value) 20.dp else 16.dp,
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
    val halfSensitivityVerticalPx = with(density) { 42.dp.toPx() }
    val quarterSensitivityVerticalPx = with(density) { 96.dp.toPx() }

    fun xToFraction(x: Float): Float {
        val usable = (widthPxState.intValue - horizontalPadPx * 2f).coerceAtLeast(1f)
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
                if (sz.width != widthPxState.intValue) widthPxState.intValue = sz.width
                if (sz.height != heightPxState.intValue) heightPxState.intValue = sz.height
            }
            .pointerInput(safeTotal, useRtl) {
                if (safeTotal <= 1) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (widthPxState.intValue <= 0) return@awaitEachGesture
                    draggingState.value = true
                    currentOnScrubStart()
                    currentOnFineScaleChanged?.invoke(1f)
                    val usable = (widthPxState.intValue - horizontalPadPx * 2f).coerceAtLeast(1f)
                    val centerY = (heightPxState.intValue.takeIf { it > 0 } ?: 44).toFloat() * 0.5f
                    var currentFrac = xToFraction(down.position.x)
                    var prevX = down.position.x
                    var lastScale = 1f
                    var lastPage = fractionToPage(currentFrac)
                    var lastHapticUptimeMs = 0L

                    fun triggerRateLimitedHaptic(type: HapticFeedbackType) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastHapticUptimeMs >= 40L) {
                            lastHapticUptimeMs = now
                            haptic.performHapticFeedback(type)
                        }
                    }

                    fun crossedPinOrBookmark(fromPage: Int, toPage: Int): Boolean {
                        if (fromPage == toPage) return false
                        val lo = minOf(fromPage, toPage)
                        val hi = maxOf(fromPage, toPage)
                        fun hitsMarker(marker: Int): Boolean {
                            return marker in 1..safeTotal && marker != fromPage && marker in lo..hi
                        }
                        if (hitsMarker(currentPinnedPage) || hitsMarker(currentBookmarkedPage)) return true
                        val named = currentNamedBookmarkPages
                        for (i in named.indices) {
                            if (hitsMarker(named[i])) return true
                        }
                        val checkpoints = currentCheckpointPages
                        for (i in checkpoints.indices) {
                            if (hitsMarker(checkpoints[i])) return true
                        }
                        return false
                    }

                    dragFractionState.floatValue = currentFrac
                    currentOnPagePreview(lastPage)
                    down.consume()

                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            val absDy = abs(change.position.y - centerY)
                            val scale = when {
                                absDy >= quarterSensitivityVerticalPx -> 0.25f
                                absDy >= halfSensitivityVerticalPx -> 0.50f
                                else -> 1.0f
                            }
                            if (scale != lastScale) {
                                lastScale = scale
                                currentOnFineScaleChanged?.invoke(scale)
                                triggerRateLimitedHaptic(HapticFeedbackType.TextHandleMove)
                            }
                            val dx = change.position.x - prevX
                            prevX = change.position.x
                            val dirSign = if (useRtl) -1f else 1f
                            val nextFrac = (currentFrac + (dx / usable) * dirSign * scale).coerceIn(0f, 1f)
                            currentFrac = nextFrac
                            dragFractionState.floatValue = nextFrac
                            val nextPage = fractionToPage(nextFrac)
                            if (nextPage != lastPage) {
                                val prevPage = lastPage
                                lastPage = nextPage
                                currentOnPagePreview(nextPage)
                                if (crossedPinOrBookmark(prevPage, nextPage)) {
                                    triggerRateLimitedHaptic(HapticFeedbackType.LongPress)
                                }
                            }
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })

                    draggingState.value = false
                    currentOnFineScaleChanged?.invoke(1f)
                    currentOnScrubEnd(lastPage)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
        ) {
            val isDragging = draggingState.value
            val displayFraction = (if (isDragging) dragFractionState.floatValue else externalFraction).coerceIn(0f, 1f)
            val visualXFraction = if (useRtl) 1f - displayFraction else displayFraction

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

            if (safeTotal > 1) {
                val denom = (safeTotal - 1).toFloat()
                val tickHalfH = 4.5.dp.toPx()
                val tickW = 2.dp.toPx()
                for (i in checkpointPagesOneBased.indices) {
                    val cp = checkpointPagesOneBased[i]
                    if (cp in 1..safeTotal && cp != pinnedPageOneBased) {
                        val rawF = (cp - 1).toFloat() / denom
                        val visF = if (useRtl) 1f - rawF else rawF
                        val tx = startX + trackW * visF
                        drawRoundRect(
                            color = fluent.textSecondary.copy(alpha = 0.55f),
                            topLeft = Offset(tx - tickW * 0.5f, cy - tickHalfH),
                            size = Size(tickW, tickHalfH * 2f),
                            cornerRadius = CornerRadius(tickW * 0.5f, tickW * 0.5f)
                        )
                    }
                }
                for (i in namedBookmarkPagesOneBased.indices) {
                    val bmPage = namedBookmarkPagesOneBased[i]
                    if (bmPage in 1..safeTotal) {
                        val rawF = (bmPage - 1).toFloat() / denom
                        val visF = if (useRtl) 1f - rawF else rawF
                        val mx = startX + trackW * visF
                        val markW = 2.6.dp.toPx()
                        val markHalfH = 5.8.dp.toPx()
                        drawRoundRect(
                            color = fluent.accent,
                            topLeft = Offset(mx - markW * 0.5f, cy - markHalfH),
                            size = Size(markW, markHalfH * 2f),
                            cornerRadius = CornerRadius(markW * 0.5f, markW * 0.5f)
                        )
                    }
                }
                if (bookmarkedPageOneBased in 1..safeTotal && bookmarkedPageOneBased != clampedPage) {
                    val rawF = (bookmarkedPageOneBased - 1).toFloat() / denom
                    val visF = if (useRtl) 1f - rawF else rawF
                    val bx = startX + trackW * visF
                    drawCircle(
                        color = fluent.accent.copy(alpha = 0.80f),
                        radius = 3.2.dp.toPx(),
                        center = Offset(bx, cy - 7.5.dp.toPx())
                    )
                }
                if (pinnedPageOneBased in 1..safeTotal) {
                    val rawF = (pinnedPageOneBased - 1).toFloat() / denom
                    val visF = if (useRtl) 1f - rawF else rawF
                    val px = startX + trackW * visF
                    val pinW = 3.dp.toPx()
                    val pinHalfH = 6.5.dp.toPx()
                    drawRoundRect(
                        color = fluent.warning,
                        topLeft = Offset(px - pinW * 0.5f, cy - pinHalfH),
                        size = Size(pinW, pinHalfH * 2f),
                        cornerRadius = CornerRadius(pinW * 0.5f, pinW * 0.5f)
                    )
                }
            }

            val thumbRadius = thumbDiameterState.value.toPx() / 2f
            if (isDragging) {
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
