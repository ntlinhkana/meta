package com.kana.meta.core

import com.kana.meta.core.policy.ChangePageDraftPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChangePageDraftPolicyTest {

    @Test
    fun firstLastAndSteppers_updateDraftOnlyWithoutAutoCommitting() {
        var state = ChangePageDraftPolicy.initial(currentPage = 1, totalPages = 20)
        assertEquals(1, state.draftPage)
        assertNull(state.committedPage)

        state = ChangePageDraftPolicy.selectLast(state)
        assertEquals(20, state.draftPage)
        assertNull(state.committedPage)

        state = ChangePageDraftPolicy.stepMinus(state)
        assertEquals(19, state.draftPage)
        assertNull(state.committedPage)

        state = ChangePageDraftPolicy.commit(state)
        assertEquals(19, state.committedPage)
    }

    @Test
    fun steppersAndInputs_clampCleanlyWithinBounds() {
        var state = ChangePageDraftPolicy.initial(currentPage = 1, totalPages = 2500)
        state = ChangePageDraftPolicy.stepMinus(state)
        assertEquals(1, state.draftPage)

        state = ChangePageDraftPolicy.fromTextInput(state, "9999")
        assertEquals(2500, state.draftPage)
        assertNull(state.committedPage)

        state = ChangePageDraftPolicy.stepPlus(state)
        assertEquals(2500, state.draftPage)

        state = ChangePageDraftPolicy.selectFirst(state)
        assertEquals(1, state.draftPage)
        assertNull(state.committedPage)

        state = ChangePageDraftPolicy.fromSlider(state, 120.4f)
        assertEquals(120, state.draftPage)
        assertNull(state.committedPage)
    }
}
