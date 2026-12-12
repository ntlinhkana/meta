package com.kana.meta.core.policy

class OneShotScrollNonceTracker {
    private var lastConsumedNonce: Long = 0L

    fun consumeIfPending(nonce: Long): Boolean {
        if (nonce <= 0L || nonce <= lastConsumedNonce) {
            return false
        }
        lastConsumedNonce = nonce
        return true
    }

    fun currentConsumedNonce(): Long = lastConsumedNonce
}

class SafeBackPopGuard {
    private val poppedIds = LinkedHashSet<String>()

    fun canPop(
        entryId: String,
        currentTopEntryId: String?,
        hasPreviousEntry: Boolean,
        isLifecycleAtLeastStarted: Boolean
    ): Boolean {
        if (!hasPreviousEntry) return false
        if (entryId.isBlank() || currentTopEntryId != entryId) return false
        if (!isLifecycleAtLeastStarted) return false
        if (!poppedIds.add(entryId)) return false
        if (poppedIds.size > 64) {
            val first = poppedIds.firstOrNull()
            if (first != null) poppedIds.remove(first)
        }
        return true
    }
}
