/* Lucian UX/UI Prompt #449 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#449 */
package com.kana.meta.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val ELLIPSIS_START_ID = "start"
private const val ELLIPSIS_END_ID = "end"
private const val ELLIPSIS_MID_ID = "mid"
private const val ELLIPSIS_GLYPH = "\u2026"
private const val PILL_GLIDE_DURATION_MS = 440
private const val PILL_SQUASH_PEAK_MS = 154
private const val DIGIT_ROLL_DURATION_MS = 260
private const val SEVEN_SLOT_BREAKPOINT_DP = 324

private val PaginationBarCapsuleShape = RoundedCornerShape(26.dp)
private val PaginationSlotShape = RoundedCornerShape(14.dp)

@Immutable
sealed interface LucianPageSlot {
    @Immutable
    data class Page(val number: Int) : LucianPageSlot

    @Immutable
    data class Ellipsis(val id: String) : LucianPageSlot
}

internal fun resolveLucianPaginationMaxSlots(maxWidth: Dp): Int {
    return if (maxWidth >= SEVEN_SLOT_BREAKPOINT_DP.dp) 7 else 5
}

internal fun resolveLucianSlotFontSize(
    label: String,
    fontScale: Float = 1f
): TextUnit {
    val digits = label.count { it.isDigit() }
    val baseSp = when {
        digits >= 5 -> 9.sp
        digits == 4 -> 10.sp
        digits == 3 -> 11.5.sp
        else -> 13.5.sp
    }
    val safeFontScale = fontScale.coerceAtLeast(1f)
    if (digits >= 4 && safeFontScale > 1.15f) {
        val maxEffectiveScale = if (digits >= 5) 1.05f else 1.12f
        val dampedSp = (baseSp.value * maxEffectiveScale / safeFontScale).coerceIn(6.8f, baseSp.value)
        return dampedSp.sp
    }
    if (digits == 3 && safeFontScale > 1.25f) {
        val dampedSp = (baseSp.value * 1.20f / safeFontScale).coerceIn(8.5f, baseSp.value)
        return dampedSp.sp
    }
    return baseSp
}

internal fun computeLucianPaginationSlots(
    currentPage: Int,
    totalPages: Int,
    maxSlots: Int
): List<LucianPageSlot> {
    val safeTotal = totalPages.coerceAtLeast(1)
    val safeCurrent = currentPage.coerceIn(1, safeTotal)
    val safeMaxSlots = maxSlots.coerceAtLeast(1)

    if (safeTotal <= safeMaxSlots) {
        return (1..safeTotal).map { LucianPageSlot.Page(it) }
    }

    if (safeMaxSlots == 1) {
        return listOf(LucianPageSlot.Page(safeCurrent))
    }
    if (safeMaxSlots == 2) {
        return if (safeCurrent == 1) {
            listOf(LucianPageSlot.Page(1), LucianPageSlot.Page(safeTotal))
        } else {
            listOf(LucianPageSlot.Page(1), LucianPageSlot.Page(safeCurrent))
        }
    }
    if (safeMaxSlots == 3) {
        return if (safeCurrent == 1 || safeCurrent == safeTotal) {
            listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Ellipsis(ELLIPSIS_MID_ID),
                LucianPageSlot.Page(safeTotal)
            )
        } else {
            listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Page(safeCurrent),
                LucianPageSlot.Page(safeTotal)
            )
        }
    }
    if (safeMaxSlots == 4) {
        return when {
            safeCurrent <= 2 -> listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Page(2),
                LucianPageSlot.Ellipsis(ELLIPSIS_END_ID),
                LucianPageSlot.Page(safeTotal)
            )
            safeCurrent >= safeTotal - 1 -> listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Ellipsis(ELLIPSIS_START_ID),
                LucianPageSlot.Page(safeTotal - 1),
                LucianPageSlot.Page(safeTotal)
            )
            safeCurrent == 3 && safeTotal == 5 -> listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Page(2),
                LucianPageSlot.Page(3),
                LucianPageSlot.Page(safeTotal)
            )
            safeCurrent == safeTotal - 2 -> listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Ellipsis(ELLIPSIS_START_ID),
                LucianPageSlot.Page(safeCurrent),
                LucianPageSlot.Page(safeTotal)
            )
            else -> listOf(
                LucianPageSlot.Page(1),
                LucianPageSlot.Page(safeCurrent),
                LucianPageSlot.Ellipsis(ELLIPSIS_END_ID),
                LucianPageSlot.Page(safeTotal)
            )
        }
    }

    val middleCount = safeMaxSlots - 4
    val leftRadius = (middleCount - 1) / 2
    val rightRadius = middleCount - 1 - leftRadius
    val startThreshold = 3 + leftRadius
    val endThreshold = safeTotal - 2 - rightRadius

    return when {
        safeCurrent <= startThreshold -> buildList(safeMaxSlots) {
            for (page in 1..(safeMaxSlots - 2)) {
                add(LucianPageSlot.Page(page))
            }
            add(LucianPageSlot.Ellipsis(ELLIPSIS_END_ID))
            add(LucianPageSlot.Page(safeTotal))
        }
        safeCurrent >= endThreshold -> buildList(safeMaxSlots) {
            add(LucianPageSlot.Page(1))
            add(LucianPageSlot.Ellipsis(ELLIPSIS_START_ID))
            for (page in (safeTotal - (safeMaxSlots - 3))..safeTotal) {
                add(LucianPageSlot.Page(page))
            }
        }
        else -> buildList(safeMaxSlots) {
            add(LucianPageSlot.Page(1))
            add(LucianPageSlot.Ellipsis(ELLIPSIS_START_ID))
            for (page in (safeCurrent - leftRadius)..(safeCurrent + rightRadius)) {
                add(LucianPageSlot.Page(page))
            }
            add(LucianPageSlot.Ellipsis(ELLIPSIS_END_ID))
            add(LucianPageSlot.Page(safeTotal))
        }
    }
}

