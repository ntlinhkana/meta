package com.kana.meta.core.policy

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.ArrayDeque
import java.util.EnumMap
import java.util.concurrent.ThreadLocalRandom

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

enum class RateLimitAcquireOutcome {
    ACQUIRED,
    WAIT,
    FAST_FAIL
}

data class RateLimitAcquireDecision(
    val outcome: RateLimitAcquireOutcome,
    val waitMs: Long = 0L,
    val fastFailWaitSeconds: Int = 0,
    val nextSlotElapsedMs: Long = NhentaiRateLimitCoreEngine.UNSET_ELAPSED_MS
)

data class RateLimit429ReplayDecision(
    val backoffSeconds: Int,
    val backoffMs: Long,
    val canTransparentReplay: Boolean,
    val blockedUntilElapsedMs: Long,
    val errorWaitSeconds: Int
)

data class RateLimitReplayAcquireDecision(
    val acquired: Boolean,
    val blockedWaitSeconds: Int = 0,
    val nextSlotElapsedMs: Long = NhentaiRateLimitCoreEngine.UNSET_ELAPSED_MS
)

class NhentaiRateLimitInterceptor(
    private val clockElapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepFn: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    private val onRateLimited429: ((host: String, bucket: RateLimitBucket, retryAfterSeconds: Int?) -> Unit)? = null,
    private val hostAllowCheck: (String) -> Boolean = { HostSecurityPolicy.isSiteHost(it) },
    private val retryJitterMsProvider: () -> Long = { ThreadLocalRandom.current().nextLong(150L, 401L) }
) : Interceptor {

    private class BucketState {
        val timestamps: ArrayDeque<Long> = ArrayDeque(64)
        var blockedUntilElapsedMs: Long = UNSET_ELAPSED_MS
        var nextSlotElapsedMs: Long = UNSET_ELAPSED_MS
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
                state.blockedUntilElapsedMs = UNSET_ELAPSED_MS
                state.nextSlotElapsedMs = UNSET_ELAPSED_MS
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

    fun hasSpeculativeHeadroom(bucket: RateLimitBucket, isAuthenticated: Boolean): Boolean {
        val state = buckets.getValue(bucket)
        val now = clockElapsedMs()
        return synchronized(state) {
            pruneExpiredLocked(state, bucket, now)
            NhentaiRateLimitCoreEngine.hasSpeculativeHeadroom(
                bucket = bucket,
                isAuthenticated = isAuthenticated,
                activeCount = state.timestamps.size,
                blockedUntilElapsedMs = state.blockedUntilElapsedMs,
                nowElapsedMs = now
            )
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (!hostAllowCheck(req.url.host)) {
            return chain.proceed(req)
        }
        val bucket = classify(req.method, req.url.encodedPath) ?: return chain.proceed(req)
        val isAuthenticated = !req.header("Authorization").isNullOrBlank()
        val priority = req.tag(ApiRequestPriority::class.java) ?: ApiRequestPriority.FOREGROUND
        val minSpacingMs = NhentaiRateLimitCoreEngine.computeMinSpacingMs(bucket, isAuthenticated)
        val state = buckets.getValue(bucket)

        var acquiredTimestamp = UNSET_ELAPSED_MS
        var totalWaitedMs = 0L
        while (true) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            val decision = synchronized(state) {
                val now = clockElapsedMs()
                pruneExpiredLocked(state, bucket, now)
                val oldest = state.timestamps.peekFirst() ?: UNSET_ELAPSED_MS
                val eval = NhentaiRateLimitCoreEngine.evaluateAcquire(
                    bucket = bucket,
                    isAuthenticated = isAuthenticated,
                    priority = priority,
                    activeCount = state.timestamps.size,
                    oldestTimestampMs = oldest,
                    blockedUntilElapsedMs = state.blockedUntilElapsedMs,
                    nextSlotElapsedMs = state.nextSlotElapsedMs,
                    nowElapsedMs = now,
                    totalWaitedMs = totalWaitedMs
                )
                if (eval.outcome == RateLimitAcquireOutcome.ACQUIRED) {
                    state.timestamps.addLast(now)
                    state.nextSlotElapsedMs = eval.nextSlotElapsedMs
                    acquiredTimestamp = now
                }
                eval
            }
            when (decision.outcome) {
                RateLimitAcquireOutcome.ACQUIRED -> break
                RateLimitAcquireOutcome.FAST_FAIL -> throw buildRateLimitedException(
                    isAuthenticated = isAuthenticated,
                    waitSeconds = decision.fastFailWaitSeconds,
                    isLocalSynthetic = true
                )
                RateLimitAcquireOutcome.WAIT -> {
                    if (decision.waitMs > 0L) {
                        sleepCancellable(chain, decision.waitMs)
                        totalWaitedMs += decision.waitMs
                    }
                }
            }
        }

        if (chain.call().isCanceled()) {
            synchronized(state) {
                refundPermitLocked(state, acquiredTimestamp, minSpacingMs)
            }
            throw IOException("Canceled")
        }

        val response = chain.proceed(req)

        if (response.networkResponse == null) {
            synchronized(state) {
                refundPermitLocked(state, acquiredTimestamp, minSpacingMs)
            }
            return response
        }

        if (response.code == 429) {
            val retryAfterSecs = ApiErrorParser.parseRetryAfterSeconds(response.header("Retry-After"))
            val replayDecision = synchronized(state) {
                val eval = NhentaiRateLimitCoreEngine.evaluate429Replay(
                    method = req.method,
                    priority = priority,
                    retryAfterSeconds = retryAfterSecs,
                    nowElapsedMs = clockElapsedMs(),
                    currentBlockedUntilElapsedMs = state.blockedUntilElapsedMs
                )
                state.blockedUntilElapsedMs = eval.blockedUntilElapsedMs
                eval
            }

            if (replayDecision.canTransparentReplay) {
                response.close()
                val jitterMs = retryJitterMsProvider().coerceIn(150L, 400L)
                sleepCancellable(chain, replayDecision.backoffMs + jitterMs)
                var retryAcquiredAt = UNSET_ELAPSED_MS
                val replayAcquire = synchronized(state) {
                    val now = clockElapsedMs()
                    pruneExpiredLocked(state, bucket, now)
                    val oldest = state.timestamps.peekFirst() ?: UNSET_ELAPSED_MS
                    val eval = NhentaiRateLimitCoreEngine.evaluateReplayAcquire(
                        bucket = bucket,
                        isAuthenticated = isAuthenticated,
                        activeCount = state.timestamps.size,
                        oldestTimestampMs = oldest,
                        blockedUntilElapsedMs = state.blockedUntilElapsedMs,
                        nextSlotElapsedMs = state.nextSlotElapsedMs,
                        nowElapsedMs = now
                    )
                    if (eval.acquired) {
                        state.timestamps.addLast(now)
                        state.nextSlotElapsedMs = eval.nextSlotElapsedMs
                        retryAcquiredAt = now
                    }
                    eval
                }
                if (!replayAcquire.acquired) {
                    throw buildRateLimitedException(
                        isAuthenticated = isAuthenticated,
                        waitSeconds = replayAcquire.blockedWaitSeconds,
                        isLocalSynthetic = true
                    )
                }
                if (chain.call().isCanceled()) {
                    synchronized(state) {
                        refundPermitLocked(state, retryAcquiredAt, minSpacingMs)
                    }
                    throw IOException("Canceled")
                }
                val retryResponse = chain.proceed(req)
                if (retryResponse.networkResponse == null) {
                    synchronized(state) {
                        refundPermitLocked(state, retryAcquiredAt, minSpacingMs)
                    }
                    return retryResponse
                }
                if (retryResponse.code != 429) {
                    return retryResponse
                }
                val retryAfter2 = ApiErrorParser.parseRetryAfterSeconds(retryResponse.header("Retry-After"))
                val replayDecision2 = synchronized(state) {
                    val eval = NhentaiRateLimitCoreEngine.evaluate429Replay(
                        method = req.method,
                        priority = priority,
                        retryAfterSeconds = retryAfter2,
                        nowElapsedMs = clockElapsedMs(),
                        currentBlockedUntilElapsedMs = state.blockedUntilElapsedMs
                    )
                    state.blockedUntilElapsedMs = eval.blockedUntilElapsedMs
                    eval
                }
                retryResponse.close()
                onRateLimited429?.invoke(req.url.host, bucket, retryAfter2)
                throw buildRateLimitedException(
                    isAuthenticated = isAuthenticated,
                    waitSeconds = replayDecision2.errorWaitSeconds
                )
            }

            response.close()
            onRateLimited429?.invoke(req.url.host, bucket, retryAfterSecs)
            throw buildRateLimitedException(
                isAuthenticated = isAuthenticated,
                waitSeconds = replayDecision.errorWaitSeconds
            )
        }
        return response
    }

    private fun sleepCancellable(chain: Interceptor.Chain, totalMs: Long) {
        var remaining = totalMs
        while (remaining > 0L) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            val slice = remaining.coerceAtMost(WAIT_SLICE_MS)
            try {
                sleepFn(slice)
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted while pacing rate limit", ie)
            }
            remaining -= slice
        }
        if (chain.call().isCanceled()) {
            throw IOException("Canceled")
        }
    }

    private fun refundPermitLocked(state: BucketState, timestampMs: Long, minSpacingMs: Long) {
        if (timestampMs == UNSET_ELAPSED_MS) return
        val removed = state.timestamps.removeLastOccurrence(timestampMs)
        if (!removed) return
        state.nextSlotElapsedMs = NhentaiRateLimitCoreEngine.computeRefundNextSlot(
            timestampsRemaining = state.timestamps.size,
            currentNextSlotElapsedMs = state.nextSlotElapsedMs,
            minSpacingMs = minSpacingMs
        )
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
        const val MAX_FOREGROUND_WAIT_MS: Long = NhentaiRateLimitCoreEngine.MAX_FOREGROUND_WAIT_MS
        const val MAX_BACKGROUND_NORMAL_WAIT_MS: Long = NhentaiRateLimitCoreEngine.MAX_BACKGROUND_NORMAL_WAIT_MS
        const val MAX_429_RETRY_FOREGROUND_MS: Long = NhentaiRateLimitCoreEngine.MAX_429_RETRY_FOREGROUND_MS
        const val MAX_429_RETRY_BACKGROUND_MS: Long = NhentaiRateLimitCoreEngine.MAX_429_RETRY_BACKGROUND_MS
        const val MAX_BLOCKED_WAIT_MS: Long = MAX_FOREGROUND_WAIT_MS
        const val MAX_PACING_WAIT_MS: Long = MAX_FOREGROUND_WAIT_MS
        const val FOREGROUND_RESERVE_RATIO: Double = NhentaiRateLimitCoreEngine.FOREGROUND_RESERVE_RATIO
        private const val WAIT_SLICE_MS: Long = 200L
        private const val UNSET_ELAPSED_MS: Long = NhentaiRateLimitCoreEngine.UNSET_ELAPSED_MS

        fun computeBurstAllowance(bucket: RateLimitBucket, isAuthenticated: Boolean): Int {
            return NhentaiRateLimitCoreEngine.computeBurstAllowance(bucket, isAuthenticated)
        }

        fun classify(method: String, encodedPath: String): RateLimitBucket? {
            return NhentaiRateLimitCoreEngine.classify(method, encodedPath)
        }

        fun formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int?): String {
            return NhentaiRateLimitCoreEngine.formatRateLimitMessage(isAuthenticated, waitSeconds)
        }

        fun buildRateLimitedException(
            isAuthenticated: Boolean,
            waitSeconds: Int?,
            isLocalSynthetic: Boolean = false
        ): MetaApiException {
            return MetaApiException(
                apiError = MetaApiError.RateLimited(
                    userMessage = formatRateLimitMessage(isAuthenticated, waitSeconds),
                    retryAfterSeconds = waitSeconds,
                    isLocalSynthetic = isLocalSynthetic
                ),
                statusCode = 429
            )
        }
    }
}
