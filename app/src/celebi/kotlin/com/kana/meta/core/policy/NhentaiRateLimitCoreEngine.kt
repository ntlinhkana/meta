package com.kana.meta.core.policy

import com.kana.meta.scalacore.network.NetworkFacade

object NhentaiRateLimitCoreEngine {
    const val MAX_FOREGROUND_WAIT_MS: Long = 9_500L
    const val MAX_BACKGROUND_NORMAL_WAIT_MS: Long = 12_000L
    const val MAX_429_RETRY_FOREGROUND_MS: Long = 8_500L
    const val MAX_429_RETRY_BACKGROUND_MS: Long = 12_000L
    const val FOREGROUND_RESERVE_RATIO: Double = 0.45
    const val UNSET_ELAPSED_MS: Long = Long.MIN_VALUE / 4
    const val DEFAULT_429_BACKOFF_SECONDS: Int = 15
    const val MAX_429_BACKOFF_SECONDS: Int = 120

    fun classify(method: String, encodedPath: String): RateLimitBucket? {
        val ord = NetworkFacade.classifyRateLimitBucketOrd(method, encodedPath)
        return if (ord in RateLimitBucket.entries.indices) RateLimitBucket.entries[ord] else null
    }

    fun computeBurstAllowance(bucket: RateLimitBucket, isAuthenticated: Boolean): Int =
        NetworkFacade.computeBurstAllowanceForBucket(bucket.ordinal, isAuthenticated)

    fun computeMinSpacingMs(bucket: RateLimitBucket, isAuthenticated: Boolean): Long =
        NetworkFacade.rateLimitMinSpacingMs(bucket.ordinal, isAuthenticated)

    fun hasSpeculativeHeadroom(
        bucket: RateLimitBucket,
        isAuthenticated: Boolean,
        activeCount: Int,
        blockedUntilElapsedMs: Long,
        nowElapsedMs: Long
    ): Boolean = NetworkFacade.hasSpeculativeHeadroomCounts(
        activeCount,
        blockedUntilElapsedMs,
        nowElapsedMs,
        bucket.ordinal,
        isAuthenticated
    )

    fun evaluateAcquire(
        bucket: RateLimitBucket,
        isAuthenticated: Boolean,
        priority: ApiRequestPriority,
        activeCount: Int,
        oldestTimestampMs: Long,
        blockedUntilElapsedMs: Long,
        nextSlotElapsedMs: Long,
        nowElapsedMs: Long,
        totalWaitedMs: Long
    ): RateLimitAcquireDecision {
        val dto = NetworkFacade.evaluateRateAcquireCounts(
            activeCount,
            oldestTimestampMs,
            nextSlotElapsedMs,
            blockedUntilElapsedMs,
            nowElapsedMs,
            totalWaitedMs,
            bucket.ordinal,
            isAuthenticated,
            priority.ordinal
        )
        return when (dto.decisionOrd) {
            0 -> RateLimitAcquireDecision(
                outcome = RateLimitAcquireOutcome.ACQUIRED,
                nextSlotElapsedMs = dto.nextTat
            )
            1 -> RateLimitAcquireDecision(
                outcome = RateLimitAcquireOutcome.WAIT,
                waitMs = dto.waitMs,
                nextSlotElapsedMs = nextSlotElapsedMs
            )
            else -> RateLimitAcquireDecision(
                outcome = RateLimitAcquireOutcome.FAST_FAIL,
                fastFailWaitSeconds = dto.retryAfterSec,
                nextSlotElapsedMs = nextSlotElapsedMs
            )
        }
    }

    fun evaluate429Replay(
        method: String,
        priority: ApiRequestPriority,
        retryAfterSeconds: Int?,
        nowElapsedMs: Long,
        currentBlockedUntilElapsedMs: Long
    ): RateLimit429ReplayDecision {
        val dto = NetworkFacade.evaluate429ReplayParsed(
            method,
            priority.ordinal,
            retryAfterSeconds != null,
            retryAfterSeconds ?: 0,
            nowElapsedMs,
            currentBlockedUntilElapsedMs
        )
        return RateLimit429ReplayDecision(
            backoffSeconds = dto.backoffSeconds,
            backoffMs = dto.backoffMs,
            canTransparentReplay = dto.canTransparentReplay,
            blockedUntilElapsedMs = dto.blockedUntilElapsedMs,
            errorWaitSeconds = dto.errorWaitSeconds
        )
    }

    fun evaluateReplayAcquire(
        bucket: RateLimitBucket,
        isAuthenticated: Boolean,
        activeCount: Int,
        oldestTimestampMs: Long,
        blockedUntilElapsedMs: Long,
        nextSlotElapsedMs: Long,
        nowElapsedMs: Long
    ): RateLimitReplayAcquireDecision {
        val dto = NetworkFacade.evaluateReplayAcquireCounts(
            activeCount,
            oldestTimestampMs,
            nextSlotElapsedMs,
            blockedUntilElapsedMs,
            nowElapsedMs,
            bucket.ordinal,
            isAuthenticated
        )
        return if (dto.decisionOrd == 0) {
            RateLimitReplayAcquireDecision(
                acquired = true,
                blockedWaitSeconds = 0,
                nextSlotElapsedMs = dto.nextTat
            )
        } else {
            RateLimitReplayAcquireDecision(
                acquired = false,
                blockedWaitSeconds = dto.retryAfterSec,
                nextSlotElapsedMs = nextSlotElapsedMs
            )
        }
    }

    fun computeRefundNextSlot(
        timestampsRemaining: Int,
        currentNextSlotElapsedMs: Long,
        minSpacingMs: Long
    ): Long = NetworkFacade.computeRefundNextSlotExact(
        timestampsRemaining,
        currentNextSlotElapsedMs,
        minSpacingMs
    )

    fun formatRateLimitMessage(isAuthenticated: Boolean, waitSeconds: Int?): String =
        NetworkFacade.formatRateLimitMessage(isAuthenticated, waitSeconds ?: 0)
}
