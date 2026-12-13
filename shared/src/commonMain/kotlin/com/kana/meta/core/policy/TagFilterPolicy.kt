package com.kana.meta.core.policy

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagStatus
import com.kana.meta.core.model.TagType

object TagFilterPolicy {
    const val SCOPE_APPLIED: Int = -1
    const val SCOPE_ONLINE: Int = -2
    const val TYPING_DEBOUNCE_MS: Long = 120L
    const val PAGE_SIZE: Int = 160
    const val PREFETCH_TAIL_THRESHOLD: Int = 24

    data class PagedSqlQuery(
        val sql: String,
        val args: List<String>
    )

    data class QuerySignature(
        val normalizedQuery: String,
        val scopeId: Int,
        val sortByName: Boolean,
        val minCount: Int,
        val dataRevision: Int,
        val exactMatch: Boolean = false
    ) {
        companion object {
            fun create(
                rawQuery: String?,
                scopeId: Int,
                sortByName: Boolean,
                minCount: Int,
                dataRevision: Int,
                exactMatch: Boolean = false
            ): QuerySignature = QuerySignature(
                normalizedQuery = normalizeQuery(rawQuery),
                scopeId = scopeId,
                sortByName = sortByName,
                minCount = minCount,
                dataRevision = dataRevision,
                exactMatch = exactMatch
            )
        }
    }

    fun normalizeQuery(rawQuery: String?): String = rawQuery?.trim().orEmpty()

    fun shouldReload(previous: QuerySignature?, next: QuerySignature): Boolean =
        previous == null || previous != next

    fun shouldApplyResult(requestGeneration: Int, currentGeneration: Int, destroyed: Boolean): Boolean =
        !destroyed && requestGeneration == currentGeneration

    fun resolveDebounceDelayMs(userTyping: Boolean): Long =
        if (userTyping) TYPING_DEBOUNCE_MS else 0L

    fun shouldPrefetchNextChunk(
        lastVisibleIndex: Int,
        totalLoaded: Int,
        isLoadingMore: Boolean,
        hasMore: Boolean
    ): Boolean {
        if (!hasMore || isLoadingMore || totalLoaded <= 0) return false
        return lastVisibleIndex >= (totalLoaded - PREFETCH_TAIL_THRESHOLD).coerceAtLeast(0)
    }

    fun shouldAnimateTabTransition(currentPage: Int, targetPage: Int): Boolean {
        return kotlin.math.abs(targetPage - currentPage) <= 1
    }

    fun buildPagedSql(
        query: String,
        type: TagType?,
        onlyApplied: Boolean,
        onlyOnline: Boolean,
        sortByName: Boolean,
        minCount: Int,
        limit: Int,
        offset: Int
    ): PagedSqlQuery {
        val sb = StringBuilder("SELECT * FROM Tags WHERE 1=1 ")
        val args = ArrayList<String>(4)
        if (onlyOnline) {
            sb.append("AND online=1 ")
        } else if (onlyApplied) {
            sb.append("AND status IN (1, 2) ")
        } else if (type != null) {
            sb.append("AND type=? ")
            args.add(type.id.toString())
            if (minCount > 0) {
                sb.append("AND count>=? ")
                args.add(minCount.toString())
            }
        }
        val trimmed = normalizeQuery(query)
        if (trimmed.isNotEmpty()) {
            sb.append("AND name LIKE ? ")
            args.add("%$trimmed%")
        }
        sb.append("ORDER BY ")
        if (!sortByName) sb.append("count DESC, ")
        sb.append("name ASC ")
        val safeLimit = limit.coerceAtLeast(0)
        val safeOffset = offset.coerceAtLeast(0)
        if (safeLimit > 0) {
            sb.append("LIMIT ").append(safeLimit)
            if (safeOffset > 0) {
                sb.append(" OFFSET ").append(safeOffset)
            }
        }
        return PagedSqlQuery(sql = sb.toString().trim(), args = args)
    }

    fun filterExactOrPrefix(tags: List<Tag>, rawQuery: String): List<Tag> {
        val q = normalizeQuery(rawQuery).lowercase()
        if (q.isEmpty()) return tags
        val exact = ArrayList<Tag>()
        val prefix = ArrayList<Tag>()
        for (tag in tags) {
            val lower = tag.name.trim().lowercase()
            if (lower == q) {
                exact.add(tag)
            } else if (lower.startsWith(q)) {
                prefix.add(tag)
            }
        }
        return exact + prefix
    }

    fun buildClickedTagQuery(
        clickedTag: Tag,
        ignoreOtherTags: Boolean,
        globalFilteredTags: List<Tag>,
        feedLanguage: Language
    ): String {
        val parts = LinkedHashSet<String>()
        parts.add(clickedTag.toQueryTag(TagStatus.ACCEPTED))
        if (!ignoreOtherTags) {
            var hasExplicitLanguage = clickedTag.type == TagType.LANGUAGE
            for (tag in globalFilteredTags) {
                if (tag.id == clickedTag.id) continue
                if (tag.status == TagStatus.ACCEPTED || tag.status == TagStatus.AVOIDED) {
                    if (tag.type == TagType.LANGUAGE && tag.status == TagStatus.ACCEPTED) {
                        hasExplicitLanguage = true
                    }
                    parts.add(tag.toQueryTag(tag.status))
                }
            }
            if (!hasExplicitLanguage && feedLanguage != Language.ALL && feedLanguage != Language.UNKNOWN) {
                val langQuery = feedLanguage.queryTag?.trim().orEmpty()
                if (langQuery.isNotEmpty()) {
                    parts.add(langQuery)
                }
            }
        }
        return parts.joinToString(" ")
    }
}
