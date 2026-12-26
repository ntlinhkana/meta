package com.kana.meta.data.tags

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.RelatedQueryPlanner
import com.kana.meta.core.policy.SeriesStemPolicy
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
    private const val MMR_POOL_CAP = 64
    private const val MIN_REL_SCORE = 0.075f
    private const val SLATE_WINDOW_SIZE = 20
    private const val MAX_ANCHOR_CREATOR_PER_SLATE = 3
    private const val MAX_OTHER_CREATOR_PER_SLATE = 2
    private const val PRE_MMR_MAX_ANCHOR_CREATOR = 6
    private const val PRE_MMR_MAX_OTHER_CREATOR = 4
    private const val CREATOR_SPACING_PENALTY = 0.28f

    fun encodeExternalFields(detail: GalleryDetail, preferredTitle: TitleType = TitleType.PRETTY): Pair<ByteArray, IntArray> {
        val fields = Array(CompactGalleryCorpus.FIELD_COUNT) { "" }
        val titleVariants = ArrayList<String>(5)
        val seenTitleKeys = HashSet<String>(6)
        fun addTitleVariant(raw: String?) {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return
            if (seenTitleKeys.add(trimmed.lowercase(Locale.ROOT))) {
                titleVariants.add(trimmed)
            }
        }
        addTitleVariant(detail.titleJapanese)
        for (cand in SeriesStemPolicy.extractLatinTitleCandidates(
            titlePretty = detail.titlePretty,
            titleEnglish = detail.titleEnglish
        )) {
            addTitleVariant(cand)
        }
        fields[CompactGalleryCorpus.FIELD_TITLE] = titleVariants.joinToString(" | ").ifBlank {
            GallerySummary.combineSearchTitles(
                detail.titleJapanese,
                detail.titleEnglish,
                detail.titlePretty
            ).ifBlank { detail.displayTitle(preferredTitle) }
        }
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

    private fun readLittleEndianInt(raw: ByteArray, offset: Int): Int {
        return (raw[offset].toInt() and 0xFF) or
            ((raw[offset + 1].toInt() and 0xFF) shl 8) or
            ((raw[offset + 2].toInt() and 0xFF) shl 16) or
            ((raw[offset + 3].toInt() and 0xFF) shl 24)
    }

    fun decodeHistogramBuffer(raw: ByteArray?): List<EntityHistogramEntry> {
        if (raw == null || raw.size < 4) return emptyList()
        var pos = 0
        fun readI32(): Int {
            val v = readLittleEndianInt(raw, pos)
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
            val anchorPath = anchorDetail.localFolderPath?.takeIf { it.isNotBlank() }
            val resolvedAnchorKey = if (anchorDetail.id > 0) {
                val directHit = localLookup[anchorDetail.id]
                if (anchorPath != null && directHit != null && directHit.folderPath != anchorPath) {
                    localLookup.entries.firstOrNull { it.value.folderPath == anchorPath }?.key ?: anchorDetail.id
                } else {
                    anchorDetail.id
                }
            } else if (anchorPath != null) {
                localLookup.entries.firstOrNull { it.value.folderPath == anchorPath }?.key ?: 0
            } else {
                0
            }
            val (fieldBytes, fieldOffsets) = encodeExternalFields(anchorDetail, preferredTitle)
            val packed = PascalEngine.recommendSimilarInCorpus(
                corpusId = corpusId,
                anchorGalleryId = resolvedAnchorKey,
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
                    val mergedSeries = ArrayList<GallerySummary>(classifiedNative.seriesSiblings.size)
                    val seriesKeys = HashSet<String>(classifiedNative.seriesSiblings.size * 2)
                    fun keyOf(s: GallerySummary): String? {
                        if (s.id > 0) return "id:${s.id}"
                        val lp = s.localFolderPath?.takeIf { it.isNotBlank() } ?: return null
                        return "p:$lp"
                    }
                    for (sib in classifiedNative.seriesSiblings) {
                        val s = sib.summary
                        if (isExcludedEdition(s)) continue
                        val k = keyOf(s)
                        if (k == null || seriesKeys.add(k)) mergedSeries.add(s)
                    }
                    val remainingSim = simList.filterNot { s ->
                        if (isExcludedEdition(s)) return@filterNot true
                        val k = keyOf(s)
                        k != null && k in seriesKeys
                    }
                    return OfflineSimilarityRecommendations(
                        seriesInLibrary = mergedSeries,
                        similarInLibrary = remainingSim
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
            if (raw != null && raw.size >= 4 && readLittleEndianInt(raw, 0) > 0) {
                val decoded = decodeHistogramBuffer(raw)
                if (decoded.isNotEmpty()) {
                    return decoded
                }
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

    fun compareUtf8UnsignedAsc(a: String, b: String): Int {
        if (a == b) return 0
        val ba = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        val minLen = minOf(ba.size, bb.size)
        for (i in 0 until minLen) {
            val ua = ba[i].toInt() and 0xFF
            val ub = bb[i].toInt() and 0xFF
            if (ua != ub) return ua - ub
        }
        return ba.size - bb.size
    }

    fun computeEntityHistogramFromFieldLists(
        fieldIdx: Int,
        galleryFieldValues: List<List<String>>,
        topK: Int = 50,
        mergeNameSwaps: Boolean = true
    ): List<EntityHistogramEntry> {
        if (galleryFieldValues.isEmpty() || topK <= 0) return emptyList()
        val swapEligible = mergeNameSwaps &&
            (fieldIdx == CompactGalleryCorpus.FIELD_ARTIST || fieldIdx == CompactGalleryCorpus.FIELD_CHARACTER)

        val rawCountsByLower = HashMap<String, Int>()
        val origByLower = HashMap<String, String>()
        val perGalleryLowers = ArrayList<List<String>>(galleryFieldValues.size)

        for (rawValues in galleryFieldValues) {
            if (rawValues.isEmpty()) continue
            val seenLowerInGallery = HashSet<String>(rawValues.size + 2)
            val lowers = ArrayList<String>(rawValues.size)
            for (v in rawValues) {
                val trimmed = v.trim()
                if (trimmed.isEmpty()) continue
                val low = trimmed.lowercase(Locale.ROOT)
                if (!origByLower.containsKey(low)) {
                    origByLower[low] = trimmed
                }
                if (seenLowerInGallery.add(low)) {
                    lowers.add(low)
                    rawCountsByLower[low] = (rawCountsByLower[low] ?: 0) + 1
                }
            }
            if (lowers.isNotEmpty()) {
                perGalleryLowers.add(lowers)
            }
        }

        if (rawCountsByLower.isEmpty()) return emptyList()

        val canonicalLower = HashMap<String, String>(rawCountsByLower.size)
        if (swapEligible) {
            val groupWinnerBySwapKey = HashMap<String, String>(rawCountsByLower.size)
            for ((low, rawCount) in rawCountsByLower) {
                val swapKey = canonicalizeTwoTokenSwapKey(low)
                val existing = groupWinnerBySwapKey[swapKey]
                if (existing == null) {
                    groupWinnerBySwapKey[swapKey] = low
                } else {
                    val existingCount = rawCountsByLower[existing] ?: 0
                    val existingOrig = origByLower[existing] ?: existing
                    val curOrig = origByLower[low] ?: low
                    val curWins = rawCount > existingCount ||
                        (rawCount == existingCount && compareUtf8UnsignedAsc(curOrig, existingOrig) < 0)
                    if (curWins) {
                        groupWinnerBySwapKey[swapKey] = low
                    }
                }
            }
            for (low in rawCountsByLower.keys) {
                val swapKey = canonicalizeTwoTokenSwapKey(low)
                canonicalLower[low] = groupWinnerBySwapKey[swapKey] ?: low
            }
        } else {
            for (low in rawCountsByLower.keys) {
                canonicalLower[low] = low
            }
        }

        val finalCountsByCanonical = HashMap<String, Int>(canonicalLower.size)
        for (lowers in perGalleryLowers) {
            val seenCanonInGallery = HashSet<String>(lowers.size + 2)
            for (low in lowers) {
                val canon = canonicalLower[low] ?: low
                if (seenCanonInGallery.add(canon)) {
                    finalCountsByCanonical[canon] = (finalCountsByCanonical[canon] ?: 0) + 1
                }
            }
        }

        val entries = ArrayList<EntityHistogramEntry>(finalCountsByCanonical.size)
        for ((canon, total) in finalCountsByCanonical) {
            val display = origByLower[canon] ?: canon
            entries.add(EntityHistogramEntry(name = display, count = total))
        }
        entries.sortWith { a, b ->
            val cmpCount = b.count.compareTo(a.count)
            if (cmpCount != 0) cmpCount else compareUtf8UnsignedAsc(a.name, b.name)
        }
        return if (entries.size > topK) entries.subList(0, topK) else entries
    }

    private fun computeHistogramJvmFallback(
        fieldIdx: Int,
        localItems: List<LocalGalleryItem>,
        topK: Int,
        mergeNameSwaps: Boolean
    ): List<EntityHistogramEntry> {
        val perGalleryValues = ArrayList<List<String>>(localItems.size)
        for (item in localItems) {
            val values: List<String> = when (fieldIdx) {
                CompactGalleryCorpus.FIELD_ARTIST -> {
                    val tags = item.tags.forType(TagType.ARTIST).map { it.name }
                    val fallback = item.sortArtist.trim()
                    if (fallback.isNotEmpty()) tags + fallback else tags
                }
                CompactGalleryCorpus.FIELD_GROUP -> {
                    val tags = item.tags.forType(TagType.GROUP).map { it.name }
                    val fallback = item.sortGroup.trim()
                    if (fallback.isNotEmpty()) tags + fallback else tags
                }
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
            if (values.isNotEmpty()) {
                perGalleryValues.add(values)
            }
        }
        return computeEntityHistogramFromFieldLists(
            fieldIdx = fieldIdx,
            galleryFieldValues = perGalleryValues,
            topK = topK,
            mergeNameSwaps = mergeNameSwaps
        )
    }

    private fun fieldMultiplierFor(type: TagType, lowerName: String): Float = when (type) {
        TagType.CHARACTER -> 3.60f
        TagType.PARODY -> if (lowerName == "original") 0.0f else 3.40f
        TagType.TAG -> if (RelatedQueryPlanner.isBoilerplateName(lowerName)) 0.0f else 2.25f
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
        var anchorNonMegaCount = 0
        for (k in anchorKeys) {
            anchorNormSq += weightSqByKey[k] ?: 1.5f
            if (k in nonMegaContentKeys) {
                anchorNonMegaCount++
            } else if (k.startsWith("${TagType.TAG.id}:")) {
                val tagName = k.substring(k.indexOf(':') + 1)
                val gCount = globalCountLookup(TagType.TAG, tagName).takeIf { it > 0 } ?: (globalCountsByKey[k] ?: 0)
                if (!RelatedQueryPlanner.isBoilerplateName(tagName) &&
                    tagName !in RelatedQueryPlanner.MEGA_GENERIC_TAGS &&
                    (gCount <= 0 || gCount < 45_000)
                ) {
                    anchorNonMegaCount++
                }
            }
        }
        val anchorNorm = if (anchorNormSq > 0f) sqrt(anchorNormSq) else 0f
        val anchorCreatorKeys = HashSet<String>(4)
        for (a in anchorDetail.tags.forType(TagType.ARTIST)) {
            RelatedQueryPlanner.canonicalCreatorKey(a.name).takeIf { it.isNotEmpty() }?.let(anchorCreatorKeys::add)
        }
        for (g in anchorDetail.tags.forType(TagType.GROUP)) {
            RelatedQueryPlanner.canonicalCreatorKey(g.name).takeIf { it.isNotEmpty() }?.let(anchorCreatorKeys::add)
        }
        val anchorParodies = anchorDetail.tags.forType(TagType.PARODY)
            .mapNotNullTo(HashSet()) { t -> t.name.lowercase(Locale.ROOT).takeIf { it != "original" } }
        val anchorCharacters = anchorDetail.tags.forType(TagType.CHARACTER)
            .mapTo(HashSet()) { it.name.lowercase(Locale.ROOT) }
        val anchorHasParodyOrChar = anchorParodies.isNotEmpty() || anchorCharacters.isNotEmpty()

        val itemNorms = FloatArray(n)
        for (i in 0 until n) {
            var sq = 0f
            for (k in itemEntitySets[i]) {
                sq += weightSqByKey[k] ?: 0f
            }
            itemNorms[i] = if (sq > 0f) sqrt(sq) else 0f
        }

        class SeriesPick(val item: LocalGalleryItem, val summary: GallerySummary, val partNumber: Int?, val score: Double)
        class SimCand(
            val idx: Int,
            val item: LocalGalleryItem,
            val rel: Float,
            val creatorKey: String?,
            val isAnchorCreator: Boolean,
            var selected: Boolean = false
        )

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

            val itemTags = item.tags.allTags
            val sameCreator = itemTags.any {
                (it.type == TagType.ARTIST || it.type == TagType.GROUP) &&
                    RelatedQueryPlanner.canonicalCreatorKey(it.name) in anchorCreatorKeys
            }
            val sameParody = item.tags.forType(TagType.PARODY).any { it.name.lowercase(Locale.ROOT) in anchorParodies }
            val sameChar = item.tags.forType(TagType.CHARACTER).any { it.name.lowercase(Locale.ROOT) in anchorCharacters }

            val serInfo = if (maxSeries > 0) seriesByIndex[i] else null
            if (serInfo != null) {
                seriesPicks.add(SeriesPick(item, candSummary, serInfo.first, serInfo.second))
                continue
            }

            val sparseSameCreator = sameCreator && !anchorHasParodyOrChar && anchorNonMegaCount == 0
            val hasPositiveNorms = anchorNorm > 1e-6f && itemNorms[i] > 1e-6f
            if (hasPositiveNorms || sparseSameCreator) {
                var dot = 0f
                var nonMegaShared = 0
                if (hasPositiveNorms) {
                    for (k in itemEntitySets[i]) {
                        if (k in anchorKeys) {
                            dot += weightSqByKey[k] ?: 1.5f
                            if (k in nonMegaContentKeys) nonMegaShared++
                        }
                    }
                }
                if (dot > 0f || sparseSameCreator) {
                    val cosine = if (hasPositiveNorms && dot > 0f) {
                        (dot / (anchorNorm * itemNorms[i])).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val passesSameCreator = sameCreator && when {
                        sparseSameCreator -> true
                        sameParody || sameChar -> true
                        anchorNonMegaCount >= 3 -> nonMegaShared >= 2 || (nonMegaShared >= 1 && cosine >= 0.16f)
                        else -> nonMegaShared >= 1 && cosine >= 0.10f
                    }
                    val passesCrossCreator =
                        ((sameParody || sameChar) && cosine >= 0.16f) ||
                            (anchorNonMegaCount >= 4 && ((nonMegaShared >= 2 && cosine >= 0.22f) || (nonMegaShared >= 1 && cosine >= 0.28f))) ||
                            (anchorNonMegaCount in 1..3 && nonMegaShared >= 1 && cosine >= 0.20f) ||
                            (!anchorHasParodyOrChar && anchorNonMegaCount == 0 && cosine >= 0.38f)
                    if (passesSameCreator || passesCrossCreator) {
                        var rel = cosine
                        if (sameChar) rel += 0.08f
                        if (sameParody) rel += 0.06f
                        if (sameCreator) {
                            rel += when {
                                cosine > 0.02f || sameParody || sameChar -> 0.10f
                                sparseSameCreator -> 0.085f
                                else -> 0.04f
                            }
                        }
                        if (rel >= MIN_REL_SCORE) {
                            simPool.add(
                                SimCand(
                                    idx = i,
                                    item = item,
                                    rel = rel,
                                    creatorKey = RelatedQueryPlanner.primaryCreatorKey(itemTags),
                                    isAnchorCreator = sameCreator
                                )
                            )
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
        val topPool = ArrayList<SimCand>(minOf(simPool.size, MMR_POOL_CAP))
        var preAnchorCount = 0
        val preOtherCounts = HashMap<String, Int>(24)
        for (cand in simPool) {
            if (cand.isAnchorCreator) {
                if (preAnchorCount >= PRE_MMR_MAX_ANCHOR_CREATOR) continue
                preAnchorCount++
            } else if (cand.creatorKey != null) {
                val cur = preOtherCounts[cand.creatorKey] ?: 0
                if (cur >= PRE_MMR_MAX_OTHER_CREATOR) continue
                preOtherCounts[cand.creatorKey] = cur + 1
            }
            topPool.add(cand)
            if (topPool.size >= MMR_POOL_CAP) break
        }

        val simOut = ArrayList<GallerySummary>(maxSimilar.coerceAtLeast(0))
        val totalCreatorPicks = HashMap<String, Int>(24)
        var totalAnchorPicks = 0
        var slateAnchorPicks = 0
        val slateOtherPicks = HashMap<String, Int>(24)

        for (step in 0 until maxSimilar.coerceAtLeast(0)) {
            if (step > 0 && step % SLATE_WINDOW_SIZE == 0) {
                slateAnchorPicks = 0
                slateOtherPicks.clear()
            }
            var bestIdx = -1
            var bestMmr = -1e9f
            for (cIdx in topPool.indices) {
                val cand = topPool[cIdx]
                if (cand.selected) continue
                if (cand.isAnchorCreator) {
                    if (slateAnchorPicks >= MAX_ANCHOR_CREATOR_PER_SLATE) continue
                } else if (cand.creatorKey != null) {
                    if ((slateOtherPicks[cand.creatorKey] ?: 0) >= MAX_OTHER_CREATOR_PER_SLATE) continue
                }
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
                    val prevSameCreator = if (cand.isAnchorCreator) {
                        totalAnchorPicks
                    } else if (cand.creatorKey != null) {
                        totalCreatorPicks[cand.creatorKey] ?: 0
                    } else {
                        0
                    }
                    if (prevSameCreator > 0) {
                        maxRed = (maxRed + CREATOR_SPACING_PENALTY * prevSameCreator).coerceAtMost(1.40f)
                    }
                }
                val mmr = MMR_LAMBDA * cand.rel - MMR_DIVERSITY * maxRed
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = cIdx
                }
            }
            if (bestIdx < 0) break
            val winner = topPool[bestIdx]
            winner.selected = true
            if (winner.isAnchorCreator) {
                totalAnchorPicks++
                slateAnchorPicks++
            } else if (winner.creatorKey != null) {
                totalCreatorPicks[winner.creatorKey] = (totalCreatorPicks[winner.creatorKey] ?: 0) + 1
                slateOtherPicks[winner.creatorKey] = (slateOtherPicks[winner.creatorKey] ?: 0) + 1
            }
            simOut.add(winner.item.toSummary().withPreferredTitle(preferredTitle))
        }

        return OfflineSimilarityRecommendations(
            seriesInLibrary = seriesOut,
            similarInLibrary = simOut
        )
    }
}
