package com.kana.meta.core

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.SearchHistoryDateFilter
import com.kana.meta.core.policy.SearchHistoryGroupingPolicy
import com.kana.meta.data.prefs.SearchHistoryItem
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalTagSearchIndex
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformLocalDate
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineQueryAndSearchHistoryTest {

    private val compilerTags = listOf(
        Tag(1, "shindol", 2500, TagType.ARTIST),
        Tag(2, "studio alpha", 420, TagType.GROUP),
        Tag(3, "fate grand order", 24000, TagType.PARODY),
        Tag(4, "kurumi tokisaki", 1900, TagType.CHARACTER),
        Tag(5, "doujinshi", 526000, TagType.CATEGORY),
        Tag(6, "english", 410000, TagType.LANGUAGE),
        Tag(7, "sole female", 206097, TagType.TAG),
        Tag(8, "full color", 82512, TagType.TAG),
        Tag(9, "artistcg", 4500, TagType.TAG),
        Tag(10, "western", 9100, TagType.TAG)
    )

    @Test
    fun formatTagForApiV2HandlesAllSevenTypesExclusionsAndTagOnlyCategoryFallback() {
        assertEquals("artist:\"shindol\"", OnlineQueryCompiler.formatTagForApiV2(compilerTags[0]))
        assertEquals("-group:\"studio alpha\"", OnlineQueryCompiler.formatTagForApiV2(compilerTags[1], excluded = true))
        assertEquals("parody:\"fate grand order\"", OnlineQueryCompiler.formatTagForApiV2(compilerTags[2]))
        assertEquals("character:\"kurumi tokisaki\"", OnlineQueryCompiler.formatTagForApiV2(compilerTags[3]))
        assertEquals("category:doujinshi", OnlineQueryCompiler.formatTagForApiV2(compilerTags[4]))
        assertEquals("-language:english", OnlineQueryCompiler.formatTagForApiV2(compilerTags[5], excluded = true))
        assertEquals("tag:\"sole female\"", OnlineQueryCompiler.formatTagForApiV2(compilerTags[6]))

        val syntheticArtistCg = Tag(0, "artistcg", 0, TagType.CATEGORY)
        val syntheticWestern = Tag(0, "western", 0, TagType.CATEGORY)
        assertEquals("tag:\"artistcg\"", OnlineQueryCompiler.formatTagForApiV2(syntheticArtistCg))
        assertEquals("-tag:\"western\"", OnlineQueryCompiler.formatTagForApiV2(syntheticWestern, excluded = true))

        assertEquals("526k", OnlineQueryCompiler.formatCompactCount(526_000))
        assertEquals("1.9k", OnlineQueryCompiler.formatCompactCount(1_900))
        assertEquals("1.2M", OnlineQueryCompiler.formatCompactCount(1_240_000))
        assertEquals("2M", OnlineQueryCompiler.formatCompactCount(2_000_000))
    }

    @Test
    fun parseManageTagsQualifierSearchSuggestionsAndZeroResultRecoveryWorkEndToEnd() = runTest {
        val (aType, aVal) = OnlineQueryCompiler.parseManageTagsQualifier("a:shindol")
        assertEquals(TagType.ARTIST, aType)
        assertEquals("shindol", aVal)
        val (pType, pVal) = OnlineQueryCompiler.parseManageTagsQualifier("parody:\"fate grand\"")
        assertEquals(TagType.PARODY, pType)
        assertEquals("fate grand", pVal)
        val (unknownType, rawVal) = OnlineQueryCompiler.parseManageTagsQualifier("plain query")
        assertNull(unknownType)
        assertEquals("plain query", rawVal)

        assertNull(OnlineQueryCompiler.parseActiveSearchToken("177013"))
        assertNull(OnlineQueryCompiler.parseActiveSearchToken("#177013"))

        val byId = compilerTags.associateBy { it.id }
        val index = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(compilerTags) },
            hydrateTagsByIds = { ids -> ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap() },
            isNativeAvailable = { false }
        )

        val excl = OnlineQueryCompiler.searchTypedSuggestions("shindol -sole", index)
        assertTrue(excl.isNotEmpty() && excl.first().excluded && excl.first().tag.id == 7)

        val recovery = OnlineQueryCompiler.buildZeroResultRecovery("shindlo kurumi tokisak", index, limit = 6)
        val combined = assertNotNull(recovery.combinedQuery)
        assertTrue(combined.compiledQuery.contains("artist:\"shindol\""), "Expected artist shindol in ${combined.compiledQuery}")
        assertTrue(combined.compiledQuery.contains("character:\"kurumi tokisaki\""), "Expected character kurumi tokisaki in ${combined.compiledQuery}")
        assertTrue(recovery.suggestedTags.any { it.id == 1 })
        assertTrue(recovery.suggestedTags.any { it.id == 4 })
    }

    @Test
    fun searchHistoryGroupingClassifiesAllSixBucketsAndFiltersCorrectly() {
        val dayMs = 86_400_000L
        val base = 1_750_000_000_000L
        val fixedDateProvider: (Long) -> PlatformLocalDate = { ms ->
            if (ms <= 0L) PlatformLocalDate(1970, 1, 1)
            else PlatformLocalDate.fromEpochDay(ms / dayMs)
        }
        val todayDate = fixedDateProvider(base)
        val tsToday = todayDate.toEpochDay() * dayMs + 1000L
        val tsYesterday = todayDate.minusDays(1).toEpochDay() * dayMs + 1000L
        val tsWeek = todayDate.minusDays(4).toEpochDay() * dayMs + 1000L
        val tsEarlierMonth = if (todayDate.dayOfMonth > 12) {
            todayDate.minusDays(10).toEpochDay() * dayMs + 1000L
        } else {
            todayDate.minusDays(8).toEpochDay() * dayMs + 1000L
        }
        val tsMonthsAgo = todayDate.minusDays(65).toEpochDay() * dayMs + 1000L
        val tsOld = todayDate.minusYears(2).toEpochDay() * dayMs + 1000L

        val items = listOf(
            SearchHistoryItem("q_today", tsToday),
            SearchHistoryItem("q_yesterday", tsYesterday),
            SearchHistoryItem("q_week", tsWeek),
            SearchHistoryItem("q_earlier_month", tsEarlierMonth),
            SearchHistoryItem("q_months_ago", tsMonthsAgo),
            SearchHistoryItem("q_very_old", tsOld),
            SearchHistoryItem("q_undated", 0L)
        )

        val allSections = SearchHistoryGroupingPolicy.groupByDate(
            items = items,
            filter = SearchHistoryDateFilter.ALL,
            nowMillis = base,
            dateProvider = fixedDateProvider
        )
        val keys = allSections.map { it.key }
        assertTrue("today" in keys)
        assertTrue("yesterday" in keys)
        assertTrue("this_week" in keys)
        assertTrue("long_ago" in keys)
        assertTrue(allSections.first { it.key == "long_ago" }.items.size == 2)

        val todayOnly = SearchHistoryGroupingPolicy.groupByDate(items, SearchHistoryDateFilter.TODAY, base, fixedDateProvider)
        assertEquals(listOf("q_today"), todayOnly.flatMap { s -> s.items.map { it.query } })

        val sevenDays = SearchHistoryGroupingPolicy.groupByDate(items, SearchHistoryDateFilter.LAST_7_DAYS, base, fixedDateProvider)
        assertEquals(3, sevenDays.sumOf { it.items.size })

        val older = SearchHistoryGroupingPolicy.groupByDate(items, SearchHistoryDateFilter.OLDER, base, fixedDateProvider)
        assertTrue(older.flatMap { it.items }.any { it.query == "q_undated" })
    }

    @Test
    fun searchHistoryStoreDeduplicatesLegacyEntriesAndRemovesBatchAtomically() {
        val histPrefs = InMemoryKeyValueStore()
        histPrefs.edit {
            putStringSet(
                "history",
                setOf(
                    "1740000000000|Full Color",
                    "1740000005000|full color\nmultiline",
                    "legacy_without_pipe",
                    "1740000010000|shindol"
                )
            )
        }
        val store = SearchHistoryStore(
            historyPrefs = histPrefs,
            scrapedTagsPrefs = InMemoryKeyValueStore()
        )
        val loaded = store.recentSearches.value
        assertEquals(3, loaded.size)
        val fc = loaded.first { it.normalizedKey == "full color" }
        assertEquals(2, fc.rawEntries.size)

        store.addSearch("  Full Color  ", keepHistory = true)
        assertEquals(3, store.recentSearches.value.size)

        val removed = store.removeSearches(listOf(fc))
        assertEquals(1, removed)
        assertEquals(2, store.recentSearches.value.size)
    }
}
