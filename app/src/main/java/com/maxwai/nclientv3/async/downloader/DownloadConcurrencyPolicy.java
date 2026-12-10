package com.maxwai.nclientv3.async.downloader;

/**
 * Pure concurrency and bounded exponential backoff parameters for GalleryDownloaderV2.
 */
public final class DownloadConcurrencyPolicy {
    public static final int DEFAULT_CONCURRENT_WORKERS = 4;
    public static final int MAX_CONCURRENT_WORKERS = 4;
    public static final int MAX_RETRIES_PER_PAGE = 4;
    public static final long INITIAL_BACKOFF_MS = 250L;
    public static final long MAX_BACKOFF_MS = 4000L;

    private DownloadConcurrencyPolicy() {
    }

    public static int resolveWorkerCount(int pendingPages) {
        if (pendingPages <= 1) return 1;
        return Math.min(MAX_CONCURRENT_WORKERS, Math.min(DEFAULT_CONCURRENT_WORKERS, pendingPages));
    }

    public static long backoffDelayMs(int attemptZeroBased) {
        int clamped = Math.max(0, Math.min(attemptZeroBased, 8));
        long delay = INITIAL_BACKOFF_MS << clamped;
        return Math.min(MAX_BACKOFF_MS, delay);
    }

    public static boolean shouldRetry(int completedAttempts) {
        return completedAttempts < MAX_RETRIES_PER_PAGE;
    }
}
