package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.platform.PlatformCalendar
import com.kana.meta.platform.PlatformLocalDate
import com.kana.meta.platform.PlatformTime
import com.kana.meta.data.prefs.SearchHistoryItem

@Immutable
enum class SearchHistoryDateFilter(val label: String) {
    ALL("All"),
    TODAY("Today"),
    LAST_7_DAYS("7 Days"),
    LAST_30_DAYS("30 Days"),
    OLDER("Older")
}

@Immutable
data class SearchHistorySection(
    val key: String,
    val title: String,
    val items: List<SearchHistoryItem>
)

object SearchHistoryGroupingPolicy {
    private const val MIN_VALID_EPOCH_MS: Long = 946_684_800_000L
    private val FULL_MONTH_NAMES = arrayOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    fun isValidTimestamp(timestampMs: Long): Boolean = timestampMs >= MIN_VALID_EPOCH_MS

    fun matchesFilter(
        item: SearchHistoryItem,
        filter: SearchHistoryDateFilter,
        nowMillis: Long = PlatformTime.currentTimeMillis(),
        dateProvider: (Long) -> PlatformLocalDate = PlatformCalendar::localDateForEpochMillis
    ): Boolean {
        if (filter == SearchHistoryDateFilter.ALL) return true
        val today = dateProvider(nowMillis)
        val validTs = isValidTimestamp(item.timestampMs)
        if (!validTs) {
            return filter == SearchHistoryDateFilter.OLDER
        }
        val itemDate = dateProvider(item.timestampMs)
        return when (filter) {
            SearchHistoryDateFilter.ALL -> true
            SearchHistoryDateFilter.TODAY -> itemDate >= today
            SearchHistoryDateFilter.LAST_7_DAYS -> itemDate >= today.minusDays(6)
            SearchHistoryDateFilter.LAST_30_DAYS -> itemDate >= today.minusDays(29)
            SearchHistoryDateFilter.OLDER -> itemDate < today.minusDays(29)
        }
    }

    fun groupByDate(
        items: List<SearchHistoryItem>,
        filter: SearchHistoryDateFilter = SearchHistoryDateFilter.ALL,
        nowMillis: Long = PlatformTime.currentTimeMillis(),
        dateProvider: (Long) -> PlatformLocalDate = PlatformCalendar::localDateForEpochMillis
    ): List<SearchHistorySection> {
        if (items.isEmpty()) return emptyList()
        val today = dateProvider(nowMillis)
        val sorted = items
            .filter { matchesFilter(it, filter, nowMillis, dateProvider) }
            .sortedWith(
                compareByDescending<SearchHistoryItem> { isValidTimestamp(it.timestampMs) }
                    .thenByDescending { it.timestampMs }
                    .thenBy { it.normalizedKey }
            )
        if (sorted.isEmpty()) return emptyList()

        val buckets = LinkedHashMap<String, Pair<String, ArrayList<SearchHistoryItem>>>()
        for (item in sorted) {
            val (bucketKey, bucketTitle) = resolveBucket(item.timestampMs, today, dateProvider)
            val holder = buckets.getOrPut(bucketKey) { bucketTitle to ArrayList() }
            holder.second.add(item)
        }
        return buckets.map { (key, pair) ->
            SearchHistorySection(
                key = key,
                title = pair.first,
                items = pair.second
            )
        }
    }

    private fun resolveBucket(
        timestampMs: Long,
        today: PlatformLocalDate,
        dateProvider: (Long) -> PlatformLocalDate
    ): Pair<String, String> {
        if (!isValidTimestamp(timestampMs)) {
            return "long_ago" to "A long time ago"
        }
        val itemDate = dateProvider(timestampMs)
        return when {
            itemDate >= today -> "today" to "Today"
            itemDate == today.minusDays(1) -> "yesterday" to "Yesterday"
            itemDate >= today.minusDays(6) -> "this_week" to "This Week"
            itemDate.year == today.year && itemDate.month == today.month ->
                "earlier_this_month" to "Earlier This Month"
            itemDate < today.minusYears(1) -> "long_ago" to "A long time ago"
            else -> {
                val monthKey = "month_${itemDate.year}_${itemDate.month}"
                val monthName = FULL_MONTH_NAMES[(itemDate.month - 1).coerceIn(0, 11)]
                monthKey to "$monthName ${itemDate.year}"
            }
        }
    }
}
