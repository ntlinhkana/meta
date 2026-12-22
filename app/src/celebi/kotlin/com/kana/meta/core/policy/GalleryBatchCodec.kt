package com.kana.meta.core.policy

import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.GallerySummary
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.scalacore.discovery.DiscoveryFacade
import com.kana.meta.scalacore.discovery.GalleryBatch
import com.kana.meta.scalacore.discovery.TagOnlyBatch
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
    val EMPTY_BYTES: ByteArray = CelebiMarshal.EMPTY_BYTES
    val EMPTY_STRINGS: Array<String> = CelebiMarshal.EMPTY_STRINGS
    val EMPTY_INTS: IntArray = CelebiMarshal.EMPTY_INTS

    fun countTags(tags: TagList): Int {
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
        val ids = if (n > 0) IntArray(n) else CelebiMarshal.EMPTY_INTS
        val folderPaths = CelebiMarshal.allocStrings(n)
        val langOrdinals = if (n > 0) ByteArray(n) else CelebiMarshal.EMPTY_BYTES
        val pageCounts = if (n > 0) IntArray(n) else CelebiMarshal.EMPTY_INTS
        val isLocalFlags = if (n > 0) BooleanArray(n) else CelebiMarshal.EMPTY_BOOLEANS
        val titleJp = CelebiMarshal.allocStrings(n)
        val titlePretty = CelebiMarshal.allocStrings(n)
        val titleEn = CelebiMarshal.allocStrings(n)
        val fallbackTitle = CelebiMarshal.allocStrings(n)
        val tagOffsets = IntArray(n + 1)
        val rawTagOffsets = IntArray(n + 1)

        var totalTags = if (anchor != null) countTags(anchor.tags) else 0
        var totalRaw = 0
        for (i in summaries.indices) {
            val s = summaries[i]
            totalTags += countTags(s.tags)
            totalRaw += s.rawTagIds.size
        }

        val tagIds = if (totalTags > 0) IntArray(totalTags) else CelebiMarshal.EMPTY_INTS
        val tagTypeIds = if (totalTags > 0) ByteArray(totalTags) else CelebiMarshal.EMPTY_BYTES
        val tagNames = CelebiMarshal.allocStrings(totalTags)
        val tagResolvedCounts = if (totalTags > 0) IntArray(totalTags) else CelebiMarshal.EMPTY_INTS
        val rawTagIds = if (totalRaw > 0) IntArray(totalRaw) else CelebiMarshal.EMPTY_INTS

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

    fun packBatch(
        anchor: GalleryDetail?,
        summaries: List<GallerySummary>,
        globalCountLookup: (TagType, String) -> Int = { _, _ -> 0 }
    ): GalleryBatch {
        val b = packAnchorAndSummaries(anchor, summaries, globalCountLookup)
        return DiscoveryFacade.wrapGalleryBatch(
            b.ids,
            b.folderPaths,
            b.langOrdinals,
            b.pageCounts,
            b.isLocalFlags,
            b.titleJp,
            b.titlePretty,
            b.titleEn,
            b.fallbackTitle,
            b.tagOffsets,
            b.tagIds,
            b.tagTypeIds,
            b.tagNames,
            b.tagResolvedCounts,
            b.rawTagOffsets,
            b.rawTagIds
        )
    }

    fun packTagOnlyAnchorAndSummaries(
        anchor: GalleryDetail,
        summaries: List<GallerySummary>
    ): TagOnlyBatch {
        val n = 1 + summaries.size
        val tagOffsets = IntArray(n + 1)
        var totalTags = countTags(anchor.tags)
        for (i in summaries.indices) {
            totalTags += countTags(summaries[i].tags)
        }
        val tagTypeIds = if (totalTags > 0) ByteArray(totalTags) else CelebiMarshal.EMPTY_BYTES
        val tagNames = CelebiMarshal.allocStrings(totalTags)
        var tPos = 0
        tagOffsets[0] = 0
        for (bucket in anchor.tags.tagsByType.values) {
            for (j in bucket.indices) {
                val tag = bucket[j]
                tagTypeIds[tPos] = tag.type.id.toByte()
                tagNames[tPos] = tag.name
                tPos += 1
            }
        }
        tagOffsets[1] = tPos
        for (i in summaries.indices) {
            val idx = 1 + i
            tagOffsets[idx] = tPos
            for (bucket in summaries[i].tags.tagsByType.values) {
                for (j in bucket.indices) {
                    val tag = bucket[j]
                    tagTypeIds[tPos] = tag.type.id.toByte()
                    tagNames[tPos] = tag.name
                    tPos += 1
                }
            }
            tagOffsets[idx + 1] = tPos
        }
        return DiscoveryFacade.wrapTagOnlyBatch(
            CelebiMarshal.EMPTY_INTS,
            CelebiMarshal.EMPTY_BYTES,
            tagOffsets,
            tagTypeIds,
            tagNames,
            CelebiMarshal.EMPTY_INTS
        )
    }

    fun <T> packTagOnlyCandidates(
        candidates: List<T>,
        idOf: ((T) -> Int)?,
        languageOf: (T) -> Language?,
        tagsOf: (T) -> Collection<Tag>?,
        globalCountLookup: (TagType, String) -> Int
    ): TagOnlyBatch {
        val n = candidates.size
        val ids = if (idOf != null && n > 0) IntArray(n) else CelebiMarshal.EMPTY_INTS
        val langOrdinals = if (n > 0) ByteArray(n) else CelebiMarshal.EMPTY_BYTES
        val tagOffsets = IntArray(n + 1)

        val resolvedTagCols: Array<Collection<Tag>?> = if (n > 0) arrayOfNulls(n) else emptyArray()
        var totalTags = 0
        for (i in 0 until n) {
            val item = candidates[i]
            if (idOf != null) {
                ids[i] = idOf(item)
            }
            langOrdinals[i] = (languageOf(item) ?: Language.UNKNOWN).ordinal.toByte()
            val tags = tagsOf(item)
            resolvedTagCols[i] = tags
            if (tags != null) {
                totalTags += tags.size
            }
        }

        val tagTypeIds = if (totalTags > 0) ByteArray(totalTags) else CelebiMarshal.EMPTY_BYTES
        val tagNames = CelebiMarshal.allocStrings(totalTags)
        val tagResolvedCounts = if (totalTags > 0) IntArray(totalTags) else CelebiMarshal.EMPTY_INTS

        var tPos = 0
        for (i in 0 until n) {
            tagOffsets[i] = tPos
            val tags = resolvedTagCols[i]
            if (tags != null) {
                for (tag in tags) {
                    tagTypeIds[tPos] = tag.type.id.toByte()
                    tagNames[tPos] = tag.name
                    tagResolvedCounts[tPos] = resolveCount(tag, globalCountLookup)
                    tPos += 1
                }
            }
            tagOffsets[i + 1] = tPos
        }

        return DiscoveryFacade.wrapTagOnlyBatch(
            ids,
            langOrdinals,
            tagOffsets,
            tagTypeIds,
            tagNames,
            tagResolvedCounts
        )
    }

    fun packTagListTypesAndNames(tags: TagList): Pair<ByteArray, Array<String>> {
        val total = countTags(tags)
        if (total == 0) return CelebiMarshal.EMPTY_BYTES to CelebiMarshal.EMPTY_STRINGS
        val types = ByteArray(total)
        val names = CelebiMarshal.allocStrings(total)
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
        if (tags.isNullOrEmpty()) return CelebiMarshal.EMPTY_BYTES to CelebiMarshal.EMPTY_STRINGS
        val n = tags.size
        val types = ByteArray(n)
        val names = CelebiMarshal.allocStrings(n)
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
        if (tags.isNullOrEmpty()) {
            return Triple(CelebiMarshal.EMPTY_BYTES, CelebiMarshal.EMPTY_STRINGS, CelebiMarshal.EMPTY_INTS)
        }
        val n = tags.size
        val types = ByteArray(n)
        val names = CelebiMarshal.allocStrings(n)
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
}
