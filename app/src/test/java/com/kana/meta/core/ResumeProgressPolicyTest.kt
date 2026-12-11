package com.kana.meta.core

import com.kana.meta.core.policy.ResumeProgressPolicy
import com.kana.meta.core.policy.ResumeUpdateDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeProgressPolicyTest {

    @Test
    fun shouldPromptBeforeOpeningPage_promptsOnlyOnDistantNonFirstPageJump() {
        assertTrue(ResumeProgressPolicy.shouldPromptBeforeOpeningPage(savedResumePage = 4, requestedPage = 53))
        assertTrue(ResumeProgressPolicy.shouldPromptBeforeOpeningPage(savedResumePage = 20, requestedPage = 10))
        assertFalse(ResumeProgressPolicy.shouldPromptBeforeOpeningPage(savedResumePage = 4, requestedPage = 9))
        assertFalse(ResumeProgressPolicy.shouldPromptBeforeOpeningPage(savedResumePage = 4, requestedPage = 1))
        assertFalse(ResumeProgressPolicy.shouldPromptBeforeOpeningPage(savedResumePage = 1, requestedPage = 53))
    }

    @Test
    fun distantJump_withoutSequentialReading_neverOverwritesSavedResume() {
        var state = ResumeProgressPolicy.initialSession(savedResumePage = 4, openedPage = 4, startInProtectedJump = false)

        val dJump = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 53)
        assertTrue(dJump is ResumeUpdateDecision.KeepExistingResume)
        assertEquals(4, (dJump as ResumeUpdateDecision.KeepExistingResume).keptResumePage)
        state = dJump.nextState

        val dOneStep = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 54)
        assertTrue(dOneStep is ResumeUpdateDecision.KeepExistingResume)
        assertEquals(4, (dOneStep as ResumeUpdateDecision.KeepExistingResume).keptResumePage)
        state = dOneStep.nextState

        assertEquals(4, ResumeProgressPolicy.resolveFinalResumeOnExit(state))
    }

    @Test
    fun distantJump_commitsAfterTwoSequentialSteps() {
        var state = ResumeProgressPolicy.initialSession(savedResumePage = 4, openedPage = 53, startInProtectedJump = true)

        val step1 = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 54)
        assertTrue(step1 is ResumeUpdateDecision.KeepExistingResume)
        state = step1.nextState

        val step2 = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 55)
        assertTrue(step2 is ResumeUpdateDecision.CommitNewResume)
        assertEquals(55, (step2 as ResumeUpdateDecision.CommitNewResume).newResumePage)
        state = step2.nextState

        assertEquals(55, ResumeProgressPolicy.resolveFinalResumeOnExit(state))
    }

    @Test
    fun pageOneCtaProtectedJump_preservesNearSavedPageOnImmediateBack_andCommitsAfterReadingFromStart() {
        var state = ResumeProgressPolicy.initialSession(savedResumePage = 4, openedPage = 1, startInProtectedJump = true)

        val initialEval = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 1)
        assertTrue(initialEval is ResumeUpdateDecision.KeepExistingResume)
        assertEquals(4, ResumeProgressPolicy.resolveFinalResumeOnExit(initialEval.nextState))

        val toPage2 = ResumeProgressPolicy.evaluateInReaderPageChange(initialEval.nextState, newPage = 2)
        assertTrue(toPage2 is ResumeUpdateDecision.KeepExistingResume)
        assertEquals(4, ResumeProgressPolicy.resolveFinalResumeOnExit(toPage2.nextState))

        val toPage3 = ResumeProgressPolicy.evaluateInReaderPageChange(toPage2.nextState, newPage = 3)
        assertTrue(toPage3 is ResumeUpdateDecision.CommitNewResume)
        assertEquals(3, (toPage3 as ResumeUpdateDecision.CommitNewResume).newResumePage)
        assertEquals(3, ResumeProgressPolicy.resolveFinalResumeOnExit(toPage3.nextState))
    }

    @Test
    fun explicitBookmark_commitsImmediatelyEvenDuringProtectedJump() {
        val state = ResumeProgressPolicy.initialSession(savedResumePage = 4, openedPage = 53, startInProtectedJump = true)
        val decision = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 53, isExplicitBookmark = true)
        assertTrue(decision is ResumeUpdateDecision.CommitNewResume)
        assertEquals(53, (decision as ResumeUpdateDecision.CommitNewResume).newResumePage)
        assertFalse(decision.nextState.protectedJumpMode)
    }

    @Test
    fun scrubbingFarWithSlider_keepsExistingResume() {
        val state = ResumeProgressPolicy.initialSession(savedResumePage = 6, openedPage = 6, startInProtectedJump = false)
        val scrub = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 48, isUserScrubbing = true)
        assertTrue(scrub is ResumeUpdateDecision.KeepExistingResume)
        assertEquals(6, ResumeProgressPolicy.resolveFinalResumeOnExit(scrub.nextState))
        assertTrue(scrub.nextState.protectedJumpMode)
    }

    @Test
    fun normalSequentialReading_autoAdvancesWithinDelta() {
        var state = ResumeProgressPolicy.initialSession(savedResumePage = 4, openedPage = 4, startInProtectedJump = false)
        val next = ResumeProgressPolicy.evaluateInReaderPageChange(state, newPage = 5)
        assertTrue(next is ResumeUpdateDecision.CommitNewResume)
        assertEquals(5, (next as ResumeUpdateDecision.CommitNewResume).newResumePage)
        state = next.nextState
        assertEquals(5, ResumeProgressPolicy.resolveFinalResumeOnExit(state))
    }
}
