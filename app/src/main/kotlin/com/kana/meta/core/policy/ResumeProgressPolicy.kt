package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import kotlin.math.abs

@Immutable
data class ResumeSessionState(
    val savedResumePage: Int,
    val protectedJumpMode: Boolean = false,
    val pendingJumpAnchorPage: Int? = null,
    val lastObservedPage: Int = savedResumePage.coerceAtLeast(1),
    val consecutiveStepsFromJump: Int = 0
)

sealed interface ResumeUpdateDecision {
    val nextState: ResumeSessionState

    data class CommitNewResume(
        val newResumePage: Int,
        override val nextState: ResumeSessionState
    ) : ResumeUpdateDecision

    data class KeepExistingResume(
        val keptResumePage: Int,
        override val nextState: ResumeSessionState
    ) : ResumeUpdateDecision
}

object ResumeProgressPolicy {
    const val MAX_AUTO_ADVANCE_DELTA: Int = 5
    const val SEQUENTIAL_CONFIRM_STEPS: Int = 3

    fun shouldPromptBeforeOpeningPage(
        savedResumePage: Int,
        requestedPage: Int
    ): Boolean {
        return savedResumePage > 1 &&
            requestedPage > 1 &&
            abs(requestedPage - savedResumePage) > MAX_AUTO_ADVANCE_DELTA
    }

    fun initialSession(
        savedResumePage: Int,
        openedPage: Int,
        startInProtectedJump: Boolean,
        totalPages: Int = 0
    ): ResumeSessionState {
        val safeSaved = savedResumePage.coerceAtLeast(1)
        val safeOpened = openedPage.coerceAtLeast(1)
        val isExplicitReadAgainFromStart = !startInProtectedJump &&
            safeOpened == 1 &&
            totalPages > 1 &&
            safeSaved >= totalPages
        if (isExplicitReadAgainFromStart) {
            return ResumeSessionState(
                savedResumePage = 1,
                protectedJumpMode = false,
                pendingJumpAnchorPage = null,
                lastObservedPage = 1,
                consecutiveStepsFromJump = 0
            )
        }
        val protect = safeSaved > 1 && safeOpened != safeSaved && (
            startInProtectedJump ||
                safeOpened < safeSaved ||
                abs(safeOpened - safeSaved) > MAX_AUTO_ADVANCE_DELTA
        )
        return ResumeSessionState(
            savedResumePage = safeSaved,
            protectedJumpMode = protect,
            pendingJumpAnchorPage = if (protect) safeOpened else null,
            lastObservedPage = safeOpened,
            consecutiveStepsFromJump = 0
        )
    }

    fun evaluateInReaderPageChange(
        state: ResumeSessionState,
        newPage: Int,
        isExplicitBookmark: Boolean = false,
        isUserScrubbing: Boolean = false
    ): ResumeUpdateDecision {
        val clampedNew = newPage.coerceAtLeast(1)
        if (isExplicitBookmark) {
            val committed = ResumeSessionState(
                savedResumePage = clampedNew,
                protectedJumpMode = false,
                pendingJumpAnchorPage = null,
                lastObservedPage = clampedNew,
                consecutiveStepsFromJump = 0
            )
            return ResumeUpdateDecision.CommitNewResume(clampedNew, committed)
        }
        if (isUserScrubbing) {
            val scrubbingState = if (state.savedResumePage > 1 && abs(clampedNew - state.savedResumePage) > MAX_AUTO_ADVANCE_DELTA) {
                state.copy(
                    protectedJumpMode = true,
                    pendingJumpAnchorPage = clampedNew,
                    lastObservedPage = clampedNew,
                    consecutiveStepsFromJump = 0
                )
            } else {
                state.copy(lastObservedPage = clampedNew)
            }
            return ResumeUpdateDecision.KeepExistingResume(state.savedResumePage, scrubbingState)
        }
        if (clampedNew == state.lastObservedPage && state.protectedJumpMode) {
            return ResumeUpdateDecision.KeepExistingResume(state.savedResumePage, state)
        }
        if (state.savedResumePage <= 1 && !state.protectedJumpMode) {
            val committed = ResumeSessionState(
                savedResumePage = clampedNew,
                protectedJumpMode = false,
                pendingJumpAnchorPage = null,
                lastObservedPage = clampedNew,
                consecutiveStepsFromJump = 0
            )
            return ResumeUpdateDecision.CommitNewResume(clampedNew, committed)
        }
        if (state.protectedJumpMode) {
            val step = clampedNew - state.lastObservedPage
            if (step in 1..2) {
                val nextSteps = state.consecutiveStepsFromJump + 1
                if (nextSteps >= SEQUENTIAL_CONFIRM_STEPS) {
                    val committed = ResumeSessionState(
                        savedResumePage = clampedNew,
                        protectedJumpMode = false,
                        pendingJumpAnchorPage = null,
                        lastObservedPage = clampedNew,
                        consecutiveStepsFromJump = 0
                    )
                    return ResumeUpdateDecision.CommitNewResume(clampedNew, committed)
                }
                val progressed = state.copy(
                    lastObservedPage = clampedNew,
                    consecutiveStepsFromJump = nextSteps
                )
                return ResumeUpdateDecision.KeepExistingResume(state.savedResumePage, progressed)
            }
            val reanchored = state.copy(
                pendingJumpAnchorPage = clampedNew,
                lastObservedPage = clampedNew,
                consecutiveStepsFromJump = 0
            )
            return ResumeUpdateDecision.KeepExistingResume(state.savedResumePage, reanchored)
        }

        val delta = abs(clampedNew - state.savedResumePage)
        if (delta <= MAX_AUTO_ADVANCE_DELTA) {
            val committed = ResumeSessionState(
                savedResumePage = clampedNew,
                protectedJumpMode = false,
                pendingJumpAnchorPage = null,
                lastObservedPage = clampedNew,
                consecutiveStepsFromJump = 0
            )
            return ResumeUpdateDecision.CommitNewResume(clampedNew, committed)
        }

        val enteredProtected = state.copy(
            protectedJumpMode = true,
            pendingJumpAnchorPage = clampedNew,
            lastObservedPage = clampedNew,
            consecutiveStepsFromJump = 0
        )
        return ResumeUpdateDecision.KeepExistingResume(state.savedResumePage, enteredProtected)
    }

    fun resolveFinalResumeOnExit(state: ResumeSessionState): Int {
        return state.savedResumePage.coerceAtLeast(1)
    }
}
