package com.kana.meta.core.policy

object HistoryPruningPolicy {
    const val UNLIMITED: Int = 0
    const val MAX_SLIDER_CAP: Int = 1000

    fun computeEffectiveCap(configuredCap: Int, existingRowCount: Int, userExplicitlyLowered: Boolean = false): Int {
        if (configuredCap <= UNLIMITED) return UNLIMITED
        if (userExplicitlyLowered) return configuredCap
        return maxOf(configuredCap, existingRowCount)
    }

    fun rowsToPrune(currentRowCount: Int, effectiveCap: Int): Int {
        if (effectiveCap <= UNLIMITED) return 0
        return (currentRowCount - effectiveCap).coerceAtLeast(0)
    }

    fun shouldAutoRaiseStoredCap(configuredCap: Int, existingRowCount: Int): Boolean {
        return configuredCap > UNLIMITED && existingRowCount > configuredCap
    }

    private const val MAX_EPOCH_SECONDS_BOUND: Long = 99_999_999_999L

    fun normalizeEpochMillis(rawTimestamp: Long): Long {
        return when {
            rawTimestamp <= 0L -> 0L
            rawTimestamp <= MAX_EPOCH_SECONDS_BOUND -> rawTimestamp * 1000L
            else -> rawTimestamp
        }
    }

    fun shouldRecordDetailOpen(
        galleryId: Int,
        isRandomSession: Boolean,
        lastRecordedGalleryId: Int,
        recordDetailViewsEnabled: Boolean = false
    ): Boolean {
        return recordDetailViewsEnabled &&
            galleryId > 0 &&
            !isRandomSession &&
            galleryId != lastRecordedGalleryId
    }
}
