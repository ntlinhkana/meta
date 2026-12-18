package com.kana.meta.core.policy

import com.kana.meta.core.model.ReadingMode

enum class ReaderTapZoneLayout(val storageKey: Int, val displayLabel: String) {
    RIGHT_AND_LEFT(0, "Left & Right"),
    L_SHAPED(1, "L-Shaped"),
    KINDLE(2, "Kindle (Wide Next)"),
    EDGE(3, "Slim Edges"),
    DISABLED(4, "Disabled (Menu Only)");

    companion object {
        fun fromStorageKey(key: Int): ReaderTapZoneLayout =
            entries.firstOrNull { it.storageKey == key } ?: RIGHT_AND_LEFT
    }
}

enum class ReaderTapInvertMode(val storageKey: Int, val displayLabel: String) {
    NONE(0, "Off"),
    HORIZONTAL(1, "Horizontal"),
    VERTICAL(2, "Vertical"),
    BOTH(3, "Both Axes");

    val invertX: Boolean
        get() = this == HORIZONTAL || this == BOTH

    val invertY: Boolean
        get() = this == VERTICAL || this == BOTH

    companion object {
        fun fromStorageKey(key: Int): ReaderTapInvertMode =
            entries.firstOrNull { it.storageKey == key } ?: NONE
    }
}

enum class ReaderTapAction {
    PREV,
    NEXT,
    MENU
}

object ReaderTapZonePolicy {

    fun resolveAction(
        relX: Float,
        relY: Float,
        layout: ReaderTapZoneLayout,
        useRtl: Boolean,
        invertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
        readingMode: ReadingMode = ReadingMode.PAGED
    ): ReaderTapAction {
        if (readingMode == ReadingMode.VERTICAL || readingMode == ReadingMode.WEBTOON) {
            return ReaderTapAction.MENU
        }
        if (layout == ReaderTapZoneLayout.DISABLED) {
            return ReaderTapAction.MENU
        }
        val clampedX = relX.coerceIn(0f, 1f)
        val clampedY = relY.coerceIn(0f, 1f)
        val flipX = useRtl xor invertMode.invertX
        val x = if (flipX) 1f - clampedX else clampedX
        val y = if (invertMode.invertY) 1f - clampedY else clampedY

        return when (layout) {
            ReaderTapZoneLayout.RIGHT_AND_LEFT -> when {
                x < 0.15f -> ReaderTapAction.PREV
                x > 0.85f -> ReaderTapAction.NEXT
                else -> ReaderTapAction.MENU
            }
            ReaderTapZoneLayout.L_SHAPED -> when {
                x in 0.30f..0.70f && y in 0.30f..0.70f -> ReaderTapAction.MENU
                y < 0.30f -> ReaderTapAction.PREV
                x < 0.30f && y < 0.72f -> ReaderTapAction.PREV
                else -> ReaderTapAction.NEXT
            }
            ReaderTapZoneLayout.KINDLE -> when {
                y < 0.20f -> ReaderTapAction.MENU
                x < 0.25f -> ReaderTapAction.PREV
                else -> ReaderTapAction.NEXT
            }
            ReaderTapZoneLayout.EDGE -> when {
                x < 0.14f -> ReaderTapAction.PREV
                x > 0.86f -> ReaderTapAction.NEXT
                else -> ReaderTapAction.MENU
            }
            ReaderTapZoneLayout.DISABLED -> ReaderTapAction.MENU
        }
    }
}
