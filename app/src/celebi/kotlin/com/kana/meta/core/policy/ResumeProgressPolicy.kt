package com.kana.meta.core.policy

import com.kana.meta.scalacore.reader.ReaderFacade
import com.kana.meta.scalacore.reader.ResumeStateDto

object ResumeProgressPolicy {
    const val MAX_AUTO_ADVANCE_DELTA: Int = 5
    const val SEQUENTIAL_CONFIRM_STEPS: Int = 3

    private fun toSessionState(dto: ResumeStateDto): ResumeSessionState = ResumeSessionState(
        savedResumePage = dto.savedResumePage,
        protectedJumpMode = dto.protectedJumpMode,
        pendingJumpAnchorPage = if (dto.hasPendingJumpAnchor) dto.pendingJumpAnchorPage else null,
        lastObservedPage = dto.lastObservedPage,
        consecutiveStepsFromJump = dto.consecutiveStepsFromJump
    )

    fun shouldPromptBeforeOpeningPage(
        savedResumePage: Int,
        requestedPage: Int
    ): Boolean = ReaderFacade.shouldPromptBeforeOpeningPage(savedResumePage, requestedPage)

    fun initialSession(
        savedResumePage: Int,
        openedPage: Int,
        startInProtectedJump: Boolean,
        totalPages: Int = 0
    ): ResumeSessionState = toSessionState(
        ReaderFacade.initialResumeSession(
            savedResumePage,
            openedPage,
            startInProtectedJump,
            totalPages
        )
    )

    fun evaluateInReaderPageChange(
        state: ResumeSessionState,
        newPage: Int,
        isExplicitBookmark: Boolean = false,
        isUserScrubbing: Boolean = false
    ): ResumeUpdateDecision {
        val dto = ReaderFacade.evaluateResumePageChange(
            state.savedResumePage,
            state.protectedJumpMode,
            state.pendingJumpAnchorPage != null,
            state.pendingJumpAnchorPage ?: -1,
            state.lastObservedPage,
            state.consecutiveStepsFromJump,
            newPage,
            isExplicitBookmark,
            isUserScrubbing
        )
        val next = toSessionState(dto)
        return if (dto.commitNewResume) {
            ResumeUpdateDecision.CommitNewResume(dto.resumePage, next)
        } else {
            ResumeUpdateDecision.KeepExistingResume(dto.resumePage, next)
        }
    }

    fun resolveFinalResumeOnExit(state: ResumeSessionState): Int =
        ReaderFacade.resolveFinalResumeOnExit(state.savedResumePage)
}
