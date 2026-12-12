package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TitleType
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
        val sorted = tags
            .sortedWith(compareBy<Tag> { it.type.id }.thenBy { it.status.ordinal }.thenBy { it.id })
            .joinToString(",") { "${it.type.id}:${it.status.ordinal}:${it.id}" }
        return "$sorted|ra=${if (removeAvoided) 1 else 0}"
    }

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
        return "feed:$normScope|q=$normQuery|s=${sort.prefValue}|l=${feedLanguage.name}|t=$tagSignature|tt=${titleType.name}|p=${page.coerceAtLeast(1)}"
    }

    fun buildDetailCacheKey(galleryId: Int): String = "detail:$galleryId"

    fun buildCommentsCacheKey(galleryId: Int, page: Int): String =
        "comments:$galleryId:p${page.coerceAtLeast(1)}"

    fun buildRelatedCacheKey(galleryId: Int): String = "related:$galleryId"

    fun diskFileNameForKey(rawKey: String, prefix: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(rawKey.toByteArray(StandardCharsets.UTF_8))
        val hex = StringBuilder(40)
        for (i in 0 until 20) {
            val b = digest[i].toInt() and 0xFF
            hex.append(HEX_CHARS[b ushr 4])
            hex.append(HEX_CHARS[b and 0x0F])
        }
        return "${prefix}_${hex}.json"
    }

    fun selectDiskEvictions(
        entries: List<DiskEntryMeta>,
        maxBytes: Long = MAX_DISK_BYTES
    ): List<String> {
        if (entries.isEmpty()) return emptyList()
        var total = 0L
        for (e in entries) {
            total += e.sizeBytes.coerceAtLeast(0L)
        }
        if (total <= maxBytes) return emptyList()
        val ordered = entries.sortedWith(
            compareBy<DiskEntryMeta> { it.lastAccessedMs }.thenBy { it.fileName }
        )
        val evict = ArrayList<String>()
        for (entry in ordered) {
            if (total <= maxBytes) break
            evict.add(entry.fileName)
            total -= entry.sizeBytes.coerceAtLeast(0L)
        }
        return evict
    }

    private const val HEX_CHARS: String = "0123456789abcdef"
}
