package com.kana.meta.data.sync

import android.os.SystemClock
import android.util.Base64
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
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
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
    private val database: MetaDatabase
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

    fun refreshLocalFlags() {
        _accountState.value = _accountState.value.copy(
            isSignedIn = hasLoginSession(),
            hasValidApiKey = authStore.hasValidApiKey()
        )
    }

    fun ensureIdentityLoaded(force: Boolean = false) {
        if (!hasLoginSession()) {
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
                val id = runCatching { api.fetchSignedInIdentity() }.getOrNull()
                if (id != null) {
                    _accountState.value = _accountState.value.copy(
                        isSignedIn = true,
                        hasValidApiKey = authStore.hasValidApiKey(),
                        identity = id
                    )
                    syncOnlineBlacklist()
                }
            } finally {
                fetchInFlight.set(false)
            }
        }
    }

    fun onWebViewLoginCompleted() {
        httpProvider.importWebViewCookies()
        val cookie = httpProvider.cookieJar.getCookie(LOGIN_COOKIE)
        if (cookie != null) {
            val exp = extractJwtExpiryMillis(cookie.value) ?: (System.currentTimeMillis() + TimeUnit.DAYS.toMillis(30))
            authStore.saveUserToken(cookie.value, exp)
        }
        refreshLocalFlags()
        ensureIdentityLoaded(force = true)
    }

    suspend fun syncOnlineBlacklist() {
        if (!hasLoginSession() && !authStore.hasValidApiKey()) return
        runCatching {
            val ids = api.fetchOnlineBlacklistIds()
            database.setOnlineBlacklistedTags(ids)
        }.onFailure { MetaLog.w("Failed syncing online blacklist", it) }
    }

    suspend fun logout() {
        httpProvider.cookieJar.removeCookie(LOGIN_COOKIE)
        httpProvider.cookieJar.clearSession()
        httpProvider.clearWebViewCookies()
        authStore.clearUserToken()
        database.setOnlineBlacklistedTags(emptySet())
        database.clearSyncBaseline()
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
        _accountState.value = _accountState.value.copy(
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

    fun onSessionExpiredFromInterceptor() {
        if (!hasLoginSession()) return
        httpProvider.cookieJar.removeCookie(LOGIN_COOKIE)
        httpProvider.cookieJar.clearSession()
        authStore.clearUserToken()
        scope.launch {
            database.clearSyncBaseline()
            settingsStore.setFavoriteSyncBaselineReady(false)
        }
        _accountState.value = _accountState.value.copy(isSignedIn = false, identity = null)
    }

    fun clearAllCookies() {
        httpProvider.cookieJar.clearAll()
        httpProvider.clearWebViewCookies()
        refreshLocalFlags()
    }

    private fun extractJwtExpiryMillis(jwt: String): Long? {
        val parts = jwt.split('.')
        if (parts.size != 3) return null
        return runCatching {
            val bytes = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val json = JSONObject(String(bytes, StandardCharsets.UTF_8))
            val expSec = json.optLong("exp", 0L)
            if (expSec > 0L) expSec * 1000L else null
        }.getOrNull()
    }

    companion object {
        const val LOGIN_COOKIE: String = "access_token"
        private const val USER_FETCH_COOLDOWN_MS: Long = 30_000L
    }
}
