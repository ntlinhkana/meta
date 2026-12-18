package com.kana.meta.core

import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.OnboardingDefaults
import com.kana.meta.core.policy.OneShotScrollNonceTracker
import com.kana.meta.core.policy.SafeBackPopGuard
import com.kana.meta.ui.navigation.MetaRoutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Phase9NavigationAndOnboardingTest {

    @Test
    fun onboardingStepCountIncludesThemeModeStep() {
        assertEquals(9, OnboardingDefaults.ONBOARDING_STEP_COUNT)
        assertEquals(5, OnboardingDefaults.THEME_STEP_INDEX)
    }

    @Test
    fun safeBackPopGuardBlocksDoubleTapOnSameEntry() {
        val guard = SafeBackPopGuard()
        assertTrue(
            guard.canPop(
                entryId = "detail-1",
                currentTopEntryId = "detail-1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )
        assertFalse(
            guard.canPop(
                entryId = "detail-1",
                currentTopEntryId = "detail-1",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )
        assertTrue(
            guard.canPop(
                entryId = "detail-2",
                currentTopEntryId = "detail-2",
                hasPreviousEntry = true,
                isLifecycleAtLeastStarted = true
            )
        )
    }

    @Test
    fun oneShotScrollNonceTrackerConsumesEachNonceOnce() {
        val tracker = OneShotScrollNonceTracker()
        assertFalse(tracker.consumeIfPending(0L))
        assertTrue(tracker.consumeIfPending(1L))
        assertFalse(tracker.consumeIfPending(1L))
        assertTrue(tracker.consumeIfPending(2L))
        assertFalse(tracker.consumeIfPending(2L))
    }

    @Test
    fun metaRoutesBase64RoundTripHandlesUnicodeAndPunctuation() {
        val raw = "artist:\"alpha/beta\" + full color 日本語"
        val encoded = MetaRoutes.encodeArg(raw)
        assertTrue(encoded.startsWith("b64_"))
        assertEquals(raw, MetaRoutes.decodeArg(encoded))

        val feedRoute = MetaRoutes.feedSub(raw, SortType.POPULAR_WEEKLY, "Title #1?")
        assertTrue(feedRoute.startsWith("feed_sub?"))
        val detailRoute = MetaRoutes.galleryDetail(177013, "/var/mobile/NClientV3/Download/Test [1]/", "NONE")
        assertTrue(detailRoute.startsWith("gallery/177013?"))
        val readerRoute = MetaRoutes.reader(177013, 12, "/var/mobile/NClientV3/Download/Test/", true)
        assertTrue(readerRoute.startsWith("reader/177013?"))
    }
}
