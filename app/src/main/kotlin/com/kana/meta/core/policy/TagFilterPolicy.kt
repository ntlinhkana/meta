package com.kana.meta.core.policy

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
        val dataRevision: Int
    ) {
        companion object {
            fun create(
                rawQuery: String?,
                scopeId: Int,
                sortByName: Boolean,
                minCount: Int,
                dataRevision: Int
            ): QuerySignature = QuerySignature(
                normalizedQuery = normalizeQuery(rawQuery),
                scopeId = scopeId,
                sortByName = sortByName,
                minCount = minCount,
                dataRevision = dataRevision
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
        val sb = StringBuilder("SELECT idTag, name, count, type, status, online FROM Tags ")
        val args = ArrayList<String>(4)
        var hasWhere = false
        fun appendClause(clause: String) {
            if (!hasWhere) {
                sb.append("WHERE ")
                hasWhere = true
            } else {
                sb.append("AND ")
            }
            sb.append(clause)
        }
        if (onlyOnline) {
            appendClause("online=1 ")
        } else if (onlyApplied) {
            appendClause("status IN (1, 2) ")
        } else if (type != null) {
            appendClause("type=? ")
            args.add(type.id.toString())
            if (minCount > 0) {
                appendClause("count>=? ")
                args.add(minCount.toString())
            }
        }
        val trimmed = normalizeQuery(query)
        if (trimmed.isNotEmpty()) {
            val escaped = buildString(trimmed.length + 4) {
                for (i in trimmed.indices) {
                    val c = trimmed[i]
                    if (c == '\\' || c == '%' || c == '_') append('\\')
                    append(c)
                }
            }
            appendClause("name LIKE ? ESCAPE '\\' ")
            args.add("%$escaped%")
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
}
