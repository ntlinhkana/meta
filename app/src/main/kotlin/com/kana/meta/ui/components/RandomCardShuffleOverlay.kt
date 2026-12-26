package com.kana.meta.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.kana.meta.R
import com.kana.meta.data.cache.CoverImageRequestFactory
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.LocalReduceMotion
import com.kana.meta.ui.theme.LocalSessionLocked
import com.kana.meta.ui.theme.LucianMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

enum class RandomShuffleOverlayPhase {
    CLOSED,
    ENTERING,
    SHUFFLING,
    FLIPPING,
    REVEAL_HOLD,
    HANDOFF_OUT,
    CANCELING
}

@Immutable
data class RandomRollCandidate(
    val galleryId: Int,
    val title: String,
    val coverModel: Any?,
    val isMasked: Boolean,
    val randomMode: String
)

@Stable
class RandomCardShuffleFsm {
    var phase: RandomShuffleOverlayPhase by mutableStateOf(RandomShuffleOverlayPhase.CLOSED)
        private set

    var preferFavorite: Boolean by mutableStateOf(false)
        private set

    var candidate: RandomRollCandidate? by mutableStateOf(null)
        private set

    var generation: Long by mutableLongStateOf(0L)
        private set

    val isActive: Boolean
        get() = phase != RandomShuffleOverlayPhase.CLOSED

    val isRolling: Boolean
        get() = phase == RandomShuffleOverlayPhase.ENTERING ||
            phase == RandomShuffleOverlayPhase.SHUFFLING ||
            phase == RandomShuffleOverlayPhase.FLIPPING ||
            phase == RandomShuffleOverlayPhase.REVEAL_HOLD ||
            phase == RandomShuffleOverlayPhase.HANDOFF_OUT

    val isInteractiveCancelAllowed: Boolean
        get() = phase == RandomShuffleOverlayPhase.ENTERING ||
            phase == RandomShuffleOverlayPhase.SHUFFLING

    fun startRoll(preferFavorite: Boolean): Long {
        val nextGen = generation + 1L
        generation = nextGen
        this.preferFavorite = preferFavorite
        candidate = null
        phase = RandomShuffleOverlayPhase.ENTERING
        return nextGen
    }

    fun markEntered(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != RandomShuffleOverlayPhase.ENTERING) return false
        phase = RandomShuffleOverlayPhase.SHUFFLING
        return true
    }

    fun deliverCandidate(nextCandidate: RandomRollCandidate, expectedGen: Long): Boolean {
        if (generation != expectedGen) return false
        if (phase != RandomShuffleOverlayPhase.ENTERING && phase != RandomShuffleOverlayPhase.SHUFFLING) {
            return false
        }
        candidate = nextCandidate
        return true
    }

    fun beginFlip(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != RandomShuffleOverlayPhase.SHUFFLING) return false
        if (candidate == null) return false
        phase = RandomShuffleOverlayPhase.FLIPPING
        return true
    }

    fun markFlipComplete(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != RandomShuffleOverlayPhase.FLIPPING) return false
        phase = RandomShuffleOverlayPhase.REVEAL_HOLD
        return true
    }

    fun beginHandoff(expectedGen: Long): Boolean {
        if (generation != expectedGen || phase != RandomShuffleOverlayPhase.REVEAL_HOLD) return false
        phase = RandomShuffleOverlayPhase.HANDOFF_OUT
        return true
    }

    fun requestCancel(): Long {
        if (phase == RandomShuffleOverlayPhase.CLOSED || phase == RandomShuffleOverlayPhase.CANCELING) {
            return generation
        }
        if (phase == RandomShuffleOverlayPhase.HANDOFF_OUT) {
            return snapClosed()
        }
        val nextGen = generation + 1L
        generation = nextGen
        phase = RandomShuffleOverlayPhase.CANCELING
        return nextGen
    }

    fun markClosed(expectedGen: Long): Boolean {
        if (generation != expectedGen) return false
        if (phase != RandomShuffleOverlayPhase.HANDOFF_OUT && phase != RandomShuffleOverlayPhase.CANCELING) {
            return false
        }
        phase = RandomShuffleOverlayPhase.CLOSED
        candidate = null
        return true
    }

    fun snapClosed(): Long {
        val nextGen = generation + 1L
        generation = nextGen
        phase = RandomShuffleOverlayPhase.CLOSED
        candidate = null
        return nextGen
    }
}

