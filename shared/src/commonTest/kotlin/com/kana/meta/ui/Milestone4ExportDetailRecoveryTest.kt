package com.kana.meta.ui

import com.kana.meta.ui.components.ExportJobPhase
import com.kana.meta.ui.components.ExportJobState
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.LucianLoadingDoneDefaults
import com.kana.meta.ui.components.LucianLoadingDoneState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class Milestone4ExportDetailRecoveryTest {

    @Test
    fun loadingDoneButtonDefaultsRespectReduceMotion() {
        assertEquals(1000L, LucianLoadingDoneDefaults.successHoldMs(reduceMotion = false))
        assertEquals(600L, LucianLoadingDoneDefaults.successHoldMs(reduceMotion = true))
        assertNotEquals(LucianLoadingDoneState.IDLE, LucianLoadingDoneState.SUCCESS)
    }

    @Test
    fun exportJobStateTracksLifecycleCleanly() {
        val idle = ExportJobState()
        assertEquals(ExportJobPhase.IDLE, idle.phase)

        val running = ExportJobState(
            phase = ExportJobPhase.EXPORTING,
            title = "Sample Gallery",
            formatLabel = "CBZ",
            progress = 0.5f,
            currentItem = 10,
            totalItems = 20
        )
        assertEquals(ExportJobPhase.EXPORTING, running.phase)
        assertEquals(0.5f, running.progress)

        val done = running.copy(phase = ExportJobPhase.DONE, progress = 1f, outputBytes = 4096L)
        assertEquals(ExportJobPhase.DONE, done.phase)
        assertEquals(4096L, done.outputBytes)
    }

    @Test
    fun emptySearchRecoveryCallbacksFireCleanly() {
        var removed = ""
        var applied = false
        val chip = LucianActiveFilterChip(key = "lang", label = "English") { removed = "lang" }
        val suggestion = LucianFilterLooseningSuggestion(key = "min_pages", filterLabel = "Min pages", predictedCount = 14) {
            applied = true
        }
        chip.onRemove()
        suggestion.onApply()
        assertEquals("lang", removed)
        assertTrue(applied)
    }
}
