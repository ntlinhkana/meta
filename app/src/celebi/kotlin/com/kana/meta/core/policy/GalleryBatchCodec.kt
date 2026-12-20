package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import java.util.Locale

internal class PackedGalleryBatch(
    val ids: IntArray,
    val folderPaths: Array<String>,
    val langOrdinals: ByteArray,
    val pageCounts: IntArray,
    val isLocalFlags: BooleanArray,
    val titleJp: Array<String>,
    val titlePretty: Array<String>,
    val titleEn: Array<String>,
    val fallbackTitle: Array<String>,
    val tagOffsets: IntArray,
    val tagIds: IntArray,
    val tagTypeIds: ByteArray,
    val tagNames: Array<String>,
    val tagResolvedCounts: IntArray,
    val rawTagOffsets: IntArray,
    val rawTagIds: IntArray
)

internal object GalleryBatchCodec {
    val EMPTY_BYTES: ByteArray = ByteArray(0)
    val EMPTY_STRINGS: Array<String> = emptyArray()
    val EMPTY_INTS: IntArray = IntArray(0)

    private fun countTags(tags: TagList): Int {
        var total = 0
        for (bucket in tags.tagsByType.values) {
            total += bucket.size
        }
        return total
    }

    fun resolveCount(tag: Tag, globalCountLookup: (TagType, String) -> Int): Int {
        if (tag.count > 0) return tag.count
        val normalized = tag.name.trim().lowercase(Locale.ROOT)
        return if (normalized.isEmpty()) 0 else globalCountLookup(tag.type, normalized)
    }

    fun packAnchorAndSummaries(
        anchor: GalleryDetail?,
        summaries: List<GallerySummary>,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): PackedGalleryBatch {
        val anchorOffset = if (anchor != null) 1 else 0
        val n = anchorOffset + summaries.size
        val ids = IntArray(n)
        val folderPaths = Array(n) { "" }
        val langOrdinals = ByteArray(n)
        val pageCounts = IntArray(n)
        val isLocalFlags = BooleanArray(n)
        val titleJp = Array(n) { "" }
        val titlePretty = Array(n) { "" }
        val titleEn = Array(n) { "" }
        val fallbackTitle = Array(n) { "" }
        val tagOffsets = IntArray(n + 1)
        val rawTagOffsets = IntArray(n + 1)

        var totalTags = if (anchor != null) countTags(anchor.tags) else 0
        var totalRaw = 0
        for (i in summaries.indices) {
            val s = summaries[i]
            totalTags += countTags(s.tags)
            totalRaw += s.rawTagIds.size
        }

        val tagIds = IntArray(totalTags)
        val tagTypeIds = ByteArray(totalTags)
        val tagNames = Array(totalTags) { "" }
        val tagResolvedCounts = IntArray(totalTags)
        val rawTagIds = IntArray(totalRaw)

        var tPos = 0
        var rPos = 0

        if (anchor != null) {
            ids[0] = anchor.id
            folderPaths[0] = anchor.localFolderPath.orEmpty()
            langOrdinals[0] = anchor.language.ordinal.toByte()
            pageCounts[0] = anchor.pageCount.coerceAtLeast(anchor.pages.size)
            isLocalFlags[0] = anchor.isLocal
            titleJp[0] = anchor.titleJapanese
            titlePretty[0] = anchor.titlePretty
            titleEn[0] = anchor.titleEnglish
            fallbackTitle[0] = anchor.displayTitle()
            tagOffsets[0] = 0
            rawTagOffsets[0] = 0
            for (bucket in anchor.tags.tagsByType.values) {
                for (j in bucket.indices) {
                    val tag = bucket[j]
                    tagIds[tPos] = tag.id
                    tagTypeIds[tPos] = tag.type.id.toByte()
                    tagNames[tPos] = tag.name
                    tagResolvedCounts[tPos] = resolveCount(tag, globalCountLookup)
                    tPos += 1
                }
            }
            tagOffsets[1] = tPos
            rawTagOffsets[1] = 0
        }

        for (i in summaries.indices) {
            val idx = anchorOffset + i
            val s = summaries[i]
            ids[idx] = s.id
            folderPaths[idx] = s.localFolderPath.orEmpty()
            langOrdinals[idx] = s.language.ordinal.toByte()
            pageCounts[idx] = s.pageCount
            isLocalFlags[idx] = s.isLocal
            titleJp[idx] = s.titleJapanese
            titlePretty[idx] = s.titlePretty
            titleEn[idx] = s.titleEnglish
            fallbackTitle[idx] = s.title
            tagOffsets[idx] = tPos
            rawTagOffsets[idx] = rPos
            for (bucket in s.tags.tagsByType.values) {
                for (j in bucket.indices) {
                    val tag = bucket[j]
                    tagIds[tPos] = tag.id
                    tagTypeIds[tPos] = tag.type.id.toByte()
                    tagNames[tPos] = tag.name
                    tagResolvedCounts[tPos] = resolveCount(tag, globalCountLookup)
                    tPos += 1
                }
            }
            for (rawId in s.rawTagIds) {
                rawTagIds[rPos] = rawId
                rPos += 1
            }
            tagOffsets[idx + 1] = tPos
            rawTagOffsets[idx + 1] = rPos
        }

        return PackedGalleryBatch(
            ids = ids,
            folderPaths = folderPaths,
            langOrdinals = langOrdinals,
            pageCounts = pageCounts,
            isLocalFlags = isLocalFlags,
            titleJp = titleJp,
            titlePretty = titlePretty,
            titleEn = titleEn,
            fallbackTitle = fallbackTitle,
            tagOffsets = tagOffsets,
            tagIds = tagIds,
            tagTypeIds = tagTypeIds,
            tagNames = tagNames,
            tagResolvedCounts = tagResolvedCounts,
            rawTagOffsets = rawTagOffsets,
            rawTagIds = rawTagIds
        )
    }

