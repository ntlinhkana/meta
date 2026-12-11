package com.kana.meta.data.cache

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.ReadingStatus

@Immutable
data class CachedGallerySnapshot(
    val detail: GalleryDetail,
    val isFavorite: Boolean = false,
    val readingStatus: ReadingStatus? = null,
    val resumePage: Int = 1,
    val commentCount: Int = -1,
    val onDiskPageCount: Int = 0,
    val hasPendingDbDownload: Boolean = false,
    val cachedAtMs: Long = System.currentTimeMillis()
)

class GalleryDetailCache(
    private val capacity: Int = DEFAULT_CAPACITY
) {
    private val lock = Any()
    private val map = object : LinkedHashMap<Int, CachedGallerySnapshot>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, CachedGallerySnapshot>?): Boolean {
            return size > capacity
        }
    }

    fun get(galleryId: Int): CachedGallerySnapshot? {
        if (galleryId <= 0) return null
        return synchronized(lock) { map[galleryId] }
    }

    fun put(snapshot: CachedGallerySnapshot) {
        if (snapshot.detail.id <= 0) return
        synchronized(lock) {
            map[snapshot.detail.id] = snapshot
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
        synchronized(lock) {
            val cur = map[galleryId] ?: return
            map[galleryId] = cur.copy(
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
        synchronized(lock) { map.remove(galleryId) }
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    fun size(): Int = synchronized(lock) { map.size }

    companion object {
        const val DEFAULT_CAPACITY: Int = 64
    }
}
