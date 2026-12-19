package com.kana.meta.data.tags

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.TagType
import com.kana.meta.data.nativebridge.PascalEngine

@Immutable
data class EntityHistogramEntry(
    val name: String,
    val count: Int
)

object LibraryEntityStatsEngine {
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
            val name = raw.decodeToString(startIndex = pos, endIndex = pos + len)
            pos += len
            if (name.isNotEmpty() && itemCount > 0) {
                out.add(EntityHistogramEntry(name = name, count = itemCount))
            }
        }
        return out
    }

    fun canonicalizeTwoTokenSwapKey(rawName: String): String {
        val clean = rawName.trim().lowercase()
        val space = clean.indexOf(' ')
        if (space <= 0 || space >= clean.length - 1 || clean.indexOf(' ', space + 1) >= 0) {
            return clean
        }
        val a = clean.substring(0, space)
        val b = clean.substring(space + 1)
        return if (a <= b) "$a $b" else "$b $a"
    }

    fun computeHistogramNativeOrFallback(
        corpusId: Int,
        fieldIdx: Int,
        localItems: List<LocalGalleryItem>,
        topK: Int = 50,
        mergeNameSwaps: Boolean = true,
        allowNative: Boolean = PascalEngine.isAvailable
    ): List<EntityHistogramEntry> {
        if (localItems.isEmpty() || topK <= 0) return emptyList()
        if (allowNative && PascalEngine.isAvailable) {
            val raw = PascalEngine.computeEntityHistogram(corpusId, fieldIdx, topK, mergeNameSwaps)
            if (raw != null && raw.size >= 4) {
                val decoded = decodeHistogramBuffer(raw)
                if (decoded.isNotEmpty()) {
                    return decoded
                }
            }
        }
        return computeHistogramFallback(fieldIdx, localItems, topK, mergeNameSwaps)
    }

    internal fun computeHistogramFallback(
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
                        listOf(item.language.name.lowercase())
                    } else emptyList()
                }
                CompactGalleryCorpus.FIELD_TAG -> item.tags.forType(TagType.TAG).map { it.name }
                else -> emptyList()
            }
            val seenInItem = HashSet<String>(values.size + 2)
            for (v in values) {
                val trimmed = v.trim()
                if (trimmed.isEmpty()) continue
                val key = if (swapEligible) canonicalizeTwoTokenSwapKey(trimmed) else trimmed.lowercase()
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
}
