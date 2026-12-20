package com.kana.meta.core.policy

import com.kana.meta.scalacore.reader.ReaderFacade

object ReaderHudCoreEngine {
    val INITIAL_STATE: Long = ReaderFacade.hudInit()

    fun pack(
        webtoonMode: Boolean,
        inTopSpacerZone: Boolean,
        topBarVisible: Boolean,
        bottomBarVisible: Boolean
    ): Long = ReaderFacade.hudPackFlags(
        webtoonMode,
        inTopSpacerZone,
        topBarVisible,
        bottomBarVisible
    )

    fun isWebtoonMode(state: Long): Boolean = ReaderFacade.hudWebtoonMode(state)

    fun isInTopSpacerZone(state: Long): Boolean = ReaderFacade.hudInTopSpacerZone(state)

    fun isTopBarVisible(state: Long): Boolean = ReaderFacade.hudTopBarVisible(state)

    fun isBottomBarVisible(state: Long): Boolean = ReaderFacade.hudBottomBarVisible(state)

    fun isFullyHidden(state: Long): Boolean = ReaderFacade.hudIsFullyHidden(state)

    fun reset(isWebtoon: Boolean, startsInTopSpacer: Boolean): Long =
        ReaderFacade.hudReset(isWebtoon, startsInTopSpacer)

    fun onWebtoonDragPastThreshold(state: Long, isDragging: Boolean, suppressed: Boolean): Long =
        ReaderFacade.hudOnWebtoonDragPastThreshold(state, isDragging, suppressed)

    fun onSpacerZoneChanged(
        state: Long,
        nowInSpacerZone: Boolean,
        isUserDragging: Boolean,
        suppressed: Boolean
    ): Long = ReaderFacade.hudOnSpacerZoneChanged(
        state,
        nowInSpacerZone,
        isUserDragging,
        suppressed
    )

    fun onCenterImageTapped(state: Long): Long = ReaderFacade.hudOnCenterImageTapped(state)

    fun onHideButtonClicked(state: Long): Long = ReaderFacade.hudOnHideButtonClicked(state)

    fun onCornerPillTapped(state: Long): Long = ReaderFacade.hudOnCornerPillTapped(state)

    fun onPagerDragStarted(state: Long, suppressed: Boolean): Long =
        ReaderFacade.hudOnPagerDragStarted(state, suppressed)
}
