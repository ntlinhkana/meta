package com.maxwai.nclientv3.utility;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.maxwai.nclientv3.async.downloader.GalleryDownloaderV2;

import java.util.Objects;

/**
 * Immutable UI state for the Gallery Detail Download tile.
 * Resolves live DownloadQueue progress, persisted Downloads table entries,
 * and on-disk GalleryFolder completion without falsely reporting incomplete
 * downloads as Saved.
 */
public final class GalleryDownloadTileState {

    public enum Phase {
        IDLE,
        QUEUED,
        DOWNLOADING,
        PAUSED,
        SAVED
    }

    @NonNull
    public final Phase phase;
    public final int progressPercent;
    public final int downloadedPages;
    public final int totalPages;

    public GalleryDownloadTileState(
        @NonNull Phase phase,
        int progressPercent,
        int downloadedPages,
        int totalPages
    ) {
        this.phase = phase;
        this.progressPercent = Math.max(0, Math.min(100, progressPercent));
        this.downloadedPages = Math.max(0, downloadedPages);
        this.totalPages = Math.max(0, totalPages);
    }

    @NonNull
    public static GalleryDownloadTileState idle() {
        return new GalleryDownloadTileState(Phase.IDLE, 0, 0, 0);
    }

    @NonNull
    public static GalleryDownloadTileState queued() {
        return new GalleryDownloadTileState(Phase.QUEUED, 0, 0, 0);
    }

    @NonNull
    public static GalleryDownloadTileState saved(int pages) {
        int count = Math.max(0, pages);
        return new GalleryDownloadTileState(Phase.SAVED, 100, count, count);
    }

    @NonNull
    public static GalleryDownloadTileState resolve(
        boolean isLocalGallery,
        @Nullable GalleryDownloaderV2.Status activeQueueStatus,
        int activeDownloadedPages,
        int activeTotalPages,
        boolean hasPendingDbDownload,
        int onDiskPageCount,
        int expectedPageCount
    ) {
        if (activeQueueStatus != null && activeQueueStatus != GalleryDownloaderV2.Status.CANCELED) {
            int safeTotal = Math.max(0, activeTotalPages);
            int safeDone = Math.max(0, Math.min(activeDownloadedPages, safeTotal > 0 ? safeTotal : activeDownloadedPages));
            int pct = computePercent(safeDone, safeTotal);
            switch (activeQueueStatus) {
                case DOWNLOADING:
                    return new GalleryDownloadTileState(Phase.DOWNLOADING, pct, safeDone, safeTotal);
                case PAUSED:
                    return new GalleryDownloadTileState(Phase.PAUSED, pct, safeDone, safeTotal);
                case NOT_STARTED:
                    return new GalleryDownloadTileState(Phase.QUEUED, 0, safeDone, safeTotal);
                case FINISHED:
                    return saved(Math.max(safeTotal, Math.max(onDiskPageCount, expectedPageCount)));
                default:
                    break;
            }
        }

        if (hasPendingDbDownload) {
            int pct = computePercent(onDiskPageCount, expectedPageCount);
            return new GalleryDownloadTileState(Phase.PAUSED, pct, Math.max(0, onDiskPageCount), Math.max(0, expectedPageCount));
        }

        if (isLocalGallery) {
            return saved(Math.max(onDiskPageCount, expectedPageCount));
        }

        if (onDiskPageCount > 0 && (expectedPageCount <= 0 || onDiskPageCount >= expectedPageCount)) {
            return saved(onDiskPageCount);
        }

        return idle();
    }

    public static int computePercent(int downloadedPages, int totalPages) {
        if (totalPages <= 0 || downloadedPages <= 0) return 0;
        if (downloadedPages >= totalPages) return 100;
        return (downloadedPages * 100) / totalPages;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GalleryDownloadTileState)) return false;
        GalleryDownloadTileState that = (GalleryDownloadTileState) o;
        return progressPercent == that.progressPercent
            && downloadedPages == that.downloadedPages
            && totalPages == that.totalPages
            && phase == that.phase;
    }

    @Override
    public int hashCode() {
        return Objects.hash(phase, progressPercent, downloadedPages, totalPages);
    }
}
