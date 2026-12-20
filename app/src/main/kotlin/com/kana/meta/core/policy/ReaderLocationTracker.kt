package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.util.Calendar
import java.util.Locale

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

data class ReaderLocationStackStep(
    val targetPageOneBased: Int,
    val undoPagesOneBased: List<Int>,
    val redoPagesOneBased: List<Int>
)

object ReaderLocationTracker {
    const val MIN_JUMP_DELTA_PAGES: Int = ReaderLocationCoreEngine.MIN_JUMP_DELTA_PAGES

    fun recordJump(
        state: ReaderLocationState,
        fromPageOneBased: Int,
        toPageOneBased: Int,
        totalPages: Int
    ): ReaderLocationState {
        val nextUndo = ReaderLocationCoreEngine.recordJump(
            undoPagesOneBased = state.undoPagesOneBased,
            fromPageOneBased = fromPageOneBased,
            toPageOneBased = toPageOneBased,
            totalPages = totalPages
        ) ?: return state
        return state.copy(
            undoPagesOneBased = nextUndo.toImmutableList(),
            redoPagesOneBased = persistentListOf()
        )
    }

    fun undo(
        state: ReaderLocationState,
        currentPageOneBased: Int,
        totalPages: Int
    ): Pair<Int, ReaderLocationState>? {
        val step = ReaderLocationCoreEngine.undo(
            undoPagesOneBased = state.undoPagesOneBased,
            redoPagesOneBased = state.redoPagesOneBased,
            currentPageOneBased = currentPageOneBased,
            totalPages = totalPages
        ) ?: return null
        return step.targetPageOneBased to state.copy(
            undoPagesOneBased = step.undoPagesOneBased.toImmutableList(),
            redoPagesOneBased = step.redoPagesOneBased.toImmutableList()
        )
    }

    fun redo(
        state: ReaderLocationState,
        currentPageOneBased: Int,
        totalPages: Int
    ): Pair<Int, ReaderLocationState>? {
        val step = ReaderLocationCoreEngine.redo(
            undoPagesOneBased = state.undoPagesOneBased,
            redoPagesOneBased = state.redoPagesOneBased,
            currentPageOneBased = currentPageOneBased,
            totalPages = totalPages
        ) ?: return null
        return step.targetPageOneBased to state.copy(
            undoPagesOneBased = step.undoPagesOneBased.toImmutableList(),
            redoPagesOneBased = step.redoPagesOneBased.toImmutableList()
        )
    }

    fun togglePin(
        state: ReaderLocationState,
        pageOneBased: Int,
        totalPages: Int
    ): ReaderLocationState {
        val nextPin = ReaderLocationCoreEngine.togglePin(
            pinnedPageOneBased = state.pinnedPageOneBased,
            pageOneBased = pageOneBased,
            totalPages = totalPages
        )
        return state.copy(pinnedPageOneBased = nextPin)
    }

    fun formatCornerPillText(
        mode: CornerPillReadoutMode,
        currentPageOneBased: Int,
        totalPages: Int,
        secondsPerPage: Float,
        clockText: String
    ): String = ReaderLocationCoreEngine.formatCornerPillText(
        mode = mode,
        currentPageOneBased = currentPageOneBased,
        totalPages = totalPages,
        secondsPerPage = secondsPerPage,
        clockText = clockText
    )

    fun currentClockText(): String {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        return String.format(Locale.US, "%02d:%02d", h, m)
    }
}
