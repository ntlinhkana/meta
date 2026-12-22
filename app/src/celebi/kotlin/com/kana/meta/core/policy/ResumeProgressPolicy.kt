package com.kana.meta.core.policy

import com.kana.meta.scalacore.reader.ReaderFacade

object ResumeProgressPolicy {
    const val MAX_AUTO_ADVANCE_DELTA: Int = 5
    const val SEQUENTIAL_CONFIRM_STEPS: Int = 3

    private fun packState(state: ResumeSessionState): Long = ReaderFacade.packResumeState(
        state.savedResumePage,
        state.lastObservedPage,
        state.protectedJumpMode,
        state.pendingJumpAnchorPage ?: 0,
        state.consecutiveStepsFromJump,
        false
    )

    private fun unpackSession(packed: Long): ResumeSessionState = ResumeSessionState(
        savedResumePage = ReaderFacade.resumePackedSavedPage(packed),
        protectedJumpMode = ReaderFacade.resumePackedIsProtectedJump(packed),
        pendingJumpAnchorPage = if (ReaderFacade.resumePackedHasPendingAnchor(packed)) {
            ReaderFacade.resumePackedPendingAnchorPage(packed)
        } else {
            null
        },
        lastObservedPage = ReaderFacade.resumePackedLastObservedPage(packed),
        consecutiveStepsFromJump = ReaderFacade.resumePackedConsecutiveSteps(packed)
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
    ): ResumeSessionState = unpackSession(
        ReaderFacade.initialResumeSessionPacked(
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
        val out = ReaderFacade.evaluateResumePageChangePacked(
            packState(state),
            newPage,
            isExplicitBookmark,
            isUserScrubbing
        )
        val next = unpackSession(out)
        val resumePage = next.savedResumePage
        return if (ReaderFacade.resumePackedIsCommit(out)) {
            ResumeUpdateDecision.CommitNewResume(resumePage, next)
        } else {
            ResumeUpdateDecision.KeepExistingResume(resumePage, next)
        }
    }

    fun resolveFinalResumeOnExit(state: ResumeSessionState): Int =
        ReaderFacade.resolveFinalResumeOnExitPacked(packState(state))
}
