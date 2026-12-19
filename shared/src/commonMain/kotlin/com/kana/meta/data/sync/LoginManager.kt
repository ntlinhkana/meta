package com.kana.meta.data.sync

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.AccountIdentity
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

data class AccountState(
    val isSignedIn: Boolean = false,
    val hasValidApiKey: Boolean = false,
    val identity: AccountIdentity? = null
) {
    val canSyncFavorites: Boolean
        get() = isSignedIn || hasValidApiKey
}

class LoginManager(
    private val authStore: MetaAuthStore,
    private val settingsStore: SettingsStore,
    private val httpProvider: HttpClientProvider,
    private val api: NhentaiApi,
    private val database: MetaDatabase,
    private val onOnlineBlacklistChanged: (suspend () -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetchLock = PlatformLock()

    @Volatile
    private var fetchInFlight: Boolean = false

    @Volatile
    private var lastFetchAttemptMs: Long = 0L

    private val _accountState = MutableStateFlow(computeInitialState())
    val accountState: StateFlow<AccountState> = _accountState.asStateFlow()

    private fun computeInitialState(): AccountState {
        val signedIn = hasLoginSession()
        val validKey = authStore.hasValidApiKey()
        return AccountState(isSignedIn = signedIn, hasValidApiKey = validKey, identity = null)
    }

    fun hasLoginSession(): Boolean {
        return authStore.getUserToken() != null || httpProvider.cookieJar.getCookie(LOGIN_COOKIE) != null
    }

    fun hasUserTokenSession(): Boolean {
        return authStore.getUserToken() != null || httpProvider.cookieJar.getCookie(LOGIN_COOKIE) != null
    }

    fun refreshLocalFlags() {
        _accountState.update {
            it.copy(
                isSignedIn = hasLoginSession(),
                hasValidApiKey = authStore.hasValidApiKey()
            )
        }
    }

    fun ensureIdentityLoaded(force: Boolean = false) {
        val signedIn = hasLoginSession()
        val hasApiKey = authStore.hasValidApiKey()
        if (!signedIn && !hasApiKey) {
            refreshLocalFlags()
            return
        }
        if (!force && _accountState.value.identity != null) return
        val now = PlatformTime.currentTimeMillis()
        val shouldStart = fetchLock.withLock {
            if (!force && (now - lastFetchAttemptMs) < USER_FETCH_COOLDOWN_MS) return@withLock false
            if (fetchInFlight) return@withLock false
            fetchInFlight = true
            lastFetchAttemptMs = now
            true
        }
        if (!shouldStart) return
        scope.launch {
            try {
                val id = runSuspendCatching { api.fetchSignedInIdentity() }.getOrNull()
                if (id != null) {
                    _accountState.update {
                        it.copy(
                            isSignedIn = hasLoginSession(),
                            hasValidApiKey = authStore.hasValidApiKey(),
                            identity = id
                        )
                    }
                    syncOnlineBlacklist()
                    if (hasLoginSession()) {
                        syncSessionExpiryHint()
                    }
                }
            } finally {
                fetchLock.withLock { fetchInFlight = false }
            }
        }
    }

    fun onNativeSessionEstablished(session: AuthSessionPayload) {
        authStore.saveUserSession(
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            expiresAtMillis = PlatformTime.currentTimeMillis() + MetaAuthStore.DEFAULT_SESSION_TTL_MS
        )
        val user = session.user
        _accountState.update {
            it.copy(
                isSignedIn = true,
                hasValidApiKey = authStore.hasValidApiKey(),
                identity = AccountIdentity(
                    username = user.username,
                    id = user.id,
                    slug = user.slug.ifBlank { user.username },
                    avatarUrl = user.avatarUrl
                )
            )
        }
        scope.launch {
            syncOnlineBlacklist()
            syncSessionExpiryHint()
        }
    }

    fun onWebViewLoginCompleted(): Boolean {
        httpProvider.importWebViewCookies {
            val accessCookie = httpProvider.cookieJar.getCookie(LOGIN_COOKIE)?.value?.trim().orEmpty()
            val refreshCookie = httpProvider.cookieJar.getCookie(REFRESH_COOKIE)?.value?.trim().orEmpty()
            if (accessCookie.isNotEmpty()) {
                authStore.saveUserSession(
                    accessToken = accessCookie,
                    refreshToken = refreshCookie.ifBlank { authStore.getRefreshToken() },
                    expiresAtMillis = PlatformTime.currentTimeMillis() + MetaAuthStore.DEFAULT_SESSION_TTL_MS
                )
            }
            refreshLocalFlags()
            ensureIdentityLoaded(force = true)
        }
        return hasLoginSession()
    }

    suspend fun syncOnlineBlacklist() {
        if (!hasLoginSession() && !authStore.hasValidApiKey()) return
        runSuspendCatching {
            val ids = api.fetchOnlineBlacklistIds()
            database.setOnlineBlacklistedTags(ids)
            onOnlineBlacklistChanged?.invoke()
        }.onFailure { MetaLog.w("Failed syncing online blacklist", it) }
    }

    suspend fun logout() {
        val currentAccess = authStore.getUserToken()
        val currentRefresh = authStore.getRefreshToken()
        if (!currentAccess.isNullOrBlank() && !currentRefresh.isNullOrBlank()) {
            runSuspendCatching { api.logoutSession(currentAccess, currentRefresh) }
                .onFailure { MetaLog.w("Best-effort server logout failed", it) }
        }
        httpProvider.cookieJar.removeCookie(LOGIN_COOKIE)
        httpProvider.cookieJar.removeCookie(REFRESH_COOKIE)
        httpProvider.cookieJar.clearSession()
        httpProvider.clearWebViewCookies()
        authStore.clearUserToken()
        database.setOnlineBlacklistedTags(emptySet())
        database.clearSyncBaseline()
        onOnlineBlacklistChanged?.invoke()
        settingsStore.setFavoriteSyncBaselineReady(false)
        lastFetchAttemptMs = 0L
        _accountState.value = AccountState(
            isSignedIn = false,
            hasValidApiKey = authStore.hasValidApiKey(),
            identity = null
        )
    }

    fun onSessionRefreshedFromInterceptor(session: AuthSessionPayload) {
        val user = session.user
        _accountState.update {
            it.copy(
                isSignedIn = true,
                hasValidApiKey = authStore.hasValidApiKey(),
                identity = AccountIdentity(
                    username = user.username,
                    id = user.id,
                    slug = user.slug.ifBlank { user.username },
                    avatarUrl = user.avatarUrl
                )
            )
        }
    }

    fun onSessionExpiredFromInterceptor() {
        if (!hasLoginSession() && !_accountState.value.isSignedIn && _accountState.value.identity == null) return
        httpProvider.cookieJar.removeCookie(LOGIN_COOKIE)
        httpProvider.cookieJar.removeCookie(REFRESH_COOKIE)
        httpProvider.cookieJar.clearSession()
        authStore.clearUserToken()
        scope.launch {
            database.clearSyncBaseline()
            settingsStore.setFavoriteSyncBaselineReady(false)
        }
        _accountState.update { it.copy(isSignedIn = false, identity = null) }
    }

    fun clearAllCookies() {
        httpProvider.cookieJar.clearAll()
        httpProvider.clearWebViewCookies()
        refreshLocalFlags()
    }

    private suspend fun syncSessionExpiryHint() {
        runSuspendCatching {
            val sessions = api.fetchActiveSessions()
            val latestExpirySec = sessions
                .firstOrNull { it.current }?.expiresAtSeconds
                ?: sessions.maxOfOrNull { it.expiresAtSeconds }
                ?: 0L
            if (latestExpirySec > 0L) {
                authStore.updateSessionExpiry(latestExpirySec * 1000L)
            }
        }
    }

    companion object {
        const val LOGIN_COOKIE: String = "access_token"
        const val REFRESH_COOKIE: String = "refresh_token"
        private const val USER_FETCH_COOLDOWN_MS: Long = 30_000L
    }
}
