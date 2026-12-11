package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.policy.FavoriteSyncPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteSyncPlannerTest {

    @Test
    fun firstSyncWithoutBaseline_mergesAdditivelyWithoutDeletions() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(1, 2, 3),
            localIdsOldestFirst = listOf(2, 4, 5),
            baseline = setOf(1, 4),
            hasBaseline = false
        )
        assertEquals(listOf(1, 3), plan.toDownload)
        assertEquals(listOf(4, 5), plan.toUpload)
        assertTrue(plan.toDeleteLocal.isEmpty())
        assertTrue(plan.toDeleteRemote.isEmpty())
    }

    @Test
    fun threeWayMerge_handlesAllTruthTableCases() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = linkedSetOf(10, 20, 30, 50),
            localIdsOldestFirst = listOf(10, 20, 40, 60),
            baseline = setOf(20, 30, 40, 70),
            hasBaseline = true
        )
        assertEquals(listOf(50), plan.toDownload)
        assertEquals(listOf(60), plan.toUpload)
        assertEquals(listOf(40), plan.toDeleteLocal)
        assertEquals(listOf(30), plan.toDeleteRemote)
    }

    @Test
    fun uploadsPreserveOldestFirstOrder() {
        val plan = FavoriteSyncPlanner.plan(
            remoteIds = emptySet(),
            localIdsOldestFirst = listOf(99, 12, 400, 7),
            baseline = emptySet(),
            hasBaseline = true
        )
        assertEquals(listOf(99, 12, 400, 7), plan.toUpload)
    }

    @Test
    fun tally_countsOutcomesAccurately() {
        val tally = FavoriteSyncPlanner.Tally()
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.OK)
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.GONE)
        tally.recordUpload(FavoriteSyncPlanner.WriteOutcome.FAILED)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.OK)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.GONE)
        tally.recordRemoteDelete(FavoriteSyncPlanner.WriteOutcome.FAILED)

        assertEquals(1, tally.uploaded)
        assertEquals(1, tally.dropped)
        assertEquals(2, tally.removedRemote)
        assertEquals(2, tally.failed)
    }
}