    fun packTagListTypesAndNames(tags: TagList): Pair<ByteArray, Array<String>> {
        val total = countTags(tags)
        if (total == 0) return EMPTY_BYTES to EMPTY_STRINGS
        val types = ByteArray(total)
        val names = Array(total) { "" }
        var pos = 0
        for (bucket in tags.tagsByType.values) {
            for (i in bucket.indices) {
                val tag = bucket[i]
                types[pos] = tag.type.id.toByte()
                names[pos] = tag.name
                pos += 1
            }
        }
        return types to names
    }

    fun packFlatTagTypesAndNames(tags: Collection<Tag>?): Pair<ByteArray, Array<String>> {
        if (tags.isNullOrEmpty()) return EMPTY_BYTES to EMPTY_STRINGS
        val n = tags.size
        val types = ByteArray(n)
        val names = Array(n) { "" }
        var i = 0
        for (tag in tags) {
            types[i] = tag.type.id.toByte()
            names[i] = tag.name
            i += 1
        }
        return types to names
    }

    fun packFlatTags(
        tags: Collection<Tag>?,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): Triple<ByteArray, Array<String>, IntArray> {
        if (tags.isNullOrEmpty()) return Triple(EMPTY_BYTES, EMPTY_STRINGS, EMPTY_INTS)
        val n = tags.size
        val types = ByteArray(n)
        val names = Array(n) { "" }
        val counts = IntArray(n)
        var i = 0
        for (tag in tags) {
            types[i] = tag.type.id.toByte()
            names[i] = tag.name
            counts[i] = resolveCount(tag, globalCountLookup)
            i += 1
        }
        return Triple(types, names, counts)
    }

