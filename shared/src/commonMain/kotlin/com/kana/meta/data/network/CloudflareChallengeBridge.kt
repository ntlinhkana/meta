package com.kana.meta.data.network

import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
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
    private var appInForeground: Boolean = true
    private var legacyOfflineReaderActive: Boolean = false
    private val activeOfflineReaderTokens = HashSet<Long>()

    private fun isOfflineReaderActiveLocked(): Boolean {
        return legacyOfflineReaderActive || activeOfflineReaderTokens.isNotEmpty()
    }

    fun setAppForegrounded(foregrounded: Boolean) {
        val pending = lock.withLock {
            appInForeground = foregrounded
            if (!foregrounded) {
                val cur = inFlightDeferred
                activeChallengeClearLocked()
                cur
            } else {
                null
            }
        }
        pending?.complete(false)
    }

    fun setOfflineReaderSessionActive(active: Boolean) {
        val pending = lock.withLock {
            legacyOfflineReaderActive = active
            if (active) {
                val cur = inFlightDeferred
                activeChallengeClearLocked()
                cur
            } else {
                null
            }
        }
        pending?.complete(false)
    }

    fun setOfflineReaderSessionActive(sessionToken: Long, active: Boolean) {
        val pending = lock.withLock {
            if (active) {
                activeOfflineReaderTokens.add(sessionToken)
                val cur = inFlightDeferred
                activeChallengeClearLocked()
                cur
            } else {
                activeOfflineReaderTokens.remove(sessionToken)
                null
            }
        }
        pending?.complete(false)
    }

    fun canPresentInteractiveChallenge(): Boolean {
        return lock.withLock { appInForeground && !isOfflineReaderActiveLocked() }
    }

    suspend fun awaitChallengeResolution(url: String, timeoutMs: Long = 120_000L): Boolean {
        val (deferred, isOwner, withinGrace, blockedByPolicy) = lock.withLock {
            if (!appInForeground || isOfflineReaderActiveLocked()) {
                Quad(null, false, false, true)
            } else {
                val existing = inFlightDeferred
                if (existing != null && !existing.isCompleted) {
                    Quad(existing, false, false, false)
                } else {
                    val now = clockMs()
                    if (lastSolvedAtMs > 0L && (now - lastSolvedAtMs) in 0 until POST_SOLVE_GRACE_MS) {
                        Quad(null, false, true, false)
                    } else {
                        val created = CompletableDeferred<Boolean>()
                        inFlightDeferred = created
                        _activeChallenge.value = CloudflareChallengeRequest(url)
                        Quad(created, true, false, false)
                    }
                }
            }
        }
        if (blockedByPolicy) {
            return false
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

    private data class Quad(
        val deferred: CompletableDeferred<Boolean>?,
        val isOwner: Boolean,
        val withinGrace: Boolean,
        val blockedByPolicy: Boolean
    )

    companion object {
        internal const val POST_SOLVE_GRACE_MS: Long = 5_000L
    }
}
