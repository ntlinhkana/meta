package com.kana.meta.platform

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

actual object PlatformHttpEngineFactory {
    actual fun create(role: HttpClientRole): HttpClientEngine = OkHttp.create {
        config {
            when (role) {
                HttpClientRole.API -> {
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(30, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                }
                HttpClientRole.AUTH_REFRESH -> {
                    connectTimeout(15, TimeUnit.SECONDS)
                    readTimeout(25, TimeUnit.SECONDS)
                    writeTimeout(25, TimeUnit.SECONDS)
                }
                HttpClientRole.IMAGE -> {
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(30, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                }
                HttpClientRole.OTA -> {
                    connectTimeout(15, TimeUnit.SECONDS)
                    readTimeout(60, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                    cookieJar(okhttp3.CookieJar.NO_COOKIES)
                }
            }
            followRedirects(true)
        }
    }
}

actual object PlatformUserAgent {
    actual fun current(): String =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    actual fun warmUpAsync() {
    }
}

actual object PlatformWebViewCookies {
    actual fun importCookies(onCookies: (List<PlatformCookie>) -> Unit) {
        onCookies(emptyList())
    }

    actual suspend fun importCookiesSuspend(): List<PlatformCookie> = emptyList()

    actual fun syncCookieToSystem(cookie: PlatformCookie) {
    }

    actual fun clearAllWebViewCookies() {
    }
}

actual class PlatformNetworkMonitor actual constructor() {
    private val _transport = MutableStateFlow(TransportKind.WIFI)
    actual val transport: StateFlow<TransportKind> = _transport.asStateFlow()

    actual fun stop() {
    }
}
