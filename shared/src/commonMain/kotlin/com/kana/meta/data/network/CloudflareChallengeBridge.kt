package com.kana.meta.data.network

import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

data class CloudflareChallengeRequest(
    val url: String,
    val id: Long = PlatformTime.currentTimeMillis()
)

class CloudflareChallengeBridge(
    private val clockMs: () -> Long = { PlatformTime.currentTimeMillis() }
) {
    private val lock = PlatformLock()
    private val _activeChallenge = MutableStateFlow<CloudflareChallengeRequest?>(null)
    val activeChallenge: StateFlow<CloudflareChallengeRequest?> = _activeChallenge.asStateFlow()

    private var inFlightDeferred: CompletableDeferred<Boolean>? = null
    private var lastSolvedAtMs: Long = 0L

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        val (deferred, isOwner, withinGrace) = lock.withLock {
            val existing = inFlightDeferred
            if (existing != null && !existing.isCompleted) {
                Triple(existing, false, false)
            } else {
                val now = clockMs()
                if (lastSolvedAtMs > 0L && (now - lastSolvedAtMs) in 0 until POST_SOLVE_GRACE_MS) {
                    Triple(null, false, true)
                } else {
                    val created = CompletableDeferred<Boolean>()
                    inFlightDeferred = created
                    _activeChallenge.value = CloudflareChallengeRequest(url)
                    Triple(created, true, false)
                }
            }
        }
        if (withinGrace || deferred == null) {
            return true
        }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        } finally {
            if (isOwner) {
                lock.withLock {
                    if (inFlightDeferred === deferred) {
                        if (!deferred.isCompleted) {
                            deferred.complete(false)
                        }
                        activeChallengeClearLocked()
                    }
                }
            }
        }
    }

    private fun activeChallengeClearLocked() {
        inFlightDeferred = null
        _activeChallenge.value = null
    }

    fun complete(solved: Boolean) {
        val target = lock.withLock {
            if (solved) {
                lastSolvedAtMs = clockMs()
            }
            val cur = inFlightDeferred
            activeChallengeClearLocked()
            cur
        }
        target?.complete(solved)
    }

    companion object {
        internal const val POST_SOLVE_GRACE_MS: Long = 5_000L
    }
}
