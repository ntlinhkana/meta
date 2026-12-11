package com.maxwai.nclientv3.core

import com.maxwai.nclientv3.core.model.GalleryDetail
import com.maxwai.nclientv3.core.model.Language
import com.maxwai.nclientv3.core.model.LocalSortConfig
import com.maxwai.nclientv3.core.model.Ranges
import com.maxwai.nclientv3.core.model.SortType
import com.maxwai.nclientv3.core.model.SpecialTagIds
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagList
import com.maxwai.nclientv3.core.model.TagStatus
import com.maxwai.nclientv3.core.model.TagType
import com.maxwai.nclientv3.core.model.TitleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnumsAndModelsTest {

    @Test
    fun sortTypePrefersLongestUrlAdditionMatch() {
        assertEquals(SortType.POPULAR_WEEKLY, SortType.findFromAddition("popular-week"))
        assertEquals(SortType.POPULAR_DAILY, SortType.findFromAddition("popular-today"))
        assertEquals(SortType.POPULAR_MONTH, SortType.findFromAddition("popular-month"))
        assertEquals(SortType.POPULAR_ALL_TIME, SortType.findFromAddition("popular"))
        assertEquals(SortType.RECENT_ALL_TIME, SortType.findFromAddition(null))
        assertEquals(SortType.POPULAR_WEEKLY, SortType.fromPreferenceValue("popular-week"))
        assertEquals(SortType.RECENT_ALL_TIME, SortType.fromLegacyOrdinal(999))
    }

    @Test
    fun languageOrdinalsMatchLegacyDatabaseAndPrefsExactly() {
        assertEquals(0, Language.ENGLISH.ordinal)
        assertEquals(1, Language.CHINESE.ordinal)
        assertEquals(2, Language.JAPANESE.ordinal)
        assertEquals(3, Language.ALL.ordinal)
        assertEquals(4, Language.UNKNOWN.ordinal)
        assertEquals(Language.ALL, Language.fromOrdinal(Language.UNKNOWN.ordinal))
        assertEquals(Language.ENGLISH, Language.fromPrefName("english"))
        assertEquals(Language.ALL, Language.fromPrefName("unknown"))
    }

    @Test
    fun tagStatusCyclesThreeWay() {
        assertEquals(TagStatus.ACCEPTED, TagStatus.DEFAULT.nextCycle())
        assertEquals(TagStatus.AVOIDED, TagStatus.ACCEPTED.nextCycle())
        assertEquals(TagStatus.DEFAULT, TagStatus.AVOIDED.nextCycle())
    }

    @Test
    fun tagQueryFormattingHandlesIncludedAndAvoided() {
        val tag = Tag(1, "full color", 500, TagType.TAG, TagStatus.ACCEPTED)
        assertEquals("tag:\"full color\"", tag.toQueryTag())
        assertEquals("-tag:\"full color\"", tag.toQueryTag(TagStatus.AVOIDED))
        val unknown = Tag(2, "raw", 1, TagType.UNKNOWN, TagStatus.AVOIDED)
        assertEquals("-\"raw\"", unknown.toQueryTag())
    }

    @Test
    fun tagListResolvesLanguageParodyAndArtistFallback() {
        val tags = TagList.fromFlatList(
            listOf(
                Tag(SpecialTagIds.LANGUAGE_ENGLISH, "english", 1000, TagType.LANGUAGE),
                Tag(10, "original", 500, TagType.PARODY),
                Tag(20, "studio alpha", 50, TagType.GROUP)
            )
        )
        assertEquals(Language.ENGLISH, tags.language())
        assertEquals("Original", tags.primaryParody())
        assertEquals("Studio Alpha", tags.primaryArtistOrGroup())
    }

    @Test
    fun tagListPrefersArtistOverGroupAndHandlesEmpty() {
        val tags = TagList.fromFlatList(
            listOf(
                Tag(1, "group name", 100, TagType.GROUP),
                Tag(2, "lead-artist", 20, TagType.ARTIST),
                Tag(3, "blue archive", 800, TagType.PARODY)
            )
        )
        assertEquals("Lead-Artist", tags.primaryArtistOrGroup())
        assertEquals("Blue Archive", tags.primaryParody())
        assertNull(TagList().primaryArtistOrGroup())
        assertNull(TagList().primaryParody())
        assertEquals(Language.UNKNOWN, TagList().language())
    }

    @Test
    fun galleryDetailDisplayTitleRespectsPreferenceAndFallback() {
        val detail = GalleryDetail(
            id = 555,
            mediaId = 100,
            titlePretty = "Pretty Title",
            titleEnglish = "English Title",
            titleJapanese = "日本語タイトル",
            favoriteCount = 12,
            uploadDateMillis = 0L,
            pageCount = 24,
            coverUrl = "",
            thumbnailUrl = "",
            pages = emptyList(),
            tags = TagList(),
            language = Language.ENGLISH
        )
        assertEquals("Pretty Title", detail.displayTitle(TitleType.PRETTY))
        assertEquals("English Title", detail.displayTitle(TitleType.ENGLISH))
        assertEquals("日本語タイトル", detail.displayTitle(TitleType.JAPANESE))

        val emptyTitles = detail.copy(titlePretty = "", titleEnglish = "", titleJapanese = "")
        assertEquals("Gallery #555", emptyTitles.displayTitle(TitleType.PRETTY))
    }

    @Test
    fun rangesToQueryBuildsPageAndDateClauses() {
        assertTrue(Ranges().isDefault)
        assertEquals("", Ranges().toQuery())

        val exactPages = Ranges(fromPage = 30, toPage = 30)
        assertFalse(exactPages.isDefault)
        assertEquals("pages:30", exactPages.toQuery())

        val bounded = Ranges(
            fromPage = 10,
            toPage = 50,
            fromDate = 2,
            fromDateUnit = Ranges.TimeUnit.WEEK,
            toDate = 6,
            toDateUnit = Ranges.TimeUnit.MONTH
        )
        assertEquals("pages:>=10 pages:<=50 uploaded:>=2w uploaded:<=6m", bounded.toQuery())

        val exactDate = Ranges(
            fromDate = 3,
            fromDateUnit = Ranges.TimeUnit.DAY,
            toDate = 3,
            toDateUnit = Ranges.TimeUnit.DAY
        )
        assertEquals("uploaded:3d", exactDate.toQuery())
    }

    @Test
    fun localSortConfigBitmaskRoundTripsAllTypesAndDirections() {
        for (type in LocalSortConfig.Type.entries) {
            for (desc in listOf(false, true)) {
                val cfg = LocalSortConfig(type, desc)
                val decoded = LocalSortConfig.decode(cfg.encode())
                assertEquals(cfg, decoded)
            }
        }
    }
}
