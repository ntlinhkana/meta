package com.kana.meta.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import kotlin.math.sqrt

object DesignBookmarkMotionTokens {

    fun <T> springFromKc(
        stiffness: Float,
        damping: Float,
        mass: Float = 1f,
        visibilityThreshold: T? = null
    ): SpringSpec<T> {
        val safeMass = mass.coerceAtLeast(0.05f)
        val safeStiffness = stiffness.coerceAtLeast(1f)
        val effectiveStiffness = safeStiffness / safeMass
        val dampingRatio = (damping / (2f * sqrt(safeStiffness * safeMass))).coerceAtLeast(0.05f)
        return spring(
            dampingRatio = dampingRatio,
            stiffness = effectiveStiffness,
            visibilityThreshold = visibilityThreshold
        )
    }

    fun <T> criticallyDamped(
        stiffness: Float,
        mass: Float = 1f,
        visibilityThreshold: T? = null
    ): SpringSpec<T> {
        val safeMass = mass.coerceAtLeast(0.05f)
        val safeStiffness = stiffness.coerceAtLeast(1f)
        return spring(
            dampingRatio = 1f,
            stiffness = safeStiffness / safeMass,
            visibilityThreshold = visibilityThreshold
        )
    }

    fun floatSpring(
        stiffness: Float,
        damping: Float,
        mass: Float = 1f,
        reduceMotion: Boolean = false,
        visibilityThreshold: Float = 0.001f
    ): SpringSpec<Float> {
        return if (reduceMotion) {
            criticallyDamped(stiffness = stiffness.coerceAtLeast(1200f), mass = 1f, visibilityThreshold = visibilityThreshold)
        } else {
            springFromKc(stiffness = stiffness, damping = damping, mass = mass, visibilityThreshold = visibilityThreshold)
        }
    }

    object Shared {
        const val FOLLOW_K: Float = 900f
        const val FOLLOW_C: Float = 50f
        const val SETTLE_K: Float = 280f
        const val SETTLE_C: Float = 22f
        const val SOFT_K: Float = 260f
        const val SOFT_C: Float = 24f
        const val LEAD_K: Float = 620f
        const val LEAD_C: Float = 36f
        const val TRAIL_K: Float = 190f
        const val TRAIL_C: Float = 19f
        const val POP_K: Float = 520f
        const val POP_C: Float = 16f
        const val FADE_K: Float = 420f
        const val FADE_C: Float = 32f
        const val STAGGER_MS: Long = 45L
    }

    object CommandButton {
        const val PRESS_K: Float = 520f
        const val PRESS_C: Float = 34f
        const val PRESS_MASS: Float = 0.6f
        const val PRESSED_SCALE: Float = 0.97f
        const val OPEN_K: Float = 300f
        const val DEFAULT_BOUNCE: Float = 30f
        const val SWAP_DURATION_MS: Int = 180
        const val SWAP_DELAY_MS: Int = 60
        val SwapEasing: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

        fun openDamping(bounce: Float = DEFAULT_BOUNCE): Float {
            val clamped = bounce.coerceIn(0f, 100f)
            return 34f - (clamped / 100f) * 20f
        }

        fun openSpring(
            bounce: Float = DEFAULT_BOUNCE,
            reduceMotion: Boolean = false,
            visibilityThreshold: Float = 0.001f
        ): SpringSpec<Float> = floatSpring(
            stiffness = OPEN_K,
            damping = openDamping(bounce),
            mass = 1f,
            reduceMotion = reduceMotion,
            visibilityThreshold = visibilityThreshold
        )

        fun pressSpring(reduceMotion: Boolean = false): SpringSpec<Float> = floatSpring(
            stiffness = PRESS_K,
            damping = PRESS_C,
            mass = PRESS_MASS,
            reduceMotion = reduceMotion,
            visibilityThreshold = 0.001f
        )
    }

