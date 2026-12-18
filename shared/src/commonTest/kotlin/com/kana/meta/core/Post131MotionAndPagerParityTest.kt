package com.kana.meta.core

import com.kana.meta.ui.components.PagerArrowContrastPolicy
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Post131MotionAndPagerParityTest {

    @Test
    fun designBookmarkSpringConversionMatchesAnalyticalFormula() {
        val spec = DesignBookmarkMotionTokens.springFromKc<Float>(
            stiffness = 620f,
            damping = 40f,
            mass = 1f
        )
        val expectedRatio = 40f / (2f * sqrt(620f))
        assertEquals(620f, spec.stiffness)
        assertTrue(abs(spec.dampingRatio - expectedRatio) < 0.0001f)
    }

    @Test
    fun floatSpringReduceMotionEnforcesCriticalDampingAndFastStiffness() {
        val normal = DesignBookmarkMotionTokens.floatSpring(
            stiffness = 300f,
            damping = 20f,
            reduceMotion = false
        )
        val reduced = DesignBookmarkMotionTokens.floatSpring(
            stiffness = 300f,
            damping = 20f,
            reduceMotion = true
        )
        assertEquals(300f, normal.stiffness)
        assertEquals(1f, reduced.dampingRatio)
        assertEquals(1200f, reduced.stiffness)
    }

    @Test
    fun commandButtonAndNumberStepperConstantsMatchSpec() {
        assertEquals(28f, DesignBookmarkMotionTokens.CommandButton.openDamping(30f))
        assertEquals(34f, DesignBookmarkMotionTokens.CommandButton.openDamping(0f))
        assertEquals(14f, DesignBookmarkMotionTokens.CommandButton.openDamping(100f))
        assertEquals(220L, DesignBookmarkMotionTokens.NumberStepper.PAGE_COMMIT_DEBOUNCE_MS)
        assertEquals(1f, PagerArrowContrastPolicy.resolveIconAlpha(true))
        assertEquals(0.36f, PagerArrowContrastPolicy.resolveIconAlpha(false))
    }

    @Test
    fun pullRefreshRubberBandAndVelocityStretchStayMonotonic() {
        val low = DesignBookmarkMotionTokens.PullRefresh.rubberBand(100f)
        val mid = DesignBookmarkMotionTokens.PullRefresh.rubberBand(180f)
        val high = DesignBookmarkMotionTokens.PullRefresh.rubberBand(400f)
        assertEquals(55f, low)
        assertEquals(99f, mid)
        assertTrue(high > mid && high < 159f)
        assertEquals(1f, DesignBookmarkMotionTokens.PullRefresh.velocityStretch(0f))
        assertEquals(1.35f, DesignBookmarkMotionTokens.PullRefresh.velocityStretch(9999f))
    }
}
