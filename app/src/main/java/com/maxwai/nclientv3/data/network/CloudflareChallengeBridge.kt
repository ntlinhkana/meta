package com.maxwai.nclientv3.data.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class CloudflareChallengeRequest(
    val url: String,
    val id: Long = System.nanoTime()
)

class CloudflareChallengeBridge {
    private val mutex = Mutex()
    private val _activeChallenge = MutableStateFlow<CloudflareChallengeRequest?>(null)
    val activeChallenge: StateFlow<CloudflareChallengeRequest?> = _activeChallenge.asStateFlow()

    @Volatile
    private var pendingResult: CompletableDeferred<Boolean>? = null

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        return mutex.withLock {
            val deferred = CompletableDeferred<Boolean>()
            pendingResult = deferred
            _activeChallenge.value = CloudflareChallengeRequest(url)
            try {
                withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
            } finally {
                _activeChallenge.value = null
                pendingResult = null
            }
        }
    }

    fun complete(solved: Boolean) {
        pendingResult?.complete(solved)
        _activeChallenge.value = null
    }
}
