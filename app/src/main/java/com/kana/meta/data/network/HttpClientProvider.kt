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
import com.kana.meta.core.policy.HostSecurityPolicy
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
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Path.Companion.toOkioPath
import java.io.File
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
    private val onSessionRejected: () -> Unit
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

    val apiClient: OkHttpClient = buildApiClient()
    val imageClient: OkHttpClient = buildImageClient()
    val imageLoader: ImageLoader = buildCoilImageLoader()

    private fun buildApiClient(): OkHttpClient {
        val dispatcher = Dispatcher().apply {
            maxRequests = 25
            maxRequestsPerHost = 25
        }
        return OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .cookieJar(cookieJar)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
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

    private inner class UserAgentAndCloudflareInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .build()
            val response = chain.proceed(req)
            val isApiV2 = req.url.encodedPath.startsWith("/api/v2/")
            val needsCfChallenge = HostSecurityPolicy.isSiteHost(req.url.host) &&
                (response.code == 503 || (!isApiV2 && response.code == 403))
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
            val authHeader = authStore.getAuthorizationHeader()
            val req = if (authHeader != null && orig.header("Authorization") == null) {
                orig.newBuilder().header("Authorization", authHeader).build()
            } else {
                orig
            }
            val response = chain.proceed(req)
            if (authHeader != null && (response.code == 401 || response.code == 403)) {
                if (authHeader.startsWith("User ")) {
                    MetaLog.w("Upstream rejected JWT (${response.code}); clearing expired session")
                    onSessionRejected()
                } else if (authHeader.startsWith("Key ")) {
                    authStore.setApiKeyValid(false)
                }
            }
            return response
        }
    }
}
