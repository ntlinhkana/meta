/* Lucian UX/UI Prompt #324 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#324 */
package com.kana.meta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class LucianSettingsCategory(
    val id: String,
    val title: String,
    val subtitleHint: String
) {
    APPEARANCE("appearance", "Appearance & Theme", "Theme, dynamic colors, fonts, app icon & motion"),
    BROWSING("browsing", "Browsing & Feed", "Grid columns, sorting, feed filters & library tools"),
    READER("reader", "Reader & Display", "Display studio, reading mode, spreads, tap zones & keys"),
    NETWORK("network", "Network & ISP Bypass", "DoH + DPI bypass, custom proxy, image quality & tags"),
    STORAGE("storage", "Storage & Downloads", "Storage meter, download folder, formats & cache"),
    PRIVACY("privacy", "Privacy & Security", "App lock, biometric grace, calculator disguise & incognito"),
    SYSTEM_ROOT("system_root", "System & Root", "Opt-in Root/Shizuku FUSE bypass, ART, silent OTA & NFQUEUE"),
    BACKUP_ABOUT("backup_about", "Backup & About", "ZIP backups, OTA updates, insights, diagnostics & version")
}

private val PushStackEase: CubicBezierEasing = CubicBezierEasing(0.30f, 0.90f, 0.30f, 1.00f)
private const val PUSH_DURATION_MS: Int = 500
private const val REDUCE_MOTION_FADE_MS: Int = 110
private const val UNDERLYING_PARALLAX_FRACTION: Float = 0.30f
private const val MAX_UNDERLYING_DIM_ALPHA: Float = 0.12f
private const val SWIPE_BACK_EDGE_WIDTH_DP: Float = 36f
private const val SWIPE_BACK_EXCLUSION_WIDTH_DP: Float = 32f
private const val SWIPE_BACK_EXCLUSION_MAX_HEIGHT_DP: Float = 200f
private const val SWIPE_BACK_COMMIT_FRACTION: Float = 0.35f
private const val SWIPE_BACK_FLING_VELOCITY_PX: Float = 850f
private const val ROOT_INTERACTIVE_EXIT_THRESHOLD: Float = 0.06f
private const val SUBSCREEN_TOP_BAR_HEIGHT_DP: Float = 52f
private const val TOP_BAR_COMPACT_FONT_SCALE: Float = 1.15f