@Composable
fun LucianPaginationBar(
    currentPage: Int,
    totalPages: Int,
    onSelectPage: (Int) -> Unit,
    onOpenJumpDialog: () -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    compact: Boolean = false,
    fillWidth: Boolean = false,
    onSelectSlotImmediate: ((Int) -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val safeTotal = totalPages.coerceAtLeast(1)
    val safePage = currentPage.coerceIn(1, safeTotal)

    var lastKnownPage by remember { mutableIntStateOf(safePage) }
    var persistedRollDirection by remember { mutableIntStateOf(1) }
    val effectiveRollDirection = when {
        safePage > lastKnownPage -> 1
        safePage < lastKnownPage -> -1
        else -> persistedRollDirection
    }
    LaunchedEffect(safePage) {
        if (safePage != lastKnownPage) {
            persistedRollDirection = if (safePage > lastKnownPage) 1 else -1
            lastKnownPage = safePage
        }
    }

    BoxWithConstraints(
        modifier = modifier.heightIn(min = 52.dp),
        contentAlignment = Alignment.Center
    ) {
        val availableWidth = maxWidth
        val maxSlots = resolveLucianPaginationMaxSlots(availableWidth)
        val slots = remember(safePage, safeTotal, maxSlots) {
            computeLucianPaginationSlots(
                currentPage = safePage,
                totalPages = safeTotal,
                maxSlots = maxSlots
            )
        }
        val slotCount = slots.size
        val activeIndex = slots.indexOfFirst {
            it is LucianPageSlot.Page && it.number == safePage
        }.coerceAtLeast(0)

        val outerPadH = if (compact || availableWidth < 340.dp) 4.dp else 6.dp
        val navGap = if (availableWidth < 260.dp) 2.dp else 4.dp
        val arrowWidth = if (availableWidth < 260.dp) 32.dp else 36.dp
        val pillHeight = 38.dp

        val maxWidthPx = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            with(density) { 340.dp.roundToPx() }
        }
        val outerPadHPx = with(density) { outerPadH.roundToPx() }
        val navGapPx = with(density) { navGap.roundToPx() }
        val arrowWidthPx = with(density) { arrowWidth.roundToPx() }
        val slotGapPxInt = with(density) { 2.dp.roundToPx() }
        val minSlotPx = with(density) { 24.dp.roundToPx() }
        val maxSlotPx = with(density) { 40.dp.roundToPx() }

        val availableForSlotsPx = (maxWidthPx - outerPadHPx * 2 - arrowWidthPx * 2 - navGapPx * 2)
            .coerceAtLeast(minSlotPx * slotCount.coerceAtLeast(1))
        val slotWidthPxInt = if (slotCount > 0) {
            ((availableForSlotsPx - slotGapPxInt * (slotCount - 1)) / slotCount)
                .coerceIn(minSlotPx, maxSlotPx)
        } else {
            maxSlotPx
        }
        val snappedSlotWidth = with(density) { slotWidthPxInt.toDp() }
        val snappedSlotGap = with(density) { slotGapPxInt.toDp() }
        val slotStridePx = (slotWidthPxInt + slotGapPxInt).toFloat()
        val slotsTrackWidth = with(density) {
            (slotWidthPxInt * slotCount + slotGapPxInt * (slotCount - 1).coerceAtLeast(0)).toDp()
        }

        val targetPillX = (if (isRtl) -1f else 1f) * activeIndex * slotStridePx
        val pillXAnim = remember { Animatable(targetPillX) }
        val squashAnim = remember { Animatable(0f) }
        var pillInitialized by remember { mutableStateOf(false) }
        var lastPillPage by remember { mutableIntStateOf(safePage) }
        var lastPillSlotCount by remember { mutableIntStateOf(slotCount) }

        LaunchedEffect(safePage, activeIndex, targetPillX, slotCount, reduceMotion) {
            val isInitial = !pillInitialized
            val isLayoutOnlyChange = pillInitialized &&
                safePage == lastPillPage &&
                (slotCount != lastPillSlotCount || abs(pillXAnim.targetValue - targetPillX) > 0.5f)

            if (isInitial || reduceMotion || isLayoutOnlyChange) {
                pillInitialized = true
                lastPillPage = safePage
                lastPillSlotCount = slotCount
                pillXAnim.snapTo(targetPillX)
                squashAnim.snapTo(0f)
            } else if (safePage != lastPillPage) {
                lastPillPage = safePage
                lastPillSlotCount = slotCount
                launch {
                    pillXAnim.animateTo(
                        targetValue = targetPillX,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = PILL_GLIDE_DURATION_MS,
                            easing = LucianMotionTokens.Spring,
                            reduceMotion = false
                        )
                    )
                }
                launch {
                    val startSquash = LucianMotionTokens.clampUnit(squashAnim.value)
                    squashAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = keyframes {
                            durationMillis = PILL_GLIDE_DURATION_MS
                            startSquash at 0 using LucianMotionTokens.Ease
                            1f at PILL_SQUASH_PEAK_MS using LucianMotionTokens.Ease
                            0f at PILL_GLIDE_DURATION_MS using LucianMotionTokens.Ease
                        }
                    )
                }
            }
        }

        val loadingIndicatorAlpha = remember { Animatable(0f) }
        val loadingOrbitProgress = remember { Animatable(0f) }
        LaunchedEffect(isLoading, reduceMotion) {
            if (isLoading) {
                delay(120L)
                if (reduceMotion) {
                    loadingOrbitProgress.snapTo(0f)
                    loadingIndicatorAlpha.snapTo(1f)
                } else {
                    coroutineScope {
                        launch {
                            loadingIndicatorAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = 140,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                        launch {
                            loadingOrbitProgress.snapTo(0f)
                            loadingOrbitProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(
                                        durationMillis = 900,
                                        easing = LinearEasing
                                    ),
                                    repeatMode = RepeatMode.Restart
                                )
                            )
                        }
                    }
                }
            } else {
                if (reduceMotion) {
                    loadingIndicatorAlpha.snapTo(0f)
                    loadingOrbitProgress.snapTo(0f)
                } else if (loadingIndicatorAlpha.value > 0.005f) {
                    loadingIndicatorAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 160,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                    loadingOrbitProgress.snapTo(0f)
                } else {
                    loadingIndicatorAlpha.snapTo(0f)
                    loadingOrbitProgress.snapTo(0f)
                }
            }
        }

        val containerModifier = Modifier
            .height(52.dp)
            .let { if (fillWidth) it.fillMaxWidth() else it }
            .clip(PaginationBarCapsuleShape)
            .background(fluent.surfaceElevated)
            .border(1.dp, fluent.border, PaginationBarCapsuleShape)
            .padding(horizontal = outerPadH)

        Row(
            modifier = containerModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(navGap)
        ) {
            LucianPaginationArrowButton(
                isPrevious = true,
                enabled = safePage > 1,
                width = arrowWidth,
                pillHeight = pillHeight,
                isRtl = isRtl,
                reduceMotion = reduceMotion,
                onClick = {
                    if (safePage > 1) {
                        onSelectPage(safePage - 1)
                    }
                }
            )

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .let { if (fillWidth) it.weight(1f) else it },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(slotsTrackWidth)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    val accentColor = fluent.accent
                    val onAccentColor = fluent.onAccent
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(width = snappedSlotWidth, height = pillHeight)
                            .graphicsLayer {
                                val squash = LucianMotionTokens.clampUnit(squashAnim.value)
                                val ringVis = LucianMotionTokens.clampUnit(loadingIndicatorAlpha.value)
                                translationX = pillXAnim.value
                                scaleX = 1f + 0.24f * squash
                                scaleY = 1f - 0.12f * squash
                                alpha = LucianMotionTokens.clampUnit(1f - 0.10f * ringVis)
                            }
                            .drawWithCache {
                                val cornerPx = 14.dp.toPx()
                                val pillCorner = CornerRadius(cornerPx, cornerPx)
                                val strokePx = 1.6.dp.toPx()
                                val halfStroke = strokePx * 0.5f
                                val innerCorner = (cornerPx - halfStroke).coerceAtLeast(0f)
                                val ringPath = Path().apply {
                                    addRoundRect(
                                        RoundRect(
                                            left = halfStroke,
                                            top = halfStroke,
                                            right = (size.width - halfStroke).coerceAtLeast(halfStroke),
                                            bottom = (size.height - halfStroke).coerceAtLeast(halfStroke),
                                            cornerRadius = CornerRadius(innerCorner, innerCorner)
                                        )
                                    )
                                }
                                val pathMeasure = PathMeasure().apply {
                                    setPath(ringPath, forceClosed = true)
                                }
                                val pathLength = pathMeasure.length
                                val segmentPath = Path()
                                val trackStroke = Stroke(width = strokePx)
                                val arcStroke = Stroke(width = strokePx, cap = StrokeCap.Round)

                                onDrawBehind {
                                    drawRoundRect(
                                        color = accentColor,
                                        cornerRadius = pillCorner
                                    )
                                    val indicatorAlpha = LucianMotionTokens.clampUnit(loadingIndicatorAlpha.value)
                                    if (indicatorAlpha > 0.005f) {
                                        if (reduceMotion || pathLength <= 1f) {
                                            drawPath(
                                                path = ringPath,
                                                color = onAccentColor.copy(
                                                    alpha = LucianMotionTokens.clampUnit(0.55f * indicatorAlpha)
                                                ),
                                                style = trackStroke
                                            )
                                        } else {
                                            drawPath(
                                                path = ringPath,
                                                color = onAccentColor.copy(
                                                    alpha = LucianMotionTokens.clampUnit(0.24f * indicatorAlpha)
                                                ),
                                                style = trackStroke
                                            )
                                            val phase = loadingOrbitProgress.value.coerceIn(0f, 1f)
                                            val startDist = phase * pathLength
                                            val endDist = startDist + pathLength * 0.32f
                                            segmentPath.reset()
                                            if (endDist <= pathLength) {
                                                pathMeasure.getSegment(startDist, endDist, segmentPath, true)
                                            } else {
                                                pathMeasure.getSegment(startDist, pathLength, segmentPath, true)
                                                pathMeasure.getSegment(0f, endDist - pathLength, segmentPath, true)
                                            }
                                            drawPath(
                                                path = segmentPath,
                                                color = onAccentColor.copy(
                                                    alpha = LucianMotionTokens.clampUnit(0.86f * indicatorAlpha)
                                                ),
                                                style = arcStroke
                                            )
                                        }
                                    }
                                }
                            }
                    )

                    Row(
                        modifier = Modifier.fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(snappedSlotGap)
                    ) {
                        for (index in 0 until slotCount) {
                            val slot = slots[index]
                            val isSelected = slot is LucianPageSlot.Page && slot.number == safePage
                            key(slotCount, index) {
                                LucianPaginationSlotCell(
                                    slot = slot,
                                    isSelected = isSelected,
                                    isLoading = isLoading,
                                    totalPages = safeTotal,
                                    slotWidth = snappedSlotWidth,
                                    pillHeight = pillHeight,
                                    rollDirection = effectiveRollDirection,
                                    reduceMotion = reduceMotion,
                                    onSelectPage = onSelectSlotImmediate ?: onSelectPage,
                                    onOpenJumpDialog = onOpenJumpDialog
                                )
                            }
                        }
                    }
                }
            }

            LucianPaginationArrowButton(
                isPrevious = false,
                enabled = safePage < safeTotal,
                width = arrowWidth,
                pillHeight = pillHeight,
                isRtl = isRtl,
                reduceMotion = reduceMotion,
                onClick = {
                    if (safePage < safeTotal) {
                        onSelectPage(safePage + 1)
                    }
                }
            )
        }
    }
}

