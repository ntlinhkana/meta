/* Lucian UX/UI Prompt Shared Motion Tokens · MIT License (c) 2026 Seokwoooo · https://lucianlabs.dev/uxui-prompt/ */
package com.kana.meta.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

object LucianMotionTokens {
    val Ease: CubicBezierEasing = CubicBezierEasing(0.20f, 0.80f, 0.20f, 1.00f)
    val Spring: CubicBezierEasing = CubicBezierEasing(0.34f, 1.45f, 0.64f, 1.00f)
    val Overshoot15: CubicBezierEasing = CubicBezierEasing(0.34f, 1.50f, 0.50f, 1.00f)
    val Overshoot16: CubicBezierEasing = CubicBezierEasing(0.34f, 1.60f, 0.50f, 1.00f)
    val Overshoot17: CubicBezierEasing = CubicBezierEasing(0.34f, 1.70f, 0.50f, 1.00f)
    val Overshoot18: CubicBezierEasing = CubicBezierEasing(0.34f, 1.80f, 0.50f, 1.00f)
    val Overshoot19: CubicBezierEasing = CubicBezierEasing(0.30f, 1.90f, 0.50f, 1.00f)
    val ElasticGrow: CubicBezierEasing = CubicBezierEasing(0.34f, 1.32f, 0.50f, 1.00f)
    val AnticipateClose: CubicBezierEasing = CubicBezierEasing(0.55f, -0.35f, 0.40f, 1.00f)
    val CircularRevealEase: CubicBezierEasing = CubicBezierEasing(0.65f, 0.00f, 0.35f, 1.00f)
    val MonthSlideEase: CubicBezierEasing = CubicBezierEasing(0.25f, 1.00f, 0.40f, 1.00f)
    val ShakeEase: CubicBezierEasing = CubicBezierEasing(0.36f, 0.07f, 0.19f, 0.97f)
    val ArcEase: CubicBezierEasing = CubicBezierEasing(0.45f, 0.00f, 0.55f, 1.00f)
    val BarGrowEase: CubicBezierEasing = CubicBezierEasing(0.22f, 0.90f, 0.24f, 1.00f)
    val DropEase: CubicBezierEasing = CubicBezierEasing(0.30f, 1.20f, 0.50f, 1.00f)
    val ArrowFlyEase: CubicBezierEasing = CubicBezierEasing(0.50f, 0.00f, 0.30f, 1.00f)
    val RingUnwindEase: CubicBezierEasing = CubicBezierEasing(0.40f, 0.00f, 0.20f, 1.00f)
    val GooeyOpenEase: CubicBezierEasing = CubicBezierEasing(0.30f, 1.45f, 0.45f, 1.00f)
    val CalendarPickEase: CubicBezierEasing = CubicBezierEasing(0.30f, 1.45f, 0.50f, 1.00f)
    val IconSpinEase: CubicBezierEasing = CubicBezierEasing(0.30f, 1.40f, 0.50f, 1.00f)

    fun durationMs(ms: Int, reduceMotion: Boolean): Int {
        return if (reduceMotion) 1 else ms.coerceAtLeast(1)
    }

    fun delayMs(ms: Int, reduceMotion: Boolean): Int {
        return if (reduceMotion) 0 else ms.coerceAtLeast(0)
    }

    fun <T> tweenOrInstant(
        durationMillis: Int,
        delayMillis: Int = 0,
        easing: Easing = Ease,
        reduceMotion: Boolean
    ): TweenSpec<T> {
        return if (reduceMotion) {
            tween(durationMillis = 1, delayMillis = 0, easing = LinearEasing)
        } else {
            tween(
                durationMillis = durationMillis.coerceAtLeast(1),
                delayMillis = delayMillis.coerceAtLeast(0),
                easing = easing
            )
        }
    }

    fun clampUnit(value: Float): Float = value.coerceIn(0f, 1f)
}
