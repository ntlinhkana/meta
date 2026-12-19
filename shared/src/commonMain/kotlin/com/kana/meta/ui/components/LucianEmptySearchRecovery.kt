/* Lucian UX/UI Prompt #092 · MIT License (c) 2026 Seokwoooo · lucianlabs.dev/uxui-prompt/#092 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.resources.Res
import com.kana.meta.resources.ic_close
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import org.jetbrains.compose.resources.painterResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Immutable
data class LucianActiveFilterChip(
    val key: String,
    val label: String,
    val onRemove: () -> Unit
)

@Immutable
data class LucianFilterLooseningSuggestion(
    val key: String,
    val filterLabel: String,
    val predictedCount: Int?,
    val actionLabel: String? = null,
    val onApply: () -> Unit
)

private val ScanEase: CubicBezierEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianEmptySearchRecovery(
    title: String,
    subtitle: String,
    activeFilters: List<LucianActiveFilterChip> = emptyList(),
    suggestions: List<LucianFilterLooseningSuggestion> = emptyList(),
    onClearAll: (() -> Unit)? = null,
    clearAllLabel: String = "Clear All Filters",
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    typoSuggestionLabel: String? = null,
    onApplyTypoSuggestion: (() -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val tabActive = LocalTabActive.current
    val phaseState: State<Float> = if (tabActive && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "emptySearchScan")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "emptySearchScanPhase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val bodyContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 20.dp + bottomPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val accent = fluent.accent
            val ringColor = fluent.borderStrong
            val docColor = fluent.surfaceElevated
            Canvas(modifier = Modifier.size(88.dp)) {
                drawCircle(color = docColor, radius = size.minDimension * 0.48f)
                drawCircle(color = ringColor, radius = size.minDimension * 0.48f, style = Stroke(1.2.dp.toPx()))
                val angle = phaseState.value * 2f * PI.toFloat()
                val orbitR = if (reduceMotion) 0f else 8.dp.toPx()
                val dx = cos(angle) * orbitR
                val dy = sin(angle * 2f) * orbitR * 0.45f
                translate(left = dx, top = dy) {
                    val c = Offset(size.width * 0.46f, size.height * 0.46f)
                    val r = 16.dp.toPx()
                    drawCircle(color = accent, radius = r, center = c, style = Stroke(3.dp.toPx()))
                    drawLine(
                        color = accent,
                        start = Offset(c.x + r * 0.72f, c.y + r * 0.72f),
                        end = Offset(c.x + r * 1.48f, c.y + r * 1.48f),
                        strokeWidth = 3.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = fluent.textPrimary,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = fluent.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp)
        )

        if (activeFilters.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                activeFilters.forEach { chip ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = fluent.surfaceElevated,
                        border = BorderStroke(1.dp, fluent.borderStrong),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .semantics {
                                role = Role.Button
                                contentDescription = "Remove filter ${chip.label}"
                            }
                            .clickable(role = Role.Button, onClick = chip.onRemove)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                painter = painterResource(Res.drawable.ic_close),
                                contentDescription = null,
                                tint = fluent.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }

        if (suggestions.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Try loosening a filter",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                suggestions.forEach { suggestion ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = suggestion.onApply)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = suggestion.actionLabel ?: "Remove ${suggestion.filterLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = fluent.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (suggestion.predictedCount != null) {
                                Text(
                                    text = "${suggestion.predictedCount} match${if (suggestion.predictedCount == 1) "" else "es"}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    color = fluent.accent
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!typoSuggestionLabel.isNullOrBlank() && onApplyTypoSuggestion != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = fluent.accentContainer,
                border = BorderStroke(1.dp, fluent.accent),
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .semantics {
                        role = Role.Button
                        contentDescription = typoSuggestionLabel
                    }
                    .clickable(role = Role.Button, onClick = onApplyTypoSuggestion)
            ) {
                Text(
                    text = typoSuggestionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.accent,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        if (onClearAll != null || (secondaryActionLabel != null && onSecondaryAction != null)) {
            Spacer(Modifier.height(2.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onClearAll != null) {
                    Button(
                        onClick = onClearAll,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = fluent.accent,
                            contentColor = fluent.onAccent
                        )
                    ) {
                        Text(clearAllLabel)
                    }
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    OutlinedButton(
                        onClick = onSecondaryAction,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(secondaryActionLabel)
                    }
                }
            }
        }

        if (extraContent != null) {
            extraContent()
        }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (constraints.hasBoundedHeight) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                bodyContent()
            }
        } else {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                bodyContent()
            }
        }
    }
}

private const val CARD_FLOAT_IN_DURATION_MS = 500
private const val CARD_FLOAT_IN_STAGGER_MS = 70
private const val CARD_FLOAT_IN_MAX_INDEX = 8

fun Modifier.lucianStaggeredFloatIn(
    index: Int,
    enabled: Boolean = true
): Modifier = composed {
    val reduceMotion = LocalReduceMotion.current
    if (!enabled || reduceMotion) {
        return@composed this
    }
    val density = LocalDensity.current
    val shiftPx = with(density) { 14.dp.toPx() }
    val clampedIdx = index.coerceIn(0, CARD_FLOAT_IN_MAX_INDEX)
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(clampedIdx) {
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = CARD_FLOAT_IN_DURATION_MS,
                delayMillis = clampedIdx * CARD_FLOAT_IN_STAGGER_MS,
                easing = com.kana.meta.ui.theme.LucianMotionTokens.Spring
            )
        )
    }
    graphicsLayer {
        val p = progress.value.coerceIn(0f, 1f)
        alpha = p
        translationY = (1f - p) * shiftPx
        val s = 0.95f + 0.05f * p
        scaleX = s
        scaleY = s
    }
}
