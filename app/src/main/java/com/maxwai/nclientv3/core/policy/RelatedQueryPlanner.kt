package com.maxwai.nclientv3.core.policy

import com.maxwai.nclientv3.core.model.Language
import com.maxwai.nclientv3.core.model.Tag
import com.maxwai.nclientv3.core.model.TagStatus
import com.maxwai.nclientv3.core.model.TagType
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

object RelatedQueryPlanner {
    private const val UNKNOWN_TAG_COUNT_FALLBACK = 500
    private const val MAX_AVOIDED_QUERY_TAGS = 12
    private const val LANGUAGE_MATCH_BONUS = 0.35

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
    )

    fun isBoilerplate(tag: Tag?): Boolean {
        if (tag == null) return true
        val lower = tag.name.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return true
        if (tag.type == TagType.LANGUAGE || tag.type == TagType.CATEGORY || tag.type == TagType.UNKNOWN) {
            return true
        }
        return lower in BOILERPLATE_STOP_LIST
    }

    fun tagKey(tag: Tag): String {
        return "${tag.type.single}:${tag.name.trim().lowercase(Locale.ROOT)}"
    }

    fun computeTagWeight(tag: Tag?): Double {
        if (tag == null || isBoilerplate(tag)) return 0.0
        val lowerName = tag.name.trim().lowercase(Locale.ROOT)
        val typeMultiplier = when (tag.type) {
            TagType.PARODY -> if (lowerName == "original") return 0.0 else 4.2
            TagType.CHARACTER -> 4.0
            TagType.ARTIST -> 3.8
            TagType.GROUP -> 3.2
            TagType.TAG -> 2.2
            else -> return 0.0
        }
        val effectiveCount = if (tag.count > 0) tag.count else UNKNOWN_TAG_COUNT_FALLBACK
        val idf = 1.0 / ln(effectiveCount + 2.0)
        return typeMultiplier * idf
    }

    fun buildPlan(
        sourceGalleryId: Int,
        sourceTags: Collection<Tag>?,
        sourceLanguage: Language?,
        userOnlyLanguage: Language?,
        globalAvoidedTags: Collection<Tag>?
    ): Plan {
        val parodies = mutableListOf<WeightedTag>()
        val characters = mutableListOf<WeightedTag>()
        val artists = mutableListOf<WeightedTag>()
        val groups = mutableListOf<WeightedTag>()
        val contentTags = mutableListOf<WeightedTag>()
        val weightMap = HashMap<String, Double>()

        if (sourceTags != null) {
            for (tag in sourceTags) {
                val weight = computeTagWeight(tag)
                if (weight <= 0.0) continue
                val key = tagKey(tag)
                weightMap[key] = maxOf(weight, weightMap[key] ?: 0.0)
                val wt = WeightedTag(tag, weight)
                when (tag.type) {
                    TagType.PARODY -> parodies.add(wt)
                    TagType.CHARACTER -> characters.add(wt)
                    TagType.ARTIST -> artists.add(wt)
                    TagType.GROUP -> groups.add(wt)
                    TagType.TAG -> contentTags.add(wt)
                    else -> Unit
                }
            }
        }

        val comparator = compareByDescending<WeightedTag> { it.weight }.thenBy { it.tag.count }
        parodies.sortWith(comparator)
        characters.sortWith(comparator)
        artists.sortWith(comparator)
        groups.sortWith(comparator)
        contentTags.sortWith(comparator)

        val effectiveUserLang = normalizeLanguage(userOnlyLanguage)
        val effectiveSourceLang = normalizeLanguage(sourceLanguage)
        val preferredLang = if (effectiveUserLang != Language.ALL) effectiveUserLang else effectiveSourceLang
        val strictUserLang = effectiveUserLang != Language.ALL

        val avoidedKeys = HashSet<String>()
        val avoidedClauses = mutableListOf<String>()
        if (globalAvoidedTags != null) {
            for (t in globalAvoidedTags) {
                if (t.name.isBlank()) continue
                avoidedKeys.add(tagKey(t))
                if (avoidedClauses.size < MAX_AVOIDED_QUERY_TAGS) {
                    avoidedClauses.add(t.toQueryTag(TagStatus.AVOIDED))
                }
            }
        }

        val identityAnchors = mutableListOf<WeightedTag>()
        parodies.firstOrNull()?.let(identityAnchors::add)
        characters.firstOrNull()?.let(identityAnchors::add)
        artists.firstOrNull()?.let(identityAnchors::add)
        groups.firstOrNull()?.let(identityAnchors::add)
        identityAnchors.sortWith(comparator)

        val tiers = mutableListOf<QueryTier>()
        val seenQueries = LinkedHashSet<String>()

        val primaryAnchor = identityAnchors.firstOrNull()?.tag
        val topTag1 = contentTags.getOrNull(0)?.tag
        val topTag2 = contentTags.getOrNull(1)?.tag
        val topTag3 = contentTags.getOrNull(2)?.tag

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
        if (parodies.isNotEmpty()) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same parody",
                assembleQuery(listOf(parodies[0].tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                5
            )
        }
        if (characters.isNotEmpty()) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same character",
                assembleQuery(listOf(characters[0].tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                4
            )
        }
        if (artists.isNotEmpty()) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same artist",
                assembleQuery(listOf(artists[0].tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
                5
            )
        } else if (groups.isNotEmpty()) {
            addTierIfNew(
                tiers, seenQueries, 2, "Same group",
                assembleQuery(listOf(groups[0].tag.toQueryTag(TagStatus.ACCEPTED)), preferredLang, avoidedClauses),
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
            if (parodies.isNotEmpty()) {
                addTierIfNew(
                    tiers, seenQueries, 4, "All languages",
                    assembleQuery(listOf(parodies[0].tag.toQueryTag(TagStatus.ACCEPTED)), Language.ALL, avoidedClauses),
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
        var score = 0.0
        var overlapCount = 0
        var tagCount = 0
        if (candidateTags != null) {
            for (tag in candidateTags) {
                tagCount++
                val w = plan.tagWeights[tagKey(tag)]
                if (w != null && w > 0.0) {
                    score += w
                    overlapCount++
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
        data class Scored(val item: T, val score: Double, val order: Int)
        val scored = ArrayList<Scored>(candidates.size)
        for (i in candidates.indices) {
            val item = candidates[i]
            val id = idOf(item)
            if (id <= 0 || id == plan.sourceGalleryId || id in seenIds) continue
            val tags = tagsOf(item)
            if (removeAvoided && hasAvoidedTag(plan, tags)) continue
            seenIds.add(id)
            val score = scoreCandidate(plan, languageOf(item), tags)
            scored.add(Scored(item, score, i))
        }
        scored.sortWith(compareByDescending<Scored> { it.score }.thenBy { it.order })
        return scored.map { it.item }
    }

    private fun hasAvoidedTag(plan: Plan, tags: Collection<Tag>?): Boolean {
        if (tags.isNullOrEmpty() || plan.avoidedTagKeys.isEmpty()) return false
        return tags.any { tagKey(it) in plan.avoidedTagKeys }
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
        val parts = mutableListOf<String>()
        parts.addAll(positiveClauses)
        lang.queryTag?.let(parts::add)
        parts.addAll(avoidedClauses)
        return parts.joinToString(" ")
    }

    private fun normalizeLanguage(language: Language?): Language {
        return if (language == null || language == Language.UNKNOWN) Language.ALL else language
    }
}
