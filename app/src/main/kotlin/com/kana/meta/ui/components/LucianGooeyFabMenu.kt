/* Lucian UX/UI Prompt #460 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#460 */
package com.kana.meta.ui.components

import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kana.meta.R
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val LUCIAN_GOOEY_ALPHA_SCALE: Float = 24f
internal const val LUCIAN_GOOEY_ALPHA_OFFSET: Float = -2805f
internal const val LUCIAN_GOOEY_MAX_ITEMS: Int = 4
internal const val LUCIAN_GOOEY_LABEL_ABOVE_THRESHOLD_DEG: Float = -102f

private const val GOOEY_OPEN_MS: Int = 420
private const val GOOEY_CLOSE_MS: Int = 260
private const val GOOEY_STAGGER_OPEN_MS: Int = 45
private const val GOOEY_STAGGER_CLOSE_MS: Int = 28
private const val GOOEY_NECK_START: Float = 0.08f
private const val GOOEY_NECK_END: Float = 0.72f

@Immutable
data class LucianGooeyFabAction(
    val key: String,
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val accent: Boolean = false,
    val onClick: () -> Unit
)

internal data class GooeyBubbleGeometry(
    val angleDeg: Float,
    val offsetX: Float,
    val offsetY: Float,
    val labelAbove: Boolean
)

internal fun selectVisibleGooeyActions(
    actions: List<LucianGooeyFabAction>,
    maxItems: Int = LUCIAN_GOOEY_MAX_ITEMS
): List<LucianGooeyFabAction> {
    if (maxItems <= 0) return emptyList()
    if (actions.size <= maxItems) return actions
    val jumpIdx = actions.indexOfFirst { it.key == "jump" }
    if (jumpIdx >= maxItems) {
        val withoutRandom = actions.filterNot { it.key == "random" }
        if (withoutRandom.size >= maxItems && withoutRandom.indexOfFirst { it.key == "jump" } in 0 until maxItems) {
            return withoutRandom.take(maxItems)
        }
        return actions.take(maxItems - 1) + actions[jumpIdx]
    }
    return actions.take(maxItems)
}

internal fun computeGooeyBubbleOffsets(
    itemCount: Int,
    availableUpPx: Float,
    availableLeftPx: Float,
    density: Float,
    isRtl: Boolean = false
): List<GooeyBubbleGeometry> {
    val count = itemCount.coerceIn(0, LUCIAN_GOOEY_MAX_ITEMS)
    if (count == 0) return emptyList()
    val safeDensity = density.coerceAtLeast(0.5f)
    val idealRadiusPx = 98f * safeDensity
    val safeHorizontalPx = availableLeftPx.coerceAtLeast(0f)
    val safeUpPx = availableUpPx.coerceAtLeast(0f)
    val rxPx = minOf(idealRadiusPx, safeHorizontalPx)
    val ryPx = minOf(idealRadiusPx, safeUpPx)
    val ltrAngles = when (count) {
        1 -> listOf(-135f)
        2 -> listOf(-115f, -155f)
        3 -> listOf(-95f, -135f, -175f)
        else -> listOf(-90f, -120f, -150f, -180f)
    }
    val angles = if (isRtl) {
        ltrAngles.map { -180f - it }
    } else {
        ltrAngles
    }
    return angles.map { angleDeg ->
        val radians = angleDeg.toDouble() * (PI / 180.0)
        val rawX = (cos(radians) * rxPx.toDouble()).toFloat()
        val rawY = (sin(radians) * ryPx.toDouble()).toFloat()
        val snappedX = when {
            abs(rawX) < 1e-3f -> 0f
            isRtl -> rawX.coerceIn(0f, safeHorizontalPx)
            else -> rawX.coerceIn(-safeHorizontalPx, 0f)
        }
        val snappedY = if (abs(rawY) < 1e-3f) 0f else rawY.coerceIn(-safeUpPx, 0f)
        val labelAbove = if (isRtl) {
            angleDeg <= (-180f - LUCIAN_GOOEY_LABEL_ABOVE_THRESHOLD_DEG)
        } else {
            angleDeg >= LUCIAN_GOOEY_LABEL_ABOVE_THRESHOLD_DEG
        }
        GooeyBubbleGeometry(
            angleDeg = angleDeg,
            offsetX = snappedX,
            offsetY = snappedY,
            labelAbove = labelAbove
        )
    }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun buildLucianGooeyRenderEffect(blurRadiusPx: Float): ComposeRenderEffect {
    val safeBlur = blurRadiusPx.coerceAtLeast(0.5f)
    val blurEffect = AndroidRenderEffect.createBlurEffect(
        safeBlur,
        safeBlur,
        Shader.TileMode.DECAL
    )
    val colorMatrix = AndroidColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, LUCIAN_GOOEY_ALPHA_SCALE, LUCIAN_GOOEY_ALPHA_OFFSET
        )
    )
    val colorMatrixEffect = AndroidRenderEffect.createColorFilterEffect(
        ColorMatrixColorFilter(colorMatrix)
    )
    return AndroidRenderEffect.createChainEffect(
        colorMatrixEffect,
        blurEffect
    ).asComposeRenderEffect()
}

