package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.data.prefs.SearchHistoryItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    private val MONTH_YEAR_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

    fun isValidTimestamp(timestampMs: Long): Boolean = timestampMs >= MIN_VALID_EPOCH_MS

    fun matchesFilter(
        item: SearchHistoryItem,
        filter: SearchHistoryDateFilter,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (filter == SearchHistoryDateFilter.ALL) return true
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val validTs = isValidTimestamp(item.timestampMs)
        if (!validTs) {
            return filter == SearchHistoryDateFilter.OLDER
        }
        val itemDate = Instant.ofEpochMilli(item.timestampMs).atZone(zoneId).toLocalDate()
        return when (filter) {
            SearchHistoryDateFilter.ALL -> true
            SearchHistoryDateFilter.TODAY -> !itemDate.isBefore(today)
            SearchHistoryDateFilter.LAST_7_DAYS -> !itemDate.isBefore(today.minusDays(6))
            SearchHistoryDateFilter.LAST_30_DAYS -> !itemDate.isBefore(today.minusDays(29))
            SearchHistoryDateFilter.OLDER -> itemDate.isBefore(today.minusDays(29))
        }
    }

    fun groupByDate(
        items: List<SearchHistoryItem>,
        filter: SearchHistoryDateFilter = SearchHistoryDateFilter.ALL,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<SearchHistorySection> {
        if (items.isEmpty()) return emptyList()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val sorted = items
            .filter { matchesFilter(it, filter, nowMillis, zoneId) }
            .sortedWith(
                compareByDescending<SearchHistoryItem> { isValidTimestamp(it.timestampMs) }
                    .thenByDescending { it.timestampMs }
                    .thenBy { it.normalizedKey }
            )
        if (sorted.isEmpty()) return emptyList()

        val buckets = LinkedHashMap<String, Pair<String, ArrayList<SearchHistoryItem>>>()
        for (item in sorted) {
            val (bucketKey, bucketTitle) = resolveBucket(item.timestampMs, today, zoneId)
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
        today: LocalDate,
        zoneId: ZoneId
    ): Pair<String, String> {
        if (!isValidTimestamp(timestampMs)) {
            return "long_ago" to "A long time ago"
        }
        val itemDate = Instant.ofEpochMilli(timestampMs).atZone(zoneId).toLocalDate()
        return when {
            !itemDate.isBefore(today) -> "today" to "Today"
            itemDate == today.minusDays(1) -> "yesterday" to "Yesterday"
            !itemDate.isBefore(today.minusDays(6)) -> "this_week" to "This Week"
            itemDate.year == today.year && itemDate.month == today.month ->
                "earlier_this_month" to "Earlier This Month"
            itemDate.isBefore(today.minusYears(1)) -> "long_ago" to "A long time ago"
            else -> {
                val monthKey = "month_${itemDate.year}_${itemDate.monthValue}"
                monthKey to itemDate.format(MONTH_YEAR_FORMATTER)
            }
        }
    }
}
