package com.kana.meta.core

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PascalTagSearchIndexTest {

    private val sampleTags = listOf(
        Tag(1, "sole female", 206097, TagType.TAG),
        Tag(2, "sole male", 184731, TagType.TAG),
        Tag(3, "full color", 82512, TagType.TAG),
        Tag(4, "big breasts", 150000, TagType.TAG),
        Tag(5, "english", 120000, TagType.LANGUAGE),
        Tag(6, "shindol", 40, TagType.ARTIST),
        Tag(7, "fate grand order", 24000, TagType.PARODY),
        Tag(8, "colorized", 1200, TagType.TAG),
        Tag(9, "lalala", 5000, TagType.TAG),
        Tag(10, "female male", 1000, TagType.TAG),
        Tag(11, "female", 50000, TagType.TAG),
        Tag(12, "schoolgirl uniform", 68000, TagType.TAG),
        Tag(13, "mikoto", 15, TagType.ARTIST),
        Tag(14, "mikoto", 20, TagType.GROUP),
        Tag(15, "mikoto", 5000, TagType.CHARACTER),
        Tag(16, "mikoto", 90000, TagType.TAG),
        Tag(17, "mikoto alpha", 85000, TagType.TAG),
        Tag(18, "mikoto beta", 84000, TagType.TAG),
        Tag(19, "mikoto gamma", 83000, TagType.TAG),
        Tag(20, "mikoto artist", 12, TagType.ARTIST),
        Tag(21, "face", 200000, TagType.TAG),
        Tag(22, "safe", 200000, TagType.TAG),
        Tag(23, "miku hatsune", 620, TagType.CHARACTER),
        Tag(24, "witch hat atelier", 4200, TagType.PARODY),
        Tag(25, "blue archive", 18000, TagType.PARODY)
    )

    @Test
    fun ranksExactPrefixMultiTokenAndTypoMatchesDeterministically() = runTest {
        val byId = sampleTags.associateBy { it.id }
        val index = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(sampleTags) },
            hydrateTagsByIds = { ids -> ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap() },
            isNativeAvailable = { false }
        )

        val exact = index.searchTags("full color")
        assertEquals(3, exact.first().id)

        val multiTokenReversed = index.searchTags("color full")
        assertEquals(3, multiTokenReversed.first().id)

        val typo = index.searchTags("shindlo")
        assertEquals(6, typo.first().id)

        val filteredByType = index.searchTags("fate", type = TagType.PARODY)
        assertEquals(listOf(7), filteredByType.map { it.id })

        val minCountFiltered = index.searchTags("sole", minCount = 190_000)
        assertEquals(listOf(1), minCountFiltered.map { it.id })
        assertTrue(index.indexedCount == sampleTags.size)
    }

    @Test
    fun regressionFixesForOneEditDeletionWordBoundaryInsertionPrefixAndCrossTypeDiversity() = runTest {
        val byId = sampleTags.associateBy { it.id }
        val index = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(sampleTags) },
            hydrateTagsByIds = { ids -> ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap() },
            isNativeAvailable = { false }
        )

        val bug1 = index.searchTags("lallala")
        assertTrue(bug1.any { it.id == 9 }, "Bug 1: 'lallala' (1 insertion) must match 'lalala'")

        val bug2 = index.searchTags("male")
        val idxFemaleMale = bug2.indexOfFirst { it.id == 10 }
        val idxFemaleOnly = bug2.indexOfFirst { it.id == 11 }
        assertTrue(idxFemaleMale >= 0, "Bug 2: 'female male' must match 'male'")
        assertTrue(
            idxFemaleOnly >= 0 && idxFemaleMale < idxFemaleOnly,
            "Bug 2: word-boundary 'female male' must outrank mid-word 'female'"
        )

        val bug3 = index.searchTags("schoolgg")
        assertTrue(bug3.any { it.id == 12 }, "Bug 3: 1-insertion prefix typo 'schoolgg' must match 'schoolgirl uniform'")

        val crossType = index.searchTags("mikoto", limit = 4)
        val crossIds = crossType.map { it.id }.toSet()
        assertTrue(
            crossIds.containsAll(setOf(13, 14, 15, 16)),
            "Cross-type exact collisions (ARTIST/GROUP/CHARACTER/TAG) must all be retained in top-4, got=$crossIds"
        )
    }

    @Test
    fun invalidateDuringInFlightLoadRetriesAndPublishesFreshCorpus() = runTest {
        val staleTag = Tag(101, "stale_tag", 500, TagType.TAG)
        val freshTag = Tag(202, "fresh_tag", 900, TagType.TAG)
        val allById = mapOf(staleTag.id to staleTag, freshTag.id to freshTag)
        val firstLoadEntered = CompletableDeferred<Unit>()
        val allowFirstLoadFinish = CompletableDeferred<Unit>()
        var loadAttempt = 0

        val index = PascalTagSearchIndex(
            loadCorpus = {
                loadAttempt += 1
                if (loadAttempt == 1) {
                    firstLoadEntered.complete(Unit)
                    allowFirstLoadFinish.await()
                    CompactTagCorpus.fromTags(listOf(staleTag))
                } else {
                    CompactTagCorpus.fromTags(listOf(freshTag))
                }
            },
            hydrateTagsByIds = { ids -> ids.mapNotNull { id -> allById[id]?.let { id to it } }.toMap() },
            isNativeAvailable = { false }
        )

        val loadDeferred = async { index.ensureLoaded() }
        firstLoadEntered.await()
        index.invalidate()
        allowFirstLoadFinish.complete(Unit)

        val count = loadDeferred.await()
        assertEquals(1, count)
        assertEquals(2, loadAttempt, "Mid-load invalidate must trigger reload of fresh corpus")
        assertEquals(listOf(freshTag.id), index.searchTags("fresh_tag").map { it.id })
        assertTrue(index.searchTags("stale_tag").isEmpty(), "Stale corpus must not win after mid-load invalidate")
    }

    @Test
    fun hybridFzyRapidFuzzRanksAcronymsSwappedNamesAndPartialRatios() = runTest {
        val byId = sampleTags.associateBy { it.id }
        val index = PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(sampleTags) },
            hydrateTagsByIds = { ids -> ids.mapNotNull { id -> byId[id]?.let { id to it } }.toMap() },
            isNativeAvailable = { false }
        )

        assertEquals(3, index.searchTags("fc").first().id)
        assertEquals(1, index.searchTags("sf").first().id)
        assertEquals(3, index.searchTags("full collor").first().id)
        assertEquals(23, index.searchTags("hatsune miku").first().id)
        assertEquals(24, index.searchTags("witchhat ateler").first().id)
        assertEquals(25, index.searchTags("bluearchive").first().id)
    }
}
