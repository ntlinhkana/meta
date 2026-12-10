package com.maxwai.nclientv3.api.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.R;

public enum SortType {
    RECENT_ALL_TIME(R.string.sort_recent, null, "recent"),
    POPULAR_ALL_TIME(R.string.sort_popular_all_time, "popular", "popular"),
    POPULAR_WEEKLY(R.string.sort_popular_week, "popular-week", "popular-week"),
    POPULAR_DAILY(R.string.sort_popular_day, "popular-today", "popular-today"),
    POPULAR_MONTH(R.string.sort_popoular_month, "popular-month", "popular-month");

    private final int nameId;
    @Nullable
    private final String urlAddition;
    @NonNull
    private final String prefValue;

    SortType(int nameId, @Nullable String urlAddition, @NonNull String prefValue) {
        this.nameId = nameId;
        this.urlAddition = urlAddition;
        this.prefValue = prefValue;
    }

    /**
     * Resolves a SortType from a URL addition or query parameter value.
     * Matches longest urlAddition first so "popular-week", "popular-today", and
     * "popular-month" are never shadowed by "popular".
     */
    @NonNull
    public static SortType findFromAddition(@Nullable String addition) {
        if (addition == null || addition.trim().isEmpty()) {
            return SortType.RECENT_ALL_TIME;
        }
        String normalized = addition.trim();
        SortType bestMatch = null;
        int bestLen = -1;
        for (SortType t : SortType.values()) {
            String url = t.getUrlAddition();
            if (url != null && normalized.contains(url) && url.length() > bestLen) {
                bestMatch = t;
                bestLen = url.length();
            }
        }
        return bestMatch != null ? bestMatch : SortType.RECENT_ALL_TIME;
    }

    @NonNull
    public static SortType fromPreferenceValue(@Nullable String prefValue) {
        if (prefValue == null || prefValue.trim().isEmpty()) {
            return SortType.RECENT_ALL_TIME;
        }
        for (SortType t : SortType.values()) {
            if (t.prefValue.equalsIgnoreCase(prefValue.trim())) {
                return t;
            }
        }
        return findFromAddition(prefValue);
    }

    public int getNameId() {
        return nameId;
    }

    @Nullable
    public String getUrlAddition() {
        return urlAddition;
    }

    @NonNull
    public String getPreferenceValue() {
        return prefValue;
    }
}
