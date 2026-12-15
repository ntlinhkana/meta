package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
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
    private const val LANGUAGE_MATCH_BONUS = 0.25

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
        val maxPages: Int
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
        val avoidedTagKeys: Set<String>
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

    fun isBoilerplate(tag: Tag?): Boolean {
        if (tag == null) return true
        if (tag.type == TagType.LANGUAGE || tag.type == TagType.CATEGORY || tag.type == TagType.UNKNOWN) {
            return true
        }
        val lower = normalizeTagName(tag.name)
        if (lower.isEmpty()) return true
        return lower in BOILERPLATE_STOP_LIST
    }

    fun tagKey(tag: Tag): String {
        return "${tag.type.single}:${normalizeTagName(tag.name)}"
    }

    fun computeTagWeight(tag: Tag?): Double {
        if (tag == null) return 0.0
        val type = tag.type
        if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
            return 0.0
        }
        val lowerName = normalizeTagName(tag.name)
        return computeTagWeightNormalized(type, lowerName, tag.count)
    }

    private fun computeTagWeightNormalized(type: TagType, lowerName: String, count: Int): Double {
        if (lowerName.isEmpty() || lowerName in BOILERPLATE_STOP_LIST) return 0.0
        val typeMultiplier = when (type) {
            TagType.ARTIST -> 4.6
            TagType.CHARACTER -> 4.2
            TagType.PARODY -> if (lowerName == "original") return 0.0 else 4.0
            TagType.GROUP -> 3.6
            TagType.TAG -> 2.1
            else -> return 0.0
        }
        val isKnownMega = type == TagType.TAG && lowerName in MEGA_GENERIC_TAGS
        val effectiveCount = when {
            count > 0 -> count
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
        globalAvoidedTags: Collection<Tag>?
    ): Plan {
        var bestParody: WeightedTag? = null
        var bestCharacter: WeightedTag? = null
        var bestArtist: WeightedTag? = null
        var bestGroup: WeightedTag? = null
        val contentTags = ArrayList<WeightedTag>(16)
        val weightMap = HashMap<String, Double>()

        if (sourceTags != null) {
            for (tag in sourceTags) {
                val type = tag.type
                if (type == TagType.LANGUAGE || type == TagType.CATEGORY || type == TagType.UNKNOWN) {
                    continue
                }
                val lowerName = normalizeTagName(tag.name)
                val weight = computeTagWeightNormalized(type, lowerName, tag.count)
                if (weight <= 0.0) continue
                val key = "${type.single}:$lowerName"
                val prev = weightMap[key]
                if (prev == null || weight > prev) {
                    weightMap[key] = weight
                }
                val wt = WeightedTag(tag, weight)
                when (type) {
                    TagType.PARODY -> if (isBetterWeighted(wt, bestParody)) bestParody = wt
                    TagType.CHARACTER -> if (isBetterWeighted(wt, bestCharacter)) bestCharacter = wt
                    TagType.ARTIST -> if (isBetterWeighted(wt, bestArtist)) bestArtist = wt
                    TagType.GROUP -> if (isBetterWeighted(wt, bestGroup)) bestGroup = wt
                    TagType.TAG -> contentTags.add(wt)
                    else -> Unit
                }
            }
        }

        if (contentTags.size > 1) {
            contentTags.sortWith(WEIGHTED_TAG_COMPARATOR)
        }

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

        val tiers = ArrayList<QueryTier>(10)
        val seenQueries = LinkedHashSet<String>()

        val primaryAnchor = primaryAnchorWeighted?.tag
        val topTag1 = contentTags.getOrNull(0)?.tag
        val topTag2 = contentTags.getOrNull(1)?.tag
        val topTag3 = contentTags.getOrNull(2)?.tag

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
        if (topTag1 != null) {
            addTierIfNew(
                tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(listOf(topTag1.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                6
            )
        }
        if (topTag2 != null) {
            addTierIfNew(
                tiers, seenQueries, 4, "Broad discovery",
                assembleQuery(listOf(topTag2.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                6
            )
        }
        if (!strictUserLang && preferredLang != Language.ALL) {
            if (bestParody != null) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages",
                    assembleQuery(listOf(bestParody.tag.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, avoidedClauses),
                    4
                )
            } else if (topTag1 != null) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages",
                    assembleQuery(listOf(topTag1.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, avoidedClauses),
                    5
                )
            }
        }

        return Plan(sourceGalleryId, preferredLang, tiers, weightMap, avoidedKeys)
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
        var score = 0.0
        var overlapCount = 0
        var tagCount = 0
        val checkAvoided = rejectAvoided && plan.avoidedTagKeys.isNotEmpty()
        val avoidedMap = if (checkAvoided) plan.avoidedByType else null
        val weightsMap = if (plan.tagWeights.isNotEmpty()) plan.weightsByType else null

        if (candidateTags != null) {
            for (tag in candidateTags) {
                tagCount++
                val avoidedBucket = avoidedMap?.get(tag.type)
                val weightBucket = weightsMap?.get(tag.type)
                if (avoidedBucket == null && weightBucket == null) continue
                val normName = normalizeTagName(tag.name)
                if (avoidedBucket != null && normName in avoidedBucket) {
                    return Double.NEGATIVE_INFINITY
                }
                if (weightBucket != null) {
                    val w = weightBucket[normName]
                    if (w != null && w > 0.0) {
                        score += w
                        overlapCount++
                    }
                }
            }
        }
        if (overlapCount > 0) {
            score += (overlapCount * 0.25) / sqrt(tagCount + 1.0)
        }
        if (plan.preferredLanguage != Language.ALL && candidateLanguage == plan.preferredLanguage) {
            score += LANGUAGE_MATCH_BONUS
        }
        return score
    }

    fun <T> filterAndRankCandidates(
        plan: Plan,
        candidates: List<T>,
        seenIds: MutableSet<Int>,
        removeAvoided: Boolean,
        idOf: (T) -> Int,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?
    ): List<T> {
        class Scored(val item: T, val score: Double, val order: Int)
        val scored = ArrayList<Scored>(candidates.size)
        for (i in candidates.indices) {
            val item = candidates[i]
            val id = idOf(item)
            if (id <= 0 || id == plan.sourceGalleryId || id in seenIds) continue
            val tags = tagsOf(item)
            val score = evaluateCandidate(plan, languageOf(item), tags, rejectAvoided = removeAvoided)
            if (score == Double.NEGATIVE_INFINITY) continue
            seenIds.add(id)
            scored.add(Scored(item, score, i))
        }
        if (scored.size > 1) {
            scored.sortWith { a, b ->
                val cmp = b.score.compareTo(a.score)
                if (cmp != 0) cmp else a.order.compareTo(b.order)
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
        maxPages: Int
    ) {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !seenQueries.add(trimmed)) return
        tiers.add(QueryTier(tierNumber, label, trimmed, maxPages))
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
