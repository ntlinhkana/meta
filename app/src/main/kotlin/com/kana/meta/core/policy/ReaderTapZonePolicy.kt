package com.kana.meta.core.policy

import com.kana.meta.core.model.ReadingMode

enum class ReaderTapZoneLayout(val storageKey: Int, val displayLabel: String) {
    RIGHT_AND_LEFT(0, "Left & Right"),
    L_SHAPED(1, "L-Shaped"),
    KINDLE(2, "Kindle (Wide Next)"),
    EDGE(3, "Slim Edges"),
    DISABLED(4, "Disabled (Menu Only)"),
    CUSTOM(5, "Custom");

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
    MENU,
    NONE
}

enum class CustomTapZoneAction(
    val storageKey: Int,
    val displayLabel: String,
    val tapAction: ReaderTapAction
) {
    PREV(0, "Prev", ReaderTapAction.PREV),
    NEXT(1, "Next", ReaderTapAction.NEXT),
    TOGGLE_HUD(2, "Controls", ReaderTapAction.MENU),
    NONE(3, "Off", ReaderTapAction.NONE);

    companion object {
        fun fromStorageKey(key: Int): CustomTapZoneAction =
            entries.firstOrNull { it.storageKey == key } ?: NONE
    }
}

data class CustomTapZoneConfig(
    val leftPercent: Int = DEFAULT_LEFT_PERCENT,
    val rightPercent: Int = DEFAULT_RIGHT_PERCENT,
    val leftAction: CustomTapZoneAction = CustomTapZoneAction.PREV,
    val centerAction: CustomTapZoneAction = CustomTapZoneAction.TOGGLE_HUD,
    val rightAction: CustomTapZoneAction = CustomTapZoneAction.NEXT
) {
    val centerPercent: Int
        get() = (100 - leftPercent - rightPercent).coerceAtLeast(0)

    fun normalized(priorityLeft: Boolean = true): CustomTapZoneConfig {
        val rawL = leftPercent.coerceIn(0, 100)
        val rawR = rightPercent.coerceIn(0, 100)
        val finalL: Int
        val finalR: Int
        if (rawL + rawR <= 100) {
            finalL = rawL
            finalR = rawR
        } else if (priorityLeft) {
            finalL = rawL
            finalR = (100 - rawL).coerceAtLeast(0)
        } else {
            finalR = rawR
            finalL = (100 - rawR).coerceAtLeast(0)
        }
        return copy(leftPercent = finalL, rightPercent = finalR)
    }

    fun withLeftPercent(nextLeft: Int): CustomTapZoneConfig {
        return copy(leftPercent = nextLeft).normalized(priorityLeft = true)
    }

    fun withRightPercent(nextRight: Int): CustomTapZoneConfig {
        return copy(rightPercent = nextRight).normalized(priorityLeft = false)
    }

    companion object {
        const val DEFAULT_LEFT_PERCENT: Int = 30
        const val DEFAULT_RIGHT_PERCENT: Int = 30
        val DEFAULT: CustomTapZoneConfig = CustomTapZoneConfig()
    }
}

data class TapZoneNormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val action: ReaderTapAction
)

object ReaderTapZonePolicy {

    fun resolveAction(
        relX: Float,
        relY: Float,
        layout: ReaderTapZoneLayout,
        useRtl: Boolean,
        invertMode: ReaderTapInvertMode = ReaderTapInvertMode.NONE,
        readingMode: ReadingMode = ReadingMode.PAGED,
        customConfig: CustomTapZoneConfig = CustomTapZoneConfig.DEFAULT,
        enableCenterTapHudToggle: Boolean = true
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

        if (layout == ReaderTapZoneLayout.CUSTOM) {
            val norm = customConfig.normalized()
            val leftBound = norm.leftPercent / 100f
            val rightStart = (100 - norm.rightPercent) / 100f
            val picked = when {
                norm.leftPercent > 0 && x < leftBound -> norm.leftAction.tapAction
                norm.rightPercent > 0 && x >= rightStart -> norm.rightAction.tapAction
                else -> norm.centerAction.tapAction
            }
            return picked
        }

        val raw = when (layout) {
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
            ReaderTapZoneLayout.DISABLED,
            ReaderTapZoneLayout.CUSTOM -> ReaderTapAction.MENU
        }
        if (raw == ReaderTapAction.MENU && !enableCenterTapHudToggle) {
            return ReaderTapAction.MENU
        }
        return raw
    }

