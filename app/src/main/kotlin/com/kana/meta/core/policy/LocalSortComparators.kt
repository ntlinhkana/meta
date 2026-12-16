package com.kana.meta.core.policy

import com.kana.meta.core.model.LocalSortConfig
import com.kana.meta.core.model.SortableLocalItem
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
        b: SortableLocalItem,
        descending: Boolean = false
    ): Int {
        if (k1.isEmpty() && k2.isNotEmpty()) return 1
        if (k1.isNotEmpty() && k2.isEmpty()) return -1
        val raw = k1.compareTo(k2)
        val cmp = if (descending) -raw else raw
        return if (cmp != 0) cmp else compareByName(a, b)
    }

    fun comparatorFor(config: LocalSortConfig): Comparator<SortableLocalItem> {
        return when (config.type) {
            LocalSortConfig.Type.ARTIST -> Comparator { a, b ->
                compareNonEmptyStringKey(a.sortArtist, b.sortArtist, a, b, descending = config.descending)
            }
            LocalSortConfig.Type.GROUP -> Comparator { a, b ->
                compareNonEmptyStringKey(a.sortGroup, b.sortGroup, a, b, descending = config.descending)
            }
            LocalSortConfig.Type.DATE -> {
                val base = Comparator(::compareByDate)
                if (config.descending) base.reversed() else base
            }
            LocalSortConfig.Type.PAGE_COUNT -> {
                val base = Comparator(::compareByPageCount)
                if (config.descending) base.reversed() else base
            }
            LocalSortConfig.Type.TITLE,
            LocalSortConfig.Type.RANDOM -> {
                val base = Comparator(::compareByName)
                if (config.descending) base.reversed() else base
            }
        }
    }
}
