package com.kana.meta.core

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.ReadingStatus
import com.kana.meta.core.model.TagList
import com.kana.meta.data.cache.CachedGallerySnapshot
import com.kana.meta.data.cache.GalleryDetailCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDetailCacheTest {

    private fun sampleDetail(id: Int): GalleryDetail = GalleryDetail(
        id = id,
        mediaId = id + 1000,
        titleEnglish = "Title $id",
        titleJapanese = "JP $id",
        titlePretty = "Pretty $id",
        coverUrl = "https://t.nhentai.net/galleries/$id/cover.jpg",
        thumbnailUrl = "https://t.nhentai.net/galleries/$id/thumb.jpg",
        pageCount = 32,
        favoriteCount = 120,
        uploadDateMillis = 1700000000000L,
        language = Language.ENGLISH,
        tags = TagList(),
        pages = emptyList()
    )

    @Test
    fun lruEviction_evictsLeastRecentlyAccessedEntry() {
        val cache = GalleryDetailCache(capacity = 3)
        cache.put(CachedGallerySnapshot(detail = sampleDetail(1)))
        cache.put(CachedGallerySnapshot(detail = sampleDetail(2)))
        cache.put(CachedGallerySnapshot(detail = sampleDetail(3)))

        assertNotNull(cache.get(1))

        cache.put(CachedGallerySnapshot(detail = sampleDetail(4)))

        assertEquals(3, cache.size())
        assertNotNull(cache.get(1))
        assertNull(cache.get(2))
        assertNotNull(cache.get(3))
        assertNotNull(cache.get(4))
    }

    @Test
    fun updateBadges_updatesResumeFavoriteStatusWithoutDroppingDetail() {
        val cache = GalleryDetailCache(capacity = 16)
        cache.put(CachedGallerySnapshot(detail = sampleDetail(42), resumePage = 1, isFavorite = false))

        cache.updateBadges(
            galleryId = 42,
            isFavorite = true,
            readingStatus = ReadingStatus("Reading", 0xFF2563EB.toInt()),
            updateStatus = true,
            resumePage = 18,
            commentCount = 9
        )

        val snap = cache.get(42)
        assertNotNull(snap)
        assertTrue(snap!!.isFavorite)
        assertEquals(18, snap.resumePage)
        assertEquals(9, snap.commentCount)
        assertEquals("Reading", snap.readingStatus?.name)
    }
}
