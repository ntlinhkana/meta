package com.kana.meta.data.sync

import com.kana.meta.core.util.runSuspendCatching

import android.os.SystemClock
import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.util.MetaLog
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.AccountIdentity
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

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
    private val fetchInFlight = AtomicBoolean(false)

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
        val signedIn = hasLoginSession()
        val hasApiKey = authStore.hasValidApiKey()
        _accountState.update { current ->
            current.copy(
                isSignedIn = signedIn,
                hasValidApiKey = hasApiKey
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
        val now = SystemClock.uptimeMillis()
        if (!force && (now - lastFetchAttemptMs) < USER_FETCH_COOLDOWN_MS) return
        if (!fetchInFlight.compareAndSet(false, true)) return
        lastFetchAttemptMs = now
        scope.launch {
            try {
                val id = try {
                    api.fetchSignedInIdentity(allowInteractiveChallenge = force)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                if (id != null) {
                    val liveSignedIn = hasLoginSession()
                    val liveHasApiKey = authStore.hasValidApiKey()
                    _accountState.update { current ->
                        current.copy(
                            isSignedIn = liveSignedIn,
                            hasValidApiKey = liveHasApiKey,
                            identity = id
                        )
                    }
                    syncOnlineBlacklist()
                    if (liveSignedIn) {
                        syncSessionExpiryHint()
                    }
                }
            } finally {
                fetchInFlight.set(false)
            }
        }
    }

    fun onNativeSessionEstablished(session: AuthSessionPayload) {
        authStore.saveUserSession(
            accessToken = session.accessToken,
            refreshToken = session.refreshToken,
            expiresAtMillis = System.currentTimeMillis() + MetaAuthStore.DEFAULT_SESSION_TTL_MS
        )
        val user = session.user
        val hasApiKey = authStore.hasValidApiKey()
        _accountState.update { current ->
            current.copy(
                isSignedIn = true,
                hasValidApiKey = hasApiKey,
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
        httpProvider.importWebViewCookies()
        val accessCookie = httpProvider.cookieJar.getCookie(LOGIN_COOKIE)?.value?.trim().orEmpty()
        val refreshCookie = httpProvider.cookieJar.getCookie(REFRESH_COOKIE)?.value?.trim().orEmpty()
        if (accessCookie.isNotEmpty()) {
            authStore.saveUserSession(
                accessToken = accessCookie,
                refreshToken = refreshCookie.ifBlank { authStore.getRefreshToken() },
                expiresAtMillis = System.currentTimeMillis() + MetaAuthStore.DEFAULT_SESSION_TTL_MS
            )
        }
        refreshLocalFlags()
        ensureIdentityLoaded(force = true)
        return accessCookie.isNotEmpty() || authStore.getUserToken() != null
    }

    suspend fun syncOnlineBlacklist() {
        if (!hasLoginSession() && !authStore.hasValidApiKey()) return
        runSuspendCatching {
            val ids = api.fetchOnlineBlacklistIds()
            val changed = database.setOnlineBlacklistedTags(ids)
            if (changed && settingsStore.current.useAccountTags) {
                onOnlineBlacklistChanged?.invoke()
            }
        }.onFailure { MetaLog.w("Failed syncing online blacklist", it) }
    }

    suspend fun logout() {
        val currentAccess = authStore.getUserToken()
        val currentRefresh = authStore.getRefreshToken()
        if (!currentAccess.isNullOrBlank() && !currentRefresh.isNullOrBlank()) {
            runSuspendCatching { api.logoutSession(currentAccess, currentRefresh) }
                .onFailure { MetaLog.w("Best-effort server logout failed", it) }
        }
        withContext(Dispatchers.IO) {
            httpProvider.cookieJar.removeCookies(AUTH_COOKIES)
            httpProvider.cookieJar.clearSession()
            httpProvider.clearWebViewCookies()
            authStore.clearUserToken()
        }
        val hadOnlineTags = database.setOnlineBlacklistedTags(emptySet())
        if (hadOnlineTags && settingsStore.current.useAccountTags) {
            onOnlineBlacklistChanged?.invoke()
        }
        database.clearSyncBaseline()
        settingsStore.setFavoriteSyncBaselineReady(false)
        lastFetchAttemptMs = 0L
        val hasApiKey = authStore.hasValidApiKey()
        _accountState.update {
            AccountState(
                isSignedIn = false,
                hasValidApiKey = hasApiKey,
                identity = null
            )
        }
    }

    fun onSessionRefreshedFromInterceptor(session: AuthSessionPayload) {
        val user = session.user
        val hasApiKey = authStore.hasValidApiKey()
        _accountState.update { current ->
            current.copy(
                isSignedIn = true,
                hasValidApiKey = hasApiKey,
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
        httpProvider.cookieJar.removeCookies(AUTH_COOKIES)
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
        try {
            val sessions = api.fetchActiveSessions(allowInteractiveChallenge = false)
            val latestExpirySec = sessions
                .firstOrNull { it.current }?.expiresAtSeconds
                ?: sessions.maxOfOrNull { it.expiresAtSeconds }
                ?: 0L
            if (latestExpirySec > 0L) {
                authStore.updateSessionExpiry(latestExpirySec * 1000L)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val LOGIN_COOKIE: String = "access_token"
        const val REFRESH_COOKIE: String = "refresh_token"
        private val AUTH_COOKIES: Set<String> = setOf(LOGIN_COOKIE, REFRESH_COOKIE)
        private const val USER_FETCH_COOLDOWN_MS: Long = 30_000L
    }
}
