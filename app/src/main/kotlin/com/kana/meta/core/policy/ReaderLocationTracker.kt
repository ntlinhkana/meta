package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class CornerPillReadoutMode(val storageKey: Int) {
    PAGE_FRACTION(0),
    PAGES_LEFT_ETA(1),
    PAGE_AND_CLOCK(2);

    fun next(): CornerPillReadoutMode = when (this) {
        PAGE_FRACTION -> PAGES_LEFT_ETA
        PAGES_LEFT_ETA -> PAGE_AND_CLOCK
        PAGE_AND_CLOCK -> PAGE_FRACTION
    }

    companion object {
        fun fromStorageKey(key: Int): CornerPillReadoutMode =
            entries.firstOrNull { it.storageKey == key } ?: PAGE_FRACTION
    }
}

@Immutable
data class ReaderLocationState(
    val undoPagesOneBased: ImmutableList<Int> = persistentListOf(),
    val redoPagesOneBased: ImmutableList<Int> = persistentListOf(),
    val pinnedPageOneBased: Int = 0
) {
    val lastUndoPageOneBased: Int?
        get() = undoPagesOneBased.lastOrNull()

    val lastRedoPageOneBased: Int?
        get() = redoPagesOneBased.lastOrNull()

    val hasPin: Boolean
        get() = pinnedPageOneBased > 0
}

object ReaderLocationTracker {
    private const val MAX_STACK_DEPTH = 8
    const val MIN_JUMP_DELTA_PAGES = 3

    fun recordJump(
        state: ReaderLocationState,
        fromPageOneBased: Int,
        toPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationState {
        val safeTotal = totalPages.coerceAtLeast(1)
        val from = fromPageOneBased.coerceIn(1, safeTotal)
        val to = toPageOneBased.coerceIn(1, safeTotal)
        if (abs(to - from) < MIN_JUMP_DELTA_PAGES) {
            return state
        }
        val filtered = ArrayList<Int>(state.undoPagesOneBased.size + 1)
        for (existing in state.undoPagesOneBased) {
            if (abs(existing - from) > 1 && abs(existing - to) > 0) {
                filtered.add(existing.coerceIn(1, safeTotal))
            }
        }
        filtered.add(from)
        while (filtered.size > MAX_STACK_DEPTH) {
            filtered.removeAt(0)
        }
        return state.copy(
            undoPagesOneBased = filtered.toImmutableList(),
            redoPagesOneBased = persistentListOf()
        )
    }

    fun undo(
        state: ReaderLocationState,
        currentPageOneBased: Int,
        totalPages: Int
    ): Pair<Int, ReaderLocationState>? {
        if (state.undoPagesOneBased.isEmpty()) return null
        val safeTotal = totalPages.coerceAtLeast(1)
        val cur = currentPageOneBased.coerceIn(1, safeTotal)
        val remainingUndo = ArrayList<Int>(state.undoPagesOneBased)
        var target = remainingUndo.removeAt(remainingUndo.lastIndex).coerceIn(1, safeTotal)
        while (target == cur && remainingUndo.isNotEmpty()) {
            target = remainingUndo.removeAt(remainingUndo.lastIndex).coerceIn(1, safeTotal)
        }
        if (target == cur) return null

        val nextRedo = ArrayList<Int>(state.redoPagesOneBased.size + 1)
        for (existing in state.redoPagesOneBased) {
            if (abs(existing - cur) > 1) {
                nextRedo.add(existing.coerceIn(1, safeTotal))
            }
        }
        nextRedo.add(cur)
        while (nextRedo.size > MAX_STACK_DEPTH) {
            nextRedo.removeAt(0)
        }
        return target to state.copy(
            undoPagesOneBased = remainingUndo.toImmutableList(),
            redoPagesOneBased = nextRedo.toImmutableList()
        )
    }

    fun redo(
        state: ReaderLocationState,
        currentPageOneBased: Int,
        totalPages: Int
    ): Pair<Int, ReaderLocationState>? {
        if (state.redoPagesOneBased.isEmpty()) return null
        val safeTotal = totalPages.coerceAtLeast(1)
        val cur = currentPageOneBased.coerceIn(1, safeTotal)
        val remainingRedo = ArrayList<Int>(state.redoPagesOneBased)
        var target = remainingRedo.removeAt(remainingRedo.lastIndex).coerceIn(1, safeTotal)
        while (target == cur && remainingRedo.isNotEmpty()) {
            target = remainingRedo.removeAt(remainingRedo.lastIndex).coerceIn(1, safeTotal)
        }
        if (target == cur) return null

        val nextUndo = ArrayList<Int>(state.undoPagesOneBased.size + 1)
        for (existing in state.undoPagesOneBased) {
            if (abs(existing - cur) > 1) {
                nextUndo.add(existing.coerceIn(1, safeTotal))
            }
        }
        nextUndo.add(cur)
        while (nextUndo.size > MAX_STACK_DEPTH) {
            nextUndo.removeAt(0)
        }
        return target to state.copy(
            undoPagesOneBased = nextUndo.toImmutableList(),
            redoPagesOneBased = remainingRedo.toImmutableList()
        )
    }

    fun togglePin(
        state: ReaderLocationState,
        pageOneBased: Int,
        totalPages: Int
    ): ReaderLocationState {
        val safePage = pageOneBased.coerceIn(1, totalPages.coerceAtLeast(1))
        val nextPin = if (state.pinnedPageOneBased == safePage) 0 else safePage
        return state.copy(pinnedPageOneBased = nextPin)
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
                    val clampedSec = secondsPerPage.coerceIn(2.5f, 45f)
                    val totalSec = (left * clampedSec).roundToInt()
                    val etaLabel = when {
                        totalSec < 60 -> "<1m"
                        totalSec < 3600 -> "~${(totalSec + 30) / 60}m"
                        else -> {
                            val hrs = totalSec / 3600
                            val mins = (totalSec % 3600) / 60
                            "~${hrs}h ${mins}m"
                        }
                    }
                    "$left left · $etaLabel"
                }
            }
            CornerPillReadoutMode.PAGE_AND_CLOCK -> {
                if (clockText.isNotBlank()) "$cur / $safeTotal · $clockText" else "$cur / $safeTotal"
            }
        }
    }

    fun currentClockText(): String {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        return String.format(Locale.US, "%02d:%02d", h, m)
    }
}
