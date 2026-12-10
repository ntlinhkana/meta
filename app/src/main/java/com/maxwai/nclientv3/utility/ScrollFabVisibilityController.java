package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;

/**
 * Pure-Java directional scroll state machine for auto-hiding a floating action button on scroll down
 * and revealing it immediately on scroll up from anywhere on the page, ignoring micro-jitters.
 */
public final class ScrollFabVisibilityController {

    public enum Action {
        NONE,
        SHOW,
        HIDE
    }

    private final int thresholdPx;
    private boolean visible = true;
    private int accumulatedDy = 0;

    public ScrollFabVisibilityController(int thresholdPx) {
        this.thresholdPx = Math.max(1, thresholdPx);
    }

    @NonNull
    public Action onScrolled(int dy) {
        if (dy == 0) {
            return Action.NONE;
        }
        if ((dy > 0 && accumulatedDy < 0) || (dy < 0 && accumulatedDy > 0)) {
            accumulatedDy = 0;
        }
        accumulatedDy += dy;
        if (accumulatedDy > thresholdPx && visible) {
            visible = false;
            accumulatedDy = 0;
            return Action.HIDE;
        }
        if (accumulatedDy < -thresholdPx && !visible) {
            visible = true;
            accumulatedDy = 0;
            return Action.SHOW;
        }
        return Action.NONE;
    }

    public void forceVisible() {
        visible = true;
        accumulatedDy = 0;
    }

    public boolean isVisible() {
        return visible;
    }
}
