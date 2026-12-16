package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType
import java.util.EnumMap
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

object RelatedQueryPlanner {
    private const val GLOBAL_CORPUS_DOCS = 580_000.0
    private const val UNKNOWN_TAG_COUNT_FALLBACK = 1_500
    private const val MAX_AVOIDED_QUERY_TAGS = 12
    private const val LANGUAGE_MATCH_BONUS = 0.04
    private const val SAME_ARTIST_BONUS = 0.08
    private const val SAME_GROUP_BONUS = 0.05
    private const val SAME_PARODY_BONUS = 0.04
    const val ONLINE_MMR_LAMBDA = 0.72
    private const val MAX_SAME_ARTIST_SOFT_CAP = 4

    private val WEIGHTED_TAG_COMPARATOR = Comparator<WeightedTag> { a, b ->
        val cmp = b.weight.compareTo(a.weight)
        if (cmp != 0) cmp else a.tag.count.compareTo(b.tag.count)
    }

    private val BOILERPLATE_STOP_LIST: Set<String> = hashSetOf(
        "translated",
        "english",
        "japanese",
        "chinese",
        "doujinshi",
        "manga",
        "misc",
        "artistcg",
        "gamecg",
        "imageset",
        "western",
        "non-h",
        "mosaic censorship",
        "full censorship",
        "uncensored",
        "sole female",
        "sole male",
        "digital",
        "tankoubon",
        "rewrite",
        "multi-work series",
        "story arc",
        "incomplete",
        "sample",
        "replaced"
    )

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
        val isSeriesTier: Boolean = false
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
        val anchorParodies: Set<String> = emptySet(),
        val anchorCharacters: Set<String> = emptySet(),
        val anchorNonMegaTagKeys: Set<String> = emptySet(),
        val globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ) {
        internal val weightsByType: EnumMap<TagType, HashMap<String, Double>> by lazy(LazyThreadSafetyMode.NONE) {
            val map = EnumMap<TagType, HashMap<String, Double>>(TagType::class.java)
            for ((key, weight) in tagWeights) {
                val colon = key.indexOf(':')
                if (colon <= 0) continue
                val type = TagType.fromSingleName(key.substring(0, colon))
                val name = key.substring(colon + 1)
                map.getOrPut(type) { HashMap() }[name] = weight
            }
            map
        }

        internal val avoidedByType: EnumMap<TagType, HashSet<String>> by lazy(LazyThreadSafetyMode.NONE) {
            val map = EnumMap<TagType, HashSet<String>>(TagType::class.java)
            for (key in avoidedTagKeys) {
                val colon = key.indexOf(':')
                if (colon < 0) continue
                val type = TagType.fromSingleName(key.substring(0, colon))
                val name = key.substring(colon + 1)
                map.getOrPut(type) { HashSet() }.add(name)
            }
            map
        }
    }

    fun isBoilerplateName(lowerName: String): Boolean {
        return lowerName.isEmpty() || lowerName in BOILERPLATE_STOP_LIST
    }

    fun isBoilerplate(tag: Tag?): Boolean {
        if (tag == null) return true
        if (tag.type == TagType.LANGUAGE || tag.type == TagType.CATEGORY || tag.type == TagType.UNKNOWN) {
            return true
        }
        val lower = normalizeTagName(tag.name)
        return isBoilerplateName(lower)
    }

    fun tagKey(tag: Tag): String {
        return "${tag.type.single}:${normalizeTagName(tag.name)}"
    }

    fun computeTagWeight(
        tag: Tag?,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Double {
        if (tag == null) return 0.0
        val type = tag.type
        if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
            return 0.0
        }
        val lowerName = normalizeTagName(tag.name)
        return computeTagWeightNormalized(type, lowerName, tag.count, globalCountLookup)
    }

    private fun computeTagWeightNormalized(
        type: TagType,
        lowerName: String,
        count: Int,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Double {
        if (lowerName.isEmpty() || lowerName in BOILERPLATE_STOP_LIST) return 0.0
        val typeMultiplier = when (type) {
            TagType.ARTIST -> 4.6
            TagType.CHARACTER -> 4.2
            TagType.PARODY -> if (lowerName == "original") return 0.0 else 4.0
            TagType.GROUP -> 3.6
            TagType.TAG -> 2.1
            else -> return 0.0
        }
        val lookedUp = if (count > 0) count else globalCountLookup(type, lowerName)
        val isKnownMega = type == TagType.TAG && lowerName in MEGA_GENERIC_TAGS
        val effectiveCount = when {
            lookedUp > 0 -> lookedUp
            isKnownMega -> 120_000
            else -> UNKNOWN_TAG_COUNT_FALLBACK
        }
        val rawIdf = ln((GLOBAL_CORPUS_DOCS + 1.0) / (effectiveCount + 10.0)).coerceIn(0.18, 9.50)
        val normIdf = rawIdf / 4.20
        val idfFactor = if (type == TagType.TAG) {
            when {
                effectiveCount >= 90_000 -> 0.06
                effectiveCount >= 45_000 -> 0.18
                effectiveCount >= 18_000 -> 0.50 * normIdf
                else -> normIdf * normIdf
            }
        } else {
            0.85 + 0.18 * normIdf
        }
        return typeMultiplier * idfFactor
    }

    fun describeRelationBadge(
        anchor: GalleryDetail?,
        candidate: GallerySummary,
        isSeriesMatch: Boolean = false,
        isOfflineSaved: Boolean = false
    ): String? {
        if (isSeriesMatch) return "Series"
        if (anchor != null) {
            val anchorArtists = anchor.tags.forType(TagType.ARTIST).mapTo(HashSet()) { normalizeTagName(it.name) }
            if (anchorArtists.isNotEmpty() &&
                candidate.tags.forType(TagType.ARTIST).any { normalizeTagName(it.name) in anchorArtists }
            ) {
                return "Same Artist"
            }
            val anchorGroups = anchor.tags.forType(TagType.GROUP).mapTo(HashSet()) { normalizeTagName(it.name) }
            if (anchorGroups.isNotEmpty() &&
                candidate.tags.forType(TagType.GROUP).any { normalizeTagName(it.name) in anchorGroups }
            ) {
                return "Same Circle"
            }
            val anchorParodies = anchor.tags.forType(TagType.PARODY)
                .mapNotNullTo(HashSet()) { t -> normalizeTagName(t.name).takeIf { it != "original" } }
            if (anchorParodies.isNotEmpty() &&
                candidate.tags.forType(TagType.PARODY).any { normalizeTagName(it.name) in anchorParodies }
            ) {
                return "Same Parody"
            }
        }
        return if (isOfflineSaved) "In Library" else null
    }

    private fun isBetterWeighted(candidate: WeightedTag, currentBest: WeightedTag?): Boolean {
        if (currentBest == null) return true
        return WEIGHTED_TAG_COMPARATOR.compare(candidate, currentBest) < 0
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
        var bestParody: WeightedTag? = null
        var bestCharacter: WeightedTag? = null
        var bestArtist: WeightedTag? = null
        var bestGroup: WeightedTag? = null
        var hasOriginalParody = false
        var hasMultiWorkTag = false
        val anchorArtists = HashSet<String>()
        val anchorGroups = HashSet<String>()
        val anchorParodies = HashSet<String>()
        val anchorCharacters = HashSet<String>()
        val anchorNonMegaTagKeys = HashSet<String>()
        val contentTags = ArrayList<WeightedTag>(16)
        val weightMap = HashMap<String, Double>()

        if (sourceTags != null) {
            for (tag in sourceTags) {
                val type = tag.type
                if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
                    continue
                }
                val lowerName = normalizeTagName(tag.name)
                if (type == TagType.TAG && (lowerName == "multi-work series" || lowerName == "story arc")) {
                    hasMultiWorkTag = true
                }
                if (type == TagType.PARODY && lowerName == "original") {
                    hasOriginalParody = true
                    continue
                }
                val weight = computeTagWeightNormalized(type, lowerName, tag.count, globalCountLookup)
                if (weight <= 0.0) continue
                val key = "${type.single}:$lowerName"
                val prev = weightMap[key]
                if (prev == null || weight > prev) {
                    weightMap[key] = weight
                }
                val wt = WeightedTag(tag, weight)
                when (type) {
                    TagType.PARODY -> {
                        anchorParodies.add(lowerName)
                        if (isBetterWeighted(wt, bestParody)) bestParody = wt
                    }
                    TagType.CHARACTER -> {
                        anchorCharacters.add(lowerName)
                        if (isBetterWeighted(wt, bestCharacter)) bestCharacter = wt
                    }
                    TagType.ARTIST -> {
                        anchorArtists.add(lowerName)
                        if (isBetterWeighted(wt, bestArtist)) bestArtist = wt
                    }
                    TagType.GROUP -> {
                        anchorGroups.add(lowerName)
                        if (isBetterWeighted(wt, bestGroup)) bestGroup = wt
                    }
                    TagType.TAG -> {
                        contentTags.add(wt)
                        if (isNonMegaContentTag(lowerName, tag.count, globalCountLookup)) {
                            anchorNonMegaTagKeys.add(lowerName)
                        }
                    }
                    else -> Unit
                }
            }
        }

        if (contentTags.size > 1) {
            contentTags.sortWith(WEIGHTED_TAG_COMPARATOR)
        }

        var anchorNormSq = 0.0
        for (w in weightMap.values) {
            anchorNormSq += w * w
        }
        val anchorNorm = if (anchorNormSq > 0.0) sqrt(anchorNormSq) else 0.0

        val effectiveUserLang = normalizeLanguage(userOnlyLanguage)
        val effectiveSourceLang = normalizeLanguage(sourceLanguage)
        val preferredLang = if (effectiveUserLang != Language.ALL) effectiveUserLang else effectiveSourceLang
        val strictUserLang = effectiveUserLang != Language.ALL

        val avoidedKeys = HashSet<String>()
        val avoidedClauses = ArrayList<String>(MAX_AVOIDED_QUERY_TAGS)
        if (globalAvoidedTags != null) {
            for (t in globalAvoidedTags) {
                val lower = normalizeTagName(t.name)
                if (lower.isEmpty()) continue
                avoidedKeys.add("${t.type.single}:$lower")
                if (avoidedClauses.size < MAX_AVOIDED_QUERY_TAGS) {
                    avoidedClauses.add(t.toQueryTag(TagStatus.AVOIDED))
                }
            }
        }

        var primaryAnchorWeighted: WeightedTag? = bestParody
        if (bestCharacter != null && isBetterWeighted(bestCharacter, primaryAnchorWeighted)) {
            primaryAnchorWeighted = bestCharacter
        }
        if (bestArtist != null && isBetterWeighted(bestArtist, primaryAnchorWeighted)) {
            primaryAnchorWeighted = bestArtist
        }
        if (bestGroup != null && isBetterWeighted(bestGroup, primaryAnchorWeighted)) {
            primaryAnchorWeighted = bestGroup
        }

        val tiers = ArrayList<QueryTier>(16)
        val seenQueries = LinkedHashSet<String>()

        if (includeSeriesTierZero) {
            val (jpParsed, enParsed) = SeriesStemPolicy.extractPreferredSeriesQueryStems(
                titleJapanese = anchorTitleJapanese,
                titlePretty = anchorTitlePretty,
                titleEnglish = anchorTitleEnglish
            )
            val seriesStems = LinkedHashSet<String>(2)
            jpParsed?.queryStem?.takeIf { it.isNotBlank() }?.let { seriesStems.add(it) }
            enParsed?.queryStem?.takeIf { it.isNotBlank() }?.let { seriesStems.add(it) }
            val primaryCreatorClause = bestArtist?.tag?.toQueryTag(TagStatus.ACCEPTED)
                ?: bestGroup?.tag?.toQueryTag(TagStatus.ACCEPTED)
            for (stem in seriesStems) {
                val safeQuoted = "\"${stem.replace("\"", " ").trim()}\""
                if (primaryCreatorClause != null) {
                    addTierIfNew(
                        tiers, seenQueries, 0, "Series parts",
                        assembleQuery(listOf(safeQuoted, primaryCreatorClause), preferredLang, avoidedClauses),
                        maxPages = 2,
                        sort = SortType.RECENT_ALL_TIME,
                        isSeriesTier = true
                    )
                    if (!strictUserLang && preferredLang != Language.ALL) {
                        addTierIfNew(
                            tiers, seenQueries, 0, "Series parts (all languages)",
                            assembleQuery(listOf(safeQuoted, primaryCreatorClause), Language.ALL, avoidedClauses),
                            maxPages = 1,
                            sort = SortType.RECENT_ALL_TIME,
                            isSeriesTier = true
                        )
                    }
                } else {
                    addTierIfNew(
                        tiers, seenQueries, 0, "Series parts",
                        assembleQuery(listOf(safeQuoted), preferredLang, avoidedClauses),
                        maxPages = 1,
                        sort = SortType.RECENT_ALL_TIME,
                        isSeriesTier = true
                    )
                }
            }
            val anchorPartNum = SeriesStemPolicy.extractBestPartNumber(
                titleJapanese = anchorTitleJapanese,
                titlePretty = anchorTitlePretty,
                titleEnglish = anchorTitleEnglish
            )
            if (primaryCreatorClause != null && (anchorPartNum != null || hasMultiWorkTag)) {
                addTierIfNew(
                    tiers, seenQueries, 0, "Creator series catalog",
                    assembleQuery(listOf(primaryCreatorClause), preferredLang, avoidedClauses),
                    maxPages = 1,
                    sort = SortType.RECENT_ALL_TIME,
                    isSeriesTier = true
                )
            }
        }

        val primaryAnchor = primaryAnchorWeighted?.tag
        val topTag1 = contentTags.getOrNull(0)?.tag
        val topTag2 = contentTags.getOrNull(1)?.tag
        val topTag3 = contentTags.getOrNull(2)?.tag
        val isOriginalWork = bestParody == null && hasOriginalParody
        val originalClause = "parody:\"original\""

        if (bestArtist != null && bestParody != null) {
            addTierIfNew(
                tiers, seenQueries, 1, "Artist & parody",
                assembleQuery(
                    listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED), bestParody.tag.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                3
            )
        }
        if (bestParody == null) {
            if (bestArtist != null && topTag1 != null) {
                val clauses = if (isOriginalWork) {
                    listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED), originalClause)
                } else {
                    listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED))
                }
                addTierIfNew(
                    tiers, seenQueries, 1, "Artist & theme",
                    assembleQuery(clauses, preferredLang, avoidedClauses),
                    3
                )
            }
            val secondaryCreator = bestGroup?.tag ?: bestCharacter?.tag
            if (secondaryCreator != null && topTag1 != null) {
                val clauses = if (isOriginalWork) {
                    listOf(secondaryCreator.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED), originalClause)
                } else {
                    listOf(secondaryCreator.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED))
                }
                addTierIfNew(
                    tiers, seenQueries, 1, "Creator & theme",
                    assembleQuery(clauses, preferredLang, avoidedClauses),
                    3
                )
            } else if (bestArtist != null && topTag2 != null) {
                addTierIfNew(
                    tiers, seenQueries, 1, "Artist & theme",
                    assembleQuery(
                        listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                        preferredLang, avoidedClauses
                    ),
                    3
                )
            }
        }
        if (primaryAnchor != null && topTag1 != null) {
            addTierIfNew(
                tiers, seenQueries, 1, "Exact match",
                assembleQuery(
                    listOf(primaryAnchor.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                4
            )
        }
        if (bestArtist != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same artist",
                assembleQuery(listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                5
            )
        }
        if (bestGroup != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same group",
                assembleQuery(listOf(bestGroup.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                4
            )
        }
        if (bestCharacter != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same character",
                assembleQuery(listOf(bestCharacter.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                4
            )
        }
        if (bestParody != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same parody",
                assembleQuery(listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                5
            )
        }
        if (isOriginalWork && topTag1 != null && topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 3, "Original themes",
                assembleQuery(
                    listOf(originalClause, topTag1.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                4
            )
        }
        if (topTag1 != null && topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 3, "Shared themes",
                assembleQuery(
                    listOf(topTag1.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                5
            )
        }
        if (topTag1 != null && topTag3 != null) {
            addTierIfNew(
                tiers, seenQueries, 3, "Shared themes",
                assembleQuery(
                    listOf(topTag1.toQueryTag(TagStatus.ACCEPTED), topTag3.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                4
            )
        }
        if (topTag1 != null && !isTooGenericForBroadFallback(topTag1, globalCountLookup)) {
            addTierIfNew(
                tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(listOf(topTag1.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                4
            )
        }
        if (topTag2 != null && !isTooGenericForBroadFallback(topTag2, globalCountLookup)) {
            addTierIfNew(
                tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(listOf(topTag2.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                4
            )
        }
        if (!strictUserLang && preferredLang != Language.ALL) {
            if (bestParody != null) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages",
                    assembleQuery(listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, avoidedClauses),
                    4
                )
            } else if (topTag1 != null && !isTooGenericForBroadFallback(topTag1, globalCountLookup)) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages",
                    assembleQuery(listOf(topTag1.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, avoidedClauses),
                    4
                )
            }
        }

        return Plan(
            sourceGalleryId = sourceGalleryId,
            preferredLanguage = preferredLang,
            tiers = tiers,
            tagWeights = weightMap,
            avoidedTagKeys = avoidedKeys,
            anchorNorm = anchorNorm,
            anchorArtists = anchorArtists,
            anchorGroups = anchorGroups,
            anchorParodies = anchorParodies,
            anchorCharacters = anchorCharacters,
            anchorNonMegaTagKeys = anchorNonMegaTagKeys,
            globalCountLookup = globalCountLookup
        )
    }

    private fun isNonMegaContentTag(
        lowerName: String,
        tagCount: Int,
        globalCountLookup: (TagType, String) -> Int
    ): Boolean {
        if (lowerName.isEmpty() || lowerName in BOILERPLATE_STOP_LIST || lowerName in MEGA_GENERIC_TAGS) {
            return false
        }
        val resolved = if (tagCount > 0) tagCount else globalCountLookup(TagType.TAG, lowerName)
        return resolved <= 0 || resolved < 45_000
    }

    private fun isTooGenericForBroadFallback(
        tag: Tag,
        globalCountLookup: (TagType, String) -> Int
    ): Boolean {
        val lower = normalizeTagName(tag.name)
        if (lower.isEmpty() || lower in BOILERPLATE_STOP_LIST || lower in MEGA_GENERIC_TAGS) {
            return true
        }
        val resolved = if (tag.count > 0) tag.count else globalCountLookup(tag.type, lower)
        return resolved >= 25_000
    }

    fun hasAvoidedTag(plan: Plan, tags: Collection<Tag>?): Boolean {
        if (tags.isNullOrEmpty() || plan.avoidedTagKeys.isEmpty()) return false
        val avoidedMap = plan.avoidedByType
        for (tag in tags) {
            val bucket = avoidedMap[tag.type] ?: continue
            if (normalizeTagName(tag.name) in bucket) return true
        }
        return false
    }

    fun isTitleSeriesMatch(
        anchorTitle: String,
        anchorTags: Collection<Tag>?,
        candidateTitle: String,
        candidateTags: Collection<Tag>?
    ): Boolean {
        return SeriesStemPolicy.matchSeriesSiblingTitles(
            anchorTitle = anchorTitle,
            anchorTags = anchorTags,
            candidateTitle = candidateTitle,
            candidateTags = candidateTags
        ).isSeries
    }

    private data class DetailedEval(
        val score: Double,
        val cosine: Double,
        val passesRelevanceGate: Boolean,
        val rejectedAvoided: Boolean
    )

    fun passesRelevanceGate(
        plan: Plan,
        candidateTags: Collection<Tag>?,
        isSeriesMatch: Boolean = false
    ): Boolean {
        if (isSeriesMatch) return true
        return evaluateCandidateDetailed(
            plan = plan,
            candidateLanguage = null,
            candidateTags = candidateTags,
            rejectAvoided = false,
            isSeriesMatch = false
        ).passesRelevanceGate
    }

    fun scoreCandidate(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?
    ): Double {
        return evaluateCandidate(
            plan = plan,
            candidateLanguage = candidateLanguage,
            candidateTags = candidateTags,
            rejectAvoided = false
        )
    }

    private fun evaluateCandidate(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        rejectAvoided: Boolean
    ): Double {
        val eval = evaluateCandidateDetailed(
            plan = plan,
            candidateLanguage = candidateLanguage,
            candidateTags = candidateTags,
            rejectAvoided = rejectAvoided,
            isSeriesMatch = false
        )
        return if (eval.rejectedAvoided) Double.NEGATIVE_INFINITY else eval.score
    }

    private fun evaluateCandidateDetailed(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        rejectAvoided: Boolean,
        isSeriesMatch: Boolean
    ): DetailedEval {
        var dot = 0.0
        var candNormSq = 0.0
        var sameArtist = false
        var sameGroup = false
        var sameParody = false
        var sameCharacter = false
        var nonMegaSharedTags = 0
        val checkAvoided = rejectAvoided && plan.avoidedTagKeys.isNotEmpty()
        val avoidedMap = if (checkAvoided) plan.avoidedByType else null
        val weightsMap = if (plan.tagWeights.isNotEmpty()) plan.weightsByType else null

        if (candidateTags != null) {
            for (tag in candidateTags) {
                val type = tag.type
                val normName = normalizeTagName(tag.name)
                if (avoidedMap != null) {
                    val avoidedBucket = avoidedMap[type]
                    if (avoidedBucket != null && normName in avoidedBucket) {
                        return DetailedEval(
                            score = Double.NEGATIVE_INFINITY,
                            cosine = 0.0,
                            passesRelevanceGate = false,
                            rejectedAvoided = true
                        )
                    }
                }
                if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
                    continue
                }
                val anchorW = weightsMap?.get(type)?.get(normName)
                val candW = anchorW ?: computeTagWeightNormalized(type, normName, tag.count, plan.globalCountLookup)
                if (candW > 0.0) {
                    candNormSq += candW * candW
                }
                if (anchorW != null && anchorW > 0.0) {
                    dot += anchorW * anchorW
                }
                when (type) {
                    TagType.ARTIST -> if (!sameArtist && normName in plan.anchorArtists) sameArtist = true
                    TagType.GROUP -> if (!sameGroup && normName in plan.anchorGroups) sameGroup = true
                    TagType.PARODY -> if (!sameParody && normName in plan.anchorParodies) sameParody = true
                    TagType.CHARACTER -> if (!sameCharacter && normName in plan.anchorCharacters) sameCharacter = true
                    TagType.TAG -> if (normName in plan.anchorNonMegaTagKeys) nonMegaSharedTags++
                    else -> Unit
                }
            }
        }
        val cosine = if (plan.anchorNorm > 1e-6 && candNormSq > 1e-6 && dot > 0.0) {
            (dot / (plan.anchorNorm * sqrt(candNormSq))).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val passesGate = isSeriesMatch ||
            sameArtist ||
            sameGroup ||
            ((sameParody || sameCharacter) && cosine >= 0.14) ||
            (nonMegaSharedTags >= 2 && cosine >= 0.24)
        var score = cosine
        if (sameArtist) score += SAME_ARTIST_BONUS
        if (sameGroup) score += SAME_GROUP_BONUS
        if (sameParody) score += SAME_PARODY_BONUS
        if (plan.preferredLanguage != Language.ALL && candidateLanguage == plan.preferredLanguage) {
            score += LANGUAGE_MATCH_BONUS
        }
        return DetailedEval(
            score = score,
            cosine = cosine,
            passesRelevanceGate = passesGate,
            rejectedAvoided = false
        )
    }

    fun <T> rerankWithMmr(
        plan: Plan,
        candidates: List<T>,
        seriesPredicate: (T) -> Boolean = { false },
        lambda: Double = ONLINE_MMR_LAMBDA,
        mmrWindow: Int = 64,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?
    ): List<T> {
        if (candidates.size <= 2) return candidates
        val seriesOut = ArrayList<T>()
        val pool = ArrayList<T>(candidates.size)
        for (item in candidates) {
            if (seriesPredicate(item)) seriesOut.add(item) else pool.add(item)
        }
        if (pool.size <= 2) {
            seriesOut.addAll(pool)
            return seriesOut
        }

        class VecNode(
            val item: T,
            val rel: Double,
            val weights: HashMap<String, Double>,
            val norm: Double,
            val primaryArtist: String?,
            var selected: Boolean = false
        )

        val nodes = ArrayList<VecNode>(pool.size)
        for (item in pool) {
            val tags = tagsOf(item)
            val rel = evaluateCandidate(plan, languageOf(item), tags, rejectAvoided = false).coerceAtLeast(0.0)
            val vec = HashMap<String, Double>(16)
            var normSq = 0.0
            var primaryArtist: String? = null
            if (tags != null) {
                for (t in tags) {
                    val low = normalizeTagName(t.name)
                    if (t.type == TagType.ARTIST && primaryArtist == null && low.isNotEmpty()) {
                        primaryArtist = low
                    }
                    val w = computeTagWeightNormalized(t.type, low, t.count, plan.globalCountLookup)
                    if (w > 0.0) {
                        val key = "${t.type.single}:$low"
                        val prev = vec[key]
                        if (prev == null || w > prev) {
                            vec[key] = w
                        }
                    }
                }
                for (w in vec.values) normSq += w * w
            }
            nodes.add(
                VecNode(
                    item = item,
                    rel = rel,
                    weights = vec,
                    norm = if (normSq > 0.0) sqrt(normSq) else 0.0,
                    primaryArtist = primaryArtist
                )
            )
        }
        nodes.sortByDescending { it.rel }

        val limit = minOf(nodes.size, mmrWindow.coerceAtLeast(8))
        val selectedNodes = ArrayList<VecNode>(limit)
        val artistPickCounts = HashMap<String, Int>()
        val diversity = (1.0 - lambda).coerceIn(0.0, 1.0)

        for (step in 0 until limit) {
            var bestIdx = -1
            var bestMmr = Double.NEGATIVE_INFINITY
            for (i in 0 until limit) {
                val cand = nodes[i]
                if (cand.selected) continue
                var maxRed = 0.0
                if (step > 0) {
                    if (cand.norm > 1e-6) {
                        for (sel in selectedNodes) {
                            if (sel.norm <= 1e-6) continue
                            var dot = 0.0
                            val smaller = if (cand.weights.size <= sel.weights.size) cand.weights else sel.weights
                            val larger = if (cand.weights.size <= sel.weights.size) sel.weights else cand.weights
                            for ((k, w) in smaller) {
                                val ow = larger[k]
                                if (ow != null) dot += w * ow
                            }
                            if (dot > 0.0) {
                                val sim = (dot / (cand.norm * sel.norm)).coerceIn(0.0, 1.0)
                                if (sim > maxRed) maxRed = sim
                            }
                        }
                    }
                    val pa = cand.primaryArtist
                    if (pa != null) {
                        val pickedCount = artistPickCounts[pa] ?: 0
                        if (pickedCount >= MAX_SAME_ARTIST_SOFT_CAP) {
                            maxRed = (maxRed + 0.35).coerceAtMost(1.35)
                        }
                    }
                }
                val mmr = lambda * cand.rel - diversity * maxRed
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val winner = nodes[bestIdx]
            winner.selected = true
            selectedNodes.add(winner)
            winner.primaryArtist?.let { artistPickCounts[it] = (artistPickCounts[it] ?: 0) + 1 }
            seriesOut.add(winner.item)
        }
        for (i in limit until nodes.size) {
            seriesOut.add(nodes[i].item)
        }
        return seriesOut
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
        isSeriesOf: (T) -> Boolean = { false }
    ): List<T> {
        class Scored(val item: T, val score: Double, val isSeries: Boolean, val order: Int)
        val scored = ArrayList<Scored>(candidates.size)
        for (i in candidates.indices) {
            val item = candidates[i]
            val id = idOf(item)
            if (id <= 0 || id == plan.sourceGalleryId || id in seenIds) continue
            val tags = tagsOf(item)
            val isSeries = isSeriesOf(item)
            val eval = evaluateCandidateDetailed(
                plan = plan,
                candidateLanguage = languageOf(item),
                candidateTags = tags,
                rejectAvoided = removeAvoided,
                isSeriesMatch = isSeries
            )
            if (eval.rejectedAvoided) continue
            if (enforceRelevanceGate && !eval.passesRelevanceGate) continue
            seenIds.add(id)
            scored.add(Scored(item, eval.score, isSeries, i))
        }
        if (scored.size > 1) {
            scored.sortWith { a, b ->
                val serCmp = b.isSeries.compareTo(a.isSeries)
                if (serCmp != 0) serCmp
                else {
                    val cmp = b.score.compareTo(a.score)
                    if (cmp != 0) cmp else a.order.compareTo(b.order)
                }
            }
        }
        val out = ArrayList<T>(scored.size)
        for (i in scored.indices) {
            out.add(scored[i].item)
        }
        return out
    }

    private fun normalizeTagName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        var hasUpper = false
        for (i in trimmed.indices) {
            if (trimmed[i] in 'A'..'Z' || trimmed[i].code >= 128) {
                hasUpper = true
                break
            }
        }
        return if (hasUpper) trimmed.lowercase(Locale.ROOT) else trimmed
    }

    private fun addTierIfNew(
        tiers: MutableList<QueryTier>,
        seenQueries: MutableSet<String>,
        tierNumber: Int,
        label: String,
        query: String,
        maxPages: Int,
        sort: SortType = SortType.POPULAR_ALL_TIME,
        isSeriesTier: Boolean = false
    ) {
        val trimmed = query.trim()
        val dedupKey = "${sort.prefValue}|$trimmed"
        if (trimmed.isEmpty() || !seenQueries.add(dedupKey)) return
        tiers.add(QueryTier(tierNumber, label, trimmed, maxPages, sort, isSeriesTier))
    }

    private fun assembleQuery(
        positiveClauses: List<String>,
        lang: Language,
        avoidedClauses: List<String>
    ): String {
        val sb = StringBuilder(64)
        for (c in positiveClauses) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(c)
        }
        val langTag = lang.queryTag
        if (langTag != null) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(langTag)
        }
        for (c in avoidedClauses) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(c)
        }
        return sb.toString()
    }

    private fun normalizeLanguage(language: Language?): Language {
        return if (language == null || language == Language.UNKNOWN) Language.ALL else language
    }
}
