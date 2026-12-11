package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.policy.ReaderHudScrollStateMachine
import com.maxwai.nclientv3.core.policy.ScrollFabVisibilityController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderHudAndFabTest {

    @Test
    fun webtoonSevenTransitionFlow_preservesPageOneSpacerWithoutDeadVoid() {
        val sm = ReaderHudScrollStateMachine()

        val initial = sm.reset(isWebtoon = true, startsInTopSpacer = true)
        assertTrue(initial.topBarVisible)
        assertTrue(initial.bottomBarVisible)
        assertFalse(initial.cornerPillVisible)

        val draggedInSpacer = sm.onWebtoonDragPastThreshold(isDragging = true, suppressed = false)
        assertTrue(draggedInSpacer.topBarVisible)
        assertFalse(draggedInSpacer.bottomBarVisible)
        assertFalse(draggedInSpacer.cornerPillVisible)

        val exitedSpacer = sm.onSpacerZoneChanged(nowInSpacerZone = false, isUserDragging = true, suppressed = false)
        assertFalse(exitedSpacer.topBarVisible)
        assertFalse(exitedSpacer.bottomBarVisible)
        assertTrue(exitedSpacer.cornerPillVisible)
        assertTrue(exitedSpacer.immersiveSystemBars)

        val reenteredSpacer = sm.onSpacerZoneChanged(nowInSpacerZone = true, isUserDragging = true, suppressed = false)
        assertTrue(reenteredSpacer.topBarVisible)
        assertFalse(reenteredSpacer.bottomBarVisible)

        val tappedInSpacer = sm.onCenterImageTapped()
        assertTrue(tappedInSpacer.topBarVisible)
        assertTrue(tappedInSpacer.bottomBarVisible)

        val hideInSpacer = sm.onHideButtonClicked()
        assertTrue(hideInSpacer.topBarVisible)
        assertFalse(hideInSpacer.bottomBarVisible)

        sm.onSpacerZoneChanged(nowInSpacerZone = false, isUserDragging = true, suppressed = false)
        val cornerTap = sm.onCornerPillTapped()
        assertTrue(cornerTap.topBarVisible)
        assertTrue(cornerTap.bottomBarVisible)
    }

    @Test
    fun pagedMode_hidesBothOnDragUnlessSuppressed() {
        val sm = ReaderHudScrollStateMachine()
        sm.reset(isWebtoon = false, startsInTopSpacer = false)

        val suppressed = sm.onPagerDragStarted(suppressed = true)
        assertTrue(suppressed.topBarVisible)
        assertTrue(suppressed.bottomBarVisible)

        val hidden = sm.onPagerDragStarted(suppressed = false)
        assertTrue(sm.isFullyHidden)
        assertTrue(hidden.cornerPillVisible)
    }

    @Test
    fun spacerZoneCheck_usesStaticMeasuredHeight() {
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 0, 180))
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 179, 180))
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 180, 180))
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(1, 0, 180))
    }

    @Test
    fun scrollFabController_ignoresMicroJitterAndRevealsOnScrollUp() {
        val ctrl = ScrollFabVisibilityController(thresholdPx = 30)
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(10))
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(15))
        assertEquals(ScrollFabVisibilityController.Action.HIDE, ctrl.onScrolled(10))
        assertFalse(ctrl.isVisible)
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(-15))
        assertEquals(ScrollFabVisibilityController.Action.SHOW, ctrl.onScrolled(-20))
        assertTrue(ctrl.isVisible)
    }
}
