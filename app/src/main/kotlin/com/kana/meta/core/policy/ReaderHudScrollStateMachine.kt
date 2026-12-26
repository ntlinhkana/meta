package com.kana.meta.core.policy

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

    private var packedState: Long = ReaderHudCoreEngine.INITIAL_STATE

    val inTopSpacerZone: Boolean
        get() = ReaderHudCoreEngine.isInTopSpacerZone(packedState)

    val bottomBarVisible: Boolean
        get() = ReaderHudCoreEngine.isBottomBarVisible(packedState)

    val state: HudState
        get() = hudStateForPacked(packedState)

    val isFullyHidden: Boolean
        get() = ReaderHudCoreEngine.isFullyHidden(packedState)

    fun reset(isWebtoon: Boolean, startsInTopSpacer: Boolean): HudState {
        packedState = ReaderHudCoreEngine.reset(isWebtoon, startsInTopSpacer)
        return hudStateForPacked(packedState)
    }

    fun onWebtoonDragPastThreshold(isDragging: Boolean, suppressed: Boolean): HudState {
        packedState = ReaderHudCoreEngine.onWebtoonDragPastThreshold(packedState, isDragging, suppressed)
        return hudStateForPacked(packedState)
    }

    fun onSpacerZoneChanged(nowInSpacerZone: Boolean, isUserDragging: Boolean, suppressed: Boolean): HudState {
        packedState = ReaderHudCoreEngine.onSpacerZoneChanged(
            state = packedState,
            nowInSpacerZone = nowInSpacerZone,
            isUserDragging = isUserDragging,
            suppressed = suppressed
        )
        return hudStateForPacked(packedState)
    }

    @JvmOverloads
    fun onCenterImageTapped(allowOpenFromHidden: Boolean = true): HudState {
        if (!allowOpenFromHidden) {
            if (!ReaderHudCoreEngine.isFullyHidden(packedState)) {
                packedState = ReaderHudCoreEngine.onHideButtonClicked(packedState)
            }
            return hudStateForPacked(packedState)
        }
        packedState = ReaderHudCoreEngine.onCenterImageTapped(packedState)
        return hudStateForPacked(packedState)
    }

    fun onHideButtonClicked(): HudState {
        packedState = ReaderHudCoreEngine.onHideButtonClicked(packedState)
        return hudStateForPacked(packedState)
    }

    fun onCornerPillTapped(): HudState {
        packedState = ReaderHudCoreEngine.onCornerPillTapped(packedState)
        return hudStateForPacked(packedState)
    }

    fun onPagerDragStarted(suppressed: Boolean): HudState {
        packedState = ReaderHudCoreEngine.onPagerDragStarted(packedState, suppressed)
        return hudStateForPacked(packedState)
    }

    companion object {
        private val HUD_STATES = arrayOf(
            HudState(topBarVisible = false, bottomBarVisible = false),
            HudState(topBarVisible = true, bottomBarVisible = false),
            HudState(topBarVisible = false, bottomBarVisible = true),
            HudState(topBarVisible = true, bottomBarVisible = true)
        )

        private fun hudStateForPacked(packed: Long): HudState {
            val topBit = if (ReaderHudCoreEngine.isTopBarVisible(packed)) 1 else 0
            val bottomBit = if (ReaderHudCoreEngine.isBottomBarVisible(packed)) 2 else 0
            return HUD_STATES[topBit or bottomBit]
        }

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