@Composable
fun LucianSettingsPushStack(
    activeCategory: LucianSettingsCategory?,
    onPopCategory: () -> Unit,
    isTabActive: Boolean,
    rootContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String = "Settings",
    enableBackHandler: Boolean = isTabActive,
    instantResetNonce: Int = 0,
    categoryContent: @Composable (LucianSettingsCategory) -> Unit
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val dirSign = if (isRtl) -1f else 1f
    val scope = rememberCoroutineScope()

    var containerWidthPx by remember { mutableIntStateOf(0) }
    var renderedCategory by remember { mutableStateOf(activeCategory) }
    var isDraggingEdge by remember { mutableStateOf(false) }
    var dragPopFraction by remember { mutableFloatStateOf(0f) }
    var lastHandledInstantResetNonce by remember { mutableIntStateOf(instantResetNonce) }
    val progressAnim = remember { Animatable(if (activeCategory != null) 1f else 0f) }

    val latestActiveCategoryState = rememberUpdatedState(activeCategory)
    val latestActiveCategory by latestActiveCategoryState
    val latestOnPopCategory by rememberUpdatedState(onPopCategory)
    val latestReduceMotion by rememberUpdatedState(reduceMotion)

    BackHandler(enabled = activeCategory != null && enableBackHandler) {
        latestOnPopCategory()
    }

    LaunchedEffect(instantResetNonce) {
        if (instantResetNonce > 0 && instantResetNonce != lastHandledInstantResetNonce) {
            lastHandledInstantResetNonce = instantResetNonce
            isDraggingEdge = false
            dragPopFraction = 0f
            renderedCategory = latestActiveCategory
            progressAnim.snapTo(if (latestActiveCategory != null) 1f else 0f)
        }
    }

    LaunchedEffect(isTabActive) {
        if (!isTabActive && isDraggingEdge) {
            isDraggingEdge = false
            dragPopFraction = 0f
            progressAnim.snapTo(if (latestActiveCategory != null) 1f else 0f)
        }
    }

    LaunchedEffect(activeCategory, reduceMotion) {
        if (activeCategory != null) {
            val switchingCategory = renderedCategory != null && renderedCategory != activeCategory
            renderedCategory = activeCategory
            isDraggingEdge = false
            dragPopFraction = 0f
            if (switchingCategory && !reduceMotion) {
                progressAnim.snapTo(0f)
            }
            if (reduceMotion) {
                progressAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = REDUCE_MOTION_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            } else {
                progressAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = PUSH_DURATION_MS,
                        easing = PushStackEase
                    )
                )
            }
        } else {
            isDraggingEdge = false
            dragPopFraction = 0f
            if (renderedCategory != null) {
                val startProgress = LucianMotionTokens.clampUnit(progressAnim.value)
                if (reduceMotion) {
                    progressAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = REDUCE_MOTION_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } else {
                    val remainingMs = if (startProgress >= 0.98f) {
                        PUSH_DURATION_MS
                    } else {
                        (PUSH_DURATION_MS * startProgress.coerceIn(0.28f, 1f))
                            .roundToInt()
                            .coerceIn(180, PUSH_DURATION_MS)
                    }
                    progressAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = remainingMs,
                            easing = PushStackEase
                        )
                    )
                }
                renderedCategory = null
            } else {
                progressAnim.snapTo(0f)
            }
        }
    }

    val readProgress: () -> Float = {
        LucianMotionTokens.clampUnit(
            if (isDraggingEdge) 1f - dragPopFraction else progressAnim.value
        )
    }
    val rootInteractive by remember {
        derivedStateOf {
            latestActiveCategoryState.value == null &&
                !isDraggingEdge &&
                (renderedCategory == null || progressAnim.value <= ROOT_INTERACTIVE_EXIT_THRESHOLD)
        }
    }

    val exclusionWidthPx = with(density) { SWIPE_BACK_EXCLUSION_WIDTH_DP.dp.toPx() }
    val exclusionMaxHeightPx = with(density) { SWIPE_BACK_EXCLUSION_MAX_HEIGHT_DP.dp.toPx() }
    val gestureExclusionModifier = if (activeCategory != null) {
        Modifier.systemGestureExclusion { coords ->
            val w = coords.size.width.toFloat()
            val h = coords.size.height.toFloat()
            if (w <= 0f || h <= 0f) {
                Rect.Zero
            } else {
                val stripW = exclusionWidthPx.coerceAtMost(w)
                val stripH = exclusionMaxHeightPx.coerceAtMost(h)
                val top = ((h - stripH) * 0.5f).coerceAtLeast(0f)
                val left = if (isRtl) (w - stripW).coerceAtLeast(0f) else 0f
                Rect(left = left, top = top, right = left + stripW, bottom = top + stripH)
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .clipToBounds()
            .onSizeChanged { containerWidthPx = it.width }
            .then(gestureExclusionModifier)
            .pointerInput(isRtl) {
                val velocityTracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial
                    )
                    if (latestActiveCategory == null) return@awaitEachGesture
                    val widthPx = containerWidthPx.coerceAtLeast(1).toFloat()
                    val edgeWidthPx = SWIPE_BACK_EDGE_WIDTH_DP.dp.toPx()
                    val inStartEdge = if (isRtl) {
                        down.position.x >= (widthPx - edgeWidthPx).coerceAtLeast(0f)
                    } else {
                        down.position.x <= edgeWidthPx
                    }
                    if (!inStartEdge) return@awaitEachGesture

                    val touchSlop = viewConfiguration.touchSlop
                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(down.uptimeMillis, Offset.Zero)
                    var dragStarted = false
                    var handledRelease = false
                    var activePointerId = down.id
                    val basePopOffset = (1f - LucianMotionTokens.clampUnit(progressAnim.value))
                        .coerceIn(0f, 1f)

                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == activePointerId }
                                ?: event.changes.firstOrNull()
                                ?: break
                            activePointerId = change.id

                            if (!change.pressed) {
                                if (dragStarted) {
                                    change.consume()
                                    handledRelease = true
                                    val velocityX = velocityTracker.calculateVelocity().x
                                    val popFraction = LucianMotionTokens.clampUnit(dragPopFraction)
                                    val releaseProgress = LucianMotionTokens.clampUnit(1f - popFraction)
                                    val shouldPop = popFraction > SWIPE_BACK_COMMIT_FRACTION ||
                                        velocityX > SWIPE_BACK_FLING_VELOCITY_PX

                                    scope.launch {
                                        progressAnim.snapTo(releaseProgress)
                                        isDraggingEdge = false
                                        dragPopFraction = 0f
                                        if (shouldPop) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            latestOnPopCategory()
                                        } else {
                                            val settleMs = if (latestReduceMotion) {
                                                REDUCE_MOTION_FADE_MS
                                            } else {
                                                (PUSH_DURATION_MS * popFraction.coerceIn(0.28f, 1f))
                                                    .roundToInt()
                                                    .coerceIn(180, PUSH_DURATION_MS)
                                            }
                                            progressAnim.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(
                                                    durationMillis = settleMs,
                                                    easing = PushStackEase
                                                )
                                            )
                                        }
                                    }
                                }
                                break
                            }

                            val rawTotalDx = change.position.x - down.position.x
                            val totalDirectedDx = if (isRtl) -rawTotalDx else rawTotalDx
                            val totalDy = change.position.y - down.position.y

                            if (!dragStarted) {
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDirectedDx)) {
                                    break
                                }
                                if (totalDirectedDx < -touchSlop) {
                                    break
                                }
                                if (totalDirectedDx > touchSlop && totalDirectedDx > abs(totalDy)) {
                                    dragStarted = true
                                    isDraggingEdge = true
                                    scope.launch { progressAnim.stop() }
                                    val clampedDx = totalDirectedDx.coerceAtLeast(0f)
                                    change.consume()
                                    velocityTracker.addPosition(change.uptimeMillis, Offset(clampedDx, 0f))
                                    dragPopFraction = (basePopOffset + clampedDx / widthPx).coerceIn(0f, 1f)
                                }
                            } else {
                                val clampedDx = totalDirectedDx.coerceAtLeast(0f)
                                change.consume()
                                velocityTracker.addPosition(change.uptimeMillis, Offset(clampedDx, 0f))
                                dragPopFraction = (basePopOffset + clampedDx / widthPx).coerceIn(0f, 1f)
                            }
                        }
                    } finally {
                        if (dragStarted && !handledRelease) {
                            val releaseProgress = LucianMotionTokens.clampUnit(1f - dragPopFraction)
                            scope.launch {
                                isDraggingEdge = false
                                dragPopFraction = 0f
                                if (latestActiveCategory != null) {
                                    progressAnim.snapTo(releaseProgress)
                                    progressAnim.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(
                                            durationMillis = if (latestReduceMotion) REDUCE_MOTION_FADE_MS else 260,
                                            easing = PushStackEase
                                        )
                                    )
                                } else {
                                    progressAnim.snapTo(0f)
                                }
                            }
                        }
                    }
                }
            }
    ) {
        val baseRootMod = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val w = size.width.coerceAtLeast(1f)
                if (!reduceMotion && renderedCategory != null) {
                    translationX = -dirSign * UNDERLYING_PARALLAX_FRACTION * readProgress() * w
                } else {
                    translationX = 0f
                }
            }
            .focusProperties { canFocus = rootInteractive }

        val finalRootMod = if (rootInteractive) {
            baseRootMod
        } else {
            baseRootMod
                .clearAndSetSemantics {}
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        }

        Box(modifier = finalRootMod) {
            rootContent()
        }

        if (renderedCategory != null && !reduceMotion) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(1f)
                    .drawBehind {
                        val dimAlpha = LucianMotionTokens.clampUnit(
                            MAX_UNDERLYING_DIM_ALPHA * readProgress()
                        )
                        if (dimAlpha > 0.001f) {
                            drawRect(color = Color.Black, alpha = dimAlpha)
                        }
                    }
            )
        }

        val currentRenderedCategory = renderedCategory
        if (currentRenderedCategory != null && !(reduceMotion && rootInteractive)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(2f)
                    .graphicsLayer {
                        val w = size.width.coerceAtLeast(1f)
                        val progress = readProgress()
                        if (reduceMotion) {
                            translationX = 0f
                            alpha = progress
                        } else {
                            translationX = dirSign * (1f - progress) * w
                            alpha = 1f
                        }
                    }
            ) {
                if (!reduceMotion) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(12.dp)
                            .fillMaxHeight()
                            .graphicsLayer {
                                translationX = if (isRtl) 12.dp.toPx() else -12.dp.toPx()
                            }
                            .drawWithCache {
                                val edgeShadowBrush = if (isRtl) {
                                    Brush.horizontalGradient(
                                        colors = listOf(Color.Black, Color.Transparent)
                                    )
                                } else {
                                    Brush.horizontalGradient(
                                        colors = listOf(Color.Transparent, Color.Black)
                                    )
                                }
                                onDrawBehind {
                                    val progress = readProgress()
                                    if (progress > 0.002f && progress < 0.998f) {
                                        val shadowAlpha = LucianMotionTokens.clampUnit(progress * 0.16f)
                                        if (shadowAlpha > 0.001f) {
                                            drawRect(brush = edgeShadowBrush, alpha = shadowAlpha)
                                        }
                                    }
                                }
                            }
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(fluent.canvas)
                ) {
                    LucianPushSubScreenTopBar(
                        title = currentRenderedCategory.title,
                        backLabel = backLabel,
                        isRtl = isRtl,
                        onBackClick = {
                            if (latestActiveCategory != null) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                latestOnPopCategory()
                            }
                        }
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        categoryContent(currentRenderedCategory)
                    }
                }
            }
        }
    }
}

