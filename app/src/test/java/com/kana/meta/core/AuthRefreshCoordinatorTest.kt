package com.kana.meta.core

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.model.AuthUserInfo
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PowSolveResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class AuthRefreshCoordinatorTest {

    private fun sampleSession(access: String, refresh: String): AuthSessionPayload {
        return AuthSessionPayload(
            accessToken = access,
            refreshToken = refresh,
            user = AuthUserInfo(
                id = 8513067,
                username = "ayaya_ayaya3",
                slug = "ayaya_ayaya3",
                avatarUrl = "https://t1.nhentai.net/avatars/yomi.png"
            )
        )
    }

    @Test
    fun fiveConcurrent401sTriggerExactlyOneRefreshAndAllReplayFreshToken() {
        val coordinator = AuthRefreshCoordinator()
        val storedAccess = AtomicReference("old_opaque_token_43_chars_aaaaaaaaaaaaaaaaa")
        val storedRefresh = AtomicReference("old_refresh_token_43_chars_bbbbbbbbbbbbbbbb")
        val refreshCalls = AtomicInteger(0)
        val expiredCalls = AtomicInteger(0)
        val newAccess = "new_opaque_token_43_chars_ccccccccccccccccc"
        val newRefresh = "new_refresh_token_43_chars_dddddddddddddddd"

        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(5)
        val outcomes = ArrayList<AuthRefreshOutcome>(5)
        val pool = Executors.newFixedThreadPool(5)

        try {
            repeat(5) {
                pool.submit {
                    try {
                        startLatch.await(3, TimeUnit.SECONDS)
                        val outcome = coordinator.refreshIfNeeded(
                            failedAccessToken = "old_opaque_token_43_chars_aaaaaaaaaaaaaaaaa",
                            currentAccessTokenProvider = { storedAccess.get() },
                            currentRefreshTokenProvider = { storedRefresh.get() },
                            performRefreshCall = { rt ->
                                assertEquals("old_refresh_token_43_chars_bbbbbbbbbbbbbbbb", rt)
                                refreshCalls.incrementAndGet()
                                Thread.sleep(60)
                                RefreshHttpResult.Success(sampleSession(newAccess, newRefresh))
                            },
                            onSessionRefreshed = { session ->
                                storedAccess.set(session.accessToken)
                                storedRefresh.set(session.refreshToken)
                            },
                            onSessionExpired = { expiredCalls.incrementAndGet() }
                        )
                        synchronized(outcomes) { outcomes.add(outcome) }
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            startLatch.countDown()
            assertTrue(doneLatch.await(5, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        assertEquals(1, refreshCalls.get())
        assertEquals(0, expiredCalls.get())
        assertEquals(5, outcomes.size)
        val refreshedCount = outcomes.count { it is AuthRefreshOutcome.Refreshed }
        val reusedCount = outcomes.count { it is AuthRefreshOutcome.ReusedFreshToken }
        assertEquals(1, refreshedCount)
        assertEquals(4, reusedCount)
        for (o in outcomes) {
            val token = when (o) {
                is AuthRefreshOutcome.Refreshed -> o.session.accessToken
                is AuthRefreshOutcome.ReusedFreshToken -> o.accessToken
                else -> ""
            }
            assertEquals(newAccess, token)
        }
    }

    @Test
    fun refresh401ExpiresSessionWhileTransientFailurePreservesTokens() {
        val coordinator = AuthRefreshCoordinator()
        val storedAccess = AtomicReference("opaque_access_token_43")
        val storedRefresh = AtomicReference("opaque_refresh_token_43")
        val expiredCalls = AtomicInteger(0)

        val transient = coordinator.refreshIfNeeded(
            failedAccessToken = "opaque_access_token_43",
            currentAccessTokenProvider = { storedAccess.get() },
            currentRefreshTokenProvider = { storedRefresh.get() },
            performRefreshCall = { RefreshHttpResult.TransientError("HTTP 503") },
            onSessionRefreshed = {},
            onSessionExpired = { expiredCalls.incrementAndGet() }
        )
        assertTrue(transient is AuthRefreshOutcome.TransientFailure)
        assertEquals(0, expiredCalls.get())
        assertEquals("opaque_access_token_43", storedAccess.get())

        val expired = coordinator.refreshIfNeeded(
            failedAccessToken = "opaque_access_token_43",
            currentAccessTokenProvider = { storedAccess.get() },
            currentRefreshTokenProvider = { storedRefresh.get() },
            performRefreshCall = { RefreshHttpResult.Unauthorized("Invalid or expired refresh token") },
            onSessionRefreshed = {},
            onSessionExpired = {
                expiredCalls.incrementAndGet()
                storedAccess.set(null)
                storedRefresh.set(null)
            }
        )
        assertTrue(expired is AuthRefreshOutcome.SessionExpired)
        assertEquals(1, expiredCalls.get())
        assertEquals(null, storedAccess.get())
    }

    @Test
    fun forbidden403BusinessErrorIsDistinctFromUnauthorized() {
        val error = ApiErrorParser.parseHttpError(
            statusCode = 403,
            contentType = "application/json",
            cfMitigatedHeader = null,
            retryAfterHeader = null,
            body = """{"error":"Account must be older to post comments"}"""
        )
        assertTrue(error is MetaApiError.ForbiddenBusiness)
        assertFalse(error is MetaApiError.Unauthorized)
    }

    @Test
    fun defaultPowSolverHandlesZeroAndPositiveDifficultyCleanly() = runTest {
        val solver = DefaultPoWSolver()
        val zero = solver.solve("abc", 0)
        assertTrue(zero is PowSolveResult.Solved)
        assertEquals("", (zero as PowSolveResult.Solved).challenge)
        assertEquals("", zero.nonce)

        val live = solver.solve("9596831d3890f3e3c1e03690f29023ca", 17)
        assertTrue(live is PowSolveResult.RequiresImplementation)
        assertEquals(17, (live as PowSolveResult.RequiresImplementation).difficulty)
    }
}
