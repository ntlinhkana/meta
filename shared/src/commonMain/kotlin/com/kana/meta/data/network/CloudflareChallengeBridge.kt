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

class CloudflareChallengeBridge {
    private val lock = PlatformLock()
    private val _activeChallenge = MutableStateFlow<CloudflareChallengeRequest?>(null)
    val activeChallenge: StateFlow<CloudflareChallengeRequest?> = _activeChallenge.asStateFlow()

    private var inFlightDeferred: CompletableDeferred<Boolean>? = null

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        val (deferred, isOwner) = lock.withLock {
            val existing = inFlightDeferred
            if (existing != null && !existing.isCompleted) {
                existing to false
            } else {
                val created = CompletableDeferred<Boolean>()
                inFlightDeferred = created
                _activeChallenge.value = CloudflareChallengeRequest(url)
                created to true
            }
        }
        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        } finally {
            if (isOwner) {
                lock.withLock {
                    if (inFlightDeferred === deferred) {
                        inFlightDeferred = null
                        _activeChallenge.value = null
                    }
                }
            }
        }
    }

    fun complete(solved: Boolean) {
        val target = lock.withLock {
            val cur = inFlightDeferred
            inFlightDeferred = null
            _activeChallenge.value = null
            cur
        }
        target?.complete(solved)
    }
}
