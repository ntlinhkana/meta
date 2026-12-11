package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.policy.ReaderHudScrollStateMachine
import com.maxwai.nclientv3.core.policy.ScrollFabVisibilityController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderHudStateMachineFullTest {

    @Test
    fun webtoonSpacerZoneKeepsTopBarPinnedWhileHidingBottomDock() {
        val sm = ReaderHudScrollStateMachine()
        val initial = sm.reset(isWebtoon = true, startsInTopSpacer = true)
        assertTrue(initial.topBarVisible)
        assertTrue(initial.bottomBarVisible)
        assertFalse(initial.cornerPillVisible)

        val dragged = sm.onWebtoonDragPastThreshold(isDragging = true, suppressed = false)
        assertTrue(dragged.topBarVisible)
        assertFalse(dragged.bottomBarVisible)
        assertFalse(dragged.cornerPillVisible)

        val leftSpacer = sm.onSpacerZoneChanged(nowInSpacerZone = false, isUserDragging = true, suppressed = false)
        assertFalse(leftSpacer.topBarVisible)
        assertFalse(leftSpacer.bottomBarVisible)
        assertTrue(leftSpacer.cornerPillVisible)
        assertTrue(leftSpacer.immersiveSystemBars)

        val backIntoSpacer = sm.onSpacerZoneChanged(nowInSpacerZone = true, isUserDragging = true, suppressed = false)
        assertTrue(backIntoSpacer.topBarVisible)
        assertFalse(backIntoSpacer.bottomBarVisible)
    }

    @Test
    fun centerTapAndCornerPillToggleCorrectlyInBothModes() {
        val sm = ReaderHudScrollStateMachine()
        sm.reset(isWebtoon = false, startsInTopSpacer = false)
        val hidden = sm.onCenterImageTapped()
        assertFalse(hidden.topBarVisible)
        assertFalse(hidden.bottomBarVisible)
        assertTrue(hidden.cornerPillVisible)

        val restoredByPill = sm.onCornerPillTapped()
        assertTrue(restoredByPill.topBarVisible)
        assertTrue(restoredByPill.bottomBarVisible)

        val hiddenByButton = sm.onHideButtonClicked()
        assertTrue(hiddenByButton.cornerPillVisible)

        val restoredByCenter = sm.onCenterImageTapped()
        assertTrue(restoredByCenter.topBarVisible)
        assertTrue(restoredByCenter.bottomBarVisible)
    }

    @Test
    fun pagerDragHidesHudOnlyOutsideWebtoonAndWhenUnsuppressed() {
        val sm = ReaderHudScrollStateMachine()
        sm.reset(isWebtoon = false, startsInTopSpacer = false)
        assertTrue(sm.onPagerDragStarted(suppressed = true).topBarVisible)
        assertFalse(sm.onPagerDragStarted(suppressed = false).topBarVisible)

        sm.reset(isWebtoon = true, startsInTopSpacer = true)
        assertTrue(sm.onPagerDragStarted(suppressed = false).topBarVisible)
    }

    @Test
    fun topSpacerZonePixelBoundaryCheckIsExact() {
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 0, 120))
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 119, 120))
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 120, 120))
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(1, 0, 120))
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 0, 0))
    }

    @Test
    fun scrollFabControllerRequiresThresholdAndResetsOnDirectionFlip() {
        val ctrl = ScrollFabVisibilityController(thresholdPx = 30)
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(20))
        assertTrue(ctrl.isVisible)
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(-10))
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(25))
        assertEquals(ScrollFabVisibilityController.Action.HIDE, ctrl.onScrolled(10))
        assertFalse(ctrl.isVisible)
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(-20))
        assertEquals(ScrollFabVisibilityController.Action.SHOW, ctrl.onScrolled(-15))
        assertTrue(ctrl.isVisible)
        ctrl.onScrolled(50)
        assertFalse(ctrl.isVisible)
        ctrl.forceVisible()
        assertTrue(ctrl.isVisible)
    }
}
