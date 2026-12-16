package com.kana.meta.core.policy

enum class ScrollTopDispatchMode {
    NONE,
    SNAP,
    ANIMATE
}

data class ScrollTopCommand(
    val nonce: Long = 0L,
    val mode: ScrollTopDispatchMode = ScrollTopDispatchMode.NONE
)

class ScrollViewportTracker {
    private var savedIndex: Int = 0
    private var savedOffset: Int = 0
    private var lastConsumedNonce: Long = 0L
    private var nextNonce: Long = 0L

    val currentIndex: Int
        get() = savedIndex

    val currentOffset: Int
        get() = savedOffset

    val isAtTop: Boolean
        get() = savedIndex == 0 && savedOffset == 0

    fun updatePosition(index: Int, offset: Int) {
        savedIndex = index.coerceAtLeast(0)
        savedOffset = offset.coerceAtLeast(0)
    }

    fun nextCommand(mode: ScrollTopDispatchMode): ScrollTopCommand {
        if (mode == ScrollTopDispatchMode.NONE) {
            return ScrollTopCommand(nonce = lastConsumedNonce, mode = ScrollTopDispatchMode.NONE)
        }
        nextNonce += 1L
        return ScrollTopCommand(nonce = nextNonce, mode = mode)
    }

    fun isPending(command: ScrollTopCommand): Boolean {
        return command.nonce > 0L &&
            command.mode != ScrollTopDispatchMode.NONE &&
            command.nonce > lastConsumedNonce
    }

    fun markConsumed(nonce: Long) {
        if (nonce > lastConsumedNonce) {
            lastConsumedNonce = nonce
        }
    }

    fun currentConsumedNonce(): Long = lastConsumedNonce
}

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
