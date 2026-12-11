package com.maxwai.nclientv3.core.policy

object TagFilterPolicy {
    const val SCOPE_APPLIED: Int = -1
    const val SCOPE_ONLINE: Int = -2
    const val TYPING_DEBOUNCE_MS: Long = 120L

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
}
