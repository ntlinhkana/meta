package com.kana.meta.data.tags

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.WorkRelationClassifier
import com.kana.meta.data.nativebridge.PascalEngine
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

@Immutable
data class OfflineSimilarityRecommendations(
    val seriesInLibrary: List<GallerySummary> = emptyList(),
    val similarInLibrary: List<GallerySummary> = emptyList()
) {
    val isEmpty: Boolean
        get() = seriesInLibrary.isEmpty() && similarInLibrary.isEmpty()
}

@Immutable
data class EntityHistogramEntry(
    val name: String,
    val count: Int
)

object OfflineSimilarityEngine {
    private const val MMR_LAMBDA = 0.68f
    private const val MMR_DIVERSITY = 0.32f
    private const val MMR_POOL_CAP = 48
    private const val MIN_REL_SCORE = 0.075f

    fun encodeExternalFields(detail: GalleryDetail, preferredTitle: TitleType = TitleType.PRETTY): Pair<ByteArray, IntArray> {
        val fields = Array(CompactGalleryCorpus.FIELD_COUNT) { "" }
        fields[CompactGalleryCorpus.FIELD_TITLE] = GallerySummary.combineSearchTitles(
            detail.titlePretty,
            detail.titleEnglish,
            detail.titleJapanese
        ).ifBlank { detail.displayTitle(preferredTitle) }
        fields[CompactGalleryCorpus.FIELD_ARTIST] = detail.tags.forType(TagType.ARTIST).joinToString(" | ") { it.name }
        fields[CompactGalleryCorpus.FIELD_GROUP] = detail.tags.forType(TagType.GROUP).joinToString(" | ") { it.name }
        fields[CompactGalleryCorpus.FIELD_PARODY] = detail.tags.forType(TagType.PARODY).joinToString(" | ") { it.name }
        fields[CompactGalleryCorpus.FIELD_CHARACTER] = detail.tags.forType(TagType.CHARACTER).joinToString(" | ") { it.name }
        fields[CompactGalleryCorpus.FIELD_CATEGORY] = detail.tags.forType(TagType.CATEGORY).joinToString(" | ") { it.name }
        val langStr = if (detail.language != Language.UNKNOWN && detail.language != Language.ALL) {
            detail.language.name.lowercase(Locale.ROOT)
        } else {
            ""
        }
        fields[CompactGalleryCorpus.FIELD_LANGUAGE] = detail.tags.forType(TagType.LANGUAGE)
            .map { it.name }
            .ifEmpty { if (langStr.isNotEmpty()) listOf(langStr) else emptyList() }
            .joinToString(" | ")
        fields[CompactGalleryCorpus.FIELD_TAG] = detail.tags.forType(TagType.TAG).joinToString(" | ") { it.name }

        val offsets = IntArray(CompactGalleryCorpus.FIELD_COUNT + 1)
        val out = ByteArrayOutputStream(256)
        for (f in 0 until CompactGalleryCorpus.FIELD_COUNT) {
            offsets[f] = out.size()
            val text = fields[f]
            if (text.isNotEmpty()) {
                out.write(text.toByteArray(StandardCharsets.UTF_8))
            }
        }
        offsets[CompactGalleryCorpus.FIELD_COUNT] = out.size()
        return out.toByteArray() to offsets
    }

