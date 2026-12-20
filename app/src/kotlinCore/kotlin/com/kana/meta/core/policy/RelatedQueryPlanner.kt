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
    private const val SAME_ARTIST_THEMATIC_BONUS = 0.11
    private const val SAME_ARTIST_WEAK_BONUS = 0.04
    private const val SAME_GROUP_THEMATIC_BONUS = 0.06
    private const val SAME_GROUP_WEAK_BONUS = 0.03
    private const val SAME_CHARACTER_BONUS = 0.08
    private const val SAME_PARODY_BONUS = 0.06
    private const val BEHAVIORAL_SEED_BONUS = 0.10
    const val ONLINE_MMR_LAMBDA = 0.72
    const val SLATE_WINDOW_SIZE = 20
    const val MAX_ANCHOR_CREATOR_PER_SLATE = 3
    const val MAX_OTHER_CREATOR_PER_SLATE = 2
    private const val PRE_MMR_MAX_ANCHOR_CREATOR = 6
    private const val PRE_MMR_MAX_OTHER_CREATOR = 4
    private const val CREATOR_SPACING_PENALTY = 0.30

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
            TagType.CHARACTER -> 4.0
            TagType.PARODY -> if (lowerName == "original") return 0.0 else 3.8
            TagType.TAG -> 2.4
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

    private fun computeCreatorSalience(
        type: TagType,
        lowerName: String,
        count: Int,
        globalCountLookup: (TagType, String) -> Int
    ): Double {
        if (lowerName.isEmpty()) return 0.0
        val base = when (type) {
            TagType.ARTIST -> 4.0
            TagType.GROUP -> 3.2
            else -> return 0.0
        }
        val lookedUp = if (count > 0) count else globalCountLookup(type, lowerName)
        val effectiveCount = if (lookedUp > 0) lookedUp else UNKNOWN_TAG_COUNT_FALLBACK
        val rawIdf = ln((GLOBAL_CORPUS_DOCS + 1.0) / (effectiveCount + 10.0)).coerceIn(0.18, 9.50)
        return base * (0.85 + 0.18 * (rawIdf / 4.20))
    }

    fun canonicalCreatorKey(rawName: String): String {
        val clean = normalizeTagName(rawName)
        if (clean.isEmpty()) return ""
        val space = clean.indexOf(' ')
        if (space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0) {
            return clean
        }
        val a = clean.substring(0, space)
        val b = clean.substring(space + 1)
        return if (a <= b) "$a $b" else "$b $a"
    }

    fun primaryCreatorKey(tags: Collection<Tag>?): String? {
        if (tags.isNullOrEmpty()) return null
        var groupFallback: String? = null
        for (t in tags) {
            if (t.type == TagType.ARTIST) {
                val key = canonicalCreatorKey(t.name)
                if (key.isNotEmpty()) return key
            } else if (t.type == TagType.GROUP && groupFallback == null) {
                val key = canonicalCreatorKey(t.name)
                if (key.isNotEmpty()) groupFallback = key
            }
        }
        return groupFallback
    }

    fun isAnchorCreator(plan: Plan, tags: Collection<Tag>?): Boolean {
        if (tags.isNullOrEmpty() || plan.anchorCreatorKeys.isEmpty()) return false
        for (t in tags) {
            if (t.type == TagType.ARTIST || t.type == TagType.GROUP) {
                val key = canonicalCreatorKey(t.name)
                if (key.isNotEmpty() && key in plan.anchorCreatorKeys) return true
            }
        }
        return false
    }

    fun countDistinctCrossArtists(anchor: GalleryDetail, summaries: List<GallerySummary>): Int {
        if (summaries.isEmpty()) return 0
        val anchorKeys = HashSet<String>(4)
        for (a in anchor.tags.forType(TagType.ARTIST)) {
            canonicalCreatorKey(a.name).takeIf { it.isNotEmpty() }?.let(anchorKeys::add)
        }
        for (g in anchor.tags.forType(TagType.GROUP)) {
            canonicalCreatorKey(g.name).takeIf { it.isNotEmpty() }?.let(anchorKeys::add)
        }
        val distinct = HashSet<String>(summaries.size)
        for (s in summaries) {
            val tags = s.tags.allTags
            var belongsToAnchor = false
            for (t in tags) {
                if ((t.type == TagType.ARTIST || t.type == TagType.GROUP) &&
                    canonicalCreatorKey(t.name) in anchorKeys
                ) {
                    belongsToAnchor = true
                    break
                }
            }
            if (belongsToAnchor) continue
            val pk = primaryCreatorKey(tags)
            if (pk != null) {
                distinct.add(pk)
            }
        }
        return distinct.size
    }

    fun describeRelationBadge(
        anchor: GalleryDetail?,
        candidate: GallerySummary,
        isSeriesMatch: Boolean = false,
        isOfflineSaved: Boolean = false
    ): String? {
        if (isSeriesMatch) return "Series"
        if (anchor != null) {
            val anchorArtists = anchor.tags.forType(TagType.ARTIST).mapTo(HashSet()) { canonicalCreatorKey(it.name) }
            if (anchorArtists.isNotEmpty() &&
                candidate.tags.forType(TagType.ARTIST).any { canonicalCreatorKey(it.name) in anchorArtists }
            ) {
                return "Same Artist"
            }
            val anchorGroups = anchor.tags.forType(TagType.GROUP).mapTo(HashSet()) { canonicalCreatorKey(it.name) }
            if (anchorGroups.isNotEmpty() &&
                candidate.tags.forType(TagType.GROUP).any { canonicalCreatorKey(it.name) in anchorGroups }
            ) {
                return "Same Circle"
            }
            val anchorCharacters = anchor.tags.forType(TagType.CHARACTER)
                .mapNotNullTo(HashSet()) { t -> normalizeTagName(t.name).takeIf { it.isNotEmpty() } }
            if (anchorCharacters.isNotEmpty() &&
                candidate.tags.forType(TagType.CHARACTER).any { normalizeTagName(it.name) in anchorCharacters }
            ) {
                return "Same Character"
            }
            val anchorParodies = anchor.tags.forType(TagType.PARODY)
                .mapNotNullTo(HashSet()) { t -> normalizeTagName(t.name).takeIf { it.isNotEmpty() && it != "original" } }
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
        val anchorCreatorKeys = HashSet<String>()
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
                if (lowerName.isEmpty()) continue
                if (type == TagType.ARTIST) {
                    anchorArtists.add(lowerName)
                    val cKey = canonicalCreatorKey(lowerName)
                    if (cKey.isNotEmpty()) anchorCreatorKeys.add(cKey)
                    val w = computeCreatorSalience(type, lowerName, tag.count, globalCountLookup)
                    if (w > 0.0) {
                        val wt = WeightedTag(tag, w)
                        if (isBetterWeighted(wt, bestArtist)) bestArtist = wt
                    }
                    continue
                }
                if (type == TagType.GROUP) {
                    anchorGroups.add(lowerName)
                    val cKey = canonicalCreatorKey(lowerName)
                    if (cKey.isNotEmpty()) anchorCreatorKeys.add(cKey)
                    val w = computeCreatorSalience(type, lowerName, tag.count, globalCountLookup)
                    if (w > 0.0) {
                        val wt = WeightedTag(tag, w)
                        if (isBetterWeighted(wt, bestGroup)) bestGroup = wt
                    }
                    continue
                }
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

        val crossArtistTaggedTargets = selectCrossArtistTaggedTargets(
            bestParody = bestParody?.tag,
            bestCharacter = bestCharacter?.tag,
            sortedContentTags = contentTags,
            globalCountLookup = globalCountLookup
        )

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

        val excludeCreatorClauses = ArrayList<String>(2)
        bestArtist?.tag?.toQueryTag(TagStatus.AVOIDED)?.let(excludeCreatorClauses::add)
        if (excludeCreatorClauses.isEmpty()) {
            bestGroup?.tag?.toQueryTag(TagStatus.AVOIDED)?.let(excludeCreatorClauses::add)
        }
        val crossArtistAvoided = if (excludeCreatorClauses.isEmpty()) {
            avoidedClauses
        } else {
            ArrayList<String>(avoidedClauses.size + excludeCreatorClauses.size).apply {
                addAll(excludeCreatorClauses)
                addAll(avoidedClauses)
            }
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
            val anchorPartNum = SeriesStemPolicy.extractBestPartNumber(
                titleJapanese = anchorTitleJapanese,
                titlePretty = anchorTitlePretty,
                titleEnglish = anchorTitleEnglish
            )
            if (anchorPartNum != null || hasMultiWorkTag || primaryCreatorClause != null) {
                val isUnnumberedProbe = anchorPartNum == null && !hasMultiWorkTag
                for (stem in seriesStems) {
                    val safeQuoted = "\"${stem.replace("\"", " ").trim()}\""
                    if (primaryCreatorClause != null) {
                        addTierIfNew(
                            tiers, seenQueries, 0, "Series parts",
                            assembleQuery(listOf(safeQuoted, primaryCreatorClause), Language.ALL, avoidedClauses),
                            maxPages = 1,
                            sort = SortType.RECENT_ALL_TIME,
                            isSeriesTier = true,
                            isUnnumberedSeriesProbe = isUnnumberedProbe
                        )
                    } else {
                        addTierIfNew(
                            tiers, seenQueries, 0, "Series parts",
                            assembleQuery(listOf(safeQuoted), Language.ALL, avoidedClauses),
                            maxPages = 1,
                            sort = SortType.RECENT_ALL_TIME,
                            isSeriesTier = true,
                            isUnnumberedSeriesProbe = isUnnumberedProbe
                        )
                    }
                }
            }
        }

        val topTag1 = contentTags.getOrNull(0)?.tag
        val topTag2 = contentTags.getOrNull(1)?.tag
        val topTag3 = contentTags.getOrNull(2)?.tag
        val isOriginalWork = bestParody == null && hasOriginalParody
        val originalClause = "parody:\"original\""

        if (bestCharacter != null && topTag1 != null) {
            addTierIfNew(
                tiers, seenQueries, 1, "Character & theme",
                assembleQuery(
                    listOf(bestCharacter.tag.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (bestParody != null && topTag1 != null) {
            addTierIfNew(
                tiers, seenQueries, 1, "Parody & theme",
                assembleQuery(
                    listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (bestParody != null && topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Parody & secondary theme",
                assembleQuery(
                    listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (isOriginalWork && topTag1 != null && topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 1, "Original shared themes",
                assembleQuery(
                    listOf(originalClause, topTag1.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (topTag1 != null && topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Shared themes",
                assembleQuery(
                    listOf(topTag1.toQueryTag(TagStatus.ACCEPTED), topTag2.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                3
            )
        }
        if (topTag1 != null && topTag3 != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Shared themes",
                assembleQuery(
                    listOf(topTag1.toQueryTag(TagStatus.ACCEPTED), topTag3.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (topTag2 != null && topTag3 != null) {
            addTierIfNew(
                tiers, seenQueries, 2, "Shared themes",
                assembleQuery(
                    listOf(topTag2.toQueryTag(TagStatus.ACCEPTED), topTag3.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, crossArtistAvoided
                ),
                2
            )
        }
        if (bestCharacter != null) {
            addTierIfNew(
                tiers, seenQueries, 3, "Same character",
                assembleQuery(listOf(bestCharacter.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, crossArtistAvoided),
                2
            )
        }
        if (bestParody != null) {
            addTierIfNew(
                tiers, seenQueries, 3, "Same parody",
                assembleQuery(listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, crossArtistAvoided),
                2
            )
        }
        if (topTag1 != null && !isTooGenericForBroadFallback(topTag1, globalCountLookup)) {
            val clauses = if (isOriginalWork) {
                listOf(originalClause, topTag1.toQueryTag(TagStatus.ACCEPTED))
            } else {
                listOf(topTag1.toQueryTag(TagStatus.ACCEPTED))
            }
            addTierIfNew(
                tiers, seenQueries, 3, "Distinctive theme",
                assembleQuery(clauses, preferredLang, crossArtistAvoided),
                2
            )
        }
        if (topTag2 != null && !isTooGenericForBroadFallback(topTag2, globalCountLookup)) {
            addTierIfNew(
                tiers, seenQueries, 4, "Broad theme",
                assembleQuery(listOf(topTag2.toQueryTag(TagStatus.ACCEPTED)), preferredLang, crossArtistAvoided),
                2
            )
        }
        if (!strictUserLang && preferredLang != Language.ALL) {
            if (bestParody != null) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages parody",
                    assembleQuery(listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, crossArtistAvoided),
                    2
                )
            } else if (topTag1 != null && !isTooGenericForBroadFallback(topTag1, globalCountLookup)) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages theme",
                    assembleQuery(listOf(topTag1.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, crossArtistAvoided),
                    2
                )
            }
        }
        if (bestArtist != null && topTag1 != null) {
            addTierIfNew(
                tiers, seenQueries, 4, "Same artist & theme",
                assembleQuery(
                    listOf(bestArtist.tag.toQueryTag(TagStatus.ACCEPTED), topTag1.toQueryTag(TagStatus.ACCEPTED)),
                    preferredLang, avoidedClauses
                ),
                1
            )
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
            anchorCreatorKeys = anchorCreatorKeys,
            anchorParodies = anchorParodies,
            anchorCharacters = anchorCharacters,
            anchorNonMegaTagKeys = anchorNonMegaTagKeys,
            crossArtistTaggedTargets = crossArtistTaggedTargets,
            globalCountLookup = globalCountLookup
        )
    }

    private fun selectCrossArtistTaggedTargets(
        bestParody: Tag?,
        bestCharacter: Tag?,
        sortedContentTags: List<WeightedTag>,
        globalCountLookup: (TagType, String) -> Int
    ): List<Tag> {
        val out = ArrayList<Tag>(2)
        val seenKeys = HashSet<String>(4)
        fun tryAdd(tag: Tag?): Boolean {
            if (tag == null || out.size >= 2) return false
            val norm = normalizeTagName(tag.name)
            if (norm.isEmpty()) return false
            val key = "${tag.type.id}:$norm"
            if (!seenKeys.add(key)) return false
            out.add(tag)
            return true
        }
        fun resolvedCount(tag: Tag): Int {
            return if (tag.count > 0) tag.count else globalCountLookup(tag.type, normalizeTagName(tag.name))
        }

        if (bestCharacter != null) {
            val cCount = resolvedCount(bestCharacter)
            if (cCount <= 0 || cCount >= 5) {
                tryAdd(bestCharacter)
            }
        }
        if (bestParody != null && out.size < 2) {
            tryAdd(bestParody)
        }

        val sweetSpotMax = if (bestParody == null && bestCharacter == null) 18_000 else 22_000
        for (wt in sortedContentTags) {
            if (out.size >= 2) break
            val low = normalizeTagName(wt.tag.name)
            if (low in BOILERPLATE_STOP_LIST || low in MEGA_GENERIC_TAGS) continue
            val c = resolvedCount(wt.tag)
            if ((c <= 0 || c in 25..sweetSpotMax)) {
                tryAdd(wt.tag)
            }
        }
        if (out.size < 2) {
            for (wt in sortedContentTags) {
                if (out.size >= 2) break
                val low = normalizeTagName(wt.tag.name)
                if (low in BOILERPLATE_STOP_LIST || low in MEGA_GENERIC_TAGS) continue
                val c = resolvedCount(wt.tag)
                if (c <= 0 || c < 45_000) {
                    tryAdd(wt.tag)
                }
            }
        }
        return out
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
        isSeriesMatch: Boolean = false,
        isBehavioralSeed: Boolean = false
    ): Boolean {
        if (isSeriesMatch) return true
        return evaluateCandidateDetailed(
            plan = plan,
            candidateLanguage = null,
            candidateTags = candidateTags,
            rejectAvoided = false,
            isSeriesMatch = false,
            isBehavioralSeed = isBehavioralSeed
        ).passesRelevanceGate
    }

    fun scoreCandidate(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        isBehavioralSeed: Boolean = false
    ): Double {
        return evaluateCandidate(
            plan = plan,
            candidateLanguage = candidateLanguage,
            candidateTags = candidateTags,
            rejectAvoided = false,
            isBehavioralSeed = isBehavioralSeed
        )
    }

    private fun evaluateCandidate(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        rejectAvoided: Boolean,
        isBehavioralSeed: Boolean = false
    ): Double {
        val eval = evaluateCandidateDetailed(
            plan = plan,
            candidateLanguage = candidateLanguage,
            candidateTags = candidateTags,
            rejectAvoided = rejectAvoided,
            isSeriesMatch = false,
            isBehavioralSeed = isBehavioralSeed
        )
        return if (eval.rejectedAvoided) Double.NEGATIVE_INFINITY else eval.score
    }

    private fun evaluateCandidateDetailed(
        plan: Plan,
        candidateLanguage: Language?,
        candidateTags: Collection<Tag>?,
        rejectAvoided: Boolean,
        isSeriesMatch: Boolean,
        isBehavioralSeed: Boolean
    ): DetailedEval {
        var dot = 0.0
        var candNormSq = 0.0
        var sameArtist = false
        var sameGroup = false
        var sameParody = false
        var sameCharacter = false
        var nonMegaSharedTags = 0
        var bestSharedNonMegaCount = Int.MAX_VALUE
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
                if (type == TagType.ARTIST) {
                    if (!sameArtist && (normName in plan.anchorArtists || canonicalCreatorKey(normName) in plan.anchorCreatorKeys)) {
                        sameArtist = true
                    }
                    continue
                }
                if (type == TagType.GROUP) {
                    if (!sameGroup && (normName in plan.anchorGroups || canonicalCreatorKey(normName) in plan.anchorCreatorKeys)) {
                        sameGroup = true
                    }
                    continue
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
                    TagType.PARODY -> if (!sameParody && normName in plan.anchorParodies) sameParody = true
                    TagType.CHARACTER -> if (!sameCharacter && normName in plan.anchorCharacters) sameCharacter = true
                    TagType.TAG -> if (normName in plan.anchorNonMegaTagKeys) {
                        nonMegaSharedTags++
                        val c = if (tag.count > 0) tag.count else plan.globalCountLookup(TagType.TAG, normName)
                        if (c in 1 until bestSharedNonMegaCount) {
                            bestSharedNonMegaCount = c
                        }
                    }
                    else -> Unit
                }
            }
        }
        val cosine = if (plan.anchorNorm > 1e-6 && candNormSq > 1e-6 && dot > 0.0) {
            (dot / (plan.anchorNorm * sqrt(candNormSq))).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val specificCount = plan.anchorNonMegaTagKeys.size
        val hasParodyOrChar = plan.anchorParodies.isNotEmpty() || plan.anchorCharacters.isNotEmpty()
        val passesSameCreator = (sameArtist || sameGroup) && when {
            !hasParodyOrChar && specificCount == 0 -> true
            sameParody || sameCharacter -> true
            specificCount >= 3 -> nonMegaSharedTags >= 2 || (nonMegaSharedTags >= 1 && cosine >= 0.16)
            else -> nonMegaSharedTags >= 1 && cosine >= 0.10
        }
        val passesCrossCreator =
            ((sameParody || sameCharacter) && cosine >= 0.16) ||
                (isBehavioralSeed && ((nonMegaSharedTags >= 1 && cosine >= 0.12) || sameParody || sameCharacter || (!hasParodyOrChar && specificCount == 0 && cosine >= 0.30))) ||
                (specificCount >= 4 && ((nonMegaSharedTags >= 2 && cosine >= 0.22) || (bestSharedNonMegaCount in 1..8_000 && cosine >= 0.26))) ||
                (specificCount in 1..3 && nonMegaSharedTags >= 1 && cosine >= 0.20) ||
                (!hasParodyOrChar && specificCount == 0 && cosine >= 0.38)
        val passesGate = isSeriesMatch || passesSameCreator || passesCrossCreator
        var score = cosine
        if (sameCharacter) score += SAME_CHARACTER_BONUS
        if (sameParody) score += SAME_PARODY_BONUS
        if (sameArtist) {
            score += if (cosine > 0.02 || sameParody || sameCharacter) SAME_ARTIST_THEMATIC_BONUS else SAME_ARTIST_WEAK_BONUS
        } else if (sameGroup) {
            score += if (cosine > 0.02 || sameParody || sameCharacter) SAME_GROUP_THEMATIC_BONUS else SAME_GROUP_WEAK_BONUS
        }
        if (isBehavioralSeed) score += BEHAVIORAL_SEED_BONUS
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
        mmrWindow: Int = 96,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?,
        isBehavioralSeedOf: (T) -> Boolean = { false }
    ): List<T> {
        if (candidates.isEmpty()) return candidates
        val seriesOut = ArrayList<T>()
        val pool = ArrayList<T>(candidates.size)
        for (item in candidates) {
            if (seriesPredicate(item)) seriesOut.add(item) else pool.add(item)
        }
        if (pool.isEmpty()) return seriesOut

        class VecNode(
            val item: T,
            val rel: Double,
            val weights: HashMap<String, Double>,
            val norm: Double,
            val creatorKey: String?,
            val isAnchorCreator: Boolean,
            var selected: Boolean = false
        )

        val nodes = ArrayList<VecNode>(pool.size)
        for (item in pool) {
            val tags = tagsOf(item)
            val rel = evaluateCandidate(
                plan = plan,
                candidateLanguage = languageOf(item),
                candidateTags = tags,
                rejectAvoided = false,
                isBehavioralSeed = isBehavioralSeedOf(item)
            ).coerceAtLeast(0.0)
            val vec = HashMap<String, Double>(16)
            var normSq = 0.0
            if (tags != null) {
                for (t in tags) {
                    val low = normalizeTagName(t.name)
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
                    creatorKey = primaryCreatorKey(tags),
                    isAnchorCreator = isAnchorCreator(plan, tags)
                )
            )
        }
        nodes.sortByDescending { it.rel }

        val targetLimit = mmrWindow.coerceAtLeast(24)
        val preCapped = ArrayList<VecNode>(minOf(nodes.size, targetLimit))
        var preAnchorCount = 0
        val preOtherCounts = HashMap<String, Int>(32)
        for (node in nodes) {
            if (node.isAnchorCreator) {
                if (preAnchorCount >= PRE_MMR_MAX_ANCHOR_CREATOR) continue
                preAnchorCount++
            } else if (node.creatorKey != null) {
                val cur = preOtherCounts[node.creatorKey] ?: 0
                if (cur >= PRE_MMR_MAX_OTHER_CREATOR) continue
                preOtherCounts[node.creatorKey] = cur + 1
            }
            preCapped.add(node)
            if (preCapped.size >= targetLimit) break
        }

        val selectedNodes = ArrayList<VecNode>(preCapped.size)
        val totalCreatorPicks = HashMap<String, Int>(32)
        var totalAnchorPicks = 0
        var slateAnchorPicks = 0
        val slateOtherPicks = HashMap<String, Int>(24)
        val diversity = (1.0 - lambda).coerceIn(0.0, 1.0)

        for (step in 0 until preCapped.size) {
            if (step > 0 && step % SLATE_WINDOW_SIZE == 0) {
                slateAnchorPicks = 0
                slateOtherPicks.clear()
            }
            var bestIdx = -1
            var bestMmr = Double.NEGATIVE_INFINITY
            val compareStart = (selectedNodes.size - 24).coerceAtLeast(0)
            for (i in 0 until preCapped.size) {
                val cand = preCapped[i]
                if (cand.selected) continue
                if (cand.isAnchorCreator) {
                    if (slateAnchorPicks >= MAX_ANCHOR_CREATOR_PER_SLATE) continue
                } else if (cand.creatorKey != null) {
                    if ((slateOtherPicks[cand.creatorKey] ?: 0) >= MAX_OTHER_CREATOR_PER_SLATE) continue
                }
                var maxRed = 0.0
                if (selectedNodes.isNotEmpty()) {
                    if (cand.norm > 1e-6) {
                        for (sIdx in compareStart until selectedNodes.size) {
                            val sel = selectedNodes[sIdx]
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
                    val prevSameCreator = if (cand.isAnchorCreator) {
                        totalAnchorPicks
                    } else if (cand.creatorKey != null) {
                        totalCreatorPicks[cand.creatorKey] ?: 0
                    } else {
                        0
                    }
                    if (prevSameCreator > 0) {
                        maxRed = (maxRed + CREATOR_SPACING_PENALTY * prevSameCreator).coerceAtMost(1.40)
                    }
                }
                val mmr = lambda * cand.rel - diversity * maxRed
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            val winner = preCapped[bestIdx]
            winner.selected = true
            selectedNodes.add(winner)
            if (winner.isAnchorCreator) {
                totalAnchorPicks++
                slateAnchorPicks++
            } else if (winner.creatorKey != null) {
                totalCreatorPicks[winner.creatorKey] = (totalCreatorPicks[winner.creatorKey] ?: 0) + 1
                slateOtherPicks[winner.creatorKey] = (slateOtherPicks[winner.creatorKey] ?: 0) + 1
            }
            seriesOut.add(winner.item)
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
        isSeriesOf: (T) -> Boolean = { false },
        isBehavioralSeedOf: (T) -> Boolean = { false }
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
                isSeriesMatch = isSeries,
                isBehavioralSeed = isBehavioralSeedOf(item)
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
        isSeriesTier: Boolean = false,
        isUnnumberedSeriesProbe: Boolean = false
    ) {
        val trimmed = query.trim()
        val dedupKey = "${sort.prefValue}|$trimmed"
        if (trimmed.isEmpty() || !seenQueries.add(dedupKey)) return
        tiers.add(QueryTier(tierNumber, label, trimmed, maxPages, sort, isSeriesTier, isUnnumberedSeriesProbe))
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
