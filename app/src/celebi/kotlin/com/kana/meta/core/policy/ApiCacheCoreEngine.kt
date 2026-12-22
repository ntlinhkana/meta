package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TitleType
import com.kana.meta.scalacore.query.QueryFacade

object ApiCacheCoreEngine {

    fun evaluateFreshness(
        storedAtMs: Long?,
        nowMs: Long,
        ttlMs: Long = ApiCachePolicy.DEFAULT_TTL_MS,
        clockSkewToleranceMs: Long = ApiCachePolicy.CLOCK_SKEW_TOLERANCE_MS
    ): CacheFreshness {
        val stored = storedAtMs ?: 0L
        return when (QueryFacade.evaluateCacheFreshnessOrd(stored, nowMs, ttlMs, clockSkewToleranceMs)) {
            0 -> CacheFreshness.FRESH
            1 -> CacheFreshness.STALE
            else -> CacheFreshness.MISS
        }
    }

    fun buildTagFilterSignature(tags: List<Tag>, removeAvoided: Boolean): String {
        val n = tags.size
        if (n == 0) {
            return QueryFacade.buildTagFilterSignature(
                CelebiMarshal.EMPTY_INTS,
                CelebiMarshal.EMPTY_INTS,
                CelebiMarshal.EMPTY_INTS,
                removeAvoided
            )
        }
        val types = IntArray(n)
        val statuses = IntArray(n)
        val ids = IntArray(n)
        for (i in 0 until n) {
            val t = tags[i]
            types[i] = t.type.id
            statuses[i] = t.status.ordinal
            ids[i] = t.id
        }
        return QueryFacade.buildTagFilterSignature(types, statuses, ids, removeAvoided)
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
    ): String = QueryFacade.buildFeedCacheKey(
        scope,
        query,
        sort.ordinal,
        feedLanguage.ordinal,
        tagSignature,
        page
    )

    fun buildDetailCacheKey(galleryId: Int): String = QueryFacade.buildDetailCacheKey(galleryId)

    fun buildCommentsCacheKey(galleryId: Int, page: Int): String =
        QueryFacade.buildCommentsCacheKey(galleryId, page)

    fun buildRelatedCacheKey(galleryId: Int): String = QueryFacade.buildRelatedCacheKey(galleryId)

    fun buildExpandedRelatedCacheKey(
        galleryId: Int,
        feedLanguage: Language,
        tagSignature: String
    ): String = QueryFacade.buildExpandedRelatedCacheKey(galleryId, feedLanguage.ordinal, tagSignature)

    fun selectDiskEvictions(
        entries: List<DiskEntryMeta>,
        maxBytes: Long = ApiCachePolicy.MAX_DISK_BYTES,
        targetBytes: Long = (maxBytes * 85L) / 100L
    ): List<String> {
        val n = entries.size
        if (n == 0) return emptyList()
        val sizes = LongArray(n)
        val lastAccessed = LongArray(n)
        val fileNames = CelebiMarshal.allocStrings(n)
        for (i in 0 until n) {
            val e = entries[i]
            sizes[i] = e.sizeBytes
            lastAccessed[i] = e.lastAccessedMs
            fileNames[i] = e.fileName
        }
        val indices = QueryFacade.selectCacheEvictionIndicesWithTarget(
            sizes,
            lastAccessed,
            fileNames,
            maxBytes,
            targetBytes
        )
        return CelebiMarshal.gatherByIndices(fileNames.asList(), indices)
    }
}
