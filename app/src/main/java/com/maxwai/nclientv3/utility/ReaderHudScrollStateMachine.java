package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;

/**
 * Pure-Java scroll-coupled HUD state machine for ZoomActivity.
 * Decouples top header visibility from bottom dock visibility so Page 1's static top spacer
 * never exposes a dead black void and never causes coordinate jumps during scroll or HUD toggles.
 */
public final class ReaderHudScrollStateMachine {

    public static final class HudState {
        public final boolean topBarVisible;
        public final boolean bottomBarVisible;
        public final boolean cornerPillVisible;
        public final boolean immersiveSystemBars;

        public HudState(boolean topBarVisible, boolean bottomBarVisible) {
            this.topBarVisible = topBarVisible;
            this.bottomBarVisible = bottomBarVisible;
            this.cornerPillVisible = !topBarVisible && !bottomBarVisible;
            this.immersiveSystemBars = !topBarVisible && !bottomBarVisible;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof HudState)) return false;
            HudState other = (HudState) o;
            return topBarVisible == other.topBarVisible
                && bottomBarVisible == other.bottomBarVisible
                && cornerPillVisible == other.cornerPillVisible
                && immersiveSystemBars == other.immersiveSystemBars;
        }

        @Override
        public int hashCode() {
            int r = topBarVisible ? 1 : 0;
            r = 31 * r + (bottomBarVisible ? 1 : 0);
            return r;
        }

        @NonNull
        @Override
        public String toString() {
            return "HudState{top=" + topBarVisible
                + ", bottom=" + bottomBarVisible
                + ", pill=" + cornerPillVisible
                + ", immersive=" + immersiveSystemBars + '}';
        }
    }

    private boolean webtoonMode = false;
    private boolean inTopSpacerZone = false;
    private boolean topBarVisible = true;
    private boolean bottomBarVisible = true;

    public static boolean isInTopSpacerZone(
        int firstVisiblePosition,
        int firstChildTopPx,
        int measuredTopBarHeightPx
    ) {
        if (measuredTopBarHeightPx <= 0 || firstVisiblePosition > 0 || firstVisiblePosition < 0) {
            return false;
        }
        int topOffset = Math.max(0, measuredTopBarHeightPx - firstChildTopPx);
        return topOffset < measuredTopBarHeightPx;
    }

    @NonNull
    public HudState reset(boolean isWebtoon, boolean startsInTopSpacer) {
        this.webtoonMode = isWebtoon;
        this.inTopSpacerZone = isWebtoon && startsInTopSpacer;
        this.topBarVisible = true;
        this.bottomBarVisible = true;
        return getState();
    }

    @NonNull
    public HudState getState() {
        return new HudState(topBarVisible, bottomBarVisible);
    }

    public boolean isInTopSpacerZone() {
        return inTopSpacerZone;
    }

    public boolean isBottomBarVisible() {
        return bottomBarVisible;
    }

    public boolean isFullyHidden() {
        return !topBarVisible && !bottomBarVisible;
    }

    @NonNull
    public HudState onWebtoonDragPastThreshold(boolean isDragging, boolean suppressed) {
        if (!webtoonMode || !isDragging || suppressed) {
            return getState();
        }
        if (inTopSpacerZone) {
            bottomBarVisible = false;
            topBarVisible = true;
        } else {
            topBarVisible = false;
            bottomBarVisible = false;
        }
        return getState();
    }

    @NonNull
    public HudState onSpacerZoneChanged(boolean nowInSpacerZone, boolean isUserDragging, boolean suppressed) {
        if (!webtoonMode || nowInSpacerZone == inTopSpacerZone) {
            return getState();
        }
        inTopSpacerZone = nowInSpacerZone;
        if (!nowInSpacerZone) {
            if (!suppressed && (!bottomBarVisible || isUserDragging)) {
                topBarVisible = false;
                bottomBarVisible = false;
            }
        } else {
            topBarVisible = true;
        }
        return getState();
    }

    @NonNull
    public HudState onCenterImageTapped() {
        if (!bottomBarVisible) {
            topBarVisible = true;
            bottomBarVisible = true;
        } else if (webtoonMode && inTopSpacerZone) {
            bottomBarVisible = false;
            topBarVisible = true;
        } else {
            topBarVisible = false;
            bottomBarVisible = false;
        }
        return getState();
    }

    @NonNull
    public HudState onHideButtonClicked() {
        if (webtoonMode && inTopSpacerZone) {
            bottomBarVisible = false;
            topBarVisible = true;
        } else {
            topBarVisible = false;
            bottomBarVisible = false;
        }
        return getState();
    }

    @NonNull
    public HudState onCornerPillTapped() {
        topBarVisible = true;
        bottomBarVisible = true;
        return getState();
    }

    @NonNull
    public HudState onPagerDragStarted(boolean suppressed) {
        if (webtoonMode || suppressed) {
            return getState();
        }
        topBarVisible = false;
        bottomBarVisible = false;
        return getState();
    }
}