@Composable
private fun LucianPaginationArrowButton(
    isPrevious: Boolean,
    enabled: Boolean,
    width: Dp,
    pillHeight: Dp,
    isRtl: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val arrowAlphaState = animateFloatAsState(
        targetValue = if (enabled) 1f else 0.30f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianPaginationArrowAlpha"
    )
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && enabled && !reduceMotion) 0.90f else 1f,
        animationSpec = if (pressed) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 90,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 340,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianPaginationArrowScale"
    )
    val pressBg by animateColorAsState(
        targetValue = if (pressed && enabled) fluent.sunken else Color.Transparent,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 140,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianPaginationArrowBg"
    )

    val label = if (isPrevious) "Previous page" else "Next page"
    val pointLeft = if (isRtl) !isPrevious else isPrevious

    Box(
        modifier = Modifier
            .width(width)
            .heightIn(min = 44.dp)
            .fillMaxHeight()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = width, height = pillHeight)
                .graphicsLayer {
                    val scale = pressScaleState.value
                    scaleX = scale
                    scaleY = scale
                    alpha = LucianMotionTokens.clampUnit(arrowAlphaState.value)
                }
                .clip(PaginationSlotShape)
                .background(pressBg),
            contentAlignment = Alignment.Center
        ) {
            val iconColor = fluent.textPrimary
            Spacer(
                modifier = Modifier
                    .size(16.dp)
                    .drawWithCache {
                        val w = size.width
                        val h = size.height
                        val path = Path().apply {
                            if (pointLeft) {
                                moveTo(w * (10f / 16f), h * (3.5f / 16f))
                                lineTo(w * (5.5f / 16f), h * 0.5f)
                                lineTo(w * (10f / 16f), h * (12.5f / 16f))
                            } else {
                                moveTo(w * (6f / 16f), h * (3.5f / 16f))
                                lineTo(w * (10.5f / 16f), h * 0.5f)
                                lineTo(w * (6f / 16f), h * (12.5f / 16f))
                            }
                        }
                        val stroke = Stroke(
                            width = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                        onDrawBehind {
                            drawPath(
                                path = path,
                                color = iconColor,
                                style = stroke
                            )
                        }
                    }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LucianPaginationSlotCell(
    slot: LucianPageSlot,
    isSelected: Boolean,
    isLoading: Boolean,
    totalPages: Int,
    slotWidth: Dp,
    pillHeight: Dp,
    rollDirection: Int,
    reduceMotion: Boolean,
    onSelectPage: (Int) -> Unit,
    onOpenJumpDialog: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val targetText = when (slot) {
        is LucianPageSlot.Page -> slot.number.toString()
        is LucianPageSlot.Ellipsis -> ELLIPSIS_GLYPH
    }

    var displayedText by remember { mutableStateOf(targetText) }
    var previousText by remember { mutableStateOf(targetText) }
    var activeRollDir by remember { mutableIntStateOf(rollDirection) }
    val rollAnim = remember { Animatable(0f) }
    val latestRollDirection by rememberUpdatedState(rollDirection)

    LaunchedEffect(targetText, reduceMotion) {
        if (targetText == displayedText) {
            if (reduceMotion) {
                rollAnim.snapTo(0f)
                previousText = targetText
            }
            return@LaunchedEffect
        }
        previousText = displayedText
        displayedText = targetText
        activeRollDir = if (latestRollDirection >= 0) 1 else -1
        if (reduceMotion) {
            rollAnim.snapTo(0f)
            previousText = targetText
        } else {
            rollAnim.snapTo(1f)
            rollAnim.animateTo(
                targetValue = 0f,
                animationSpec = LucianMotionTokens.tweenOrInstant(
                    durationMillis = DIGIT_ROLL_DURATION_MS,
                    easing = LucianMotionTokens.Spring,
                    reduceMotion = false
                )
            )
            if (displayedText == targetText) {
                previousText = targetText
            }
        }
    }

    val targetTextColor = when {
        isSelected -> fluent.onAccent
        slot is LucianPageSlot.Ellipsis -> if (pressed) fluent.textPrimary else fluent.textTertiary
        pressed -> fluent.textPrimary
        else -> fluent.textSecondary
    }
    val textColor by animateColorAsState(
        targetValue = targetTextColor,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 220,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianPaginationSlotTextColor"
    )
    val pressWashColor by animateColorAsState(
        targetValue = if (pressed && !isSelected) fluent.sunken else Color.Transparent,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 140,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianPaginationSlotPressBg"
    )
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) 0.92f else 1f,
        animationSpec = if (pressed) {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 90,
                easing = LucianMotionTokens.Ease,
                reduceMotion = reduceMotion
            )
        } else {
            LucianMotionTokens.tweenOrInstant(
                durationMillis = 300,
                easing = LucianMotionTokens.Spring,
                reduceMotion = reduceMotion
            )
        },
        label = "lucianPaginationSlotScale"
    )

    val slotDescription = when (slot) {
        is LucianPageSlot.Page -> "Page ${slot.number} of $totalPages"
        is LucianPageSlot.Ellipsis -> "Jump to page"
    }
    val slotClickLabel = when (slot) {
        is LucianPageSlot.Ellipsis -> "Jump to page"
        is LucianPageSlot.Page -> if (isSelected) "Jump to page" else "Go to page ${slot.number}"
    }

    val renderedCurrentText = if (reduceMotion) targetText else displayedText
    val showPrevious = !reduceMotion && previousText != displayedText

    Box(
        modifier = Modifier
            .width(slotWidth)
            .heightIn(min = 44.dp)
            .fillMaxHeight()
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = slotDescription
                this.selected = isSelected
                if (isSelected && isLoading) {
                    stateDescription = "Loading"
                }
            }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = slotClickLabel,
                onLongClickLabel = "Jump to page",
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    when (slot) {
                        is LucianPageSlot.Ellipsis -> onOpenJumpDialog()
                        is LucianPageSlot.Page -> {
                            if (isSelected) {
                                onOpenJumpDialog()
                            } else {
                                onSelectPage(slot.number)
                            }
                        }
                    }
                },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onOpenJumpDialog()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = slotWidth, height = pillHeight)
                .graphicsLayer {
                    val scale = pressScaleState.value
                    scaleX = scale
                    scaleY = scale
                }
                .clip(PaginationSlotShape)
                .background(pressWashColor)
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            val fontScale = LocalDensity.current.fontScale
            val currentFontSize = resolveLucianSlotFontSize(renderedCurrentText, fontScale)
            val currentStyle = MaterialTheme.typography.labelLarge.copy(
                fontSize = currentFontSize,
                lineHeight = (currentFontSize.value * 1.2f).sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
                letterSpacing = when {
                    renderedCurrentText.length >= 5 -> (-0.35).sp
                    renderedCurrentText.length == 4 -> (-0.25).sp
                    else -> 0.sp
                }
            )

            Text(
                text = renderedCurrentText,
                style = currentStyle,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .graphicsLayer {
                        val progress = rollAnim.value
                        val travelPx = 20.dp.toPx()
                        translationY = if (reduceMotion) 0f else activeRollDir * progress * travelPx
                        alpha = if (reduceMotion) 1f else LucianMotionTokens.clampUnit(1f - progress)
                    }
            )

            if (showPrevious) {
                val previousFontSize = resolveLucianSlotFontSize(previousText, fontScale)
                val previousStyle = MaterialTheme.typography.labelLarge.copy(
                    fontSize = previousFontSize,
                    lineHeight = (previousFontSize.value * 1.2f).sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                    letterSpacing = when {
                        previousText.length >= 5 -> (-0.35).sp
                        previousText.length == 4 -> (-0.25).sp
                        else -> 0.sp
                    }
                )
                Text(
                    text = previousText,
                    style = previousStyle,
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .clearAndSetSemantics {}
                        .graphicsLayer {
                            val progress = rollAnim.value
                            val travelPx = 20.dp.toPx()
                            translationY = (progress - 1f) * activeRollDir * travelPx
                            alpha = LucianMotionTokens.clampUnit(progress)
                        }
                )
            }
        }
    }
}
