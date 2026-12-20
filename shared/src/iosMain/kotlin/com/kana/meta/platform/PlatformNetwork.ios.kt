package com.kana.meta.platform

import com.kana.meta.platform.iosnet.meta_net_apply_ios17_session_proxy
import com.kana.meta.platform.iosnet.meta_net_inspect_interfaces
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.KtorNSURLSessionDelegate
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreFoundation.CFRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieAcceptPolicy
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieExpires
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSData
import platform.Foundation.NSNumber
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLRequestUseProtocolCachePolicy
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.distantPast
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_other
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
import kotlin.coroutines.resume

actual object PlatformHttpEngineFactory {
    private val PROXY_EXCEPTIONS: List<String> = listOf(
        "localhost",
        "127.0.0.1",
        "::1",
        "github.com",
        "*.github.com",
        "*.githubusercontent.com",
        "githubassets.com",
        "*.githubassets.com",
        "1.1.1.1",
        "1.0.0.1",
        "8.8.8.8",
        "8.8.4.4",
        "9.9.9.9",
        "149.112.112.112",
        "94.140.14.140",
        "94.140.14.141",
        "223.5.5.5",
        "223.6.6.6",
        "1.12.12.12",
        "120.53.53.53",
        "cloudflare-dns.com",
        "one.one.one.one",
        "dns.google",
        "dns.quad9.net",
        "dns.adguard-dns.com",
        "dns.adguard.com",
        "dns.alidns.com",
        "doh.pub"
    )

    private val NW_PROXY_EXCEPTIONS_NL: String = listOf(
        "localhost",
        "127.0.0.1",
        "::1",
        "github.com",
        "githubusercontent.com",
        "githubassets.com",
        "1.1.1.1",
        "1.0.0.1",
        "8.8.8.8",
        "8.8.4.4",
        "9.9.9.9",
        "149.112.112.112",
        "94.140.14.140",
        "94.140.14.141",
        "223.5.5.5",
        "223.6.6.6",
        "1.12.12.12",
        "120.53.53.53",
        "cloudflare-dns.com",
        "one.one.one.one",
        "dns.google",
        "dns.quad9.net",
        "dns.adguard-dns.com",
        "dns.adguard.com",
        "dns.alidns.com",
        "doh.pub"
    ).joinToString("\n")

    private fun buildProxyDictionary(proxyConfig: HttpProxyConfig?): Map<Any?, *>? {
        if (proxyConfig == null || proxyConfig.host.isBlank() || proxyConfig.port !in 1..65535) {
            return null
        }
        val portNum = NSNumber(int = proxyConfig.port)
        val enabled = NSNumber(int = 1)
        return mapOf<Any?, Any?>(
            "HTTPEnable" to enabled,
            "HTTPProxy" to proxyConfig.host,
            "HTTPPort" to portNum,
            "HTTPSEnable" to enabled,
            "HTTPSProxy" to proxyConfig.host,
            "HTTPSPort" to portNum,
            "ExceptionsList" to PROXY_EXCEPTIONS
        )
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    private fun applyProxyToSessionConfig(
        config: NSURLSessionConfiguration,
        proxyConfig: HttpProxyConfig?
    ) {
        config.connectionProxyDictionary = buildProxyDictionary(proxyConfig)
        if (proxyConfig == null || proxyConfig.host.isBlank() || proxyConfig.port !in 1..65535) {
            return
        }
        autoreleasepool {
            val cfCfg = CFBridgingRetain(config) ?: return@autoreleasepool
            try {
                meta_net_apply_ios17_session_proxy(
                    cfCfg,
                    proxyConfig.host,
                    proxyConfig.port,
                    NW_PROXY_EXCEPTIONS_NL
                )
            } finally {
                CFRelease(cfCfg)
            }
        }
    }

    actual fun create(role: HttpClientRole, proxyConfig: HttpProxyConfig?): HttpClientEngine {
        val ktorDelegate = KtorNSURLSessionDelegate()
        val config = when (role) {
            HttpClientRole.API -> NSURLSessionConfiguration.defaultSessionConfiguration().apply {
                timeoutIntervalForRequest = 30.0
                timeoutIntervalForResource = 60.0
                HTTPMaximumConnectionsPerHost = 12
                applyProxyToSessionConfig(this, proxyConfig)
            }
            HttpClientRole.AUTH_REFRESH -> NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
                timeoutIntervalForRequest = 15.0
                timeoutIntervalForResource = 25.0
                HTTPMaximumConnectionsPerHost = 4
                applyProxyToSessionConfig(this, proxyConfig)
            }
            HttpClientRole.IMAGE -> NSURLSessionConfiguration.defaultSessionConfiguration().apply {
                timeoutIntervalForRequest = 30.0
                timeoutIntervalForResource = 90.0
                HTTPMaximumConnectionsPerHost = 32
                applyProxyToSessionConfig(this, proxyConfig)
            }
            HttpClientRole.OTA -> NSURLSessionConfiguration.defaultSessionConfiguration().apply {
                timeoutIntervalForRequest = 20.0
                timeoutIntervalForResource = 120.0
                HTTPMaximumConnectionsPerHost = 4
                connectionProxyDictionary = null
            }
            HttpClientRole.DOH_BOOTSTRAP -> NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
                timeoutIntervalForRequest = 3.0
                timeoutIntervalForResource = 4.0
                HTTPMaximumConnectionsPerHost = 4
                connectionProxyDictionary = null
            }
        }
        config.HTTPShouldSetCookies = false
        config.HTTPCookieAcceptPolicy = NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
        val session = NSURLSession.sessionWithConfiguration(
            configuration = config,
            delegate = ktorDelegate,
            delegateQueue = null
        )
        val engine = Darwin.create {
            usePreconfiguredSession(session = session, delegate = ktorDelegate)
        }
        return OwnedSessionHttpClientEngine(
            delegate = engine,
            session = session,
            cancelImmediately = false
        )
    }

    actual fun createProbeEngine(
        proxyConfig: HttpProxyConfig?,
        timeoutMs: Long,
        followRedirects: Boolean
    ): HttpClientEngine {
        val ktorDelegate = KtorNSURLSessionDelegate()
        val sec = (timeoutMs.coerceAtLeast(1_000L) / 1000.0)
        val config = NSURLSessionConfiguration.ephemeralSessionConfiguration().apply {
            timeoutIntervalForRequest = sec
            timeoutIntervalForResource = sec + 1.0
            HTTPMaximumConnectionsPerHost = 6
            HTTPShouldSetCookies = false
            HTTPCookieAcceptPolicy = NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
            requestCachePolicy = NSURLRequestUseProtocolCachePolicy
            applyProxyToSessionConfig(this, proxyConfig)
            setAllowsCellularAccess(true)
        }
        val sessionDelegate = if (!followRedirects) {
            NoRedirectSessionDelegate(ktorDelegate)
        } else {
            ktorDelegate
        }
        val session = NSURLSession.sessionWithConfiguration(
            configuration = config,
            delegate = sessionDelegate,
            delegateQueue = null
        )
        val engine = Darwin.create {
            usePreconfiguredSession(session = session, delegate = ktorDelegate)
        }
        return OwnedSessionHttpClientEngine(
            delegate = engine,
            session = session,
            cancelImmediately = true
        )
    }
}

