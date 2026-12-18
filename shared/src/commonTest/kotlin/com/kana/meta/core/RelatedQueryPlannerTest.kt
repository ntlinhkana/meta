package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.RelatedQueryPlanner
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class RelatedQueryPlannerTest {

    @Test
    fun boilerplateTagsAreFilteredAndOriginalParodyHasZeroWeight() {
        assertTrue(RelatedQueryPlanner.isBoilerplate(Tag(1, "translated", 100000, TagType.TAG)))
        assertTrue(RelatedQueryPlanner.isBoilerplate(Tag(2, "sole female", 200000, TagType.TAG)))
        assertTrue(RelatedQueryPlanner.isBoilerplate(Tag(3, "english", 50000, TagType.LANGUAGE)))
        assertEquals(0.0, RelatedQueryPlanner.computeTagWeight(Tag(4, "original", 90000, TagType.PARODY)), 0.0001)
        assertTrue(RelatedQueryPlanner.computeTagWeight(Tag(5, "touhou project", 12000, TagType.PARODY)) > 0.0)
    }

    @Test
    fun buildPlan_producesMultiTierCascadeWithAvoidedTagsAndLanguage() {
        val sourceTags = listOf(
            Tag(10, "touhou project", 15000, TagType.PARODY),
            Tag(11, "reimu hakurei", 3000, TagType.CHARACTER),
            Tag(12, "rare artist", 40, TagType.ARTIST),
            Tag(13, "yuri", 34000, TagType.TAG),
            Tag(14, "wholesome", 4000, TagType.TAG),
            Tag(15, "full color", 80000, TagType.TAG),
            Tag(16, "sole female", 200000, TagType.TAG)
        )
        val avoided = listOf(Tag(99, "guro", 5507, TagType.TAG, TagStatus.AVOIDED))

        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = 555,
            sourceTags = sourceTags,
            sourceLanguage = Language.ENGLISH,
            userOnlyLanguage = Language.ALL,
            globalAvoidedTags = avoided
        )

        assertTrue(plan.tiers.size >= 5)
        assertEquals(1, plan.tiers.first().tierNumber)
        assertTrue(plan.tiers.first().query.contains("-tag:\"guro\""))
        assertTrue(plan.tiers.first().query.contains("language:\"english\""))
        assertTrue(plan.tiers.any { it.label.startsWith("All languages") })
    }

    @Test
    fun filterAndRank_excludesSourceSeenAndAvoidedAndRanksByOverlap() {
        val rareTag = Tag(14, "wholesome", 400, TagType.TAG)
        val avoidedTag = Tag(99, "guro", 5507, TagType.TAG, TagStatus.AVOIDED)
        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = 100,
            sourceTags = listOf(rareTag, Tag(12, "artist a", 50, TagType.ARTIST)),
            sourceLanguage = Language.ENGLISH,
            userOnlyLanguage = Language.ENGLISH,
            globalAvoidedTags = listOf(avoidedTag)
        )

        data class Cand(val id: Int, val lang: Language, val tags: List<Tag>)
        val gatedRanked = RelatedQueryPlanner.filterAndRankCandidates(
            plan = plan,
            candidates = listOf(
                Cand(100, Language.ENGLISH, listOf(rareTag)),
                Cand(101, Language.ENGLISH, listOf(rareTag)),
                Cand(102, Language.ENGLISH, listOf(rareTag, avoidedTag)),
                Cand(103, Language.JAPANESE, emptyList()),
                Cand(104, Language.ENGLISH, listOf(rareTag))
            ),
            seenIds = hashSetOf(101),
            removeAvoided = true,
            idOf = { it.id },
            languageOf = { it.lang },
            tagsOf = { it.tags },
            enforceRelevanceGate = true
        )
        assertEquals(listOf(104), gatedRanked.map { it.id })

        val seen = hashSetOf(101)
        val ranked = RelatedQueryPlanner.filterAndRankCandidates(
            plan = plan,
            candidates = listOf(
                Cand(100, Language.ENGLISH, listOf(rareTag)),
                Cand(101, Language.ENGLISH, listOf(rareTag)),
                Cand(102, Language.ENGLISH, listOf(rareTag, avoidedTag)),
                Cand(103, Language.JAPANESE, emptyList()),
                Cand(104, Language.ENGLISH, listOf(rareTag))
            ),
            seenIds = seen,
            removeAvoided = true,
            idOf = { it.id },
            languageOf = { it.lang },
            tagsOf = { it.tags },
            enforceRelevanceGate = false
        )

        assertEquals(listOf(104, 103), ranked.map { it.id })
        assertFalse(102 in seen)
    }
}
