package com.maxwai.nclientv3.api.local;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Comparator;
import java.util.Locale;

/**
 * O(1)-key-comparison comparators for LocalAdapter using precomputed normalized sort keys.
 */
public final class LocalSortComparators {

    public interface SortableLocalItem {
        @NonNull
        String getSortTitle();

        long getSortDateMillis();

        int getSortPageCount();

        @NonNull
        String getSortArtist();

        @NonNull
        String getSortGroup();
    }

    private LocalSortComparators() {
    }

    @NonNull
    public static String normalizeKey(@Nullable String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.US);
    }

    public static int compareByName(@NonNull SortableLocalItem a, @NonNull SortableLocalItem b) {
        return a.getSortTitle().compareTo(b.getSortTitle());
    }

    public static int compareByPageCount(@NonNull SortableLocalItem a, @NonNull SortableLocalItem b) {
        int cmp = Integer.compare(a.getSortPageCount(), b.getSortPageCount());
        return cmp != 0 ? cmp : compareByName(a, b);
    }

    public static int compareByDate(@NonNull SortableLocalItem a, @NonNull SortableLocalItem b) {
        int cmp = Long.compare(a.getSortDateMillis(), b.getSortDateMillis());
        return cmp != 0 ? cmp : compareByName(a, b);
    }

    public static int compareNonEmptyStringKey(@NonNull String k1, @NonNull String k2,
                                               @NonNull SortableLocalItem a, @NonNull SortableLocalItem b) {
        if (k1.isEmpty() && !k2.isEmpty()) return 1;
        if (!k1.isEmpty() && k2.isEmpty()) return -1;
        int cmp = k1.compareTo(k2);
        return cmp != 0 ? cmp : compareByName(a, b);
    }

    @NonNull
    public static Comparator<SortableLocalItem> forType(@NonNull LocalSortType.Type type) {
        switch (type) {
            case DATE:
                return LocalSortComparators::compareByDate;
            case PAGE_COUNT:
                return LocalSortComparators::compareByPageCount;
            case ARTIST:
                return (a, b) -> compareNonEmptyStringKey(a.getSortArtist(), b.getSortArtist(), a, b);
            case GROUP:
                return (a, b) -> compareNonEmptyStringKey(a.getSortGroup(), b.getSortGroup(), a, b);
            case TITLE:
            default:
                return LocalSortComparators::compareByName;
        }
    }
}
