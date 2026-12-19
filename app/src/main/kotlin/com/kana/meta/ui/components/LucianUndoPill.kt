/* Lucian UX/UI Prompt #470 · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/#470 */
package com.kana.meta.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

const val LUCIAN_UNDO_DURATION_MS: Long = 5000L

enum class UndoPauseReason {
    PRESSED,
    HOVERED,
    FOCUSED
}

data class PendingUndoAction(
    val id: Long,
    val scopeKey: String,
    val itemKeys: Set<String>,
    val description: String,
    val onUndo: () -> Unit,
    val onCommit: suspend () -> Unit
)

@Stable
class LucianUndoController(
    private val commitScope: CoroutineScope,
    private val statusFeedback: StatusFeedbackController? = null,
    val durationMs: Long = LUCIAN_UNDO_DURATION_MS
) {
    private val nextActionId = AtomicLong(0L)
    private val pauseReasons = mutableSetOf<UndoPauseReason>()
    private var pauseStateVersion by mutableIntStateOf(0)
    private var exitTransitionJob: Job? = null
    private var restoreClearJob: Job? = null

    var activeAction: PendingUndoAction? by mutableStateOf(null)
        private set

    var remainingMs: Long by mutableLongStateOf(0L)
        private set

    val displaySeconds: Int
        get() = if (activeAction == null) {
            0
        } else {
            ceil(remainingMs.coerceAtLeast(1L) / 1000.0).toInt()
                .coerceIn(1, ((durationMs + 999L) / 1000L).toInt().coerceAtLeast(1))
        }

    val isPaused: Boolean
        get() = pauseStateVersion >= 0 && pauseReasons.isNotEmpty()

    var exitingKeys: Set<String> by mutableStateOf(emptySet())
        private set

    var hiddenKeys: Set<String> by mutableStateOf(emptySet())
        private set

    var restoredBounceKeys: Set<String> by mutableStateOf(emptySet())
        private set

    fun stageDelete(
        scopeKey: String,
        itemKeys: Set<String>,
        description: String,
        exitDelayMs: Long = 320L,
        onUndo: () -> Unit = {},
        onCommit: suspend () -> Unit
    ): Long {
        statusFeedback?.dismiss()
        if (activeAction != null) {
            commitNow()
        }
        val keysSnapshot = itemKeys.toSet()
        val action = PendingUndoAction(
            id = nextActionId.incrementAndGet(),
            scopeKey = scopeKey,
            itemKeys = keysSnapshot,
            description = description,
            onUndo = onUndo,
            onCommit = onCommit
        )
        activeAction = action
        remainingMs = durationMs.coerceAtLeast(1L)
        clearPauseReasons()
        restoredBounceKeys = restoredBounceKeys - keysSnapshot
        exitTransitionJob?.cancel()
        exitTransitionJob = null
        if (exitDelayMs <= 0L) {
            exitingKeys = emptySet()
            hiddenKeys = keysSnapshot
        } else {
            exitingKeys = keysSnapshot
            hiddenKeys = emptySet()
            exitTransitionJob = commitScope.launch {
                delay(exitDelayMs)
                if (activeAction?.id == action.id) {
                    exitingKeys = exitingKeys - keysSnapshot
                    hiddenKeys = hiddenKeys + keysSnapshot
                }
            }
        }
        return action.id
    }

    fun setPaused(reason: UndoPauseReason, paused: Boolean) {
        val changed = if (paused) {
            pauseReasons.add(reason)
        } else {
            pauseReasons.remove(reason)
        }
        if (changed) {
            pauseStateVersion += 1
        }
    }

    fun tickDelta(deltaMs: Long): Boolean {
        if (activeAction == null) return false
        if (!isPaused) {
            remainingMs = (remainingMs - deltaMs.coerceIn(0L, MAX_FRAME_DELTA_MS)).coerceAtLeast(0L)
        }
        if (remainingMs <= 0L) {
            commitNow()
            return true
        }
        return false
    }

    fun undo(): Boolean {
        val current = activeAction ?: return false
        exitTransitionJob?.cancel()
        exitTransitionJob = null
        restoreClearJob?.cancel()
        restoreClearJob = null
        activeAction = null
        remainingMs = 0L
        clearPauseReasons()
        exitingKeys = emptySet()
        hiddenKeys = emptySet()
        restoredBounceKeys = current.itemKeys
        current.onUndo()
        if (current.itemKeys.isNotEmpty()) {
            restoreClearJob = commitScope.launch {
                delay(RESTORE_BOUNCE_CLEAR_MS)
                restoredBounceKeys = restoredBounceKeys - current.itemKeys
            }
        }
        return true
    }

    fun commitNow(): Boolean {
        val current = activeAction ?: return false
        exitTransitionJob?.cancel()
        exitTransitionJob = null
        activeAction = null
        remainingMs = 0L
        clearPauseReasons()
        exitingKeys = emptySet()
        hiddenKeys = emptySet()
        val dispatcher = commitScope.coroutineContext[ContinuationInterceptor] ?: Dispatchers.Default
        val targetScope = if (commitScope.isActive) {
            commitScope
        } else {
            CoroutineScope(SupervisorJob() + dispatcher)
        }
        targetScope.launch(NonCancellable) {
            try {
                current.onCommit()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            }
        }
        return true
    }

    private fun clearPauseReasons() {
        if (pauseReasons.isNotEmpty()) {
            pauseReasons.clear()
            pauseStateVersion += 1
        }
    }
}

