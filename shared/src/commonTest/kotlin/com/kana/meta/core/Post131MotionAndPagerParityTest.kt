package com.kana.meta.core

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.core.policy.OneShotScrollNonceTracker
import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.components.PagerArrowContrastPolicy
import com.kana.meta.ui.components.inverseRubberBand
import com.kana.meta.ui.theme.DesignBookmarkMotionTokens
import com.kana.meta.ui.theme.buildMaterialColorScheme
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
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

    @Test
    fun pullRefreshInverseRubberBandRoundTripsAndTrackerConsumesCommands() {
        val linearPull = 99f
        assertEquals(180f, inverseRubberBand(linearPull))
        val nonlinearPull = DesignBookmarkMotionTokens.PullRefresh.rubberBand(280f)
        val restored = inverseRubberBand(nonlinearPull)
        assertTrue(abs(restored - 280f) < 0.01f, "Expected inverseRubberBand round-trip ~280, got $restored")

        val viewport = ScrollViewportTracker()
        val snapCmd = viewport.nextCommand(ScrollTopDispatchMode.SNAP)
        val animCmd = viewport.nextCommand(ScrollTopDispatchMode.ANIMATE)
        val tracker = OneShotScrollNonceTracker()
        assertTrue(tracker.consumeIfPending(snapCmd.nonce))
        assertTrue(tracker.consumeIfPending(animCmd.nonce))
        assertEquals(false, tracker.consumeIfPending(animCmd.nonce))
    }

    private fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val hi = max(la, lb)
        val lo = min(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun dangerOnDangerMeetsWcagContrastAndScopedCodeJumpIgnoresOnlineFilters() {
        for (mode in ThemeMode.entries) {
            val tokens = resolveRawFluentTokens(mode)
            val ratio = contrastRatio(tokens.danger, tokens.onDanger)
            assertTrue(
                ratio >= 4.5f,
                "Expected WCAG AA danger/onDanger contrast >= 4.5 for $mode, got $ratio"
            )
            val scheme = buildMaterialColorScheme(tokens)
            assertEquals(tokens.danger, scheme.error)
            assertEquals(tokens.onDanger, scheme.onError)
        }

        assertEquals(
            177013,
            GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit(
                rawInput = "#177013",
                hasActiveAdvancedFilters = false
            )
        )
        assertEquals(
            null,
            GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit(
                rawInput = "177013",
                hasActiveAdvancedFilters = true
            )
        )
    }
}
