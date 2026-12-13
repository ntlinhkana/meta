package com.kana.meta.core

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalTagSearchIndex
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
        Tag(8, "colorized", 1200, TagType.TAG)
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
}
