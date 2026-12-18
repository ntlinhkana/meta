/* Lucian UX/UI Prompt #092 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#092 */
package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalTabActive
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.delay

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

private val ScanSegmentEase: CubicBezierEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private const val MAGNIFIER_SCAN_DURATION_MS = 3600
private const val CHIP_FOLD_DURATION_MS = 320
private const val CHIP_PRUNE_DELAY_MS = 340L
private const val SUGGESTION_ENTRANCE_DURATION_MS = 450
private const val SUGGESTION_STAGGER_MS = 80
private const val SUGGESTION_BASE_DELAY_MS = 100
private const val CARD_FLOAT_IN_DURATION_MS = 500
private const val CARD_FLOAT_IN_STAGGER_MS = 70
private const val CARD_FLOAT_IN_MAX_INDEX = 8

@Composable
fun LucianSweepingMagnifierIllustration(
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val isTabActive = LocalTabActive.current

    val scanProgressState = if (!isTabActive || reduceMotion) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "lucianMagnifierScan")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = MAGNIFIER_SCAN_DURATION_MS,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Restart
            ),
            label = "lucianMagnifierScanProgress"
        )
    }

    val shelfColor = fluent.borderStrong
    val lensFillColor = fluent.accent.copy(alpha = if (fluent.isDark) 0.16f else 0.12f)
    val lensStrokeColor = fluent.textPrimary
    val glareColor = if (fluent.isDark) {
        fluent.textPrimary.copy(alpha = 0.48f)
    } else {
        fluent.surface.copy(alpha = 0.82f)
    }

    Spacer(
        modifier = modifier
            .size(width = 150.dp, height = 92.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val sx = size.width / 150f
                val sy = size.height / 92f
                val u = minOf(sx, sy)
                val shelfStrokePx = 3f * u
                val shelfDash = PathEffect.dashPathEffect(
                    intervals = floatArrayOf(2f * u, 9f * u),
                    phase = 0f
                )
                val shelfStartX = 8f * sx
                val shelfEndX = 142f * sx
                val shelfYs = floatArrayOf(30f * sy, 56f * sy, 82f * sy)

                val lensCenter = Offset(34f * sx, 38f * sy)
                val lensRadius = 20f * u
                val lensStroke = Stroke(width = 5f * u)
                val glareTopLeft = Offset((34f - 12.5f) * sx, (38f - 12.5f) * sy)
                val glareSize = Size(25f * sx, 25f * sy)
                val glareStroke = Stroke(width = 3f * u, cap = StrokeCap.Round)
                val handleStart = Offset(48f * sx, 52f * sy)
                val handleEnd = Offset(62f * sx, 66f * sy)
                val handleWidth = 7f * u

                onDrawBehind {
                    for (yPos in shelfYs) {
                        drawLine(
                            color = shelfColor,
                            start = Offset(shelfStartX, yPos),
                            end = Offset(shelfEndX, yPos),
                            strokeWidth = shelfStrokePx,
                            cap = StrokeCap.Round,
                            pathEffect = shelfDash
                        )
                    }

                    val tx: Float
                    val ty: Float
                    val rotDeg: Float
                    if (scanProgressState == null) {
                        tx = 36f
                        ty = 0f
                        rotDeg = 0f
                    } else {
                        val p = scanProgressState.value.coerceIn(0f, 1f)
                        val scaled = p * 4f
                        val segment = scaled.toInt().coerceIn(0, 3)
                        val t = ScanSegmentEase.transform((scaled - segment).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                        when (segment) {
                            0 -> {
                                tx = 46f * t
                                ty = 10f * t
                                rotDeg = 8f * t
                            }
                            1 -> {
                                tx = 46f + (78f - 46f) * t
                                ty = 10f + (-4f - 10f) * t
                                rotDeg = 8f + (-4f - 8f) * t
                            }
                            2 -> {
                                tx = 78f + (30f - 78f) * t
                                ty = -4f + (-8f - (-4f)) * t
                                rotDeg = -4f + (-10f - (-4f)) * t
                            }
                            else -> {
                                tx = 30f * (1f - t)
                                ty = -8f * (1f - t)
                                rotDeg = -10f * (1f - t)
                            }
                        }
                    }

                    translate(left = tx * sx, top = ty * sy) {
                        rotate(degrees = rotDeg, pivot = lensCenter) {
                            drawCircle(
                                color = lensFillColor,
                                radius = lensRadius,
                                center = lensCenter
                            )
                            drawCircle(
                                color = lensStrokeColor,
                                radius = lensRadius,
                                center = lensCenter,
                                style = lensStroke
                            )
                            drawArc(
                                color = glareColor,
                                startAngle = 218f,
                                sweepAngle = 44f,
                                useCenter = false,
                                topLeft = glareTopLeft,
                                size = glareSize,
                                style = glareStroke
                            )
                            drawLine(
                                color = lensStrokeColor,
                                start = handleStart,
                                end = handleEnd,
                                strokeWidth = handleWidth,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }
            }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianFoldingFilterChipRow(
    chips: List<LucianActiveFilterChip>,
    modifier: Modifier = Modifier,
    onResetAll: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current

    val trackedChips = remember {
        mutableStateListOf<LucianActiveFilterChip>().apply { addAll(chips) }
    }
    val activeByKey = remember(chips) { chips.associateBy { it.key } }
    val activeKeys = remember(chips) { chips.mapTo(LinkedHashSet(chips.size)) { it.key } }

    LaunchedEffect(chips, reduceMotion) {
        for (i in trackedChips.indices) {
            val fresh = activeByKey[trackedChips[i].key]
            if (fresh != null) {
                trackedChips[i] = fresh
            }
        }
        val trackedKeySet = trackedChips.mapTo(HashSet(trackedChips.size)) { it.key }
        for (chip in chips) {
            if (chip.key !in trackedKeySet) {
                trackedChips.add(chip)
                trackedKeySet.add(chip.key)
            }
        }
        val hasExiting = trackedChips.any { it.key !in activeKeys }
        if (hasExiting) {
            if (!reduceMotion) {
                delay(CHIP_PRUNE_DELAY_MS)
            }
            var idx = trackedChips.lastIndex
            while (idx >= 0) {
                if (trackedChips[idx].key !in activeKeys) {
                    trackedChips.removeAt(idx)
                }
                idx--
            }
        }
    }

    val renderList = remember(trackedChips.toList(), chips) {
        val seen = HashSet<String>(trackedChips.size + chips.size)
        val merged = ArrayList<LucianActiveFilterChip>(trackedChips.size + chips.size)
        for (item in trackedChips) {
            if (seen.add(item.key)) {
                merged.add(activeByKey[item.key] ?: item)
            }
        }
        for (item in chips) {
            if (seen.add(item.key)) {
                merged.add(item)
            }
        }
        merged
    }

    if (renderList.isEmpty()) return

    val enterTransition: EnterTransition = remember(reduceMotion) {
        if (reduceMotion) {
            EnterTransition.None
        } else {
            expandHorizontally(
                animationSpec = tween(
                    durationMillis = CHIP_FOLD_DURATION_MS,
                    easing = LucianMotionTokens.Ease
                ),
                expandFrom = Alignment.Start
            ) + fadeIn(
                animationSpec = tween(
                    durationMillis = 200,
                    easing = LucianMotionTokens.Ease
                )
            )
        }
    }
    val exitTransition: ExitTransition = remember(reduceMotion) {
        if (reduceMotion) {
            ExitTransition.None
        } else {
            shrinkHorizontally(
                animationSpec = tween(
                    durationMillis = CHIP_FOLD_DURATION_MS,
                    easing = LucianMotionTokens.Ease
                ),
                shrinkTowards = Alignment.Start
            ) + fadeOut(
                animationSpec = tween(
                    durationMillis = 200,
                    easing = LucianMotionTokens.Ease
                )
            )
        }
    }

    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (chip in renderList) {
            key(chip.key) {
                val visible = chip.key in activeKeys
                AnimatedVisibility(
                    visible = visible,
                    enter = enterTransition,
                    exit = exitTransition
                ) {
                    LucianActiveFilterChipPill(
                        chip = chip,
                        enabled = visible
                    )
                }
            }
        }
        if (onResetAll != null) {
            AnimatedVisibility(
                visible = chips.isNotEmpty(),
                enter = enterTransition,
                exit = exitTransition
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(CircleShape)
                        .semantics(mergeDescendants = true) {
                            role = Role.Button
                        }
                        .clickable(
                            enabled = chips.isNotEmpty(),
                            role = Role.Button,
                            onClick = onResetAll
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.heightIn(min = 34.dp),
                        shape = CircleShape,
                        color = fluent.surface,
                        border = BorderStroke(1.dp, fluent.borderStrong)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                tint = fluent.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Reset filters",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = fluent.textSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LucianActiveFilterChipPill(
    chip: LucianActiveFilterChip,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.94f else 1f,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            tween(durationMillis = 220, easing = LucianMotionTokens.Spring)
        },
        label = "lucianFoldingChipScale"
    )
    val contentColor = fluent.surface
    val badgeBg = fluent.surface.copy(alpha = 0.18f)

    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .graphicsLayer {
                val s = scaleState.value.coerceAtLeast(0.85f)
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "Remove ${chip.label} filter"
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = chip.onRemove
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.heightIn(min = 34.dp),
            shape = CircleShape,
            color = fluent.textPrimary
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = chip.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp)
                )
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(8.dp)) {
                        val stroke = 2.dp.toPx()
                        drawLine(
                            color = contentColor,
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = contentColor,
                            start = Offset(size.width, 0f),
                            end = Offset(0f, size.height),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LucianEmptySearchRecovery(
    headline: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    activeFilters: List<LucianActiveFilterChip> = emptyList(),
    looseningSuggestions: List<LucianFilterLooseningSuggestion> = emptyList(),
    typoSuggestionLabel: String? = null,
    onApplyTypoSuggestion: (() -> Unit)? = null,
    fallbackActionLabel: String? = null,
    onFallbackAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    onResetFilters: (() -> Unit)? = null,
    bottomPadding: Dp = 0.dp,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current

    val recoveryBody: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 18.dp,
                    top = 20.dp,
                    end = 18.dp,
                    bottom = 24.dp + bottomPadding
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LucianSweepingMagnifierIllustration()

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = fluent.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                if (!typoSuggestionLabel.isNullOrBlank() && onApplyTypoSuggestion != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    LucianTypoSuggestionPill(
                        label = typoSuggestionLabel,
                        onClick = onApplyTypoSuggestion
                    )
                }

                LucianFoldingFilterChipRow(
                    chips = activeFilters,
                    onResetAll = onResetFilters,
                    modifier = Modifier.padding(top = 12.dp)
                )

                if (looseningSuggestions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        looseningSuggestions.forEachIndexed { index, suggestion ->
                            key(suggestion.key) {
                                LucianFilterLooseningRow(
                                    suggestion = suggestion,
                                    index = index,
                                    reduceMotion = reduceMotion
                                )
                            }
                        }
                    }
                }

                val hasFallback = !fallbackActionLabel.isNullOrBlank() && onFallbackAction != null
                val hasSecondary = !secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null
                if (hasFallback || hasSecondary) {
                    Spacer(modifier = Modifier.height(14.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (hasFallback) {
                            Button(
                                onClick = onFallbackAction!!,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = fluent.accent,
                                    contentColor = fluent.onAccent
                                )
                            ) {
                                Text(
                                    text = fallbackActionLabel!!,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (hasSecondary) {
                            OutlinedButton(
                                onClick = onSecondaryAction!!,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, fluent.accent)
                            ) {
                                Text(
                                    text = secondaryActionLabel!!,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fluent.accent,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (extraContent != null) {
                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = extraContent
                )
            }
        }
    }

    BoxWithConstraints(modifier = modifier) {
        if (constraints.hasBoundedHeight) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                recoveryBody()
            }
        } else {
            recoveryBody()
        }
    }
}

@Composable
private fun LucianTypoSuggestionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.96f else 1f,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            tween(durationMillis = 220, easing = LucianMotionTokens.Spring)
        },
        label = "lucianTypoPressScale"
    )
    val entryProgress = remember(label) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(label, reduceMotion) {
        if (reduceMotion) {
            entryProgress.snapTo(1f)
        } else {
            entryProgress.snapTo(0f)
            entryProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 400,
                    easing = LucianMotionTokens.Spring
                )
            )
        }
    }

    Surface(
        modifier = modifier
            .graphicsLayer {
                val p = entryProgress.value
                alpha = LucianMotionTokens.clampUnit(p)
                val entryScale = if (reduceMotion) 1f else (0.78f + 0.22f * p).coerceAtLeast(0.70f)
                val s = entryScale * pressScale.value.coerceAtLeast(0.85f)
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            ),
        shape = CircleShape,
        color = fluent.accentContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, fluent.accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = fluent.accent,
            textDecoration = TextDecoration.Underline,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun LucianFilterLooseningRow(
    suggestion: LucianFilterLooseningSuggestion,
    index: Int,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.97f else 1f,
        animationSpec = if (reduceMotion) {
            snap()
        } else {
            tween(durationMillis = 280, easing = LucianMotionTokens.Spring)
        },
        label = "lucianLooseningPressScale"
    )
    val entryProgress = remember(suggestion.key) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(suggestion.key, reduceMotion) {
        if (reduceMotion) {
            entryProgress.snapTo(1f)
        } else {
            entryProgress.snapTo(0f)
            entryProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = SUGGESTION_ENTRANCE_DURATION_MS,
                    delayMillis = LucianMotionTokens.delayMs(
                        index.coerceIn(0, 6) * SUGGESTION_STAGGER_MS + SUGGESTION_BASE_DELAY_MS,
                        reduceMotion = false
                    ),
                    easing = LucianMotionTokens.Spring
                )
            )
        }
    }

    val countText = suggestion.predictedCount?.let { count ->
        if (count == 1) "1 result" else "$count results"
    }
    val actionFallbackText = suggestion.actionLabel?.takeIf { it.isNotBlank() } ?: "Try without this filter"
    val accessibilityLabel = if (countText != null) {
        "Remove ${suggestion.filterLabel} for $countText"
    } else {
        "Remove ${suggestion.filterLabel}, $actionFallbackText"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .graphicsLayer {
                val p = entryProgress.value
                alpha = LucianMotionTokens.clampUnit(p)
                translationY = if (reduceMotion) 0f else (1f - p) * 14.dp.toPx()
                val entryScale = if (reduceMotion) 1f else (0.95f + 0.05f * p).coerceAtLeast(0.85f)
                val s = entryScale * pressScale.value.coerceAtLeast(0.85f)
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(14.dp))
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = accessibilityLabel
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = suggestion.onApply
            ),
        shape = RoundedCornerShape(14.dp),
        color = fluent.sunken,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = fluent.surface,
                border = BorderStroke(1.dp, fluent.borderStrong)
            ) {
                Text(
                    text = suggestion.filterLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    textDecoration = TextDecoration.LineThrough,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 176.dp)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }

            if (countText != null) {
                Text(
                    text = countText,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.Bold,
                    color = fluent.accent,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = actionFallbackText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Icon(
                painter = painterResource(R.drawable.ic_arrow_forward),
                contentDescription = null,
                tint = fluent.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

fun Modifier.lucianStaggeredFloatIn(
    index: Int,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this
    return composed {
        val reduceMotion = LocalReduceMotion.current
        if (reduceMotion) return@composed this
        val clampedIndex = index.coerceIn(0, CARD_FLOAT_IN_MAX_INDEX)
        val progress = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = CARD_FLOAT_IN_DURATION_MS,
                    delayMillis = clampedIndex * CARD_FLOAT_IN_STAGGER_MS,
                    easing = LucianMotionTokens.Spring
                )
            )
        }
        this.graphicsLayer {
            val p = progress.value
            alpha = LucianMotionTokens.clampUnit(p)
            translationY = (1f - p) * 14.dp.toPx()
            val s = (0.95f + 0.05f * p).coerceAtLeast(0.85f)
            scaleX = s
            scaleY = s
        }
    }
}
