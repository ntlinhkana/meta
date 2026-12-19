/* Lucian UX/UI Prompt #472 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#472 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.data.storage.StorageBreakdownSnapshot
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlin.math.min
import kotlin.math.roundToLong

private const val TWO_GIB_BYTES: Long = 2L * 1024L * 1024L * 1024L
private const val MIN_META_SLIVER_DP = 6f
private const val MIN_DEVICE_SLIVER_DP = 5f
private const val UNSELECTED_DIM_ALPHA = 0.38f

private val MangaAmberLight = Color(0xFFF08A24)
private val MangaAmberDark = Color(0xFFFFB057)
private val DataTealLight = Color(0xFF14A895)
private val DataTealDark = Color(0xFF5FE0C8)

private val CubicEaseOutEasing: Easing = Easing { fraction ->
    val clamped = LucianMotionTokens.clampUnit(fraction)
    val inv = 1f - clamped
    1f - inv * inv * inv
}

enum class StorageSegmentKind(val label: String) {
    MANGA("Manga"),
    CACHE("Cache"),
    DATA("Data"),
    OTHER("Other"),
    FREE("Free")
}

@Immutable
private data class StorageSegmentModel(
    val kind: StorageSegmentKind,
    val bytes: Long,
    val color: Color,
    val isHollow: Boolean = false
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
        if (safeBytes[index] <= 0L) 0f else if (index <= 2) minMetaSliverDp else minDeviceSliverDp
    }
    val floorSum = floors.sum()
    if (floorSum > usableWidthDp && floorSum > 0f) {
        val scale = usableWidthDp / floorSum
        for (i in floors.indices) floors[i] *= scale
    }

    repeat(safeBytes.size) {
        var deficit = 0f
        for (i in widths.indices) {
            if (safeBytes[i] > 0L && widths[i] < floors[i]) {
                deficit += floors[i] - widths[i]
                widths[i] = floors[i]
            }
        }
        if (deficit <= 0.0001f) return widths.toList()

        var totalSurplus = 0f
        val surplus = FloatArray(widths.size)
        for (j in widths.indices) {
            val s = (widths[j] - floors[j]).coerceAtLeast(0f)
            surplus[j] = s
            totalSurplus += s
        }
        if (totalSurplus > 0.0001f) {
            val take = min(deficit, totalSurplus)
            for (j in widths.indices) {
                if (surplus[j] > 0f) widths[j] -= take * (surplus[j] / totalSurplus)
            }
        }
    }
    return widths.toList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianStorageMeterCard(
    breakdown: StorageBreakdownSnapshot,
    freeDeviceBytes: Long,
    totalDeviceBytes: Long,
    onOpenFreeUpSpace: () -> Unit,
    onClearImageCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current

    val mangaColor = if (fluent.isDark) MangaAmberDark else MangaAmberLight
    val dataColor = if (fluent.isDark) DataTealDark else DataTealLight
    val cacheColor = fluent.accent
    val otherColor = fluent.borderStrong
    val freeColor = fluent.sunken

    val safeFree = freeDeviceBytes.coerceAtLeast(0L).let { if (it == Long.MAX_VALUE) 0L else it }
    val safeTotal = totalDeviceBytes.coerceAtLeast(breakdown.grandTotalBytes + safeFree)
    val metaTotal = breakdown.grandTotalBytes.coerceAtLeast(0L)
    val otherBytes = (safeTotal - metaTotal - safeFree).coerceAtLeast(0L)
    val lowSpace = safeFree > 0L && safeFree < TWO_GIB_BYTES

    val segments = remember(breakdown, safeFree, otherBytes, mangaColor, cacheColor, dataColor, otherColor, freeColor) {
        listOf(
            StorageSegmentModel(StorageSegmentKind.MANGA, breakdown.offlineLibraryBytes, mangaColor),
            StorageSegmentModel(StorageSegmentKind.CACHE, breakdown.totalManagedCacheBytes, cacheColor),
            StorageSegmentModel(StorageSegmentKind.DATA, breakdown.databaseAndStateBytes, dataColor),
            StorageSegmentModel(StorageSegmentKind.OTHER, otherBytes, otherColor),
            StorageSegmentModel(StorageSegmentKind.FREE, safeFree, freeColor, isHollow = true)
        )
    }

    var selectedKind by remember { mutableStateOf<StorageSegmentKind?>(null) }
    val growAnim = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            growAnim.snapTo(1f)
        } else {
            growAnim.animateTo(1f, tween(durationMillis = 820, easing = CubicEaseOutEasing))
        }
    }

    val displayedBytes = when (selectedKind) {
        null -> metaTotal
        else -> segments.firstOrNull { it.kind == selectedKind }?.bytes ?: metaTotal
    }
    val headerLabel = when (selectedKind) {
        null -> "Meta App Storage"
        else -> "${selectedKind!!.label} Storage"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headerLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = fluent.textSecondary
                    )
                    Text(
                        text = FormattingUtils.formatByteSize((displayedBytes * growAnim.value).roundToLong()),
                        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary
                    )
                }
                if (safeTotal > 0L) {
                    Text(
                        text = "${FormattingUtils.formatByteSize(safeFree)} free of ${FormattingUtils.formatByteSize(safeTotal)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (lowSpace) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = fluent.danger.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.40f))
                ) {
                    Text(
                        text = "Device storage is running low (< 2 GB free). Clear caches to keep reading smoothly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.danger,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val gapDp = 2f
                val visible = segments.filter { it.bytes > 0L }
                val usableWidthDp = (maxWidth.value - gapDp * (visible.size - 1).coerceAtLeast(0)).coerceAtLeast(0f)
                val widths = remember(segments, usableWidthDp) {
                    computeStorageSegmentWidthsDp(segments.map { it.bytes }, usableWidthDp)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    segments.forEachIndexed { idx, seg ->
                        val w = widths[idx] * growAnim.value
                        if (seg.bytes <= 0L || w < 0.5f) return@forEachIndexed
                        val isActive = selectedKind == null || selectedKind == seg.kind
                        val segAlpha by animateFloatAsState(
                            targetValue = if (isActive) 1f else UNSELECTED_DIM_ALPHA,
                            animationSpec = LucianMotionTokens.tweenOrInstant(200, reduceMotion = reduceMotion),
                            label = "storageSegAlpha_${seg.kind.name}"
                        )
                        val barH = if (selectedKind == seg.kind) 22.dp else 14.dp
                        Box(
                            modifier = Modifier
                                .width(w.dp)
                                .height(barH)
                                .clip(RoundedCornerShape(4.dp))
                                .background(seg.color.copy(alpha = segAlpha))
                                .then(
                                    if (seg.isHollow) {
                                        Modifier.border(1.dp, fluent.borderStrong.copy(alpha = segAlpha), RoundedCornerShape(4.dp))
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedKind = if (selectedKind == seg.kind) null else seg.kind
                                }
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                segments.forEach { seg ->
                    val active = selectedKind == seg.kind
                    val bg by animateColorAsState(
                        targetValue = if (active) fluent.accentContainer else fluent.sunken,
                        animationSpec = LucianMotionTokens.tweenOrInstant(180, reduceMotion = reduceMotion),
                        label = "storageLegendBg_${seg.kind.name}"
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = bg,
                        border = BorderStroke(1.dp, if (active) fluent.accent else fluent.border),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .semantics {
                                role = Role.Tab
                                selected = active
                                contentDescription = "${seg.kind.label}: ${FormattingUtils.formatByteSize(seg.bytes)}"
                            }
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                selectedKind = if (active) null else seg.kind
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(seg.color)
                                    .then(
                                        if (seg.isHollow) Modifier.border(1.dp, fluent.borderStrong, CircleShape) else Modifier
                                    )
                            )
                            Text(
                                text = "${seg.kind.label} · ${FormattingUtils.formatByteSize(seg.bytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = fluent.textPrimary
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onClearImageCache,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Clear Cache", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onOpenFreeUpSpace,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Free Up Space", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FreeUpSpaceSheet(
    visible: Boolean,
    breakdown: StorageBreakdownSnapshot,
    onDismiss: () -> Unit,
    onClearImageCache: () -> Unit,
    onRunHygieneSweep: () -> Unit
) {
    if (!visible) return
    val fluent = LocalFluentColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = fluent.surfaceElevated,
        contentColor = fluent.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Free Up Space",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = fluent.textPrimary
            )
            FreeUpRow("Image Cache", breakdown.coilImageCacheBytes, "Cached thumbnails and manga pages")
            FreeUpRow("API Cache", breakdown.apiMetadataCacheBytes, "Cached feed and search metadata")
            FreeUpRow("Archive Cache", breakdown.archiveCacheBytes, "Extracted cover thumbnails & temp pages")
            FreeUpRow("Temp & Orphan Files", breakdown.tempAndOrphanBytes, "Leftover downloads and staging files")
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onRunHygieneSweep()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Run Hygiene Sweep", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = {
                        onClearImageCache()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text("Clear Image Cache", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun FreeUpRow(title: String, bytes: Long, subtitle: String) {
    val fluent = LocalFluentColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = fluent.textPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = fluent.textSecondary)
            }
            Text(
                text = FormattingUtils.formatByteSize(bytes),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = fluent.accent
            )
        }
    }
}
