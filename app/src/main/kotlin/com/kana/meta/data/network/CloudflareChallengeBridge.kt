package com.kana.meta.data.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

data class CloudflareChallengeRequest(
    val url: String,
    val id: Long = System.nanoTime()
)

class CloudflareChallengeBridge(
    private val clockNanos: () -> Long = System::nanoTime
) {
    private val lock = Any()
    private val _activeChallenge = MutableStateFlow<CloudflareChallengeRequest?>(null)
    val activeChallenge: StateFlow<CloudflareChallengeRequest?> = _activeChallenge.asStateFlow()

    private var activeDeferred: CompletableDeferred<Boolean>? = null
    private var lastSolvedAtNanos: Long = 0L

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        val deferred: CompletableDeferred<Boolean>
        val isOwner: Boolean
        synchronized(lock) {
            val existing = activeDeferred
            if (existing != null && !existing.isCompleted) {
                deferred = existing
                isOwner = false
            } else {
                val now = clockNanos()
                if (lastSolvedAtNanos > 0L && (now - lastSolvedAtNanos) < POST_SOLVE_GRACE_NANOS) {
                    return true
                }
                val created = CompletableDeferred<Boolean>()
                activeDeferred = created
                _activeChallenge.value = CloudflareChallengeRequest(url)
                deferred = created
                isOwner = true
            }
        }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        } finally {
            if (isOwner) {
                synchronized(lock) {
                    if (activeDeferred === deferred) {
                        if (!deferred.isCompleted) {
                            deferred.complete(false)
                        }
                        activeDeferred = null
                        _activeChallenge.value = null
                    }
                }
            }
        }
    }

    fun complete(solved: Boolean) {
        val target: CompletableDeferred<Boolean>?
        synchronized(lock) {
            if (solved) {
                lastSolvedAtNanos = clockNanos()
            }
            target = activeDeferred
            activeDeferred = null
            _activeChallenge.value = null
        }
        target?.complete(solved)
    }

    companion object {
        private const val POST_SOLVE_GRACE_NANOS: Long = 5_000_000_000L
    }
}
