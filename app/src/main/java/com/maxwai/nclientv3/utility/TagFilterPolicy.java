package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

public final class TagFilterPolicy {
    public static final int SCOPE_APPLIED = -1;
    public static final int SCOPE_ONLINE = -2;
    public static final long TYPING_DEBOUNCE_MS = 120L;

    private TagFilterPolicy() {
    }

    @NonNull
    public static String normalizeQuery(@Nullable String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        return rawQuery.trim();
    }

    public static boolean shouldReload(@Nullable QuerySignature previous, @NonNull QuerySignature next) {
        return previous == null || !previous.equals(next);
    }

    public static boolean shouldApplyResult(int requestGeneration, int currentGeneration, boolean destroyed) {
        return !destroyed && requestGeneration == currentGeneration;
    }

    public static boolean shouldUseSmoothTabScroll(int fromPosition, int toPosition) {
        return false;
    }

    public static long resolveDebounceDelayMs(boolean userTyping) {
        return userTyping ? TYPING_DEBOUNCE_MS : 0L;
    }

    public static final class QuerySignature {
        @NonNull
        private final String normalizedQuery;
        private final int scopeId;
        private final boolean sortByName;
        private final int minCount;
        private final int dataRevision;

        public QuerySignature(
            @Nullable String rawQuery,
            int scopeId,
            boolean sortByName,
            int minCount,
            int dataRevision
        ) {
            this.normalizedQuery = normalizeQuery(rawQuery);
            this.scopeId = scopeId;
            this.sortByName = sortByName;
            this.minCount = minCount;
            this.dataRevision = dataRevision;
        }

        @NonNull
        public String getNormalizedQuery() {
            return normalizedQuery;
        }

        public int getScopeId() {
            return scopeId;
        }

        public boolean isSortByName() {
            return sortByName;
        }

        public int getMinCount() {
            return minCount;
        }

        public int getDataRevision() {
            return dataRevision;
        }

        @NonNull
        public QuerySignature withDataRevision(int newRevision) {
            return new QuerySignature(normalizedQuery, scopeId, sortByName, minCount, newRevision);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof QuerySignature)) return false;
            QuerySignature that = (QuerySignature) o;
            return scopeId == that.scopeId
                && sortByName == that.sortByName
                && minCount == that.minCount
                && dataRevision == that.dataRevision
                && normalizedQuery.equals(that.normalizedQuery);
        }

        @Override
        public int hashCode() {
            return Objects.hash(normalizedQuery, scopeId, sortByName, minCount, dataRevision);
        }
    }
}
