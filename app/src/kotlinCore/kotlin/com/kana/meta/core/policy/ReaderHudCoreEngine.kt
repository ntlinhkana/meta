package com.kana.meta.core.policy

object ReaderHudCoreEngine {
    private const val FLAG_WEBTOON_MODE: Long = 1L shl 0
    private const val FLAG_IN_TOP_SPACER_ZONE: Long = 1L shl 1
    private const val FLAG_TOP_BAR_VISIBLE: Long = 1L shl 2
    private const val FLAG_BOTTOM_BAR_VISIBLE: Long = 1L shl 3

    const val INITIAL_STATE: Long = FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE

    fun pack(
        webtoonMode: Boolean,
        inTopSpacerZone: Boolean,
        topBarVisible: Boolean,
        bottomBarVisible: Boolean
    ): Long {
        var bits = 0L
        if (webtoonMode) bits = bits or FLAG_WEBTOON_MODE
        if (inTopSpacerZone) bits = bits or FLAG_IN_TOP_SPACER_ZONE
        if (topBarVisible) bits = bits or FLAG_TOP_BAR_VISIBLE
        if (bottomBarVisible) bits = bits or FLAG_BOTTOM_BAR_VISIBLE
        return bits
    }

    fun isWebtoonMode(state: Long): Boolean = (state and FLAG_WEBTOON_MODE) != 0L

    fun isInTopSpacerZone(state: Long): Boolean = (state and FLAG_IN_TOP_SPACER_ZONE) != 0L

    fun isTopBarVisible(state: Long): Boolean = (state and FLAG_TOP_BAR_VISIBLE) != 0L

    fun isBottomBarVisible(state: Long): Boolean = (state and FLAG_BOTTOM_BAR_VISIBLE) != 0L

    fun isFullyHidden(state: Long): Boolean =
        (state and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE)) == 0L

    fun reset(isWebtoon: Boolean, startsInTopSpacer: Boolean): Long {
        var bits = FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE
        if (isWebtoon) {
            bits = bits or FLAG_WEBTOON_MODE
            if (startsInTopSpacer) {
                bits = bits or FLAG_IN_TOP_SPACER_ZONE
            }
        }
        return bits
    }

    fun onWebtoonDragPastThreshold(state: Long, isDragging: Boolean, suppressed: Boolean): Long {
        if ((state and FLAG_WEBTOON_MODE) == 0L || !isDragging || suppressed) return state
        val base = state and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE).inv()
        return if ((state and FLAG_IN_TOP_SPACER_ZONE) != 0L) {
            base or FLAG_TOP_BAR_VISIBLE
        } else {
            base
        }
    }

    fun onSpacerZoneChanged(
        state: Long,
        nowInSpacerZone: Boolean,
        isUserDragging: Boolean,
        suppressed: Boolean
    ): Long {
        if ((state and FLAG_WEBTOON_MODE) == 0L) return state
        val wasInSpacerZone = (state and FLAG_IN_TOP_SPACER_ZONE) != 0L
        if (nowInSpacerZone == wasInSpacerZone) return state
        var next = if (nowInSpacerZone) {
            state or FLAG_IN_TOP_SPACER_ZONE
        } else {
            state and FLAG_IN_TOP_SPACER_ZONE.inv()
        }
        if (!nowInSpacerZone) {
            val bottomVisible = (next and FLAG_BOTTOM_BAR_VISIBLE) != 0L
            if (!suppressed && (!bottomVisible || isUserDragging)) {
                next = next and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE).inv()
            }
        } else {
            next = next or FLAG_TOP_BAR_VISIBLE
        }
        return next
    }

    fun onCenterImageTapped(state: Long): Long {
        val base = state and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE).inv()
        return when {
            (state and FLAG_BOTTOM_BAR_VISIBLE) == 0L ->
                base or FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE
            (state and (FLAG_WEBTOON_MODE or FLAG_IN_TOP_SPACER_ZONE)) ==
                (FLAG_WEBTOON_MODE or FLAG_IN_TOP_SPACER_ZONE) ->
                base or FLAG_TOP_BAR_VISIBLE
            else -> base
        }
    }

    fun onHideButtonClicked(state: Long): Long {
        val base = state and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE).inv()
        return if ((state and (FLAG_WEBTOON_MODE or FLAG_IN_TOP_SPACER_ZONE)) ==
            (FLAG_WEBTOON_MODE or FLAG_IN_TOP_SPACER_ZONE)
        ) {
            base or FLAG_TOP_BAR_VISIBLE
        } else {
            base
        }
    }

    fun onCornerPillTapped(state: Long): Long =
        state or FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE

    fun onPagerDragStarted(state: Long, suppressed: Boolean): Long {
        if ((state and FLAG_WEBTOON_MODE) != 0L || suppressed) return state
        return state and (FLAG_TOP_BAR_VISIBLE or FLAG_BOTTOM_BAR_VISIBLE).inv()
    }
}
