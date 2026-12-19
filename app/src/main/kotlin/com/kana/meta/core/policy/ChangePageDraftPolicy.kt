package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt

@Immutable
data class ChangePageDraftState(
    val draftPage: Int,
    val totalPages: Int,
    val committedPage: Int? = null
)

object ChangePageDraftPolicy {

    fun initial(currentPage: Int, totalPages: Int): ChangePageDraftState {
        val safeTotal = totalPages.coerceAtLeast(1)
        return ChangePageDraftState(
            draftPage = currentPage.coerceIn(1, safeTotal),
            totalPages = safeTotal,
            committedPage = null
        )
    }

    fun selectFirst(state: ChangePageDraftState): ChangePageDraftState {
        return state.copy(draftPage = 1, committedPage = null)
    }

    fun selectLast(state: ChangePageDraftState): ChangePageDraftState {
        return state.copy(draftPage = state.totalPages.coerceAtLeast(1), committedPage = null)
    }

    fun stepMinus(state: ChangePageDraftState): ChangePageDraftState {
        val next = (state.draftPage - 1).coerceIn(1, state.totalPages.coerceAtLeast(1))
        return state.copy(draftPage = next, committedPage = null)
    }

    fun stepPlus(state: ChangePageDraftState): ChangePageDraftState {
        val next = (state.draftPage + 1).coerceIn(1, state.totalPages.coerceAtLeast(1))
        return state.copy(draftPage = next, committedPage = null)
    }

    fun fromTextInput(state: ChangePageDraftState, rawInput: String): ChangePageDraftState {
        val parsed = rawInput.trim().toIntOrNull() ?: return state.copy(committedPage = null)
        return state.copy(
            draftPage = parsed.coerceIn(1, state.totalPages.coerceAtLeast(1)),
            committedPage = null
        )
    }

    fun fromSlider(state: ChangePageDraftState, sliderValue: Float): ChangePageDraftState {
        return state.copy(
            draftPage = sliderValue.roundToInt().coerceIn(1, state.totalPages.coerceAtLeast(1)),
            committedPage = null
        )
    }

    fun commit(state: ChangePageDraftState): ChangePageDraftState {
        val target = state.draftPage.coerceIn(1, state.totalPages.coerceAtLeast(1))
        return state.copy(draftPage = target, committedPage = target)
    }

    fun parseValidDraftPage(rawInput: String, totalPages: Int): Int? {
        val safeTotal = totalPages.coerceAtLeast(1)
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toIntOrNull() ?: return null
        return parsed.takeIf { it in 1..safeTotal }
    }

    fun isOutOfRangeInput(rawInput: String, totalPages: Int): Boolean {
        val safeTotal = totalPages.coerceAtLeast(1)
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toIntOrNull() ?: return true
        return parsed !in 1..safeTotal
    }

    fun canSubmitDraft(rawInput: String, currentPage: Int, totalPages: Int): Boolean {
        val safeTotal = totalPages.coerceAtLeast(1)
        if (safeTotal <= 1) return false
        val safeCurrent = currentPage.coerceIn(1, safeTotal)
        val valid = parseValidDraftPage(rawInput, safeTotal) ?: return false
        return valid != safeCurrent
    }
}
