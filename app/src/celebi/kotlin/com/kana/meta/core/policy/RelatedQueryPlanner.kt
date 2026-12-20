package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagType
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.RelatedPlanHandle

object RelatedQueryPlanner {
    const val ONLINE_MMR_LAMBDA = 0.72
    const val SLATE_WINDOW_SIZE = 20
    const val MAX_ANCHOR_CREATOR_PER_SLATE = 3
    const val MAX_OTHER_CREATOR_PER_SLATE = 2

    val MEGA_GENERIC_TAGS: Set<String> = hashSetOf(
        "big breasts",
        "sole female",
        "sole male",
        "nakadashi",
        "group",
        "stockings",
        "blowjob",
        "schoolgirl uniform",
        "full color",
        "anal",
        "defloration",
        "glasses",
        "lolicon",
        "shotacon",
        "ahegao",
        "paizuri",
        "rape",
        "x-ray",
        "femdom"
    )

    data class QueryTier(
        val tierNumber: Int,
        val label: String,
        val query: String,
        val maxPages: Int,
        val sort: SortType = SortType.POPULAR_ALL_TIME,
        val isSeriesTier: Boolean = false,
        val isUnnumberedSeriesProbe: Boolean = false
    )

    data class WeightedTag(
        val tag: Tag,
        val weight: Double
    )

    data class Plan(
        val sourceGalleryId: Int,
        val preferredLanguage: Language,
        val tiers: List<QueryTier>,
        val tagWeights: Map<String, Double>,
        val avoidedTagKeys: Set<String>,
        val anchorNorm: Double = 0.0,
        val anchorArtists: Set<String> = emptySet(),
        val anchorGroups: Set<String> = emptySet(),
        val anchorCreatorKeys: Set<String> = emptySet(),
        val anchorParodies: Set<String> = emptySet(),
        val anchorCharacters: Set<String> = emptySet(),
        val anchorNonMegaTagKeys: Set<String> = emptySet(),
        val crossArtistTaggedTargets: List<Tag> = emptyList(),
        val globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ) {
        @Volatile
        private var cachedScalaHandle: RelatedPlanHandle? = null

        internal fun attachScalaHandle(handle: RelatedPlanHandle): Plan {
            cachedScalaHandle = handle
            return this
        }

        internal val scalaHandle: RelatedPlanHandle
            get() {
                cachedScalaHandle?.let { return it }
                val size = tagWeights.size
                val keys = Array(size) { "" }
                val values = DoubleArray(size)
                var idx = 0
                for ((k, v) in tagWeights) {
                    keys[idx] = k
                    values[idx] = v
                    idx += 1
                }
                val built = DiscoveryFacade.createRelatedPlanHandle(
                    sourceGalleryId,
                    preferredLanguage.ordinal,
                    keys,
                    values,
                    avoidedTagKeys.toTypedArray(),
                    anchorNorm,
                    anchorArtists.toTypedArray(),
                    anchorGroups.toTypedArray(),
                    anchorCreatorKeys.toTypedArray(),
                    anchorParodies.toTypedArray(),
                    anchorCharacters.toTypedArray(),
                    anchorNonMegaTagKeys.toTypedArray()
                )
                cachedScalaHandle = built
                return built
            }
    }

    private fun languageFromOrd(ord: Int): Language = when (ord) {
        0 -> Language.ENGLISH
        1 -> Language.CHINESE
        2 -> Language.JAPANESE
        3 -> Language.ALL
        else -> Language.UNKNOWN
    }

    fun isBoilerplateName(lowerName: String): Boolean =
        DiscoveryFacade.isBoilerplateName(lowerName)

    fun isBoilerplate(tag: Tag?): Boolean {
        if (tag == null) return true
        return DiscoveryFacade.isBoilerplateTag(tag.type.id, tag.name)
    }

    fun tagKey(tag: Tag): String =
        DiscoveryFacade.tagKey(tag.type.id, tag.name)

