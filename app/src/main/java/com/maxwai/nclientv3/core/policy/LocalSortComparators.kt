package com.maxwai.nclientv3.core.policy

import com.maxwai.nclientv3.core.model.LocalSortConfig
import com.maxwai.nclientv3.core.model.SortableLocalItem
import java.util.Locale

object LocalSortComparators {

    fun normalizeKey(raw: String?): String = raw?.trim()?.lowercase(Locale.US).orEmpty()

    fun compareByName(a: SortableLocalItem, b: SortableLocalItem): Int =
        a.sortTitle.compareTo(b.sortTitle)

    fun compareByPageCount(a: SortableLocalItem, b: SortableLocalItem): Int {
        val cmp = a.sortPageCount.compareTo(b.sortPageCount)
        return if (cmp != 0) cmp else compareByName(a, b)
    }

    fun compareByDate(a: SortableLocalItem, b: SortableLocalItem): Int {
        val cmp = a.sortDateMillis.compareTo(b.sortDateMillis)
        return if (cmp != 0) cmp else compareByName(a, b)
    }

    fun compareNonEmptyStringKey(
        k1: String,
        k2: String,
        a: SortableLocalItem,
        b: SortableLocalItem
    ): Int {
        if (k1.isEmpty() && k2.isNotEmpty()) return 1
        if (k1.isNotEmpty() && k2.isEmpty()) return -1
        val cmp = k1.compareTo(k2)
        return if (cmp != 0) cmp else compareByName(a, b)
    }

    fun comparatorFor(config: LocalSortConfig): Comparator<SortableLocalItem> {
        val base: Comparator<SortableLocalItem> = when (config.type) {
            LocalSortConfig.Type.DATE -> Comparator(::compareByDate)
            LocalSortConfig.Type.PAGE_COUNT -> Comparator(::compareByPageCount)
            LocalSortConfig.Type.ARTIST -> Comparator { a, b ->
                compareNonEmptyStringKey(a.sortArtist, b.sortArtist, a, b)
            }
            LocalSortConfig.Type.GROUP -> Comparator { a, b ->
                compareNonEmptyStringKey(a.sortGroup, b.sortGroup, a, b)
            }
            LocalSortConfig.Type.TITLE,
            LocalSortConfig.Type.RANDOM -> Comparator(::compareByName)
        }
        return if (config.descending) base.reversed() else base
    }
}
