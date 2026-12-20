package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.util.WyHash
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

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

    fun evaluateFreshness(
        storedAtMs: Long?,
        nowMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS
    ): CacheFreshness = ApiCacheCoreEngine.evaluateFreshness(storedAtMs, nowMs, ttlMs, CLOCK_SKEW_TOLERANCE_MS)

    fun buildTagFilterSignature(tags: List<Tag>, removeAvoided: Boolean): String =
        ApiCacheCoreEngine.buildTagFilterSignature(tags, removeAvoided)

    @Suppress("UNUSED_PARAMETER")
    fun buildFeedCacheKey(
        scope: String,
        query: String,
        sort: SortType,
        feedLanguage: Language,
        tagSignature: String,
        titleType: TitleType,
        page: Int
    ): String = ApiCacheCoreEngine.buildFeedCacheKey(scope, query, sort, feedLanguage, tagSignature, titleType, page)

    fun buildDetailCacheKey(galleryId: Int): String =
        ApiCacheCoreEngine.buildDetailCacheKey(galleryId)

    fun buildCommentsCacheKey(galleryId: Int, page: Int): String =
        ApiCacheCoreEngine.buildCommentsCacheKey(galleryId, page)

    fun buildRelatedCacheKey(galleryId: Int): String =
        ApiCacheCoreEngine.buildRelatedCacheKey(galleryId)

    fun buildExpandedRelatedCacheKey(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String
    ): String = ApiCacheCoreEngine.buildExpandedRelatedCacheKey(galleryId, feedLanguage, tagSignature)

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
    ): List<String> = ApiCacheCoreEngine.selectDiskEvictions(entries, maxBytes, targetBytes)

    private const val HEX_CHARS: String = "0123456789abcdef"
}
