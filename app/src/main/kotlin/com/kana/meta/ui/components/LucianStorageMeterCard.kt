/* Lucian UX/UI Prompt #472 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#472 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.storage.StorageBreakdownSnapshot
import com.kana.meta.ui.theme.FluentColorTokens
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val TWO_GIB_BYTES: Long = 2L * 1024L * 1024L * 1024L
private const val ONE_KIB: Double = 1024.0
private const val ONE_MIB: Double = 1024.0 * 1024.0
private const val ONE_GIB: Double = 1024.0 * 1024.0 * 1024.0

private const val BAR_GROW_DURATION_MS = 950
private const val SEGMENT_STAGGER_MS = 90
private const val INITIAL_STAGGER_DELAY_MS = 120
private const val COUNT_UP_DURATION_MS = 1250
private const val LIVE_COUNT_UPDATE_DURATION_MS = 450
private const val LIVE_WIDTH_UPDATE_DURATION_MS = 420
private const val BAR_SWELL_DURATION_MS = 500
private const val BAR_DIM_DURATION_MS = 300
private const val HEADER_ROLL_DURATION_MS = 450
private const val HEADER_FADE_DURATION_MS = 220
private const val HEADER_TICK_DURATION_MS = 400
private const val LEGEND_DOT_DURATION_MS = 400
private const val LEGEND_COLOR_DURATION_MS = 200

private const val BAR_TRACK_HEIGHT_DP = 28f
private const val BAR_UNSELECTED_HEIGHT_DP = 12f
private const val BAR_SELECTED_HEIGHT_DP = 22f
private const val BAR_GAP_DP = 2f
private const val INNER_CORNER_DP = 3f
private const val OUTER_CORNER_DP = 6f
private const val MIN_META_SLIVER_DP = 6f
private const val MIN_DEVICE_SLIVER_DP = 5f
private const val UNSELECTED_DIM_ALPHA = 0.38f
private const val LEGEND_DOT_SELECTED_SCALE = 1.35f
private const val HEADER_ROLL_OFFSET_DP = 12f
private const val HEADER_TICK_OFFSET_DP = 5f
private const val STACKED_HEADER_WIDTH_DP = 260f
private const val STACKED_ACTIONS_WIDTH_DP = 280f
private const val STACKED_FONT_SCALE_THRESHOLD = 1.15f

private val MangaAmberLight = Color(0xFFF08A24)
private val MangaAmberDark = Color(0xFFFFB057)
private val DataTealLight = Color(0xFF14A895)
private val DataTealDark = Color(0xFF5FE0C8)

private val CardShape = RoundedCornerShape(16.dp)
private val LegendPillShape = RoundedCornerShape(10.dp)
private val ActionButtonShape = RoundedCornerShape(10.dp)
private val LowSpaceBannerShape = RoundedCornerShape(10.dp)

private val CubicEaseOutEasing: Easing = Easing { fraction ->
    val clamped = LucianMotionTokens.clampUnit(fraction)
    val inv = 1f - clamped
    1f - inv * inv * inv
}

private enum class StorageSegmentKind(val label: String) {
    MANGA("Manga"),
    CACHE("Cache"),
    DATA("Data"),
    OTHER("Other"),
    FREE("Free")
}

private const val CIRCLE_CUBIC_KAPPA: Float = 0.5522848f

@Immutable
private data class StorageSegmentModel(
    val kind: StorageSegmentKind,
    val bytes: Long,
    val color: Color,
    val isHollowDot: Boolean,
    val percent: Double
)

internal fun computeStorageSegmentWidthsDp(
    segmentBytes: List<Long>,
    usableWidthDp: Float,
    minMetaSliverDp: Float = MIN_META_SLIVER_DP,
    minDeviceSliverDp: Float = MIN_DEVICE_SLIVER_DP
): List<Float> {
    if (segmentBytes.isEmpty() || usableWidthDp <= 0f) {
        return List(segmentBytes.size) { 0f }
    }
    val safeBytes = segmentBytes.map { it.coerceAtLeast(0L) }
    val totalBytes = safeBytes.sum()
    if (totalBytes <= 0L) {
        return List(safeBytes.size) { index ->
            if (index == safeBytes.lastIndex) usableWidthDp else 0f
        }
    }

    val widths = FloatArray(safeBytes.size) { index ->
        val b = safeBytes[index]
        if (b > 0L) (b.toDouble() / totalBytes.toDouble() * usableWidthDp.toDouble()).toFloat() else 0f
    }
    val floors = FloatArray(safeBytes.size) { index ->
        if (safeBytes[index] <= 0L) {
            0f
        } else if (index <= 2) {
            minMetaSliverDp
        } else {
            minDeviceSliverDp
        }
    }

    val floorSum = floors.sum()
    if (floorSum > usableWidthDp && floorSum > 0f) {
        val scale = usableWidthDp / floorSum
        for (i in floors.indices) {
            floors[i] *= scale
        }
    }

    repeat(safeBytes.size) {
        var deficit = 0f
        for (i in widths.indices) {
            if (safeBytes[i] > 0L && widths[i] < floors[i]) {
                deficit += floors[i] - widths[i]
                widths[i] = floors[i]
            }
        }
        if (deficit <= 0.0001f) {
            return widths.toList()
        }

        val deviceSurplus = FloatArray(widths.size)
        var totalDeviceSurplus = 0f
        for (j in 3 until widths.size) {
            val s = (widths[j] - floors[j]).coerceAtLeast(0f)
            deviceSurplus[j] = s
            totalDeviceSurplus += s
        }
        if (totalDeviceSurplus > 0.0001f) {
            val takeFromDevice = min(deficit, totalDeviceSurplus)
            for (j in 3 until widths.size) {
                if (deviceSurplus[j] > 0f) {
                    widths[j] -= takeFromDevice * (deviceSurplus[j] / totalDeviceSurplus)
                }
            }
            deficit -= takeFromDevice
        }

        if (deficit > 0.0001f) {
            val metaSurplus = FloatArray(min(3, widths.size))
            var totalMetaSurplus = 0f
            for (j in metaSurplus.indices) {
                val s = (widths[j] - floors[j]).coerceAtLeast(0f)
                metaSurplus[j] = s
                totalMetaSurplus += s
            }
            if (totalMetaSurplus > 0.0001f) {
                val takeFromMeta = min(deficit, totalMetaSurplus)
                for (j in metaSurplus.indices) {
                    if (metaSurplus[j] > 0f) {
                        widths[j] -= takeFromMeta * (metaSurplus[j] / totalMetaSurplus)
                    }
                }
            }
        }
    }

    return widths.toList()
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float {
    val t = LucianMotionTokens.clampUnit(fraction)
    return start + (stop - start) * t
}

private fun formatCompactSize(bytes: Long, dropTrailingZeroGb: Boolean = false): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val kb = safe / ONE_KIB
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = safe / ONE_MIB
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = safe / ONE_GIB
    if (dropTrailingZeroGb) {
        val rounded = gb.roundToInt()
        if (gb >= 100.0 || abs(gb - rounded) < 0.05) {
            return "$rounded GB"
        }
    }
    return String.format(Locale.US, "%.1f GB", gb)
}

private fun formatCountUpInTargetUnit(displayedBytes: Long, targetBytes: Long): String {
    val safeDisplayed = displayedBytes.coerceAtLeast(0L)
    val safeTarget = targetBytes.coerceAtLeast(0L)
    return when {
        safeTarget >= ONE_GIB.toLong() -> String.format(Locale.US, "%.1f GB", safeDisplayed / ONE_GIB)
        safeTarget >= ONE_MIB.toLong() -> String.format(Locale.US, "%.1f MB", safeDisplayed / ONE_MIB)
        safeTarget >= 1024L -> String.format(Locale.US, "%.1f KB", safeDisplayed / ONE_KIB)
        else -> "$safeDisplayed B"
    }
}

private fun formatPercentLabel(bytes: Long, percent: Double): String {
    if (bytes <= 0L || percent <= 0.0) return "0%"
    if (percent < 0.1) return "<0.1%"
    if (percent < 10.0) return String.format(Locale.US, "%.1f%%", percent)
    return "${percent.roundToInt()}%"
}

private fun formatSpokenPercent(bytes: Long, percent: Double): String {
    if (bytes <= 0L || percent <= 0.0) return "0 percent"
    if (percent < 0.5) return "less than 1 percent"
    return "${percent.roundToInt()} percent"
}

private fun fillDrawnSpans(
    barWidthDp: Float,
    segmentBytes: List<Long>,
    capacityBytes: Long,
    animatedWidths: List<Animatable<Float, *>>,
    entranceProgress: List<Animatable<Float, *>>,
    outIndices: IntArray,
    outStartsDp: FloatArray,
    outEndsDp: FloatArray
): Int {
    if (barWidthDp <= 0f) return 0
    if (capacityBytes <= 0L) {
        outIndices[0] = 4
        outStartsDp[0] = 0f
        outEndsDp[0] = barWidthDp
        return 1
    }

    var count = 0
    var cursorDp = 0f

    for (i in 0..3) {
        if (segmentBytes[i] <= 0L) continue
        val w = (animatedWidths[i].value * entranceProgress[i].value).coerceAtLeast(0f)
        if (w < 0.5f) continue
        if (count > 0) {
            val scaledGap = BAR_GAP_DP * LucianMotionTokens.clampUnit(w / 3f)
            cursorDp += scaledGap
        }
        val end = (cursorDp + w).coerceAtMost(barWidthDp)
        if (end > cursorDp) {
            outIndices[count] = i
            outStartsDp[count] = cursorDp
            outEndsDp[count] = end
            count += 1
            cursorDp = end
        }
    }

    if (segmentBytes[4] > 0L) {
        val gapBeforeFree = if (count > 0) {
            val lastWidth = outEndsDp[count - 1] - outStartsDp[count - 1]
            BAR_GAP_DP * LucianMotionTokens.clampUnit(lastWidth / 3f)
        } else {
            0f
        }
        val freeStart = (cursorDp + gapBeforeFree).coerceAtMost(barWidthDp)
        val freeWidth = (barWidthDp - freeStart).coerceAtLeast(0f)
        if (freeWidth >= 0.5f) {
            outIndices[count] = 4
            outStartsDp[count] = freeStart
            outEndsDp[count] = barWidthDp
            count += 1
        }
    }

    return count
}

private fun addRoundedRectToPath(
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    leftRadius: Float,
    rightRadius: Float
) {
    val lr = leftRadius.coerceAtLeast(0f)
    val rr = rightRadius.coerceAtLeast(0f)
    val lk = lr * CIRCLE_CUBIC_KAPPA
    val rk = rr * CIRCLE_CUBIC_KAPPA
    path.reset()
    path.moveTo(left + lr, top)
    path.lineTo(right - rr, top)
    if (rr > 0f) {
        path.cubicTo(
            right - rr + rk,
            top,
            right,
            top + rr - rk,
            right,
            top + rr
        )
    }
    path.lineTo(right, bottom - rr)
    if (rr > 0f) {
        path.cubicTo(
            right,
            bottom - rr + rk,
            right - rr + rk,
            bottom,
            right - rr,
            bottom
        )
    }
    path.lineTo(left + lr, bottom)
    if (lr > 0f) {
        path.cubicTo(
            left + lr - lk,
            bottom,
            left,
            bottom - lr + lk,
            left,
            bottom - lr
        )
    }
    path.lineTo(left, top + lr)
    if (lr > 0f) {
        path.cubicTo(
            left,
            top + lr - lk,
            left + lr - lk,
            top,
            left + lr,
            top
        )
    }
    path.close()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianStorageMeterCard(
    breakdown: StorageBreakdownSnapshot,
    downloadedGalleryCount: Int,
    storageFoldersExpanded: Boolean,
    onClearCache: () -> Unit,
    onFreeUpSpace: () -> Unit,
    onToggleStorageFolders: () -> Unit,
    modifier: Modifier = Modifier,
    deviceFreeBytes: Long = 0L,
    deviceTotalBytes: Long = 0L,
    clearableCacheBytes: Long = breakdown.totalManagedCacheBytes,
    storageFoldersDropdownContent: (@Composable () -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val localDensity = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl

    val mangaBytes = breakdown.offlineLibraryBytes.coerceAtLeast(0L)
    val cacheBytes = clearableCacheBytes.coerceAtLeast(breakdown.totalManagedCacheBytes).coerceAtLeast(0L)
    val dataBytes = breakdown.databaseAndStateBytes.coerceAtLeast(0L)
    val metaTotalBytes = mangaBytes + cacheBytes + dataBytes
    val safeFreeBytes = deviceFreeBytes.coerceAtLeast(0L)
    val safeDeviceTotalBytes = deviceTotalBytes.coerceAtLeast(0L)
    val otherBytes = if (safeDeviceTotalBytes > 0L) {
        (safeDeviceTotalBytes - safeFreeBytes - metaTotalBytes).coerceAtLeast(0L)
    } else {
        0L
    }
    val capacityBytes = maxOf(safeDeviceTotalBytes, metaTotalBytes + safeFreeBytes)
    val usedTotalBytes = (capacityBytes - safeFreeBytes).coerceAtLeast(0L)
    val isLowSpace = safeFreeBytes in 1L until TWO_GIB_BYTES
    val hasData = capacityBytes > 0L

    val segmentBytes = remember(mangaBytes, cacheBytes, dataBytes, otherBytes, safeFreeBytes) {
        listOf(mangaBytes, cacheBytes, dataBytes, otherBytes, safeFreeBytes)
    }

    val segments = remember(segmentBytes, capacityBytes, fluent) {
        val mangaColor = if (fluent.isDark) MangaAmberDark else MangaAmberLight
        val cacheColor = fluent.accent
        val dataColor = if (fluent.isDark) DataTealDark else DataTealLight
        val otherColor = fluent.textTertiary.copy(alpha = 0.72f)
        val freeColor = fluent.textPrimary.copy(alpha = if (fluent.isDark) 0.11f else 0.08f)
        val colors = listOf(mangaColor, cacheColor, dataColor, otherColor, freeColor)
        StorageSegmentKind.entries.mapIndexed { idx, kind ->
            val bytes = segmentBytes[idx]
            val pct = if (capacityBytes > 0L) (bytes.toDouble() / capacityBytes.toDouble()) * 100.0 else 0.0
            StorageSegmentModel(
                kind = kind,
                bytes = bytes,
                color = colors[idx],
                isHollowDot = kind == StorageSegmentKind.FREE,
                percent = pct
            )
        }
    }

    var selectedIndex by remember { mutableIntStateOf(-1) }
    var lastSelectedIndex by remember { mutableIntStateOf(0) }
    val tickOffsetDp = remember { Animatable(0f) }

    val toggleSegment: (Int) -> Unit = { index ->
        if (index in segments.indices) {
            val previous = selectedIndex
            val next = if (previous == index) -1 else index
            selectedIndex = next
            if (next >= 0) {
                lastSelectedIndex = next
            }
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val latestToggleSegment by rememberUpdatedState(toggleSegment)

    var previousSelectedForTick by remember { mutableIntStateOf(-1) }
    LaunchedEffect(selectedIndex, reduceMotion) {
        val prev = previousSelectedForTick
        previousSelectedForTick = selectedIndex
        if (!reduceMotion && prev >= 0 && selectedIndex >= 0 && prev != selectedIndex) {
            tickOffsetDp.snapTo(HEADER_TICK_OFFSET_DP)
            tickOffsetDp.animateTo(
                targetValue = 0f,
                animationSpec = tween(
                    durationMillis = HEADER_TICK_DURATION_MS,
                    easing = LucianMotionTokens.Overshoot16
                )
            )
        } else {
            tickOffsetDp.snapTo(0f)
        }
    }

    val entranceProgress = remember {
        List(StorageSegmentKind.entries.size) { Animatable(if (reduceMotion) 1f else 0f) }
    }
    var entranceStarted by remember { mutableStateOf(reduceMotion) }

    LaunchedEffect(hasData, reduceMotion) {
        if (reduceMotion) {
            entranceStarted = true
            entranceProgress.forEach { it.snapTo(1f) }
        } else if (hasData && !entranceStarted) {
            entranceStarted = true
            entranceProgress.forEachIndexed { index, anim ->
                launch {
                    anim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = BAR_GROW_DURATION_MS,
                            delayMillis = INITIAL_STAGGER_DELAY_MS + index * SEGMENT_STAGGER_MS,
                            easing = LucianMotionTokens.BarGrowEase
                        )
                    )
                }
            }
        }
    }

    val headerTargetBytes = if (safeDeviceTotalBytes > 0L) usedTotalBytes else metaTotalBytes
    var countFromBytes by remember { mutableLongStateOf(0L) }
    var countToBytes by remember { mutableLongStateOf(headerTargetBytes) }
    var completedInitialCountUp by remember { mutableStateOf(reduceMotion) }
    val countProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(headerTargetBytes, hasData, reduceMotion) {
        if (!hasData) {
            countFromBytes = 0L
            countToBytes = 0L
            countProgress.snapTo(if (reduceMotion) 1f else 0f)
            return@LaunchedEffect
        }
        if (reduceMotion) {
            countFromBytes = headerTargetBytes
            countToBytes = headerTargetBytes
            countProgress.snapTo(1f)
            completedInitialCountUp = true
            return@LaunchedEffect
        }
        val currentDisplayed = if (!completedInitialCountUp && countProgress.value <= 0.001f) {
            0L
        } else {
            val t = LucianMotionTokens.clampUnit(countProgress.value).toDouble()
            (countFromBytes + (countToBytes - countFromBytes) * t).roundToLong()
        }
        countFromBytes = currentDisplayed
        countToBytes = headerTargetBytes
        countProgress.snapTo(0f)
        val isInitialSweep = !completedInitialCountUp
        countProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = if (isInitialSweep) COUNT_UP_DURATION_MS else LIVE_COUNT_UPDATE_DURATION_MS,
                delayMillis = if (isInitialSweep) INITIAL_STAGGER_DELAY_MS else 0,
                easing = CubicEaseOutEasing
            )
        )
        completedInitialCountUp = true
    }

    val displayedHeaderBytes = if (!hasData) {
        0L
    } else {
        val t = LucianMotionTokens.clampUnit(countProgress.value).toDouble()
        (countFromBytes + (countToBytes - countFromBytes) * t).roundToLong()
    }

    val isHighlighted = selectedIndex >= 0
    val barHeightStates: List<State<Float>> = List(segments.size) { idx ->
        animateFloatAsState(
            targetValue = if (selectedIndex == idx) BAR_SELECTED_HEIGHT_DP else BAR_UNSELECTED_HEIGHT_DP,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = BAR_SWELL_DURATION_MS,
                easing = LucianMotionTokens.Overshoot18,
                reduceMotion = reduceMotion
            ),
            label = "storageBarHeight_$idx"
        )
    }
    val barAlphaStates: List<State<Float>> = List(segments.size) { idx ->
        animateFloatAsState(
            targetValue = if (!isHighlighted || selectedIndex == idx) 1f else UNSELECTED_DIM_ALPHA,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = BAR_DIM_DURATION_MS,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "storageBarAlpha_$idx"
        )
    }
    val barCornerStates: List<State<Float>> = List(segments.size) { idx ->
        animateFloatAsState(
            targetValue = if (selectedIndex == idx) 1f else 0f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = BAR_DIM_DURATION_MS,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            ),
            label = "storageBarCorner_$idx"
        )
    }

    val drawSpanIndices = remember { IntArray(StorageSegmentKind.entries.size) }
    val drawSpanStartsDp = remember { FloatArray(StorageSegmentKind.entries.size) }
    val drawSpanEndsDp = remember { FloatArray(StorageSegmentKind.entries.size) }
    val tapSpanIndices = remember { IntArray(StorageSegmentKind.entries.size) }
    val tapSpanStartsDp = remember { FloatArray(StorageSegmentKind.entries.size) }
    val tapSpanEndsDp = remember { FloatArray(StorageSegmentKind.entries.size) }
    val headerClearInteraction = remember { MutableInteractionSource() }
    val galleryLabel = when (downloadedGalleryCount) {
        0 -> "No downloaded galleries"
        1 -> "1 downloaded gallery"
        else -> "$downloadedGalleryCount downloaded galleries"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CardShape,
        color = fluent.sunken,
        border = BorderStroke(1.dp, if (isLowSpace) fluent.warning else fluent.border)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            val contentWidthDp = maxWidth.value.coerceAtLeast(1f)
            val stackHeader = localDensity.fontScale > STACKED_FONT_SCALE_THRESHOLD || contentWidthDp < STACKED_HEADER_WIDTH_DP
            val stackActions = localDensity.fontScale > STACKED_FONT_SCALE_THRESHOLD || contentWidthDp < STACKED_ACTIONS_WIDTH_DP

            val activeSegmentCount = remember(segmentBytes, capacityBytes) {
                if (capacityBytes <= 0L) 1 else segmentBytes.count { it > 0L }.coerceAtLeast(1)
            }
            val totalGapDp = BAR_GAP_DP * (activeSegmentCount - 1).coerceAtLeast(0)
            val usableBarWidthDp = (contentWidthDp - totalGapDp).coerceAtLeast(1f)
            val targetWidthsDp = remember(segmentBytes, usableBarWidthDp) {
                computeStorageSegmentWidthsDp(
                    segmentBytes = segmentBytes,
                    usableWidthDp = usableBarWidthDp
                )
            }

            val animatedTargetWidths = remember {
                List(StorageSegmentKind.entries.size) { index -> Animatable(targetWidthsDp[index]) }
            }

            LaunchedEffect(targetWidthsDp, hasData, reduceMotion) {
                val entranceStillAtZero = !reduceMotion && entranceProgress.all { it.value <= 0.01f }
                val shouldSnap = reduceMotion || !hasData || entranceStillAtZero
                if (shouldSnap) {
                    animatedTargetWidths.forEachIndexed { idx, anim ->
                        anim.snapTo(targetWidthsDp[idx])
                    }
                } else {
                    animatedTargetWidths.forEachIndexed { idx, anim ->
                        launch {
                            anim.animateTo(
                                targetValue = targetWidthsDp[idx],
                                animationSpec = tween(
                                    durationMillis = LIVE_WIDTH_UPDATE_DURATION_MS,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val activeDetailSegment = segments[lastSelectedIndex.coerceIn(0, segments.lastIndex)]
                val headerClickModifier = if (isHighlighted) {
                    Modifier.clickable(
                        interactionSource = headerClearInteraction,
                        indication = null
                    ) {
                        selectedIndex = -1
                    }
                } else {
                    Modifier
                }

                if (stackHeader) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(headerClickModifier),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Storage",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        StorageHeaderUsageSwitcher(
                            isHighlighted = isHighlighted,
                            displayedHeaderBytes = displayedHeaderBytes,
                            headerTargetBytes = headerTargetBytes,
                            deviceTotalBytes = safeDeviceTotalBytes,
                            deviceFreeBytes = safeFreeBytes,
                            selectedSegment = activeDetailSegment,
                            tickOffsetDpState = tickOffsetDp.asState(),
                            alignEnd = false,
                            fluent = fluent,
                            reduceMotion = reduceMotion,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(headerClickModifier),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Storage",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = fluent.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        StorageHeaderUsageSwitcher(
                            isHighlighted = isHighlighted,
                            displayedHeaderBytes = displayedHeaderBytes,
                            headerTargetBytes = headerTargetBytes,
                            deviceTotalBytes = safeDeviceTotalBytes,
                            deviceFreeBytes = safeFreeBytes,
                            selectedSegment = activeDetailSegment,
                            tickOffsetDpState = tickOffsetDp.asState(),
                            alignEnd = true,
                            fluent = fluent,
                            reduceMotion = reduceMotion,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                val latestSegments = rememberUpdatedState(segments)
                val latestSegmentBytes = rememberUpdatedState(segmentBytes)
                val latestCapacityBytes = rememberUpdatedState(capacityBytes)
                val latestSelectedIndex = rememberUpdatedState(selectedIndex)
                val latestFluent = rememberUpdatedState(fluent)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clearAndSetSemantics {}
                        .pointerInput(segmentBytes, capacityBytes, contentWidthDp, isRtl) {
                            detectTapGestures { tapOffset ->
                                val spanCount = fillDrawnSpans(
                                    barWidthDp = contentWidthDp,
                                    segmentBytes = segmentBytes,
                                    capacityBytes = capacityBytes,
                                    animatedWidths = animatedTargetWidths,
                                    entranceProgress = entranceProgress,
                                    outIndices = tapSpanIndices,
                                    outStartsDp = tapSpanStartsDp,
                                    outEndsDp = tapSpanEndsDp
                                )
                                if (spanCount <= 0) return@detectTapGestures
                                val logicalX = if (isRtl) size.width - tapOffset.x else tapOffset.x
                                val tapDp = logicalX / localDensity.density
                                var hitSegmentIndex = -1
                                var bestDist = Float.MAX_VALUE
                                for (p in 0 until spanCount) {
                                    val s = tapSpanStartsDp[p]
                                    val e = tapSpanEndsDp[p]
                                    if (tapDp in s..e) {
                                        hitSegmentIndex = tapSpanIndices[p]
                                        break
                                    }
                                    val dist = min(abs(tapDp - s), abs(tapDp - e))
                                    if (dist < bestDist) {
                                        bestDist = dist
                                        hitSegmentIndex = tapSpanIndices[p]
                                    }
                                }
                                if (hitSegmentIndex >= 0) {
                                    latestToggleSegment(hitSegmentIndex)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(BAR_TRACK_HEIGHT_DP.dp)
                            .drawWithCache {
                                val cachedPath = Path()
                                val freeStroke = Stroke(width = 1.dp.toPx())
                                val innerPx = INNER_CORNER_DP.dp.toPx()
                                val outerPx = OUTER_CORNER_DP.dp.toPx()
                                val invDensity = 1f / density
                                val centerY = size.height * 0.5f

                                onDrawBehind {
                                    val segList = latestSegments.value
                                    val curBytes = latestSegmentBytes.value
                                    val curCapacity = latestCapacityBytes.value
                                    val curSelected = latestSelectedIndex.value
                                    val curFluent = latestFluent.value
                                    val freeStrokeColor = curFluent.textTertiary.copy(alpha = 0.45f)
                                    val selectedFreeColor = curFluent.textPrimary.copy(
                                        alpha = if (curFluent.isDark) 0.17f else 0.13f
                                    )
                                    val spanCount = fillDrawnSpans(
                                        barWidthDp = size.width * invDensity,
                                        segmentBytes = curBytes,
                                        capacityBytes = curCapacity,
                                        animatedWidths = animatedTargetWidths,
                                        entranceProgress = entranceProgress,
                                        outIndices = drawSpanIndices,
                                        outStartsDp = drawSpanStartsDp,
                                        outEndsDp = drawSpanEndsDp
                                    )

                                    for (pos in 0 until spanCount) {
                                        val segIdx = drawSpanIndices[pos]
                                        val seg = segList[segIdx]
                                        val startPx = drawSpanStartsDp[pos] * density
                                        val endPx = drawSpanEndsDp[pos] * density
                                        val leftPx = if (isRtl) size.width - endPx else startPx
                                        val rightPx = if (isRtl) size.width - startPx else endPx
                                        val segWidthPx = rightPx - leftPx
                                        if (segWidthPx < 0.5f) continue

                                        val clampedHeightDp = barHeightStates[segIdx].value
                                            .coerceIn(4f, BAR_TRACK_HEIGHT_DP - 2f)
                                        val heightPx = clampedHeightDp * density
                                        val topPx = centerY - heightPx * 0.5f
                                        val bottomPx = centerY + heightPx * 0.5f

                                        val isFirst = pos == 0
                                        val isLast = pos == spanCount - 1
                                        val cornerT = LucianMotionTokens.clampUnit(barCornerStates[segIdx].value)
                                        val logicalStartRadius = lerpFloat(
                                            start = if (isFirst) outerPx else innerPx,
                                            stop = outerPx,
                                            fraction = cornerT
                                        )
                                        val logicalEndRadius = lerpFloat(
                                            start = if (isLast) outerPx else innerPx,
                                            stop = outerPx,
                                            fraction = cornerT
                                        )
                                        val maxAllowedRadius = min(segWidthPx * 0.5f, heightPx * 0.5f)
                                        val leftRadius = min(
                                            if (isRtl) logicalEndRadius else logicalStartRadius,
                                            maxAllowedRadius
                                        )
                                        val rightRadius = min(
                                            if (isRtl) logicalStartRadius else logicalEndRadius,
                                            maxAllowedRadius
                                        )

                                        addRoundedRectToPath(
                                            path = cachedPath,
                                            left = leftPx,
                                            top = topPx,
                                            right = rightPx,
                                            bottom = bottomPx,
                                            leftRadius = leftRadius,
                                            rightRadius = rightRadius
                                        )

                                        val segAlpha = LucianMotionTokens.clampUnit(barAlphaStates[segIdx].value)
                                        val isSelectedFree = seg.kind == StorageSegmentKind.FREE && curSelected == segIdx
                                        val baseColor = if (isSelectedFree) selectedFreeColor else seg.color
                                        val drawAlpha = LucianMotionTokens.clampUnit(baseColor.alpha * segAlpha)
                                        drawPath(
                                            path = cachedPath,
                                            color = baseColor.copy(alpha = drawAlpha)
                                        )
                                        if (isSelectedFree) {
                                            drawPath(
                                                path = cachedPath,
                                                color = freeStrokeColor,
                                                style = freeStroke
                                            )
                                        }
                                    }
                                }
                            }
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    segments.forEachIndexed { idx, segment ->
                        StorageLegendPill(
                            segment = segment,
                            isSelected = selectedIndex == idx,
                            fluent = fluent,
                            reduceMotion = reduceMotion,
                            onClick = { toggleSegment(idx) }
                        )
                    }
                }

                Text(
                    text = "$galleryLabel · ${FormattingUtils.formatByteSize(metaTotalBytes)} in Meta",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = fluent.textSecondary
                )

                FluentExpandableSection(visible = isLowSpace) {
                    StorageLowSpaceBanner(
                        deviceFreeBytes = safeFreeBytes,
                        fluent = fluent
                    )
                }

                StorageActionButtons(
                    clearableCacheBytes = clearableCacheBytes,
                    downloadedGalleryCount = downloadedGalleryCount,
                    storageFoldersExpanded = storageFoldersExpanded,
                    stackPrimaryRow = stackActions,
                    isRtl = isRtl,
                    fluent = fluent,
                    reduceMotion = reduceMotion,
                    onClearCache = onClearCache,
                    onToggleStorageFolders = onToggleStorageFolders,
                    onFreeUpSpace = onFreeUpSpace,
                    storageFoldersDropdownContent = storageFoldersDropdownContent
                )
            }
        }
    }
}

@Composable
private fun StorageHeaderUsageSwitcher(
    isHighlighted: Boolean,
    displayedHeaderBytes: Long,
    headerTargetBytes: Long,
    deviceTotalBytes: Long,
    deviceFreeBytes: Long,
    selectedSegment: StorageSegmentModel,
    tickOffsetDpState: State<Float>,
    alignEnd: Boolean,
    fluent: FluentColorTokens,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val localDensity = LocalDensity.current
    val rollOffsetPx = with(localDensity) { HEADER_ROLL_OFFSET_DP.dp.toPx() }

    val overallTranslateYState = animateFloatAsState(
        targetValue = if (isHighlighted) -rollOffsetPx else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = HEADER_ROLL_DURATION_MS,
            easing = LucianMotionTokens.Overshoot15,
            reduceMotion = reduceMotion
        ),
        label = "storageOverallRollY"
    )
    val overallAlphaState = animateFloatAsState(
        targetValue = if (isHighlighted) 0f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = HEADER_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageOverallAlpha"
    )

    val detailTranslateYState = animateFloatAsState(
        targetValue = if (isHighlighted) 0f else rollOffsetPx,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = HEADER_ROLL_DURATION_MS,
            easing = LucianMotionTokens.Overshoot15,
            reduceMotion = reduceMotion
        ),
        label = "storageDetailRollY"
    )
    val detailAlphaState = animateFloatAsState(
        targetValue = if (isHighlighted) 1f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = HEADER_FADE_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageDetailAlpha"
    )

    val contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart
    val overallText = buildAnnotatedString {
        if (deviceTotalBytes > 0L) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = fluent.textPrimary)) {
                append(formatCountUpInTargetUnit(displayedHeaderBytes, headerTargetBytes))
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" of ${formatCompactSize(deviceTotalBytes, dropTrailingZeroGb = true)} used")
            }
        } else if (deviceFreeBytes > 0L) {
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append("Meta ")
            }
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = fluent.textPrimary)) {
                append(formatCountUpInTargetUnit(displayedHeaderBytes, headerTargetBytes))
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" · ${formatCompactSize(deviceFreeBytes)} free")
            }
        } else {
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append("Meta ")
            }
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = fluent.textPrimary)) {
                append(formatCountUpInTargetUnit(displayedHeaderBytes, headerTargetBytes))
            }
            withStyle(SpanStyle(color = fluent.textSecondary)) {
                append(" used")
            }
        }
    }

    val detailPercent = formatPercentLabel(selectedSegment.bytes, selectedSegment.percent)
    val detailSize = formatCompactSize(selectedSegment.bytes)
    val detailAnnotated = buildAnnotatedString {
        withStyle(SpanStyle(color = fluent.textSecondary)) {
            append("${selectedSegment.kind.label} · ")
        }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = fluent.textPrimary)) {
            append(detailSize)
        }
        withStyle(SpanStyle(color = fluent.textTertiary)) {
            append(" · $detailPercent")
        }
    }

    Box(
        modifier = modifier
            .heightIn(min = 24.dp)
            .clipToBounds()
            .padding(vertical = 2.dp),
        contentAlignment = contentAlignment
    ) {
        Text(
            text = overallText,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                translationY = overallTranslateYState.value
                alpha = LucianMotionTokens.clampUnit(overallAlphaState.value)
            }
        )

        Row(
            modifier = Modifier
                .clearAndSetSemantics {}
                .graphicsLayer {
                    translationY = detailTranslateYState.value + tickOffsetDpState.value.dp.toPx()
                    alpha = LucianMotionTokens.clampUnit(detailAlphaState.value)
                },
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StorageSegmentDot(
                color = selectedSegment.color,
                isHollow = selectedSegment.isHollowDot,
                ringColor = fluent.textSecondary
            )
            Text(
                text = detailAnnotated,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StorageLegendPill(
    segment: StorageSegmentModel,
    isSelected: Boolean,
    fluent: FluentColorTokens,
    reduceMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val chipBg by animateColorAsState(
        targetValue = if (isSelected) {
            if (fluent.isDark) fluent.surfaceElevated else fluent.surface
        } else {
            Color.Transparent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = LEGEND_COLOR_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageLegendBg_${segment.kind.name}"
    )
    val chipBorder by animateColorAsState(
        targetValue = if (isSelected) fluent.border else Color.Transparent,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = LEGEND_COLOR_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageLegendBorder_${segment.kind.name}"
    )
    val textColor by animateColorAsState(
        targetValue = if (isSelected) fluent.textPrimary else fluent.textSecondary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = LEGEND_COLOR_DURATION_MS,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageLegendText_${segment.kind.name}"
    )
    val dotScaleState = animateFloatAsState(
        targetValue = if (isSelected) LEGEND_DOT_SELECTED_SCALE else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = LEGEND_DOT_DURATION_MS,
            easing = LucianMotionTokens.Overshoot18,
            reduceMotion = reduceMotion
        ),
        label = "storageLegendDotScale_${segment.kind.name}"
    )

    val formattedBytes = formatCompactSize(segment.bytes)
    val spokenPercent = formatSpokenPercent(segment.bytes, segment.percent)
    val talkBackDescription = "${segment.kind.label}, $formattedBytes, $spokenPercent of storage"

    Row(
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(LegendPillShape)
            .background(chipBg)
            .border(1.dp, chipBorder, LegendPillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics(mergeDescendants = true) {
                selected = isSelected
                contentDescription = talkBackDescription
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StorageSegmentDot(
            color = segment.color,
            isHollow = segment.isHollowDot,
            ringColor = if (isSelected) fluent.textPrimary else fluent.textTertiary,
            scaleState = dotScaleState
        )
        Text(
            text = segment.kind.label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics {}
        )
    }
}

@Composable
private fun StorageSegmentDot(
    color: Color,
    isHollow: Boolean,
    ringColor: Color,
    modifier: Modifier = Modifier,
    scaleState: State<Float>? = null
) {
    val latestColor = rememberUpdatedState(color)
    val latestRingColor = rememberUpdatedState(ringColor)
    Spacer(
        modifier = modifier
            .size(8.dp)
            .graphicsLayer {
                val s = (scaleState?.value ?: 1f).coerceAtLeast(0.5f)
                scaleX = s
                scaleY = s
            }
            .drawWithCache {
                val strokePx = 1.5.dp.toPx()
                val hollowStroke = Stroke(width = strokePx)
                val hollowRadius = (size.minDimension - strokePx) * 0.5f
                onDrawBehind {
                    if (isHollow) {
                        drawCircle(
                            color = latestRingColor.value,
                            radius = hollowRadius,
                            style = hollowStroke
                        )
                    } else {
                        drawCircle(color = latestColor.value)
                    }
                }
            }
    )
}

@Composable
private fun StorageLowSpaceBanner(
    deviceFreeBytes: Long,
    fluent: FluentColorTokens,
    modifier: Modifier = Modifier
) {
    val bgAlpha = if (fluent.isDark) 0.14f else 0.10f
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = LowSpaceBannerShape,
        color = fluent.warning.copy(alpha = bgAlpha),
        border = BorderStroke(1.dp, fluent.warning.copy(alpha = 0.45f))
    ) {
        Text(
            text = "Low device storage (${FormattingUtils.formatByteSize(deviceFreeBytes)} free, < 2 GB). Clear cache or free space before large downloads.",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = fluent.warning,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun StorageActionButtons(
    clearableCacheBytes: Long,
    downloadedGalleryCount: Int,
    storageFoldersExpanded: Boolean,
    stackPrimaryRow: Boolean,
    isRtl: Boolean,
    fluent: FluentColorTokens,
    reduceMotion: Boolean,
    onClearCache: () -> Unit,
    onToggleStorageFolders: () -> Unit,
    onFreeUpSpace: () -> Unit,
    modifier: Modifier = Modifier,
    storageFoldersDropdownContent: (@Composable () -> Unit)? = null
) {
    val buttonPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    val clearCacheLabel = "Clear Cache (${FormattingUtils.formatByteSize(clearableCacheBytes)})"
    val foldersLabel = "Storage Folder"

    val chevronRotationState = animateFloatAsState(
        targetValue = if (storageFoldersExpanded) 180f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 300,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "storageFoldersChevronRotation"
    )
    val folderBorderColor by animateColorAsState(
        targetValue = if (storageFoldersExpanded) fluent.accent else fluent.borderStrong,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageFoldersBorder"
    )
    val folderContainerColor by animateColorAsState(
        targetValue = if (storageFoldersExpanded) {
            fluent.accentContainer.copy(alpha = if (fluent.isDark) 0.45f else 0.65f)
        } else {
            Color.Transparent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageFoldersContainer"
    )
    val folderContentColor by animateColorAsState(
        targetValue = if (storageFoldersExpanded) fluent.accent else fluent.textPrimary,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "storageFoldersContent"
    )

    val folderMenuFsm = rememberAnchoredMenuLifecycleState<Unit>()
    val folderProgress = remember { Animatable(if (storageFoldersExpanded) 1f else 0f) }
    val storageRevealEnterEase = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val storageRevealExitEase = remember { CubicBezierEasing(0.32f, 0f, 0.67f, 0f) }

    LaunchedEffect(storageFoldersExpanded, storageFoldersDropdownContent != null) {
        if (storageFoldersExpanded && storageFoldersDropdownContent != null) {
            folderMenuFsm.open(Unit)
        } else if (folderMenuFsm.isMounted) {
            folderMenuFsm.requestClose()
        }
    }

    LaunchedEffect(folderMenuFsm.phase, folderMenuFsm.generation, reduceMotion) {
        val phase = folderMenuFsm.phase
        val gen = folderMenuFsm.generation
        when (phase) {
            AnchoredMenuPhase.ENTERING -> {
                if (reduceMotion) {
                    folderProgress.snapTo(1f)
                } else {
                    folderProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = 280,
                            easing = storageRevealEnterEase
                        )
                    )
                }
                folderMenuFsm.markEntered(gen)
            }
            AnchoredMenuPhase.EXITING -> {
                if (reduceMotion) {
                    folderProgress.snapTo(0f)
                } else {
                    folderProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 210,
                            easing = storageRevealExitEase
                        )
                    )
                }
                folderMenuFsm.markClosed(gen)
            }
            AnchoredMenuPhase.CLOSED -> {
                if (folderProgress.value != 0f) {
                    folderProgress.snapTo(0f)
                }
            }
            AnchoredMenuPhase.MEASURING, AnchoredMenuPhase.OPEN -> Unit
        }
    }

    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        if (stackPrimaryRow) {
            Button(
                onClick = onClearCache,
                modifier = Modifier.fillMaxWidth(),
                shape = ActionButtonShape,
                contentPadding = buttonPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text(
                    text = clearCacheLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onToggleStorageFolders,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        stateDescription = if (storageFoldersExpanded) "Expanded" else "Collapsed"
                    },
                shape = ActionButtonShape,
                contentPadding = buttonPadding,
                border = BorderStroke(1.dp, folderBorderColor),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = folderContainerColor,
                    contentColor = folderContentColor
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = foldersLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    StorageFolderChevron(
                        tint = folderContentColor,
                        rotationDegreesState = chevronRotationState
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onClearCache,
                    modifier = Modifier.weight(1f),
                    shape = ActionButtonShape,
                    contentPadding = buttonPadding,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text(
                        text = clearCacheLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onToggleStorageFolders,
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            stateDescription = if (storageFoldersExpanded) "Expanded" else "Collapsed"
                        },
                    shape = ActionButtonShape,
                    contentPadding = buttonPadding,
                    border = BorderStroke(1.dp, folderBorderColor),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = folderContainerColor,
                        contentColor = folderContentColor
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = foldersLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StorageFolderChevron(
                            tint = folderContentColor,
                            rotationDegreesState = chevronRotationState
                        )
                    }
                }
            }
        }

        if (storageFoldersDropdownContent != null && folderMenuFsm.isMounted) {
            val pointerFraction = when {
                stackPrimaryRow -> 0.50f
                isRtl -> 0.25f
                else -> 0.75f
            }
            val slideShiftPx = with(LocalDensity.current) { (-8).dp.toPx() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val isMeasuring = folderMenuFsm.phase == AnchoredMenuPhase.MEASURING
                        val rawProgress = if (isMeasuring) 0f else folderProgress.value.coerceIn(0f, 1f)
                        val animatedHeight = (placeable.height * rawProgress).roundToInt()
                        layout(placeable.width, animatedHeight) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                    .onSizeChanged { measuredSize ->
                        if (folderMenuFsm.phase == AnchoredMenuPhase.MEASURING &&
                            measuredSize.width > 0 &&
                            measuredSize.height > 0
                        ) {
                            folderMenuFsm.onMeasured(
                                geometry = FrozenAnchorGeometry(
                                    anchorRectInRoot = Rect.Zero,
                                    contentSizePx = IntSize(measuredSize.width, measuredSize.height),
                                    resolvedOriginPx = Offset.Zero,
                                    transformOrigin = TransformOrigin(pointerFraction, 0f)
                                )
                            )
                        }
                    }
                    .graphicsLayer {
                        val p = if (folderMenuFsm.phase == AnchoredMenuPhase.MEASURING) {
                            0f
                        } else {
                            folderProgress.value.coerceIn(0f, 1f)
                        }
                        alpha = if (reduceMotion) {
                            if (p > 0.01f) 1f else 0f
                        } else {
                            clampUnitAlpha(p * 1.45f)
                        }
                        translationY = if (reduceMotion) 0f else (1f - p) * slideShiftPx
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            storageFoldersDropdownContent()
                        }
                    }
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .drawWithCache {
                                val diamondPx = 8.dp.toPx()
                                val half = diamondPx * 0.5f
                                val cx = (size.width * pointerFraction).coerceIn(18.dp.toPx(), (size.width - 18.dp.toPx()).coerceAtLeast(18.dp.toPx()))
                                val topY = 0.5.dp.toPx()
                                val diamondFill = Path().apply {
                                    moveTo(cx, topY)
                                    lineTo(cx + half, topY + half)
                                    lineTo(cx, topY + diamondPx)
                                    lineTo(cx - half, topY + half)
                                    close()
                                }
                                val caretStroke = Path().apply {
                                    moveTo(cx - half, topY + half)
                                    lineTo(cx, topY)
                                    lineTo(cx + half, topY + half)
                                }
                                val borderStroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                onDrawBehind {
                                    drawPath(path = diamondFill, color = fluent.surface)
                                    drawPath(path = caretStroke, color = fluent.border, style = borderStroke)
                                }
                            }
                    )
                }
            }
        }

        FluentExpandableSection(visible = downloadedGalleryCount > 0) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onFreeUpSpace,
                    modifier = Modifier.fillMaxWidth(),
                    shape = ActionButtonShape,
                    contentPadding = buttonPadding,
                    border = BorderStroke(1.dp, fluent.borderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = fluent.textPrimary)
                ) {
                    Text(
                        text = "Free Up Space (Completed & Largest)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageFolderChevron(
    tint: Color,
    rotationDegreesState: State<Float>,
    modifier: Modifier = Modifier
) {
    val latestTint = rememberUpdatedState(tint)
    Spacer(
        modifier = modifier
            .size(14.dp)
            .graphicsLayer {
                rotationZ = rotationDegreesState.value
            }
            .drawWithCache {
                val sx = size.width / 14f
                val sy = size.height / 14f
                val path = Path().apply {
                    moveTo(3.2f * sx, 5.2f * sy)
                    lineTo(7f * sx, 9f * sy)
                    lineTo(10.8f * sx, 5.2f * sy)
                }
                val stroke = Stroke(
                    width = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
                onDrawBehind {
                    drawPath(
                        path = path,
                        color = latestTint.value,
                        style = stroke
                    )
                }
            }
    )
}
