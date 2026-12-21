package com.kana.meta.core.policy

import kotlin.math.abs
import kotlin.math.roundToInt

object ReaderLocationCoreEngine {
    const val MAX_STACK_DEPTH: Int = 8
    const val MIN_JUMP_DELTA_PAGES: Int = 3
    const val MIN_SECONDS_PER_PAGE: Float = 2.5f
    const val MAX_SECONDS_PER_PAGE: Float = 45f
    const val DEFAULT_SECONDS_PER_PAGE: Float = 8f

    fun recordJump(
        undoPagesOneBased: List<Int>,
        fromPageOneBased: Int,
        toPageOneBased: Int,
        totalPages: Int
    ): List<Int>? {
        val safeTotal = totalPages.coerceAtLeast(1)
        val from = fromPageOneBased.coerceIn(1, safeTotal)
        val to = toPageOneBased.coerceIn(1, safeTotal)
        if (abs(to - from) < MIN_JUMP_DELTA_PAGES) {
            return null
        }
        val filtered = ArrayList<Int>(undoPagesOneBased.size + 1)
        for (existing in undoPagesOneBased) {
            if (abs(existing - from) > 1 && abs(existing - to) > 0) {
                filtered.add(existing.coerceIn(1, safeTotal))
            }
        }
        filtered.add(from)
        while (filtered.size > MAX_STACK_DEPTH) {
            filtered.removeAt(0)
        }
        return filtered
    }

    fun undo(
        undoPagesOneBased: List<Int>,
        redoPagesOneBased: List<Int>,
        currentPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationStackStep? {
        if (undoPagesOneBased.isEmpty()) return null
        val safeTotal = totalPages.coerceAtLeast(1)
        val cur = currentPageOneBased.coerceIn(1, safeTotal)
        val remainingUndo = ArrayList<Int>(undoPagesOneBased)
        var target = remainingUndo.removeAt(remainingUndo.lastIndex).coerceIn(1, safeTotal)
        while (target == cur && remainingUndo.isNotEmpty()) {
            target = remainingUndo.removeAt(remainingUndo.lastIndex).coerceIn(1, safeTotal)
        }
        if (target == cur) return null

        val nextRedo = ArrayList<Int>(redoPagesOneBased.size + 1)
        for (existing in redoPagesOneBased) {
            if (abs(existing - cur) > 1) {
                nextRedo.add(existing.coerceIn(1, safeTotal))
            }
        }
        nextRedo.add(cur)
        while (nextRedo.size > MAX_STACK_DEPTH) {
            nextRedo.removeAt(0)
        }
        return ReaderLocationStackStep(
            targetPageOneBased = target,
            undoPagesOneBased = remainingUndo,
            redoPagesOneBased = nextRedo
        )
    }

    fun redo(
        undoPagesOneBased: List<Int>,
        redoPagesOneBased: List<Int>,
        currentPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationStackStep? {
        if (redoPagesOneBased.isEmpty()) return null
        val safeTotal = totalPages.coerceAtLeast(1)
        val cur = currentPageOneBased.coerceIn(1, safeTotal)
        val remainingRedo = ArrayList<Int>(redoPagesOneBased)
        var target = remainingRedo.removeAt(remainingRedo.lastIndex).coerceIn(1, safeTotal)
        while (target == cur && remainingRedo.isNotEmpty()) {
            target = remainingRedo.removeAt(remainingRedo.lastIndex).coerceIn(1, safeTotal)
        }
        if (target == cur) return null

        val nextUndo = ArrayList<Int>(undoPagesOneBased.size + 1)
        for (existing in undoPagesOneBased) {
            if (abs(existing - cur) > 1) {
                nextUndo.add(existing.coerceIn(1, safeTotal))
            }
        }
        nextUndo.add(cur)
        while (nextUndo.size > MAX_STACK_DEPTH) {
            nextUndo.removeAt(0)
        }
        return ReaderLocationStackStep(
            targetPageOneBased = target,
            undoPagesOneBased = nextUndo,
            redoPagesOneBased = remainingRedo
        )
    }

    fun togglePin(
        pinnedPageOneBased: Int,
        pageOneBased: Int,
        totalPages: Int
    ): Int {
        val safePage = pageOneBased.coerceIn(1, totalPages.coerceAtLeast(1))
        return if (pinnedPageOneBased == safePage) 0 else safePage
    }

    fun formatEtaLabel(pagesLeft: Int, secondsPerPage: Float): String {
        val safeLeft = pagesLeft.coerceAtLeast(0)
        if (safeLeft == 0) return ""
        val baseSec = if (secondsPerPage.isNaN()) DEFAULT_SECONDS_PER_PAGE else secondsPerPage
        val clampedSec = baseSec.coerceIn(MIN_SECONDS_PER_PAGE, MAX_SECONDS_PER_PAGE)
        val totalSec = (safeLeft * clampedSec).roundToInt()
        return when {
            totalSec < 60 -> "<1m"
            totalSec < 3600 -> "~${(totalSec + 30) / 60}m"
            else -> {
                val hrs = totalSec / 3600
                val mins = (totalSec % 3600) / 60
                "~${hrs}h ${mins}m"
            }
        }
    }

    fun formatCornerPillText(
        mode: CornerPillReadoutMode,
        currentPageOneBased: Int,
        totalPages: Int,
        secondsPerPage: Float,
        clockText: String
    ): String {
        val safeTotal = totalPages.coerceAtLeast(1)
        val cur = currentPageOneBased.coerceIn(1, safeTotal)
        return when (mode) {
            CornerPillReadoutMode.PAGE_FRACTION -> "$cur / $safeTotal"
            CornerPillReadoutMode.PAGES_LEFT_ETA -> {
                val left = (safeTotal - cur).coerceAtLeast(0)
                if (left == 0) {
                    "Last page"
                } else {
                    "$left left · ${formatEtaLabel(left, secondsPerPage)}"
                }
            }
            CornerPillReadoutMode.PAGE_AND_CLOCK -> {
                if (clockText.isNotBlank()) "$cur / $safeTotal · $clockText" else "$cur / $safeTotal"
            }
        }
    }
}
