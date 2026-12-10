package com.maxwai.nclientv3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.maxwai.nclientv3.api.RandomGalleryPool;
import com.maxwai.nclientv3.utility.ScrollFabVisibilityController;

import org.junit.Test;

public class RandomFlowTest {

    @Test
    public void scrollDownHidesAndScrollUpAnywhereRevealsFab() {
        ScrollFabVisibilityController ctrl = new ScrollFabVisibilityController(30);
        assertTrue(ctrl.isVisible());

        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(10));
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(15));
        assertTrue(ctrl.isVisible());

        assertEquals(ScrollFabVisibilityController.Action.HIDE, ctrl.onScrolled(10));
        assertFalse(ctrl.isVisible());

        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(50));
        assertFalse(ctrl.isVisible());

        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(-20));
        assertEquals(ScrollFabVisibilityController.Action.SHOW, ctrl.onScrolled(-15));
        assertTrue(ctrl.isVisible());
    }

    @Test
    public void directionReversalResetsAccumulatorAndIgnoresMicroJitter() {
        ScrollFabVisibilityController ctrl = new ScrollFabVisibilityController(24);
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(20));
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(-5));
        assertEquals(ScrollFabVisibilityController.Action.NONE, ctrl.onScrolled(20));
        assertTrue(ctrl.isVisible());

        assertEquals(ScrollFabVisibilityController.Action.HIDE, ctrl.onScrolled(10));
        assertFalse(ctrl.isVisible());

        ctrl.forceVisible();
        assertTrue(ctrl.isVisible());
    }

    @Test
    public void randomPoolRetryAndRefillBoundsPreventInfiniteLoops() {
        assertTrue(RandomGalleryPool.shouldRetry(0));
        assertTrue(RandomGalleryPool.shouldRetry(1));
        assertFalse(RandomGalleryPool.shouldRetry(RandomGalleryPool.MAX_RETRIES));
        assertFalse(RandomGalleryPool.shouldRetry(10));

        assertEquals(400L, RandomGalleryPool.backoffDelayMs(0));
        assertEquals(800L, RandomGalleryPool.backoffDelayMs(1));
        assertEquals(1600L, RandomGalleryPool.backoffDelayMs(2));
        assertEquals(RandomGalleryPool.MAX_BACKOFF_MS, RandomGalleryPool.backoffDelayMs(8));

        assertTrue(RandomGalleryPool.shouldRefill(0, 0, false));
        assertTrue(RandomGalleryPool.shouldRefill(2, 0, false));
        assertFalse(RandomGalleryPool.shouldRefill(3, 0, false));
        assertFalse(RandomGalleryPool.shouldRefill(2, 1, false));
        assertFalse(RandomGalleryPool.shouldRefill(0, 0, true));
    }
}
