package com.kana.meta.data.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

data class InteractiveChallengePolicy(
    val allowInteractiveChallenge: Boolean
) {
    companion object {
        val FOREGROUND_INTERACTIVE = InteractiveChallengePolicy(true)
        val BACKGROUND_SILENT = InteractiveChallengePolicy(false)

        fun of(allowInteractiveChallenge: Boolean): InteractiveChallengePolicy {
            return if (allowInteractiveChallenge) FOREGROUND_INTERACTIVE else BACKGROUND_SILENT
        }
    }
}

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

    @Volatile
    private var appInForeground: Boolean = true

    @Volatile
    private var offlineReaderSessionActive: Boolean = false

    fun setAppForegrounded(foregrounded: Boolean) {
        appInForeground = foregrounded
        if (!foregrounded) {
            cancelPendingChallenge()
        }
    }

    fun setOfflineReaderSessionActive(active: Boolean) {
        offlineReaderSessionActive = active
        if (active) {
            cancelPendingChallenge()
        }
    }

    private var activeWaiters: Int = 0

    private fun cancelPendingChallenge() {
        val pending: CompletableDeferred<Boolean>?
        synchronized(lock) {
            pending = activeDeferred
            activeDeferred = null
            activeWaiters = 0
            _activeChallenge.value = null
        }
        pending?.complete(false)
    }

    fun canPresentInteractiveChallenge(): Boolean {
        return appInForeground && !offlineReaderSessionActive
    }

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        if (!canPresentInteractiveChallenge()) {
            return false
        }
        val deferred: CompletableDeferred<Boolean>
        synchronized(lock) {
            if (!canPresentInteractiveChallenge()) {
                return false
            }
            val existing = activeDeferred
            if (existing != null && !existing.isCompleted) {
                deferred = existing
                activeWaiters += 1
            } else {
                val now = clockNanos()
                if (lastSolvedAtNanos > 0L && (now - lastSolvedAtNanos) < POST_SOLVE_GRACE_NANOS) {
                    return true
                }
                val created = CompletableDeferred<Boolean>()
                activeDeferred = created
                activeWaiters = 1
                _activeChallenge.value = CloudflareChallengeRequest(url)
                deferred = created
            }
        }
        var timedOut = false
        return try {
            val res = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (res == null) {
                timedOut = true
                false
            } else {
                res
            }
        } finally {
            synchronized(lock) {
                if (activeDeferred === deferred) {
                    activeWaiters = (activeWaiters - 1).coerceAtLeast(0)
                    if (activeWaiters == 0 || timedOut) {
                        if (!deferred.isCompleted) {
                            deferred.complete(false)
                        }
                        activeDeferred = null
                        activeWaiters = 0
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
