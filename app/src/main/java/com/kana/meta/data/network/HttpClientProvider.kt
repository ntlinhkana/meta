package com.kana.meta.data.network

import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.franmontiel.persistentcookiejar.PersistentCookieJar
import com.franmontiel.persistentcookiejar.cache.SetCookieCache
import com.franmontiel.persistentcookiejar.persistence.SharedPrefsCookiePersistor
import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.policy.ApiErrorParser
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.cache.NoOpDiskOnlyDecoder
import com.kana.meta.data.prefs.MetaAuthStore
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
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
import java.util.concurrent.TimeUnit

class HostFilteredCookieJar(
    private val delegate: PersistentCookieJar
) : CookieJar {
    private val inMemoryCache = LinkedHashMap<String, Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!HostSecurityPolicy.isSiteHost(url.host)) return
        synchronized(this) {
            for (c in cookies) {
                inMemoryCache["${c.domain}|${c.name}"] = c
            }
            delegate.saveFromResponse(url, cookies)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!HostSecurityPolicy.isSiteHost(url.host)) return emptyList()
        return synchronized(this) {
            delegate.loadForRequest(url)
        }
    }

    fun getCookie(name: String): Cookie? {
        val baseUrl = UrlUtils.baseUrl().toHttpUrlOrNull() ?: return null
        return loadForRequest(baseUrl).firstOrNull { it.name == name }
    }

    fun removeCookie(name: String) {
        val baseUrl = UrlUtils.baseUrl().toHttpUrlOrNull() ?: return
        synchronized(this) {
            val remaining = delegate.loadForRequest(baseUrl).filterNot { it.name == name }
            delegate.clear()
            if (remaining.isNotEmpty()) {
                delegate.saveFromResponse(baseUrl, remaining)
            }
        }
    }

    fun clearSession() {
        synchronized(this) {
            delegate.clearSession()
            inMemoryCache.clear()
        }
    }

    fun clearAll() {
        synchronized(this) {
            delegate.clear()
            inMemoryCache.clear()
        }
    }
}

class HttpClientProvider(
    private val appContext: Context,
    private val authStore: MetaAuthStore,
    private val challengeBridge: CloudflareChallengeBridge,
    private val onSessionRejected: () -> Unit,
    private val onSessionRefreshed: (AuthSessionPayload) -> Unit = {}
) {
    val userAgent: String = runCatching {
        WebSettings.getDefaultUserAgent(appContext)
    }.getOrDefault(
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    )

    val cookieJar: HostFilteredCookieJar = HostFilteredCookieJar(
        PersistentCookieJar(
            SetCookieCache(),
            SharedPrefsCookiePersistor(appContext.getSharedPreferences("Login", Context.MODE_PRIVATE))
        )
    )

    private val sharedApiConnectionPool: ConnectionPool = ConnectionPool(12, 5, TimeUnit.MINUTES)
    private val refreshCoordinator: AuthRefreshCoordinator = AuthRefreshCoordinator()

    val authRefreshClient: OkHttpClient = buildAuthRefreshClient()
    val apiClient: OkHttpClient = buildApiClient()
    val imageClient: OkHttpClient = buildImageClient()
    val imageLoader: ImageLoader = buildCoilImageLoader()

    private fun buildAuthRefreshClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(sharedApiConnectionPool)
            .cookieJar(cookieJar)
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
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .addInterceptor(IdempotentGetRetryInterceptor())
            .addInterceptor(UserAgentAndCloudflareInterceptor())
            .addInterceptor(AuthHeaderInterceptor())
            .build()
    }

    private fun buildImageClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 96
            maxRequestsPerHost = 32
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
            .cookieJar(cookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", userAgent)
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    private fun buildCoilImageLoader(): ImageLoader {
        val diskDir = File(appContext.cacheDir, "coil_image_cache").apply { mkdirs() }
        return ImageLoader.Builder(appContext)
            .components {
                add(NoOpDiskOnlyDecoder.Factory())
                add(OkHttpNetworkFetcherFactory(callFactory = { imageClient }))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(appContext, 0.40)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(diskDir.toOkioPath())
                    .maxSizeBytes(640L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    fun importWebViewCookies(): Int {
        val baseUrl = UrlUtils.baseUrl()
        val httpUrl = baseUrl.toHttpUrlOrNull() ?: return 0
        val raw = runCatching { CookieManager.getInstance().getCookie(baseUrl) }.getOrNull().orEmpty()
        if (raw.isBlank()) return 0
        val parsed = raw.split(';').mapNotNull { part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            Cookie.parse(httpUrl, trimmed)
        }
        if (parsed.isNotEmpty()) {
            cookieJar.saveFromResponse(httpUrl, parsed)
        }
        return parsed.size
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
                if (chain.call().isCanceled()) throw first
                chain.proceed(req)
            }
        }
    }

    private inner class UserAgentAndCloudflareInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .build()
            val response = chain.proceed(req)
            if (!HostSecurityPolicy.isSiteHost(req.url.host)) return response
            val preview = if (response.code == 403 || response.code == 503) {
                runCatching { response.peekBody(4096).string() }.getOrDefault("")
            } else {
                ""
            }
            val needsCfChallenge = ApiErrorParser.isCloudflareManagedChallenge(
                statusCode = response.code,
                contentType = response.header("Content-Type"),
                cfMitigatedHeader = response.header("cf-mitigated"),
                bodyPreview = preview
            )
            if (!needsCfChallenge) return response

            val targetUrl = req.url.toString()
            response.close()
            val solved = runBlocking {
                challengeBridge.awaitChallengeResolution(targetUrl)
            }
            if (!solved) {
                return chain.proceed(req)
            }
            importWebViewCookies()
            return chain.proceed(req)
        }
    }

    private inner class AuthHeaderInterceptor : Interceptor {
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
                    onSessionRejected()
                }
            )
            val replayToken = when (outcome) {
                is AuthRefreshOutcome.ReusedFreshToken -> outcome.accessToken
                is AuthRefreshOutcome.Refreshed -> outcome.session.accessToken
                is AuthRefreshOutcome.SessionExpired,
                is AuthRefreshOutcome.TransientFailure -> null
            } ?: return response

            response.close()
            val retryReq = orig.newBuilder()
                .header("Authorization", "User $replayToken")
                .build()
            return chain.proceed(retryReq)
        }
    }
}
