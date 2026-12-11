package com.maxwai.nclientv3.core.policy

class ReaderHudScrollStateMachine {

    data class HudState(
        val topBarVisible: Boolean,
        val bottomBarVisible: Boolean
    ) {
        val cornerPillVisible: Boolean
            get() = !topBarVisible && !bottomBarVisible

        val immersiveSystemBars: Boolean
            get() = !topBarVisible && !bottomBarVisible
    }

    private var webtoonMode: Boolean = false
    var inTopSpacerZone: Boolean = false
        private set
    private var topBarVisible: Boolean = true
    var bottomBarVisible: Boolean = true
        private set

    val state: HudState
        get() = HudState(topBarVisible, bottomBarVisible)

    val isFullyHidden: Boolean
        get() = !topBarVisible && !bottomBarVisible

    fun reset(isWebtoon: Boolean, startsInTopSpacer: Boolean): HudState {
        webtoonMode = isWebtoon
        inTopSpacerZone = isWebtoon && startsInTopSpacer
        topBarVisible = true
        bottomBarVisible = true
        return state
    }

    fun onWebtoonDragPastThreshold(isDragging: Boolean, suppressed: Boolean): HudState {
        if (!webtoonMode || !isDragging || suppressed) return state
        if (inTopSpacerZone) {
            bottomBarVisible = false
            topBarVisible = true
        } else {
            topBarVisible = false
            bottomBarVisible = false
        }
        return state
    }

    fun onSpacerZoneChanged(nowInSpacerZone: Boolean, isUserDragging: Boolean, suppressed: Boolean): HudState {
        if (!webtoonMode || nowInSpacerZone == inTopSpacerZone) return state
        inTopSpacerZone = nowInSpacerZone
        if (!nowInSpacerZone) {
            if (!suppressed && (!bottomBarVisible || isUserDragging)) {
                topBarVisible = false
                bottomBarVisible = false
            }
        } else {
            topBarVisible = true
        }
        return state
    }

    fun onCenterImageTapped(): HudState {
        if (!bottomBarVisible) {
            topBarVisible = true
            bottomBarVisible = true
        } else if (webtoonMode && inTopSpacerZone) {
            bottomBarVisible = false
            topBarVisible = true
        } else {
            topBarVisible = false
            bottomBarVisible = false
        }
        return state
    }

    fun onHideButtonClicked(): HudState {
        if (webtoonMode && inTopSpacerZone) {
            bottomBarVisible = false
            topBarVisible = true
        } else {
            topBarVisible = false
            bottomBarVisible = false
        }
        return state
    }

    fun onCornerPillTapped(): HudState {
        topBarVisible = true
        bottomBarVisible = true
        return state
    }

    fun onPagerDragStarted(suppressed: Boolean): HudState {
        if (webtoonMode || suppressed) return state
        topBarVisible = false
        bottomBarVisible = false
        return state
    }

    companion object {
        fun isInTopSpacerZone(
            firstVisibleIndex: Int,
            firstVisibleScrollOffsetPx: Int,
            measuredTopBarHeightPx: Int
        ): Boolean {
            if (measuredTopBarHeightPx <= 0 || firstVisibleIndex != 0) return false
            return firstVisibleScrollOffsetPx < measuredTopBarHeightPx
        }
    }
}
