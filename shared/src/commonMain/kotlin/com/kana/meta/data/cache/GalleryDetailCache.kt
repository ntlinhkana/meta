package com.kana.meta.data.cache

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock

@Immutable
data class CachedGallerySnapshot(
    val detail: GalleryDetail,
    val isFavorite: Boolean = false,
    val readingStatus: ReadingStatus? = null,
    val resumePage: Int = 1,
    val commentCount: Int = -1,
    val onDiskPageCount: Int = 0,
    val hasPendingDbDownload: Boolean = false,
    val cachedAtMs: Long = PlatformTime.currentTimeMillis()
)

class GalleryDetailCache(
    private val capacity: Int = DEFAULT_CAPACITY
) {
    private val lock = PlatformLock()
    private val map = LinkedHashMap<Int, CachedGallerySnapshot>(capacity)

    fun get(galleryId: Int): CachedGallerySnapshot? {
        if (galleryId <= 0) return null
        return lock.withLock {
            val item = map.remove(galleryId) ?: return@withLock null
            map[galleryId] = item
            item
        }
    }

    fun put(snapshot: CachedGallerySnapshot) {
        if (snapshot.detail.id <= 0) return
        lock.withLock {
            map.remove(snapshot.detail.id)
            map[snapshot.detail.id] = snapshot
            while (map.size > capacity) {
                val eldest = map.keys.firstOrNull() ?: break
                map.remove(eldest)
            }
        }
    }

    fun updateBadges(
        galleryId: Int,
        isFavorite: Boolean? = null,
        readingStatus: ReadingStatus? = null,
        updateStatus: Boolean = false,
        resumePage: Int? = null,
        commentCount: Int? = null,
        onDiskPageCount: Int? = null,
        hasPendingDbDownload: Boolean? = null
    ) {
        if (galleryId <= 0) return
        lock.withLock {
            val cur = map[galleryId] ?: return
            map[galleryId] = cur.copy(
                detail = if (isFavorite != null) cur.detail.copy(onlineFavorite = isFavorite) else cur.detail,
                isFavorite = isFavorite ?: cur.isFavorite,
                readingStatus = if (updateStatus) readingStatus else cur.readingStatus,
                resumePage = resumePage ?: cur.resumePage,
                commentCount = commentCount ?: cur.commentCount,
                onDiskPageCount = onDiskPageCount ?: cur.onDiskPageCount,
                hasPendingDbDownload = hasPendingDbDownload ?: cur.hasPendingDbDownload
            )
        }
    }

    fun invalidate(galleryId: Int) {
        lock.withLock { map.remove(galleryId) }
    }

    fun clear() {
        lock.withLock { map.clear() }
    }

    fun size(): Int = lock.withLock { map.size }

    companion object {
        const val DEFAULT_CAPACITY: Int = 64
    }
}
