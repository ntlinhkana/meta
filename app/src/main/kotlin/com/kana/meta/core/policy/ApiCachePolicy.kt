package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.WyHash
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

enum class CacheFreshness {
    FRESH,
    STALE,
    MISS
}

data class CacheLookup<T>(
    val value: T?,
    val freshness: CacheFreshness,
    val storedAtMs: Long = 0L
)

data class DiskEntryMeta(
    val fileName: String,
    val sizeBytes: Long,
    val lastAccessedMs: Long
)

object ApiCachePolicy {
    const val DEFAULT_TTL_MS: Long = 2L * 60L * 60L * 1000L
    const val MAX_DISK_BYTES: Long = 32L * 1024L * 1024L
    const val CLOCK_SKEW_TOLERANCE_MS: Long = 5L * 60L * 1000L

    const val L1_FEED_CAPACITY: Int = 120
    const val L1_DETAIL_CAPACITY: Int = 128
    const val L1_COMMENTS_CAPACITY: Int = 60
    const val L1_RELATED_CAPACITY: Int = 60
    const val RELATED_EXPANDED_PREFIX: String = "related_expanded_v4:"

    private val SHA256_DIGEST = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    private val TAG_SIGNATURE_COMPARATOR = Comparator<Tag> { a, b ->
        var cmp = a.type.id.compareTo(b.type.id)
        if (cmp != 0) return@Comparator cmp
        cmp = a.status.ordinal.compareTo(b.status.ordinal)
        if (cmp != 0) return@Comparator cmp
        a.id.compareTo(b.id)
    }

    fun evaluateFreshness(
        storedAtMs: Long?,
        nowMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS
    ): CacheFreshness {
        if (storedAtMs == null || storedAtMs <= 0L) return CacheFreshness.MISS
        val age = nowMs - storedAtMs
        if (age in 0L..ttlMs) return CacheFreshness.FRESH
        if (age < 0L && -age <= CLOCK_SKEW_TOLERANCE_MS) return CacheFreshness.FRESH
        return CacheFreshness.STALE
    }

    fun buildTagFilterSignature(tags: List<Tag>, removeAvoided: Boolean): String {
        val suffix = if (removeAvoided) "|ra=1" else "|ra=0"
        if (tags.isEmpty()) return suffix
        val ordered = ArrayList(tags)
        if (ordered.size > 1) {
            ordered.sortWith(TAG_SIGNATURE_COMPARATOR)
        }
        val sb = StringBuilder(ordered.size * 12 + suffix.length)
        for (i in ordered.indices) {
            if (i > 0) sb.append(',')
            val t = ordered[i]
            sb.append(t.type.id).append(':').append(t.status.ordinal).append(':').append(t.id)
        }
        sb.append(suffix)
        return sb.toString()
    }

    @Suppress("UNUSED_PARAMETER")
    fun buildFeedCacheKey(
        scope: String,
        query: String,
        sort: SortType,
        feedLanguage: Language,
        tagSignature: String,
        titleType: TitleType,
        page: Int
    ): String {
        val normScope = scope.trim().lowercase(Locale.ROOT)
        val normQuery = query.trim().lowercase(Locale.ROOT)
        return "feed:$normScope|q=$normQuery|s=${sort.prefValue}|l=${feedLanguage.name}|t=$tagSignature|tt=ALL3|p=${page.coerceAtLeast(1)}"
    }

    fun buildDetailCacheKey(galleryId: Int): String = "detail:$galleryId"

    fun buildCommentsCacheKey(galleryId: Int, page: Int): String =
        "comments:$galleryId:p${page.coerceAtLeast(1)}"

    fun buildRelatedCacheKey(galleryId: Int): String = "related:$galleryId"

    fun buildExpandedRelatedCacheKey(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String
    ): String = "$RELATED_EXPANDED_PREFIX$galleryId|l=${feedLanguage.name}|t=$tagSignature"

    fun diskFileNameForKey(rawKey: String, prefix: String): String {
        return WyHash.diskFileName128(rawKey, prefix = prefix, suffix = ".json")
    }

    fun legacySha256DiskFileNameForKey(rawKey: String, prefix: String): String {
        val md = SHA256_DIGEST.get()!!
        md.reset()
        val digest = md.digest(rawKey.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(prefix.length + 46)
        sb.append(prefix).append('_')
        for (i in 0 until 20) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[b ushr 4])
            sb.append(HEX_CHARS[b and 0x0F])
        }
        sb.append(".json")
        return sb.toString()
    }

    fun isLegacy40HexFileName(fileName: String): Boolean {
        val us = fileName.lastIndexOf('_')
        if (us <= 0 || !fileName.endsWith(".json")) return false
        return (fileName.length - (us + 1) - 5) == 40
    }

    fun selectDiskEvictions(
        entries: List<DiskEntryMeta>,
        maxBytes: Long = MAX_DISK_BYTES,
        targetBytes: Long = (maxBytes * 85L) / 100L
    ): List<String> {
        val n = entries.size
        if (n == 0) return emptyList()
        var total = 0L
        for (i in 0 until n) {
            total += entries[i].sizeBytes.coerceAtLeast(0L)
        }
        if (total <= maxBytes) return emptyList()

        val effectiveTarget = targetBytes.coerceIn(0L, maxBytes)
        val heap = Array(n) { entries[it] }
        for (i in (n ushr 1) - 1 downTo 0) {
            siftDownMin(heap, n, i)
        }

        val evict = ArrayList<String>()
        var heapSize = n
        while (total > effectiveTarget && heapSize > 0) {
            val oldest = heap[0]
            evict.add(oldest.fileName)
            total -= oldest.sizeBytes.coerceAtLeast(0L)
            heapSize--
            if (heapSize > 0) {
                heap[0] = heap[heapSize]
                siftDownMin(heap, heapSize, 0)
            }
        }
        return evict
    }

    private fun isOlder(a: DiskEntryMeta, b: DiskEntryMeta): Boolean {
        val cmp = a.lastAccessedMs.compareTo(b.lastAccessedMs)
        return if (cmp != 0) cmp < 0 else a.fileName < b.fileName
    }

    private fun siftDownMin(heap: Array<DiskEntryMeta>, size: Int, startIdx: Int) {
        var idx = startIdx
        val item = heap[idx]
        while (true) {
            val left = (idx shl 1) + 1
            if (left >= size) break
            val right = left + 1
            var smallest = left
            if (right < size && isOlder(heap[right], heap[left])) {
                smallest = right
            }
            if (isOlder(heap[smallest], item)) {
                heap[idx] = heap[smallest]
                idx = smallest
            } else {
                break
            }
        }
        heap[idx] = item
    }

    private const val HEX_CHARS: String = "0123456789abcdef"
}
