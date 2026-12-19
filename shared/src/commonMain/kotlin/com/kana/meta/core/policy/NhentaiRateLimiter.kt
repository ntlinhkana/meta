package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.random.Random

enum class ApiRequestPriority {
    FOREGROUND,
    BACKGROUND_NORMAL,
    BACKGROUND_SPECULATIVE
}

enum class RateLimitBucket(
    val anonPerMin: Int,
    val authPerMin: Int,
    val windowMs: Long = 60_000L
) {
    SEARCH(10, 20),
    GALLERIES_LIST(15, 30),
    GALLERIES_POPULAR(8, 8),
    GALLERIES_TAGGED(15, 30),
    GALLERY_DETAIL(20, 45),
    GALLERY_RELATED(12, 30),
    GALLERY_RANDOM(20, 30),
    GALLERY_COMMENTS(30, 60),
    GALLERY_COMMENT_COUNT(12, 20),
    FAVORITES_READ(15, 15),
    FAVORITE_WRITE(15, 15),
    USER_PROFILE(5, 10),
    TAGS_READ(15, 30),
    TAGS_IDS(15, 15),
    TAGS_SEARCH(30, 30);

    fun limitFor(isAuthenticated: Boolean): Int = if (isAuthenticated) authPerMin else anonPerMin
}

