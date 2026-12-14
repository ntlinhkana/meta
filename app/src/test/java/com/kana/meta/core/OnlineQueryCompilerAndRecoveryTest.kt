package com.kana.meta.core

import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.PascalTagSearchIndex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineQueryCompilerAndRecoveryTest {

    private fun buildLiveAlignedTagIndex(): PascalTagSearchIndex {
        val tags = listOf(
            Tag(100, "shindol", 450, TagType.ARTIST),
            Tag(101, "rumiko takahashi", 80, TagType.ARTIST),
            Tag(200, "studio wallaby", 522, TagType.GROUP),
            Tag(201, "circle beta", 55, TagType.GROUP),
            Tag(300, "re zero kara hajimeru isekai seikatsu", 765, TagType.PARODY),
            Tag(301, "witch hat atelier", 310, TagType.PARODY),
            Tag(400, "miku hatsune", 620, TagType.CHARACTER),
            Tag(401, "rem", 1_900, TagType.CHARACTER),
            Tag(500, "doujinshi", 526_213, TagType.CATEGORY),
            Tag(501, "manga", 128_000, TagType.CATEGORY),
            Tag(502, "artistcg", 0, TagType.CATEGORY),
            Tag(503, "western", 0, TagType.CATEGORY),
            Tag(600, "english", 200_000, TagType.LANGUAGE),
            Tag(601, "japanese", 250_000, TagType.LANGUAGE),
            Tag(700, "full color", 42_000, TagType.TAG),
            Tag(701, "sole female", 180_000, TagType.TAG),
            Tag(702, "artistcg", 803, TagType.TAG),
            Tag(703, "western", 108, TagType.TAG),
            Tag(704, "yaoi", 24_000, TagType.TAG)
        )
        return PascalTagSearchIndex(
            loadCorpus = { CompactTagCorpus.fromTags(tags) },
            hydrateTagsByIds = { ids -> tags.filter { it.id in ids }.associateBy { it.id } },
            isNativeAvailable = { false }
        )
    }

    @Test
    fun parseActiveSearchToken_handlesAllShorthandsNegationAndIgnoresCodesAndRanges() {
        assertNull(OnlineQueryCompiler.parseActiveSearchToken("177013"))
        assertNull(OnlineQueryCompiler.parseActiveSearchToken("#691551"))
        assertNull(OnlineQueryCompiler.parseActiveSearchToken("pages:>=20"))
        assertNull(OnlineQueryCompiler.parseActiveSearchToken("uploaded:<=7d"))

        val artist = OnlineQueryCompiler.parseActiveSearchToken("a:shindlo")
        assertNotNull(artist)
        assertEquals(TagType.ARTIST, artist!!.explicitType)
        assertEquals("shindlo", artist.term)
        assertFalse(artist.excluded)

        val groupMulti = OnlineQueryCompiler.parseActiveSearchToken("g:studio wallaby")
        assertNotNull(groupMulti)
        assertEquals(TagType.GROUP, groupMulti!!.explicitType)
        assertEquals("studio wallaby", groupMulti.term)
        assertEquals("g:studio wallaby", groupMulti.span.term)

        val negChar = OnlineQueryCompiler.parseActiveSearchToken("category:doujinshi -ch:hatsune miku")
        assertNotNull(negChar)
        assertEquals(TagType.CHARACTER, negChar!!.explicitType)
        assertTrue(negChar.excluded)
        assertEquals("hatsune miku", negChar.term)

        val bareNeg = OnlineQueryCompiler.parseActiveSearchToken("doujinshi -yaoi")
        assertNotNull(bareNeg)
        assertNull(bareNeg!!.explicitType)
        assertTrue(bareNeg.excluded)
        assertEquals("yaoi", bareNeg.term)

        val parody = OnlineQueryCompiler.parseActiveSearchToken("p:re zero")
        assertEquals(TagType.PARODY, parody?.explicitType)
        assertEquals("re zero", parody?.term)

        val lang = OnlineQueryCompiler.parseActiveSearchToken("l:english")
        assertEquals(TagType.LANGUAGE, lang?.explicitType)

        val tag = OnlineQueryCompiler.parseActiveSearchToken("t:full collor")
        assertEquals(TagType.TAG, tag?.explicitType)
        assertEquals("full collor", tag?.term)
    }

    @Test
    fun formatTagForApiV2_quotesEntitiesAndSafeguardsDeadZeroCountCategories() {
        assertEquals("""artist:"shindol"""", OnlineQueryCompiler.formatTagForApiV2(Tag(100, "shindol", 450, TagType.ARTIST)))
        assertEquals("""group:"studio wallaby"""", OnlineQueryCompiler.formatTagForApiV2(Tag(200, "studio wallaby", 522, TagType.GROUP)))
        assertEquals("""-group:"studio wallaby"""", OnlineQueryCompiler.formatTagForApiV2(Tag(200, "studio wallaby", 522, TagType.GROUP), excluded = true))
        assertEquals("""character:"miku hatsune"""", OnlineQueryCompiler.formatTagForApiV2(Tag(400, "miku hatsune", 620, TagType.CHARACTER)))
        assertEquals("category:doujinshi", OnlineQueryCompiler.formatTagForApiV2(Tag(500, "doujinshi", 526_213, TagType.CATEGORY)))
        assertEquals("-category:manga", OnlineQueryCompiler.formatTagForApiV2(Tag(501, "manga", 128_000, TagType.CATEGORY), excluded = true))
        assertEquals("language:english", OnlineQueryCompiler.formatTagForApiV2(Tag(600, "english", 200_000, TagType.LANGUAGE)))
        assertEquals("""tag:"full color"""", OnlineQueryCompiler.formatTagForApiV2(Tag(700, "full color", 42_000, TagType.TAG)))
        assertEquals("""tag:"artistcg"""", OnlineQueryCompiler.formatTagForApiV2(Tag(502, "artistcg", 0, TagType.CATEGORY)))
        assertEquals("""tag:"western"""", OnlineQueryCompiler.formatTagForApiV2(Tag(503, "western", 0, TagType.CATEGORY)))
    }

    @Test
    fun searchTypedSuggestions_enforcesMinCountAndFallsBackFromZeroCountCategories() = runBlocking {
        val index = buildLiveAlignedTagIndex()

        val unprefixedArtistCg = OnlineQueryCompiler.searchTypedSuggestions("artistcg", index)
        assertTrue(unprefixedArtistCg.isNotEmpty())
        assertEquals(TagType.TAG, unprefixedArtistCg.first().tag.type)
        assertEquals(702, unprefixedArtistCg.first().tag.id)
        assertTrue(unprefixedArtistCg.none { it.tag.count == 0 })

        val catArtistCg = OnlineQueryCompiler.searchTypedSuggestions("cat:artistcg", index)
        assertTrue(catArtistCg.isNotEmpty())
        assertEquals(TagType.TAG, catArtistCg.first().tag.type)
        assertEquals("artistcg", catArtistCg.first().tag.name)
        assertEquals("""tag:"artistcg"""", OnlineQueryCompiler.formatTagForApiV2(catArtistCg.first().tag))

        val catWestern = OnlineQueryCompiler.searchTypedSuggestions("category:western", index)
        assertTrue(catWestern.isNotEmpty())
        assertEquals(TagType.TAG, catWestern.first().tag.type)
        assertEquals("western", catWestern.first().tag.name)

        val catDoujinshi = OnlineQueryCompiler.searchTypedSuggestions("cat:doujinshi", index)
        assertTrue(catDoujinshi.isNotEmpty())
        assertEquals(TagType.CATEGORY, catDoujinshi.first().tag.type)
        assertEquals("category:doujinshi", OnlineQueryCompiler.formatTagForApiV2(catDoujinshi.first().tag))

        val swappedChar = OnlineQueryCompiler.searchTypedSuggestions("ch:hatsune miku", index)
        assertTrue(swappedChar.isNotEmpty())
        assertEquals("miku hatsune", swappedChar.first().tag.name)
        assertEquals(TagType.CHARACTER, swappedChar.first().tag.type)
        assertFalse(swappedChar.first().excluded)

        val negatedTag = OnlineQueryCompiler.searchTypedSuggestions("-t:full collor", index)
        assertTrue(negatedTag.isNotEmpty())
        assertEquals("full color", negatedTag.first().tag.name)
        assertTrue(negatedTag.first().excluded)
    }

    @Test
    fun buildZeroResultRecovery_synthesizesCombinedQueryAndPreservesUnknownFreeText() = runBlocking {
        val index = buildLiveAlignedTagIndex()

        val combined = OnlineQueryCompiler.buildZeroResultRecovery("shindlo doujinshi full collor", index)
        assertNotNull(combined.combinedQuery)
        assertEquals(
            """artist:"shindol" category:doujinshi tag:"full color"""",
            combined.combinedQuery!!.compiledQuery
        )
        assertTrue(combined.suggestedTags.any { it.name == "shindol" })
        assertTrue(combined.suggestedTags.any { it.name == "full color" })

        val mixedWithTitle = OnlineQueryCompiler.buildZeroResultRecovery("metamorphosis shindlo", index)
        assertNotNull(mixedWithTitle.combinedQuery)
        assertEquals("""metamorphosis artist:"shindol"""", mixedWithTitle.combinedQuery!!.compiledQuery)

        val swappedChar = OnlineQueryCompiler.buildZeroResultRecovery("""character:"hatsune miku"""", index)
        assertNotNull(swappedChar.combinedQuery)
        assertEquals("""character:"miku hatsune"""", swappedChar.combinedQuery!!.compiledQuery)

        val reZeroParody = OnlineQueryCompiler.buildZeroResultRecovery("""parody:"re:zero"""", index)
        assertNotNull(reZeroParody.combinedQuery)
        assertEquals(
            """parody:"re zero kara hajimeru isekai seikatsu"""",
            reZeroParody.combinedQuery!!.compiledQuery
        )

        val deadCat = OnlineQueryCompiler.buildZeroResultRecovery("cat:artistcg", index)
        assertNotNull(deadCat.combinedQuery)
        assertEquals("""tag:"artistcg"""", deadCat.combinedQuery!!.compiledQuery)

        val withNegAndRange = OnlineQueryCompiler.buildZeroResultRecovery("""artist:"shindlo" -g:wallaby pages:>=20""", index)
        assertNotNull(withNegAndRange.combinedQuery)
        assertEquals(
            """artist:"shindol" -group:"studio wallaby" pages:>=20""",
            withNegAndRange.combinedQuery!!.compiledQuery
        )

        val codeOnly = OnlineQueryCompiler.buildZeroResultRecovery("177013", index)
        assertNull(codeOnly.combinedQuery)
        assertTrue(codeOnly.suggestedTags.isEmpty())
    }

    @Test
    fun manageTagsQualifierAndNormalizeExplicitQualifiers_workCleanly() {
        assertEquals(TagType.GROUP to "wallaby", OnlineQueryCompiler.parseManageTagsQualifier("g:wallaby"))
        assertEquals(TagType.CHARACTER to "miku hatsune", OnlineQueryCompiler.parseManageTagsQualifier("""ch:"miku hatsune""""))
        assertEquals(null to "plain tag", OnlineQueryCompiler.parseManageTagsQualifier("plain tag"))

        assertEquals(
            """group:"studio wallaby" tag:"artistcg" category:doujinshi metamorphosis""",
            OnlineQueryCompiler.normalizeExplicitQualifiers("""g:"studio wallaby" cat:artistcg cat:doujinshi metamorphosis""")
        )
        assertEquals("526k", OnlineQueryCompiler.formatCompactCount(526_213))
        assertEquals("1.9k", OnlineQueryCompiler.formatCompactCount(1_900))
        assertEquals("803", OnlineQueryCompiler.formatCompactCount(803))
        assertEquals("", OnlineQueryCompiler.formatCompactCount(0))
    }
}