@Composable
private fun LucianPushSubScreenBackButton(
    backLabel: String,
    isRtl: Boolean,
    interactionSource: MutableInteractionSource,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val accentColor = rememberUpdatedState(fluent.accent)
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onBackClick
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Back to $backLabel"
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Spacer(
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer {
                    if (isRtl) scaleX = -1f
                }
                .drawWithCache {
                    val sx = size.width / 18f
                    val sy = size.height / 18f
                    val chevron = Path().apply {
                        moveTo(11.4f * sx, 3.6f * sy)
                        lineTo(5.8f * sx, 9f * sy)
                        lineTo(11.4f * sx, 14.4f * sy)
                    }
                    val chevronStroke = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    onDrawBehind {
                        drawPath(
                            path = chevron,
                            color = accentColor.value,
                            style = chevronStroke
                        )
                    }
                }
        )
        Text(
            text = backLabel,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
            fontWeight = FontWeight.SemiBold,
            color = fluent.accent,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun LucianPushSubScreenTopBar(
    title: String,
    backLabel: String,
    isRtl: Boolean,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val compactSideBySide = LocalDensity.current.fontScale >= TOP_BAR_COMPACT_FONT_SCALE

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(fluent.canvas)
            .statusBarsPadding()
    ) {
        if (compactSideBySide) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = SUBSCREEN_TOP_BAR_HEIGHT_DP.dp)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LucianPushSubScreenBackButton(
                    backLabel = backLabel,
                    isRtl = isRtl,
                    interactionSource = interactionSource,
                    onBackClick = onBackClick
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp),
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SUBSCREEN_TOP_BAR_HEIGHT_DP.dp)
                    .padding(horizontal = 6.dp)
            ) {
                LucianPushSubScreenBackButton(
                    backLabel = backLabel,
                    isRtl = isRtl,
                    interactionSource = interactionSource,
                    onBackClick = onBackClick,
                    modifier = Modifier.align(Alignment.CenterStart)
                )

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp),
                    fontWeight = FontWeight.Bold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp)
                )
            }
        }
        HorizontalDivider(
            color = fluent.border,
            thickness = 0.75.dp
        )
    }
}