@Composable
fun rememberRandomCardShuffleFsm(): RandomCardShuffleFsm {
    return remember { RandomCardShuffleFsm() }
}

private val ShuffleCardWidth: Dp = 152.dp
private val ShuffleCardHeight: Dp = 214.dp
private val ShuffleCardShape = RoundedCornerShape(16.dp)
private val ShuffleCaptionShape = RoundedCornerShape(999.dp)
private val ShuffleBadgeShape = RoundedCornerShape(8.dp)
private val ShuffleEnterEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val ShuffleFlipEase = CubicBezierEasing(0.25f, 0.85f, 0.35f, 1f)
private val ShuffleExitEase = CubicBezierEasing(0.32f, 0f, 0.67f, 0f)

@Composable
fun RandomCardShuffleOverlay(
    fsm: RandomCardShuffleFsm,
    onCancel: () -> Unit,
    onNavigateToCandidate: (RandomRollCandidate) -> Unit,
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 0.dp
) {
    val phase = fsm.phase
    val preferFavorite = fsm.preferFavorite
    val revealedCandidate = fsm.candidate
    val isLocked = LocalSessionLocked.current

    if (phase == RandomShuffleOverlayPhase.CLOSED || isLocked) return

    val fluent = LocalFluentColors.current
    val reduceMotion = LocalReduceMotion.current
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnNavigate by rememberUpdatedState(onNavigateToCandidate)

    BackHandler(enabled = fsm.isInteractiveCancelAllowed) {
        currentOnCancel()
    }

    val backdropAlpha = remember { Animatable(0f) }
    val deckTranslateYDp = remember { Animatable(if (reduceMotion) 0f else 28f) }
    val deckScale = remember { Animatable(if (reduceMotion) 0.96f else 0.86f) }
    val deckAlpha = remember { Animatable(0f) }
    val captionAlpha = remember { Animatable(0f) }
    val dealProgress = remember { Animatable(0f) }
    val flipRotationY = remember { Animatable(0f) }
    val revealScale = remember { Animatable(1f) }
    val backgroundSettle = remember { Animatable(0f) }
    val reduceRevealProgress = remember { Animatable(0f) }
    var dealCycle by remember { mutableIntStateOf(0) }
    var dealHalf by remember { mutableIntStateOf(0) }

    LaunchedEffect(fsm.generation, phase, reduceMotion) {
        val gen = fsm.generation
        when (phase) {
            RandomShuffleOverlayPhase.ENTERING -> {
                dealCycle = 0
                dealHalf = 0
                dealProgress.snapTo(0f)
                flipRotationY.snapTo(0f)
                revealScale.snapTo(1f)
                backgroundSettle.snapTo(0f)
                reduceRevealProgress.snapTo(0f)
                backdropAlpha.snapTo(0f)
                deckAlpha.snapTo(0f)
                captionAlpha.snapTo(0f)
                deckTranslateYDp.snapTo(if (reduceMotion) 0f else 28f)
                deckScale.snapTo(if (reduceMotion) 0.96f else 0.86f)

                if (reduceMotion) {
                    coroutineScope {
                        launch {
                            backdropAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 120, easing = LucianMotionTokens.Ease)
                            )
                        }
                        launch {
                            deckScale.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 120, easing = LucianMotionTokens.Ease)
                            )
                        }
                        launch {
                            deckAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 120, easing = LucianMotionTokens.Ease)
                            )
                        }
                        launch {
                            captionAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 120, easing = LucianMotionTokens.Ease)
                            )
                        }
                    }
                } else {
                    coroutineScope {
                        launch {
                            backdropAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 220, easing = ShuffleEnterEase)
                            )
                        }
                        launch {
                            deckTranslateYDp.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 220, easing = ShuffleEnterEase)
                            )
                        }
                        launch {
                            deckScale.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 220, easing = ShuffleEnterEase)
                            )
                        }
                        launch {
                            deckAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 180, easing = ShuffleEnterEase)
                            )
                        }
                        launch {
                            delay(60L)
                            captionAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 160, easing = LucianMotionTokens.Ease)
                            )
                        }
                    }
                }
                fsm.markEntered(gen)
            }

            RandomShuffleOverlayPhase.SHUFFLING -> {
                val minBeatMs = if (reduceMotion) 80L else 480L
                val startUptime = android.os.SystemClock.uptimeMillis()
                if (reduceMotion) {
                    while (fsm.candidate == null ||
                        android.os.SystemClock.uptimeMillis() - startUptime < minBeatMs
                    ) {
                        delay(16L)
                    }
                    fsm.beginFlip(gen)
                } else {
                    while (true) {
                        dealHalf = 0
                        dealProgress.snapTo(0f)
                        dealProgress.animateTo(
                            targetValue = 0.5f,
                            animationSpec = tween(durationMillis = 180, easing = LinearEasing)
                        )
                        dealHalf = 1
                        dealProgress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 180, easing = LinearEasing)
                        )
                        dealCycle += 1
                        dealHalf = 0
                        dealProgress.snapTo(0f)

                        val elapsed = android.os.SystemClock.uptimeMillis() - startUptime
                        if (fsm.candidate != null && elapsed >= minBeatMs) {
                            break
                        }
                    }
                    fsm.beginFlip(gen)
                }
            }

            RandomShuffleOverlayPhase.FLIPPING -> {
                if (fsm.candidate == null) {
                    fsm.requestCancel()
                    return@LaunchedEffect
                }
                if (reduceMotion) {
                    coroutineScope {
                        launch {
                            captionAlpha.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 80, easing = LucianMotionTokens.Ease)
                            )
                        }
                        launch {
                            reduceRevealProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 150, easing = LucianMotionTokens.Ease)
                            )
                        }
                    }
                } else {
                    coroutineScope {
                        launch {
                            captionAlpha.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 120, easing = LucianMotionTokens.Ease)
                            )
                        }
                        launch {
                            backgroundSettle.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 280, easing = ShuffleEnterEase)
                            )
                        }
                        launch {
                            flipRotationY.animateTo(
                                targetValue = 180f,
                                animationSpec = tween(durationMillis = 380, easing = ShuffleFlipEase)
                            )
                        }
                        launch {
                            revealScale.animateTo(
                                targetValue = 1.06f,
                                animationSpec = tween(durationMillis = 380, easing = ShuffleEnterEase)
                            )
                        }
                    }
                }
                fsm.markFlipComplete(gen)
            }

            RandomShuffleOverlayPhase.REVEAL_HOLD -> {
                delay(if (reduceMotion) 110L else 220L)
                fsm.beginHandoff(gen)
            }

            RandomShuffleOverlayPhase.HANDOFF_OUT -> {
                val winner = fsm.candidate
                if (winner != null) {
                    currentOnNavigate(winner)
                }
                withFrameNanos { }
                withFrameNanos { }
                val exitDuration = if (reduceMotion) 120 else 200
                coroutineScope {
                    launch {
                        backdropAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = exitDuration, easing = ShuffleExitEase)
                        )
                    }
                    launch {
                        deckAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = exitDuration, easing = ShuffleExitEase)
                        )
                    }
                    launch {
                        revealScale.animateTo(
                            targetValue = 1.02f,
                            animationSpec = tween(durationMillis = exitDuration, easing = ShuffleExitEase)
                        )
                    }
                }
                fsm.markClosed(gen)
            }

            RandomShuffleOverlayPhase.CANCELING -> {
                val exitMs = if (reduceMotion) 110 else 210
                coroutineScope {
                    launch {
                        backdropAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = exitMs, easing = ShuffleExitEase)
                        )
                    }
                    launch {
                        deckAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = exitMs, easing = ShuffleExitEase)
                        )
                    }
                    launch {
                        captionAlpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 100, easing = ShuffleExitEase)
                        )
                    }
                    if (!reduceMotion) {
                        launch {
                            deckTranslateYDp.animateTo(
                                targetValue = 32f,
                                animationSpec = tween(durationMillis = exitMs, easing = ShuffleExitEase)
                            )
                        }
                        launch {
                            deckScale.animateTo(
                                targetValue = 0.86f,
                                animationSpec = tween(durationMillis = exitMs, easing = ShuffleExitEase)
                            )
                        }
                    }
                }
                fsm.markClosed(gen)
            }

            RandomShuffleOverlayPhase.CLOSED -> Unit
        }
    }

    val scrimInteractionSource = remember { MutableInteractionSource() }
    val deckTapInteractionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val scrimAlpha = (0.40f * backdropAlpha.value).coerceIn(0f, 0.40f)
                if (scrimAlpha > 0.001f) {
                    drawRect(Color.Black.copy(alpha = scrimAlpha))
                }
            }
            .clickable(
                interactionSource = scrimInteractionSource,
                indication = null,
                enabled = fsm.isInteractiveCancelAllowed,
                onClick = { currentOnCancel() }
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .padding(bottom = bottomClearance)
                .graphicsLayer {
                    translationY = deckTranslateYDp.value * density
                    val s = deckScale.value.coerceAtLeast(0.1f)
                    scaleX = s
                    scaleY = s
                    alpha = deckAlpha.value.coerceIn(0f, 1f)
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(width = ShuffleCardWidth + 88.dp, height = ShuffleCardHeight + 64.dp)
                    .clickable(
                        interactionSource = deckTapInteractionSource,
                        indication = null,
                        onClick = {}
                    ),
                contentAlignment = Alignment.Center
            ) {
                val topIndex = dealCycle % 3
                val dirSign = if (dealCycle % 2 == 0) 1f else -1f

                for (cardIndex in 0..2) {
                    key(cardIndex) {
                        val slot = (cardIndex - topIndex + 3) % 3
                        val cardZIndex = when (slot) {
                            0 -> if (dealHalf == 0) 3.5f else 0.5f
                            1 -> if (dealHalf == 0) 2f else 3f
                            else -> if (dealHalf == 0) 1f else 2f
                        }

                        Box(
                            modifier = Modifier
                                .size(width = ShuffleCardWidth, height = ShuffleCardHeight)
                                .zIndex(cardZIndex)
                                .graphicsLayer {
                                    val p = dealProgress.value.coerceIn(0f, 1f)
                                    val settle = backgroundSettle.value.coerceIn(0f, 1f)
                                    val flipDeg = flipRotationY.value
                                    val lift = revealScale.value

                                    when (slot) {
                                        0 -> {
                                            val txDp: Float
                                            val tyDp: Float
                                            val rotZ: Float
                                            val shuffleRotY: Float
                                            val baseScale: Float
                                            val baseAlpha: Float
                                            if (p <= 0f || reduceMotion) {
                                                txDp = 0f
                                                tyDp = 0f
                                                rotZ = 0f
                                                shuffleRotY = 0f
                                                baseScale = 1f
                                                baseAlpha = 1f
                                            } else if (p <= 0.5f) {
                                                val u = easeOutCubic(p / 0.5f)
                                                txDp = dirSign * 56f * u
                                                tyDp = -14f * u
                                                rotZ = dirSign * 7f * u
                                                shuffleRotY = -dirSign * 10f * u
                                                baseScale = lerpFloat(1.00f, 1.02f, u)
                                                baseAlpha = 1f
                                            } else {
                                                val v = easeInOutCubic((p - 0.5f) / 0.5f)
                                                txDp = lerpFloat(dirSign * 56f, 6f, v)
                                                tyDp = lerpFloat(-14f, 10f, v)
                                                rotZ = lerpFloat(dirSign * 7f, 5f, v)
                                                shuffleRotY = lerpFloat(-dirSign * 10f, 0f, v)
                                                baseScale = lerpFloat(1.02f, 0.90f, v)
                                                baseAlpha = lerpFloat(1.00f, 0.90f, v)
                                            }
                                            translationX = txDp * density
                                            translationY = tyDp * density
                                            rotationZ = rotZ
                                            rotationY = if (reduceMotion) 0f else (shuffleRotY + flipDeg)
                                            cameraDistance = 14f * density
                                            val finalScale = baseScale * if (reduceMotion) 1f else lift
                                            scaleX = finalScale
                                            scaleY = finalScale
                                            alpha = baseAlpha
                                        }

                                        1 -> {
                                            val w = if (reduceMotion) {
                                                0f
                                            } else {
                                                easeOutCubic(((p - 0.25f) / 0.75f).coerceIn(0f, 1f))
                                            }
                                            val baseTx = lerpFloat(-5f, 0f, w)
                                            val baseTy = lerpFloat(5f, 0f, w)
                                            val baseScale = lerpFloat(0.95f, 1.00f, w)
                                            val baseRotZ = lerpFloat(-5f, 0f, w)
                                            val baseAlpha = lerpFloat(0.96f, 1.00f, w)
                                            val reduceFade = if (reduceMotion) {
                                                (1f - reduceRevealProgress.value).coerceIn(0f, 1f)
                                            } else {
                                                1f
                                            }
                                            translationX = lerpFloat(baseTx, -26f, settle) * density
                                            translationY = lerpFloat(baseTy, 14f, settle) * density
                                            rotationZ = lerpFloat(baseRotZ, -10f, settle)
                                            val finalScale = lerpFloat(baseScale, 0.90f, settle)
                                            scaleX = finalScale
                                            scaleY = finalScale
                                            alpha = lerpFloat(baseAlpha, 0f, settle) * reduceFade
                                        }

                                        else -> {
                                            val q = if (reduceMotion) {
                                                0f
                                            } else {
                                                easeOutCubic(((p - 0.35f) / 0.65f).coerceIn(0f, 1f))
                                            }
                                            val baseTx = lerpFloat(6f, -5f, q)
                                            val baseTy = lerpFloat(10f, 5f, q)
                                            val baseScale = lerpFloat(0.90f, 0.95f, q)
                                            val baseRotZ = lerpFloat(5f, -5f, q)
                                            val baseAlpha = lerpFloat(0.90f, 0.96f, q)
                                            val reduceFade = if (reduceMotion) {
                                                (1f - reduceRevealProgress.value).coerceIn(0f, 1f)
                                            } else {
                                                1f
                                            }
                                            translationX = lerpFloat(baseTx, 26f, settle) * density
                                            translationY = lerpFloat(baseTy, 18f, settle) * density
                                            rotationZ = lerpFloat(baseRotZ, 10f, settle)
                                            val finalScale = lerpFloat(baseScale, 0.90f, settle)
                                            scaleX = finalScale
                                            scaleY = finalScale
                                            alpha = lerpFloat(baseAlpha, 0f, settle) * reduceFade
                                        }
                                    }
                                }
                        ) {
                            RandomDeckCardBack(
                                toneIndex = cardIndex,
                                preferFavorite = preferFavorite,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        if (slot == 0) {
                                            alpha = if (reduceMotion) {
                                                (1f - reduceRevealProgress.value).coerceIn(0f, 1f)
                                            } else {
                                                if (flipRotationY.value <= 90f) 1f else 0f
                                            }
                                        }
                                    }
                            )

                            if (slot == 0 && revealedCandidate != null) {
                                RandomRevealedCardFace(
                                    candidate = revealedCandidate,
                                    preferFavorite = preferFavorite,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            if (reduceMotion) {
                                                val rp = reduceRevealProgress.value.coerceIn(0f, 1f)
                                                rotationY = 0f
                                                val s = lerpFloat(0.94f, 1.00f, rp)
                                                scaleX = s
                                                scaleY = s
                                                alpha = rp
                                            } else {
                                                rotationY = 180f
                                                alpha = if (flipRotationY.value > 90f) 1f else 0f
                                            }
                                        }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                modifier = Modifier.graphicsLayer {
                    val ca = captionAlpha.value.coerceIn(0f, 1f)
                    alpha = ca
                    translationY = (1f - ca) * 6f * density
                },
                shape = ShuffleCaptionShape,
                color = fluent.surfaceElevated.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, fluent.borderStrong),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Icon(
                        painter = painterResource(
                            if (preferFavorite) R.drawable.ic_favorite else R.drawable.ic_shuffle
                        ),
                        contentDescription = null,
                        tint = fluent.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (preferFavorite) "Rolling favorite..." else "Rolling random...",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.textPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun RandomDeckCardBack(
    toneIndex: Int,
    preferFavorite: Boolean,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val blendFraction = when (toneIndex) {
        0 -> 0.00f
        1 -> 0.18f
        else -> 0.34f
    }
    val baseFill = remember(fluent.accent, fluent.surfaceElevated, blendFraction) {
        lerp(fluent.accent, fluent.surfaceElevated, blendFraction)
    }
    val topSheen = remember(fluent.onAccent, baseFill) {
        lerp(baseFill, fluent.onAccent, 0.14f)
    }
    val bottomDepth = remember(fluent.sunken, baseFill) {
        lerp(baseFill, fluent.sunken, 0.22f)
    }
    val inkColor = fluent.onAccent
    val rimColor = inkColor.copy(alpha = 0.24f)
    val specularColor = inkColor.copy(alpha = 0.28f)
    val innerFrameColor = inkColor.copy(alpha = 0.18f)
    val dotBaseAlpha = if (fluent.isDark) 0.08f else 0.09f
    val emblemRes = if (preferFavorite) R.drawable.ic_favorite else R.drawable.ic_shuffle

    Box(
        modifier = modifier
            .shadow(elevation = 10.dp, shape = ShuffleCardShape, clip = false)
            .clip(ShuffleCardShape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(topSheen, baseFill, bottomDepth)
                )
            )
            .drawWithCache {
                val stepPx = 6.dp.toPx()
                val minRadiusPx = 0.65.dp.toPx()
                val maxRadiusPx = 1.45.dp.toPx()
                val specularStrokePx = 0.9.dp.toPx()
                val frameInsetPx = 8.dp.toPx()
                val frameCornerPx = 10.dp.toPx()
                val frameStroke = Stroke(width = 0.85.dp.toPx())
                val cornerX = size.width
                val cornerY = size.height
                val coneRadius = (maxOf(size.width, size.height) * 0.44f).coerceAtLeast(24.dp.toPx())
                val startX = (cornerX - coneRadius).coerceAtLeast(0f)
                val startY = (cornerY - coneRadius).coerceAtLeast(0f)

                val cachedDots = ArrayList<Triple<Float, Float, Pair<Float, Float>>>(72)
                var rowIndex = 0
                var y = startY
                while (y <= cornerY + stepPx * 0.5f) {
                    val rowShift = if (rowIndex % 2 == 0) 0f else stepPx * 0.5f
                    var x = startX + rowShift
                    while (x <= cornerX + stepPx * 0.5f) {
                        val dist = hypot((cornerX - x).toDouble(), (cornerY - y).toDouble()).toFloat()
                        val rawT = (1f - dist / coneRadius).coerceIn(0f, 1f)
                        if (rawT > 0.06f) {
                            val easedT = rawT * rawT
                            val radius = minRadiusPx + (maxRadiusPx - minRadiusPx) * rawT
                            val dotAlpha = dotBaseAlpha * easedT
                            cachedDots.add(Triple(x, y, radius to dotAlpha))
                        }
                        x += stepPx
                    }
                    y += stepPx * 0.86f
                    rowIndex += 1
                }

                val highlightStartX = size.width * 0.14f
                val highlightEndX = size.width * 0.86f
                val highlightY = specularStrokePx * 1.4f
                val pipRadius = 2.2.dp.toPx()
                val pipOffset = 15.dp.toPx()

                onDrawBehind {
                    for (dot in cachedDots) {
                        val (dx, dy, meta) = dot
                        drawCircle(
                            color = inkColor.copy(alpha = meta.second),
                            radius = meta.first,
                            center = Offset(dx, dy)
                        )
                    }
                    drawLine(
                        color = specularColor,
                        start = Offset(highlightStartX, highlightY),
                        end = Offset(highlightEndX, highlightY),
                        strokeWidth = specularStrokePx
                    )
                    drawRoundRect(
                        color = innerFrameColor,
                        topLeft = Offset(frameInsetPx, frameInsetPx),
                        size = Size(
                            width = (size.width - frameInsetPx * 2f).coerceAtLeast(0f),
                            height = (size.height - frameInsetPx * 2f).coerceAtLeast(0f)
                        ),
                        cornerRadius = CornerRadius(frameCornerPx, frameCornerPx),
                        style = frameStroke
                    )
                    drawCircle(
                        color = inkColor.copy(alpha = 0.34f),
                        radius = pipRadius,
                        center = Offset(pipOffset, pipOffset)
                    )
                    drawCircle(
                        color = inkColor.copy(alpha = 0.34f),
                        radius = pipRadius,
                        center = Offset(size.width - pipOffset, size.height - pipOffset)
                    )
                }
            }
            .border(width = 1.dp, color = rimColor, shape = ShuffleCardShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(inkColor.copy(alpha = 0.14f))
                .border(width = 1.dp, color = inkColor.copy(alpha = 0.24f), shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(emblemRes),
                contentDescription = null,
                tint = inkColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun RandomRevealedCardFace(
    candidate: RandomRollCandidate,
    preferFavorite: Boolean,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val resolvedImageModel = remember(context, candidate.isMasked, candidate.coverModel) {
        if (candidate.isMasked) {
            null
        } else {
            when (val raw = candidate.coverModel) {
                is String -> CoverImageRequestFactory.build(context, raw)
                    ?: CoverImageRequestFactory.resolveDataModel(raw)
                else -> raw
            }
        }
    }
    val bottomScrimBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.45f),
                Color.Black.copy(alpha = 0.88f)
            )
        )
    }

    Box(
        modifier = modifier
            .shadow(elevation = 14.dp, shape = ShuffleCardShape, clip = false)
            .clip(ShuffleCardShape)
            .background(fluent.sunken)
            .border(
                width = 1.2.dp,
                color = if (candidate.isMasked) fluent.borderStrong else fluent.accent.copy(alpha = 0.55f),
                shape = ShuffleCardShape
            )
    ) {
        if (candidate.isMasked) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(fluent.surfaceElevated)
                        .border(1.dp, fluent.border, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_meta_eye_off),
                        contentDescription = null,
                        tint = fluent.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "Hidden tag",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fluent.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (candidate.galleryId > 0) {
                    Text(
                        text = "#${candidate.galleryId}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = fluent.textTertiary,
                        maxLines = 1
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(
                        if (preferFavorite) R.drawable.ic_favorite else R.drawable.ic_shuffle
                    ),
                    contentDescription = null,
                    tint = fluent.textTertiary.copy(alpha = 0.45f),
                    modifier = Modifier.size(28.dp)
                )
                if (resolvedImageModel != null) {
                    AsyncImage(
                        model = resolvedImageModel,
                        contentDescription = candidate.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (candidate.galleryId > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(ShuffleBadgeShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), ShuffleBadgeShape)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "#${candidate.galleryId}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(68.dp)
                    .background(bottomScrimBrush),
                contentAlignment = Alignment.BottomStart
            ) {
                Text(
                    text = candidate.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                )
            }
        }
    }
}

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun easeInOutCubic(t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    return if (clamped < 0.5f) {
        4f * clamped * clamped * clamped
    } else {
        val inv = -2f * clamped + 2f
        1f - (inv * inv * inv) * 0.5f
    }
}

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float {
    return start + (stop - start) * fraction
}