private class OwnedSessionHttpClientEngine(
    private val delegate: HttpClientEngine,
    private val session: NSURLSession,
    private val cancelImmediately: Boolean
) : HttpClientEngine by delegate {
    private val closeLock = PlatformLock()
    private var closed: Boolean = false

    override fun close() {
        val shouldClose = closeLock.withLock {
            if (closed) {
                false
            } else {
                closed = true
                true
            }
        }
        if (!shouldClose) return
        try {
            delegate.close()
        } finally {
            if (cancelImmediately) {
                session.invalidateAndCancel()
            } else {
                session.finishTasksAndInvalidate()
            }
        }
    }
}

private class NoRedirectSessionDelegate(
    private val ktorDelegate: KtorNSURLSessionDelegate
) : NSObject(), NSURLSessionDataDelegateProtocol {
    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveResponse: NSURLResponse,
        completionHandler: (NSURLSessionResponseDisposition) -> Unit
    ) {
        ktorDelegate.URLSession(session, dataTask, didReceiveResponse, completionHandler)
    }

    override fun URLSession(
        session: NSURLSession,
        dataTask: NSURLSessionDataTask,
        didReceiveData: NSData
    ) {
        ktorDelegate.URLSession(session, dataTask, didReceiveData)
    }

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        didCompleteWithError: NSError?
    ) {
        ktorDelegate.URLSession(session, task, didCompleteWithError)
    }

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit
    ) {
        completionHandler(null)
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

    private fun isBundledIosApp(): Boolean {
        val bundle = NSBundle.mainBundle
        return !bundle.bundleIdentifier.isNullOrBlank() && bundle.bundlePath.endsWith(".app")
    }

    actual fun warmUpAsync() {
        if (warmed || !isBundledIosApp()) return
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

    private val _isVpnActive = MutableStateFlow(false)
    actual val isVpnActive: StateFlow<Boolean> = _isVpnActive.asStateFlow()

    private val stateLock = PlatformLock()

    @Volatile
    private var globalIpv6Detected: Boolean = false

    @Volatile
    private var routedIpv4Detected: Boolean = true

    @Volatile
    private var lastVpnIfaceDetected: Boolean = false

    @Volatile
    private var lastInspectElapsedMs: Long = Long.MIN_VALUE / 4

    @Volatile
    private var lastPathEpoch: Long = 0L

    private val monitor = nw_path_monitor_create()

    init {
        val (initialVpn, _, initialTransport) = refreshInterfaceFlags(force = true)
        _transport.value = initialTransport
        _isVpnActive.value = initialTransport != TransportKind.OFFLINE && initialVpn
        val queue = dispatch_queue_create("com.kana.meta.netmon", null)
        nw_path_monitor_set_update_handler(monitor) { path ->
            val (vpnIface, _, _) = refreshInterfaceFlags(force = true)
            val kind = when {
                path == null || nw_path_get_status(path) != nw_path_status_satisfied -> TransportKind.OFFLINE
                nw_path_uses_interface_type(path, nw_interface_type_wifi) ||
                    nw_path_uses_interface_type(path, nw_interface_type_wired) -> TransportKind.WIFI
                nw_path_uses_interface_type(path, nw_interface_type_cellular) -> TransportKind.CELLULAR
                else -> TransportKind.WIFI
            }
            val otherIface = path != null && nw_path_uses_interface_type(path, nw_interface_type_other)
            _transport.value = kind
            _isVpnActive.value = kind != TransportKind.OFFLINE && (vpnIface || otherIface)
            lastPathEpoch += 1L
        }
        nw_path_monitor_set_queue(monitor, queue)
        nw_path_monitor_start(monitor)
    }

    private fun refreshInterfaceFlags(force: Boolean = false): Triple<Boolean, Boolean, TransportKind> {
        val nowMs = PlatformTime.elapsedRealtimeMillis()
        if (!force && (nowMs - lastInspectElapsedMs) in 0L..2_999L) {
            return Triple(lastVpnIfaceDetected, globalIpv6Detected, _transport.value)
        }
        return stateLock.withLock {
            val recheckMs = PlatformTime.elapsedRealtimeMillis()
            if (!force && (recheckMs - lastInspectElapsedMs) in 0L..2_999L) {
                return@withLock Triple(lastVpnIfaceDetected, globalIpv6Detected, _transport.value)
            }
            memScoped {
                val vpnVar = alloc<IntVar>()
                val v6Var = alloc<IntVar>()
                val hintVar = alloc<IntVar>()
                val v4Var = alloc<IntVar>()
                vpnVar.value = 0
                v6Var.value = 0
                hintVar.value = 0
                v4Var.value = 0
                meta_net_inspect_interfaces(vpnVar.ptr, v6Var.ptr, hintVar.ptr, v4Var.ptr)
                val hasVpn = vpnVar.value != 0
                val hasV6 = v6Var.value != 0
                val hasV4 = v4Var.value != 0
                val transportHint = when (hintVar.value) {
                    1 -> TransportKind.WIFI
                    2 -> TransportKind.CELLULAR
                    else -> TransportKind.OFFLINE
                }
                lastVpnIfaceDetected = hasVpn
                globalIpv6Detected = hasV6
                routedIpv4Detected = hasV4
                lastInspectElapsedMs = recheckMs
                Triple(hasVpn, hasV6, transportHint)
            }
        }
    }

    actual fun hasGlobalUnicastIpv6(): Boolean {
        refreshInterfaceFlags(force = false)
        return globalIpv6Detected
    }

    actual fun isIpv6OnlyNetwork(): Boolean {
        if (_transport.value == TransportKind.OFFLINE) return false
        refreshInterfaceFlags(force = false)
        return globalIpv6Detected && !routedIpv4Detected
    }

    actual fun networkFingerprint(): String {
        val (vpnIface, hasV6, _) = refreshInterfaceFlags(force = false)
        val vpn = _isVpnActive.value || vpnIface
        val v6Only = hasV6 && !routedIpv4Detected
        return "${_transport.value.name}|vpn=$vpn|v6=$hasV6|v6only=$v6Only|ep=$lastPathEpoch"
    }

    actual fun stop() {
        nw_path_monitor_cancel(monitor)
    }
}
