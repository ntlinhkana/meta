package com.kana.meta.ui.screens.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.kana.meta.platform.PlatformTime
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
    onFineScrubTierChanged: (Float) -> Unit = {}
) {
    val fluent = LocalFluentColors.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val safeTotal = totalPages.coerceAtLeast(1)
    val clampedCurrent = currentPageOneBased.coerceIn(1, safeTotal)

    var trackWidthPx by remember { mutableStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    var lastHapticPage by remember { mutableStateOf(clampedCurrent) }
    var lastHapticTimeMs by remember { mutableStateOf(0L) }
    var lastPreviewDispatchMs by remember { mutableStateOf(0L) }

    val latestSafeTotal by rememberUpdatedState(safeTotal)
    val latestUseRtl by rememberUpdatedState(useRtl)
    val latestClampedCurrent by rememberUpdatedState(clampedCurrent)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnPreview by rememberUpdatedState(onPagePreview)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)
    val latestOnFineTier by rememberUpdatedState(onFineScrubTierChanged)

    val padPx = with(density) { 14.dp.toPx() }
    val halfGearPx = with(density) { 42.dp.toPx() }
    val quarterGearPx = with(density) { 96.dp.toPx() }

    fun pageToFraction(page: Int, total: Int, rtl: Boolean): Float {
        if (total <= 1) return if (rtl) 1f else 0f
        val norm = (page - 1).toFloat() / (total - 1).toFloat()
        return if (rtl) (1f - norm).coerceIn(0f, 1f) else norm.coerceIn(0f, 1f)
    }

    fun fractionToPage(frac: Float, total: Int, rtl: Boolean): Int {
        if (total <= 1) return 1
        val logical = if (rtl) (1f - frac).coerceIn(0f, 1f) else frac.coerceIn(0f, 1f)
        return (1 + (logical * (total - 1)).roundToInt()).coerceIn(1, total)
    }

    val activeFraction = if (isDragging) {
        dragFraction
    } else {
        pageToFraction(clampedCurrent, safeTotal, useRtl)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .semantics {
                stateDescription = "Page $clampedCurrent of $safeTotal"
            }
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val usableWidth = (trackWidthPx - padPx * 2f).coerceAtLeast(1f)
                    val initialFrac = ((down.position.x - padPx) / usableWidth).coerceIn(0f, 1f)
                    var currentFrac = initialFrac
                    var lastX = down.position.x
                    val downY = down.position.y
                    var lastSpeedRatio = 1f

                    isDragging = true
                    dragFraction = currentFrac
                    latestOnStart()
                    latestOnFineTier(1f)

                    val startPage = fractionToPage(currentFrac, latestSafeTotal, latestUseRtl)
                    if (startPage != latestClampedCurrent) {
                        latestOnPreview(startPage)
                        val now = PlatformTime.elapsedRealtimeMillis()
                        lastPreviewDispatchMs = now
                        if (now - lastHapticTimeMs >= 40L) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            lastHapticTimeMs = now
                        }
                    }
                    lastHapticPage = startPage
                    down.consume()

                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                            ?: break

                        if (!pointer.pressed) {
                            val committedPage = fractionToPage(currentFrac, latestSafeTotal, latestUseRtl)
                            isDragging = false
                            latestOnFineTier(1f)
                            latestOnEnd(committedPage)
                            pointer.consume()
                            break
                        }

                        if (pointer.positionChanged()) {
                            val dx = pointer.position.x - lastX
                            lastX = pointer.position.x
                            val verticalDelta = abs(pointer.position.y - downY)
                            val speedRatio = when {
                                verticalDelta >= quarterGearPx -> 0.25f
                                verticalDelta >= halfGearPx -> 0.50f
                                else -> 1.0f
                            }
                            if (abs(speedRatio - lastSpeedRatio) > 0.01f) {
                                lastSpeedRatio = speedRatio
                                latestOnFineTier(speedRatio)
                            }
                            val fracDelta = (dx * speedRatio) / usableWidth
                            currentFrac = (currentFrac + fracDelta).coerceIn(0f, 1f)
                            dragFraction = currentFrac

                            val targetPage = fractionToPage(currentFrac, latestSafeTotal, latestUseRtl)
                            val now = PlatformTime.elapsedRealtimeMillis()
                            if (targetPage != lastHapticPage) {
                                if (now - lastHapticTimeMs >= 40L) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastHapticTimeMs = now
                                }
                                if (now - lastPreviewDispatchMs >= 32L) {
                                    latestOnPreview(targetPage)
                                    lastPreviewDispatchMs = now
                                }
                                lastHapticPage = targetPage
                            }
                            pointer.consume()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val trackBg = fluent.borderStrong.copy(alpha = 0.45f)
        val activeColor = fluent.accent
        val thumbCoreColor = fluent.accent
        val thumbHaloColor = fluent.accent.copy(alpha = if (isDragging) 0.28f else 0.16f)
        val checkpointColor = fluent.textSecondary.copy(alpha = 0.55f)
        val bookmarkTickColor = fluent.accent.copy(alpha = 0.90f)
        val pinColor = fluent.accent
        val thumbRingColor = fluent.surfaceElevated

        Canvas(modifier = Modifier.fillMaxSize()) {
            val usableW = (size.width - padPx * 2f).coerceAtLeast(1f)
            val centerY = size.height / 2f
            val trackH = if (isDragging) 5.dp.toPx() else 3.5.dp.toPx()
            val radius = trackH / 2f

            drawRoundRect(
                color = trackBg,
                topLeft = Offset(padPx, centerY - trackH / 2f),
                size = Size(usableW, trackH),
                cornerRadius = CornerRadius(radius, radius)
            )

            val fillStartX = if (useRtl) padPx + usableW * activeFraction else padPx
            val fillWidth = if (useRtl) {
                (usableW * (1f - activeFraction)).coerceAtLeast(0f)
            } else {
                (usableW * activeFraction).coerceAtLeast(0f)
            }

            if (fillWidth > 0.5f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(fillStartX, centerY - trackH / 2f),
                    size = Size(fillWidth, trackH),
                    cornerRadius = CornerRadius(radius, radius)
                )
            }

            for (cp in checkpointPagesOneBased) {
                if (cp !in 1..safeTotal) continue
                val cpX = padPx + usableW * pageToFraction(cp, safeTotal, useRtl)
                drawLine(
                    color = checkpointColor,
                    start = Offset(cpX, centerY - 5.dp.toPx()),
                    end = Offset(cpX, centerY + 5.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }

            for (nb in namedBookmarkPagesOneBased) {
                if (nb !in 1..safeTotal) continue
                val nbX = padPx + usableW * pageToFraction(nb, safeTotal, useRtl)
                drawCircle(
                    color = bookmarkTickColor,
                    radius = 2.5.dp.toPx(),
                    center = Offset(nbX, centerY - 8.dp.toPx())
                )
            }

            if (bookmarkedPageOneBased in 1..safeTotal) {
                val bmX = padPx + usableW * pageToFraction(bookmarkedPageOneBased, safeTotal, useRtl)
                drawLine(
                    color = bookmarkTickColor,
                    start = Offset(bmX, centerY - 7.5.dp.toPx()),
                    end = Offset(bmX, centerY + 7.5.dp.toPx()),
                    strokeWidth = 1.8.dp.toPx()
                )
            }

            if (pinnedPageOneBased in 1..safeTotal) {
                val pinX = padPx + usableW * pageToFraction(pinnedPageOneBased, safeTotal, useRtl)
                drawCircle(
                    color = pinColor,
                    radius = 3.dp.toPx(),
                    center = Offset(pinX, centerY + 8.dp.toPx())
                )
            }

            val thumbX = padPx + usableW * activeFraction
            val haloR = if (isDragging) 13.dp.toPx() else 9.dp.toPx()
            val thumbR = if (isDragging) 7.dp.toPx() else 5.5.dp.toPx()

            drawCircle(
                color = thumbHaloColor,
                radius = haloR,
                center = Offset(thumbX, centerY)
            )
            drawCircle(
                color = thumbCoreColor,
                radius = thumbR,
                center = Offset(thumbX, centerY)
            )
            drawCircle(
                color = thumbRingColor,
                radius = thumbR,
                center = Offset(thumbX, centerY),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
    }
}