    fun decodeHistogramBuffer(raw: ByteArray?): List<EntityHistogramEntry> {
        if (raw == null || raw.size < 4) return emptyList()
        var pos = 0
        fun readI32(): Int {
            val v = (raw[pos].toInt() and 0xFF) or
                ((raw[pos + 1].toInt() and 0xFF) shl 8) or
                ((raw[pos + 2].toInt() and 0xFF) shl 16) or
                ((raw[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return v
        }
        fun readU16(): Int {
            val v = (raw[pos].toInt() and 0xFF) or ((raw[pos + 1].toInt() and 0xFF) shl 8)
            pos += 2
            return v
        }
        val count = readI32()
        if (count <= 0 || count > 4096) return emptyList()
        val out = ArrayList<EntityHistogramEntry>(count)
        for (i in 0 until count) {
            if (pos + 6 > raw.size) break
            val itemCount = readI32()
            val len = readU16()
            if (len < 0 || pos + len > raw.size) break
            val name = String(raw, pos, len, StandardCharsets.UTF_8)
            pos += len
            if (name.isNotEmpty() && itemCount > 0) {
                out.add(EntityHistogramEntry(name = name, count = itemCount))
            }
        }
        return out
    }

    fun recommendNativeOrFallback(
        corpusId: Int,
        anchorDetail: GalleryDetail,
        localItems: List<LocalGalleryItem>,
        localLookup: Map<Int, LocalGalleryItem>,
        preferredTitle: TitleType = TitleType.PRETTY,
        maxSeries: Int = 12,
        maxSimilar: Int = 16,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): OfflineSimilarityRecommendations {
        if (localItems.isEmpty() || (maxSeries <= 0 && maxSimilar <= 0)) {
            return OfflineSimilarityRecommendations()
        }
        if (PascalEngine.isAvailable && localLookup.isNotEmpty()) {
            val (fieldBytes, fieldOffsets) = encodeExternalFields(anchorDetail, preferredTitle)
            val packed = PascalEngine.recommendSimilarInCorpus(
                corpusId = corpusId,
                anchorGalleryId = anchorDetail.id,
                fieldsConcatUtf8 = fieldBytes,
                fieldOffsets = fieldOffsets,
                maxSeries = maxSeries,
                maxSimilar = maxSimilar
            )
            if (packed != null && packed.size >= 2) {
                val seriesCnt = packed[0].coerceAtLeast(0)
                val simCnt = packed[1].coerceAtLeast(0)
                if (2 + seriesCnt + simCnt <= packed.size) {
                    val seriesList = ArrayList<GallerySummary>(seriesCnt)
                    for (i in 0 until seriesCnt) {
                        val keyId = packed[2 + i]
                        val hit = localLookup[keyId] ?: continue
                        if (hit.folderPath != anchorDetail.localFolderPath) {
                            seriesList.add(hit.toSummary().withPreferredTitle(preferredTitle))
                        }
                    }
                    val simList = ArrayList<GallerySummary>(simCnt)
                    for (i in 0 until simCnt) {
                        val keyId = packed[2 + seriesCnt + i]
                        val hit = localLookup[keyId] ?: continue
                        if (hit.folderPath != anchorDetail.localFolderPath) {
                            simList.add(hit.toSummary().withPreferredTitle(preferredTitle))
                        }
                    }
                    val rawNativePool = ArrayList<GallerySummary>(seriesList.size + simList.size)
                    rawNativePool.addAll(seriesList)
                    rawNativePool.addAll(simList)
                    val classifiedNative = WorkRelationClassifier.classifyPool(
                        anchor = anchorDetail,
                        candidates = rawNativePool,
                        summaryOf = { it },
                        globalCountLookup = globalCountLookup
                    )
                    val excludedEditions = HashSet<String>(classifiedNative.sameWorkEditions.size * 2)
                    for (ed in classifiedNative.sameWorkEditions) {
                        if (ed.summary.id > 0) excludedEditions.add("id:${ed.summary.id}")
                        ed.summary.localFolderPath?.takeIf { it.isNotBlank() }?.let { excludedEditions.add("p:$it") }
                    }
                    fun isExcludedEdition(s: GallerySummary): Boolean {
                        if (s.id > 0 && "id:${s.id}" in excludedEditions) return true
                        val lp = s.localFolderPath
                        return !lp.isNullOrBlank() && "p:$lp" in excludedEditions
                    }
                    return OfflineSimilarityRecommendations(
                        seriesInLibrary = seriesList.filterNot(::isExcludedEdition),
                        similarInLibrary = simList.filterNot(::isExcludedEdition)
                    )
                }
            }
        }
        return recommendJvmFallback(
            anchorDetail = anchorDetail,
            localItems = localItems,
            preferredTitle = preferredTitle,
            maxSeries = maxSeries,
            maxSimilar = maxSimilar,
            globalCountLookup = globalCountLookup
        )
    }

    fun computeHistogramNativeOrFallback(
        corpusId: Int,
        fieldIdx: Int,
        localItems: List<LocalGalleryItem>,
        topK: Int = 50,
        mergeNameSwaps: Boolean = true
    ): List<EntityHistogramEntry> {
        if (localItems.isEmpty() || topK <= 0) return emptyList()
        if (PascalEngine.isAvailable) {
            val raw = PascalEngine.computeEntityHistogram(corpusId, fieldIdx, topK, mergeNameSwaps)
            if (raw != null && raw.size >= 4) {
                return decodeHistogramBuffer(raw)
            }
        }
        return computeHistogramJvmFallback(fieldIdx, localItems, topK, mergeNameSwaps)
    }

    fun canonicalizeTwoTokenSwapKey(rawName: String): String {
        val clean = rawName.trim().lowercase(Locale.ROOT)
        val space = clean.indexOf(' ')
        if (space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0) {
            return clean
        }
        val a = clean.substring(0, space)
        val b = clean.substring(space + 1)
        return if (a <= b) "$a $b" else "$b $a"
    }

    private fun computeHistogramJvmFallback(
        fieldIdx: Int,
        localItems: List<LocalGalleryItem>,
        topK: Int,
        mergeNameSwaps: Boolean
    ): List<EntityHistogramEntry> {
        val countsByKey = HashMap<String, Int>()
        val displayFormsByKey = HashMap<String, HashMap<String, Int>>()
        val swapEligible = mergeNameSwaps &&
            (fieldIdx == CompactGalleryCorpus.FIELD_ARTIST || fieldIdx == CompactGalleryCorpus.FIELD_CHARACTER)

        for (item in localItems) {
            val values: List<String> = when (fieldIdx) {
                CompactGalleryCorpus.FIELD_ARTIST -> item.tags.forType(TagType.ARTIST).map { it.name }
                CompactGalleryCorpus.FIELD_GROUP -> item.tags.forType(TagType.GROUP).map { it.name }
                CompactGalleryCorpus.FIELD_PARODY -> item.tags.forType(TagType.PARODY).map { it.name }
                CompactGalleryCorpus.FIELD_CHARACTER -> item.tags.forType(TagType.CHARACTER).map { it.name }
                CompactGalleryCorpus.FIELD_CATEGORY -> item.tags.forType(TagType.CATEGORY).map { it.name }
                CompactGalleryCorpus.FIELD_LANGUAGE -> {
                    val tags = item.tags.forType(TagType.LANGUAGE).map { it.name }
                    if (tags.isNotEmpty()) tags
                    else if (item.language != Language.UNKNOWN && item.language != Language.ALL) {
                        listOf(item.language.name.lowercase(Locale.ROOT))
                    } else emptyList()
                }
                CompactGalleryCorpus.FIELD_TAG -> item.tags.forType(TagType.TAG).map { it.name }
                else -> emptyList()
            }
            val seenInItem = HashSet<String>(values.size + 2)
            for (v in values) {
                val trimmed = v.trim()
                if (trimmed.isEmpty()) continue
                val key = if (swapEligible) canonicalizeTwoTokenSwapKey(trimmed) else trimmed.lowercase(Locale.ROOT)
                if (!seenInItem.add(key)) continue
                countsByKey[key] = (countsByKey[key] ?: 0) + 1
                val forms = displayFormsByKey.getOrPut(key) { HashMap(2) }
                forms[trimmed] = (forms[trimmed] ?: 0) + 1
            }
        }

        val entries = ArrayList<EntityHistogramEntry>(countsByKey.size)
        for ((key, total) in countsByKey) {
            val bestDisplay = displayFormsByKey[key]?.maxByOrNull { it.value }?.key ?: key
            entries.add(EntityHistogramEntry(name = bestDisplay, count = total))
        }
        entries.sortWith(compareByDescending<EntityHistogramEntry> { it.count }.thenBy { it.name })
        return if (entries.size > topK) entries.subList(0, topK) else entries
    }

    private fun fieldMultiplierFor(type: TagType, lowerName: String): Float = when (type) {
        TagType.ARTIST -> 4.20f
        TagType.GROUP -> 3.20f
        TagType.CHARACTER -> 3.30f
        TagType.PARODY -> if (lowerName == "original") 0.14f else 3.00f
        TagType.TAG -> if (RelatedQueryPlanner.isBoilerplateName(lowerName)) 0.04f else 2.05f
        TagType.CATEGORY -> 0.08f
        TagType.LANGUAGE -> 0.04f
        else -> 0f
    }

    private fun buildEntityKeys(tags: com.kana.meta.core.model.TagList): Set<String> {
        val all = tags.allTags
        if (all.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>(all.size)
        for (t in all) {
            val low = t.name.trim().lowercase(Locale.ROOT)
            if (low.isEmpty()) continue
            val mult = fieldMultiplierFor(t.type, low)
            if (mult > 0f) {
                out.add("${t.type.id}:$low")
            }
        }
        return out
    }

    private fun recommendJvmFallback(
        anchorDetail: GalleryDetail,
        localItems: List<LocalGalleryItem>,
        preferredTitle: TitleType,
        maxSeries: Int,
        maxSimilar: Int,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): OfflineSimilarityRecommendations {
        val n = localItems.size
        val docFreq = HashMap<String, Int>(n * 6)
        val itemEntitySets = ArrayList<Set<String>>(n)
        for (item in localItems) {
            val keys = buildEntityKeys(item.tags)
            itemEntitySets.add(keys)
            for (k in keys) {
                docFreq[k] = (docFreq[k] ?: 0) + 1
            }
        }

        val globalCountsByKey = HashMap<String, Int>(docFreq.size * 2)
        for (item in localItems) {
            for (t in item.tags.allTags) {
                if (t.count > 0) {
                    val key = "${t.type.id}:${t.name.trim().lowercase(Locale.ROOT)}"
                    val prev = globalCountsByKey[key] ?: 0
                    if (t.count > prev) globalCountsByKey[key] = t.count
                }
            }
        }
        for (t in anchorDetail.tags.allTags) {
            if (t.count > 0) {
                val key = "${t.type.id}:${t.name.trim().lowercase(Locale.ROOT)}"
                val prev = globalCountsByKey[key] ?: 0
                if (t.count > prev) globalCountsByKey[key] = t.count
            }
        }

        val weightSqByKey = HashMap<String, Float>(docFreq.size * 2)
        val nonMegaContentKeys = HashSet<String>(docFreq.size)
        for ((key, df) in docFreq) {
            val colon = key.indexOf(':')
            val typeId = key.substring(0, colon).toIntOrNull() ?: TagType.TAG.id
            val type = TagType.fromId(typeId)
            val name = key.substring(colon + 1)
            val mult = fieldMultiplierFor(type, name)
            val localIdf = sqrt((ln((n + 1.0) / (df + 0.5)) + 1.0)).toFloat()
            val gCount = globalCountLookup(type, name).takeIf { it > 0 } ?: (globalCountsByKey[key] ?: 0)
            val globalFactor = if (type == TagType.CATEGORY || type == TagType.LANGUAGE) {
                0.25f
            } else if (gCount > 0) {
                val rawG = ln(580_001.0 / (gCount + 10.0)).coerceIn(0.18, 9.50)
                val normG = (rawG / 4.20).toFloat()
                if (type == TagType.TAG) {
                    when {
                        gCount >= 90_000 -> 0.07f
                        gCount >= 45_000 -> 0.20f
                        gCount >= 18_000 -> 0.52f * normG
                        else -> normG * normG
                    }
                } else {
                    0.85f + 0.18f * normG
                }
            } else if (type == TagType.TAG && name in RelatedQueryPlanner.MEGA_GENERIC_TAGS) {
                0.12f
            } else {
                1.0f
            }
            val w = mult * localIdf * globalFactor
            weightSqByKey[key] = w * w
            if (type == TagType.TAG && mult > 1.0f && globalFactor >= 0.25f) {
                nonMegaContentKeys.add(key)
            }
        }

        val anchorKeys = buildEntityKeys(anchorDetail.tags)
        var anchorNormSq = 0f
        for (k in anchorKeys) {
            anchorNormSq += weightSqByKey[k] ?: 1.5f
        }
        val anchorNorm = if (anchorNormSq > 0f) sqrt(anchorNormSq) else 0f
        val anchorArtists = anchorDetail.tags.forType(TagType.ARTIST).mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
        val anchorGroups = anchorDetail.tags.forType(TagType.GROUP).mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
        val anchorParodies = anchorDetail.tags.forType(TagType.PARODY)
            .mapNotNullTo(HashSet()) { t -> t.name.lowercase(Locale.ROOT).takeIf { it != "original" } }
        val anchorCharacters = anchorDetail.tags.forType(TagType.CHARACTER)
            .mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }

        val itemNorms = FloatArray(n)
        for (i in 0 until n) {
            var sq = 0f
            for (k in itemEntitySets[i]) {
                sq += weightSqByKey[k] ?: 0f
            }
            itemNorms[i] = if (sq > 0f) sqrt(sq) else 0f
        }

        class SeriesPick(val item: LocalGalleryItem, val summary: GallerySummary, val partNumber: Int?, val score: Double)
        class SimCand(val idx: Int, val item: LocalGalleryItem, val rel: Float, var selected: Boolean = false)

        val indexedSummaries = ArrayList<Pair<Int, GallerySummary>>(n)
        for (i in 0 until n) {
            val item = localItems[i]
            if ((anchorDetail.id > 0 && item.id == anchorDetail.id) ||
                (!anchorDetail.localFolderPath.isNullOrBlank() && item.folderPath == anchorDetail.localFolderPath)
            ) {
                continue
            }
            indexedSummaries.add(i to item.toSummary())
        }
        val poolClassified = WorkRelationClassifier.classifyPool(
            anchor = anchorDetail,
            candidates = indexedSummaries,
            summaryOf = { it.second },
            globalCountLookup = globalCountLookup
        )
        val editionIndices = HashSet<Int>(poolClassified.sameWorkEditions.size * 2)
        for (ed in poolClassified.sameWorkEditions) {
            editionIndices.add(ed.item.first)
        }
        val seriesByIndex = HashMap<Int, Pair<Int?, Double>>(poolClassified.seriesSiblings.size)
        for (sib in poolClassified.seriesSiblings) {
            seriesByIndex[sib.item.first] = sib.classification.resolvedCandidatePart to sib.classification.confidence
        }

        val seriesPicks = ArrayList<SeriesPick>()
        val simPool = ArrayList<SimCand>()

        for ((i, candSummary) in indexedSummaries) {
            if (i in editionIndices) continue
            val item = localItems[i]

            val sameCreator = item.tags.forType(TagType.ARTIST).any { it.name.lowercase(Locale.ROOT) in anchorArtists } ||
                item.tags.forType(TagType.GROUP).any { it.name.lowercase(Locale.ROOT) in anchorGroups }
            val sameParody = item.tags.forType(TagType.PARODY).any { it.name.lowercase(Locale.ROOT) in anchorParodies }
            val sameChar = item.tags.forType(TagType.CHARACTER).any { it.name.lowercase(Locale.ROOT) in anchorCharacters }

            val serInfo = if (maxSeries > 0) seriesByIndex[i] else null
            if (serInfo != null) {
                seriesPicks.add(SeriesPick(item, candSummary, serInfo.first, serInfo.second))
                continue
            }

            if (anchorNorm > 1e-6f && itemNorms[i] > 1e-6f) {
                var dot = 0f
                var nonMegaShared = 0
                for (k in itemEntitySets[i]) {
                    if (k in anchorKeys) {
                        dot += weightSqByKey[k] ?: 1.5f
                        if (k in nonMegaContentKeys) nonMegaShared++
                    }
                }
                if (dot > 0f) {
                    val cosine = dot / (anchorNorm * itemNorms[i])
                    val passesGate = sameCreator ||
                        ((sameParody || sameChar) && cosine >= 0.14f) ||
                        (nonMegaShared >= 2 && cosine >= 0.24f)
                    if (passesGate) {
                        var rel = cosine
                        if (sameCreator) rel += 0.08f
                        if (sameParody) rel += 0.05f
                        if (rel >= MIN_REL_SCORE) {
                            simPool.add(SimCand(i, item, rel))
                        }
                    }
                }
            }
        }

        seriesPicks.sortWith(
            compareBy<SeriesPick> { it.partNumber == null }
                .thenBy { it.partNumber ?: Int.MAX_VALUE }
                .thenByDescending { it.score }
        )
        val seriesOut = seriesPicks.take(maxSeries.coerceAtLeast(0)).map { it.summary.withPreferredTitle(preferredTitle) }

        simPool.sortByDescending { it.rel }
        val topPool = if (simPool.size > MMR_POOL_CAP) simPool.subList(0, MMR_POOL_CAP) else simPool
        val simOut = ArrayList<GallerySummary>(maxSimilar.coerceAtLeast(0))

        for (step in 0 until maxSimilar.coerceAtLeast(0)) {
            var bestIdx = -1
            var bestMmr = -1e9f
            for (cIdx in topPool.indices) {
                val cand = topPool[cIdx]
                if (cand.selected) continue
                var maxRed = 0f
                if (step > 0) {
                    val candSet = itemEntitySets[cand.idx]
                    val candNorm = itemNorms[cand.idx]
                    for (sIdx in topPool.indices) {
                        val sel = topPool[sIdx]
                        if (!sel.selected) continue
                        val selNorm = itemNorms[sel.idx]
                        if (candNorm > 1e-6f && selNorm > 1e-6f) {
                            var dot = 0f
                            val selSet = itemEntitySets[sel.idx]
                            for (k in candSet) {
                                if (k in selSet) dot += weightSqByKey[k] ?: 0f
                            }
                            val sim = (dot / (candNorm * selNorm)).coerceAtMost(1f)
                            if (sim > maxRed) maxRed = sim
                        }
                    }
                }
                val mmr = MMR_LAMBDA * cand.rel - MMR_DIVERSITY * maxRed
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = cIdx
                }
            }
            if (bestIdx < 0) break
            topPool[bestIdx].selected = true
            simOut.add(topPool[bestIdx].item.toSummary().withPreferredTitle(preferredTitle))
        }

        return OfflineSimilarityRecommendations(
            seriesInLibrary = seriesOut,
            similarInLibrary = simOut
        )
    }
}
