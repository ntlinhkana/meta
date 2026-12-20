package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable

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
