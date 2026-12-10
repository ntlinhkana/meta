package com.maxwai.nclientv3.api.enums;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Pure-JVM tests for SortType URL/preference resolution.
 * Guards against the historical substring bug where "popular" shadowed
 * "popular-week", "popular-today", and "popular-month".
 */
public class SortTypeTest {

    @Test
    public void findsAllFiveVariantsFromExactAddition() {
        assertEquals(SortType.RECENT_ALL_TIME, SortType.findFromAddition(null));
        assertEquals(SortType.RECENT_ALL_TIME, SortType.findFromAddition(""));
        assertEquals(SortType.POPULAR_ALL_TIME, SortType.findFromAddition("popular"));
        assertEquals(SortType.POPULAR_WEEKLY, SortType.findFromAddition("popular-week"));
        assertEquals(SortType.POPULAR_DAILY, SortType.findFromAddition("popular-today"));
        assertEquals(SortType.POPULAR_MONTH, SortType.findFromAddition("popular-month"));
    }

    @Test
    public void findsSpecificPopularVariantsInsideFullUrl() {
        assertEquals(SortType.POPULAR_WEEKLY,
            SortType.findFromAddition("https://nhentai.net/search/?q=english&sort=popular-week"));
        assertEquals(SortType.POPULAR_DAILY,
            SortType.findFromAddition("https://nhentai.net/search/?q=english&sort=popular-today"));
        assertEquals(SortType.POPULAR_MONTH,
            SortType.findFromAddition("https://nhentai.net/search/?q=english&sort=popular-month"));
        assertEquals(SortType.POPULAR_ALL_TIME,
            SortType.findFromAddition("https://nhentai.net/search/?q=english&sort=popular"));
        assertEquals(SortType.RECENT_ALL_TIME,
            SortType.findFromAddition("https://nhentai.net/search/?q=english"));
    }

    @Test
    public void resolvesPreferenceValuesRoundTrip() {
        for (SortType type : SortType.values()) {
            assertEquals(type, SortType.fromPreferenceValue(type.getPreferenceValue()));
        }
        assertEquals(SortType.RECENT_ALL_TIME, SortType.fromPreferenceValue("unknown-value"));
    }
}
