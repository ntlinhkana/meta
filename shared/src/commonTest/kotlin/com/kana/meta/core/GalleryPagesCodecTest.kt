package com.kana.meta.core

import com.kana.meta.core.model.Page
import com.kana.meta.core.policy.GalleryPagesCodec
import com.kana.meta.core.util.UrlUtils
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.BeforeTest
import kotlin.test.Test

class GalleryPagesCodecTest {

    @BeforeTest
    fun resetHost() {
        UrlUtils.configuredMirror = UrlUtils.ORIGINAL_HOST
    }

    @Test
    fun v2Relative_preservesDoubleExtensionsVerbatim() {
        val raw = "3;/cover.webp.webp;/thumb.jpg.webp;/1.webp;/2.jpg;/3.png;"
        val decoded = GalleryPagesCodec.decode(raw, mediaId = 4126329)

        assertEquals(GalleryPagesCodec.Format.V2_RELATIVE, decoded.format)
        assertFalse(decoded.needsApiRefresh)
        assertEquals("https://t.nhentai.net/galleries/4126329/cover.webp.webp", decoded.coverUrl)
        assertEquals("https://t.nhentai.net/galleries/4126329/thumb.jpg.webp", decoded.thumbnailUrl)
        assertEquals(3, decoded.pages.size)
        assertEquals("https://i.nhentai.net/galleries/4126329/1.webp", decoded.pages[0].imageUrl)
        assertEquals("https://t.nhentai.net/galleries/4126329/1t.webp", decoded.pages[0].thumbUrl)
        assertEquals("https://i.nhentai.net/galleries/4126329/2.jpg", decoded.pages[1].imageUrl)
        assertEquals("https://i.nhentai.net/galleries/4126329/3.png", decoded.pages[2].imageUrl)
    }

    @Test
    fun encodeAndDecode_roundTripsDoubleExtensionCleanly() {
        val pages = listOf(
            Page(0, "https://i.nhentai.net/galleries/999/1.webp"),
            Page(1, "https://i.nhentai.net/galleries/999/2.webp")
        )
        val encoded = GalleryPagesCodec.encodeV2Relative(
            coverUrl = "https://t.nhentai.net/galleries/999/cover.webp.webp",
            thumbnailUrl = "https://t.nhentai.net/galleries/999/thumb.webp",
            pages = pages
        )
        assertEquals("2;/cover.webp.webp;/thumb.webp;/1.webp;/2.webp;", encoded)

        val decoded = GalleryPagesCodec.decode(encoded, mediaId = 999)
        assertEquals("https://t.nhentai.net/galleries/999/cover.webp.webp", decoded.coverUrl)
        assertEquals(2, decoded.pages.size)
    }

    @Test
    fun favoriteSummaryFormat_flagsHydrationAndPreservesJson() {
        val json = """{"id":702542,"media_id":"4374103"}"""
        val decoded = GalleryPagesCodec.decode(GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX + json, 4374103)

        assertEquals(GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON, decoded.format)
        assertTrue(decoded.needsApiRefresh)
        assertEquals(json, decoded.summaryJson)
    }

    @Test
    fun legacyAbsoluteUrls_normalizeNumberedCdnHosts() {
        val raw = "2;https://t2.nhentai.net/galleries/10/cover.jpg;https://t4.nhentai.net/galleries/10/thumb.jpg;https://i3.nhentai.net/galleries/10/1.jpg;https://i1.nhentai.net/galleries/10/2.png;"
        val decoded = GalleryPagesCodec.decode(raw, mediaId = 10)

        assertEquals(GalleryPagesCodec.Format.LEGACY_ABSOLUTE_URL, decoded.format)
        assertFalse(decoded.needsApiRefresh)
        assertEquals("https://t.nhentai.net/galleries/10/cover.jpg", decoded.coverUrl)
        assertEquals("https://t.nhentai.net/galleries/10/thumb.jpg", decoded.thumbnailUrl)
        assertEquals("https://i.nhentai.net/galleries/10/1.jpg", decoded.pages[0].imageUrl)
        assertEquals("https://i.nhentai.net/galleries/10/2.png", decoded.pages[1].imageUrl)
    }

    @Test
    fun preV2CompactAndEmpty_requireApiRefresh() {
        val compact = GalleryPagesCodec.decode("26;jjjppp;", 55)
        assertEquals(GalleryPagesCodec.Format.PRE_V2_COMPACT, compact.format)
        assertTrue(compact.needsApiRefresh)

        val empty = GalleryPagesCodec.decode("", 55)
        assertEquals(GalleryPagesCodec.Format.EMPTY, empty.format)
        assertTrue(empty.needsApiRefresh)
    }

    @Test
    fun decodeHeaderOnly_matchesFullDecodeAcrossAllFourFormatsWithoutPageAllocation() {
        val v2 = GalleryPagesCodec.decodeHeaderOnly(
            "3;/cover.webp.webp;/thumb.jpg.webp;/1.webp;/2.jpg;/3.png;",
            mediaId = 4126329
        )
        assertEquals(GalleryPagesCodec.Format.V2_RELATIVE, v2.format)
        assertEquals(3, v2.declaredCount)
        assertFalse(v2.needsApiRefresh)
        assertEquals("https://t.nhentai.net/galleries/4126329/cover.webp.webp", v2.coverUrl)
        assertEquals("https://t.nhentai.net/galleries/4126329/thumb.jpg.webp", v2.thumbnailUrl)

        val abs = GalleryPagesCodec.decodeHeaderOnly(
            "2;https://t2.nhentai.net/galleries/10/cover.jpg;https://t4.nhentai.net/galleries/10/thumb.jpg;https://i3.nhentai.net/galleries/10/1.jpg;",
            mediaId = 10
        )
        assertEquals(GalleryPagesCodec.Format.LEGACY_ABSOLUTE_URL, abs.format)
        assertEquals(2, abs.declaredCount)
        assertFalse(abs.needsApiRefresh)
        assertEquals("https://t.nhentai.net/galleries/10/cover.jpg", abs.coverUrl)
        assertEquals("https://t.nhentai.net/galleries/10/thumb.jpg", abs.thumbnailUrl)

        val favJson = """{"id":702542,"media_id":"4374103"}"""
        val fav = GalleryPagesCodec.decodeHeaderOnly(GalleryPagesCodec.FAVORITE_SUMMARY_PREFIX + favJson, 4374103)
        assertEquals(GalleryPagesCodec.Format.FAVORITE_SUMMARY_JSON, fav.format)
        assertTrue(fav.needsApiRefresh)
        assertEquals(favJson, fav.summaryJson)

        val compact = GalleryPagesCodec.decodeHeaderOnly("26;jjjppp;", 55)
        assertEquals(GalleryPagesCodec.Format.PRE_V2_COMPACT, compact.format)
        assertTrue(compact.needsApiRefresh)

        val empty = GalleryPagesCodec.decodeHeaderOnly("", 55)
        assertEquals(GalleryPagesCodec.Format.EMPTY, empty.format)
        assertTrue(empty.needsApiRefresh)
    }
}
