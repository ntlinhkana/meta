package com.kana.meta.core

import com.kana.meta.core.policy.HistoryPruningPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPruningPolicyTest {

    @Test
    fun imported706RowsWithCap25_preservesAllRowsInsteadOfPruning682() {
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(
            configuredCap = 25,
            existingRowCount = 706,
            userExplicitlyLowered = false
        )
        assertEquals(706, effectiveCap)
        assertEquals(0, HistoryPruningPolicy.rowsToPrune(706, effectiveCap))
        assertTrue(HistoryPruningPolicy.shouldAutoRaiseStoredCap(25, 706))
    }

    @Test
    fun zeroCapMeansUnlimited_neverPrunes() {
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(
            configuredCap = 0,
            existingRowCount = 5000,
            userExplicitlyLowered = true
        )
        assertEquals(HistoryPruningPolicy.UNLIMITED, effectiveCap)
        assertEquals(0, HistoryPruningPolicy.rowsToPrune(5000, effectiveCap))
        assertFalse(HistoryPruningPolicy.shouldAutoRaiseStoredCap(0, 706))
    }

    @Test
    fun explicitUserCapReduction_prunesExactExcess() {
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(
            configuredCap = 50,
            existingRowCount = 706,
            userExplicitlyLowered = true
        )
        assertEquals(50, effectiveCap)
        assertEquals(656, HistoryPruningPolicy.rowsToPrune(706, effectiveCap))
    }

    @Test
    fun normalGrowthUnderCap_prunesZeroUntilCapExceeded() {
        val effectiveCap = HistoryPruningPolicy.computeEffectiveCap(
            configuredCap = 100,
            existingRowCount = 40,
            userExplicitlyLowered = false
        )
        assertEquals(100, effectiveCap)
        assertEquals(0, HistoryPruningPolicy.rowsToPrune(41, effectiveCap))
        assertEquals(1, HistoryPruningPolicy.rowsToPrune(101, effectiveCap))
    }

    @Test
    fun detailOpenRecording_recordsNormalOpensOnceAndExcludesRandomSessions() {
        assertTrue(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 512345,
                isRandomSession = false,
                lastRecordedGalleryId = -1
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 512345,
                isRandomSession = false,
                lastRecordedGalleryId = 512345
            )
        )
        assertTrue(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 600001,
                isRandomSession = false,
                lastRecordedGalleryId = 512345
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 512345,
                isRandomSession = true,
                lastRecordedGalleryId = -1
            )
        )
        assertFalse(
            HistoryPruningPolicy.shouldRecordDetailOpen(
                galleryId = 0,
                isRandomSession = false,
                lastRecordedGalleryId = -1
            )
        )
    }
}
