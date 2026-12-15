package com.kana.meta.platform

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSDate
import kotlin.coroutines.resume
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieExpires
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.distantPast
import platform.Foundation.timeIntervalSince1970
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_cancel
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.WebKit.WKWebView
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile

actual object PlatformHttpEngineFactory {
    actual fun create(role: HttpClientRole): HttpClientEngine = Darwin.create {
        configureSession {
            when (role) {
                HttpClientRole.API -> {
                    timeoutIntervalForRequest = 30.0
                    timeoutIntervalForResource = 60.0
                    HTTPMaximumConnectionsPerHost = 12
                }
                HttpClientRole.AUTH_REFRESH -> {
                    timeoutIntervalForRequest = 15.0
                    timeoutIntervalForResource = 25.0
                    HTTPMaximumConnectionsPerHost = 4
                }
                HttpClientRole.IMAGE -> {
                    timeoutIntervalForRequest = 30.0
                    timeoutIntervalForResource = 90.0
                    HTTPMaximumConnectionsPerHost = 32
                }
                HttpClientRole.OTA -> {
                    timeoutIntervalForRequest = 20.0
                    timeoutIntervalForResource = 120.0
                    HTTPMaximumConnectionsPerHost = 4
                }
            }
            HTTPShouldSetCookies = false
            HTTPCookieAcceptPolicy = platform.Foundation.NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
        }
    }
}

actual object PlatformUserAgent {
    private const val FALLBACK_UA: String =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
    private const val SUITE_NAME: String = "com.kana.meta.Network"
    private const val KEY_UA: String = "meta_cached_webkit_ua"
    private const val KEY_OS: String = "meta_cached_webkit_ua_os"

    @Volatile
    private var cachedUa: String = FALLBACK_UA

    @Volatile
    private var warmed: Boolean = false

    private var uaProbeWebView: WKWebView? = null

    init {
        val currentOs = NSProcessInfo.processInfo.operatingSystemVersionString
        val defaults = NSUserDefaults(suiteName = SUITE_NAME) ?: NSUserDefaults.standardUserDefaults
        val storedOs = defaults.objectForKey(KEY_OS) as? String
        val storedUa = (defaults.objectForKey(KEY_UA) as? String)?.trim()
        if (storedOs == currentOs && !storedUa.isNullOrBlank()) {
            cachedUa = storedUa
            warmed = true
        }
    }

    actual fun current(): String = cachedUa

    actual fun warmUpAsync() {
        if (warmed) return
        warmed = true
        val currentOs = NSProcessInfo.processInfo.operatingSystemVersionString
        dispatch_async(dispatch_get_main_queue()) {
            val probe = WKWebView()
            uaProbeWebView = probe
            probe.evaluateJavaScript("navigator.userAgent") { result, _ ->
                val resolved = (result as? String)?.trim()
                if (!resolved.isNullOrBlank()) {
                    cachedUa = resolved
                    val defaults = NSUserDefaults(suiteName = SUITE_NAME) ?: NSUserDefaults.standardUserDefaults
                    defaults.setObject(resolved, forKey = KEY_UA)
                    defaults.setObject(currentOs, forKey = KEY_OS)
                }
                uaProbeWebView = null
            }
        }
    }
}

actual object PlatformWebViewCookies {
    actual fun importCookies(onCookies: (List<PlatformCookie>) -> Unit) {
        dispatch_async(dispatch_get_main_queue()) {
            val store = WKWebsiteDataStore.defaultDataStore().httpCookieStore
            store.getAllCookies { rawList ->
                val out = ArrayList<PlatformCookie>()
                val sharedStorage = NSHTTPCookieStorage.sharedHTTPCookieStorage
                if (rawList != null) {
                    for (item in rawList) {
                        val cookie = item as? NSHTTPCookie ?: continue
                        sharedStorage.setCookie(cookie)
                        val expMs = cookie.expiresDate?.timeIntervalSince1970?.let { (it * 1000.0).toLong() } ?: 0L
                        out.add(
                            PlatformCookie(
                                name = cookie.name,
                                value = cookie.value,
                                domain = cookie.domain.trimStart('.'),
                                path = cookie.path,
                                expiresAtMillis = expMs,
                                secure = cookie.isSecure(),
                                httpOnly = cookie.isHTTPOnly()
                            )
                        )
                    }
                }
                onCookies(out)
            }
        }
    }

    actual suspend fun importCookiesSuspend(): List<PlatformCookie> = suspendCancellableCoroutine { cont ->
        importCookies { cookies ->
            if (cont.isActive) {
                cont.resume(cookies)
            }
        }
    }

    actual fun syncCookieToSystem(cookie: PlatformCookie) {
        val props = HashMap<Any?, Any?>()
        props[NSHTTPCookieName] = cookie.name
        props[NSHTTPCookieValue] = cookie.value
        props[NSHTTPCookieDomain] = cookie.domain
        props[NSHTTPCookiePath] = cookie.path.ifBlank { "/" }
        if (cookie.secure) {
            props[NSHTTPCookieSecure] = "TRUE"
        }
        if (cookie.expiresAtMillis > 0L) {
            props[NSHTTPCookieExpires] = NSDate.dateWithTimeIntervalSince1970(cookie.expiresAtMillis / 1000.0)
        }
        val nsCookie = NSHTTPCookie.cookieWithProperties(props) ?: return
        NSHTTPCookieStorage.sharedHTTPCookieStorage.setCookie(nsCookie)
        dispatch_async(dispatch_get_main_queue()) {
            WKWebsiteDataStore.defaultDataStore().httpCookieStore.setCookie(nsCookie, completionHandler = null)
        }
    }

    actual fun clearAllWebViewCookies() {
        val storage = NSHTTPCookieStorage.sharedHTTPCookieStorage
        storage.cookies?.forEach { item ->
            val cookie = item as? NSHTTPCookie
            if (cookie != null) {
                storage.deleteCookie(cookie)
            }
        }
        dispatch_async(dispatch_get_main_queue()) {
            val dataStore = WKWebsiteDataStore.defaultDataStore()
            val types = WKWebsiteDataStore.allWebsiteDataTypes()
            dataStore.removeDataOfTypes(types, modifiedSince = NSDate.distantPast) {
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual class PlatformNetworkMonitor actual constructor() {
    private val _transport = MutableStateFlow(TransportKind.WIFI)
    actual val transport: StateFlow<TransportKind> = _transport.asStateFlow()
    private val monitor = nw_path_monitor_create()

    init {
        val queue = dispatch_queue_create("com.kana.meta.netmon", null)
        nw_path_monitor_set_update_handler(monitor) { path ->
            val kind = when {
                path == null || nw_path_get_status(path) != nw_path_status_satisfied -> TransportKind.OFFLINE
                nw_path_uses_interface_type(path, nw_interface_type_wifi) ||
                    nw_path_uses_interface_type(path, nw_interface_type_wired) -> TransportKind.WIFI
                nw_path_uses_interface_type(path, nw_interface_type_cellular) -> TransportKind.CELLULAR
                else -> TransportKind.WIFI
            }
            _transport.value = kind
        }
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_start(monitor)
    }

    actual fun stop() {
        nw_path_monitor_cancel(monitor)
    }
}
