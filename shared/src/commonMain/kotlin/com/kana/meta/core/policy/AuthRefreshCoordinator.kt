package com.kana.meta.core.policy

import com.kana.meta.core.model.AuthSessionPayload
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    private val mutex = Mutex()

    suspend fun refreshIfNeeded(
        failedAccessToken: String,
        currentAccessTokenProvider: () -> String?,
        currentRefreshTokenProvider: () -> String?,
        performRefreshCall: suspend (String) -> RefreshHttpResult,
        onSessionRefreshed: (AuthSessionPayload) -> Unit,
        onSessionExpired: () -> Unit
    ): AuthRefreshOutcome {
        return mutex.withLock {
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
                    val latestRefresh = currentRefreshTokenProvider()?.trim().orEmpty()
                    if (latestRefresh != refreshToken) {
                        return@withLock AuthRefreshOutcome.SessionExpired("Session changed during refresh")
                    }
                    onSessionRefreshed(result.session)
                    AuthRefreshOutcome.Refreshed(result.session)
                }
                is RefreshHttpResult.Unauthorized -> {
                    val latestRefresh = currentRefreshTokenProvider()?.trim().orEmpty()
                    if (latestRefresh != refreshToken) {
                        return@withLock AuthRefreshOutcome.SessionExpired("Session changed during refresh")
                    }
                    onSessionExpired()
                    AuthRefreshOutcome.SessionExpired(result.reason)
                }
                is RefreshHttpResult.TransientError -> {
                    AuthRefreshOutcome.TransientFailure(result.reason)
                }
            }
        }
    }
}