    fun computeTagWeight(
        tag: Tag?,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Double {
        if (tag == null) return 0.0
        val resolved = GalleryBatchCodec.resolveCount(tag, globalCountLookup)
        return DiscoveryFacade.computeTagWeight(tag.type.id, tag.name, resolved)
    }

    fun canonicalCreatorKey(rawName: String): String =
        DiscoveryFacade.canonicalCreatorKey(rawName)

    fun primaryCreatorKey(tags: Collection<Tag>?): String? {
        if (tags.isNullOrEmpty()) return null
        val (types, names) = GalleryBatchCodec.packFlatTagTypesAndNames(tags)
        return DiscoveryFacade.primaryCreatorKey(types, names)
    }

    fun isAnchorCreator(plan: Plan, tags: Collection<Tag>?): Boolean {
        if (tags.isNullOrEmpty() || plan.anchorCreatorKeys.isEmpty()) return false
        val (types, names) = GalleryBatchCodec.packFlatTagTypesAndNames(tags)
        return DiscoveryFacade.isAnchorCreator(plan.scalaHandle, types, names)
    }

    fun countDistinctCrossArtists(anchor: GalleryDetail, summaries: List<GallerySummary>): Int {
        if (summaries.isEmpty()) return 0
        val batch = GalleryBatchCodec.packAnchorAndSummaries(anchor, summaries)
        return DiscoveryFacade.countDistinctCrossArtists(
            0,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
    }

    fun describeRelationBadge(
        anchor: GalleryDetail?,
        candidate: GallerySummary,
        isSeriesMatch: Boolean = false,
        isOfflineSaved: Boolean = false
    ): String? {
        val (aTypes, aNames) = if (anchor != null) {
            GalleryBatchCodec.packTagListTypesAndNames(anchor.tags)
        } else {
            GalleryBatchCodec.EMPTY_BYTES to GalleryBatchCodec.EMPTY_STRINGS
        }
        val (cTypes, cNames) = GalleryBatchCodec.packTagListTypesAndNames(candidate.tags)
        return DiscoveryFacade.describeRelationBadge(
            anchor != null,
            aTypes,
            aNames,
            cTypes,
            cNames,
            isSeriesMatch,
            isOfflineSaved
        )
    }

    fun buildPlan(
        sourceGalleryId: Int,
        sourceTags: Collection<Tag>?,
        sourceLanguage: Language?,
        userOnlyLanguage: Language?,
        globalAvoidedTags: Collection<Tag>?,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 },
        anchorTitleJapanese: String = "",
        anchorTitlePretty: String = "",
        anchorTitleEnglish: String = "",
        includeSeriesTierZero: Boolean = true
    ): Plan {
        val srcList = when {
            sourceTags == null -> emptyList()
            sourceTags is List<Tag> -> sourceTags
            else -> ArrayList(sourceTags)
        }
        val n = srcList.size
        val srcIds = IntArray(n)
        val srcTypes = ByteArray(n)
        val srcNames = Array(n) { "" }
        val srcRawCounts = IntArray(n)
        val srcResolvedCounts = IntArray(n)
        for (i in 0 until n) {
            val t = srcList[i]
            srcIds[i] = t.id
            srcTypes[i] = t.type.id.toByte()
            srcNames[i] = t.name
            srcRawCounts[i] = t.count
            srcResolvedCounts[i] = GalleryBatchCodec.resolveCount(t, globalCountLookup)
        }
        val (avTypes, avNames) = GalleryBatchCodec.packFlatTagTypesAndNames(globalAvoidedTags)
        val handle = DiscoveryFacade.buildRelatedPlan(
            sourceGalleryId,
            srcIds,
            srcTypes,
            srcNames,
            srcRawCounts,
            srcResolvedCounts,
            (sourceLanguage ?: Language.UNKNOWN).ordinal,
            (userOnlyLanguage ?: Language.UNKNOWN).ordinal,
            avTypes,
            avNames,
            anchorTitleJapanese,
            anchorTitlePretty,
            anchorTitleEnglish,
            includeSeriesTierZero
        )

        val tierDtos = handle.tiers
        val tiers = ArrayList<QueryTier>(tierDtos.size)
        for (i in tierDtos.indices) {
            val td = tierDtos[i]
            tiers.add(
                QueryTier(
                    tierNumber = td.tierNumber,
                    label = td.label,
                    query = td.query,
                    maxPages = td.maxPages,
                    sort = SortType.fromLegacyOrdinal(td.sortOrd),
                    isSeriesTier = td.getIsSeriesTier(),
                    isUnnumberedSeriesProbe = td.getIsUnnumberedSeriesProbe()
                )
            )
        }

        val wKeys = handle.tagWeightKeys
        val wVals = handle.tagWeightValues
        val weightMap = HashMap<String, Double>((wKeys.size * 2).coerceAtLeast(8))
        for (i in wKeys.indices) {
            weightMap[wKeys[i]] = wVals[i]
        }

        val targetDtos = handle.crossArtistTargets
        val targets = ArrayList<Tag>(targetDtos.size)
        for (i in targetDtos.indices) {
            val ct = targetDtos[i]
            val resolvedTag = srcList.getOrNull(ct.sourceTagIndex) ?: Tag(
                id = ct.tagId,
                name = ct.tagName,
                count = ct.tagRawCount,
                type = TagType.fromId(ct.tagTypeId)
            )
            targets.add(resolvedTag)
        }

        return Plan(
            sourceGalleryId = handle.sourceGalleryId,
            preferredLanguage = languageFromOrd(handle.preferredLanguageOrd),
            tiers = tiers,
            tagWeights = weightMap,
            avoidedTagKeys = handle.avoidedTagKeys.toHashSet(),
            anchorNorm = handle.anchorNorm,
            anchorArtists = handle.anchorArtists.toHashSet(),
            anchorGroups = handle.anchorGroups.toHashSet(),
            anchorCreatorKeys = handle.anchorCreatorKeys.toHashSet(),
            anchorParodies = handle.anchorParodies.toHashSet(),
            anchorCharacters = handle.anchorCharacters.toHashSet(),
            anchorNonMegaTagKeys = handle.anchorNonMegaTagKeys.toHashSet(),
            crossArtistTaggedTargets = targets,
            globalCountLookup = globalCountLookup
        ).attachScalaHandle(handle)
    }

    fun hasAvoidedTag(plan: Plan, tags: Collection<Tag>?): Boolean {
        if (tags.isNullOrEmpty() || plan.avoidedTagKeys.isEmpty()) return false
        val (types, names) = GalleryBatchCodec.packFlatTagTypesAndNames(tags)
        return DiscoveryFacade.hasAvoidedTag(plan.scalaHandle, types, names)
    }

    fun isTitleSeriesMatch(
        anchorTitle: String,
        anchorTags: Collection<Tag>?,
        candidateTitle: String,
        candidateTags: Collection<Tag>?
    ): Boolean = SeriesStemPolicy.matchSeriesSiblingTitles(
        anchorTitle = anchorTitle,
        anchorTags = anchorTags,
        candidateTitle = candidateTitle,
        candidateTags = candidateTags
    ).isSeries

    fun passesRelevanceGate(
        plan: Plan,
        candidateTags: Collection<Tag>?,
        isSeriesMatch: Boolean = false,
        isBehavioralSeed: Boolean = false
    ): Boolean {
        if (isSeriesMatch) return true
        val (types, names, counts) = GalleryBatchCodec.packFlatTags(candidateTags, plan.globalCountLookup)
        return DiscoveryFacade.passesRelevanceGate(
            plan.scalaHandle,
            types,
            names,
            counts,
            false,
            isBehavioralSeed
        )
    }

    fun scoreCandidate(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        isBehavioralSeed: Boolean = false
    ): Double {
        val (types, names, counts) = GalleryBatchCodec.packFlatTags(candidateTags, plan.globalCountLookup)
        return DiscoveryFacade.scoreCandidate(
            plan.scalaHandle,
            (candidateLanguage ?: Language.UNKNOWN).ordinal,
            types,
            names,
            counts,
            isBehavioralSeed
        )
    }

    fun <T> rerankWithMmr(
        plan: Plan,
        candidates: List<T>,
        seriesPredicate: (T) -> Boolean = { false },
        lambda: Double = ONLINE_MMR_LAMBDA,
        mmrWindow: Int = 96,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?,
        isBehavioralSeedOf: (T) -> Boolean = { false }
    ): List<T> {
        if (candidates.isEmpty()) return candidates
        val n = candidates.size
        val seriesFlags = BooleanArray(n) { seriesPredicate(candidates[it]) }
        val seedFlags = BooleanArray(n) { isBehavioralSeedOf(candidates[it]) }
        val batch = GalleryBatchCodec.packGenericCandidates(
            candidates = candidates,
            idOf = { 0 },
            languageOf = languageOf,
            tagsOf = tagsOf,
            globalCountLookup = plan.globalCountLookup
        )
        val indices = DiscoveryFacade.rerankWithMmr(
            plan.scalaHandle,
            seriesFlags,
            seedFlags,
            lambda,
            mmrWindow,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        val out = ArrayList<T>(indices.size)
        for (idx in indices) {
            out.add(candidates[idx])
        }
        return out
    }

    fun <T> filterAndRankCandidates(
        plan: Plan,
        candidates: List<T>,
        seenIds: MutableSet<Int>,
        removeAvoided: Boolean,
        idOf: (T) -> Int,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?,
        enforceRelevanceGate: Boolean = true,
        isSeriesOf: (T) -> Boolean = { false },
        isBehavioralSeedOf: (T) -> Boolean = { false }
    ): List<T> {
        if (candidates.isEmpty()) return emptyList()
        val n = candidates.size
        val seriesFlags = BooleanArray(n) { isSeriesOf(candidates[it]) }
        val seedFlags = BooleanArray(n) { isBehavioralSeedOf(candidates[it]) }
        val batch = GalleryBatchCodec.packGenericCandidates(
            candidates = candidates,
            idOf = idOf,
            languageOf = languageOf,
            tagsOf = tagsOf,
            globalCountLookup = plan.globalCountLookup
        )
        val indices = DiscoveryFacade.filterAndRankCandidates(
            plan.scalaHandle,
            seenIds.toIntArray(),
            removeAvoided,
            enforceRelevanceGate,
            seriesFlags,
            seedFlags,
            batch.ids,
            batch.folderPaths,
            batch.langOrdinals,
            batch.pageCounts,
            batch.isLocalFlags,
            batch.titleJp,
            batch.titlePretty,
            batch.titleEn,
            batch.fallbackTitle,
            batch.tagOffsets,
            batch.tagIds,
            batch.tagTypeIds,
            batch.tagNames,
            batch.tagResolvedCounts,
            batch.rawTagOffsets,
            batch.rawTagIds
        )
        val out = ArrayList<T>(indices.size)
        for (idx in indices) {
            val item = candidates[idx]
            seenIds.add(idOf(item))
            out.add(item)
        }
        return out
    }
}
