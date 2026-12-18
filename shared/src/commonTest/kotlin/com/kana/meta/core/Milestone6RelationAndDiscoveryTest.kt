package com.kana.meta.core

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.SeriesStemPolicy
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.core.policy.WorkRelationKind
import com.kana.meta.data.sync.OtherVersionsRepository
import com.kana.meta.data.sync.RelatedBlendedRepository
import com.kana.meta.data.tags.OfflineSimilarityEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone6RelationAndDiscoveryTest {

    private fun makeDetail(
        id: Int,
        titlePretty: String,
        titleJapanese: String = "",
        titleEnglish: String = titlePretty,
        language: Language = Language.ENGLISH,
        pageCount: Int = 24,
        artist: String = "alice",
        parody: String? = "original",
        tags: List<String> = listOf("maid", "stockings")
    ): GalleryDetail {
        val all = ArrayList<Tag>()
        if (artist.isNotBlank()) all.add(Tag(1000 + artist.hashCode().and(0xFFF), artist, 30, TagType.ARTIST))
        if (!parody.isNullOrBlank()) all.add(Tag(2000 + parody.hashCode().and(0xFFF), parody, 500, TagType.PARODY))
        tags.forEachIndexed { idx, t ->
            all.add(Tag(3000 + idx + t.hashCode().and(0xFFF), t, 1200, TagType.TAG))
        }
        return GalleryDetail(
            id = id,
            mediaId = id * 10,
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            titleJapanese = titleJapanese,
            favoriteCount = 100,
            uploadDateMillis = 0L,
            pageCount = pageCount,
            coverUrl = "https://t.nhentai.net/galleries/${id * 10}/cover.jpg",
            thumbnailUrl = "https://t.nhentai.net/galleries/${id * 10}/thumb.jpg",
            pages = emptyList(),
            tags = TagList.fromFlatList(all),
            language = language
        )
    }

    private fun makeSummary(
        id: Int,
        titlePretty: String,
        titleJapanese: String = "",
        titleEnglish: String = titlePretty,
        language: Language = Language.ENGLISH,
        pageCount: Int = 24,
        artist: String = "alice",
        parody: String? = "original",
        tags: List<String> = listOf("maid", "stockings")
    ): GallerySummary {
        val d = makeDetail(id, titlePretty, titleJapanese, titleEnglish, language, pageCount, artist, parody, tags)
        return GallerySummary(
            id = id,
            mediaId = d.mediaId,
            title = titlePretty,
            thumbnailUrl = d.thumbnailUrl,
            titleEnglish = titleEnglish,
            titleJapanese = titleJapanese,
            titlePretty = titlePretty,
            language = language,
            pageCount = pageCount,
            tags = d.tags
        )
    }

    @Test
    fun seriesStemPolicy_extractsProloguesCjkQuotesSubtitlesAndGe2PartMarkers() {
        val ep0Jp = SeriesStemPolicy.extractSeriesStemAndPart("「秘密の部屋」 序章 [中国翻訳]")
        assertEquals(0, ep0Jp.partNumber)
        assertTrue(ep0Jp.seriesStem.contains("秘密の部屋"))

        val part2Ch = SeriesStemPolicy.extractSeriesStemAndPart("『放課後の教室』 中篇 (DL版)")
        val part3Ch = SeriesStemPolicy.extractSeriesStemAndPart("『放課後の教室』 後編")
        assertEquals(2, part2Ch.resolvePartNumber(clusterHasThreePartSignal = true))
        assertEquals(3, part3Ch.resolvePartNumber(clusterHasThreePartSignal = true))
        assertEquals(2, part3Ch.resolvePartNumber(clusterHasThreePartSignal = false))

        val sub1 = SeriesStemPolicy.extractSeriesStemAndPart("Night Cafe - After Hours 2")
        assertEquals(2, sub1.partNumber)
        assertEquals("night cafe", sub1.baseStemBeforeSubtitle)

        val anchorDet = makeDetail(1, "Night Cafe - Morning Shift 1")
        val candSum = makeSummary(2, "Night Cafe - After Hours 2")
        val matched = SeriesStemPolicy.matchSeriesSibling(anchorDet, candSum)
        assertTrue(matched.isSeries)
        assertEquals(2, matched.candidatePart)
    }

    @Test
    fun workRelationClassifier_separatesEditionsFromSeriesAndUnrelatedBySameArtist() {
        val anchor = makeDetail(
            id = 1001,
            titlePretty = "Winter Lantern 1",
            titleJapanese = "冬のランタン 前編",
            language = Language.JAPANESE,
            pageCount = 30,
            artist = "hanako",
            tags = listOf("kimono", "shrine", "wholesome")
        )
        val cnEdition = makeSummary(
            id = 1002,
            titlePretty = "Winter Lantern 1",
            titleJapanese = "冬のランタン 前編 [中国翻訳]",
            language = Language.CHINESE,
            pageCount = 30,
            artist = "hanako",
            tags = listOf("kimono", "shrine", "wholesome")
        )
        val enPart2 = makeSummary(
            id = 1003,
            titlePretty = "Winter Lantern 2",
            titleJapanese = "冬のランタン 後編",
            language = Language.ENGLISH,
            pageCount = 32,
            artist = "hanako",
            tags = listOf("kimono", "shrine", "wholesome")
        )
        val unrelatedSameArtist = makeSummary(
            id = 1004,
            titlePretty = "Cyberpunk Garage",
            titleJapanese = "電脳ガレージ",
            language = Language.JAPANESE,
            pageCount = 28,
            artist = "hanako",
            tags = listOf("mecha", "bodysuit")
        )

        val classified = WorkRelationClassifier.classifyPool(
            anchor = anchor,
            candidates = listOf(cnEdition, enPart2, unrelatedSameArtist),
            summaryOf = { it }
        )
        assertEquals(listOf(1002), classified.sameWorkEditions.map { it.summary.id })
        assertEquals(listOf(1003), classified.seriesSiblings.map { it.summary.id })
        assertEquals(listOf(1004), classified.distinctWorks.map { it.summary.id })
    }

    @Test
    fun relatedQueryPlanner_enforcesHardPer20SlateCreatorCapsWithCrossArtistDiversity() {
        val anchorTags = listOf(
            Tag(1, "creator zero", 25, TagType.ARTIST),
            Tag(2, "kimono", 800, TagType.TAG),
            Tag(3, "glasses", 900, TagType.TAG),
            Tag(4, "sole female", 250000, TagType.TAG)
        )
        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = 5000,
            sourceTags = anchorTags,
            sourceLanguage = Language.ENGLISH,
            userOnlyLanguage = Language.ALL,
            globalAvoidedTags = emptyList(),
            includeSeriesTierZero = false
        )

        assertTrue(plan.tiers.none { it.query.contains("sole female") })

        val candidates = ArrayList<GallerySummary>(24)
        for (i in 1..6) {
            candidates.add(
                makeSummary(
                    id = 6000 + i,
                    titlePretty = "Anchor Artist Work $i",
                    artist = "creator zero",
                    tags = listOf("kimono", "glasses")
                )
            )
        }
        for (artistIdx in 1..5) {
            for (copy in 1..4) {
                candidates.add(
                    makeSummary(
                        id = 7000 + artistIdx * 10 + copy,
                        titlePretty = "Other Work ${artistIdx}_$copy",
                        artist = "artist_$artistIdx",
                        tags = listOf("kimono", "glasses")
                    )
                )
            }
        }

        val ranked = RelatedQueryPlanner.rerankWithMmr(
            plan = plan,
            candidates = candidates,
            seriesPredicate = { false },
            lambda = RelatedQueryPlanner.ONLINE_MMR_LAMBDA,
            mmrWindow = 96,
            languageOf = { it.language },
            tagsOf = { it.tags.allTags },
            isBehavioralSeedOf = { false }
        )

        val firstSlate = ranked.take(RelatedQueryPlanner.SLATE_WINDOW_SIZE)
        val countsByCreator = HashMap<String, Int>()
        for (item in firstSlate) {
            val creator = item.authorDisplay.orEmpty().lowercase()
            countsByCreator[creator] = (countsByCreator[creator] ?: 0) + 1
        }
        assertTrue((countsByCreator["creator zero"] ?: 0) <= RelatedQueryPlanner.MAX_ANCHOR_CREATOR_PER_SLATE)
        for (artistIdx in 1..5) {
            assertTrue((countsByCreator["artist_$artistIdx"] ?: 0) <= RelatedQueryPlanner.MAX_OTHER_CREATOR_PER_SLATE)
        }
    }

    @Test
    fun offlineSimilarityAndBlendedSeries_deduplicateEditionsAndSortPartsAscending() {
        val anchor = makeDetail(
            id = 2001,
            titlePretty = "Moonlit Inn Part 1",
            titleJapanese = "月夜の宿 1",
            language = Language.ENGLISH,
            pageCount = 24,
            artist = "tsukimi",
            tags = listOf("yukata", "romance")
        )
        fun makeLocalItem(
            id: Int,
            folderPath: String,
            folderName: String,
            titlePretty: String,
            titleJapanese: String,
            language: Language,
            pageCount: Int,
            artist: String,
            tags: List<String>
        ): LocalGalleryItem {
            val d = makeDetail(
                id = id,
                titlePretty = titlePretty,
                titleJapanese = titleJapanese,
                language = language,
                pageCount = pageCount,
                artist = artist,
                tags = tags
            )
            return LocalGalleryItem(
                id = id,
                folderPath = folderPath,
                folderName = folderName,
                title = titlePretty,
                coverFilePath = "$folderPath/001.jpg",
                pageFiles = emptyList(),
                uploadDateMillis = 0L,
                lastModifiedMillis = 1000L,
                favoriteCount = 0,
                tags = d.tags,
                language = language,
                hasNomediaMetadata = true,
                detail = d,
                sortTitle = titlePretty,
                sortDateMillis = 1000L,
                sortPageCount = pageCount,
                sortArtist = artist,
                sortGroup = ""
            )
        }
        val localItems = listOf(
            makeLocalItem(
                id = 2002,
                folderPath = "/dl/2002",
                folderName = "Moonlit_2_EN",
                titlePretty = "Moonlit Inn Part 2",
                titleJapanese = "月夜の宿 2",
                language = Language.ENGLISH,
                pageCount = 26,
                artist = "tsukimi",
                tags = listOf("yukata", "romance")
            ),
            makeLocalItem(
                id = 2003,
                folderPath = "/dl/2003",
                folderName = "Moonlit_2_CN",
                titlePretty = "Moonlit Inn Part 2 [Chinese]",
                titleJapanese = "月夜の宿 2 [中国翻訳]",
                language = Language.CHINESE,
                pageCount = 26,
                artist = "tsukimi",
                tags = listOf("yukata", "romance")
            ),
            makeLocalItem(
                id = 2004,
                folderPath = "/dl/2004",
                folderName = "Hot_Springs_Similar",
                titlePretty = "Hot Springs Vacation",
                titleJapanese = "",
                language = Language.ENGLISH,
                pageCount = 22,
                artist = "other_creator",
                tags = listOf("yukata", "romance")
            )
        )

        val recs = OfflineSimilarityEngine.recommendNativeOrFallback(
            corpusId = 0,
            anchorDetail = anchor,
            localItems = localItems,
            localLookup = emptyMap(),
            preferredTitle = TitleType.PRETTY,
            maxSeries = 12,
            maxSimilar = 12,
            allowNative = false
        )
        assertTrue(recs.seriesInLibrary.any { it.id == 2002 })
        assertTrue(recs.similarInLibrary.any { it.id == 2004 })

        val otherVersions = OtherVersionsRepository.verifyAndRankCandidates(
            anchor = anchor,
            candidates = listOf(
                makeSummary(
                    id = 2005,
                    titlePretty = "Moonlit Inn Part 1 [Uncensored]",
                    titleJapanese = "月夜の宿 1",
                    language = Language.JAPANESE,
                    pageCount = 24,
                    artist = "tsukimi",
                    tags = listOf("yukata", "romance", "uncensored")
                )
            ),
            localById = emptyMap(),
            titleType = TitleType.PRETTY
        )
        assertEquals(1, otherVersions.size)
        assertTrue(otherVersions.first().badges.contains("Uncensored"))

        val plan = RelatedQueryPlanner.buildPlan(
            sourceGalleryId = anchor.id,
            sourceTags = anchor.tags.allTags,
            sourceLanguage = anchor.language,
            userOnlyLanguage = Language.ENGLISH,
            globalAvoidedTags = emptyList()
        )
        val orderedSeries = RelatedBlendedRepository.orderAndDeduplicateSeries(
            anchor = anchor,
            rawCandidates = listOf(
                localItems[0].toSummary() to true,
                localItems[1].toSummary() to true,
                makeSummary(
                    id = 2000,
                    titlePretty = "Moonlit Inn Prologue",
                    titleJapanese = "月夜の宿 序章",
                    language = Language.ENGLISH,
                    pageCount = 12,
                    artist = "tsukimi",
                    tags = listOf("yukata", "romance")
                ) to false
            ),
            feedLanguage = Language.ENGLISH,
            plan = plan,
            removeAvoided = true,
            titleType = TitleType.PRETTY
        )
        assertEquals(listOf("Prologue", "Part 2"), orderedSeries.map { it.relationBadge })
    }
}
