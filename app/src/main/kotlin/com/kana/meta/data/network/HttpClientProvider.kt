package com.kana.meta.data.network

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import java.util.Locale
import coil3.EventListener
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowRgb565
import coil3.serviceLoaderEnabled
import com.franmontiel.persistentcookiejar.PersistentCookieJar
import com.franmontiel.persistentcookiejar.cache.SetCookieCache
import com.franmontiel.persistentcookiejar.persistence.SharedPrefsCookiePersistor
import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.NhentaiRateLimitInterceptor
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.archive.ArchiveCoilFetcherFactory
import com.kana.meta.data.cache.ImageCacheTtlIndex
import com.kana.meta.data.cache.ManagedCoilDiskCache
import com.kana.meta.data.cache.NoOpDiskOnlyDecoder
import com.kana.meta.data.prefs.MetaAuthStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Path.Companion.toOkioPath
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class HostFilteredCookieJar(
    private val delegate: PersistentCookieJar
) : CookieJar {
    private val writeLock = Any()

    @Volatile
    private var snapshot: List<Cookie>? = null
    private val allKnownCookies = LinkedHashMap<String, Cookie>()
    private var initializedFromDelegate: Boolean = false

    private fun cookieKey(c: Cookie): String =
        "${c.domain.lowercase(Locale.ROOT)}|${c.path}|${c.name}"

    private fun ensureInitializedLocked() {
        if (initializedFromDelegate) return
        initializedFromDelegate = true
        val seedUrls = listOfNotNull(
            UrlUtils.baseUrl().toHttpUrlOrNull(),
            "https://${UrlUtils.imageHost()}/".toHttpUrlOrNull(),
            "https://${UrlUtils.thumbHost()}/".toHttpUrlOrNull()
        )
        for (u in seedUrls) {
            for (c in delegate.loadForRequest(u)) {
                allKnownCookies[cookieKey(c)] = c
            }
        }
        rebuildSnapshotLocked()
    }

    private fun rebuildSnapshotLocked() {
        val now = System.currentTimeMillis()
        val iter = allKnownCookies.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.expiresAt < now) {
                iter.remove()
            }
        }
        snapshot = ArrayList(allKnownCookies.values)
    }

    private fun currentSnapshot(): List<Cookie> {
        snapshot?.let { return it }
        return synchronized(writeLock) {
            ensureInitializedLocked()
            snapshot ?: emptyList()
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!HostSecurityPolicy.isSiteHost(url.host)) return
        synchronized(writeLock) {
            ensureInitializedLocked()
            delegate.saveFromResponse(url, cookies)
            val now = System.currentTimeMillis()
            for (c in cookies) {
                val key = cookieKey(c)
                if (c.expiresAt < now) {
                    allKnownCookies.remove(key)
                } else {
                    allKnownCookies[key] = c
                }
            }
            rebuildSnapshotLocked()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!HostSecurityPolicy.isSiteHost(url.host)) return emptyList()
        val snap = currentSnapshot()
        if (snap.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        var result: ArrayList<Cookie>? = null
        for (c in snap) {
            if (c.expiresAt >= now && c.matches(url)) {
                if (result == null) result = ArrayList(snap.size)
                result.add(c)
            }
        }
        return result ?: emptyList()
    }

    fun getCookie(name: String): Cookie? {
        val baseUrl = UrlUtils.baseUrl().toHttpUrlOrNull() ?: return null
        val snap = currentSnapshot()
        val now = System.currentTimeMillis()
        for (c in snap) {
            if (c.name == name && c.expiresAt >= now && c.matches(baseUrl)) {
                return c
            }
        }
        return null
    }

    fun removeCookie(name: String) {
        removeCookies(setOf(name))
    }

    fun removeCookies(names: Set<String>) {
        if (names.isEmpty()) return
        val baseUrl = UrlUtils.baseUrl().toHttpUrlOrNull() ?: return
        synchronized(writeLock) {
            ensureInitializedLocked()
            val iter = allKnownCookies.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.name in names) {
                    iter.remove()
                }
            }
            val remaining = ArrayList(allKnownCookies.values)
            delegate.clear()
            if (remaining.isNotEmpty()) {
                delegate.saveFromResponse(baseUrl, remaining)
            }
            rebuildSnapshotLocked()
        }
    }

    fun clearSession() {
        synchronized(writeLock) {
            ensureInitializedLocked()
            delegate.clearSession()
            val iter = allKnownCookies.entries.iterator()
            while (iter.hasNext()) {
                if (!iter.next().value.persistent) {
                    iter.remove()
                }
            }
            rebuildSnapshotLocked()
        }
    }

    fun clearAll() {
        synchronized(writeLock) {
            delegate.clear()
            allKnownCookies.clear()
            initializedFromDelegate = true
            snapshot = emptyList()
        }
    }
}