private fun DrawScope.drawMetaballNeckBridge(
    path: Path,
    color: Color,
    anchorCenter: Offset,
    anchorRadius: Float,
    bubbleCenter: Offset,
    bubbleRadius: Float,
    progress: Float
) {
    if (progress < GOOEY_NECK_START || progress > GOOEY_NECK_END) return
    val dx = bubbleCenter.x - anchorCenter.x
    val dy = bubbleCenter.y - anchorCenter.y
    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
    if (dist <= 1f || dist >= (anchorRadius + bubbleRadius) * 2.6f) return

    val u = ((progress - GOOEY_NECK_START) / (GOOEY_NECK_END - GOOEY_NECK_START)).coerceIn(0f, 1f)
    val pinch = (1f - u).coerceIn(0f, 1f)
    val ux = dx / dist
    val uy = dy / dist
    val nx = -uy
    val ny = ux

    val w1 = anchorRadius * (0.78f - 0.34f * u)
    val w2 = bubbleRadius * (0.78f - 0.34f * u)
    val aCx = anchorCenter.x + ux * (anchorRadius * 0.32f)
    val aCy = anchorCenter.y + uy * (anchorRadius * 0.32f)
    val bCx = bubbleCenter.x - ux * (bubbleRadius * 0.32f)
    val bCy = bubbleCenter.y - uy * (bubbleRadius * 0.32f)

    val midX = (aCx + bCx) * 0.5f
    val midY = (aCy + bCy) * 0.5f
    val waist = minOf(w1, w2) * (0.58f * pinch * pinch)

    val aLeftX = aCx + nx * w1
    val aLeftY = aCy + ny * w1
    val aRightX = aCx - nx * w1
    val aRightY = aCy - ny * w1
    val bLeftX = bCx + nx * w2
    val bLeftY = bCy + ny * w2
    val bRightX = bCx - nx * w2
    val bRightY = bCy - ny * w2
    val ctrlLeftX = midX + nx * waist
    val ctrlLeftY = midY + ny * waist
    val ctrlRightX = midX - nx * waist
    val ctrlRightY = midY - ny * waist

    path.reset()
    path.moveTo(aLeftX, aLeftY)
    path.quadraticTo(ctrlLeftX, ctrlLeftY, bLeftX, bLeftY)
    path.lineTo(bRightX, bRightY)
    path.quadraticTo(ctrlRightX, ctrlRightY, aRightX, aRightY)
    path.close()
    drawPath(path = path, color = color)
}

