package com.kana.meta.platform

import com.kana.meta.core.policy.IspBypassPolicy
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.util.concurrent.TimeUnit

actual object PlatformHttpEngineFactory {
    actual fun create(role: HttpClientRole, proxyConfig: HttpProxyConfig?): HttpClientEngine = OkHttp.create {
        config {
            when (role) {
                HttpClientRole.API -> {
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(30, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                    if (proxyConfig != null && proxyConfig.port in 1..65535) {
                        proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyConfig.host, proxyConfig.port)))
                    }
                }
                HttpClientRole.AUTH_REFRESH -> {
                    connectTimeout(15, TimeUnit.SECONDS)
                    readTimeout(25, TimeUnit.SECONDS)
                    writeTimeout(25, TimeUnit.SECONDS)
                    if (proxyConfig != null && proxyConfig.port in 1..65535) {
                        proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyConfig.host, proxyConfig.port)))
                    }
                }
                HttpClientRole.IMAGE -> {
                    connectTimeout(20, TimeUnit.SECONDS)
                    readTimeout(30, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                    if (proxyConfig != null && proxyConfig.port in 1..65535) {
                        proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyConfig.host, proxyConfig.port)))
                    }
                }
                HttpClientRole.OTA -> {
                    connectTimeout(15, TimeUnit.SECONDS)
                    readTimeout(60, TimeUnit.SECONDS)
                    writeTimeout(30, TimeUnit.SECONDS)
                    cookieJar(okhttp3.CookieJar.NO_COOKIES)
                    proxy(Proxy.NO_PROXY)
                }
                HttpClientRole.DOH_BOOTSTRAP -> {
                    connectTimeout(2_500, TimeUnit.MILLISECONDS)
                    readTimeout(2_500, TimeUnit.MILLISECONDS)
                    writeTimeout(2_500, TimeUnit.MILLISECONDS)
                    callTimeout(3_000, TimeUnit.MILLISECONDS)
                    cookieJar(okhttp3.CookieJar.NO_COOKIES)
                    proxy(Proxy.NO_PROXY)
                    retryOnConnectionFailure(false)
                }
            }
            followRedirects(true)
        }
    }

    actual fun createProbeEngine(
        proxyConfig: HttpProxyConfig?,
        timeoutMs: Long,
        followRedirects: Boolean
    ): HttpClientEngine = OkHttp.create {
        config {
            val safeMs = timeoutMs.coerceAtLeast(1_000L)
            connectTimeout(safeMs, TimeUnit.MILLISECONDS)
            readTimeout(safeMs, TimeUnit.MILLISECONDS)
            writeTimeout(safeMs, TimeUnit.MILLISECONDS)
            callTimeout(safeMs + 1_000L, TimeUnit.MILLISECONDS)
            cookieJar(okhttp3.CookieJar.NO_COOKIES)
            followRedirects(followRedirects)
            followSslRedirects(followRedirects)
            retryOnConnectionFailure(false)
            if (proxyConfig != null && proxyConfig.port in 1..65535) {
                proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxyConfig.host, proxyConfig.port)))
            } else {
                proxy(Proxy.NO_PROXY)
            }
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

    private val _isVpnActive = MutableStateFlow(false)
    actual val isVpnActive: StateFlow<Boolean> = _isVpnActive.asStateFlow()

    actual fun hasGlobalUnicastIpv6(): Boolean {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching false
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet6Address && IspBypassPolicy.isGlobalUnicastIpv6Bytes(addr.address)) {
                        return@runCatching true
                    }
                }
            }
            false
        }.getOrDefault(false)
    }

    actual fun isIpv6OnlyNetwork(): Boolean = false

    actual fun networkFingerprint(): String {
        return "${_transport.value.name}|vpn=${_isVpnActive.value}|v6=${hasGlobalUnicastIpv6()}"
    }

    actual fun stop() {
    }
}