    object PullRefresh {
        const val THRESHOLD_DP: Float = 88f
        const val HOLD_DP: Float = 64f
        const val REST_Y_DP: Float = 5f
        const val REST_SCALE: Float = 0.25f
        const val HOLD_MIN_MS: Long = 450L
        const val DRAG_K: Float = 900f
        const val DRAG_C: Float = 50f
        const val RETURN_K: Float = 260f
        const val RETURN_C: Float = 18f
        const val DROP_Y_K: Float = 380f
        const val DROP_Y_C: Float = 20f
        const val DROP_SCALE_K: Float = 420f
        const val DROP_SCALE_C: Float = 18f
        const val DROP_ARM_SCALE_VELOCITY: Float = 4f
        const val SPINNER_K: Float = 400f
        const val SPINNER_C: Float = 26f
        const val VELOCITY_STRETCH_DIVISOR_DP: Float = 1600f
        const val VELOCITY_STRETCH_MAX: Float = 0.35f

        fun rubberBand(rawPullDp: Float): Float {
            val d = rawPullDp.coerceAtLeast(0f)
            return if (d <= 180f) {
                d * 0.55f
            } else {
                99f + 60f * (1f - 1f / (((d - 180f) * 0.55f) / 60f + 1f))
            }
        }

        fun velocityStretch(velocityDpPerSec: Float): Float {
            val extra = (kotlin.math.abs(velocityDpPerSec) / VELOCITY_STRETCH_DIVISOR_DP)
                .coerceIn(0f, VELOCITY_STRETCH_MAX)
            return 1f + extra
        }
    }

    object LoadingSuccess {
        const val WIDTH_K: Float = 300f
        const val WIDTH_C: Float = 22f
        const val TEXT_K: Float = 400f
        const val TEXT_C: Float = 30f
        const val SPINNER_K: Float = 300f
        const val SPINNER_C: Float = 28f
        const val DONE_K: Float = 220f
        const val DONE_C: Float = 20f
        const val TINT_K: Float = 200f
        const val TINT_C: Float = 30f
        const val CHECK_K: Float = 120f
        const val CHECK_C: Float = 20f
        const val CHECK_DELAY_MS: Long = 150L
        const val IDLE_TEXT_DELAY_MS: Long = 120L
        const val SUCCESS_HOLD_MS: Long = 1400L
        const val SPIN_DEG_PER_SEC: Float = 360f * 1.4f
    }

    object TabPill {
        const val LEAD_K: Float = 620f
        const val LEAD_C: Float = 40f
        const val TRAIL_K: Float = 170f
        const val TRAIL_C: Float = 19f
    }

    object ToggleSwitch {
        const val TRACK_WIDTH_DP: Float = 52f
        const val TRACK_HEIGHT_DP: Float = 32f
        const val KNOB_BASE_DP: Float = 26f
        const val KNOB_INSET_DP: Float = 3f
        const val KNOB_TRAVEL_DP: Float = 20f
        const val KNOB_MAX_GROW_DP: Float = 10f
        const val POS_K: Float = 320f
        const val POS_C: Float = 18f
        const val STRETCH_K: Float = 300f
        const val STRETCH_C: Float = 20f
        const val STRETCH_VELOCITY: Float = 60f
    }

    object NumberStepper {
        const val ROLL_K: Float = 260f
        const val ROLL_C: Float = 24f
        const val WALL_BUTTON_K: Float = 600f
        const val WALL_BUTTON_C: Float = 14f
        const val WALL_NUM_K: Float = 500f
        const val WALL_NUM_C: Float = 16f
        const val WALL_BUTTON_VELOCITY: Float = 300f
        const val WALL_NUM_VELOCITY: Float = 160f
        const val WALL_BUTTON_SCALE: Float = 0.06f
        const val WALL_NUM_SCALE: Float = 0.04f
        const val DISABLED_ALPHA: Float = 0.42f
        const val PAGE_COMMIT_DEBOUNCE_MS: Long = 220L
    }
}