@Composable
fun LucianGooeyFabMenu(
    expanded: Boolean,
    actions: List<LucianGooeyFabAction>,
    anchorCenterX: Float,
    anchorCenterY: Float,
    anchorSizePx: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    safeTopPx: Float,
    edgeMarginPx: Float,
    interactionsArmed: Boolean,
    onDismissRequest: () -> Unit,
    onActionSelected: (LucianGooeyFabAction) -> Unit,
    onClosedSettled: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val parentLayoutDirection = LocalLayoutDirection.current
    val isRtl = parentLayoutDirection == LayoutDirection.Rtl

    val visibleItems = remember(actions) { selectVisibleGooeyActions(actions, LUCIAN_GOOEY_MAX_ITEMS) }
    val itemCount = visibleItems.size

    val bubbleVisualRadiusPx = with(density) { 21.dp.toPx() }
    val bubbleHitSizeDp = 48.dp
    val bubbleHitHalfPx = with(density) { (bubbleHitSizeDp * 0.5f).toPx() }
    val labelGapAbovePx = with(density) { 6.dp.toPx() }
    val labelGapSidePx = with(density) { 8.dp.toPx() }
    val topLabelReservePx = if (itemCount >= 3) with(density) { 30.dp.toPx() } else 0f
    val labelSlidePx = with(density) { 8.dp.toPx() }
    val verticalBiasPx = with(density) { 6.dp.toPx() }
    val blurPx = with(density) { 9.dp.toPx() }
    val bleedPx = with(density) { 48.dp.toPx() }
    val shadowOffsetYPx = with(density) { 4.dp.toPx() }
    val tightVerticalThresholdPx = with(density) { 84.dp.toPx() }

    val availableUpPx = (anchorCenterY - safeTopPx - bubbleHitHalfPx - topLabelReservePx).coerceAtLeast(0f)
    val availableHorizontalPx = if (isRtl) {
        (viewportWidthPx - anchorCenterX - edgeMarginPx - bubbleHitHalfPx).coerceAtLeast(0f)
    } else {
        (anchorCenterX - edgeMarginPx - bubbleHitHalfPx).coerceAtLeast(0f)
    }
    val geometries = remember(itemCount, availableUpPx, availableHorizontalPx, density.density, isRtl) {
        computeGooeyBubbleOffsets(
            itemCount = itemCount,
            availableUpPx = availableUpPx,
            availableLeftPx = availableHorizontalPx,
            density = density.density,
            isRtl = isRtl
        )
    }

    val bubbleAnims = remember { List(LUCIAN_GOOEY_MAX_ITEMS) { Animatable(0f) } }
    val bubblePopAnims = remember { List(LUCIAN_GOOEY_MAX_ITEMS) { Animatable(1f) } }
    val fabSquishAnim = remember { Animatable(1f) }
    val fabRotationAnim = remember { Animatable(0f) }
    val reusableNeckPath = remember { Path() }

    var hasOpenedOnce by remember { mutableStateOf(false) }
    var poppedIndex by remember { mutableIntStateOf(-1) }
    val latestOnClosedSettled by rememberUpdatedState(onClosedSettled)

    val bubbleInteractionSources = remember {
        List(LUCIAN_GOOEY_MAX_ITEMS) { MutableInteractionSource() }
    }
    val bubblePressedScales = List(LUCIAN_GOOEY_MAX_ITEMS) { index ->
        val isPressed by bubbleInteractionSources[index].collectIsPressedAsState()
        val scaleState = animateFloatAsState(
            targetValue = if (isPressed && !reduceMotion && expanded) 1.12f else 1f,
            animationSpec = LucianMotionTokens.tweenOrInstant(
                durationMillis = 200,
                easing = LucianMotionTokens.Overshoot16,
                reduceMotion = reduceMotion
            ),
            label = "lucianGooeyBubblePressScale_$index"
        )
        scaleState
    }

    val fabInteractionSource = remember { MutableInteractionSource() }
    val fabPressed by fabInteractionSource.collectIsPressedAsState()
    val fabPressScale by animateFloatAsState(
        targetValue = if (fabPressed && !reduceMotion) 0.92f else 1f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 150,
            easing = LucianMotionTokens.Ease,
            reduceMotion = reduceMotion
        ),
        label = "lucianGooeyFabPressScale"
    )

    LaunchedEffect(poppedIndex, reduceMotion) {
        if (poppedIndex in 0 until LUCIAN_GOOEY_MAX_ITEMS && !reduceMotion) {
            val anim = bubblePopAnims[poppedIndex]
            anim.snapTo(1f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = keyframes {
                    durationMillis = 200
                    1.20f at 70
                    1.00f at 200
                }
            )
        }
    }

    LaunchedEffect(expanded, itemCount, reduceMotion) {
        if (expanded) {
            hasOpenedOnce = true
            coroutineScope {
                for (i in 0 until itemCount) {
                    launch {
                        bubbleAnims[i].animateTo(
                            targetValue = 1f,
                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                durationMillis = GOOEY_OPEN_MS,
                                delayMillis = i * GOOEY_STAGGER_OPEN_MS,
                                easing = LucianMotionTokens.Spring,
                                reduceMotion = reduceMotion
                            )
                        )
                    }
                }
                for (i in itemCount until LUCIAN_GOOEY_MAX_ITEMS) {
                    bubbleAnims[i].snapTo(0f)
                }
                launch {
                    fabRotationAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = GOOEY_OPEN_MS,
                            easing = LucianMotionTokens.Spring,
                            reduceMotion = reduceMotion
                        )
                    )
                }
                launch {
                    if (reduceMotion) {
                        fabSquishAnim.snapTo(1f)
                    } else {
                        fabSquishAnim.snapTo(1f)
                        fabSquishAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = keyframes {
                                durationMillis = GOOEY_OPEN_MS
                                0.88f at 110
                                1.06f at 260
                                1.00f at GOOEY_OPEN_MS
                            }
                        )
                    }
                }
            }
        } else if (hasOpenedOnce) {
            coroutineScope {
                for (i in 0 until itemCount) {
                    val reverseIndex = (itemCount - 1 - i).coerceAtLeast(0)
                    launch {
                        bubbleAnims[i].animateTo(
                            targetValue = 0f,
                            animationSpec = LucianMotionTokens.tweenOrInstant(
                                durationMillis = GOOEY_CLOSE_MS,
                                delayMillis = reverseIndex * GOOEY_STAGGER_CLOSE_MS,
                                easing = LucianMotionTokens.AnticipateClose,
                                reduceMotion = reduceMotion
                            )
                        )
                    }
                }
                launch {
                    fabRotationAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = LucianMotionTokens.tweenOrInstant(
                            durationMillis = GOOEY_CLOSE_MS,
                            easing = LucianMotionTokens.Ease,
                            reduceMotion = reduceMotion
                        )
                    )
                }
                launch {
                    if (reduceMotion) {
                        fabSquishAnim.snapTo(1f)
                    } else {
                        fabSquishAnim.snapTo(1f)
                        fabSquishAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = keyframes {
                                durationMillis = GOOEY_CLOSE_MS
                                0.92f at 90
                                1.04f at 180
                                1.00f at GOOEY_CLOSE_MS
                            }
                        )
                    }
                }
            }
            latestOnClosedSettled()
        }
    }

    val cachedGooeyRenderEffect: ComposeRenderEffect? = remember(blurPx) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            buildLucianGooeyRenderEffect(blurPx)
        } else {
            null
        }
    }

    val fabRadiusPx = (anchorSizePx * 0.5f).coerceAtLeast(with(density) { 24.dp.toPx() })
    val fabHitSizeDp = with(density) { anchorSizePx.toDp() }.coerceAtLeast(48.dp)
    val fabHitHalfPx = with(density) { (fabHitSizeDp * 0.5f).toPx() }

    val maxReachLeftPx = geometries.maxOfOrNull { (-it.offsetX).coerceAtLeast(0f) } ?: 0f
    val maxReachRightPx = geometries.maxOfOrNull { it.offsetX.coerceAtLeast(0f) } ?: 0f
    val maxReachUpPx = geometries.maxOfOrNull { (-it.offsetY).coerceAtLeast(0f) } ?: 0f
    val layerOriginX = (
        anchorCenterX - maxOf(maxReachLeftPx * 1.15f + bubbleVisualRadiusPx * 1.35f, fabRadiusPx * 1.30f) - bleedPx
        ).roundToInt()
    val layerOriginY = (anchorCenterY - maxReachUpPx * 1.15f - bubbleVisualRadiusPx * 1.35f - bleedPx).roundToInt()
    val layerRightPx = (
        anchorCenterX + maxOf(maxReachRightPx * 1.15f + bubbleVisualRadiusPx * 1.35f, fabRadiusPx * 1.30f) + bleedPx
        ).roundToInt()
    val layerBottomPx = (anchorCenterY + fabRadiusPx * 1.30f + bleedPx).roundToInt()
    val layerWidthPx = (layerRightPx - layerOriginX).coerceAtLeast(1)
    val layerHeightPx = (layerBottomPx - layerOriginY).coerceAtLeast(1)

    val anchorLocalX = anchorCenterX - layerOriginX.toFloat()
    val anchorLocalY = anchorCenterY - layerOriginY.toFloat()
    val blobColor = fluent.accent
    val shadowColor = Color.Black.copy(alpha = if (fluent.isDark) 0.34f else 0.18f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val unitShadowBrush = Brush.radialGradient(
                        0f to shadowColor,
                        0.60f to shadowColor.copy(alpha = shadowColor.alpha * 0.45f),
                        1f to Color.Transparent,
                        center = Offset.Zero,
                        radius = 1f
                    )
                    onDrawBehind {
                        val fabScale = (fabSquishAnim.value * fabPressScale).coerceIn(0.75f, 1.25f)
                        val fabShadowR = fabRadiusPx * fabScale * 1.32f
                        withTransform({
                            translate(left = anchorCenterX, top = anchorCenterY + shadowOffsetYPx)
                            scale(scaleX = fabShadowR, scaleY = fabShadowR, pivot = Offset.Zero)
                        }) {
                            drawCircle(brush = unitShadowBrush, radius = 1f, center = Offset.Zero)
                        }

                        for (i in 0 until itemCount) {
                            val geom = geometries[i]
                            val rawP = bubbleAnims[i].value
                            val clampedP = LucianMotionTokens.clampUnit(rawP)
                            if (clampedP <= 0.04f) continue
                            val moveFactor = if (reduceMotion) clampedP else rawP.coerceIn(0f, 1.08f)
                            val dx = if (isRtl) {
                                (geom.offsetX * moveFactor).coerceIn(0f, availableHorizontalPx)
                            } else {
                                (geom.offsetX * moveFactor).coerceIn(-availableHorizontalPx, 0f)
                            }
                            val dy = (geom.offsetY * moveFactor).coerceIn(-availableUpPx, 0f)
                            val pressFactor = bubblePressedScales[i].value
                            val popFactor = bubblePopAnims[i].value
                            val baseScale = if (reduceMotion) 1f else (0.50f + 0.50f * rawP).coerceIn(0.45f, 1.18f)
                            val shadowR = bubbleVisualRadiusPx * baseScale * pressFactor * popFactor * 1.28f
                            withTransform({
                                translate(
                                    left = anchorCenterX + dx,
                                    top = anchorCenterY + dy + shadowOffsetYPx
                                )
                                scale(scaleX = shadowR, scaleY = shadowR, pivot = Offset.Zero)
                            }) {
                                drawCircle(
                                    brush = unitShadowBrush,
                                    radius = 1f,
                                    center = Offset.Zero,
                                    alpha = clampedP
                                )
                            }
                        }
                    }
                }
        )

        Canvas(
            modifier = Modifier
                .layout { measurable, _ ->
                    val placeable = measurable.measure(Constraints.fixed(layerWidthPx, layerHeightPx))
                    layout(0, 0) {
                        placeable.place(layerOriginX, layerOriginY)
                    }
                }
                .graphicsLayer {
                    var maxProgress = 0f
                    for (i in 0 until itemCount) {
                        val value = bubbleAnims[i].value
                        if (value > maxProgress) maxProgress = value
                    }
                    val applyGooeyFilter = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        !reduceMotion &&
                        maxProgress > 0.001f
                    renderEffect = if (applyGooeyFilter) cachedGooeyRenderEffect else null
                    clip = false
                }
        ) {
            val anchorLocal = Offset(anchorLocalX, anchorLocalY)
            val fabScale = (fabSquishAnim.value * fabPressScale).coerceIn(0.75f, 1.25f)
            val activeFabRadius = fabRadiusPx * fabScale
            val drawPreApi31Necks = Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !reduceMotion

            for (i in 0 until itemCount) {
                val geom = geometries[i]
                val rawP = bubbleAnims[i].value
                val clampedP = LucianMotionTokens.clampUnit(rawP)
                if (clampedP <= 0.001f) continue
                val moveFactor = if (reduceMotion) clampedP else rawP.coerceIn(0f, 1.08f)
                val dx = if (isRtl) {
                    (geom.offsetX * moveFactor).coerceIn(0f, availableHorizontalPx)
                } else {
                    (geom.offsetX * moveFactor).coerceIn(-availableHorizontalPx, 0f)
                }
                val dy = (geom.offsetY * moveFactor).coerceIn(-availableUpPx, 0f)
                val pressFactor = bubblePressedScales[i].value
                val popFactor = bubblePopAnims[i].value
                val baseScale = if (reduceMotion) 1f else (0.50f + 0.50f * rawP).coerceIn(0.45f, 1.18f)
                val bubbleRadius = bubbleVisualRadiusPx * baseScale * pressFactor * popFactor
                val bubbleCenter = Offset(anchorLocal.x + dx, anchorLocal.y + dy)

                if (drawPreApi31Necks) {
                    drawMetaballNeckBridge(
                        path = reusableNeckPath,
                        color = blobColor,
                        anchorCenter = anchorLocal,
                        anchorRadius = activeFabRadius,
                        bubbleCenter = bubbleCenter,
                        bubbleRadius = bubbleRadius,
                        progress = clampedP
                    )
                }

                drawCircle(
                    color = blobColor,
                    radius = bubbleRadius,
                    center = bubbleCenter
                )
            }

            drawCircle(
                color = blobColor,
                radius = activeFabRadius,
                center = anchorLocal
            )
        }

        visibleItems.forEachIndexed { index, item ->
            val geom = geometries[index]
            var labelSize by remember(item.key) { mutableStateOf(IntSize.Zero) }

            val maxLabelWidthDp = remember(
                geom.labelAbove,
                geom.offsetX,
                anchorCenterX,
                viewportWidthPx,
                edgeMarginPx,
                bubbleVisualRadiusPx,
                labelGapSidePx,
                density.density,
                isRtl
            ) {
                if (geom.labelAbove) {
                    with(density) {
                        (viewportWidthPx - 2f * edgeMarginPx).coerceAtLeast(72f).toDp()
                    }.coerceAtMost(184.dp)
                } else if (isRtl) {
                    val rightAvailPx = (
                        viewportWidthPx - edgeMarginPx - (anchorCenterX + geom.offsetX + bubbleVisualRadiusPx + labelGapSidePx)
                        ).coerceAtLeast(64f)
                    with(density) { rightAvailPx.toDp() }.coerceAtMost(168.dp)
                } else {
                    val leftAvailPx = (anchorCenterX + geom.offsetX - bubbleVisualRadiusPx - labelGapSidePx - edgeMarginPx)
                        .coerceAtLeast(64f)
                    with(density) { leftAvailPx.toDp() }.coerceAtMost(168.dp)
                }
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (item.accent) fluent.accent.copy(alpha = 0.65f) else fluent.border
                ),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .offset {
                        val clampedP = LucianMotionTokens.clampUnit(bubbleAnims[index].value)
                        val slideOffset = if (reduceMotion) 0f else (1f - clampedP) * labelSlidePx
                        if (geom.labelAbove) {
                            val targetCenterX = anchorCenterX + geom.offsetX
                            val maxLeft = (viewportWidthPx - edgeMarginPx - labelSize.width).coerceAtLeast(edgeMarginPx)
                            val labelLeft = (targetCenterX - labelSize.width * 0.5f).coerceIn(edgeMarginPx, maxLeft)
                            val labelTop = (
                                anchorCenterY + geom.offsetY - bubbleVisualRadiusPx - labelGapAbovePx - labelSize.height
                                ).coerceAtLeast(safeTopPx)
                            IntOffset(
                                x = labelLeft.roundToInt(),
                                y = (labelTop + slideOffset).roundToInt()
                            )
                        } else if (isRtl) {
                            val labelLeftRaw = anchorCenterX + geom.offsetX + bubbleVisualRadiusPx + labelGapSidePx
                            val maxLeft = (viewportWidthPx - edgeMarginPx - labelSize.width).coerceAtLeast(edgeMarginPx)
                            val labelLeft = labelLeftRaw.coerceIn(edgeMarginPx, maxLeft)
                            val compressBias = if (
                                availableUpPx < tightVerticalThresholdPx &&
                                geom.angleDeg in -77f..-44f
                            ) {
                                -verticalBiasPx
                            } else {
                                0f
                            }
                            val maxTop = (viewportHeightPx - labelSize.height - safeTopPx).coerceAtLeast(safeTopPx)
                            val labelTop = (
                                anchorCenterY + geom.offsetY - labelSize.height * 0.5f + compressBias
                                ).coerceIn(safeTopPx, maxTop)
                            IntOffset(
                                x = (labelLeft - slideOffset).roundToInt(),
                                y = labelTop.roundToInt()
                            )
                        } else {
                            val labelRight = anchorCenterX + geom.offsetX - bubbleVisualRadiusPx - labelGapSidePx
                            val labelLeft = (labelRight - labelSize.width).coerceAtLeast(edgeMarginPx)
                            val compressBias = if (
                                availableUpPx < tightVerticalThresholdPx &&
                                geom.angleDeg in -136f..-103f
                            ) {
                                -verticalBiasPx
                            } else {
                                0f
                            }
                            val maxTop = (viewportHeightPx - labelSize.height - safeTopPx).coerceAtLeast(safeTopPx)
                            val labelTop = (
                                anchorCenterY + geom.offsetY - labelSize.height * 0.5f + compressBias
                                ).coerceIn(safeTopPx, maxTop)
                            IntOffset(
                                x = (labelLeft + slideOffset).roundToInt(),
                                y = labelTop.roundToInt()
                            )
                        }
                    }
                    .onSizeChanged { labelSize = it }
                    .widthIn(max = maxLabelWidthDp)
                    .graphicsLayer {
                        val clampedP = LucianMotionTokens.clampUnit(bubbleAnims[index].value)
                        val revealAlpha = if (reduceMotion) {
                            clampedP
                        } else {
                            ((clampedP - 0.50f) / 0.42f).coerceIn(0f, 1f)
                        }
                        alpha = if (labelSize.width > 0) revealAlpha else 0f
                        val labelScale = if (reduceMotion) 1f else 0.90f + 0.10f * revealAlpha
                        scaleX = labelScale
                        scaleY = labelScale
                    }
                    .clearAndSetSemantics {}
                    .clickable(
                        interactionSource = bubbleInteractionSources[index],
                        indication = null,
                        enabled = expanded && interactionsArmed,
                        onClick = {
                            if (!interactionsArmed || !expanded) return@clickable
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            poppedIndex = index
                            onActionSelected(item)
                        }
                    )
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides parentLayoutDirection) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.accent) fluent.accent else fluent.textPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .offset {
                        val rawP = bubbleAnims[index].value
                        val clampedP = LucianMotionTokens.clampUnit(rawP)
                        val moveFactor = if (reduceMotion) clampedP else rawP.coerceIn(0f, 1.08f)
                        val dx = if (isRtl) {
                            (geom.offsetX * moveFactor).coerceIn(0f, availableHorizontalPx)
                        } else {
                            (geom.offsetX * moveFactor).coerceIn(-availableHorizontalPx, 0f)
                        }
                        val dy = (geom.offsetY * moveFactor).coerceIn(-availableUpPx, 0f)
                        IntOffset(
                            x = (anchorCenterX + dx - bubbleHitHalfPx).roundToInt(),
                            y = (anchorCenterY + dy - bubbleHitHalfPx).roundToInt()
                        )
                    }
                    .size(bubbleHitSizeDp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = item.label
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = bubbleInteractionSources[index],
                        indication = null,
                        role = Role.Button,
                        enabled = expanded && interactionsArmed,
                        onClick = {
                            if (!interactionsArmed || !expanded) return@clickable
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            poppedIndex = index
                            onActionSelected(item)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(item.iconRes),
                    contentDescription = null,
                    tint = fluent.onAccent,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            val rawP = bubbleAnims[index].value
                            val clampedP = LucianMotionTokens.clampUnit(rawP)
                            val iconAlpha = if (reduceMotion) {
                                clampedP
                            } else {
                                ((clampedP - 0.32f) / 0.45f).coerceIn(0f, 1f)
                            }
                            alpha = iconAlpha
                            val iconScale = if (reduceMotion) {
                                1f
                            } else {
                                (0.72f + 0.28f * iconAlpha) * bubblePressedScales[index].value * bubblePopAnims[index].value
                            }
                            scaleX = iconScale
                            scaleY = iconScale
                        }
                )
            }
        }

        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (anchorCenterX - fabHitHalfPx).roundToInt(),
                        y = (anchorCenterY - fabHitHalfPx).roundToInt()
                    )
                }
                .size(fabHitSizeDp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = "Close quick actions"
                    role = Role.Button
                }
                .clickable(
                    interactionSource = fabInteractionSource,
                    indication = null,
                    role = Role.Button,
                    enabled = expanded && interactionsArmed,
                    onClick = {
                        if (!interactionsArmed || !expanded) return@clickable
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismissRequest()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = fluent.onAccent,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        val rotProgress = if (reduceMotion) {
                            LucianMotionTokens.clampUnit(fabRotationAnim.value)
                        } else {
                            fabRotationAnim.value
                        }
                        rotationZ = 45f * rotProgress
                        val iconScale = (fabSquishAnim.value * fabPressScale).coerceIn(0.80f, 1.20f)
                        scaleX = iconScale
                        scaleY = iconScale
                    }
            )
        }
    }
    }
}
