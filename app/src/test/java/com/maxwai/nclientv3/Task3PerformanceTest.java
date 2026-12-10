package com.maxwai.nclientv3;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;

import com.maxwai.nclientv3.api.local.LocalSortComparators;
import com.maxwai.nclientv3.api.local.LocalSortType;
import com.maxwai.nclientv3.async.downloader.DownloadConcurrencyPolicy;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class Task3PerformanceTest {

    private static final class FakeLocalItem implements LocalSortComparators.SortableLocalItem {
        private final String title;
        private final long date;
        private final int pages;
        private final String artist;
        private final String group;

        FakeLocalItem(String title, long date, int pages, String artist, String group) {
            this.title = LocalSortComparators.normalizeKey(title);
            this.date = date;
            this.pages = pages;
            this.artist = LocalSortComparators.normalizeKey(artist);
            this.group = LocalSortComparators.normalizeKey(group);
        }

        @NonNull
        @Override
        public String getSortTitle() {
            return title;
        }

        @Override
        public long getSortDateMillis() {
            return date;
        }

        @Override
        public int getSortPageCount() {
            return pages;
        }

        @NonNull
        @Override
        public String getSortArtist() {
            return artist;
        }

        @NonNull
        @Override
        public String getSortGroup() {
            return group;
        }
    }

    @Test
    public void downloaderConcurrencyAndBackoffAreBounded() {
        assertEquals(1, DownloadConcurrencyPolicy.resolveWorkerCount(0));
        assertEquals(1, DownloadConcurrencyPolicy.resolveWorkerCount(1));
        assertEquals(3, DownloadConcurrencyPolicy.resolveWorkerCount(3));
        assertEquals(4, DownloadConcurrencyPolicy.resolveWorkerCount(50));

        assertEquals(250L, DownloadConcurrencyPolicy.backoffDelayMs(0));
        assertEquals(500L, DownloadConcurrencyPolicy.backoffDelayMs(1));
        assertEquals(1000L, DownloadConcurrencyPolicy.backoffDelayMs(2));
        assertEquals(2000L, DownloadConcurrencyPolicy.backoffDelayMs(3));
        assertEquals(4000L, DownloadConcurrencyPolicy.backoffDelayMs(8));

        assertTrue(DownloadConcurrencyPolicy.shouldRetry(0));
        assertTrue(DownloadConcurrencyPolicy.shouldRetry(3));
        assertFalse(DownloadConcurrencyPolicy.shouldRetry(4));
    }

    @Test
    public void precomputedLocalSortComparatorsOrderCorrectly() {
        FakeLocalItem a = new FakeLocalItem("Beta", 200L, 40, "Zeta", "");
        FakeLocalItem b = new FakeLocalItem("Alpha", 100L, 120, "", "CircleA");
        FakeLocalItem c = new FakeLocalItem("Gamma", 300L, 20, "Aoi", "CircleB");

        List<LocalSortComparators.SortableLocalItem> byTitle = Arrays.asList(a, b, c);
        byTitle.sort(LocalSortComparators.forType(LocalSortType.Type.TITLE));
        assertEquals("alpha", byTitle.get(0).getSortTitle());
        assertEquals("beta", byTitle.get(1).getSortTitle());
        assertEquals("gamma", byTitle.get(2).getSortTitle());

        List<LocalSortComparators.SortableLocalItem> byDate = Arrays.asList(a, b, c);
        byDate.sort(LocalSortComparators.forType(LocalSortType.Type.DATE));
        assertEquals(100L, byDate.get(0).getSortDateMillis());
        assertEquals(300L, byDate.get(2).getSortDateMillis());

        List<LocalSortComparators.SortableLocalItem> byPages = Arrays.asList(a, b, c);
        byPages.sort(LocalSortComparators.forType(LocalSortType.Type.PAGE_COUNT));
        assertEquals(20, byPages.get(0).getSortPageCount());
        assertEquals(120, byPages.get(2).getSortPageCount());

        List<LocalSortComparators.SortableLocalItem> byArtist = Arrays.asList(a, b, c);
        byArtist.sort(LocalSortComparators.forType(LocalSortType.Type.ARTIST));
        assertEquals("aoi", byArtist.get(0).getSortArtist());
        assertEquals("zeta", byArtist.get(1).getSortArtist());
        assertEquals("", byArtist.get(2).getSortArtist());
    }
}