    fun buildNormalizedRects(
        layout: ReaderTapZoneLayout,
        useRtl: Boolean,
        invertMode: ReaderTapInvertMode,
        readingMode: ReadingMode,
        customConfig: CustomTapZoneConfig = CustomTapZoneConfig.DEFAULT
    ): List<TapZoneNormalizedRect> {
        if (readingMode == ReadingMode.VERTICAL ||
            readingMode == ReadingMode.WEBTOON ||
            layout == ReaderTapZoneLayout.DISABLED
        ) {
            return listOf(TapZoneNormalizedRect(0f, 0f, 1f, 1f, ReaderTapAction.MENU))
        }
        val base = when (layout) {
            ReaderTapZoneLayout.RIGHT_AND_LEFT -> listOf(
                TapZoneNormalizedRect(0f, 0f, 0.15f, 1f, ReaderTapAction.PREV),
                TapZoneNormalizedRect(0.15f, 0f, 0.85f, 1f, ReaderTapAction.MENU),
                TapZoneNormalizedRect(0.85f, 0f, 1f, 1f, ReaderTapAction.NEXT)
            )
            ReaderTapZoneLayout.EDGE -> listOf(
                TapZoneNormalizedRect(0f, 0f, 0.14f, 1f, ReaderTapAction.PREV),
                TapZoneNormalizedRect(0.14f, 0f, 0.86f, 1f, ReaderTapAction.MENU),
                TapZoneNormalizedRect(0.86f, 0f, 1f, 1f, ReaderTapAction.NEXT)
            )
            ReaderTapZoneLayout.KINDLE -> listOf(
                TapZoneNormalizedRect(0f, 0f, 1f, 0.20f, ReaderTapAction.MENU),
                TapZoneNormalizedRect(0f, 0.20f, 0.25f, 1f, ReaderTapAction.PREV),
                TapZoneNormalizedRect(0.25f, 0.20f, 1f, 1f, ReaderTapAction.NEXT)
            )
            ReaderTapZoneLayout.L_SHAPED -> listOf(
                TapZoneNormalizedRect(0f, 0f, 1f, 0.30f, ReaderTapAction.PREV),
                TapZoneNormalizedRect(0f, 0.30f, 0.30f, 0.72f, ReaderTapAction.PREV),
                TapZoneNormalizedRect(0.30f, 0.30f, 0.70f, 0.70f, ReaderTapAction.MENU),
                TapZoneNormalizedRect(0.70f, 0.30f, 1f, 1f, ReaderTapAction.NEXT),
                TapZoneNormalizedRect(0.30f, 0.70f, 0.70f, 1f, ReaderTapAction.NEXT),
                TapZoneNormalizedRect(0f, 0.72f, 0.30f, 1f, ReaderTapAction.NEXT)
            )
            ReaderTapZoneLayout.CUSTOM -> {
                val norm = customConfig.normalized()
                val lEnd = norm.leftPercent / 100f
                val rStart = (100 - norm.rightPercent) / 100f
                buildList {
                    if (norm.leftPercent > 0) {
                        add(TapZoneNormalizedRect(0f, 0f, lEnd, 1f, norm.leftAction.tapAction))
                    }
                    if (norm.centerPercent > 0) {
                        add(TapZoneNormalizedRect(lEnd, 0f, rStart, 1f, norm.centerAction.tapAction))
                    }
                    if (norm.rightPercent > 0) {
                        add(TapZoneNormalizedRect(rStart, 0f, 1f, 1f, norm.rightAction.tapAction))
                    }
                }.ifEmpty {
                    listOf(TapZoneNormalizedRect(0f, 0f, 1f, 1f, norm.centerAction.tapAction))
                }
            }
            ReaderTapZoneLayout.DISABLED -> listOf(
                TapZoneNormalizedRect(0f, 0f, 1f, 1f, ReaderTapAction.MENU)
            )
        }
        val flipX = useRtl xor invertMode.invertX
        val flipY = invertMode.invertY
        if (!flipX && !flipY) return base
        return base.map { r ->
            val l = if (flipX) 1f - r.right else r.left
            val ri = if (flipX) 1f - r.left else r.right
            val t = if (flipY) 1f - r.bottom else r.top
            val b = if (flipY) 1f - r.top else r.bottom
            TapZoneNormalizedRect(l, t, ri, b, r.action)
        }
    }
}
