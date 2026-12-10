package com.maxwai.nclientv3;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import org.junit.Test;

public class ReaderHudBehaviorTest {

    @Test
    public void pagerAutoHidesOnlyOnActiveUserDragWhenVisible() {
        assertTrue(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_DRAGGING, false, false, false));

        // Programmatic / settling / idle states must never trigger auto-hide
        assertFalse(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_SETTLING, false, false, false));
        assertFalse(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_IDLE, false, false, false));

        // Active HUD scrubbing or programmatic jump grace window suppresses auto-hide
        assertFalse(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_DRAGGING, false, true, false));
        assertFalse(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_DRAGGING, false, false, true));
        assertFalse(ZoomActivity.shouldAutoHideOnPagerDrag(
            ViewPager2.SCROLL_STATE_DRAGGING, true, false, false));
    }

    @Test
    public void webtoonAutoHidesOnlyAfterExceedingTouchSlopDuringUserDrag() {
        int slop = 24;
        // Tiny jitter below touch slop does not misfire
        assertFalse(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, 12, slop, false, false, false));
        assertFalse(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, -15, slop, false, false, false));

        // Real drag exceeding slop hides HUD
        assertTrue(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, 28, slop, false, false, false));
        assertTrue(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, -30, slop, false, false, false));

        // Programmatic fling/settling or HUD interaction must not auto-hide
        assertFalse(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_SETTLING, 200, slop, false, false, false));
        assertFalse(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, 200, slop, false, true, false));
        assertFalse(ZoomActivity.shouldAutoHideOnWebtoonScroll(
            RecyclerView.SCROLL_STATE_DRAGGING, 200, slop, false, false, true));
    }
}
