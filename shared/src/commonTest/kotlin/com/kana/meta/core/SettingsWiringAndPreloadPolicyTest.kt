package com.kana.meta.core

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.ChapterPreloadPlanner
import com.kana.meta.core.policy.TagFilterPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsWiringAndPreloadPolicyTest {

    @Test
    fun clickedTagQueryRespectsIgnoreOtherTagsOnClickSetting() {
        val clicked = Tag(10, "full color", 5000, TagType.TAG, TagStatus.DEFAULT)
        val included = Tag(20, "sole female", 9000, TagType.TAG, TagStatus.ACCEPTED)
        val avoided = Tag(30, "netorare", 4000, TagType.TAG, TagStatus.AVOIDED)

        val isolated = TagFilterPolicy.buildClickedTagQuery(
            clickedTag = clicked,
            ignoreOtherTags = true,
            globalFilteredTags = listOf(included, avoided),
            feedLanguage = Language.ENGLISH
        )
        assertEquals("tag:\"full color\"", isolated)

        val combined = TagFilterPolicy.buildClickedTagQuery(
            clickedTag = clicked,
            ignoreOtherTags = false,
            globalFilteredTags = listOf(included, avoided),
            feedLanguage = Language.ENGLISH
        )
        assertTrue(combined.contains("tag:\"full color\""))
        assertTrue(combined.contains("tag:\"sole female\""))
        assertTrue(combined.contains("-tag:\"netorare\""))
        assertTrue(combined.contains("language:\"english\""))

        val clickedLang = Tag(12227, "japanese", 50000, TagType.LANGUAGE, TagStatus.DEFAULT)
        val langCombined = TagFilterPolicy.buildClickedTagQuery(
            clickedTag = clickedLang,
            ignoreOtherTags = false,
            globalFilteredTags = listOf(avoided),
            feedLanguage = Language.ENGLISH
        )
        assertTrue(langCombined.contains("language:\"japanese\""))
        assertFalse(langCombined.contains("language:\"english\""))
    }

    @Test
    fun exactTagMatchFiltersOutMidWordAndFuzzyHitsAndRanksExactFirst() {
        val candidates = listOf(
            Tag(1, "schoolgirl uniform", 1000, TagType.TAG),
            Tag(2, "after school", 900, TagType.TAG),
            Tag(3, "school", 800, TagType.TAG),
            Tag(4, "shcool", 700, TagType.TAG),
            Tag(5, "school swimsuit", 600, TagType.TAG)
        )
        val filtered = TagFilterPolicy.filterExactOrPrefix(candidates, "school")
        assertEquals(listOf("school", "schoolgirl uniform", "school swimsuit"), filtered.map { it.name })
    }

    @Test
    fun chapterPreloadPlannerRespectsOffscreenLimitTier1Window() {
        val plan = ChapterPreloadPlanner.buildPlan(
            totalPages = 20,
            currentPageOneBased = 5,
            completedDiskPages = emptySet(),
            isLocal = false,
            tier1Ahead = 3
        )
        assertEquals(listOf(5, 6, 7, 8, 4), plan.tier1HotPages)
        assertEquals(9, plan.tier2SweepPages.first())
    }
}
