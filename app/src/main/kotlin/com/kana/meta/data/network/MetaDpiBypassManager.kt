package com.kana.meta.data.network

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.prefs.MetaSettingsSnapshot
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.CancelledKeyException
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException

data class IspBypassProbeStep(
    val mode: IspBypassMode,
    val succeeded: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val detail: String,
    val cdnPassed: Boolean = false,
    val warmBurstMs: Long = 0L
)

data class IspBypassProbeResult(
    val succeeded: Boolean,
    val selectedMode: IspBypassMode?,
    val latencyMs: Long,
    val summary: String,
    val steps: List<IspBypassProbeStep>
)

data class IspBypassRuntimeStatus(
    val enabled: Boolean = false,
    val effectiveMode: IspBypassMode = IspBypassMode.TLS_RECORD_SPLIT,
    val activeProfileCellular: Boolean = false,
    val proxyPort: Int = 0,
    val webViewProxyApplied: Boolean = false,
    val vpnPassthroughActive: Boolean = false,
    val isTesting: Boolean = false,
    val probeStageLabel: String? = null,
    val lastProbeSummary: String? = null,
    val customProxyActive: Boolean = false,
    val customProxySummary: String = "Off",
    val isTestingCustomProxy: Boolean = false
)

class MetaDpiBypassManager(
    private val settingsStore: SettingsStore,
    private val isOnlineSupplier: () -> Boolean = { true },
    private val isVpnActiveSupplier: () -> Boolean = { false },
    private val hasGlobalIpv6Supplier: () -> Boolean = { false },
    private val initialIsCellular: Boolean = false,
    private val onRoutingChanged: () -> Unit = {},
    private val onAutoSwitchedStrategy: ((IspBypassMode) -> Unit)? = null
) {
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lifecycleLock = Any()

    private val handshakeThreadSeq = AtomicInteger(1)
    private val handshakeExecutor: ThreadPoolExecutor = ThreadPoolExecutor(
        2,
        16,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadFactory { runnable ->
            Thread(runnable, "meta-dpi-hs-${handshakeThreadSeq.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    private val nioRelay = NioTunnelRelay()

    @Volatile
    private var serverChannel: ServerSocketChannel? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var activeOnlineCellular: Boolean = initialIsCellular

    @Volatile
    private var lastAppliedWebViewPort: Int = -1

    private val webViewSyncGen = AtomicLong(0L)

    @Volatile
    private var lastAppliedRoutingKey: String? = null

    private val isTestingAtomic = AtomicBoolean(false)
    private val isTestingCustomProxyAtomic = AtomicBoolean(false)
    private val activeTestDeferred = AtomicReference<Deferred<IspBypassProbeResult>?>(null)
    private val failedIpCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val consecutiveTransportFailures = AtomicInteger(0)
    private val lastFailureWaveElapsedMs = AtomicLong(0L)
    private val lastSelfHealElapsedMs = AtomicLong(0L)
    private val selfHealingInFlight = AtomicBoolean(false)

    private val _runtimeStatus = MutableStateFlow(
        IspBypassRuntimeStatus(
            activeProfileCellular = initialIsCellular,
            vpnPassthroughActive = settingsStore.current.ispBypassEnabled && isVpnActiveSupplier(),
            customProxyActive = settingsStore.current.customProxyConfig.isConfiguredAndValid(0),
            customProxySummary = settingsStore.current.customProxyConfig.redactedSummary()
        )
    )
    val runtimeStatus: StateFlow<IspBypassRuntimeStatus> = _runtimeStatus.asStateFlow()

    fun isBypassEffectivelyActive(snap: MetaSettingsSnapshot = settingsStore.current): Boolean {
        return snap.ispBypassEnabled && !isVpnActiveSupplier()
    }

    fun isCustomProxyEffectivelyActive(snap: MetaSettingsSnapshot = settingsStore.current): Boolean {
        return snap.customProxyConfig.isConfiguredAndValid(activePort)
    }

    fun closeActiveTunnels() {
        nioRelay.closeAllTunnels()
    }

    val dohDns: MetaDohDns = MetaDohDns(
        isEnabledProvider = { isBypassEffectivelyActive() && !isCustomProxyEffectivelyActive() },
        dohProviderSupplier = { settingsStore.current.dohProvider },
        isOnlineSupplier = isOnlineSupplier,
        hasGlobalIpv6Supplier = hasGlobalIpv6Supplier
    )

    val okHttpProxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val host = uri?.host ?: return listOf(Proxy.NO_PROXY)
            val snap = settingsStore.current
            val customActive = isCustomProxyEffectivelyActive(snap)
            val bypassActive = isBypassEffectivelyActive(snap)
            if (!customActive && !bypassActive) return listOf(Proxy.NO_PROXY)
            if (!customActive) {
                val effective = snap.effectiveBypassModeFor(activeOnlineCellular)
                if (effective == IspBypassMode.DOH_ONLY) return listOf(Proxy.NO_PROXY)
            }
            if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, UrlUtils.baseHost())) {
                return listOf(Proxy.NO_PROXY)
            }
            val port = ensureProxyStartedLockedIfNeeded()
            if (port <= 0) return listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            MetaLog.w("Loopback gateway connect failed for ${uri?.host}: ${ioe?.message}")
        }
    }

    fun applyCurrentSettingsAsync(onApplied: (() -> Unit)? = null) {
        managerScope.launch {
            applyCurrentSettings()
            if (onApplied != null) {
                mainHandler.post { onApplied() }
            }
        }
    }

    fun onDohProviderChangedAsync() {
        managerScope.launch {
            onDohProviderChanged()
        }
    }

    fun onVpnStateChanged(vpnActive: Boolean) {
        consecutiveTransportFailures.set(0)
        failedIpCooldownUntilMs.clear()
        dohDns.resetPreferredIpFamily()
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        applyCurrentSettingsAsync()
        MetaLog.i("External VPN state changed: active=$vpnActive")
    }

    fun applyCurrentSettings() {
        var clearWebViewAndStop = false
        val shouldNotifyRouting = synchronized(lifecycleLock) {
            val snap = settingsStore.current
            val prefEnabled = snap.ispBypassEnabled
            val vpnActive = isVpnActiveSupplier()
            val bypassActive = prefEnabled && !vpnActive
            val customProxyCfg = snap.customProxyConfig
            val customProxyActive = customProxyCfg.isConfiguredAndValid(activePort)
            val gatewayNeeded = customProxyActive || bypassActive
            val isCell = activeOnlineCellular
            val effective = snap.effectiveBypassModeFor(isCell)
            val port: Int
            if (gatewayNeeded) {
                port = ensureProxyStartedLockedIfNeeded()
                syncWebViewProxyOverride(port)
                _runtimeStatus.update {
                    it.copy(
                        enabled = prefEnabled,
                        effectiveMode = effective,
                        activeProfileCellular = isCell,
                        proxyPort = port,
                        vpnPassthroughActive = prefEnabled && vpnActive,
                        customProxyActive = customProxyCfg.isConfiguredAndValid(port),
                        customProxySummary = customProxyCfg.redactedSummary()
                    )
                }
            } else {
                port = 0
                clearWebViewAndStop = true
                _runtimeStatus.update {
                    it.copy(
                        enabled = prefEnabled,
                        effectiveMode = effective,
                        activeProfileCellular = isCell,
                        proxyPort = 0,
                        webViewProxyApplied = false,
                        vpnPassthroughActive = prefEnabled && vpnActive,
                        customProxyActive = false,
                        customProxySummary = customProxyCfg.redactedSummary()
                    )
                }
            }
            val customSig = "${customProxyActive}|${customProxyCfg.redactedSummary()}|${customProxyCfg.username.hashCode()}|${customProxyCfg.password.hashCode()}"
            val nextKey = "$prefEnabled|$vpnActive|${effective.storageKey}|$port|$isCell|$customSig"
            val changed = lastAppliedRoutingKey != null && lastAppliedRoutingKey != nextKey
            lastAppliedRoutingKey = nextKey
            changed
        }
        if (clearWebViewAndStop) {
            syncWebViewProxyOverride(0) {
                managerScope.launch {
                    stopProxyIfInactive()
                }
            }
        }
        if (shouldNotifyRouting) {
            nioRelay.closeAllTunnels()
            onRoutingChanged()
        }
    }

    private fun stopProxyIfInactive() {
        synchronized(lifecycleLock) {
            if (!isBypassEffectivelyActive() && !isCustomProxyEffectivelyActive()) {
                stopProxyInternalLocked()
            }
        }
    }

    fun onOnlineTransportSwitched(newTransport: TransportKind) {
        if (newTransport == TransportKind.OFFLINE) return
        val nextCellular = newTransport == TransportKind.CELLULAR
        val changed = synchronized(lifecycleLock) {
            if (activeOnlineCellular == nextCellular) {
                false
            } else {
                activeOnlineCellular = nextCellular
                val snap = settingsStore.current
                val effective = snap.effectiveBypassModeFor(nextCellular)
                val customProxyCfg = snap.customProxyConfig
                val customProxyActive = customProxyCfg.isConfiguredAndValid(activePort)
                val customSig = "${customProxyActive}|${customProxyCfg.redactedSummary()}|${customProxyCfg.username.hashCode()}|${customProxyCfg.password.hashCode()}"
                lastAppliedRoutingKey = "${snap.ispBypassEnabled}|${isVpnActiveSupplier()}|${effective.storageKey}|$activePort|$nextCellular|$customSig"
                _runtimeStatus.update {
                    it.copy(
                        activeProfileCellular = nextCellular,
                        effectiveMode = effective
                    )
                }
                true
            }
        }
        if (changed) {
            consecutiveTransportFailures.set(0)
            failedIpCooldownUntilMs.clear()
            dohDns.resetPreferredIpFamily()
            dohDns.clearCache()
            dohDns.evictBootstrapConnections()
            nioRelay.closeAllTunnels()
            onRoutingChanged()
            MetaLog.i("Switched ISP Bypass profile to ${if (nextCellular) "Cellular" else "Wi-Fi"} (keeping port $activePort)")
        }
    }

    fun onDohProviderChanged() {
        consecutiveTransportFailures.set(0)
        failedIpCooldownUntilMs.clear()
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        nioRelay.closeAllTunnels()
        onRoutingChanged()
    }

    fun onProtectedTransportSuccess(host: String) {
        if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, UrlUtils.baseHost())) return
        if (consecutiveTransportFailures.get() != 0) {
            consecutiveTransportFailures.set(0)
        }
    }

    fun onProtectedTransportFailure(
        host: String,
        error: IOException,
        userAgent: String,
        callCanceled: Boolean
    ) {
        if (callCanceled) return
        if (error is MetaApiException || error is NhentaiApi.HttpStatusException) return
        if (error is InterruptedIOException && Thread.currentThread().isInterrupted) return
        if (!isOnlineSupplier() || isVpnActiveSupplier()) return
        val snap = settingsStore.current
        if (isCustomProxyEffectivelyActive(snap)) return
        if (!isBypassEffectivelyActive(snap)) return
        if (isTestingAtomic.get() || selfHealingInFlight.get()) return
        if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, UrlUtils.baseHost())) return
        if (!isQualifyingTransportFailure(error)) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val prevWave = lastFailureWaveElapsedMs.get()
        if (nowElapsed - prevWave < FAILURE_BURST_COALESCE_MS) return
        if (!lastFailureWaveElapsedMs.compareAndSet(prevWave, nowElapsed)) return

        val streak = consecutiveTransportFailures.incrementAndGet()
        if (streak < SELF_HEAL_FAILURE_THRESHOLD) return

        val prevHeal = lastSelfHealElapsedMs.get()
        if (prevHeal > 0L && nowElapsed - prevHeal < SELF_HEAL_COOLDOWN_MS) return
        if (!lastSelfHealElapsedMs.compareAndSet(prevHeal, nowElapsed)) return

        consecutiveTransportFailures.set(0)
        triggerSelfHealingAsync(userAgent)
    }

    private fun isQualifyingTransportFailure(error: IOException): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is MetaApiException || cur is NhentaiApi.HttpStatusException) return false
            if (cur is SSLException ||
                cur is SocketException ||
                cur is EOFException ||
                cur is SocketTimeoutException ||
                cur is ConnectException ||
                cur is UnknownHostException
            ) {
                return true
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("CONNECT: 502", ignoreCase = true) ||
                msg.contains("Connection reset", ignoreCase = true) ||
                msg.contains("broken pipe", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun triggerSelfHealingAsync(userAgent: String) {
        if (!selfHealingInFlight.compareAndSet(false, true)) return
        managerScope.launch {
            try {
                if (!isOnlineSupplier() || isVpnActiveSupplier() || !isBypassEffectivelyActive()) return@launch
                val targetCellular = activeOnlineCellular
                val snap = settingsStore.current
                val prevEffective = snap.effectiveBypassModeFor(targetCellular)
                val configured = snap.configuredBypassModeFor(targetCellular)

                MetaLog.w("ISP Bypass circuit breaker tripped (3+ transport waves); flushing pools & DoH cache")
                failedIpCooldownUntilMs.clear()
                dohDns.clearCache()
                dohDns.evictBootstrapConnections()
                nioRelay.closeAllTunnels()
                onRoutingChanged()

                if (configured == IspBypassMode.AUTO && isOnlineSupplier() && !isVpnActiveSupplier()) {
                    val result = testAndAutoSelect(
                        userAgent = userAgent,
                        targetCellular = targetCellular,
                        preserveAutoConfiguredMode = true
                    )
                    val chosen = result.selectedMode
                    if (result.succeeded && chosen != null && chosen != prevEffective) {
                        onAutoSwitchedStrategy?.let { cb ->
                            mainHandler.post { cb(chosen) }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("ISP Bypass self-healing cycle ended with error: ${t.message}")
            } finally {
                selfHealingInFlight.set(false)
            }
        }
    }

    fun shutdown() {
        syncWebViewProxyOverride(0) {
            synchronized(lifecycleLock) {
                stopProxyInternalLocked()
            }
        }
        synchronized(lifecycleLock) {
            stopProxyInternalLocked()
        }
        nioRelay.shutdown()
        handshakeExecutor.shutdownNow()
    }

    private fun ensureProxyStartedLockedIfNeeded(): Int {
        val existingPort = activePort
        val existingCh = serverChannel
        if (existingPort > 0 && existingCh != null && existingCh.isOpen) {
            return existingPort
        }
        return synchronized(lifecycleLock) {
            val recheckCh = serverChannel
            if (activePort > 0 && recheckCh != null && recheckCh.isOpen) {
                return@synchronized activePort
            }
            try {
                nioRelay.ensureStarted()
                val ssc = ServerSocketChannel.open()
                ssc.configureBlocking(true)
                ssc.socket().reuseAddress = true
                ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64)
                val boundPort = ssc.socket().localPort
                serverChannel = ssc
                activePort = boundPort
                val thread = Thread({ runAcceptLoop(ssc, fixedMode = null) }, "meta-dpi-accept").apply {
                    isDaemon = true
                }
                acceptThread = thread
                thread.start()
                MetaLog.i("Started local NIO DPI loopback proxy on 127.0.0.1:$boundPort")
                boundPort
            } catch (e: Exception) {
                MetaLog.e("Failed to start local DPI loopback proxy", e)
                activePort = 0
                0
            }
        }
    }

    private fun stopProxyInternalLocked() {
        val ssc = serverChannel
        serverChannel = null
        activePort = 0
        runCatching { ssc?.close() }
        acceptThread?.interrupt()
        acceptThread = null
        nioRelay.closeAllTunnels()
    }

    private fun syncWebViewProxyOverride(
        port: Int,
        onCleared: (() -> Unit)? = null
    ) {
        if (port == lastAppliedWebViewPort) {
            if (port == 0) {
                onCleared?.invoke()
            }
            return
        }
        lastAppliedWebViewPort = port
        val gen = webViewSyncGen.incrementAndGet()
        val clearedFired = AtomicBoolean(false)
        val finishClear = {
            if (onCleared != null && clearedFired.compareAndSet(false, true)) {
                onCleared()
            }
        }
        if (port == 0 && onCleared != null) {
            mainHandler.postDelayed({ finishClear() }, WEBVIEW_CLEAR_FALLBACK_TIMEOUT_MS)
        }
        val runOnMain = Runnable {
            if (gen != webViewSyncGen.get()) {
                finishClear()
                return@Runnable
            }
            try {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                    val mainExecutor = Executor { runnable -> mainHandler.post(runnable) }
                    val controller = ProxyController.getInstance()
                    if (port > 0) {
                        val config = ProxyConfig.Builder()
                            .addProxyRule("127.0.0.1:$port")
                            .addBypassRule("<local>")
                            .addBypassRule("localhost")
                            .addBypassRule("127.0.0.1")
                            .addBypassRule("[::1]")
                            .addBypassRule("1.1.1.1")
                            .addBypassRule("1.0.0.1")
                            .addBypassRule("8.8.8.8")
                            .addBypassRule("9.9.9.9")
                            .addBypassRule("github.com")
                            .addBypassRule("*.github.com")
                            .addBypassRule("*.githubusercontent.com")
                            .build()
                        controller.setProxyOverride(config, mainExecutor) {
                            MetaLog.d("WebView ProxyController applied for 127.0.0.1:$port")
                            if (gen == webViewSyncGen.get()) {
                                _runtimeStatus.update { it.copy(webViewProxyApplied = true) }
                            }
                        }
                    } else {
                        controller.clearProxyOverride(mainExecutor) {
                            MetaLog.d("WebView ProxyController cleared")
                            if (gen == webViewSyncGen.get()) {
                                _runtimeStatus.update { it.copy(webViewProxyApplied = false) }
                            }
                            finishClear()
                        }
                    }
                } else {
                    if (gen == webViewSyncGen.get()) {
                        lastAppliedWebViewPort = -1
                        _runtimeStatus.update { it.copy(webViewProxyApplied = false) }
                    }
                    finishClear()
                }
            } catch (t: Throwable) {
                MetaLog.w("WebView ProxyController update skipped: ${t.message}")
                if (gen == webViewSyncGen.get()) {
                    lastAppliedWebViewPort = -1
                    _runtimeStatus.update { it.copy(webViewProxyApplied = false) }
                }
                finishClear()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runOnMain.run()
        } else {
            mainHandler.post(runOnMain)
        }
    }

    private fun runAcceptLoop(
        ssc: ServerSocketChannel,
        fixedMode: AtomicReference<IspBypassMode>?,
        customRelay: NioTunnelRelay = nioRelay,
        fixedCustomProxy: CustomUpstreamProxyConfig? = null
    ) {
        while (ssc.isOpen && !Thread.currentThread().isInterrupted) {
            val clientChannel = try {
                ssc.accept()
            } catch (_: IOException) {
                if (!ssc.isOpen) break
                continue
            } catch (_: Throwable) {
                break
            } ?: break
            try {
                handshakeExecutor.execute {
                    handleClientTunnel(
                        clientChannel = clientChannel,
                        fixedMode = fixedMode?.get(),
                        relay = customRelay,
                        fixedCustomProxy = fixedCustomProxy
                    )
                }
            } catch (_: Exception) {
                runCatching { clientChannel.close() }
            }
        }
    }

    private fun handleClientTunnel(
        clientChannel: SocketChannel,
        fixedMode: IspBypassMode?,
        relay: NioTunnelRelay,
        fixedCustomProxy: CustomUpstreamProxyConfig? = null
    ) {
        var upstreamChannel: SocketChannel? = null
        var handedOff = false
        try {
            clientChannel.configureBlocking(true)
            val clientSocket = clientChannel.socket()
            clientSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
            runCatching { clientSocket.tcpNoDelay = true }
            runCatching { clientSocket.receiveBufferSize = SOCKET_BUFFER_BYTES }
            runCatching { clientSocket.sendBufferSize = SOCKET_BUFFER_BYTES }

            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()

            val headerRead = readHttpConnectHeaders(clientIn) ?: return
            val parsed = parseConnectTarget(headerRead.headerText)
            if (parsed == null) {
                writeStatusAndClose(clientOut, "HTTP/1.1 400 Bad Request\r\n\r\n")
                return
            }
            val (targetHost, targetPort) = parsed
            if (targetPort !in 1..65535 || !IspBypassPolicy.isAllowedProxyTargetHost(targetHost, UrlUtils.baseHost())) {
                writeStatusAndClose(clientOut, "HTTP/1.1 403 Forbidden\r\n\r\n")
                return
            }

            val localPort = clientSocket.localPort
            val activeCustomProxy = fixedCustomProxy ?: run {
                val cfg = settingsStore.current.customProxyConfig
                if (cfg.isConfiguredAndValid(localPort)) cfg else null
            }

            if (activeCustomProxy != null) {
                if (activeCustomProxy.validationError(localPort) != null) {
                    writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return
                }
                val connected = connectCustomProxyChannel(activeCustomProxy, targetHost, targetPort)
                if (connected == null) {
                    writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                    return
                }
                upstreamChannel = connected.first
                val upstreamLeftover = connected.second
                val upstreamSocket = upstreamChannel.socket()
                clientOut.write(CONNECT_OK_RESPONSE)
                if (upstreamLeftover.isNotEmpty()) {
                    clientOut.write(upstreamLeftover)
                }
                clientOut.flush()
                if (headerRead.leftoverBytes.isNotEmpty()) {
                    val upOut = upstreamSocket.getOutputStream()
                    upOut.write(headerRead.leftoverBytes)
                    upOut.flush()
                }
                clientSocket.soTimeout = 0
                upstreamSocket.soTimeout = 0
                runCatching { clientSocket.keepAlive = true }
                runCatching { upstreamSocket.keepAlive = true }
                clientChannel.configureBlocking(false)
                upstreamChannel.configureBlocking(false)
                handedOff = relay.registerTunnel(clientChannel, upstreamChannel)
                return
            }

            val drainingDirect = fixedMode == null && !isBypassEffectivelyActive()
            val resolvedIps = try {
                if (drainingDirect) {
                    Dns.SYSTEM.lookup(targetHost)
                } else {
                    dohDns.lookupOrderedForConnect(targetHost, forceDoh = true)
                }
            } catch (_: Exception) {
                emptyList()
            }
            if (resolvedIps.isEmpty()) {
                writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }

            upstreamChannel = connectFirstReachableChannel(resolvedIps, targetPort)
            if (upstreamChannel == null) {
                writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }
            val upstreamSocket = upstreamChannel.socket()
            upstreamSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS

            clientOut.write(CONNECT_OK_RESPONSE)
            clientOut.flush()

            val activeMode = fixedMode ?: settingsStore.current.effectiveBypassModeFor(activeOnlineCellular)
            val shouldDesync = !drainingDirect &&
                activeMode != IspBypassMode.DOH_ONLY &&
                IspBypassPolicy.shouldApplyDpiDesync(targetHost, UrlUtils.baseHost())

            if (shouldDesync) {
                val ok = forwardFirstPacketWithDesync(
                    clientIn = clientIn,
                    prefetched = headerRead.leftoverBytes,
                    upstreamSocket = upstreamSocket,
                    mode = activeMode
                )
                if (!ok) return
            } else if (headerRead.leftoverBytes.isNotEmpty()) {
                val upOut = upstreamSocket.getOutputStream()
                upOut.write(headerRead.leftoverBytes)
                upOut.flush()
            }

            clientSocket.soTimeout = 0
            upstreamSocket.soTimeout = 0
            runCatching { clientSocket.keepAlive = true }
            runCatching { upstreamSocket.keepAlive = true }
            clientChannel.configureBlocking(false)
            upstreamChannel.configureBlocking(false)

            handedOff = relay.registerTunnel(clientChannel, upstreamChannel)
        } catch (_: IOException) {
        } catch (_: Throwable) {
        } finally {
            if (!handedOff) {
                runCatching { upstreamChannel?.close() }
                runCatching { clientChannel.close() }
            }
        }
    }

    private fun connectCustomProxyChannel(
        proxy: CustomUpstreamProxyConfig,
        targetHost: String,
        targetPort: Int
    ): Pair<SocketChannel, ByteArray>? {
        val addresses = try {
            val literal = MetaDohDns.parseIpLiteral(proxy.normalizedHost)
            if (literal != null) listOf(literal) else Dns.SYSTEM.lookup(proxy.normalizedHost)
        } catch (_: Exception) {
            return null
        }
        for (addr in addresses) {
            val ch = try {
                SocketChannel.open()
            } catch (_: IOException) {
                continue
            }
            try {
                ch.configureBlocking(true)
                val sock = ch.socket()
                runCatching { sock.tcpNoDelay = true }
                runCatching { sock.keepAlive = true }
                runCatching { sock.sendBufferSize = SOCKET_BUFFER_BYTES }
                runCatching { sock.receiveBufferSize = SOCKET_BUFFER_BYTES }
                sock.connect(InetSocketAddress(addr, proxy.port), UPSTREAM_CONNECT_TIMEOUT_MS)
                sock.soTimeout = HANDSHAKE_READ_TIMEOUT_MS
                val leftover = when (proxy.type) {
                    CustomProxyType.HTTP -> performUpstreamHttpConnect(
                        input = sock.getInputStream(),
                        output = sock.getOutputStream(),
                        proxy = proxy,
                        targetHost = targetHost,
                        targetPort = targetPort
                    )
                    CustomProxyType.SOCKS5 -> {
                        performUpstreamSocks5Connect(
                            input = sock.getInputStream(),
                            output = sock.getOutputStream(),
                            proxy = proxy,
                            targetHost = targetHost,
                            targetPort = targetPort
                        )
                        EMPTY_BYTES
                    }
                    CustomProxyType.NONE -> throw IOException("Custom proxy disabled")
                }
                return ch to leftover
            } catch (ioe: IOException) {
                MetaLog.w("Upstream custom proxy (${proxy.redactedSummary()}) handshake failed: ${ioe.message}")
                runCatching { ch.close() }
            }
        }
        return null
    }

    private fun connectFirstReachableChannel(addresses: List<InetAddress>, port: Int): SocketChannel? {
        val nowMs = System.nanoTime() / 1_000_000L
        val healthy = ArrayList<InetAddress>(addresses.size)
        val cooled = ArrayList<InetAddress>(addresses.size)
        for (addr in addresses) {
            val hostStr = addr.hostAddress ?: continue
            if (IspBypassPolicy.isLoopbackOrForbiddenTarget(hostStr)) continue
            val until = failedIpCooldownUntilMs[hostStr] ?: 0L
            if (until > nowMs) cooled.add(addr) else healthy.add(addr)
        }
        val ordered = healthy + cooled
        for (addr in ordered) {
            val hostStr = addr.hostAddress.orEmpty()
            val ch = try {
                SocketChannel.open()
            } catch (_: IOException) {
                continue
            }
            try {
                ch.configureBlocking(true)
                val sock = ch.socket()
                runCatching { sock.tcpNoDelay = true }
                runCatching { sock.keepAlive = true }
                runCatching { sock.sendBufferSize = SOCKET_BUFFER_BYTES }
                runCatching { sock.receiveBufferSize = SOCKET_BUFFER_BYTES }
                sock.connect(InetSocketAddress(addr, port), UPSTREAM_CONNECT_TIMEOUT_MS)
                failedIpCooldownUntilMs.remove(hostStr)
                return ch
            } catch (_: IOException) {
                failedIpCooldownUntilMs[hostStr] = (System.nanoTime() / 1_000_000L) + IP_COOLDOWN_MS
                runCatching { ch.close() }
            }
        }
        return null
    }

    private fun forwardFirstPacketWithDesync(
        clientIn: InputStream,
        prefetched: ByteArray,
        upstreamSocket: Socket,
        mode: IspBypassMode
    ): Boolean {
        val buf = ByteArray(IspBypassPolicy.MAX_CLIENT_HELLO_BUFFER_BYTES)
        var totalRead = 0
        if (prefetched.isNotEmpty()) {
            val copyLen = prefetched.size.coerceAtMost(buf.size)
            System.arraycopy(prefetched, 0, buf, 0, copyLen)
            totalRead = copyLen
        } else {
            val firstRead = try {
                clientIn.read(buf, 0, buf.size)
            } catch (_: IOException) {
                return false
            }
            if (firstRead <= 0) return false
            totalRead = firstRead
        }

        if (totalRead < 5 && (buf[0].toInt() and 0xFF) == 0x16) {
            while (totalRead < 5) {
                val n = try {
                    clientIn.read(buf, totalRead, 5 - totalRead)
                } catch (_: IOException) {
                    return false
                }
                if (n <= 0) return false
                totalRead += n
            }
        }

        if (TlsClientHelloDesync.isTlsHandshakeHeader(buf, totalRead)) {
            val recLen = TlsClientHelloDesync.readTlsRecordLength(buf)
            val fullRecordSize = 5 + recLen
            if (recLen > 0 && fullRecordSize <= buf.size) {
                while (totalRead < fullRecordSize) {
                    val n = try {
                        clientIn.read(buf, totalRead, fullRecordSize - totalRead)
                    } catch (_: IOException) {
                        return false
                    }
                    if (n <= 0) return false
                    totalRead += n
                }
            }
        }

        val upstreamOut = upstreamSocket.getOutputStream()
        val splitPos = TlsClientHelloDesync.computeSniSplitOffset(buf, totalRead)
        if (splitPos <= 5 || splitPos >= totalRead) {
            upstreamOut.write(buf, 0, totalRead)
            upstreamOut.flush()
            return true
        }

        when (mode) {
            IspBypassMode.TLS_RECORD_SPLIT -> {
                val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(buf, totalRead, splitPos)
                if (splitRecords != null) {
                    upstreamOut.write(splitRecords.first)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(splitRecords.second)
                    upstreamOut.flush()
                } else {
                    upstreamOut.write(buf, 0, splitPos)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(buf, splitPos, totalRead - splitPos)
                    upstreamOut.flush()
                }
            }
            IspBypassMode.TCP_SNI_SPLIT -> {
                upstreamOut.write(buf, 0, splitPos)
                upstreamOut.flush()
                sleepSegmentGap()
                upstreamOut.write(buf, splitPos, totalRead - splitPos)
                upstreamOut.flush()
            }
            IspBypassMode.OOB_DESYNC -> {
                upstreamOut.write(buf, 0, splitPos)
                upstreamOut.flush()
                runCatching {
                    upstreamSocket.sendUrgentData(IspBypassPolicy.OOB_DUMMY_BYTE)
                }
                upstreamOut.flush()
                sleepSegmentGap()
                upstreamOut.write(buf, splitPos, totalRead - splitPos)
                upstreamOut.flush()
            }
            IspBypassMode.DOH_ONLY,
            IspBypassMode.AUTO -> {
                upstreamOut.write(buf, 0, totalRead)
                upstreamOut.flush()
            }
        }
        return true
    }

    private fun sleepSegmentGap() {
        try {
            Thread.sleep(SEGMENT_FLUSH_GAP_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun launchTestCustomProxy(
        config: CustomUpstreamProxyConfig,
        userAgent: String,
        onComplete: (Boolean, String) -> Unit
    ) {
        val validationErr = config.validationError(activePort)
        if (config.type == CustomProxyType.NONE) {
            mainHandler.post { onComplete(false, "Select HTTP or SOCKS5 first.") }
            return
        }
        if (validationErr != null) {
            mainHandler.post { onComplete(false, validationErr) }
            return
        }
        if (!isTestingCustomProxyAtomic.compareAndSet(false, true)) return
        _runtimeStatus.update { it.copy(isTestingCustomProxy = true) }
        managerScope.launch {
            val probeRelay = NioTunnelRelay()
            var probeServer: ServerSocketChannel? = null
            var probeAcceptThread: Thread? = null
            val pool = ConnectionPool(2, 15, TimeUnit.SECONDS)
            try {
                probeRelay.ensureStarted()
                val ssc = ServerSocketChannel.open()
                ssc.configureBlocking(true)
                ssc.socket().reuseAddress = true
                ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16)
                probeServer = ssc
                val probePort = ssc.socket().localPort
                probeAcceptThread = Thread(
                    { runAcceptLoop(ssc, fixedMode = null, customRelay = probeRelay, fixedCustomProxy = config) },
                    "meta-proxy-probe-acc"
                ).apply {
                    isDaemon = true
                    start()
                }
                val client = OkHttpClient.Builder()
                    .connectionPool(pool)
                    .cookieJar(CookieJar.NO_COOKIES)
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", probePort)))
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .writeTimeout(6, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .build()
                val startNs = System.nanoTime()
                val code = executeApiProbe(client, "${UrlUtils.apiBaseUrl()}config", userAgent)
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val ok = code in 200..299 || code == 403 || code == 503
                val msg = if (ok) {
                    "Proxy OK (${config.redactedSummary()}) · ${latencyMs} ms"
                } else {
                    "Proxy reachable but API returned HTTP $code (${config.redactedSummary()})"
                }
                mainHandler.post { onComplete(ok, msg) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val reason = e.javaClass.simpleName
                val msg = "Proxy test failed (${config.redactedSummary()}): $reason"
                mainHandler.post { onComplete(false, msg) }
            } finally {
                withContext(NonCancellable) {
                    runCatching { pool.evictAll() }
                    runCatching { probeServer?.close() }
                    probeAcceptThread?.interrupt()
                    probeRelay.shutdown()
                    _runtimeStatus.update { it.copy(isTestingCustomProxy = false) }
                    isTestingCustomProxyAtomic.set(false)
                }
            }
        }
    }

    fun launchTestAndAutoSelect(
        userAgent: String,
        targetCellular: Boolean = activeOnlineCellular,
        onComplete: ((IspBypassProbeResult) -> Unit)? = null
    ) {
        if (isVpnActiveSupplier()) {
            val paused = IspBypassProbeResult(
                succeeded = false,
                selectedMode = null,
                latencyMs = 0L,
                summary = "External VPN active — disconnect VPN to benchmark ISP bypass.",
                steps = emptyList()
            )
            if (onComplete != null) {
                mainHandler.post { onComplete(paused) }
            }
            return
        }
        if (!isTestingAtomic.compareAndSet(false, true)) return
        val deferred = managerScope.async {
            val res = runIsolatedProbeBenchmark(
                userAgent = userAgent,
                targetCellular = targetCellular,
                preserveAutoConfiguredMode = false
            )
            if (onComplete != null) {
                mainHandler.post { onComplete(res) }
            }
            res
        }
        activeTestDeferred.set(deferred)
    }

    suspend fun testAndAutoSelect(
        userAgent: String,
        targetCellular: Boolean = activeOnlineCellular,
        preserveAutoConfiguredMode: Boolean = false
    ): IspBypassProbeResult {
        if (isVpnActiveSupplier()) {
            return IspBypassProbeResult(
                succeeded = false,
                selectedMode = null,
                latencyMs = 0L,
                summary = "External VPN active — disconnect VPN to benchmark ISP bypass.",
                steps = emptyList()
            )
        }
        val existing = activeTestDeferred.get()
        if (existing != null && existing.isActive) {
            return existing.await()
        }
        if (!isTestingAtomic.compareAndSet(false, true)) {
            activeTestDeferred.get()?.let { return it.await() }
        }
        val deferred = managerScope.async {
            runIsolatedProbeBenchmark(
                userAgent = userAgent,
                targetCellular = targetCellular,
                preserveAutoConfiguredMode = preserveAutoConfiguredMode
            )
        }
        activeTestDeferred.set(deferred)
        return deferred.await()
    }

    private suspend fun runIsolatedProbeBenchmark(
        userAgent: String,
        targetCellular: Boolean,
        preserveAutoConfiguredMode: Boolean
    ): IspBypassProbeResult = withContext(Dispatchers.IO) {
        _runtimeStatus.update {
            it.copy(
                isTesting = true,
                probeStageLabel = "Testing DoH..."
            )
        }
        val steps = ArrayList<IspBypassProbeStep>(IspBypassPolicy.AUTO_DETECT_ORDER.size)
        val probeModeRef = AtomicReference(IspBypassMode.TLS_RECORD_SPLIT)
        val probeRelay = NioTunnelRelay()
        var probeServer: ServerSocketChannel? = null
        var probeAcceptThread: Thread? = null
        var probePort = 0

        val probeDispatcher = Dispatcher(
            Executors.newFixedThreadPool(6) { r ->
                Thread(r, "meta-dpi-probe").apply { isDaemon = true }
            }
        ).apply {
            maxRequests = 12
            maxRequestsPerHost = 12
        }

        val probeDns = MetaDohDns(
            isEnabledProvider = { true },
            dohProviderSupplier = { settingsStore.current.dohProvider },
            isOnlineSupplier = isOnlineSupplier
        )

        var bestFullPass: IspBypassProbeStep? = null
        var bestApiOnlyPass: IspBypassProbeStep? = null

        try {
            probeRelay.ensureStarted()
            val ssc = ServerSocketChannel.open()
            ssc.configureBlocking(true)
            ssc.socket().reuseAddress = true
            ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 32)
            probeServer = ssc
            probePort = ssc.socket().localPort
            probeAcceptThread = Thread({ runAcceptLoop(ssc, probeModeRef, probeRelay) }, "meta-dpi-probe-acc").apply {
                isDaemon = true
                start()
            }

            val apiUrl = "${UrlUtils.apiBaseUrl()}config"
            val thumbUrl = "https://${UrlUtils.thumbHost()}/"
            val imageUrl = "https://${UrlUtils.imageHost()}/"

            for (candidateMode in IspBypassPolicy.AUTO_DETECT_ORDER) {
                probeModeRef.set(candidateMode)
                val step = runThreeStageProbe(
                    mode = candidateMode,
                    apiUrl = apiUrl,
                    thumbUrl = thumbUrl,
                    imageUrl = imageUrl,
                    proxyPort = probePort,
                    userAgent = userAgent,
                    probeDns = probeDns,
                    probeDispatcher = probeDispatcher
                )
                steps.add(step)
                if (step.succeeded) {
                    if (step.cdnPassed) {
                        val prev = bestFullPass
                        if (prev == null || step.warmBurstMs < prev.warmBurstMs) {
                            bestFullPass = step
                        }
                        if (step.warmBurstMs in 1L..FAST_PASS_BURST_THRESHOLD_MS) {
                            break
                        }
                    } else {
                        val prev = bestApiOnlyPass
                        if (prev == null || step.latencyMs < prev.latencyMs) {
                            bestApiOnlyPass = step
                        }
                    }
                }
            }

            val winner = bestFullPass ?: bestApiOnlyPass
            val profileLabel = if (targetCellular) "Cellular" else "Wi-Fi"

            if (winner != null) {
                settingsStore.setIspBypassEnabled(true)
                if (!preserveAutoConfiguredMode) {
                    settingsStore.setIspBypassModeForProfile(targetCellular, winner.mode)
                }
                settingsStore.setIspBypassAutoResolvedModeForProfile(targetCellular, winner.mode)
                applyCurrentSettings()
                val summary = if (winner.cdnPassed) {
                    "$profileLabel: ${winner.mode.displayLabel} · API+CDN OK (${winner.warmBurstMs} ms warm)"
                } else {
                    "$profileLabel: ${winner.mode.displayLabel} · API OK (${winner.latencyMs} ms)"
                }
                _runtimeStatus.update { it.copy(lastProbeSummary = summary, probeStageLabel = null) }
                IspBypassProbeResult(
                    succeeded = true,
                    selectedMode = winner.mode,
                    latencyMs = if (winner.warmBurstMs > 0L) winner.warmBurstMs else winner.latencyMs,
                    summary = summary,
                    steps = steps
                )
            } else {
                val summary = "No bypass strategy reached ${UrlUtils.baseHost()} ($profileLabel). Try another DoH provider."
                _runtimeStatus.update { it.copy(lastProbeSummary = summary, probeStageLabel = null) }
                IspBypassProbeResult(
                    succeeded = false,
                    selectedMode = null,
                    latencyMs = 0L,
                    summary = summary,
                    steps = steps
                )
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { probeServer?.close() }
                probeAcceptThread?.interrupt()
                probeRelay.shutdown()
                runCatching { probeDns.evictBootstrapConnections() }
                runCatching { probeDispatcher.executorService.shutdown() }
                _runtimeStatus.update { it.copy(isTesting = false, probeStageLabel = null) }
                activeTestDeferred.set(null)
                isTestingAtomic.set(false)
            }
        }
    }

    private fun runThreeStageProbe(
        mode: IspBypassMode,
        apiUrl: String,
        thumbUrl: String,
        imageUrl: String,
        proxyPort: Int,
        userAgent: String,
        probeDns: MetaDohDns,
        probeDispatcher: Dispatcher
    ): IspBypassProbeStep {
        if (mode != IspBypassMode.DOH_ONLY && proxyPort <= 0) {
            return IspBypassProbeStep(
                mode = mode,
                succeeded = false,
                statusCode = 0,
                latencyMs = 0L,
                detail = "Probe proxy bind failed"
            )
        }
        val pool = ConnectionPool(6, 30, TimeUnit.SECONDS)
        val builder = OkHttpClient.Builder()
            .dispatcher(probeDispatcher)
            .connectionPool(pool)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .dns(probeDns)
        if (mode != IspBypassMode.DOH_ONLY) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))
        } else {
            builder.proxy(Proxy.NO_PROXY)
        }
        val client = builder.build()
        val startNs = System.nanoTime()

        return try {
            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: DoH -> API...") }
            val apiCode = executeApiProbe(client, apiUrl, userAgent)
            val apiElapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val apiOk = apiCode in 200..299 || apiCode == 403 || apiCode == 503
            if (!apiOk) {
                return IspBypassProbeStep(
                    mode = mode,
                    succeeded = false,
                    statusCode = apiCode,
                    latencyMs = apiElapsedMs,
                    detail = "API HTTP $apiCode"
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: CDN...") }
            val cdnFut1 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, thumbUrl, userAgent)
            })
            val cdnFut2 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, imageUrl, userAgent)
            })
            val thumbOk = runCatching { cdnFut1.get(5, TimeUnit.SECONDS) }.getOrDefault(false)
            val imageOk = runCatching { cdnFut2.get(5, TimeUnit.SECONDS) }.getOrDefault(false)
            val cdnPassed = thumbOk && imageOk

            if (!cdnPassed) {
                return IspBypassProbeStep(
                    mode = mode,
                    succeeded = true,
                    statusCode = apiCode,
                    latencyMs = apiElapsedMs,
                    detail = "API OK (${apiElapsedMs} ms), CDN incomplete",
                    cdnPassed = false,
                    warmBurstMs = apiElapsedMs + 2000L
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: Warm burst...") }
            val burstStartNs = System.nanoTime()
            val b1 = probeDispatcher.executorService.submit(Callable {
                val c = executeApiProbe(client, apiUrl, userAgent)
                c in 200..299 || c == 403 || c == 503
            })
            val b2 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, thumbUrl, userAgent)
            })
            val b3 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, imageUrl, userAgent)
            })
            val burstOk = runCatching { b1.get(5, TimeUnit.SECONDS) }.getOrDefault(false) &&
                runCatching { b2.get(5, TimeUnit.SECONDS) }.getOrDefault(false) &&
                runCatching { b3.get(5, TimeUnit.SECONDS) }.getOrDefault(false)
            val warmBurstMs = ((System.nanoTime() - burstStartNs) / 1_000_000L).coerceAtLeast(1L)

            IspBypassProbeStep(
                mode = mode,
                succeeded = true,
                statusCode = apiCode,
                latencyMs = apiElapsedMs,
                detail = if (burstOk) "API+CDN OK (${warmBurstMs} ms warm)" else "API+CDN cold OK",
                cdnPassed = burstOk,
                warmBurstMs = if (burstOk) warmBurstMs else apiElapsedMs + 1500L
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            IspBypassProbeStep(
                mode = mode,
                succeeded = false,
                statusCode = 0,
                latencyMs = elapsedMs,
                detail = e.javaClass.simpleName
            )
        } finally {
            runCatching { pool.evictAll() }
        }
    }

    private fun executeApiProbe(client: OkHttpClient, url: String, userAgent: String): Int {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .get()
            .build()
        return client.newCall(req).execute().use { resp ->
            val src = resp.body.byteStream()
            val scratch = ByteArray(4096)
            var remaining = 65_536
            while (remaining > 0) {
                val n = src.read(scratch, 0, minOf(scratch.size, remaining))
                if (n <= 0) break
                remaining -= n
            }
            resp.code
        }
    }

    private fun executeCdnHeadProbe(client: OkHttpClient, url: String, userAgent: String): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .head()
            .build()
        return try {
            client.newCall(req).execute().use { resp ->
                resp.code in 100..599
            }
        } catch (_: Exception) {
            false
        }
    }

    private data class ConnectHeaderRead(
        val headerText: String,
        val leftoverBytes: ByteArray
    )

    private fun readHttpConnectHeaders(input: InputStream): ConnectHeaderRead? {
        val out = ByteArrayOutputStream(512)
        val chunk = ByteArray(2048)
        while (out.size() < MAX_CONNECT_HEADER_BYTES) {
            val toRead = minOf(chunk.size, MAX_CONNECT_HEADER_BYTES - out.size())
            val n = try {
                input.read(chunk, 0, toRead)
            } catch (_: IOException) {
                return null
            }
            if (n <= 0) return null
            out.write(chunk, 0, n)
            val bytes = out.toByteArray()
            val headerEnd = findHeaderTerminatorEnd(bytes)
            if (headerEnd > 0) {
                val headerText = String(bytes, 0, headerEnd, Charsets.ISO_8859_1)
                val leftover = if (headerEnd < bytes.size) {
                    bytes.copyOfRange(headerEnd, bytes.size)
                } else {
                    EMPTY_BYTES
                }
                return ConnectHeaderRead(headerText, leftover)
            }
        }
        return null
    }

    private fun findHeaderTerminatorEnd(bytes: ByteArray): Int {
        for (i in 0..bytes.size - 4) {
            if (bytes[i] == '\r'.code.toByte() &&
                bytes[i + 1] == '\n'.code.toByte() &&
                bytes[i + 2] == '\r'.code.toByte() &&
                bytes[i + 3] == '\n'.code.toByte()
            ) {
                return i + 4
            }
        }
        return -1
    }

    private fun writeStatusAndClose(out: OutputStream, response: String) {
        runCatching {
            out.write(response.toByteArray(Charsets.ISO_8859_1))
            out.flush()
        }
    }

    private class NioTunnelRelay {
        private class TunnelPair(
            val clientCh: SocketChannel,
            val upstreamCh: SocketChannel
        ) {
            var clientKey: SelectionKey? = null
            var upstreamKey: SelectionKey? = null
            var pendingToUpstream: ByteBuffer? = null
            var pendingToClient: ByteBuffer? = null
            var clientEof: Boolean = false
            var upstreamEof: Boolean = false
            var halfClosedAtMs: Long = 0L
            var closed: Boolean = false
        }

        private class SideAttachment(
            val pair: TunnelPair,
            val isClient: Boolean
        )

        private val lock = Any()
        private val running = AtomicBoolean(false)
        private val pendingRegistrations = ConcurrentLinkedQueue<TunnelPair>()
        private val closeAllFlag = AtomicBoolean(false)

        @Volatile
        private var selector: Selector? = null

        @Volatile
        private var relayThread: Thread? = null

        fun ensureStarted() {
            if (running.get() && selector != null) return
            synchronized(lock) {
                if (running.get() && selector != null) return
                val sel = Selector.open()
                selector = sel
                running.set(true)
                val t = Thread({ runSelectorLoop(sel) }, "meta-dpi-relay").apply {
                    isDaemon = true
                }
                relayThread = t
                t.start()
            }
        }

        fun registerTunnel(clientCh: SocketChannel, upstreamCh: SocketChannel): Boolean {
            ensureStarted()
            val sel = selector ?: return false
            if (!running.get()) return false
            pendingRegistrations.add(TunnelPair(clientCh, upstreamCh))
            sel.wakeup()
            return true
        }

        fun closeAllTunnels() {
            closeAllFlag.set(true)
            selector?.wakeup()
        }

        fun shutdown() {
            running.set(false)
            closeAllFlag.set(true)
            val sel = synchronized(lock) {
                val s = selector
                selector = null
                relayThread?.interrupt()
                relayThread = null
                s
            }
            sel?.wakeup()
            runCatching { sel?.close() }
            while (true) {
                val p = pendingRegistrations.poll() ?: break
                closePair(p)
            }
        }

        private fun runSelectorLoop(sel: Selector) {
            val sharedBuf = ByteBuffer.allocate(RELAY_BUFFER_BYTES)
            val activePairs = LinkedHashSet<TunnelPair>(32)
            var lastSweepMs = System.nanoTime() / 1_000_000L

            try {
                while (running.get() && sel.isOpen) {
                    if (closeAllFlag.compareAndSet(true, false)) {
                        for (p in activePairs.toList()) {
                            closePair(p)
                        }
                        activePairs.clear()
                        while (true) {
                            val p = pendingRegistrations.poll() ?: break
                            closePair(p)
                        }
                    }

                    while (true) {
                        val next = pendingRegistrations.poll() ?: break
                        try {
                            next.clientKey = next.clientCh.register(sel, SelectionKey.OP_READ, SideAttachment(next, true))
                            next.upstreamKey = next.upstreamCh.register(sel, SelectionKey.OP_READ, SideAttachment(next, false))
                            activePairs.add(next)
                        } catch (_: Throwable) {
                            closePair(next)
                        }
                    }

                    val selectedCount = try {
                        sel.select(SELECTOR_SWEEP_INTERVAL_MS)
                    } catch (_: IOException) {
                        if (!sel.isOpen) break
                        continue
                    } catch (_: Throwable) {
                        break
                    }

                    if (selectedCount > 0) {
                        val iter = sel.selectedKeys().iterator()
                        while (iter.hasNext()) {
                            val key = iter.next()
                            iter.remove()
                            val att = key.attachment() as? SideAttachment ?: continue
                            val pair = att.pair
                            if (pair.closed || !key.isValid) {
                                activePairs.remove(pair)
                                continue
                            }
                            try {
                                if (key.isWritable) {
                                    handleWritable(pair, att.isClient)
                                }
                                if (!pair.closed && key.isValid && key.isReadable) {
                                    handleReadable(pair, att.isClient, sharedBuf)
                                }
                            } catch (_: CancelledKeyException) {
                                closePair(pair)
                            } catch (_: IOException) {
                                closePair(pair)
                            } catch (_: Throwable) {
                                closePair(pair)
                            }
                            if (pair.closed) {
                                activePairs.remove(pair)
                            }
                        }
                    }

                    val nowMs = System.nanoTime() / 1_000_000L
                    if (nowMs - lastSweepMs >= SELECTOR_SWEEP_INTERVAL_MS) {
                        lastSweepMs = nowMs
                        val pairIter = activePairs.iterator()
                        while (pairIter.hasNext()) {
                            val p = pairIter.next()
                            if (p.closed || !p.clientCh.isOpen || !p.upstreamCh.isOpen) {
                                closePair(p)
                                pairIter.remove()
                            } else if (p.halfClosedAtMs > 0L && nowMs - p.halfClosedAtMs >= HALF_CLOSE_DRAIN_TIMEOUT_MS) {
                                closePair(p)
                                pairIter.remove()
                            }
                        }
                    }
                }
            } finally {
                for (p in activePairs) {
                    closePair(p)
                }
                activePairs.clear()
                while (true) {
                    val p = pendingRegistrations.poll() ?: break
                    closePair(p)
                }
                runCatching { sel.close() }
            }
        }

        private fun handleReadable(pair: TunnelPair, fromClient: Boolean, sharedBuf: ByteBuffer) {
            val srcCh = if (fromClient) pair.clientCh else pair.upstreamCh
            val dstCh = if (fromClient) pair.upstreamCh else pair.clientCh
            val srcKey = if (fromClient) pair.clientKey else pair.upstreamKey
            val dstKey = if (fromClient) pair.upstreamKey else pair.clientKey
            val nowMs = System.nanoTime() / 1_000_000L

            sharedBuf.clear()
            val n = srcCh.read(sharedBuf)
            if (n < 0) {
                if (fromClient) pair.clientEof = true else pair.upstreamEof = true
                if (srcKey != null && srcKey.isValid) {
                    srcKey.interestOps(srcKey.interestOps() and SelectionKey.OP_READ.inv())
                }
                val pending = if (fromClient) pair.pendingToUpstream else pair.pendingToClient
                if (pending == null) {
                    runCatching { dstCh.socket().shutdownOutput() }
                }
                if (pair.clientEof && pair.upstreamEof &&
                    pair.pendingToUpstream == null && pair.pendingToClient == null
                ) {
                    closePair(pair)
                } else if (pair.halfClosedAtMs == 0L) {
                    pair.halfClosedAtMs = nowMs
                }
                return
            }
            if (n == 0) return

            sharedBuf.flip()
            dstCh.write(sharedBuf)
            if (sharedBuf.hasRemaining()) {
                val overflow = ByteBuffer.allocate(sharedBuf.remaining())
                overflow.put(sharedBuf)
                overflow.flip()
                if (fromClient) {
                    pair.pendingToUpstream = overflow
                } else {
                    pair.pendingToClient = overflow
                }
                if (srcKey != null && srcKey.isValid) {
                    srcKey.interestOps(srcKey.interestOps() and SelectionKey.OP_READ.inv())
                }
                if (dstKey != null && dstKey.isValid) {
                    dstKey.interestOps(dstKey.interestOps() or SelectionKey.OP_WRITE)
                }
            }
        }

        private fun handleWritable(pair: TunnelPair, dstIsClient: Boolean) {
            val dstCh = if (dstIsClient) pair.clientCh else pair.upstreamCh
            val dstKey = if (dstIsClient) pair.clientKey else pair.upstreamKey
            val srcKey = if (dstIsClient) pair.upstreamKey else pair.clientKey
            val pending = if (dstIsClient) pair.pendingToClient else pair.pendingToUpstream

            if (pending != null) {
                dstCh.write(pending)
                if (pending.hasRemaining()) return
                if (dstIsClient) {
                    pair.pendingToClient = null
                } else {
                    pair.pendingToUpstream = null
                }
            }

            if (dstKey != null && dstKey.isValid) {
                dstKey.interestOps(dstKey.interestOps() and SelectionKey.OP_WRITE.inv())
            }
            val srcEof = if (dstIsClient) pair.upstreamEof else pair.clientEof
            if (srcEof) {
                runCatching { dstCh.socket().shutdownOutput() }
                if (pair.clientEof && pair.upstreamEof &&
                    pair.pendingToUpstream == null && pair.pendingToClient == null
                ) {
                    closePair(pair)
                }
            } else if (srcKey != null && srcKey.isValid) {
                srcKey.interestOps(srcKey.interestOps() or SelectionKey.OP_READ)
            }
        }

        private fun closePair(pair: TunnelPair) {
            if (pair.closed) return
            pair.closed = true
            pair.pendingToClient = null
            pair.pendingToUpstream = null
            runCatching { pair.clientKey?.cancel() }
            runCatching { pair.upstreamKey?.cancel() }
            runCatching { pair.clientCh.close() }
            runCatching { pair.upstreamCh.close() }
        }
    }

    companion object {
        private const val MAX_CONNECT_HEADER_BYTES: Int = 8192
        private const val HANDSHAKE_READ_TIMEOUT_MS: Int = 10_000
        private const val UPSTREAM_CONNECT_TIMEOUT_MS: Int = 5_000
        private const val RELAY_BUFFER_BYTES: Int = 65_536
        private const val SOCKET_BUFFER_BYTES: Int = 131_072
        private const val HALF_CLOSE_DRAIN_TIMEOUT_MS: Long = 5_000L
        private const val SELECTOR_SWEEP_INTERVAL_MS: Long = 1_000L
        private const val IP_COOLDOWN_MS: Long = 120_000L
        private const val FAST_PASS_BURST_THRESHOLD_MS: Long = 800L
        private const val SEGMENT_FLUSH_GAP_MS: Long = 2L
        private const val WEBVIEW_CLEAR_FALLBACK_TIMEOUT_MS: Long = 400L
        private const val FAILURE_BURST_COALESCE_MS: Long = 250L
        private const val SELF_HEAL_FAILURE_THRESHOLD: Int = 3
        private const val SELF_HEAL_COOLDOWN_MS: Long = 60_000L
        private val EMPTY_BYTES: ByteArray = ByteArray(0)
        private val CONNECT_OK_RESPONSE: ByteArray =
            "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)

        fun parseConnectTarget(rawHeader: String): Pair<String, Int>? {
            val firstLine = rawHeader.lineSequence().firstOrNull()?.trim().orEmpty()
            if (!firstLine.startsWith("CONNECT ", ignoreCase = true)) return null
            val parts = firstLine.split(' ').filter { it.isNotEmpty() }
            if (parts.size != 3) return null
            if (!parts[2].startsWith("HTTP/1.", ignoreCase = true)) return null
            val authority = parts[1].trim()
            if (authority.isEmpty()) return null
            if (authority.startsWith("[")) {
                val closeIdx = authority.indexOf(']')
                if (closeIdx <= 1) return null
                val host = authority.substring(1, closeIdx)
                if (!isValidHostChars(host, allowColon = true)) return null
                val portPart = authority.substring(closeIdx + 1)
                val port = when {
                    portPart.isEmpty() -> 443
                    portPart.startsWith(":") -> portPart.substring(1).toIntOrNull()
                    else -> null
                }
                return if (port != null && port in 1..65535) host to port else null
            }
            val firstColon = authority.indexOf(':')
            val lastColon = authority.lastIndexOf(':')
            if (firstColon != lastColon) return null
            if (firstColon == 0) return null
            val host: String
            val port: Int
            if (firstColon < 0) {
                host = authority
                port = 443
            } else {
                host = authority.substring(0, firstColon)
                port = authority.substring(firstColon + 1).toIntOrNull() ?: return null
            }
            if (host.isEmpty() || port !in 1..65535 || !isValidHostChars(host, allowColon = false)) {
                return null
            }
            return host to port
        }

        private fun isValidHostChars(host: String, allowColon: Boolean): Boolean {
            for (ch in host) {
                if (ch.isWhitespace() || ch == '/' || ch == '@' || ch == '?' || ch == '#' || ch == '\\') {
                    return false
                }
                if (!allowColon && ch == ':') return false
            }
            return true
        }

        fun performUpstreamHttpConnect(
            input: InputStream,
            output: OutputStream,
            proxy: CustomUpstreamProxyConfig,
            targetHost: String,
            targetPort: Int
        ): ByteArray {
            val authority = if (targetHost.contains(':')) "[$targetHost]:$targetPort" else "$targetHost:$targetPort"
            val req = StringBuilder(192)
                .append("CONNECT ").append(authority).append(" HTTP/1.1\r\n")
                .append("Host: ").append(authority).append("\r\n")
                .append("Proxy-Connection: Keep-Alive\r\n")
            if (proxy.hasCredentials) {
                val rawCreds = "${proxy.username}:${proxy.password}".toByteArray(Charsets.UTF_8)
                val encoded = Base64.getEncoder().encodeToString(rawCreds)
                req.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
            }
            req.append("\r\n")
            output.write(req.toString().toByteArray(Charsets.ISO_8859_1))
            output.flush()

            val headerBuf = ByteArrayOutputStream(512)
            val chunk = ByteArray(1024)
            var headerEnd = -1
            while (headerBuf.size() < MAX_CONNECT_HEADER_BYTES) {
                val toRead = minOf(chunk.size, MAX_CONNECT_HEADER_BYTES - headerBuf.size())
                val n = input.read(chunk, 0, toRead)
                if (n <= 0) throw EOFException("Upstream HTTP proxy closed during CONNECT")
                headerBuf.write(chunk, 0, n)
                val bytes = headerBuf.toByteArray()
                for (i in 0..bytes.size - 4) {
                    if (bytes[i] == '\r'.code.toByte() &&
                        bytes[i + 1] == '\n'.code.toByte() &&
                        bytes[i + 2] == '\r'.code.toByte() &&
                        bytes[i + 3] == '\n'.code.toByte()
                    ) {
                        headerEnd = i + 4
                        break
                    }
                }
                if (headerEnd > 0) {
                    val headerText = String(bytes, 0, headerEnd, Charsets.ISO_8859_1)
                    val firstLine = headerText.lineSequence().firstOrNull()?.trim().orEmpty()
                    val statusParts = firstLine.split(' ').filter { it.isNotEmpty() }
                    val code = statusParts.getOrNull(1)?.toIntOrNull() ?: 0
                    if (code !in 200..299) {
                        throw IOException("Upstream HTTP proxy rejected CONNECT (HTTP $code)")
                    }
                    return if (headerEnd < bytes.size) {
                        bytes.copyOfRange(headerEnd, bytes.size)
                    } else {
                        EMPTY_BYTES
                    }
                }
            }
            throw IOException("Upstream HTTP proxy CONNECT response exceeded header limit")
        }

        fun performUpstreamSocks5Connect(
            input: InputStream,
            output: OutputStream,
            proxy: CustomUpstreamProxyConfig,
            targetHost: String,
            targetPort: Int
        ) {
            if (proxy.hasCredentials) {
                output.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
            } else {
                output.write(byteArrayOf(0x05, 0x01, 0x00))
            }
            output.flush()

            val methodReply = readExactBytes(input, 2)
            if ((methodReply[0].toInt() and 0xFF) != 0x05) {
                throw IOException("Invalid SOCKS5 greeting version")
            }
            val chosenMethod = methodReply[1].toInt() and 0xFF
            when (chosenMethod) {
                0x00 -> Unit
                0x02 -> {
                    if (!proxy.hasCredentials) {
                        throw IOException("SOCKS5 proxy requires authentication")
                    }
                    val uBytes = proxy.username.toByteArray(Charsets.UTF_8)
                    val pBytes = proxy.password.toByteArray(Charsets.UTF_8)
                    if (uBytes.size > 255 || pBytes.size > 255) {
                        throw IOException("SOCKS5 credentials exceed 255 bytes")
                    }
                    val authPacket = ByteArray(3 + uBytes.size + pBytes.size)
                    authPacket[0] = 0x01
                    authPacket[1] = uBytes.size.toByte()
                    System.arraycopy(uBytes, 0, authPacket, 2, uBytes.size)
                    authPacket[2 + uBytes.size] = pBytes.size.toByte()
                    System.arraycopy(pBytes, 0, authPacket, 3 + uBytes.size, pBytes.size)
                    output.write(authPacket)
                    output.flush()
                    val authReply = readExactBytes(input, 2)
                    if ((authReply[0].toInt() and 0xFF) != 0x01 || (authReply[1].toInt() and 0xFF) != 0x00) {
                        throw IOException("SOCKS5 proxy authentication failed")
                    }
                }
                else -> throw IOException("SOCKS5 proxy rejected authentication method ($chosenMethod)")
            }

            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.isEmpty() || hostBytes.size > 255) {
                throw IOException("Invalid SOCKS5 target host length")
            }
            val req = ByteArray(7 + hostBytes.size)
            req[0] = 0x05
            req[1] = 0x01
            req[2] = 0x00
            req[3] = 0x03
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            output.write(req)
            output.flush()

            val repHead = readExactBytes(input, 4)
            if ((repHead[0].toInt() and 0xFF) != 0x05) {
                throw IOException("Invalid SOCKS5 CONNECT response version")
            }
            val repCode = repHead[1].toInt() and 0xFF
            if (repCode != 0x00) {
                throw IOException("SOCKS5 CONNECT failed (code $repCode)")
            }
            when (val atyp = repHead[3].toInt() and 0xFF) {
                0x01 -> readExactBytes(input, 6)
                0x03 -> {
                    val domainLen = readExactBytes(input, 1)[0].toInt() and 0xFF
                    readExactBytes(input, domainLen + 2)
                }
                0x04 -> readExactBytes(input, 18)
                else -> throw IOException("SOCKS5 CONNECT returned unsupported ATYP ($atyp)")
            }
        }

        private fun readExactBytes(input: InputStream, count: Int): ByteArray {
            val out = ByteArray(count)
            var pos = 0
            while (pos < count) {
                val n = input.read(out, pos, count - pos)
                if (n <= 0) throw EOFException("Unexpected EOF during upstream proxy handshake")
                pos += n
            }
            return out
        }
    }
}