    fun <T> packGenericCandidates(
        candidates: List<T>,
        idOf: (T) -> Int,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?,
        globalCountLookup: (TagType, String) -> Int
    ): PackedGalleryBatch {
        val n = candidates.size
        val ids = IntArray(n)
        val folderPaths = Array(n) { "" }
        val langOrdinals = ByteArray(n)
        val pageCounts = IntArray(n)
        val isLocalFlags = BooleanArray(n)
        val titleJp = Array(n) { "" }
        val titlePretty = Array(n) { "" }
        val titleEn = Array(n) { "" }
        val fallbackTitle = Array(n) { "" }
        val tagOffsets = IntArray(n + 1)
        val rawTagOffsets = IntArray(n + 1)

        val resolvedTagCols = Array<Collection<Tag>?>(n) { null }
        var totalTags = 0
        for (i in 0 until n) {
            val item = candidates[i]
            ids[i] = idOf(item)
            langOrdinals[i] = (languageOf(item) ?: Language.UNKNOWN).ordinal.toByte()
            val tags = tagsOf(item)
            resolvedTagCols[i] = tags
            if (tags != null) {
                totalTags += tags.size
            }
        }

        val tagIds = IntArray(totalTags)
        val tagTypeIds = ByteArray(totalTags)
        val tagNames = Array(totalTags) { "" }
        val tagResolvedCounts = IntArray(totalTags)

        var tPos = 0
        for (i in 0 until n) {
            tagOffsets[i] = tPos
            val tags = resolvedTagCols[i]
            if (tags != null) {
                for (tag in tags) {
                    tagIds[tPos] = tag.id
                    tagTypeIds[tPos] = tag.type.id.toByte()
                    tagNames[tPos] = tag.name
                    tagResolvedCounts[tPos] = resolveCount(tag, globalCountLookup)
                    tPos += 1
                }
            }
            tagOffsets[i + 1] = tPos
        }

        return PackedGalleryBatch(
            ids = ids,
            folderPaths = folderPaths,
            langOrdinals = langOrdinals,
            pageCounts = pageCounts,
            isLocalFlags = isLocalFlags,
            titleJp = titleJp,
            titlePretty = titlePretty,
            titleEn = titleEn,
            fallbackTitle = fallbackTitle,
            tagOffsets = tagOffsets,
            tagIds = tagIds,
            tagTypeIds = tagTypeIds,
            tagNames = tagNames,
            tagResolvedCounts = tagResolvedCounts,
            rawTagOffsets = rawTagOffsets,
            rawTagIds = EMPTY_INTS
        )
    }

    private fun reconstructTitle(ver: VersionKey, ser: ParsedSeriesTitle?): String {
        val norm = ver.normalizedKey
        if (norm.isNotEmpty()) {
            val baseSub = ser?.baseStemBeforeSubtitle.orEmpty()
            if (baseSub.isNotEmpty() && norm.startsWith(baseSub) && norm.length > baseSub.length) {
                val tail = norm.substring(baseSub.length).trimStart()
                if (tail.isNotEmpty()) {
                    return "$baseSub - $tail"
                }
            }
            return norm
        }
        if (ser == null || ser.seriesStem.isEmpty()) return ""
        val stem = ser.seriesStem
        return when (ser.partKind) {
            PartResolutionKind.NONE -> stem
            PartResolutionKind.SECOND_OR_THIRD -> "$stem 後編"
            PartResolutionKind.EXPLICIT_NUMBER -> when {
                ser.isMiddleKanjiMarker -> "$stem 中編"
                ser.partNumber == 0 -> "$stem Prologue"
                ser.partNumber == 99 -> "$stem 番外編"
                ser.partNumber != null -> "$stem Part ${ser.partNumber}"
                else -> stem
            }
        }
    }

    private fun reconstructLatinJoined(profile: WorkProfile): String {
        val vers = if (profile.latinVersions.isNotEmpty()) {
            profile.latinVersions
        } else if (profile.enVersion.normalizedKey.isNotEmpty()) {
            listOf(profile.enVersion)
        } else {
            emptyList()
        }
        val sers = if (profile.latinSeries.isNotEmpty()) {
            profile.latinSeries
        } else {
            listOfNotNull(profile.enSeries)
        }
        val count = maxOf(vers.size, sers.size)
        if (count == 0) return ""
        val sb = StringBuilder(64)
        for (i in 0 until count) {
            val v = vers.getOrNull(i) ?: VersionKey("", "", 0, 0, null)
            val s = sers.getOrNull(i)
            val seg = reconstructTitle(v, s)
            if (seg.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append(" | ")
                sb.append(seg)
            }
        }
        return sb.toString()
    }

    private fun countSyntheticTags(p: WorkProfile): Int {
        var total = p.creators.size + p.nonOriginalParodies.size + p.characters.size
        for (k in p.specificContentTags) {
            if (k.startsWith("t:")) total += 1
        }
        if (p.hasMultiWorkTag) total += 1
        if (p.isUncensored) total += 1
        if (p.isColorized) total += 1
        if (p.isDigital) total += 1
        return total
    }

