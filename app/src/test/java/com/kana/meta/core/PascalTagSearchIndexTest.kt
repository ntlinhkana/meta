package com.kana.meta.core

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.HybridFuzzyCore
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PascalTagSearchIndexTest {

    private val sampleTags = listOf(
        Tag(id = 100, name = "sole female", count = 125_000, type = TagType.TAG, status = TagStatus.ACCEPTED),
        Tag(id = 101, name = "sole male", count = 110_000, type = TagType.TAG, status = TagStatus.DEFAULT),
        Tag(id = 102, name = "big breasts", count = 140_000, type = TagType.TAG, status = TagStatus.DEFAULT),
        Tag(id = 103, name = "stockings", count = 82_000, type = TagType.TAG, status = TagStatus.AVOIDED),
        Tag(id = 104, name = "schoolgirl uniform", count = 68_000, type = TagType.TAG, status = TagStatus.DEFAULT),
        Tag(id = 105, name = "shibari", count = 12_000, type = TagType.TAG, status = TagStatus.DEFAULT),
        Tag(id = 106, name = "touhou project", count = 54_000, type = TagType.PARODY, status = TagStatus.DEFAULT),
        Tag(id = 107, name = "glasses", count = 49_000, type = TagType.TAG, status = TagStatus.DEFAULT),
        Tag(id = 108, name = "stocking", count = 4_000, type = TagType.TAG, status = TagStatus.DEFAULT)
    )

    private fun buildIndex(tagsProvider: () -> List<Tag> = { sampleTags }): PascalTagSearchIndex {
        return PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(tagsProvider()) },
            hydrateTagsByIds = { ids ->
                val byId = tagsProvider().associateBy { it.id }
                ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap()
            },
            isNativeAvailable = { false }
        )
    }

    @Test
    fun exactMatchBeatsPrefixRegardlessOfCount() = runBlocking {
        val index = buildIndex()
        val hits = index.searchTags("stocking", limit = 5)
        assertTrue(hits.size >= 2)
        assertEquals("stocking", hits[0].name)
        assertEquals("stockings", hits[1].name)
    }

    @Test
    fun oneEditTyposFindExpectedTags() = runBlocking {
        val index = buildIndex()

        val deletionHits = index.searchTags("stockngs", limit = 5)
        assertTrue(deletionHits.isNotEmpty())
        assertEquals("stockings", deletionHits[0].name)

        val transpositionHits = index.searchTags("sole femlae", limit = 5)
        assertTrue(transpositionHits.isNotEmpty())
        assertEquals("sole female", transpositionHits[0].name)
        assertEquals(TagStatus.ACCEPTED, transpositionHits[0].status)

        val wordTypoHits = index.searchTags("schoolgril", limit = 5)
        assertTrue(wordTypoHits.isNotEmpty())
        assertEquals("schoolgirl uniform", wordTypoHits[0].name)
    }

    @Test
    fun acronymSubsequenceRanksWordInitialsFirst() = runBlocking {
        val index = buildIndex()
        val hits = index.searchTags("sf", limit = 5)
        assertTrue(hits.isNotEmpty())
        assertEquals("sole female", hits[0].name)
    }

    @Test
    fun typeFilterAndMinCountAreStrictlyEnforced() = runBlocking {
        val index = buildIndex()
        val parodyHits = index.searchTags("touhou", type = TagType.PARODY, limit = 5)
        assertEquals(listOf(106), parodyHits.map { it.id })

        val wrongTypeHits = index.searchTags("touhou", type = TagType.TAG, limit = 5)
        assertTrue(wrongTypeHits.isEmpty())

        val minCountHits = index.searchTags("shibari", minCount = 50_000, limit = 5)
        assertTrue(minCountHits.isEmpty())

        val allowedCountHits = index.searchTags("shibari", minCount = 10_000, limit = 5)
        assertEquals(listOf(105), allowedCountHits.map { it.id })
    }

    @Test
    fun invalidateTriggersFreshReloadAfterScrape() = runBlocking {
        var corpus = sampleTags
        var loadCalls = 0
        val index = PascalTagSearchIndex(
            loadCorpus = {
                loadCalls++
                CompactTagCorpus.fromTags(corpus)
            },
            hydrateTagsByIds = { ids ->
                val byId = corpus.associateBy { it.id }
                ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap()
            },
            isNativeAvailable = { false }
        )

        assertTrue(index.searchTags("cyberpunk", limit = 5).isEmpty())
        assertEquals(1, loadCalls)
        assertEquals(sampleTags.size, index.indexedCount)

        corpus = sampleTags + Tag(id = 999, name = "cyberpunk", count = 777, type = TagType.TAG)
        index.invalidate()

        val afterReload = index.searchTags("cybrpunk", limit = 5)
        assertEquals(2, loadCalls)
        assertEquals(listOf(999), afterReload.map { it.id })
    }

    @Test
    fun blankQueryReturnsEmptyWithoutCrash() = runBlocking {
        val index = buildIndex()
        assertTrue(index.searchTags("   ", limit = 10).isEmpty())
    }

    @Test
    fun rankingFixes_handleLeadingSwapDeletionWordBoundaryAndExtraKeystrokePrefix() = runBlocking {
        val extraTags = sampleTags + listOf(
            Tag(id = 109, name = "lolita", count = 31_000, type = TagType.TAG),
            Tag(id = 110, name = "female male", count = 500_000, type = TagType.TAG),
            Tag(id = 111, name = "femaledom", count = 600_000, type = TagType.TAG)
        )
        val index = buildIndex { extraTags }

        val delHits = index.searchTags("olita", limit = 5)
        assertTrue(delHits.isNotEmpty())
        assertEquals("lolita", delHits[0].name)

        val wbHits = index.searchTags("male", limit = 5)
        assertTrue(wbHits.size >= 2)
        val fmRank = wbHits.indexOfFirst { it.name == "female male" }
        val fdRank = wbHits.indexOfFirst { it.name == "femaledom" }
        assertTrue("female male word-boundary hit must outrank mid-word femaledom", fmRank in 0 until fdRank)

        val extraKeystrokeHits = index.searchTags("schoolgg", limit = 5)
        assertTrue(extraKeystrokeHits.isNotEmpty())
        assertEquals("schoolgirl uniform", extraKeystrokeHits[0].name)
    }

    @Test
    fun hybridFzyAndRapidFuzz_handlesAcronymsVsCoincidencesTranspositionsAndSwappedTokens() = runBlocking {
        val richTags = sampleTags + listOf(
            Tag(id = 200, name = "full color", count = 95_000, type = TagType.TAG),
            Tag(id = 201, name = "face", count = 300_000, type = TagType.TAG),
            Tag(id = 202, name = "safe", count = 300_000, type = TagType.TAG),
            Tag(id = 203, name = "shindol", count = 3_200, type = TagType.ARTIST),
            Tag(id = 204, name = "blue archive", count = 18_000, type = TagType.PARODY),
            Tag(id = 205, name = "female", count = 15_000, type = TagType.TAG)
        )
        val index = buildIndex { richTags }

        val fcHits = index.searchTags("fc", limit = 5)
        assertEquals("full color", fcHits.first().name)

        val sfHits = index.searchTags("sf", limit = 5)
        assertEquals("sole female", sfHits.first().name)

        val shindloHits = index.searchTags("shindlo", limit = 5)
        assertEquals("shindol", shindloHits.first().name)

        val fmealeHits = index.searchTags("fmeale", limit = 5)
        assertEquals("female", fmealeHits.first().name)

        val swappedColorHits = index.searchTags("color full", limit = 5)
        assertEquals("full color", swappedColorHits.first().name)

        val swappedSoleHits = index.searchTags("female sole", limit = 5)
        assertEquals("sole female", swappedSoleHits.first().name)

        val extraLetterHits = index.searchTags("full collor", limit = 5)
        assertEquals("full color", extraLetterHits.first().name)
    }

    @Test
    fun hybridCore_handlesSwappedNamesMergedMultiWordPartialRatioAnd64CandTokens() = runBlocking {
        val entityTags = sampleTags + listOf(
            Tag(id = 301, name = "miku hatsune", count = 604, type = TagType.CHARACTER),
            Tag(id = 302, name = "miku hatsune cosplay", count = 900, type = TagType.CHARACTER),
            Tag(id = 303, name = "rumiko takahashi", count = 420, type = TagType.ARTIST),
            Tag(id = 304, name = "hatsune miku", count = 120, type = TagType.CHARACTER)
        )
        val index = buildIndex { entityTags }

        val swappedChar = index.searchTags("hatsune miku", type = TagType.CHARACTER, limit = 5)
        assertTrue(swappedChar.any { it.name == "miku hatsune" })

        val swappedTypo = index.searchTags("miku hatsun", type = TagType.CHARACTER, limit = 5)
        assertEquals("miku hatsune", swappedTypo.first().name)

        val swappedArtist = index.searchTags("takahashi rumiko", type = TagType.ARTIST, limit = 5)
        assertEquals("rumiko takahashi", swappedArtist.first().name)

        val pqWitch = HybridFuzzyCore.prepareQuery("witchhat ateler".toByteArray())!!
        val witchCand = "[artist] witch hat atelier side story".toByteArray()
        val witchScore = HybridFuzzyCore.scoreCandidate(
            pq = pqWitch,
            candLower = witchCand,
            candOff = 0,
            candLen = witchCand.size,
            candRaw = witchCand,
            rawOff = 0,
            profile = HybridFuzzyCore.PROFILE_LONG_GALLERY,
            minScoreExclusive = 0
        )
        assertTrue("Merged multi-word typo witchhat ateler must match long title", witchScore >= 460_000)

        val pqBlue = HybridFuzzyCore.prepareQuery("bluearchive".toByteArray())!!
        val blueCand = "[circle] blue archive sensei anthology".toByteArray()
        val blueScore = HybridFuzzyCore.scoreCandidate(
            pq = pqBlue,
            candLower = blueCand,
            candOff = 0,
            candLen = blueCand.size,
            candRaw = blueCand,
            rawOff = 0,
            profile = HybridFuzzyCore.PROFILE_LONG_GALLERY,
            minScoreExclusive = 0
        )
        assertTrue("Merged compound bluearchive must match long title", blueScore >= 460_000)

        val long45 = ("t01 t02 t03 t04 t05 t06 t07 t08 t09 t10 t11 t12 t13 t14 t15 t16 " +
            "t17 t18 t19 t20 t21 t22 t23 t24 t25 t26 t27 t28 t29 t30 t31 t32 " +
            "t33 t34 t35 t36 t37 t38 t39 doujinshi t41 t42 t43 t44 full color").toByteArray()
        val pqLate = HybridFuzzyCore.prepareQuery("doujinshi color".toByteArray())!!
        val lateScore = HybridFuzzyCore.scoreCandidate(
            pq = pqLate,
            candLower = long45,
            candOff = 0,
            candLen = long45.size,
            candRaw = long45,
            rawOff = 0,
            profile = HybridFuzzyCore.PROFILE_LONG_GALLERY,
            minScoreExclusive = 0
        )
        assertTrue("Token #40+ inside 45-token candidate must be matched cleanly", lateScore >= 650_000)
    }

    @Test
    fun concurrentInvalidateDuringLoadIsNotLost() = runBlocking {
        var version = 0
        lateinit var index: PascalTagSearchIndex
        index = PascalTagSearchIndex(
            loadCorpus = {
                version++
                if (version == 1) {
                    index.invalidate()
                    CompactTagCorpus.fromTags(sampleTags)
                } else {
                    CompactTagCorpus.fromTags(sampleTags + Tag(id = 888, name = "mecha", count = 9000, type = TagType.TAG))
                }
            },
            hydrateTagsByIds = { ids ->
                val all = sampleTags + Tag(id = 888, name = "mecha", count = 9000, type = TagType.TAG)
                val map = all.associateBy { it.id }
                ids.mapNotNull { id -> map[id]?.let { id to it } }.toMap()
            },
            isNativeAvailable = { false }
        )

        val hits = index.searchTags("mecha", limit = 5)
        assertEquals(2, version)
        assertEquals(listOf(888), hits.map { it.id })
    }
}
