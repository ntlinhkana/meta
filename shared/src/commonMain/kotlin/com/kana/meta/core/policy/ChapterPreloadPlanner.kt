package com.kana.meta.core.policy

import com.kana.meta.core.model.DataUsageType
import com.kana.meta.core.model.Page

data class ChapterPreloadPlan(
    val tier1HotPages: List<Int>,
    val tier2SweepPages: List<Int>
)

object ChapterPreloadPlanner {
    const val TIER1_AHEAD: Int = 9
    const val TIER1_BEHIND: Int = 1
    const val LOCAL_WARM_RADIUS: Int = 3
    const val WIFI_CONCURRENCY: Int = 6
    const val CELLULAR_CONCURRENCY: Int = 3

    fun buildPlan(
        totalPages: Int,
        currentPageOneBased: Int,
        completedDiskPages: Set<Int> = emptySet(),
        isLocal: Boolean = false,
        tier1Ahead: Int = TIER1_AHEAD
    ): ChapterPreloadPlan {
        if (totalPages <= 0) {
            return ChapterPreloadPlan(emptyList(), emptyList())
        }
        val safeAhead = tier1Ahead.coerceAtLeast(1)
        val current = currentPageOneBased.coerceIn(1, totalPages)
        if (isLocal) {
            val localRadius = minOf(LOCAL_WARM_RADIUS, safeAhead)
            val hot = LinkedHashSet<Int>(localRadius * 2 + 1)
            hot.add(current)
            for (delta in 1..localRadius) {
                if (current + delta <= totalPages) hot.add(current + delta)
                if (current - delta >= 1) hot.add(current - delta)
            }
            return ChapterPreloadPlan(tier1HotPages = hot.toList(), tier2SweepPages = emptyList())
        }

        val tier1 = LinkedHashSet<Int>(safeAhead + TIER1_BEHIND + 1)
        tier1.add(current)
        for (p in (current + 1)..minOf(totalPages, current + safeAhead)) {
            tier1.add(p)
        }
        for (p in (current - 1) downTo maxOf(1, current - TIER1_BEHIND)) {
            tier1.add(p)
        }

        val tier2 = ArrayList<Int>(totalPages)
        for (p in (current + safeAhead + 1)..totalPages) {
            if (p !in tier1 && p !in completedDiskPages) {
                tier2.add(p)
            }
        }
        for (p in (current - TIER1_BEHIND - 1) downTo 1) {
            if (p !in tier1 && p !in completedDiskPages) {
                tier2.add(p)
            }
        }
        return ChapterPreloadPlan(
            tier1HotPages = tier1.toList(),
            tier2SweepPages = tier2
        )
    }

    fun resolveConcurrency(isWifi: Boolean): Int {
        return if (isWifi) WIFI_CONCURRENCY else CELLULAR_CONCURRENCY
    }

    fun resolveTargetUrl(page: Page, usage: DataUsageType): String? {
        if (!page.localPath.isNullOrBlank()) return null
        return when (usage) {
            DataUsageType.NONE -> null
            DataUsageType.THUMBNAIL -> page.thumbUrl?.takeIf { it.isNotBlank() } ?: page.imageUrl.takeIf { it.isNotBlank() }
            DataUsageType.FULL -> page.imageUrl.takeIf { it.isNotBlank() }
        }
    }
}