class HttpClientProvider(
    private val appContext: Context,
    private val authStore: MetaAuthStore,
    private val challengeBridge: CloudflareChallengeBridge,
    private val customDns: Dns = Dns.SYSTEM,
    private val customProxySelector: ProxySelector? = null,
    private val rateLimitInterceptor: NhentaiRateLimitInterceptor? = null,
    private val onProtectedTransportSuccess: ((host: String) -> Unit)? = null,
    private val onProtectedTransportFailure: ((host: String, error: IOException, userAgent: String, callCanceled: Boolean) -> Unit)? = null,
    private val onSessionRejected: () -> Unit,
    private val onSessionRefreshed: (AuthSessionPayload) -> Unit = {},
    private val onApiKeyInvalidated: (() -> Unit)? = null,
    private val maxImageCacheBytesProvider: () -> Long = { 640L * 1024L * 1024L },
    private val cacheIoScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    val userAgent: String by lazy {
        runCatching {
            WebSettings.getDefaultUserAgent(appContext)
        }.getOrDefault(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        )
    }

    val cookieJar: HostFilteredCookieJar by lazy {
        HostFilteredCookieJar(
            PersistentCookieJar(
                SetCookieCache(),
                SharedPrefsCookiePersistor(appContext.getSharedPreferences("Login", Context.MODE_PRIVATE))
            )
        )
    }

    private val sharedApiConnectionPoolLazy = lazy { ConnectionPool(12, 5, TimeUnit.MINUTES) }
    private val sharedApiConnectionPool: ConnectionPool by sharedApiConnectionPoolLazy
    private val sharedImageConnectionPoolLazy = lazy { ConnectionPool(24, 5, TimeUnit.MINUTES) }
    private val sharedImageConnectionPool: ConnectionPool by sharedImageConnectionPoolLazy
    private val refreshCoordinator: AuthRefreshCoordinator = AuthRefreshCoordinator()

    val authRefreshClient: OkHttpClient by lazy { buildAuthRefreshClient() }
    val apiClient: OkHttpClient by lazy { buildApiClient() }
    val imageClient: OkHttpClient by lazy { buildImageClient() }
    private val managedCoilDiskCacheLazy = lazy { buildManagedCoilDiskCache() }
    val managedCoilDiskCache: ManagedCoilDiskCache by managedCoilDiskCacheLazy
    private val imageLoaderLazy = lazy { buildCoilImageLoader() }
    val imageLoader: ImageLoader by imageLoaderLazy

    fun isImageLoaderInitialized(): Boolean = imageLoaderLazy.isInitialized()

    fun isManagedCoilDiskCacheInitialized(): Boolean = managedCoilDiskCacheLazy.isInitialized()

    fun evictAllConnections() {
        if (sharedApiConnectionPoolLazy.isInitialized()) {
            runCatching { sharedApiConnectionPool.evictAll() }
        }
        if (sharedImageConnectionPoolLazy.isInitialized()) {
            runCatching { sharedImageConnectionPool.evictAll() }
        }
    }

    fun evictApiConnectionsOnly() {
        if (sharedApiConnectionPoolLazy.isInitialized()) {
            runCatching { sharedApiConnectionPool.evictAll() }
        }
    }

    private fun buildAuthRefreshClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(sharedApiConnectionPool)
            .cookieJar(cookieJar)
            .dns(customDns)
            .apply { customProxySelector?.let { proxySelector(it) } }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    private fun buildApiClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 25
            maxRequestsPerHost = 25
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(sharedApiConnectionPool)
            .cookieJar(cookieJar)
            .dns(customDns)
            .apply { customProxySelector?.let { proxySelector(it) } }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .addInterceptor(IdempotentGetRetryInterceptor())
            .addInterceptor(UserAgentAndCloudflareInterceptor())
            .addInterceptor(AuthHeaderInterceptor())
            .apply { rateLimitInterceptor?.let { addInterceptor(it) } }
            .addInterceptor(DpiCircuitBreakerInterceptor())
            .build()
    }

    private fun buildImageClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 96
            maxRequestsPerHost = 32
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(sharedImageConnectionPool)
            .cookieJar(cookieJar)
            .dns(customDns)
            .apply { customProxySelector?.let { proxySelector(it) } }
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .build()
                chain.proceed(req)
            }
            .addInterceptor(DpiCircuitBreakerInterceptor())
            .build()
    }

    private fun buildManagedCoilDiskCache(): ManagedCoilDiskCache {
        val diskDir = File(appContext.cacheDir, "coil_image_cache").apply { mkdirs() }
        val delegate = DiskCache.Builder()
            .directory(diskDir.toOkioPath())
            .maxSizeBytes(1024L * 1024L * 1024L)
            .build()
        val ttlIndex = ImageCacheTtlIndex(
            indexFile = File(appContext.filesDir, "meta_image_cache_ttl.bin"),
            coilCacheDir = diskDir,
            ioScope = cacheIoScope
        ).apply {
            loadFromDiskSync()
        }
        return ManagedCoilDiskCache(
            delegate = delegate,
            ttlIndex = ttlIndex,
            maxSizeBytesProvider = maxImageCacheBytesProvider,
            trimScope = cacheIoScope
        )
    }

    @SuppressLint("ObsoleteSdkInt")
    private fun buildCoilImageLoader(): ImageLoader {
        val isLowRam = runCatching {
            (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }.getOrDefault(false)
        return ImageLoader.Builder(appContext)
            .serviceLoaderEnabled(false)
            .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(3))
            .allowRgb565(isLowRam)
            .components {
                add(NoOpDiskOnlyDecoder.Factory())
                add(ArchiveCoilFetcherFactory(appContext))
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(appContext, if (isLowRam) 0.25 else 0.35)
                    .build()
            }
            .diskCache { managedCoilDiskCache }
            .eventListener(object : EventListener() {
                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    if (result.dataSource == DataSource.MEMORY_CACHE) {
                        val cacheKey = request.diskCacheKey ?: result.memoryCacheKey?.key
                        if (!cacheKey.isNullOrEmpty()) {
                            managedCoilDiskCache.ttlIndex.touchIfTracked(cacheKey)
                        }
                    }
                }
            })
            .build()
    }

    fun importWebViewCookies(): Int {
        val baseUrl = UrlUtils.baseUrl()
        val httpUrl = baseUrl.toHttpUrlOrNull() ?: return 0
        val raw = runCatching { CookieManager.getInstance().getCookie(baseUrl) }.getOrNull().orEmpty()
        if (raw.isBlank()) return 0
        val nowMs = System.currentTimeMillis()
        val cfExpiryMs = nowMs + 24L * 60L * 60L * 1000L
        val parsed = raw.split(';').mapNotNull { part ->
            val trimmed = part.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 0) return@mapNotNull null
            val name = trimmed.substring(0, eqIdx).trim()
            val value = trimmed.substring(eqIdx + 1).trim()
            if (name.isEmpty()) return@mapNotNull null
            if (name.equals("cf_clearance", ignoreCase = true) || name.startsWith("__cf_")) {
                runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(httpUrl.host)
                        .path("/")
                        .secure()
                        .expiresAt(cfExpiryMs)
                        .build()
                }.getOrNull() ?: Cookie.parse(httpUrl, trimmed)
            } else {
                Cookie.parse(httpUrl, trimmed)
            }
        }
        if (parsed.isNotEmpty()) {
            cookieJar.saveFromResponse(httpUrl, parsed)
        }
        return parsed.size
    }

    fun hasCfClearanceCookie(): Boolean {
        if (cookieJar.getCookie("cf_clearance") != null) return true
        val raw = runCatching {
            CookieManager.getInstance().getCookie(UrlUtils.baseUrl())
        }.getOrNull().orEmpty()
        if (raw.isBlank()) return false
        for (part in raw.split(';')) {
            val trimmed = part.trim()
            if (trimmed.startsWith("cf_clearance=")) {
                val value = trimmed.substring("cf_clearance=".length).trim()
                if (value.isNotEmpty()) return true
            }
        }
        return false
    }

    fun clearWebViewCookies() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }

    private fun executeBlockingRefresh(refreshToken: String): RefreshHttpResult {
        val payload = JSONObject().put("refresh_token", refreshToken)
        val req = Request.Builder()
            .url("${UrlUtils.apiBaseUrl()}auth/refresh")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return try {
            authRefreshClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                when (resp.code) {
                    in 200..299 -> {
                        val session = NhentaiApi.parseAuthSessionPayload(JSONObject(body))
                        if (session != null) {
                            RefreshHttpResult.Success(session)
                        } else {
                            RefreshHttpResult.TransientError("Malformed refresh response")
                        }
                    }
                    401 -> {
                        val err = ApiErrorParser.parseHttpError(
                            statusCode = 401,
                            contentType = resp.header("Content-Type"),
                            cfMitigatedHeader = resp.header("cf-mitigated"),
                            retryAfterHeader = resp.header("Retry-After"),
                            body = body
                        )
                        RefreshHttpResult.Unauthorized(err.userMessage)
                    }
                    else -> RefreshHttpResult.TransientError("Refresh returned HTTP ${resp.code}")
                }
            }
        } catch (e: Exception) {
            RefreshHttpResult.TransientError(e.message ?: "Refresh network error")
        }
    }

    private inner class IdempotentGetRetryInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            if (!req.method.equals("GET", ignoreCase = true)) {
                return chain.proceed(req)
            }
            return try {
                chain.proceed(req)
            } catch (first: IOException) {
                if (chain.call().isCanceled() || !isRetryableTransientIo(first)) throw first
                chain.proceed(req)
            }
        }

        private fun isRetryableTransientIo(e: IOException): Boolean {
            if (e is UnknownHostException ||
                e is SSLException ||
                e is SocketTimeoutException ||
                e is ConnectException ||
                e is MetaApiException ||
                e.message?.startsWith("Off-site redirect detected") == true
            ) {
                return false
            }
            return true
        }
    }

    private inner class UserAgentAndCloudflareInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .build()
            val response = chain.proceed(req)
            if (!HostSecurityPolicy.isSiteHost(req.url.host)) return response
            val code = response.code
            val contentType = response.header("Content-Type")
            val cfMitigated = response.header("cf-mitigated")
            val shouldPeek = (code == 403 || code == 503) &&
                !cfMitigated.equals("challenge", ignoreCase = true) &&
                (contentType == null || !contentType.contains("application/json", ignoreCase = true))
            val preview = if (shouldPeek) {
                runCatching { response.peekBody(4096).string() }.getOrDefault("")
            } else {
                ""
            }
            val needsCfChallenge = ApiErrorParser.isCloudflareManagedChallenge(
                statusCode = code,
                contentType = contentType,
                cfMitigatedHeader = cfMitigated,
                bodyPreview = preview
            )
            if (!needsCfChallenge) return response

            val challengePolicy = chain.request().tag(InteractiveChallengePolicy::class.java)
                ?: InteractiveChallengePolicy.FOREGROUND_INTERACTIVE
            if (!challengePolicy.allowInteractiveChallenge || !challengeBridge.canPresentInteractiveChallenge()) {
                response.close()
                throw MetaApiException(
                    apiError = MetaApiError.CloudflareChallenge(
                        "Cloudflare verification suppressed for background or offline-reader session."
                    ),
                    statusCode = code
                )
            }

            val targetUrl = req.url.toString()
            response.close()
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            val solved = runBlocking {
                val outcome = CompletableDeferred<Boolean>()
                val awaitJob = launch {
                    var result = false
                    try {
                        result = challengeBridge.awaitChallengeResolution(targetUrl)
                    } finally {
                        outcome.complete(result)
                    }
                }
                val cancelWatcher = launch {
                    while (!outcome.isCompleted) {
                        if (chain.call().isCanceled()) {
                            awaitJob.cancel()
                            outcome.complete(false)
                            break
                        }
                        delay(150L)
                    }
                }
                try {
                    outcome.await()
                } finally {
                    cancelWatcher.cancel()
                    awaitJob.cancel()
                }
            }
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            if (!solved) {
                throw MetaApiException(
                    apiError = MetaApiError.CloudflareChallenge("Cloudflare verification was cancelled or timed out."),
                    statusCode = code
                )
            }
            importWebViewCookies()
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            return chain.proceed(req)
        }
    }

    private inner class AuthHeaderInterceptor : Interceptor {
        private fun isPublicReadGet(req: Request): Boolean {
            if (!req.method.equals("GET", ignoreCase = true)) return false
            val p = req.url.encodedPath
            if (!p.startsWith("/api/v2/")) return false
            return !p.startsWith("/api/v2/user") &&
                !p.startsWith("/api/v2/favorites") &&
                !p.startsWith("/api/v2/blacklist") &&
                !p.startsWith("/api/v2/auth") &&
                !p.startsWith("/api/v2/keys")
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val orig = chain.request()
            if (!HostSecurityPolicy.isSiteHost(orig.url.host) || !orig.url.encodedPath.startsWith("/api/v2/")) {
                return chain.proceed(orig)
            }
            val explicitAuth = orig.header("Authorization")
            val authHeader = explicitAuth ?: authStore.getAuthorizationHeader()
            val req = if (authHeader != null && explicitAuth == null) {
                orig.newBuilder().header("Authorization", authHeader).build()
            } else {
                orig
            }
            val response = chain.proceed(req)
            if (response.code != 401 || authHeader == null) {
                return response
            }
            if (authHeader.startsWith("Key ")) {
                if (explicitAuth == null) {
                    authStore.setApiKeyValid(false)
                    onApiKeyInvalidated?.invoke()
                    if (isPublicReadGet(orig)) {
                        response.close()
                        val anonReq = orig.newBuilder().removeHeader("Authorization").build()
                        return chain.proceed(anonReq)
                    }
                }
                return response
            }
            if (!authHeader.startsWith("User ")) {
                return response
            }
            val failedToken = authHeader.removePrefix("User ").trim()
            val outcome = refreshCoordinator.refreshIfNeeded(
                failedAccessToken = failedToken,
                currentAccessTokenProvider = { authStore.getUserToken() },
                currentRefreshTokenProvider = { authStore.getRefreshToken() },
                performRefreshCall = { refreshToken -> executeBlockingRefresh(refreshToken) },
                onSessionRefreshed = { session ->
                    authStore.saveUserSession(
                        accessToken = session.accessToken,
                        refreshToken = session.refreshToken
                    )
                    onSessionRefreshed(session)
                },
                onSessionExpired = {
                    MetaLog.w("Refresh failed or unavailable after 401; clearing session")
                    authStore.clearUserToken()
                    cookieJar.removeCookies(setOf("access_token", "refresh_token"))
                    onSessionRejected()
                }
            )
            val replayToken = when (outcome) {
                is AuthRefreshOutcome.ReusedFreshToken -> outcome.accessToken
                is AuthRefreshOutcome.Refreshed -> outcome.session.accessToken
                is AuthRefreshOutcome.SessionExpired -> {
                    if (explicitAuth == null && isPublicReadGet(orig)) {
                        response.close()
                        val fallbackAuth = authStore.getAuthorizationHeader()
                        val fallbackReq = orig.newBuilder().apply {
                            if (fallbackAuth != null) {
                                header("Authorization", fallbackAuth)
                            } else {
                                removeHeader("Authorization")
                            }
                        }.build()
                        return chain.proceed(fallbackReq)
                    }
                    null
                }
                is AuthRefreshOutcome.TransientFailure -> null
            } ?: return response

            response.close()
            val retryReq = orig.newBuilder()
                .header("Authorization", "User $replayToken")
                .build()
            return chain.proceed(retryReq)
        }
    }

    private inner class DpiCircuitBreakerInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            val host = req.url.host
            return try {
                val response = chain.proceed(req)
                val finalHost = response.request.url.host
                if (MetaDpiBypassCoreEngine.isOffSiteRedirectHijack(host, finalHost)) {
                    val hijackError = IOException("Off-site redirect detected from $host to $finalHost")
                    response.close()
                    onProtectedTransportFailure?.invoke(host, hijackError, userAgent, chain.call().isCanceled())
                    throw hijackError
                }
                onProtectedTransportSuccess?.invoke(host)
                response
            } catch (ioe: IOException) {
                onProtectedTransportFailure?.invoke(host, ioe, userAgent, chain.call().isCanceled())
                throw ioe
            }
        }
    }
}