    fun packWorkProfilesPair(a: WorkProfile, b: WorkProfile): PackedGalleryBatch {
        val profiles = arrayOf(a, b)
        val n = 2
        val ids = IntArray(n)
        val folderPaths = Array(n) { "" }
        val langOrdinals = ByteArray(n)
        val pageCounts = IntArray(n)
        val isLocalFlags = BooleanArray(n)
        val titleJp = Array(n) { "" }
        val titlePretty = Array(n) { "" }
        val titleEn = Array(n) { "" }
        val fallbackTitle = Array(n) { "" }
        val tagOffsets = IntArray(n + 1)
        val rawTagOffsets = IntArray(n + 1)

        val totalTags = countSyntheticTags(a) + countSyntheticTags(b)
        val totalRaw = a.specificRawTagIds.size + b.specificRawTagIds.size
        val tagIds = IntArray(totalTags)
        val tagTypeIds = ByteArray(totalTags)
        val tagNames = Array(totalTags) { "" }
        val tagResolvedCounts = IntArray(totalTags)
        val rawTagIds = IntArray(totalRaw)

        var tPos = 0
        var rPos = 0
        for (i in 0 until n) {
            val p = profiles[i]
            ids[i] = p.id
            folderPaths[i] = p.localFolderPath.orEmpty()
            langOrdinals[i] = p.language.ordinal.toByte()
            pageCounts[i] = p.pageCount
            isLocalFlags[i] = p.localFolderPath != null
            titleJp[i] = reconstructTitle(p.jpVersion, p.jpSeries)
            titleEn[i] = reconstructLatinJoined(p)
            tagOffsets[i] = tPos
            rawTagOffsets[i] = rPos

            for (c in p.creators) {
                tagTypeIds[tPos] = TagType.ARTIST.id.toByte()
                tagNames[tPos] = c
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            for (par in p.nonOriginalParodies) {
                tagTypeIds[tPos] = TagType.PARODY.id.toByte()
                tagNames[tPos] = par
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            for (ch in p.characters) {
                tagTypeIds[tPos] = TagType.CHARACTER.id.toByte()
                tagNames[tPos] = ch
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            for (k in p.specificContentTags) {
                if (k.startsWith("t:")) {
                    tagTypeIds[tPos] = TagType.TAG.id.toByte()
                    tagNames[tPos] = k.substring(2)
                    tagResolvedCounts[tPos] = 1
                    tPos += 1
                }
            }
            if (p.hasMultiWorkTag) {
                tagTypeIds[tPos] = TagType.TAG.id.toByte()
                tagNames[tPos] = "multi-work series"
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            if (p.isUncensored) {
                tagTypeIds[tPos] = TagType.TAG.id.toByte()
                tagNames[tPos] = "uncensored"
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            if (p.isColorized) {
                tagTypeIds[tPos] = TagType.TAG.id.toByte()
                tagNames[tPos] = "full color"
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            if (p.isDigital) {
                tagTypeIds[tPos] = TagType.TAG.id.toByte()
                tagNames[tPos] = "digital"
                tagResolvedCounts[tPos] = 1
                tPos += 1
            }
            for (rid in p.specificRawTagIds) {
                rawTagIds[rPos] = rid
                rPos += 1
            }
            tagOffsets[i + 1] = tPos
            rawTagOffsets[i + 1] = rPos
        }

        return PackedGalleryBatch(
            ids = ids,
            folderPaths = folderPaths,
            langOrdinals = langOrdinals,
            pageCounts = pageCounts,
            isLocalFlags = isLocalFlags,
            titleJp = titleJp,
            titlePretty = titlePretty,
            titleEn = titleEn,
            fallbackTitle = fallbackTitle,
            tagOffsets = tagOffsets,
            tagIds = tagIds,
            tagTypeIds = tagTypeIds,
            tagNames = tagNames,
            tagResolvedCounts = tagResolvedCounts,
            rawTagOffsets = rawTagOffsets,
            rawTagIds = rawTagIds
        )
    }
}
