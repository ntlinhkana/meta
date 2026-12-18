package com.kana.meta.core

import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.GalleryCodeJumpPolicy
import com.kana.meta.data.tags.PascalGallerySearchIndex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PascalGallerySearchAndCodeJumpTest {

    @Test
    fun galleryCodeJumpPolicyParsesStrictCodesAndRejectsYearsOrMixedQueries() {
        assertEquals(177013, GalleryCodeJumpPolicy.parseDirectGalleryCode("177013"))
        assertEquals(42019, GalleryCodeJumpPolicy.parseDirectGalleryCode(" 42019 "))
        assertEquals(1, GalleryCodeJumpPolicy.parseDirectGalleryCode("#1"))
        assertEquals(691551, GalleryCodeJumpPolicy.parseDirectGalleryCode("#691551"))

        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode(null))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode(""))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("00000"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("000000"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("#0"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("2025"))
        assertEquals(1234567, GalleryCodeJumpPolicy.parseDirectGalleryCode("1234567"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("12345678"))
        assertNull(GalleryCodeJumpPolicy.parseDirectGalleryCode("177013 english"))

        assertEquals(177013, GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("177013", hasActiveAdvancedFilters = false))
        assertNull(GalleryCodeJumpPolicy.shouldAutoOpenOnSubmit("177013", hasActiveAdvancedFilters = true))
    }

    @Test
    fun combineSearchTitlesDeduplicatesCaseInsensitivelyAndSplitsPipes() {
        val combined = GallerySummary.combineSearchTitles(
            "Metamorphosis",
            "[ShindoL] Henshin | metamorphosis",
            "変身",
            "   "
        )
        assertEquals("Metamorphosis | [ShindoL] Henshin | 変身", combined)
    }

    @Test
    fun gallerySearchIndexMatchesAcrossEightFieldsQualifiersExclusionsAndSlots() = runTest {
        val g1 = GallerySummary(
            id = 177013,
            title = "Metamorphosis",
            thumbnailUrl = "",
            pageCount = 225,
            language = Language.ENGLISH,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(1, "shindol", 2500, TagType.ARTIST),
                    Tag(2, "da hootch", 500, TagType.GROUP),
                    Tag(3, "doujinshi", 90000, TagType.CATEGORY),
                    Tag(4, "full color", 80000, TagType.TAG),
                    Tag(5, "english", 120000, TagType.LANGUAGE)
                )
            ),
            searchTitles = GallerySummary.combineSearchTitles("Metamorphosis", "[ShindoL] Henshin", "変身")
        )
        val g2 = GallerySummary(
            id = 412345,
            title = "Summer Anthology",
            thumbnailUrl = "",
            pageCount = 48,
            language = Language.ENGLISH,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(10, "studio alpha", 500, TagType.GROUP),
                    Tag(11, "miku hatsune", 15000, TagType.CHARACTER),
                    Tag(12, "doujinshi", 90000, TagType.CATEGORY),
                    Tag(13, "stockings", 60000, TagType.TAG)
                )
            ),
            searchTitles = "Summer Anthology"
        )
        val g3 = GallerySummary(
            id = 691551,
            title = "Witch Hat Atelier Side Story",
            thumbnailUrl = "",
            pageCount = 32,
            language = Language.CHINESE,
            tags = TagList.fromFlatList(
                listOf(
                    Tag(20, "circle beta", 400, TagType.GROUP),
                    Tag(21, "manga", 60000, TagType.CATEGORY),
                    Tag(22, "western", 3000, TagType.TAG),
                    Tag(23, "witch hat atelier", 2000, TagType.PARODY)
                )
            ),
            searchTitles = "Witch Hat Atelier Side Story"
        )
        val items = listOf(g1, g2, g3)
        val index = PascalGallerySearchIndex(isNativeAvailable = { false })

        val crossHits = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "shindlo henshin english", items)
        assertEquals(listOf(177013), crossHits.map { it.id })

        val swappedChar = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "character:\"hatsune miku\"", items)
        assertEquals(listOf(412345), swappedChar.map { it.id })

        val categoryOnly = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "category:manga", items)
        assertEquals(listOf(691551), categoryOnly.map { it.id })

        val excluded = index.searchSummaries(PascalGallerySearchIndex.CORPUS_FAVORITES, "group:\"circle beta\" -western", items)
        assertTrue(excluded.isEmpty())

        val directId = index.searchSummaries(PascalGallerySearchIndex.CORPUS_HISTORY, "#691551", items)
        assertEquals(listOf(691551), directId.map { it.id })

        assertEquals(3, index.indexedCount(PascalGallerySearchIndex.CORPUS_FAVORITES))
        assertEquals(3, index.indexedCount(PascalGallerySearchIndex.CORPUS_HISTORY))
        index.clearCorpus(PascalGallerySearchIndex.CORPUS_FAVORITES)
        assertEquals(0, index.indexedCount(PascalGallerySearchIndex.CORPUS_FAVORITES))
        assertEquals(3, index.indexedCount(PascalGallerySearchIndex.CORPUS_HISTORY))
    }
}
