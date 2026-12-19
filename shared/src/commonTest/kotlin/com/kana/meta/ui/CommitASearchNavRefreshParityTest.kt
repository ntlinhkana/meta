package com.kana.meta.ui

import com.kana.meta.core.policy.ScrollTopDispatchMode
import com.kana.meta.core.policy.ScrollViewportTracker
import com.kana.meta.ui.screens.search.SearchScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CommitASearchNavRefreshParityTest {

    @Test
    fun searchScopeEntriesMatchThreePagePagerOrder() {
        assertEquals(
            listOf(SearchScope.ONLINE, SearchScope.OFFLINE, SearchScope.FAVORITES),
            SearchScope.entries
        )
        assertEquals(3, SearchScope.entries.size)
        assertEquals(0, SearchScope.ONLINE.ordinal)
        assertEquals(1, SearchScope.OFFLINE.ordinal)
        assertEquals(2, SearchScope.FAVORITES.ordinal)
    }

    @Test
    fun scrollViewportTrackerEmitsMonotonicCommandsForRefreshAndSnap() {
        val tracker = ScrollViewportTracker()
        tracker.updatePosition(index = 18, offset = 240)
        assertEquals(18, tracker.currentIndex)
        assertEquals(240, tracker.currentOffset)
        assertFalse(tracker.isAtTop)

        val animatedCmd = tracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
        assertEquals(ScrollTopDispatchMode.ANIMATE, animatedCmd.mode)
        assertTrue(animatedCmd.nonce > 0L)
        assertTrue(tracker.isPending(animatedCmd))

        val snapCmd = tracker.nextCommand(ScrollTopDispatchMode.SNAP)
        assertEquals(ScrollTopDispatchMode.SNAP, snapCmd.mode)
        assertNotEquals(animatedCmd.nonce, snapCmd.nonce)
        assertTrue(snapCmd.nonce > animatedCmd.nonce)
        assertTrue(tracker.isPending(snapCmd))
        tracker.markConsumed(snapCmd.nonce)
        assertFalse(tracker.isPending(animatedCmd))
        assertFalse(tracker.isPending(snapCmd))
    }

    @Test
    fun scrollViewportTrackerResetClearsCapturedOffsetAndConsumedState() {
        val tracker = ScrollViewportTracker()
        tracker.updatePosition(index = 9, offset = 128)
        assertFalse(tracker.isAtTop)
        val cmd = tracker.nextCommand(ScrollTopDispatchMode.ANIMATE)
        tracker.markConsumed(cmd.nonce)
        assertFalse(tracker.isPending(cmd))
        tracker.updatePosition(index = 0, offset = 0)
        assertEquals(0, tracker.currentIndex)
        assertEquals(0, tracker.currentOffset)
        assertTrue(tracker.isAtTop)
    }
}
