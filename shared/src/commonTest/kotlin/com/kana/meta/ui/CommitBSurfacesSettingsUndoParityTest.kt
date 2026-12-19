package com.kana.meta.ui

import androidx.compose.ui.geometry.Rect
import com.kana.meta.ui.components.AnnotationSheetSection
import com.kana.meta.ui.components.FlyingArcTargetKind
import com.kana.meta.ui.components.LucianActiveFilterChip
import com.kana.meta.ui.components.LucianFilterLooseningSuggestion
import com.kana.meta.ui.components.LucianFlyingArcController
import com.kana.meta.ui.components.LucianUndoController
import com.kana.meta.ui.components.UndoPauseReason
import com.kana.meta.ui.components.applyRulerRubberBand
import com.kana.meta.ui.components.computeRulerEdgeAlpha
import com.kana.meta.ui.components.formatSignedAxisValue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CommitBSurfacesSettingsUndoParityTest {

    @Test
    fun undoControllerStagesPausesTicksAndUndoesWithoutCommit() = runTest {
        val controller = LucianUndoController(commitScope = this, durationMs = 5000L)
        var committed = 0
        var undone = 0

        controller.stageDelete(
            scopeKey = "downloaded",
            itemKeys = setOf("dl:/a"),
            description = "Deleted A",
            exitDelayMs = 0L,
            onUndo = { undone++ },
            onCommit = { committed++ }
        )

        assertNotNull(controller.activeAction)
        assertTrue("dl:/a" in controller.hiddenKeys)
        assertEquals(5, controller.displaySeconds)

        controller.setPaused(UndoPauseReason.PRESSED, true)
        assertTrue(controller.isPaused)
        assertFalse(controller.tickDelta(100L))
        assertEquals(5000L, controller.remainingMs)

        controller.setPaused(UndoPauseReason.PRESSED, false)
        assertFalse(controller.isPaused)
        assertFalse(controller.tickDelta(100L))
        assertEquals(4900L, controller.remainingMs)

        assertTrue(controller.undo())
        assertEquals(1, undone)
        assertEquals(0, committed)
        assertNull(controller.activeAction)
        assertTrue(controller.hiddenKeys.isEmpty())
        assertTrue("dl:/a" in controller.restoredBounceKeys)

        advanceUntilIdle()
        assertEquals(0, committed)
        assertTrue(controller.restoredBounceKeys.isEmpty())
    }

    @Test
    fun undoControllerAutoCommitsAndFlushesPreviousWhenStagingSecond() = runTest {
        val controller = LucianUndoController(commitScope = this, durationMs = 200L)
        val commits = mutableListOf<String>()

        controller.stageDelete(
            scopeKey = "history_READING",
            itemKeys = setOf("hist:READING:1"),
            description = "Removed 1",
            exitDelayMs = 0L,
            onCommit = { commits.add("1") }
        )
        controller.stageDelete(
            scopeKey = "history_READING",
            itemKeys = setOf("hist:READING:2"),
            description = "Removed 2",
            exitDelayMs = 0L,
            onCommit = { commits.add("2") }
        )
        advanceUntilIdle()
        assertEquals(listOf("1"), commits)

        assertFalse(controller.tickDelta(100L))
        assertTrue(controller.tickDelta(100L))
        advanceUntilIdle()
        assertEquals(listOf("1", "2"), commits)
        assertNull(controller.activeAction)
    }

    @Test
    fun flyingArcControllerCapsConcurrentArcsAndTracksHitCounts() {
        val controller = LucianFlyingArcController()
        val rect = Rect(10f, 20f, 110f, 160f)
        repeat(LucianFlyingArcController.MAX_CONCURRENT_ARCS + 3) { idx ->
            controller.launchArc(
                sourceRectInRoot = rect,
                coverModel = "https://example.com/$idx.jpg",
                isMasked = false,
                targetKind = FlyingArcTargetKind.DELETE_TRASH
            )
        }
        assertEquals(LucianFlyingArcController.MAX_CONCURRENT_ARCS, controller.activeArcs.size)
        assertEquals(3, controller.hitNonceFor(FlyingArcTargetKind.DELETE_TRASH))
        assertEquals(3, controller.sessionHitCountFor(FlyingArcTargetKind.DELETE_TRASH))

        val firstArc = controller.activeArcs.first()
        controller.completeArc(firstArc)
        assertEquals(LucianFlyingArcController.MAX_CONCURRENT_ARCS - 1, controller.activeArcs.size)
        assertEquals(4, controller.hitNonceFor(FlyingArcTargetKind.DELETE_TRASH))
        assertEquals(4, controller.sessionHitCountFor(FlyingArcTargetKind.DELETE_TRASH))

        controller.resetSessionCount(FlyingArcTargetKind.DELETE_TRASH)
        assertEquals(0, controller.sessionHitCountFor(FlyingArcTargetKind.DELETE_TRASH))
    }

    @Test
    fun rulerSliderPureMathPreservesEdgeFadeRubberBandAndFormatting() {
        assertEquals(0f, computeRulerEdgeAlpha(0f), 0.001f)
        assertEquals(1f, computeRulerEdgeAlpha(0.5f), 0.001f)
        assertEquals(0f, computeRulerEdgeAlpha(1f), 0.001f)
        assertTrue(computeRulerEdgeAlpha(0.12f) in 0.01f..0.99f)
        assertTrue(computeRulerEdgeAlpha(0.88f) in 0.01f..0.99f)

        assertEquals(50f, applyRulerRubberBand(50f, 0f, 100f), 0.001f)
        assertTrue(applyRulerRubberBand(-40f, 0f, 100f) in -40f..0f)
        assertTrue(applyRulerRubberBand(140f, 0f, 100f) in 100f..140f)

        assertEquals("+12%", formatSignedAxisValue(12, "%"))
        assertEquals("0%", formatSignedAxisValue(0, "%"))
        assertTrue(formatSignedAxisValue(-8, "%").endsWith("8%"))
        assertFalse(formatSignedAxisValue(-8, "%").startsWith("+"))
    }

    @Test
    fun recoveryModelsAndAnnotationSheetSectionsAreWired() {
        var removed = false
        var applied = false
        val chip = LucianActiveFilterChip(key = "k1", label = "Tag", onRemove = { removed = true })
        val suggestion = LucianFilterLooseningSuggestion(
            key = "s1",
            filterLabel = "\"abc\"",
            predictedCount = 5,
            onApply = { applied = true }
        )
        chip.onRemove()
        suggestion.onApply()
        assertTrue(removed)
        assertTrue(applied)
        assertEquals(listOf(AnnotationSheetSection.BOOKMARKS, AnnotationSheetSection.NOTE), AnnotationSheetSection.entries)
    }
}
