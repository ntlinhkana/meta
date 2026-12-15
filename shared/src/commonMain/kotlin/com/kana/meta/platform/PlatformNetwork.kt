package com.kana.meta.platform

import com.kana.meta.core.model.DataUsageType
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.flow.StateFlow

enum class TransportKind {
    WIFI,
    CELLULAR,
    OFFLINE
}

enum class HttpClientRole {
    API,
    AUTH_REFRESH,
    IMAGE,
    OTA
}

data class PlatformCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val expiresAtMillis: Long = 0L,
    val secure: Boolean = true,
    val httpOnly: Boolean = false
)

expect object PlatformHttpEngineFactory {
    fun create(role: HttpClientRole): HttpClientEngine
}

expect object PlatformUserAgent {
    fun current(): String
    fun warmUpAsync()
}

expect object PlatformWebViewCookies {
    fun importCookies(onCookies: (List<PlatformCookie>) -> Unit)
    suspend fun importCookiesSuspend(): List<PlatformCookie>
    fun syncCookieToSystem(cookie: PlatformCookie)
    fun clearAllWebViewCookies()
}

expect class PlatformNetworkMonitor() {
    val transport: StateFlow<TransportKind>
    fun stop()
}

fun TransportKind.resolveDataUsage(
    wifiPolicy: DataUsageType,
    mobilePolicy: DataUsageType
): DataUsageType = when (this) {
    TransportKind.WIFI -> wifiPolicy
    TransportKind.CELLULAR -> mobilePolicy
    TransportKind.OFFLINE -> DataUsageType.NONE
}
