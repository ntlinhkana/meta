package com.kana.meta.core.policy

import kotlin.math.ceil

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

    fun computeBurstAllowance(bucket: RateLimitBucket, isAuthenticated: Boolean): Int {
        val limit = bucket.limitFor(isAuthenticated).coerceAtLeast(1)
        val desired = when (bucket) {
            RateLimitBucket.GALLERIES_LIST,
            RateLimitBucket.GALLERIES_TAGGED -> if (isAuthenticated) 10 else 6
            RateLimitBucket.SEARCH -> if (isAuthenticated) 8 else 5
            RateLimitBucket.GALLERIES_POPULAR -> 4
            else -> minOf(limit, maxOf(4, limit / 2))
        }
        return desired.coerceIn(minOf(2, limit), limit)
    }

    fun computeMinSpacingMs(bucket: RateLimitBucket, isAuthenticated: Boolean): Long {
        val limit = bucket.limitFor(isAuthenticated).coerceAtLeast(1)
        return (bucket.windowMs / limit).coerceAtLeast(1L)
    }

    fun hasSpeculativeHeadroom(
        bucket: RateLimitBucket,
        isAuthenticated: Boolean,
        activeCount: Int,
        blockedUntilElapsedMs: Long,
        nowElapsedMs: Long
    ): Boolean {
        val limit = bucket.limitFor(isAuthenticated)
        val reserve = ceil(limit * FOREGROUND_RESERVE_RATIO).toInt()
        return blockedUntilElapsedMs <= nowElapsedMs && (limit - activeCount) > reserve
    }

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
        val limit = bucket.limitFor(isAuthenticated)
        val reserve = ceil(limit * FOREGROUND_RESERVE_RATIO).toInt()
        val burstAllowance = computeBurstAllowance(bucket, isAuthenticated)
        val minSpacingMs = computeMinSpacingMs(bucket, isAuthenticated)
        val burstToleranceMs = (burstAllowance - 1).coerceAtLeast(0).toLong() * minSpacingMs
        val maxWaitMs = when (priority) {
            ApiRequestPriority.FOREGROUND -> MAX_FOREGROUND_WAIT_MS
            ApiRequestPriority.BACKGROUND_NORMAL -> MAX_BACKGROUND_NORMAL_WAIT_MS
            ApiRequestPriority.BACKGROUND_SPECULATIVE -> 0L
        }
        val oldest = if (oldestTimestampMs == UNSET_ELAPSED_MS) nowElapsedMs else oldestTimestampMs

        if (priority != ApiRequestPriority.FOREGROUND &&
            (blockedUntilElapsedMs > nowElapsedMs || (limit - activeCount) <= reserve)
        ) {
            val remainMs = if (blockedUntilElapsedMs > nowElapsedMs) {
                blockedUntilElapsedMs - nowElapsedMs
            } else {
                ((oldest + bucket.windowMs) - nowElapsedMs).coerceAtLeast(1_000L)
            }
            return if (priority == ApiRequestPriority.BACKGROUND_SPECULATIVE ||
                maxWaitMs <= 0L ||
                totalWaitedMs + remainMs > maxWaitMs
            ) {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.FAST_FAIL,
                    fastFailWaitSeconds = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            } else {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.WAIT,
                    waitMs = remainMs,
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            }
        }

        if (blockedUntilElapsedMs > nowElapsedMs) {
            val remainMs = blockedUntilElapsedMs - nowElapsedMs
            return if (maxWaitMs <= 0L || totalWaitedMs + remainMs > maxWaitMs) {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.FAST_FAIL,
                    fastFailWaitSeconds = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            } else {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.WAIT,
                    waitMs = remainMs,
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            }
        }

        if (activeCount >= limit) {
            val neededMs = ((oldest + bucket.windowMs) - nowElapsedMs).coerceAtLeast(1L)
            return if (maxWaitMs <= 0L || totalWaitedMs + neededMs > maxWaitMs) {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.FAST_FAIL,
                    fastFailWaitSeconds = ((neededMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            } else {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.WAIT,
                    waitMs = neededMs,
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            }
        }

        val effectiveTat = if (nextSlotElapsedMs == UNSET_ELAPSED_MS || nextSlotElapsedMs < nowElapsedMs) {
            nowElapsedMs
        } else {
            nextSlotElapsedMs
        }
        val allowAt = effectiveTat - burstToleranceMs
        if (allowAt > nowElapsedMs) {
            val pacingMs = (allowAt - nowElapsedMs).coerceAtLeast(1L)
            return if (maxWaitMs <= 0L || totalWaitedMs + pacingMs > maxWaitMs) {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.FAST_FAIL,
                    fastFailWaitSeconds = ((pacingMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            } else {
                RateLimitAcquireDecision(
                    outcome = RateLimitAcquireOutcome.WAIT,
                    waitMs = pacingMs,
                    nextSlotElapsedMs = nextSlotElapsedMs
                )
            }
        }

        return RateLimitAcquireDecision(
            outcome = RateLimitAcquireOutcome.ACQUIRED,
            nextSlotElapsedMs = effectiveTat + minSpacingMs
        )
    }

    fun evaluate429Replay(
        method: String,
        priority: ApiRequestPriority,
        retryAfterSeconds: Int?,
        nowElapsedMs: Long,
        currentBlockedUntilElapsedMs: Long
    ): RateLimit429ReplayDecision {
        val backoffSecs = (retryAfterSeconds ?: DEFAULT_429_BACKOFF_SECONDS)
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
        val candidateUntil = nowElapsedMs + backoffMs
        val nextBlockedUntil = if (candidateUntil > currentBlockedUntilElapsedMs) {
            candidateUntil
        } else {
            currentBlockedUntilElapsedMs
        }
        return RateLimit429ReplayDecision(
            backoffSeconds = backoffSecs,
            backoffMs = backoffMs,
            canTransparentReplay = canTransparentReplay,
            blockedUntilElapsedMs = nextBlockedUntil,
            errorWaitSeconds = retryAfterSeconds ?: backoffSecs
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
        val limit = bucket.limitFor(isAuthenticated)
        val minSpacingMs = computeMinSpacingMs(bucket, isAuthenticated)
        if (blockedUntilElapsedMs > nowElapsedMs) {
            val remainMs = blockedUntilElapsedMs - nowElapsedMs
            return RateLimitReplayAcquireDecision(
                acquired = false,
                blockedWaitSeconds = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                nextSlotElapsedMs = nextSlotElapsedMs
            )
        }
        if (activeCount >= limit) {
            val oldest = if (oldestTimestampMs == UNSET_ELAPSED_MS) nowElapsedMs else oldestTimestampMs
            val remainMs = ((oldest + bucket.windowMs) - nowElapsedMs).coerceAtLeast(1_000L)
            return RateLimitReplayAcquireDecision(
                acquired = false,
                blockedWaitSeconds = ((remainMs + 999L) / 1000L).toInt().coerceAtLeast(1),
                nextSlotElapsedMs = nextSlotElapsedMs
            )
        }
        val baseTat = if (nextSlotElapsedMs == UNSET_ELAPSED_MS || nextSlotElapsedMs < nowElapsedMs) {
            nowElapsedMs
        } else {
            nextSlotElapsedMs
        }
        return RateLimitReplayAcquireDecision(
            acquired = true,
            blockedWaitSeconds = 0,
            nextSlotElapsedMs = baseTat + minSpacingMs
        )
    }

    fun computeRefundNextSlot(
        timestampsRemaining: Int,
        currentNextSlotElapsedMs: Long,
        minSpacingMs: Long
    ): Long {
        return when {
            timestampsRemaining <= 0 -> UNSET_ELAPSED_MS
            currentNextSlotElapsedMs != UNSET_ELAPSED_MS -> currentNextSlotElapsedMs - minSpacingMs
            else -> UNSET_ELAPSED_MS
        }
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
}