class NhentaiRateLimiter(
    private val clockElapsedMs: () -> Long = { PlatformTime.elapsedRealtimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { ms -> delay(ms) },
    private val onRateLimited429: ((host: String, bucket: RateLimitBucket, retryAfterSeconds: Int?) -> Unit)? = null,
    private val hostAllowCheck: (String) -> Boolean = { HostSecurityPolicy.isSiteHost(it) },
    private val retryJitterMsProvider: () -> Long = { Random.nextLong(150L, 401L) }
) {

    private class BucketState {
        val lock = PlatformLock()
        val timestamps: ArrayDeque<Long> = ArrayDeque(64)
        var blockedUntilElapsedMs: Long = UNSET_ELAPSED_MS
        var nextSlotElapsedMs: Long = UNSET_ELAPSED_MS
    }

    private val buckets: Map<RateLimitBucket, BucketState> = buildMap {
        for (b in RateLimitBucket.entries) {
            put(b, BucketState())
        }
    }

    fun clearCooldownsForHostSwitch() {
        for (state in buckets.values) {
            state.lock.withLock {
                state.blockedUntilElapsedMs = UNSET_ELAPSED_MS
                state.nextSlotElapsedMs = UNSET_ELAPSED_MS
                state.timestamps.clear()
            }
        }
    }

    fun currentWindowUsage(bucket: RateLimitBucket): Int {
        val state = buckets.getValue(bucket)
        val now = clockElapsedMs()
        return state.lock.withLock {
            pruneExpiredLocked(state, bucket, now)
            state.timestamps.size
        }
    }

    fun hasSpeculativeHeadroom(bucket: RateLimitBucket, isAuthenticated: Boolean): Boolean {
        val state = buckets.getValue(bucket)
        val limit = bucket.limitFor(isAuthenticated)
        val reserve = ceil(limit * FOREGROUND_RESERVE_RATIO).toInt()
        val now = clockElapsedMs()
        return state.lock.withLock {
            pruneExpiredLocked(state, bucket, now)
            state.blockedUntilElapsedMs <= now && (limit - state.timestamps.size) > reserve
        }
    }

    suspend fun <T> execute(
        method: String,
        host: String,
        encodedPath: String,
        isAuthenticated: Boolean,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND,
        statusExtractor: (T) -> Int,
        retryAfterExtractor: (T) -> String?,
        block: suspend () -> T
    ): T {
        if (!hostAllowCheck(host)) {
            return block()
        }
        val bucket = classify(method, encodedPath) ?: return block()
        val limit = bucket.limitFor(isAuthenticated)
        val reserve = ceil(limit * FOREGROUND_RESERVE_RATIO).toInt()
        val burstAllowance = minOf(4, maxOf(2, limit / 3))
        val minSpacingMs = (bucket.windowMs / limit.coerceAtLeast(1)).coerceAtLeast(1L)
        val burstToleranceMs = (burstAllowance - 1).coerceAtLeast(0).toLong() * minSpacingMs
        val maxWaitMs = when (priority) {
            ApiRequestPriority.FOREGROUND -> MAX_FOREGROUND_WAIT_MS
            ApiRequestPriority.BACKGROUND_NORMAL -> MAX_BACKGROUND_NORMAL_WAIT_MS
            ApiRequestPriority.BACKGROUND_SPECULATIVE -> 0L
        }
        val state = buckets.getValue(bucket)

        var acquiredTimestamp = UNSET_ELAPSED_MS
        var totalWaitedMs = 0L
        while (true) {
            var waitMs = 0L
            var fastFailWaitSec = 0
            state.lock.withLock {
                val now = clockElapsedMs()
                pruneExpiredLocked(state, bucket, now)
                if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE &&
                    (state.blockedUntilElapsedMs > now || (limit - state.timestamps.size) <= reserve)
                ) {
                    val remainMs = if (state.blockedUntilElapsedMs > now) {
                        state.blockedUntilElapsedMs - now
                    } else {
                        val oldest = state.timestamps.firstOrNull() ?: now
                        ((oldest + bucket.windowMs) - now).coerceAtLeast(1_000L)
                    }
                    fastFailWaitSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                } else if (state.blockedUntilElapsedMs > now) {
                    val remainMs = state.blockedUntilElapsedMs - now
                    if (maxWaitMs <= 0L || totalWaitedMs + remainMs > maxWaitMs) {
                        fastFailWaitSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else {
                        waitMs = remainMs
                    }
                } else if (state.timestamps.size >= limit) {
                    val oldest = state.timestamps.firstOrNull() ?: now
                    val neededMs = ((oldest + bucket.windowMs) - now).coerceAtLeast(1L)
                    if (maxWaitMs <= 0L || totalWaitedMs + neededMs > maxWaitMs) {
                        fastFailWaitSec = ((neededMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else {
                        waitMs = neededMs
                    }
                } else {
                    val effectiveTat = if (state.nextSlotElapsedMs == UNSET_ELAPSED_MS || state.nextSlotElapsedMs < now) {
                        now
                    } else {
                        state.nextSlotElapsedMs
                    }
                    val allowAt = effectiveTat - burstToleranceMs
                    if (allowAt > now) {
                        val pacingMs = (allowAt - now).coerceAtLeast(1L)
                        if (maxWaitMs <= 0L || totalWaitedMs + pacingMs > maxWaitMs) {
                            fastFailWaitSec = ((pacingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                        } else {
                            waitMs = pacingMs
                        }
                    } else {
                        state.timestamps.addLast(now)
                        state.nextSlotElapsedMs = effectiveTat + minSpacingMs
                        acquiredTimestamp = now
                    }
                }
            }
            if (acquiredTimestamp != UNSET_ELAPSED_MS) break
            if (fastFailWaitSec > 0) {
                throw buildRateLimitedException(isAuthenticated = isAuthenticated, waitSeconds = fastFailWaitSec)
            }
            if (waitMs > 0L) {
                delayFn(waitMs)
                totalWaitedMs += waitMs
            }
        }

        val response = try {
            block()
        } catch (ce: CancellationException) {
            state.lock.withLock {
                refundPermitLocked(state, acquiredTimestamp, minSpacingMs)
            }
            throw ce
        } catch (t: Throwable) {
            if (t is okio.IOException) {
                state.lock.withLock {
                    refundPermitLocked(state, acquiredTimestamp, minSpacingMs)
                }
            }
            throw t
        }

        val status = statusExtractor(response)
        if (status == 429) {
            val retryAfterSecs = ApiErrorParser.parseRetryAfterSeconds(retryAfterExtractor(response))
            val backoffSecs = (retryAfterSecs ?: DEFAULT_429_BACKOFF_SECONDS)
                .coerceIn(1, MAX_429_BACKOFF_SECONDS)
            val backoffMs = backoffSecs * 1000L
            val maxReplayWaitMs = if (priority == ApiRequestPriority.FOREGROUND) {
                MAX_429_RETRY_FOREGROUND_MS
            } else {
                MAX_429_RETRY_BACKGROUND_MS
            }
            val canTransparentReplay = method.equals("GET", ignoreCase = true) &&
                priority != ApiRequestPriority.BACKGROUND_SPECULATIVE &&
                backoffMs <= maxReplayWaitMs

            if (canTransparentReplay) {
                state.lock.withLock {
                    val until = clockElapsedMs() + backoffMs
                    if (until > state.blockedUntilElapsedMs) {
                        state.blockedUntilElapsedMs = until
                    }
                }
                val jitterMs = retryJitterMsProvider().coerceIn(150L, 400L)
                delayFn(backoffMs + jitterMs)
                var retryAcquiredAt = UNSET_ELAPSED_MS
                var replayBlockedWaitSec = 0
                state.lock.withLock {
                    val now = clockElapsedMs()
                    pruneExpiredLocked(state, bucket, now)
                    if (state.blockedUntilElapsedMs > now) {
                        val remainMs = state.blockedUntilElapsedMs - now
                        replayBlockedWaitSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else if (state.timestamps.size >= limit) {
                        val oldest = state.timestamps.firstOrNull() ?: now
                        val remainMs = ((oldest + bucket.windowMs) - now).coerceAtLeast(1_000L)
                        replayBlockedWaitSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else {
                        state.timestamps.addLast(now)
                        val baseTat = if (state.nextSlotElapsedMs == UNSET_ELAPSED_MS || state.nextSlotElapsedMs < now) {
                            now
                        } else {
                            state.nextSlotElapsedMs
                        }
                        state.nextSlotElapsedMs = baseTat + minSpacingMs
                        retryAcquiredAt = now
                    }
                }
                if (replayBlockedWaitSec > 0) {
                    throw buildRateLimitedException(isAuthenticated = isAuthenticated, waitSeconds = replayBlockedWaitSec)
                }
                val retryResponse = try {
                    block()
                } catch (ce: CancellationException) {
                    state.lock.withLock {
                        refundPermitLocked(state, retryAcquiredAt, minSpacingMs)
                    }
                    throw ce
                } catch (t: Throwable) {
                    if (t is okio.IOException) {
                        state.lock.withLock {
                            refundPermitLocked(state, retryAcquiredAt, minSpacingMs)
                        }
                    }
                    throw t
                }
                if (statusExtractor(retryResponse) != 429) {
                    return retryResponse
                }
                val retryAfter2 = ApiErrorParser.parseRetryAfterSeconds(retryAfterExtractor(retryResponse))
                val backoff2 = (retryAfter2 ?: DEFAULT_429_BACKOFF_SECONDS)
                    .coerceIn(1, MAX_429_BACKOFF_SECONDS)
                state.lock.withLock {
                    val until2 = clockElapsedMs() + backoff2 * 1000L
                    if (until2 > state.blockedUntilElapsedMs) {
                        state.blockedUntilElapsedMs = until2
                    }
                }
                onRateLimited429?.invoke(host, bucket, retryAfter2)
                return retryResponse
            }

            state.lock.withLock {
                val until = clockElapsedMs() + backoffMs
                if (until > state.blockedUntilElapsedMs) {
                    state.blockedUntilElapsedMs = until
                }
            }
            onRateLimited429?.invoke(host, bucket, retryAfterSecs)
            return response
        }
        return response
    }

    private fun refundPermitLocked(state: BucketState, timestampMs: Long, minSpacingMs: Long) {
        if (timestampMs == UNSET_ELAPSED_MS) return
        var removeIdx = -1
        for (i in state.timestamps.lastIndex downTo 0) {
            if (state.timestamps[i] == timestampMs) {
                removeIdx = i
                break
            }
        }
        if (removeIdx < 0) return
        state.timestamps.removeAt(removeIdx)
        if (state.timestamps.isEmpty()) {
            state.nextSlotElapsedMs = UNSET_ELAPSED_MS
        } else if (state.nextSlotElapsedMs != UNSET_ELAPSED_MS) {
            state.nextSlotElapsedMs = state.nextSlotElapsedMs - minSpacingMs
        }
    }

    private fun pruneExpiredLocked(state: BucketState, bucket: RateLimitBucket, nowMs: Long) {
        while (state.timestamps.isNotEmpty()) {
            val oldest = state.timestamps.firstOrNull() ?: break
            if (nowMs - oldest >= bucket.windowMs) {
                state.timestamps.removeFirst()
            } else {
                break
            }
        }
    }

    companion object {
        const val MAX_FOREGROUND_WAIT_MS: Long = 9_500L
        const val MAX_BACKGROUND_NORMAL_WAIT_MS: Long = 12_000L
        const val MAX_429_RETRY_FOREGROUND_MS: Long = 8_500L
        const val MAX_429_RETRY_BACKGROUND_MS: Long = 12_000L
        const val FOREGROUND_RESERVE_RATIO: Double = 0.45
        private const val UNSET_ELAPSED_MS: Long = Long.MIN_VALUE / 4
        private const val DEFAULT_429_BACKOFF_SECONDS: Int = 15
        private const val MAX_429_BACKOFF_SECONDS: Int = 120

        fun classify(method: String, encodedPath: String): RateLimitBucket? {
            val clean = encodedPath.trimEnd('/')
            if (!clean.startsWith("/api/v2/")) return null
            val sub = clean.substring("/api/v2/".length)
            return when {
                sub == "search" -> RateLimitBucket.SEARCH
                sub == "galleries" -> RateLimitBucket.GALLERIES_LIST
                sub == "galleries/popular" -> RateLimitBucket.GALLERIES_POPULAR
                sub == "galleries/tagged" -> RateLimitBucket.GALLERIES_TAGGED
                sub == "galleries/random" -> RateLimitBucket.GALLERY_RANDOM
                sub == "favorites" -> RateLimitBucket.FAVORITES_READ
                sub == "user" || sub.startsWith("users/") -> RateLimitBucket.USER_PROFILE
                sub == "tags/search" || sub.startsWith("tags/search/") -> RateLimitBucket.TAGS_SEARCH
                sub == "tags/ids" || sub.startsWith("tags/ids/") -> RateLimitBucket.TAGS_IDS
                sub == "tags" || sub.startsWith("tags/") -> RateLimitBucket.TAGS_READ
                sub.startsWith("galleries/") -> classifyGallerySubPath(method, sub.substring("galleries/".length))
                else -> null
            }
        }

        private fun classifyGallerySubPath(method: String, tail: String): RateLimitBucket? {
            if (tail.isEmpty()) return null
            val slash = tail.indexOf('/')
            if (slash < 0) {
                return if (isAllAsciiDigits(tail)) RateLimitBucket.GALLERY_DETAIL else null
            }
            val idPart = tail.substring(0, slash)
            if (!isAllAsciiDigits(idPart)) return null
            val rest = tail.substring(slash + 1)
            return when (rest) {
                "related" -> RateLimitBucket.GALLERY_RELATED
                "comments/count" -> RateLimitBucket.GALLERY_COMMENT_COUNT
                "comments" -> if (method.equals("GET", ignoreCase = true)) RateLimitBucket.GALLERY_COMMENTS else null
                "favorite" -> if (method.equals("POST", ignoreCase = true) || method.equals("DELETE", ignoreCase = true)) {
                    RateLimitBucket.FAVORITE_WRITE
                } else {
                    null
                }
                else -> null
            }
        }

        private fun isAllAsciiDigits(value: String): Boolean {
            if (value.isEmpty()) return false
            for (ch in value) {
                if (ch !in '0'..'9') return false
            }
            return true
        }

        fun formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int?): String {
            return if (!isAuthenticated) {
                if (waitSeconds != null && waitSeconds > 0) {
                    "Rate limited (anonymous IP quota). Sign in or add an API key in Settings for 2× higher limits, or wait ${waitSeconds}s."
                } else {
                    "Rate limited (anonymous IP quota). Sign in or add an API key in Settings for 2× higher limits, or wait a moment."
                }
            } else {
                if (waitSeconds != null && waitSeconds > 0) {
                    "Rate limited by nhentai — wait ${waitSeconds}s and try again."
                } else {
                    "Rate limited by nhentai — wait a moment and try again."
                }
            }
        }

        fun buildRateLimitedException(isAuthenticated: Boolean, waitSeconds: Int?): MetaApiException {
            return MetaApiException(
                apiError = MetaApiError.RateLimited(
                    userMessage = formatRateLimitMessage(isAuthenticated, waitSeconds),
                    retryAfterSeconds = waitSeconds
                ),
                statusCode = 429
            )
        }
    }
}
