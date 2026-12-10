package com.maxwai.nclientv3.utility;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReaderHudScrollStateMachineTest {

    @Test
    public void topSpacerGeometryComputesBoundaryAccurately() {
        int barHeight = 180;
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 180, barHeight));
        assertTrue(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 40, barHeight));
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 0, barHeight));
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, -12, barHeight));
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(1, 180, barHeight));
        assertFalse(ReaderHudScrollStateMachine.isInTopSpacerZone(0, 100, 0));
    }

    @Test
    public void initialOpenAndDragInPage1SpacerHidesOnlyBottomBar() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        ReaderHudScrollStateMachine.HudState initial = sm.reset(true, true);
        assertTrue(initial.topBarVisible);
        assertTrue(initial.bottomBarVisible);
        assertFalse(initial.cornerPillVisible);
        assertFalse(initial.immersiveSystemBars);

        ReaderHudScrollStateMachine.HudState afterDragInSpacer = sm.onWebtoonDragPastThreshold(true, false);
        assertTrue(afterDragInSpacer.topBarVisible);
        assertFalse(afterDragInSpacer.bottomBarVisible);
        assertFalse(afterDragInSpacer.cornerPillVisible);
        assertFalse(afterDragInSpacer.immersiveSystemBars);
    }

    @Test
    public void scrollingPastSpacerHidesTopBarAndShowsCornerPill() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        sm.reset(true, true);
        sm.onWebtoonDragPastThreshold(true, false);

        ReaderHudScrollStateMachine.HudState pastSpacer = sm.onSpacerZoneChanged(false, true, false);
        assertFalse(pastSpacer.topBarVisible);
        assertFalse(pastSpacer.bottomBarVisible);
        assertTrue(pastSpacer.cornerPillVisible);
        assertTrue(pastSpacer.immersiveSystemBars);
    }

    @Test
    public void scrollingBackIntoSpacerRestoresOnlyTopBarWithoutDeadVoid() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        sm.reset(true, true);
        sm.onWebtoonDragPastThreshold(true, false);
        sm.onSpacerZoneChanged(false, true, false);

        ReaderHudScrollStateMachine.HudState backInSpacer = sm.onSpacerZoneChanged(true, true, false);
        assertTrue(backInSpacer.topBarVisible);
        assertFalse(backInSpacer.bottomBarVisible);
        assertFalse(backInSpacer.cornerPillVisible);
        assertFalse(backInSpacer.immersiveSystemBars);
    }

    @Test
    public void centerTapTogglesFullHudPastSpacerAndPreservesTopBarInsideSpacer() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        sm.reset(true, true);

        ReaderHudScrollStateMachine.HudState tapHideInSpacer = sm.onCenterImageTapped();
        assertTrue(tapHideInSpacer.topBarVisible);
        assertFalse(tapHideInSpacer.bottomBarVisible);

        ReaderHudScrollStateMachine.HudState tapRestoreInSpacer = sm.onCenterImageTapped();
        assertTrue(tapRestoreInSpacer.topBarVisible);
        assertTrue(tapRestoreInSpacer.bottomBarVisible);

        sm.onSpacerZoneChanged(false, false, true);
        ReaderHudScrollStateMachine.HudState tapHidePastSpacer = sm.onCenterImageTapped();
        assertFalse(tapHidePastSpacer.topBarVisible);
        assertFalse(tapHidePastSpacer.bottomBarVisible);
        assertTrue(tapHidePastSpacer.cornerPillVisible);

        ReaderHudScrollStateMachine.HudState tapRestorePastSpacer = sm.onCenterImageTapped();
        assertTrue(tapRestorePastSpacer.topBarVisible);
        assertTrue(tapRestorePastSpacer.bottomBarVisible);
        assertFalse(tapRestorePastSpacer.cornerPillVisible);
    }

    @Test
    public void hideButtonAndCornerPillFollowExactSpacerRules() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        sm.reset(true, true);

        ReaderHudScrollStateMachine.HudState hideInSpacer = sm.onHideButtonClicked();
        assertTrue(hideInSpacer.topBarVisible);
        assertFalse(hideInSpacer.bottomBarVisible);

        sm.onSpacerZoneChanged(false, false, false);
        assertTrue(sm.isFullyHidden());

        ReaderHudScrollStateMachine.HudState fromPill = sm.onCornerPillTapped();
        assertTrue(fromPill.topBarVisible);
        assertTrue(fromPill.bottomBarVisible);
        assertFalse(fromPill.cornerPillVisible);

        ReaderHudScrollStateMachine.HudState hidePastSpacer = sm.onHideButtonClicked();
        assertFalse(hidePastSpacer.topBarVisible);
        assertFalse(hidePastSpacer.bottomBarVisible);
        assertTrue(hidePastSpacer.cornerPillVisible);
    }

    @Test
    public void suppressedScrubbingAndPagedModeBehaveCleanly() {
        ReaderHudScrollStateMachine sm = new ReaderHudScrollStateMachine();
        sm.reset(true, true);

        ReaderHudScrollStateMachine.HudState suppressedDrag = sm.onWebtoonDragPastThreshold(true, true);
        assertTrue(suppressedDrag.topBarVisible);
        assertTrue(suppressedDrag.bottomBarVisible);

        ReaderHudScrollStateMachine.HudState suppressedJumpPast = sm.onSpacerZoneChanged(false, false, true);
        assertTrue(suppressedJumpPast.topBarVisible);
        assertTrue(suppressedJumpPast.bottomBarVisible);

        sm.reset(false, false);
        ReaderHudScrollStateMachine.HudState pagerSuppressed = sm.onPagerDragStarted(true);
        assertTrue(pagerSuppressed.topBarVisible);
        assertTrue(pagerSuppressed.bottomBarVisible);

        ReaderHudScrollStateMachine.HudState pagerDrag = sm.onPagerDragStarted(false);
        assertFalse(pagerDrag.topBarVisible);
        assertFalse(pagerDrag.bottomBarVisible);
        assertTrue(pagerDrag.cornerPillVisible);
    }
}
