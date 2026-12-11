package com.maxwai.nclientv3.utility;

import com.maxwai.nclientv3.api.RelatedGalleryPager;
import com.maxwai.nclientv3.api.components.Tag;
import com.maxwai.nclientv3.api.enums.TagType;
import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class GalleryDownloadTileStateTest {

    @Test
    public void queuedStatusNeverClaimsSavedEvenIfPartialFolderExists() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            GalleryDownloaderV2.Status.NOT_STARTED,
            0,
            54,
            true,
            2,
            54
        );
        assertEquals(GalleryDownloadTileState.Phase.QUEUED, state.phase);
        assertEquals(0, state.progressPercent);
    }

    @Test
    public void downloadingStatusComputesAccuratePercentage() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            GalleryDownloaderV2.Status.DOWNLOADING,
            27,
            54,
            true,
            27,
            54
        );
        assertEquals(GalleryDownloadTileState.Phase.DOWNLOADING, state.phase);
        assertEquals(50, state.progressPercent);
        assertEquals(27, state.downloadedPages);
        assertEquals(54, state.totalPages);
    }

    @Test
    public void pausedStatusRetainsProgressPercentage() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            GalleryDownloaderV2.Status.PAUSED,
            18,
            36,
            true,
            18,
            36
        );
        assertEquals(GalleryDownloadTileState.Phase.PAUSED, state.phase);
        assertEquals(50, state.progressPercent);
    }

    @Test
    public void pendingDbRowWithoutActiveQueueShowsPausedInsteadOfSaved() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            null,
            0,
            0,
            true,
            10,
            40
        );
        assertEquals(GalleryDownloadTileState.Phase.PAUSED, state.phase);
        assertEquals(25, state.progressPercent);
    }

    @Test
    public void incompleteOnDiskFolderWithoutQueueOrDbShowsIdleNotSaved() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            null,
            0,
            0,
            false,
            5,
            40
        );
        assertEquals(GalleryDownloadTileState.Phase.IDLE, state.phase);
    }

    @Test
    public void completedOnDiskFolderWithoutPendingDownloadShowsSaved() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            null,
            0,
            0,
            false,
            40,
            40
        );
        assertEquals(GalleryDownloadTileState.Phase.SAVED, state.phase);
        assertEquals(100, state.progressPercent);
    }

    @Test
    public void localGalleryWithoutActiveDownloadShowsSaved() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            true,
            null,
            0,
            0,
            false,
            24,
            24
        );
        assertEquals(GalleryDownloadTileState.Phase.SAVED, state.phase);
        assertEquals(100, state.progressPercent);
    }

    @Test
    public void canceledStatusFallsBackToIdleWhenDiskEmpty() {
        GalleryDownloadTileState state = GalleryDownloadTileState.resolve(
            false,
            GalleryDownloaderV2.Status.CANCELED,
            10,
            40,
            false,
            0,
            40
        );
        assertEquals(GalleryDownloadTileState.Phase.IDLE, state.phase);
    }

    @Test
    public void buildTagFromFieldsParsesKnownTagTypesAndRejectsUnknown() {
        Tag artist = RelatedGalleryPager.buildTagFromFields(1, "artist", " test_artist ", 42);
        Tag parody = RelatedGalleryPager.buildTagFromFields(2, "parody", "original", 900);
        Tag tag = RelatedGalleryPager.buildTagFromFields(3, "tag", "full color", 5000);
        Tag unknown = RelatedGalleryPager.buildTagFromFields(4, "unknown_type", "ignored", 1);
        Tag blank = RelatedGalleryPager.buildTagFromFields(5, "tag", "   ", 10);

        assertNotNull(artist);
        assertEquals(TagType.ARTIST, artist.getType());
        assertEquals("test_artist", artist.getName());
        assertNotNull(parody);
        assertEquals(TagType.PARODY, parody.getType());
        assertNotNull(tag);
        assertEquals(TagType.TAG, tag.getType());
        assertEquals(5000, tag.getCount());
        assertNull(unknown);
        assertNull(blank);
    }
}