val LocalLucianUndoController = staticCompositionLocalOf<LucianUndoController?> { null }

@Composable
fun rememberLucianUndoController(
    statusFeedback: StatusFeedbackController? = null,
    durationMs: Long = LUCIAN_UNDO_DURATION_MS
): LucianUndoController {
    val commitScope = rememberCoroutineScope()
    val controller = remember(commitScope, statusFeedback, durationMs) {
        LucianUndoController(
            commitScope = commitScope,
            statusFeedback = statusFeedback,
            durationMs = durationMs
        )
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        controller.commitNow()
    }
    DisposableEffect(controller) {
        onDispose {
            controller.commitNow()
        }
    }
    return controller
}

private const val MAX_FRAME_DELTA_MS: Long = 100L
private const val RESTORE_BOUNCE_CLEAR_MS: Long = 1050L
private const val UNDO_PILL_ENTER_TRANSFORM_MS: Int = 550
private const val UNDO_PILL_ENTER_ALPHA_MS: Int = 200
private const val UNDO_PILL_EXIT_COLLAPSE_MS: Int = 280
private const val UNDO_PILL_EXIT_CONTENT_FADE_RATIO: Float = 150f / 280f
private const val UNDO_PILL_EXIT_ALPHA_START: Float = 0.55f
private const val UNDO_REDUCED_FADE_MS: Int = 1
private const val UNDO_ITEM_EXIT_TRANSFORM_MS: Int = 320
private const val UNDO_ITEM_EXIT_ALPHA_MS: Int = 220
private const val UNDO_ITEM_RESTORE_TRANSFORM_MS: Int = 620
private const val UNDO_ITEM_RESTORE_ALPHA_MS: Int = 300
private const val UNDO_ITEM_RESTORE_DELAY_MS: Int = 80

private val UndoSpringEasing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1.00f)
private val UndoCenterCollapseEasing = CubicBezierEasing(0.40f, 0.00f, 0.20f, 1.00f)
private val UndoPillShape = RoundedCornerShape(21.dp)

private class UndoPillRenderSnapshot(
    var seconds: Int,
    var sweepFraction: Float,
    var description: String
)

