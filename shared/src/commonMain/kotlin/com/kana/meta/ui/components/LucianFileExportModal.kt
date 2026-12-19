/* Lucian UX/UI Prompt #432 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#432 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kana.meta.core.util.FormattingUtils
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_archive
import com.kana.meta.resources.ic_check
import com.kana.meta.resources.ic_close
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import okio.Path
import org.jetbrains.compose.resources.painterResource

enum class ExportJobPhase {
    IDLE,
    EXPORTING,
    DONE,
    FAILED,
    CANCELLED
}

@Immutable
data class ExportJobState(
    val phase: ExportJobPhase = ExportJobPhase.IDLE,
    val title: String = "",
    val formatLabel: String = "ZIP",
    val progress: Float = 0f,
    val currentItem: Int = 0,
    val totalItems: Int = 0,
    val outputPath: Path? = null,
    val outputPaths: List<Path> = emptyList(),
    val completedJobs: Int = 0,
    val totalJobs: Int = 1,
    val activeJobIndex: Int = 1,
    val modalDismissed: Boolean = false,
    val canRetry: Boolean = false,
    val outputBytes: Long = 0L,
    val errorMessage: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LucianFileExportModal(
    state: ExportJobState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    onShare: (Path) -> Unit,
    onRunInBackground: () -> Unit = onDismiss,
    onRetry: (() -> Unit)? = null,
    onSharePaths: ((List<Path>) -> Unit)? = null
) {
    if (state.phase == ExportJobPhase.IDLE || state.modalDismissed) return
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val animProgressState: State<Float> = animateFloatAsState(
        targetValue = state.progress.coerceIn(0f, 1f),
        animationSpec = LucianMotionTokens.tweenOrInstant(180, easing = LucianMotionTokens.Ease, reduceMotion = reduceMotion),
        label = "exportModalProgress"
    )
    val badgeColor by animateColorAsState(
        targetValue = when (state.phase) {
            ExportJobPhase.DONE -> fluent.success
            ExportJobPhase.FAILED -> fluent.danger
            else -> fluent.accent
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(220, reduceMotion = reduceMotion),
        label = "exportModalBadge"
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (state.phase == ExportJobPhase.EXPORTING) onRunInBackground() else onDismiss()
        },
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
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = fluent.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithCache {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        val stroke = if (state.phase == ExportJobPhase.EXPORTING) {
                            Stroke(width = 1.6.dp.toPx(), pathEffect = dash)
                        } else {
                            Stroke(width = 1.6.dp.toPx())
                        }
                        val corner = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                        onDrawBehind {
                            drawRoundRect(color = badgeColor.copy(alpha = 0.65f), cornerRadius = corner, style = stroke)
                        }
                    }
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        val iconRes = when (state.phase) {
                            ExportJobPhase.DONE -> Res.drawable.ic_check
                            ExportJobPhase.FAILED -> Res.drawable.ic_close
                            else -> Res.drawable.ic_archive
                        }
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            tint = badgeColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = when (state.phase) {
                            ExportJobPhase.EXPORTING -> "Exporting ${state.formatLabel}..."
                            ExportJobPhase.DONE -> "${state.formatLabel} Ready"
                            ExportJobPhase.FAILED -> "Export Failed"
                            ExportJobPhase.CANCELLED -> "Export Cancelled"
                            ExportJobPhase.IDLE -> ""
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = fluent.textPrimary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    if (state.title.isNotBlank()) {
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.bodySmall,
                            color = fluent.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                    when (state.phase) {
                        ExportJobPhase.EXPORTING -> {
                            LinearProgressIndicator(
                                progress = { animProgressState.value },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = fluent.accent,
                                trackColor = fluent.border
                            )
                            ExportPercentReadout(
                                progressState = animProgressState,
                                currentItem = state.currentItem,
                                totalItems = state.totalItems,
                                activeJobIndex = state.activeJobIndex,
                                totalJobs = state.totalJobs
                            )
                        }
                        ExportJobPhase.DONE -> {
                            if (state.outputBytes > 0L) {
                                val countSuffix = if (state.outputPaths.size > 1) {
                                    " (${state.outputPaths.size} files)"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "File size: ${FormattingUtils.formatByteSize(state.outputBytes)}$countSuffix",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = fluent.success
                                )
                            }
                        }
                        ExportJobPhase.FAILED -> {
                            Text(
                                text = state.errorMessage ?: "Unable to export file.",
                                style = MaterialTheme.typography.bodySmall,
                                color = fluent.danger,
                                textAlign = TextAlign.Center
                            )
                        }
                        else -> Unit
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            val resolvedPaths = remember(state.outputPaths, state.outputPath) {
                when {
                    state.outputPaths.isNotEmpty() -> state.outputPaths
                    state.outputPath != null -> listOf(state.outputPath)
                    else -> emptyList()
                }
            }
            val triggerShare: () -> Unit = {
                if (resolvedPaths.size > 1 && onSharePaths != null) {
                    onSharePaths(resolvedPaths)
                } else {
                    resolvedPaths.firstOrNull()?.let(onShare)
                }
            }
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                val stackActions = maxWidth < 310.dp || density.fontScale >= 1.25f
                when (state.phase) {
                    ExportJobPhase.EXPORTING -> {
                        if (stackActions) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onRunInBackground,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text("Run in Background", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onCancel,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Cancel Export", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onCancel,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Cancel Export", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = onRunInBackground,
                                    modifier = Modifier.weight(1.2f),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text("Run in Background", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    ExportJobPhase.FAILED -> {
                        val showRetry = state.canRetry && onRetry != null
                        if (stackActions && showRetry) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onRetry?.invoke() },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text("Retry", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (showRetry) {
                                    Button(
                                        onClick = { onRetry?.invoke() },
                                        modifier = Modifier.weight(1.2f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = fluent.accent,
                                            contentColor = fluent.onAccent
                                        )
                                    ) {
                                        Text("Retry", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val canShare = state.phase == ExportJobPhase.DONE && resolvedPaths.isNotEmpty()
                        if (stackActions && canShare) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = triggerShare,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = fluent.accent,
                                        contentColor = fluent.onAccent
                                    )
                                ) {
                                    Text("Share / Save", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (canShare) {
                                    Button(
                                        onClick = triggerShare,
                                        modifier = Modifier.weight(1.3f),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = fluent.accent,
                                            contentColor = fluent.onAccent
                                        )
                                    ) {
                                        Text("Share / Save", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportPercentReadout(
    progressState: State<Float>,
    currentItem: Int,
    totalItems: Int,
    activeJobIndex: Int,
    totalJobs: Int
) {
    val fluent = LocalFluentColors.current
    val pct = (progressState.value * 100f).toInt().coerceIn(0, 100)
    val label = buildString {
        if (totalJobs > 1) {
            append("File ")
            append(activeJobIndex.coerceIn(1, totalJobs))
            append("/")
            append(totalJobs)
            append(" · ")
        }
        if (totalItems > 0) {
            append(currentItem)
            append(" / ")
            append(totalItems)
            append(" · ")
        }
        append(pct)
        append("%")
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = fluent.textSecondary
    )
}
