package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.data.network.InteractiveChallengePolicy
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.ArrayDeque
import java.util.EnumMap

enum class RateLimitBucket(
    val anonPerMin: Int,
    val authPerMin: Int,
    val windowMs: Long = 60_000L
) {
    SEARCH(10, 20),
    GALLERIES_LIST(15, 30),
    GALLERIES_TAGGED(15, 30),
    GALLERY_DETAIL(20, 45),
    GALLERY_RELATED(12, 30),
    GALLERY_RANDOM(20, 30),
    GALLERY_COMMENTS(30, 60),
    GALLERY_COMMENT_COUNT(12, 20),
    FAVORITES_READ(15, 15),
    FAVORITE_WRITE(15, 15);

    fun limitFor(isAuthenticated: Boolean): Int = if (isAuthenticated) authPerMin else anonPerMin
}

class NhentaiRateLimitInterceptor(
    private val clockElapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepFn: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    private val onRateLimited429: ((host: String, bucket: RateLimitBucket, retryAfterSeconds: Int?) -> Unit)? = null,
    private val hostAllowCheck: (String) -> Boolean = { HostSecurityPolicy.isSiteHost(it) }
) : Interceptor {

    private class BucketState {
        val timestamps: ArrayDeque<Long> = ArrayDeque(64)
        var blockedUntilElapsedMs: Long = 0L
    }

    private val buckets: EnumMap<RateLimitBucket, BucketState> = EnumMap<RateLimitBucket, BucketState>(
        RateLimitBucket::class.java
    ).apply {
        for (b in RateLimitBucket.entries) {
            put(b, BucketState())
        }
    }

    fun clearCooldownsForHostSwitch() {
        for (state in buckets.values) {
            synchronized(state) {
                state.blockedUntilElapsedMs = 0L
                state.timestamps.clear()
            }
        }
    }

    fun currentWindowUsage(bucket: RateLimitBucket): Int {
        val state = buckets.getValue(bucket)
        val now = clockElapsedMs()
        return synchronized(state) {
            pruneExpiredLocked(state, bucket, now)
            state.timestamps.size
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (!hostAllowCheck(req.url.host)) {
            return chain.proceed(req)
        }
        val bucket = classify(req.method, req.url.encodedPath) ?: return chain.proceed(req)
        val isAuthenticated = !req.header("Authorization").isNullOrBlank()
        val allowInteractive = req.tag(InteractiveChallengePolicy::class.java)?.allowInteractiveChallenge ?: true
        val limit = bucket.limitFor(isAuthenticated)
        val state = buckets.getValue(bucket)

        var acquiredTimestamp = -1L
        while (true) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            var waitMs = 0L
            var fastFailWaitSec = 0
            synchronized(state) {
                val now = clockElapsedMs()
                pruneExpiredLocked(state, bucket, now)
                if (state.blockedUntilElapsedMs > now) {
                    val remainMs = state.blockedUntilElapsedMs - now
                    if (!allowInteractive || remainMs > MAX_BLOCKED_WAIT_MS) {
                        fastFailWaitSec = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else {
                        waitMs = remainMs
                    }
                } else if (state.timestamps.size >= limit) {
                    val oldest = state.timestamps.peekFirst() ?: now
                    val neededMs = (oldest + bucket.windowMs) - now
                    if (!allowInteractive || neededMs > MAX_PACING_WAIT_MS) {
                        fastFailWaitSec = ((neededMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    } else {
                        waitMs = neededMs.coerceAtLeast(1L)
                    }
                } else {
                    state.timestamps.addLast(now)
                    acquiredTimestamp = now
                }
            }
            if (acquiredTimestamp >= 0L) break
            if (fastFailWaitSec > 0) {
                throw buildRateLimitedException(isAuthenticated = isAuthenticated, waitSeconds = fastFailWaitSec)
            }
            if (waitMs > 0L) {
                try {
                    sleepFn(waitMs)
                } catch (ie: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IOException("Interrupted while pacing rate limit", ie)
                }
            }
        }

        val response = try {
            chain.proceed(req)
        } catch (t: Throwable) {
            if (t is IOException && chain.call().isCanceled()) {
                synchronized(state) {
                    state.timestamps.removeLastOccurrence(acquiredTimestamp)
                }
            }
            throw t
        }

        if (response.networkResponse == null) {
            synchronized(state) {
                state.timestamps.removeLastOccurrence(acquiredTimestamp)
            }
            return response
        }

        if (response.code == 429) {
            val retryAfterSecs = ApiErrorParser.parseRetryAfterSeconds(response.header("Retry-After"))
            val backoffSecs = (retryAfterSecs ?: DEFAULT_429_BACKOFF_SECONDS)
                .coerceIn(1, MAX_429_BACKOFF_SECONDS)
            synchronized(state) {
                val until = clockElapsedMs() + backoffSecs * 1000L
                if (until > state.blockedUntilElapsedMs) {
                    state.blockedUntilElapsedMs = until
                }
            }
            onRateLimited429?.invoke(req.url.host, bucket, retryAfterSecs)
            if (!isAuthenticated) {
                response.close()
                throw buildRateLimitedException(isAuthenticated = false, waitSeconds = retryAfterSecs ?: backoffSecs)
            }
        }
        return response
    }

    private fun pruneExpiredLocked(state: BucketState, bucket: RateLimitBucket, nowMs: Long) {
        while (state.timestamps.isNotEmpty()) {
            val oldest = state.timestamps.peekFirst() ?: break
            if (nowMs - oldest >= bucket.windowMs) {
                state.timestamps.removeFirst()
            } else {
                break
            }
        }
    }

    companion object {
        const val MAX_BLOCKED_WAIT_MS: Long = 4_000L
        const val MAX_PACING_WAIT_MS: Long = 4_500L
        private const val DEFAULT_429_BACKOFF_SECONDS: Int = 15
        private const val MAX_429_BACKOFF_SECONDS: Int = 120

        fun classify(method: String, encodedPath: String): RateLimitBucket? {
            val clean = encodedPath.trimEnd('/')
            if (!clean.startsWith("/api/v2/")) return null
            val sub = clean.substring("/api/v2/".length)
            return when {
                sub == "search" -> RateLimitBucket.SEARCH
                sub == "galleries" -> RateLimitBucket.GALLERIES_LIST
                sub == "galleries/tagged" -> RateLimitBucket.GALLERIES_TAGGED
                sub == "galleries/random" -> RateLimitBucket.GALLERY_RANDOM
                sub == "favorites" -> RateLimitBucket.FAVORITES_READ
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
