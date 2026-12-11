package com.maxwai.nclientv3.core.policy

object DownloadConcurrencyPolicy {
    const val DEFAULT_CONCURRENT_WORKERS: Int = 4
    const val MAX_CONCURRENT_WORKERS: Int = 4
    const val MAX_RETRIES_PER_PAGE: Int = 4
    const val INITIAL_BACKOFF_MS: Long = 250L
    const val MAX_BACKOFF_MS: Long = 4000L

    fun resolveWorkerCount(pendingPages: Int): Int {
        if (pendingPages <= 1) return 1
        return minOf(MAX_CONCURRENT_WORKERS, DEFAULT_CONCURRENT_WORKERS, pendingPages)
    }

    fun backoffDelayMs(attemptZeroBased: Int): Long {
        val clamped = attemptZeroBased.coerceIn(0, 8)
        val delay = INITIAL_BACKOFF_MS shl clamped
        return minOf(MAX_BACKOFF_MS, delay)
    }

    fun shouldRetry(completedAttempts: Int): Boolean = completedAttempts < MAX_RETRIES_PER_PAGE
}
