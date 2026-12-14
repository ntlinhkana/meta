package com.kana.meta.core.policy

import com.kana.meta.core.model.DownloadStatus

data class GalleryDownloadTileState(
    val phase: Phase,
    val progressPercent: Int,
    val downloadedPages: Int,
    val totalPages: Int
) {
    enum class Phase {
        IDLE,
        QUEUED,
        DOWNLOADING,
        PAUSED,
        SAVED
    }

    companion object {
        fun idle(): GalleryDownloadTileState = GalleryDownloadTileState(Phase.IDLE, 0, 0, 0)

        fun queued(): GalleryDownloadTileState = GalleryDownloadTileState(Phase.QUEUED, 0, 0, 0)

        fun saved(pages: Int): GalleryDownloadTileState {
            val count = pages.coerceAtLeast(0)
            return GalleryDownloadTileState(Phase.SAVED, 100, count, count)
        }

        fun computePercent(downloadedPages: Int, totalPages: Int): Int {
            if (totalPages <= 0 || downloadedPages <= 0) return 0
            if (downloadedPages >= totalPages) return 100
            return (downloadedPages * 100) / totalPages
        }

        fun resolve(
            isLocalGallery: Boolean,
            activeQueueStatus: DownloadStatus?,
            activeDownloadedPages: Int,
            activeTotalPages: Int,
            hasPendingDbDownload: Boolean,
            onDiskPageCount: Int,
            expectedPageCount: Int
        ): GalleryDownloadTileState {
            if (activeQueueStatus != null && activeQueueStatus != DownloadStatus.CANCELED) {
                val safeTotal = activeTotalPages.coerceAtLeast(0)
                val safeDone = activeDownloadedPages.coerceIn(0, if (safeTotal > 0) safeTotal else activeDownloadedPages.coerceAtLeast(0))
                val pct = computePercent(safeDone, safeTotal)
                return when (activeQueueStatus) {
                    DownloadStatus.DOWNLOADING -> GalleryDownloadTileState(Phase.DOWNLOADING, pct, safeDone, safeTotal)
                    DownloadStatus.PAUSED -> GalleryDownloadTileState(Phase.PAUSED, pct, safeDone, safeTotal)
                    DownloadStatus.NOT_STARTED -> GalleryDownloadTileState(Phase.QUEUED, 0, safeDone, safeTotal)
                    DownloadStatus.FINISHED -> saved(maxOf(safeTotal, onDiskPageCount, expectedPageCount))
                    DownloadStatus.CANCELED -> idle()
                }
            }
            if (hasPendingDbDownload) {
                val pct = computePercent(onDiskPageCount, expectedPageCount)
                return GalleryDownloadTileState(Phase.PAUSED, pct, onDiskPageCount.coerceAtLeast(0), expectedPageCount.coerceAtLeast(0))
            }
            if (isLocalGallery) {
                return saved(maxOf(onDiskPageCount, expectedPageCount))
            }
            if (onDiskPageCount > 0 && (expectedPageCount <= 0 || onDiskPageCount >= expectedPageCount)) {
                return saved(onDiskPageCount)
            }
            if (onDiskPageCount > 0 && expectedPageCount > 0) {
                val pct = computePercent(onDiskPageCount, expectedPageCount)
                return GalleryDownloadTileState(Phase.IDLE, pct, onDiskPageCount, expectedPageCount)
            }
            return idle()
        }
    }
}
