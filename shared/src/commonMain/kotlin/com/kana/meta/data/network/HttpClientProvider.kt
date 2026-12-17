package com.kana.meta.data.network

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.platform.HttpClientRole
import com.kana.meta.platform.KeyValueStore
import com.kana.meta.platform.KeyValueStoreFactory
import com.kana.meta.platform.PlatformCookie
import com.kana.meta.platform.PlatformHttpEngineFactory
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.platform.PlatformWebViewCookies
import com.kana.meta.platform.withLock
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.parseServerSetCookieHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile

class HostFilteredCookieJar(
    private val store: KeyValueStore = KeyValueStoreFactory.open("Login", secure = false)
) {
    private val lock = PlatformLock()
    private val cookies = LinkedHashMap<String, PlatformCookie>()

    init {
        loadPersisted()
    }

    fun getCookie(name: String): PlatformCookie? = lock.withLock {
        val now = PlatformTime.currentTimeMillis()
        cookies.values.firstOrNull { c ->
            c.name == name && (c.expiresAtMillis <= 0L || c.expiresAtMillis > now)
        }
    }

    fun buildCookieHeader(host: String): String? = lock.withLock {
        if (!HostSecurityPolicy.isSiteHost(host)) return@withLock null
        val now = PlatformTime.currentTimeMillis()
        val matching = cookies.values.filter { c ->
            (c.expiresAtMillis <= 0L || c.expiresAtMillis > now) &&
                HostSecurityPolicy.belongsToSite(host, c.domain)
        }
        if (matching.isEmpty()) return@withLock null
        matching.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun saveFromResponseHeaders(host: String, setCookieHeaders: List<String>) {
        if (!HostSecurityPolicy.isSiteHost(host) || setCookieHeaders.isEmpty()) return
        val now = PlatformTime.currentTimeMillis()
        lock.withLock {
            var changed = false
            for (rawHeader in setCookieHeaders) {
                val parsed = runCatching { parseServerSetCookieHeader(rawHeader) }.getOrNull() ?: continue
                val domain = (parsed.domain?.trimStart('.')?.ifBlank { host } ?: host).lowercase()
                if (!HostSecurityPolicy.isSiteHost(domain)) continue
                val key = "$domain|${parsed.path ?: "/"}|${parsed.name}"
                val maxAgeSec = parsed.maxAge
                val expMs = when {
                    maxAgeSec != null && maxAgeSec <= 0 -> -1L
                    maxAgeSec != null -> now + maxAgeSec * 1000L
                    parsed.expires != null -> parsed.expires!!.timestamp
                    else -> 0L
                }
                if (expMs < 0L || (expMs > 0L && expMs <= now)) {
                    if (cookies.remove(key) != null) changed = true
                } else {
                    val item = PlatformCookie(
                        name = parsed.name,
                        value = parsed.value,
                        domain = domain,
                        path = parsed.path ?: "/",
                        expiresAtMillis = expMs,
                        secure = parsed.secure,
                        httpOnly = parsed.httpOnly
                    )
                    cookies[key] = item
                    changed = true
                }
            }
            if (changed) persistLocked()
        }
    }

    fun putAll(list: List<PlatformCookie>) {
        if (list.isEmpty()) return
        val now = PlatformTime.currentTimeMillis()
        lock.withLock {
            var changed = false
            for (c in list) {
                val domain = c.domain.trimStart('.').lowercase()
                if (!HostSecurityPolicy.isSiteHost(domain)) continue
                if (c.expiresAtMillis > 0L && c.expiresAtMillis <= now) continue
                val key = "$domain|${c.path}|${c.name}"
                cookies[key] = c.copy(domain = domain)
                changed = true
            }
            if (changed) persistLocked()
        }
    }

    fun removeCookie(name: String) = lock.withLock {
        val toRemove = cookies.keys.filter { cookies[it]?.name == name }
        if (toRemove.isNotEmpty()) {
            for (k in toRemove) cookies.remove(k)
            persistLocked()
        }
    }

    fun clearSession() = lock.withLock {
        val toRemove = cookies.keys.filter { (cookies[it]?.expiresAtMillis ?: 0L) <= 0L }
        if (toRemove.isNotEmpty()) {
            for (k in toRemove) cookies.remove(k)
            persistLocked()
        }
    }

    fun clearAll() = lock.withLock {
        cookies.clear()
        store.edit { clear() }
    }

    private fun loadPersisted() {
        val raw = store.getString(KEY_COOKIES_JSON, null) ?: return
        val arr = MetaJson.parseArrayOrNull(raw) ?: return
        val now = PlatformTime.currentTimeMillis()
        for (i in arr.indices) {
            val o = arr.optObject(i) ?: continue
            val name = o.optString("name")
            val value = o.optString("value")
            val domain = o.optString("domain").trimStart('.').lowercase()
            if (name.isEmpty() || domain.isEmpty() || !HostSecurityPolicy.isSiteHost(domain)) continue
            val exp = o.optLong("expiresAtMillis", 0L)
            if (exp > 0L && exp <= now) continue
            val path = o.optString("path", "/")
            cookies["$domain|$path|$name"] = PlatformCookie(
                name = name,
                value = value,
                domain = domain,
                path = path,
                expiresAtMillis = exp,
                secure = o.optBoolean("secure", true),
                httpOnly = o.optBoolean("httpOnly", false)
            )
        }
    }

    private fun persistLocked() {
        val arr = buildJsonArray {
            for (c in cookies.values) {
                if (c.expiresAtMillis > 0L || c.name == "cf_clearance" || c.name == "access_token" || c.name == "refresh_token") {
                    add(
                        buildJsonObject {
                            put("name", c.name)
                            put("value", c.value)
                            put("domain", c.domain)
                            put("path", c.path)
                            put("expiresAtMillis", c.expiresAtMillis)
                            put("secure", c.secure)
                            put("httpOnly", c.httpOnly)
                        }
                    )
                }
            }
        }
        store.edit { putString(KEY_COOKIES_JSON, arr.toString()) }
    }

    companion object {
        private const val KEY_COOKIES_JSON: String = "meta_cookies_v1"
    }
}

data class ApiHttpResult(
    val statusCode: Int,
    val headers: Headers,
    val bodyText: String
)

class HttpClientProvider(
    val authStore: MetaAuthStore,
    val cloudflareBridge: CloudflareChallengeBridge,
    val cookieJar: HostFilteredCookieJar = HostFilteredCookieJar(),
    apiEngine: HttpClientEngine? = null,
    authEngine: HttpClientEngine? = null,
    imageEngine: HttpClientEngine? = null,
    private val cookieImporter: suspend () -> List<PlatformCookie> = { PlatformWebViewCookies.importCookiesSuspend() }
) {
    private val refreshCoordinator = AuthRefreshCoordinator()
    private val refreshMutex = Mutex()

    @Volatile
    var onSessionRefreshed: ((AuthSessionPayload) -> Unit)? = null

    @Volatile
    var onSessionExpired: (() -> Unit)? = null

    private val authRefreshClientLazy = lazy {
        HttpClient(authEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.AUTH_REFRESH)) {
            expectSuccess = false
        }
    }
    val authRefreshClient: HttpClient by authRefreshClientLazy

    private val apiClientLazy = lazy {
        HttpClient(apiEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.API)) {
            expectSuccess = false
        }
    }
    val apiClient: HttpClient by apiClientLazy

    private val imageHeadersPlugin = createClientPlugin("MetaImageHeaders") {
        onRequest { request, _ ->
            request.headers.remove(HttpHeaders.UserAgent)
            request.headers.append(HttpHeaders.UserAgent, PlatformUserAgent.current())
            val host = request.url.host
            if (host.isNotBlank() && HostSecurityPolicy.isSiteHost(host)) {
                cookieJar.buildCookieHeader(host)?.let { cookieHeader ->
                    request.headers.remove(HttpHeaders.Cookie)
                    request.headers.append(HttpHeaders.Cookie, cookieHeader)
                }
            }
        }
    }

    private val imageClientLazy = lazy {
        HttpClient(imageEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.IMAGE)) {
            expectSuccess = false
            install(imageHeadersPlugin)
        }
    }
    val imageClient: HttpClient by imageClientLazy

    private val otaClientLazy = lazy {
        HttpClient(PlatformHttpEngineFactory.create(HttpClientRole.OTA)) {
            expectSuccess = false
        }
    }
    val otaClient: HttpClient by otaClientLazy

    init {
        PlatformUserAgent.warmUpAsync()
    }

    fun userAgent(): String = PlatformUserAgent.current()

    fun importWebViewCookies(onDone: (() -> Unit)? = null) {
        PlatformWebViewCookies.importCookies { list ->
            cookieJar.putAll(list)
            onDone?.invoke()
        }
    }

    suspend fun importWebViewCookiesSuspend() {
        val cookies = runCatching { cookieImporter() }.getOrDefault(emptyList())
        if (cookies.isNotEmpty()) {
            cookieJar.putAll(cookies)
        }
    }

    fun clearWebViewCookies() {
        PlatformWebViewCookies.clearAllWebViewCookies()
    }

    suspend fun executeApiRequest(
        useAuthClient: Boolean = false,
        overrideAuthHeader: String? = null,
        method: HttpMethod = HttpMethod.Get,
        url: String,
        jsonBody: String? = null,
        allowRetry: Boolean = (method == HttpMethod.Get),
        allowInteractiveChallenge: Boolean = true
    ): ApiHttpResult {
        val target = if (useAuthClient) authRefreshClient else apiClient
        var attempt = 0
        val maxTransportAttempts = if (allowRetry) 2 else 1
        var lastError: Throwable? = null

        while (attempt < maxTransportAttempts) {
            attempt++
            try {
                val sentAuth = overrideAuthHeader ?: if (!useAuthClient) authStore.getAuthorizationHeader() else null
                var result = performRawRequest(target, method, url, jsonBody, sentAuth)

                if (result.statusCode == 401 && !useAuthClient && overrideAuthHeader == null && sentAuth?.startsWith("User ") == true) {
                    val failedAccess = sentAuth.removePrefix("User ").trim()
                    val outcome = performSingleFlightRefresh(failedAccess)
                    val refreshedToken = when (outcome) {
                        is AuthRefreshOutcome.ReusedFreshToken -> outcome.accessToken
                        is AuthRefreshOutcome.Refreshed -> outcome.session.accessToken
                        is AuthRefreshOutcome.SessionExpired, is AuthRefreshOutcome.TransientFailure -> null
                    }
                    if (!refreshedToken.isNullOrBlank()) {
                        result = performRawRequest(target, method, url, jsonBody, "User $refreshedToken")
                    }
                }

                val statusCode = result.statusCode
                if (statusCode == 403 || statusCode == 503) {
                    val ct = result.headers[HttpHeaders.ContentType]
                    val cfMit = result.headers["cf-mitigated"]
                    if (allowInteractiveChallenge &&
                        ApiErrorParser.isCloudflareManagedChallenge(statusCode, ct, cfMit, result.bodyText)
                    ) {
                        val solved = cloudflareBridge.awaitChallengeResolution(url)
                        if (solved) {
                            importWebViewCookiesSuspend()
                            val retryAuth = overrideAuthHeader ?: if (!useAuthClient) authStore.getAuthorizationHeader() else null
                            return performRawRequest(target, method, url, jsonBody, retryAuth)
                        }
                    }
                }

                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                if (attempt >= maxTransportAttempts) throw e
                delay(250L)
            }
        }
        throw lastError ?: IllegalStateException("Request failed: $url")
    }

    private suspend fun performRawRequest(
        client: HttpClient,
        method: HttpMethod,
        url: String,
        jsonBody: String?,
        authHeader: String?
    ): ApiHttpResult {
        val host = com.kana.meta.core.util.UriParser.parse(url)?.host.orEmpty()
        val resp: HttpResponse = client.request(url) {
            this.method = method
            applyCommonHeaders(host, authHeader)
            if (!jsonBody.isNullOrEmpty()) {
                contentType(ContentType.Application.Json)
                setBody(jsonBody)
            }
        }
        val setCookies = resp.headers.getAll(HttpHeaders.SetCookie).orEmpty()
        if (setCookies.isNotEmpty() && host.isNotBlank()) {
            cookieJar.saveFromResponseHeaders(host, setCookies)
        }
        val bodyText = runCatching { resp.bodyAsText() }.getOrDefault("")
        return ApiHttpResult(
            statusCode = resp.status.value,
            headers = resp.headers,
            bodyText = bodyText
        )
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyCommonHeaders(host: String, authHeader: String?) {
        header(HttpHeaders.UserAgent, PlatformUserAgent.current())
        header(HttpHeaders.Accept, "application/json, text/plain, */*")
        if (host.isNotBlank() && HostSecurityPolicy.isSiteHost(host)) {
            cookieJar.buildCookieHeader(host)?.let { header(HttpHeaders.Cookie, it) }
            if (!authHeader.isNullOrBlank()) {
                header(HttpHeaders.Authorization, authHeader)
            }
        }
    }

    private suspend fun performSingleFlightRefresh(failedAccessToken: String): AuthRefreshOutcome {
        return refreshMutex.withLock {
            val latest = authStore.getUserToken()?.trim().orEmpty()
            if (latest.isNotEmpty() && latest != failedAccessToken.trim()) {
                return@withLock AuthRefreshOutcome.ReusedFreshToken(latest)
            }
            val refreshToken = authStore.getRefreshToken()?.trim().orEmpty()
            if (refreshToken.isEmpty()) {
                authStore.clearUserToken()
                onSessionExpired?.invoke()
                return@withLock AuthRefreshOutcome.SessionExpired("No refresh token stored")
            }
            val refreshResult: RefreshHttpResult = try {
                val payload = buildJsonObject { put("refresh_token", refreshToken) }.toString()
                val resp = performRawRequest(
                    client = authRefreshClient,
                    method = HttpMethod.Post,
                    url = "${UrlUtils.apiBaseUrl()}auth/refresh",
                    jsonBody = payload,
                    authHeader = null
                )
                val code = resp.statusCode
                val body = resp.bodyText
                when {
                    code in 200..299 -> {
                        val obj = MetaJson.parseObjectOrNull(body)
                        val session = obj?.let { NhentaiApi.parseAuthSessionPayload(it) }
                        if (session != null) {
                            RefreshHttpResult.Success(session)
                        } else {
                            RefreshHttpResult.TransientError("Invalid refresh payload")
                        }
                    }
                    code == 401 -> RefreshHttpResult.Unauthorized("Refresh token expired")
                    else -> RefreshHttpResult.TransientError("Refresh HTTP $code")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                MetaLog.w("Refresh call transient error", e)
                RefreshHttpResult.TransientError(e.message ?: "Network error")
            }

            refreshCoordinator.refreshIfNeeded(
                failedAccessToken = failedAccessToken,
                currentAccessTokenProvider = { authStore.getUserToken() },
                currentRefreshTokenProvider = { authStore.getRefreshToken() },
                performRefreshCall = { refreshResult },
                onSessionRefreshed = { session ->
                    authStore.saveUserSession(
                        accessToken = session.accessToken,
                        refreshToken = session.refreshToken,
                        expiresAtMillis = PlatformTime.currentTimeMillis() + MetaAuthStore.DEFAULT_SESSION_TTL_MS
                    )
                    onSessionRefreshed?.invoke(session)
                },
                onSessionExpired = {
                    authStore.clearUserToken()
                    onSessionExpired?.invoke()
                }
            )
        }
    }

    fun close() {
        if (apiClientLazy.isInitialized()) runCatching { apiClient.close() }
        if (authRefreshClientLazy.isInitialized()) runCatching { authRefreshClient.close() }
        if (imageClientLazy.isInitialized()) runCatching { imageClient.close() }
        if (otaClientLazy.isInitialized()) runCatching { otaClient.close() }
    }
}
