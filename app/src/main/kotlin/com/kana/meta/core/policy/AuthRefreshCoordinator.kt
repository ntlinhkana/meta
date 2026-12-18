package com.kana.meta.core.policy

import com.kana.meta.core.model.AuthSessionPayload
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

sealed interface RefreshHttpResult {
    data class Success(val session: AuthSessionPayload) : RefreshHttpResult
    data class Unauthorized(val reason: String) : RefreshHttpResult
    data class TransientError(val reason: String) : RefreshHttpResult
}

sealed interface AuthRefreshOutcome {
    data class ReusedFreshToken(val accessToken: String) : AuthRefreshOutcome
    data class Refreshed(val session: AuthSessionPayload) : AuthRefreshOutcome
    data class SessionExpired(val reason: String) : AuthRefreshOutcome
    data class TransientFailure(val reason: String) : AuthRefreshOutcome
}

class AuthRefreshCoordinator {
    private val lock = ReentrantLock()

    fun refreshIfNeeded(
        failedAccessToken: String,
        currentAccessTokenProvider: () -> String?,
        currentRefreshTokenProvider: () -> String?,
        performRefreshCall: (String) -> RefreshHttpResult,
        onSessionRefreshed: (AuthSessionPayload) -> Unit,
        onSessionExpired: () -> Unit
    ): AuthRefreshOutcome {
        return lock.withLock {
            val latestToken = currentAccessTokenProvider()?.trim().orEmpty()
            if (latestToken.isNotEmpty() && latestToken != failedAccessToken.trim()) {
                return@withLock AuthRefreshOutcome.ReusedFreshToken(latestToken)
            }
            val refreshToken = currentRefreshTokenProvider()?.trim().orEmpty()
            if (refreshToken.isEmpty()) {
                onSessionExpired()
                return@withLock AuthRefreshOutcome.SessionExpired("No refresh token stored")
            }
            when (val result = performRefreshCall(refreshToken)) {
                is RefreshHttpResult.Success -> {
                    val latestRefresh = currentRefreshTokenProvider()?.trim()
                    if (latestRefresh != refreshToken) {
                        AuthRefreshOutcome.SessionExpired("Session changed during refresh")
                    } else {
                        onSessionRefreshed(result.session)
                        AuthRefreshOutcome.Refreshed(result.session)
                    }
                }
                is RefreshHttpResult.Unauthorized -> {
                    val latestRefresh = currentRefreshTokenProvider()?.trim()
                    if (latestRefresh != refreshToken) {
                        AuthRefreshOutcome.SessionExpired("Session changed during refresh")
                    } else {
                        onSessionExpired()
                        AuthRefreshOutcome.SessionExpired(result.reason)
                    }
                }
                is RefreshHttpResult.TransientError -> {
                    AuthRefreshOutcome.TransientFailure(result.reason)
                }
            }
        }
    }
}