@Composable
fun BoxScope.LucianUndoPillHost(
    controller: LucianUndoController,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val isSessionLocked = LocalSessionLocked.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val activeAction = controller.activeAction
    val activeActionId = activeAction?.id
    val isVisible = activeAction != null

    val liveDisplaySeconds by remember(controller) {
        derivedStateOf { controller.displaySeconds }
    }
    val renderSnapshot = remember(controller) {
        UndoPillRenderSnapshot(
            seconds = ((controller.durationMs + 999L) / 1000L).toInt().coerceAtLeast(1),
            sweepFraction = 1f,
            description = ""
        )
    }
    if (activeAction != null) {
        renderSnapshot.seconds = liveDisplaySeconds
        renderSnapshot.description = activeAction.description
    }

    val fsm = rememberOverlayLifecycleState<PendingUndoAction>()
    val transformProgress = remember { Animatable(0f) }
    val alphaProgress = remember { Animatable(0f) }
    val exitCollapseProgress = remember { Animatable(0f) }

    LaunchedEffect(activeAction) {
        if (activeAction != null) {
            if (!fsm.isInteractive || fsm.rendered?.id != activeAction.id) {
                fsm.open(activeAction)
            }
        } else if (fsm.isMounted) {
            fsm.requestClose()
        }
    }

    LaunchedEffect(controller, activeActionId) {
        if (activeActionId == null) return@LaunchedEffect
        var lastFrameNanos = withFrameNanos { it }
        while (controller.activeAction?.id == activeActionId) {
            val nowNanos = withFrameNanos { it }
            if (nowNanos < lastFrameNanos) {
                lastFrameNanos = nowNanos
                continue
            }
            val dtMs = (nowNanos - lastFrameNanos) / 1_000_000L
            if (dtMs > 0L) {
                lastFrameNanos += dtMs * 1_000_000L
                if (controller.tickDelta(dtMs)) {
                    break
                }
            }
        }
    }

    LaunchedEffect(fsm.phase, fsm.generation, reduceMotion) {
        val gen = fsm.generation
        when (fsm.phase) {
            OverlayPhase.ENTERING -> {
                exitCollapseProgress.snapTo(0f)
                if (reduceMotion) {
                    transformProgress.snapTo(1f)
                    alphaProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = UNDO_REDUCED_FADE_MS,
                            easing = LucianMotionTokens.Ease
                        )
                    )
                } else {
                    if (alphaProgress.value <= 0.01f) {
                        transformProgress.snapTo(0f)
                    }
                    coroutineScope {
                        launch {
                            transformProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = UNDO_PILL_ENTER_TRANSFORM_MS,
                                    easing = UndoSpringEasing
                                )
                            )
                        }
                        launch {
                            alphaProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = UNDO_PILL_ENTER_ALPHA_MS,
                                    easing = LucianMotionTokens.Ease
                                )
                            )
                        }
                    }
                }
                fsm.markEntered(gen)
            }
            OverlayPhase.EXITING -> {
                transformProgress.snapTo(1f)
                alphaProgress.snapTo(1f)
                if (reduceMotion) {
                    exitCollapseProgress.snapTo(1f)
                } else {
                    exitCollapseProgress.snapTo(0f)
                    exitCollapseProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = UNDO_PILL_EXIT_COLLAPSE_MS,
                            easing = UndoCenterCollapseEasing
                        )
                    )
                }
                fsm.markClosed(gen)
            }
            OverlayPhase.OPEN -> {
                exitCollapseProgress.snapTo(0f)
                if (transformProgress.value < 0.999f) transformProgress.snapTo(1f)
                if (alphaProgress.value < 0.999f) alphaProgress.snapTo(1f)
            }
            OverlayPhase.CLOSED -> {
                transformProgress.snapTo(0f)
                alphaProgress.snapTo(0f)
                exitCollapseProgress.snapTo(0f)
            }
        }
    }

    if (isSessionLocked || !fsm.isMounted) return
    val isExiting = fsm.phase == OverlayPhase.EXITING

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()

    LaunchedEffect(controller, isPressed, isVisible) {
        controller.setPaused(UndoPauseReason.PRESSED, isVisible && isPressed)
    }
    LaunchedEffect(controller, isHovered, isVisible) {
        controller.setPaused(UndoPauseReason.HOVERED, isVisible && isHovered)
    }
    LaunchedEffect(controller, isFocused, isVisible) {
        controller.setPaused(UndoPauseReason.FOCUSED, isVisible && isFocused)
    }
    DisposableEffect(controller) {
        onDispose {
            controller.setPaused(UndoPauseReason.PRESSED, false)
            controller.setPaused(UndoPauseReason.HOVERED, false)
            controller.setPaused(UndoPauseReason.FOCUSED, false)
        }
    }

    val interactiveScaleState = animateFloatAsState(
        targetValue = when {
            reduceMotion || !isVisible -> 1f
            isPressed -> 0.94f
            isHovered -> 1.04f
            else -> 1f
        },
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = if (isPressed) 120 else 200,
            easing = if (isPressed) LucianMotionTokens.Ease else LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianUndoPillInteractiveScale"
    )
    val arrowRotationState = animateFloatAsState(
        targetValue = if ((isPressed || isHovered) && isVisible && !reduceMotion) -40f else 0f,
        animationSpec = LucianMotionTokens.tweenOrInstant(
            durationMillis = 500,
            easing = LucianMotionTokens.Spring,
            reduceMotion = reduceMotion
        ),
        label = "lucianUndoArrowRotation"
    )

    val pillBgColor = fluent.textPrimary
    val pillContentColor = fluent.canvas
    val ringTrackColor = pillContentColor.copy(alpha = 0.20f)
    val enterOffsetYPx = with(density) { 22.dp.toPx() }
    val shadowOffsetYPx = with(density) { 4.dp.toPx() }
    val shadowSpreadPx = with(density) { 1.5.dp.toPx() }
    val shownSeconds = renderSnapshot.seconds
    val shownDescription = renderSnapshot.description

    val basePillModifier = modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = bottomPadding, start = 16.dp, end = 16.dp)
        .graphicsLayer {
            val p = transformProgress.value
            val enterScale = if (reduceMotion || isExiting) 1f else (0.86f + 0.14f * p).coerceAtLeast(0.01f)
            val totalScale = enterScale * interactiveScaleState.value
            translationY = if (reduceMotion || isExiting) 0f else (1f - p) * enterOffsetYPx
            scaleX = totalScale
            scaleY = totalScale
            alpha = if (isExiting) 1f else clampUnitAlpha(alphaProgress.value)
            transformOrigin = TransformOrigin.Center
        }
        .drawBehind {
            val collapse = if (isExiting) clampUnitAlpha(exitCollapseProgress.value) else 0f
            val widthFraction = (1f - collapse).coerceIn(0f, 1f)
            val capsuleAlpha = if (!isExiting) {
                1f
            } else if (collapse <= UNDO_PILL_EXIT_ALPHA_START) {
                1f
            } else {
                (1f - (collapse - UNDO_PILL_EXIT_ALPHA_START) / (1f - UNDO_PILL_EXIT_ALPHA_START))
                    .coerceIn(0f, 1f)
            }
            val currentWidth = size.width * widthFraction
            if (currentWidth > 0.5f && capsuleAlpha > 0.005f) {
                val left = (size.width - currentWidth) * 0.5f
                val halfH = size.height * 0.5f
                val cornerR = minOf(halfH, currentWidth * 0.5f)
                val cr = CornerRadius(cornerR, cornerR)
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.22f * capsuleAlpha),
                    topLeft = Offset(left - shadowSpreadPx * 0.5f, shadowOffsetYPx),
                    size = Size(currentWidth + shadowSpreadPx, size.height),
                    cornerRadius = cr
                )
                drawRoundRect(
                    color = pillBgColor.copy(alpha = capsuleAlpha),
                    topLeft = Offset(left, 0f),
                    size = Size(currentWidth, size.height),
                    cornerRadius = cr
                )
            }
        }
        .clip(UndoPillShape)
        .clickable(
            enabled = isVisible && fsm.isInteractive,
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            controller.undo()
        }

    val semanticModifier = if (isVisible) {
        basePillModifier.semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            contentDescription = if (shownDescription.isNotBlank()) {
                "$shownDescription, Undo, ${shownSeconds}s"
            } else {
                "Undo, ${shownSeconds}s"
            }
        }
    } else {
        basePillModifier.clearAndSetSemantics {}
    }

    Box(
        modifier = semanticModifier.height(42.dp),
        contentAlignment = Alignment.Center
    ) {
    Row(
        modifier = Modifier
            .graphicsLayer {
                if (isExiting) {
                    val collapse = clampUnitAlpha(exitCollapseProgress.value)
                    val contentAlpha = (1f - collapse / UNDO_PILL_EXIT_CONTENT_FADE_RATIO).coerceIn(0f, 1f)
                    val contentScale = 0.88f + 0.12f * contentAlpha
                    alpha = contentAlpha
                    scaleX = contentScale
                    scaleY = contentScale
                    transformOrigin = TransformOrigin.Center
                } else {
                    alpha = 1f
                    scaleX = 1f
                    scaleY = 1f
                }
            }
            .padding(start = 10.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .drawWithCache {
                    val strokeWidthPx = 2.4.dp.toPx()
                    val diameterPx = (20.dp.toPx()).coerceAtMost(size.minDimension)
                    val arcTopLeft = Offset(
                        x = (size.width - diameterPx) * 0.5f,
                        y = (size.height - diameterPx) * 0.5f
                    )
                    val arcSize = Size(diameterPx, diameterPx)
                    val ringStroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                    val totalDurationFloat = controller.durationMs.coerceAtLeast(1L).toFloat()
                    onDrawBehind {
                        drawArc(
                            color = ringTrackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = ringStroke
                        )
                        val fraction = if (controller.activeAction != null) {
                            (controller.remainingMs.toFloat() / totalDurationFloat).coerceIn(0f, 1f).also {
                                renderSnapshot.sweepFraction = it
                            }
                        } else {
                            renderSnapshot.sweepFraction
                        }
                        val sweep = 360f * fraction
                        if (sweep > 0.5f) {
                            drawArc(
                                color = pillContentColor,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = arcTopLeft,
                                size = arcSize,
                                style = ringStroke
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "$shownSeconds",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = pillContentColor,
                maxLines = 1,
                softWrap = false
            )
        }

        Text(
            text = "Undo",
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.5.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = pillContentColor,
            maxLines = 1,
            softWrap = false
        )

        Box(
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer {
                    rotationZ = arrowRotationState.value
                    transformOrigin = TransformOrigin.Center
                }
                .drawWithCache {
                    val sx = size.width / 16f
                    val sy = size.height / 16f
                    val arrowPath = Path().apply {
                        moveTo(4.5f * sx, 3.5f * sy)
                        lineTo(2f * sx, 6f * sy)
                        lineTo(4.5f * sx, 8.5f * sy)
                        moveTo(2.5f * sx, 6f * sy)
                        lineTo(9.5f * sx, 6f * sy)
                        arcTo(
                            rect = Rect(
                                left = 5.5f * sx,
                                top = 6f * sy,
                                right = 13.5f * sx,
                                bottom = 14f * sy
                            ),
                            startAngleDegrees = -90f,
                            sweepAngleDegrees = 180f,
                            forceMoveTo = false
                        )
                        lineTo(7f * sx, 14f * sy)
                    }
                    val arrowStroke = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    onDrawBehind {
                        drawPath(
                            path = arrowPath,
                            color = pillContentColor,
                            style = arrowStroke
                        )
                    }
                }
        )
    }
    }
}

@Composable
fun Modifier.lucianUndoableItemMotion(
    itemKey: String,
    exitingKeys: Set<String>,
    restoredBounceKeys: Set<String>
): Modifier {
    val isExiting = itemKey in exitingKeys
    val isRestoring = !isExiting && itemKey in restoredBounceKeys
    if (!isExiting && !isRestoring) return this

    val reduceMotion = LocalReduceMotion.current
    val presenceAnim = remember(itemKey) {
        Animatable(if (isRestoring && !reduceMotion) 0f else 1f)
    }
    val alphaAnim = remember(itemKey) {
        Animatable(if (isRestoring) 0f else 1f)
    }

    LaunchedEffect(itemKey, isExiting, isRestoring, reduceMotion) {
        if (isExiting) {
            if (reduceMotion) {
                presenceAnim.snapTo(1f)
                alphaAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = UNDO_REDUCED_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            } else {
                coroutineScope {
                    launch {
                        presenceAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(
                                durationMillis = UNDO_ITEM_EXIT_TRANSFORM_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                    launch {
                        alphaAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(
                                durationMillis = UNDO_ITEM_EXIT_ALPHA_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                }
            }
        } else if (isRestoring) {
            if (reduceMotion) {
                presenceAnim.snapTo(1f)
                alphaAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = UNDO_REDUCED_FADE_MS,
                        easing = LucianMotionTokens.Ease
                    )
                )
            } else {
                coroutineScope {
                    launch {
                        presenceAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = UNDO_ITEM_RESTORE_TRANSFORM_MS,
                                delayMillis = UNDO_ITEM_RESTORE_DELAY_MS,
                                easing = UndoSpringEasing
                            )
                        )
                    }
                    launch {
                        alphaAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = UNDO_ITEM_RESTORE_ALPHA_MS,
                                delayMillis = UNDO_ITEM_RESTORE_DELAY_MS,
                                easing = LucianMotionTokens.Ease
                            )
                        )
                    }
                }
            }
        }
    }

    return this.graphicsLayer {
        val p = presenceAnim.value
        if (reduceMotion) {
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
        } else {
            translationX = (1f - p) * (-46.dp.toPx())
            val scale = (0.96f + 0.04f * p).coerceAtLeast(0.01f)
            scaleX = scale
            scaleY = scale
        }
        alpha = alphaAnim.value.coerceIn(0f, 1f)
        transformOrigin = TransformOrigin.Center
    }
}
