package com.kana.meta.data.network

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.NhentaiRateLimiter
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.core.util.MetaJson
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UriParser
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.optBoolean
import com.kana.meta.core.util.optLong
import com.kana.meta.core.util.optObject
import com.kana.meta.core.util.optString
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.platform.HttpClientRole
import com.kana.meta.platform.HttpProxyConfig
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.IOException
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

    fun removeCookie(name: String) {
        removeCookies(setOf(name))
    }

    fun removeCookies(names: Set<String>) = lock.withLock {
        if (names.isEmpty()) return@withLock
        val lower = names.map { it.lowercase() }.toHashSet()
        val toRemove = cookies.keys.filter { key ->
            val name = cookies[key]?.name?.lowercase()
            name != null && name in lower
        }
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
    private val apiEngine: HttpClientEngine? = null,
    private val authEngine: HttpClientEngine? = null,
    private val imageEngine: HttpClientEngine? = null,
    private val cookieImporter: suspend () -> List<PlatformCookie> = { PlatformWebViewCookies.importCookiesSuspend() },
    private val rateLimiter: NhentaiRateLimiter? = null,
    private val onProtectedTransportSuccess: ((host: String) -> Unit)? = null,
    private val onProtectedTransportFailure: ((host: String, error: Throwable, userAgent: String, callCanceled: Boolean) -> Unit)? = null,
    private val onApiKeyInvalidated: (() -> Unit)? = null
) {
    private val refreshCoordinator = AuthRefreshCoordinator()
    private val refreshMutex = Mutex()
    private val clientLock = PlatformLock()
    private val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var currentProxyConfig: HttpProxyConfig? = null

    @Volatile
    var onSessionRefreshed: ((AuthSessionPayload) -> Unit)? = null

    @Volatile
    var onSessionExpired: (() -> Unit)? = null

    private var authRefreshClientRef: HttpClient? = null
    private var apiClientRef: HttpClient? = null
    private var imageClientRef: HttpClient? = null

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

    val authRefreshClient: HttpClient
        get() = clientLock.withLock {
            authRefreshClientRef ?: buildAuthRefreshClient(currentProxyConfig).also { authRefreshClientRef = it }
        }

    val apiClient: HttpClient
        get() = clientLock.withLock {
            apiClientRef ?: buildApiClient(currentProxyConfig).also { apiClientRef = it }
        }

    val imageClient: HttpClient
        get() = clientLock.withLock {
            imageClientRef ?: buildImageClient(currentProxyConfig).also { imageClientRef = it }
        }

    private val otaClientLazy = lazy {
        HttpClient(PlatformHttpEngineFactory.create(HttpClientRole.OTA)) {
            expectSuccess = false
        }
    }
    val otaClient: HttpClient by otaClientLazy

    init {
        PlatformUserAgent.warmUpAsync()
    }

    fun currentImageClient(): HttpClient = imageClient

    fun hasCfClearanceCookie(): Boolean = cookieJar.getCookie("cf_clearance") != null

    fun reconfigureProxy(proxyConfig: HttpProxyConfig?) {
        val oldClients = ArrayList<HttpClient>(3)
        clientLock.withLock {
            if (currentProxyConfig == proxyConfig) return
            currentProxyConfig = proxyConfig
            if (apiEngine == null) {
                apiClientRef?.let(oldClients::add)
                apiClientRef = null
            }
            if (authEngine == null) {
                authRefreshClientRef?.let(oldClients::add)
                authRefreshClientRef = null
            }
            if (imageEngine == null) {
                imageClientRef?.let(oldClients::add)
                imageClientRef = null
            }
        }
        retireOldClientsAsync(oldClients)
    }

    fun evictAllConnections() {
        val oldClients = ArrayList<HttpClient>(3)
        clientLock.withLock {
            if (apiEngine == null) {
                apiClientRef?.let(oldClients::add)
                apiClientRef = null
            }
            if (authEngine == null) {
                authRefreshClientRef?.let(oldClients::add)
                authRefreshClientRef = null
            }
            if (imageEngine == null) {
                imageClientRef?.let(oldClients::add)
                imageClientRef = null
            }
        }
        retireOldClientsAsync(oldClients)
    }

    fun evictApiConnectionsOnly() {
        val oldClients = ArrayList<HttpClient>(2)
        clientLock.withLock {
            if (apiEngine == null) {
                apiClientRef?.let(oldClients::add)
                apiClientRef = null
            }
            if (authEngine == null) {
                authRefreshClientRef?.let(oldClients::add)
                authRefreshClientRef = null
            }
        }
        retireOldClientsAsync(oldClients)
    }

    private fun retireOldClientsAsync(oldClients: List<HttpClient>) {
        if (oldClients.isEmpty()) return
        providerScope.launch {
            delay(1_500L)
            for (c in oldClients) {
                runCatching { c.close() }
            }
        }
    }

    private fun buildAuthRefreshClient(proxyConfig: HttpProxyConfig?): HttpClient {
        return HttpClient(authEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.AUTH_REFRESH, proxyConfig)) {
            expectSuccess = false
        }
    }

    private fun buildApiClient(proxyConfig: HttpProxyConfig?): HttpClient {
        return HttpClient(apiEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.API, proxyConfig)) {
            expectSuccess = false
        }
    }

    private fun buildImageClient(proxyConfig: HttpProxyConfig?): HttpClient {
        return HttpClient(imageEngine ?: PlatformHttpEngineFactory.create(HttpClientRole.IMAGE, proxyConfig)) {
            expectSuccess = false
            install(imageHeadersPlugin)
        }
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
        allowInteractiveChallenge: Boolean = true,
        priority: ApiRequestPriority = ApiRequestPriority.FOREGROUND
    ): ApiHttpResult {
        var attempt = 0
        val maxTransportAttempts = if (allowRetry) 2 else 1
        var lastError: Throwable? = null

        while (attempt < maxTransportAttempts) {
            attempt++
            try {
                val result = executeAttemptWithAuthRecovery(
                    useAuthClient = useAuthClient,
                    overrideAuthHeader = overrideAuthHeader,
                    method = method,
                    url = url,
                    jsonBody = jsonBody,
                    priority = priority
                )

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
                            return executeAttemptWithAuthRecovery(
                                useAuthClient = useAuthClient,
                                overrideAuthHeader = overrideAuthHeader,
                                method = method,
                                url = url,
                                jsonBody = jsonBody,
                                priority = priority
                            )
                        }
                    }
                }

                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                if (!isRetryableTransientError(e) || attempt >= maxTransportAttempts) throw e
                delay(250L)
            }
        }
        throw lastError ?: IllegalStateException("Request failed: $url")
    }

    private suspend fun executeAttemptWithAuthRecovery(
        useAuthClient: Boolean,
        overrideAuthHeader: String?,
        method: HttpMethod,
        url: String,
        jsonBody: String?,
        priority: ApiRequestPriority
    ): ApiHttpResult {
        val sentAuth = overrideAuthHeader ?: if (!useAuthClient) authStore.getAuthorizationHeader() else null
        var result = executeWithRateLimitAndBreaker(
            useAuthClient = useAuthClient,
            method = method,
            url = url,
            jsonBody = jsonBody,
            authHeader = sentAuth,
            priority = priority
        )

        if (result.statusCode == 401 && !useAuthClient && overrideAuthHeader == null && sentAuth?.startsWith("User ") == true) {
            val failedAccess = sentAuth.removePrefix("User ").trim()
            when (val outcome = performSingleFlightRefresh(failedAccess)) {
                is AuthRefreshOutcome.ReusedFreshToken -> {
                    result = executeWithRateLimitAndBreaker(
                        useAuthClient = useAuthClient,
                        method = method,
                        url = url,
                        jsonBody = jsonBody,
                        authHeader = "User ${outcome.accessToken}",
                        priority = priority
                    )
                }
                is AuthRefreshOutcome.Refreshed -> {
                    result = executeWithRateLimitAndBreaker(
                        useAuthClient = useAuthClient,
                        method = method,
                        url = url,
                        jsonBody = jsonBody,
                        authHeader = "User ${outcome.session.accessToken}",
                        priority = priority
                    )
                }
                is AuthRefreshOutcome.SessionExpired -> {
                    cookieJar.removeCookies(setOf("access_token", "refresh_token"))
                    if (isPublicReadGet(method, url)) {
                        result = executeWithRateLimitAndBreaker(
                            useAuthClient = useAuthClient,
                            method = method,
                            url = url,
                            jsonBody = jsonBody,
                            authHeader = authStore.getAuthorizationHeader(),
                            priority = priority
                        )
                    }
                }
                is AuthRefreshOutcome.TransientFailure -> Unit
            }
        } else if (result.statusCode == 401 && !useAuthClient && overrideAuthHeader == null && sentAuth?.startsWith("Key ") == true) {
            authStore.setApiKeyValid(false)
            onApiKeyInvalidated?.invoke()
            if (isPublicReadGet(method, url)) {
                result = executeWithRateLimitAndBreaker(
                    useAuthClient = useAuthClient,
                    method = method,
                    url = url,
                    jsonBody = jsonBody,
                    authHeader = null,
                    priority = priority
                )
            }
        }
        return result
    }

    private fun isPublicReadGet(method: HttpMethod, rawUrl: String): Boolean {
        if (method != HttpMethod.Get) return false
        val path = UriParser.parse(rawUrl)?.rawPath ?: return false
        if (!path.startsWith("/api/v2/")) return false
        return !path.startsWith("/api/v2/user") &&
            !path.startsWith("/api/v2/favorites") &&
            !path.startsWith("/api/v2/blacklist") &&
            !path.startsWith("/api/v2/auth") &&
            !path.startsWith("/api/v2/keys")
    }

    private fun isRetryableTransientError(error: Throwable): Boolean {
        if (error is com.kana.meta.core.model.MetaApiException) return false
        val msg = error.message.orEmpty()
        if (msg.startsWith("Off-site redirect detected")) return false
        return true
    }

    private suspend fun executeWithRateLimitAndBreaker(
        useAuthClient: Boolean,
        method: HttpMethod,
        url: String,
        jsonBody: String?,
        authHeader: String?,
        priority: ApiRequestPriority
    ): ApiHttpResult {
        val parsed = UriParser.parse(url)
        val host = parsed?.host.orEmpty()
        val encodedPath = parsed?.rawPath.orEmpty()
        val isAuthenticated = !authHeader.isNullOrBlank()
        val limiter = if (!useAuthClient) rateLimiter else null
        return if (limiter != null && host.isNotBlank() && HostSecurityPolicy.isSiteHost(host)) {
            limiter.execute(
                method = method.value,
                host = host,
                encodedPath = encodedPath,
                isAuthenticated = isAuthenticated,
                priority = priority,
                statusExtractor = { it.statusCode },
                retryAfterExtractor = { it.headers[HttpHeaders.RetryAfter] }
            ) {
                val target = if (useAuthClient) authRefreshClient else apiClient
                performRawRequestWithBreaker(target, method, url, jsonBody, authHeader, host)
            }
        } else {
            val target = if (useAuthClient) authRefreshClient else apiClient
            performRawRequestWithBreaker(target, method, url, jsonBody, authHeader, host)
        }
    }

    private suspend fun performRawRequestWithBreaker(
        client: HttpClient,
        method: HttpMethod,
        url: String,
        jsonBody: String?,
        authHeader: String?,
        origHost: String
    ): ApiHttpResult {
        return try {
            val result = performRawRequest(client, method, url, jsonBody, authHeader, origHost)
            onProtectedTransportSuccess?.invoke(origHost)
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onProtectedTransportFailure?.invoke(origHost, t, userAgent(), false)
            throw t
        }
    }

    private suspend fun performRawRequest(
        client: HttpClient,
        method: HttpMethod,
        url: String,
        jsonBody: String?,
        authHeader: String?,
        origHost: String = UriParser.parse(url)?.host.orEmpty()
    ): ApiHttpResult {
        val resp: HttpResponse = client.request(url) {
            this.method = method
            applyCommonHeaders(origHost, authHeader)
            if (!jsonBody.isNullOrEmpty()) {
                contentType(ContentType.Application.Json)
                setBody(jsonBody)
            }
        }
        val finalHost = UriParser.parse(resp.call.request.url.toString())?.host.orEmpty()
        if (origHost.isNotBlank() &&
            finalHost.isNotBlank() &&
            HostSecurityPolicy.isSiteHost(origHost) &&
            !HostSecurityPolicy.isSiteHost(finalHost)
        ) {
            throw IOException("Off-site redirect detected from $origHost to $finalHost")
        }
        val setCookies = resp.headers.getAll(HttpHeaders.SetCookie).orEmpty()
        if (setCookies.isNotEmpty() && origHost.isNotBlank()) {
            cookieJar.saveFromResponseHeaders(origHost, setCookies)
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
            refreshCoordinator.refreshIfNeeded(
                failedAccessToken = failedAccessToken,
                currentAccessTokenProvider = { authStore.getUserToken() },
                currentRefreshTokenProvider = { authStore.getRefreshToken() },
                performRefreshCall = { refreshToken ->
                    try {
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
                },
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
        providerScope.cancel()
        clientLock.withLock {
            runCatching { apiClientRef?.close() }
            runCatching { authRefreshClientRef?.close() }
            runCatching { imageClientRef?.close() }
            apiClientRef = null
            authRefreshClientRef = null
            imageClientRef = null
        }
        if (otaClientLazy.isInitialized()) runCatching { otaClient.close() }
    }
}
