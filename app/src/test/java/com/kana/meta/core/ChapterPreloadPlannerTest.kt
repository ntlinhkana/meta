package com.kana.meta.core

import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.ChapterPreloadPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChapterPreloadPlannerTest {

    @Test
    fun buildPlan_coversEntire80PageChapterFromPage1() {
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = 80,
            currentPageOneBased = 1,
            completedDiskPages = emptySet(),
            isLocal = false
        )
        assertEquals((1..10).toList(), plan.tier1HotPages)
        assertEquals((11..80).toList(), plan.tier2SweepPages)
        assertEquals(80, plan.tier1HotPages.size + plan.tier2SweepPages.size)
    }

    @Test
    fun buildPlan_midChapterJumpReprioritizesForwardThenBackward() {
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = 80,
            currentPageOneBased = 40,
            completedDiskPages = emptySet(),
            isLocal = false
        )
        assertEquals(listOf(40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 39), plan.tier1HotPages)
        val expectedTier2 = (50..80).toList() + (38 downTo 1).toList()
        assertEquals(expectedTier2, plan.tier2SweepPages)
    }

    @Test
    fun buildPlan_skipsPagesAlreadyInCompletedDiskSet() {
        val cached = setOf(50, 51, 52, 10, 11)
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = 60,
            currentPageOneBased = 40,
            completedDiskPages = cached,
            isLocal = false
        )
        assertTrue(cached.none { it in plan.tier2SweepPages })
        assertEquals(53, plan.tier2SweepPages.first())
    }

    @Test
    fun buildPlan_localGallerySkipsTier2NetworkSweepAndWarmsImmediateWindow() {
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = 50,
            currentPageOneBased = 10,
            completedDiskPages = emptySet(),
            isLocal = true
        )
        assertEquals(listOf(10, 11, 9, 12, 8, 13, 7), plan.tier1HotPages)
        assertTrue(plan.tier2SweepPages.isEmpty())
    }

    @Test
    fun dataUsageAndConcurrency_matchSpecification() {
        assertEquals(6, ChapterPreloadPlanner.resolveConcurrency(isWifi = true))
        assertEquals(3, ChapterPreloadPlanner.resolveConcurrency(isWifi = false))

        val remote = Page(index = 0, imageUrl = "https://i.nhentai.net/1.jpg", thumbUrl = "https://t.nhentai.net/1t.jpg")
        val local = Page(index = 0, imageUrl = "", localPath = "/storage/emulated/0/NClientV3/Download/a/001.jpg")

        assertEquals("https://i.nhentai.net/1.jpg", ChapterPreloadPlanner.resolveTargetUrl(remote, DataUsageType.FULL))
        assertEquals("https://t.nhentai.net/1t.jpg", ChapterPreloadPlanner.resolveTargetUrl(remote, DataUsageType.THUMBNAIL))
        assertNull(ChapterPreloadPlanner.resolveTargetUrl(remote, DataUsageType.NONE))
        assertNull(ChapterPreloadPlanner.resolveTargetUrl(local, DataUsageType.FULL))
    }
}
