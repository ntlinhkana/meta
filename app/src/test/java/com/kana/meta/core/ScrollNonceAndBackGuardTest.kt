package com.kana.meta.core

import com.kana.meta.core.policy.OneShotScrollNonceTracker
import com.kana.meta.core.policy.SafeBackPopGuard
import com.kana.meta.ui.components.PagerArrowContrastPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollNonceAndBackGuardTest {

    @Test
    fun oneShotScrollNonceConsumesOnceAndNeverReTriggersOnReEntry() {
        val tracker = OneShotScrollNonceTracker()
        assertFalse(tracker.consumeIfPending(0L))
        assertTrue(tracker.consumeIfPending(1L))
        assertEquals(1L, tracker.currentConsumedNonce())

        assertFalse(tracker.consumeIfPending(1L))
        assertFalse(tracker.consumeIfPending(1L))

        assertTrue(tracker.consumeIfPending(2L))
        assertEquals(2L, tracker.currentConsumedNonce())
        assertFalse(tracker.consumeIfPending(2L))
        assertFalse(tracker.consumeIfPending(1L))
    }

    @Test
    fun safeBackPopGuardBlocksDoublePopStaleEntryAndRootExit() {
        val guard = SafeBackPopGuard()

        assertFalse(
            guard.canPop(
                entryId = "root",
                currentTopEntryId = "root",
                hasPreviousEntry = false,
                isLifecycleAtLeastStarted = true
            )
        )

        assertFalse(
            guard.canPop(
                entryId = "detail_1",
                currentTopEntryId = "reader_1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )

        assertFalse(
            guard.canPop(
                entryId = "detail_1",
                currentTopEntryId = "detail_1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = false
            )
        )

        assertTrue(
            guard.canPop(
                entryId = "detail_1",
                currentTopEntryId = "detail_1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )

        assertFalse(
            guard.canPop(
                entryId = "detail_1",
                currentTopEntryId = "detail_1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )

        assertTrue(
            guard.canPop(
                entryId = "detail_2",
                currentTopEntryId = "detail_2",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )
    }

    @Test
    fun pagerArrowContrastPolicyGivesEnabledButtonsHigherContrastThanDisabledInLightAndDark() {
        val lightEnabledBorder = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = true, isDark = false)
        val lightDisabledBorder = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = false, isDark = false)
        assertTrue(lightEnabledBorder > lightDisabledBorder * 2f)

        val darkEnabledBorder = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = true, isDark = true)
        val darkDisabledBorder = PagerArrowContrastPolicy.resolveBorderAlpha(enabled = false, isDark = true)
        assertTrue(darkEnabledBorder > darkDisabledBorder * 2f)

        assertTrue(
            PagerArrowContrastPolicy.resolveIconAlpha(enabled = true) >
                PagerArrowContrastPolicy.resolveIconAlpha(enabled = false) * 2f
        )
    }
}
