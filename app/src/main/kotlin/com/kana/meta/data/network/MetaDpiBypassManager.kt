package com.kana.meta.data.network

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.core.util.runSuspendCatching
import com.kana.meta.data.prefs.MetaSettingsSnapshot
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.root.RootManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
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
import java.net.NoRouteToHostException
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException

enum class OnboardingIspVerdict {
    IDLE,
    PROBING,
    DIRECT_OK,
    VPN_DETECTED,
    AUTO_ENABLED_FOR_BLOCK,
    OFFLINE_OR_UNREACHABLE,
    USER_DISABLED
}

@Immutable
data class OnboardingNetworkProbeState(
    val verdict: OnboardingIspVerdict = OnboardingIspVerdict.IDLE,
    val headline: String = "Checking connection...",
    val detail: String = "Testing direct access quietly in the background.",
    val resolvedProviderLabel: String? = null,
    val resolvedStrategyLabel: String? = null
)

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
    val steps: List<IspBypassProbeStep>,
    val resolvedDohProvider: DohProvider? = null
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
    val isTestingCustomProxy: Boolean = false,
    val kernelNfqueueActive: Boolean = false
)

enum class DpiCircuitFailureAction {
    IGNORE,
    MAYBE_AUTO_ENABLE,
    RECORD_FAILURE,
    TRIGGER_SELF_HEAL
}

data class DpiCircuitFailureDecision(
    val action: DpiCircuitFailureAction,
    val nextConsecutiveFailures: Int,
    val nextLastFailureWaveElapsedMs: Long,
    val nextLastSelfHealElapsedMs: Long
)

data class DpiCircuitSuccessDecision(
    val shouldResetFailures: Boolean,
    val nextConsecutiveFailures: Int
)

class MetaDpiBypassManager(
    private val settingsStore: SettingsStore,
    private val isOnlineSupplier: () -> Boolean = { true },
    private val isVpnActiveSupplier: () -> Boolean = { false },
    private val hasGlobalIpv6Supplier: () -> Boolean = { false },
    private val initialIsCellular: Boolean = false,
    private val onRoutingChanged: () -> Unit = {},
    private val onAutoSwitchedStrategy: ((IspBypassMode) -> Unit)? = null,
    private val networkFingerprintSupplier: () -> String = { "default" },
    private val onRuntimeAutoEnabled: ((String) -> Unit)? = null,
    private val rootManager: RootManager? = null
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
    private var kernelNfqueueEngaged: Boolean = false

    @Volatile
    private var activeOnlineCellular: Boolean = initialIsCellular

    @Volatile
    private var lastAppliedWebViewPort: Int = -1

    private val webViewSyncGen = AtomicLong(0L)

    @Volatile
    private var lastAppliedRoutingKey: String? = null

    private val benchmarkLock = Any()
    private var activeTestDeferred: Deferred<IspBypassProbeResult>? = null
    private val isTestingCustomProxyAtomic = AtomicBoolean(false)
    private val failedIpCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val circuitBreakerLock = Any()
    private var consecutiveTransportFailures: Int = 0
    private var lastFailureWaveElapsedMs: Long = 0L
    private var lastSelfHealElapsedMs: Long = 0L
    private val selfHealingInFlight = AtomicBoolean(false)
    private val onboardingStateLock = Any()
    private val onboardingProbeInFlight = AtomicBoolean(false)
    private val onboardingManualOverrideGen = AtomicLong(0L)
    private val runtimeAutoEnableInFlight = AtomicBoolean(false)
    private val runtimeAutoEnableCooldownByFingerprint = ConcurrentHashMap<String, Long>()

    private fun resetConsecutiveTransportFailures() {
        synchronized(circuitBreakerLock) {
            consecutiveTransportFailures = 0
        }
    }

    private fun isProbeBenchmarkRunning(): Boolean {
        return synchronized(benchmarkLock) {
            activeTestDeferred?.isActive == true
        }
    }

    private val _onboardingProbeState = MutableStateFlow(OnboardingNetworkProbeState())
    val onboardingProbeState: StateFlow<OnboardingNetworkProbeState> = _onboardingProbeState.asStateFlow()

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
            if (kernelNfqueueEngaged && !customActive) {
                return listOf(Proxy.NO_PROXY)
            }
            val bypassActive = isBypassEffectivelyActive(snap)
            val effective = snap.effectiveBypassModeFor(activeOnlineCellular)
            if (!MetaDpiBypassCoreEngine.shouldSelectLocalProxyForOkHttp(
                    host = host,
                    customProxyActive = customActive,
                    bypassActive = bypassActive,
                    effectiveMode = effective,
                    configuredMirror = UrlUtils.baseHost()
                )
            ) {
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
        resetConsecutiveTransportFailures()
        failedIpCooldownUntilMs.clear()
        dohDns.resetPreferredIpFamily()
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        applyCurrentSettingsAsync()
        MetaLog.i("External VPN state changed: active=$vpnActive")
    }

    private val nfqueueTransitionMutex = kotlinx.coroutines.sync.Mutex()
    @Volatile
    private var lastAppliedNfqueueConfig: String? = null

    suspend fun applyKernelNfqueueToggle(enabled: Boolean): com.kana.meta.data.root.RootOpResult<Unit> {
        val liveRm = rootManager
            ?: return com.kana.meta.data.root.RootOpResult.Err(-1, "Root manager unavailable")
        nfqueueTransitionMutex.lock()
        return try {
            if (!enabled) {
                liveRm.updatePowerSettings { it.copy(nfqueueDpiEnabled = false) }
                if (kernelNfqueueEngaged || lastAppliedNfqueueConfig != null) {
                    runSuspendCatching { liveRm.stopKernelNfqueue() }
                }
                kernelNfqueueEngaged = false
                lastAppliedNfqueueConfig = null
                applyCurrentSettingsInternal()
                return com.kana.meta.data.root.RootOpResult.Ok(Unit)
            }
            liveRm.updatePowerSettings { it.copy(nfqueueDpiEnabled = true) }
            val liveSnap = settingsStore.current
            val liveVpn = isVpnActiveSupplier()
            val liveCustom = liveSnap.customProxyConfig.isConfiguredAndValid(activePort)
            val shouldStartNow = liveSnap.ispBypassEnabled && !liveVpn && !liveCustom && liveRm.isKernelNfqueueRequested()
            if (!shouldStartNow) {
                applyCurrentSettingsInternal()
                return com.kana.meta.data.root.RootOpResult.Ok(Unit)
            }
            val ipv6 = hasGlobalIpv6Supplier()
            val rs = liveRm.currentSettings
            val nextCfg = "${rs.nfqueueDesyncMode.wireCode}:${rs.nfqueueFakeTtl}:${rs.nfqueueIncludeQuic}:$ipv6"
            val res = runSuspendCatching {
                liveRm.startKernelNfqueue(enableIpv6 = ipv6)
            }.getOrElse { err ->
                MetaLog.w("MetaDpiBypassManager.applyKernelNfqueueToggle start failed: ${err.message}")
                com.kana.meta.data.root.RootOpResult.Err(-5, err.message ?: "Kernel NFQUEUE start failed")
            }
            if (res.isOk && !isVpnActiveSupplier()) {
                kernelNfqueueEngaged = true
                lastAppliedNfqueueConfig = nextCfg
                applyCurrentSettingsInternal()
                com.kana.meta.data.root.RootOpResult.Ok(Unit)
            } else {
                runSuspendCatching { liveRm.stopKernelNfqueue() }
                kernelNfqueueEngaged = false
                lastAppliedNfqueueConfig = null
                liveRm.updatePowerSettings { it.copy(nfqueueDpiEnabled = false) }
                applyCurrentSettingsInternal()
                if (res is com.kana.meta.data.root.RootOpResult.Err) res
                else com.kana.meta.data.root.RootOpResult.Err(-16, "Paused while external VPN is active")
            }
        } finally {
            nfqueueTransitionMutex.unlock()
        }
    }

    fun applyCurrentSettings() {
        val snapPre = settingsStore.current
        val vpnPre = isVpnActiveSupplier()
        val bypassPre = snapPre.ispBypassEnabled && !vpnPre
        val customPre = snapPre.customProxyConfig.isConfiguredAndValid(activePort)
        val rm = rootManager
        val desiredConfigKey = if (bypassPre && !customPre && rm != null && rm.isKernelNfqueueRequested()) {
            val rs = rm.currentSettings
            "${rs.nfqueueDesyncMode.wireCode}:${rs.nfqueueFakeTtl}:${rs.nfqueueIncludeQuic}:${hasGlobalIpv6Supplier()}"
        } else {
            null
        }
        val wantKernelNfqueue = desiredConfigKey != null
        if (wantKernelNfqueue != kernelNfqueueEngaged || desiredConfigKey != lastAppliedNfqueueConfig) {
            if (!wantKernelNfqueue) {
                kernelNfqueueEngaged = false
                lastAppliedNfqueueConfig = null
            }
            managerScope.launch {
                nfqueueTransitionMutex.lock()
                try {
                    runSuspendCatching {
                        val liveRm = rootManager ?: return@runSuspendCatching
                        val liveSnap = settingsStore.current
                        val liveVpn = isVpnActiveSupplier()
                        val liveCustom = liveSnap.customProxyConfig.isConfiguredAndValid(activePort)
                        val liveWant = liveSnap.ispBypassEnabled && !liveVpn && !liveCustom && liveRm.isKernelNfqueueRequested()
                        if (liveWant) {
                            val ipv6 = hasGlobalIpv6Supplier()
                            val rs = liveRm.currentSettings
                            val nextCfg = "${rs.nfqueueDesyncMode.wireCode}:${rs.nfqueueFakeTtl}:${rs.nfqueueIncludeQuic}:$ipv6"
                            if (!kernelNfqueueEngaged || lastAppliedNfqueueConfig != nextCfg) {
                                val res = runSuspendCatching {
                                    liveRm.startKernelNfqueue(enableIpv6 = ipv6)
                                }.getOrElse { err ->
                                    MetaLog.w("MetaDpiBypassManager NFQUEUE start threw, falling back to loopback: ${err.message}")
                                    com.kana.meta.data.root.RootOpResult.Err(-5, err.message ?: "NFQUEUE error")
                                }
                                if (res.isOk && !isVpnActiveSupplier()) {
                                    kernelNfqueueEngaged = true
                                    lastAppliedNfqueueConfig = nextCfg
                                } else {
                                    runSuspendCatching { liveRm.stopKernelNfqueue() }
                                    kernelNfqueueEngaged = false
                                    lastAppliedNfqueueConfig = null
                                }
                            }
                        } else {
                            if (kernelNfqueueEngaged || lastAppliedNfqueueConfig != null) {
                                runSuspendCatching { liveRm.stopKernelNfqueue() }
                            }
                            kernelNfqueueEngaged = false
                            lastAppliedNfqueueConfig = null
                        }
                    }.onFailure { err ->
                        MetaLog.w("MetaDpiBypassManager NFQUEUE transition failed, falling back to loopback: ${err.message}")
                        kernelNfqueueEngaged = false
                        lastAppliedNfqueueConfig = null
                    }
                    runSuspendCatching { applyCurrentSettingsInternal() }
                        .onFailure { err -> MetaLog.w("MetaDpiBypassManager applyCurrentSettingsInternal failed: ${err.message}") }
                } finally {
                    nfqueueTransitionMutex.unlock()
                }
            }
        }
        applyCurrentSettingsInternal()
    }

    private fun applyCurrentSettingsInternal() {
        val shouldNotifyRouting = synchronized(lifecycleLock) {
            val snap = settingsStore.current
            val prefEnabled = snap.ispBypassEnabled
            val vpnActive = isVpnActiveSupplier()
            val bypassActive = prefEnabled && !vpnActive
            val customProxyCfg = snap.customProxyConfig
            val customProxyActive = customProxyCfg.isConfiguredAndValid(activePort)
            val nfqActive = kernelNfqueueEngaged && bypassActive && !customProxyActive
            val gatewayNeeded = customProxyActive || (bypassActive && !nfqActive)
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
                        customProxySummary = customProxyCfg.redactedSummary(),
                        kernelNfqueueActive = false
                    )
                }
            } else {
                port = 0
                syncWebViewProxyOverride(0) {
                    managerScope.launch {
                        stopProxyIfInactive()
                    }
                }
                _runtimeStatus.update {
                    it.copy(
                        enabled = prefEnabled,
                        effectiveMode = effective,
                        activeProfileCellular = isCell,
                        proxyPort = 0,
                        webViewProxyApplied = false,
                        vpnPassthroughActive = prefEnabled && vpnActive,
                        customProxyActive = false,
                        customProxySummary = customProxyCfg.redactedSummary(),
                        kernelNfqueueActive = nfqActive
                    )
                }
            }
            val nextKey = MetaDpiBypassCoreEngine.buildRoutingKey(
                prefEnabled = prefEnabled,
                vpnActive = vpnActive,
                effectiveMode = effective,
                port = if (nfqActive) -2 else port,
                isCellular = isCell,
                customProxyActive = customProxyActive,
                customProxyRedactedSummary = customProxyCfg.redactedSummary(),
                usernameHash = customProxyCfg.username.hashCode(),
                passwordHash = customProxyCfg.password.hashCode()
            )
            val changed = lastAppliedRoutingKey != null && lastAppliedRoutingKey != nextKey
            lastAppliedRoutingKey = nextKey
            changed
        }
        if (shouldNotifyRouting) {
            nioRelay.closeAllTunnels()
            onRoutingChanged()
        }
    }

    private fun stopProxyIfInactive() {
        synchronized(lifecycleLock) {
            if ((!isBypassEffectivelyActive() || kernelNfqueueEngaged) && !isCustomProxyEffectivelyActive()) {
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
                lastAppliedRoutingKey = MetaDpiBypassCoreEngine.buildRoutingKey(
                    prefEnabled = snap.ispBypassEnabled,
                    vpnActive = isVpnActiveSupplier(),
                    effectiveMode = effective,
                    port = activePort,
                    isCellular = nextCellular,
                    customProxyActive = customProxyActive,
                    customProxyRedactedSummary = customProxyCfg.redactedSummary(),
                    usernameHash = customProxyCfg.username.hashCode(),
                    passwordHash = customProxyCfg.password.hashCode()
                )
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
            resetConsecutiveTransportFailures()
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
        resetConsecutiveTransportFailures()
        failedIpCooldownUntilMs.clear()
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        nioRelay.closeAllTunnels()
        onRoutingChanged()
    }

    fun onProtectedTransportSuccess(host: String) {
        val mirror = UrlUtils.baseHost()
        synchronized(circuitBreakerLock) {
            val decision = MetaDpiBypassCoreEngine.evaluateCircuitSuccess(
                host = host,
                configuredMirror = mirror,
                consecutiveFailures = consecutiveTransportFailures
            )
            if (decision.shouldResetFailures) {
                consecutiveTransportFailures = decision.nextConsecutiveFailures
            }
        }
    }

    fun onProtectedTransportFailure(
        host: String,
        error: IOException,
        userAgent: String,
        callCanceled: Boolean
    ) {
        val isApiOrHttpStatusError = error is MetaApiException || error is NhentaiApi.HttpStatusException
        val isInterruptedNonTimeout = error is InterruptedIOException &&
            error !is SocketTimeoutException &&
            Thread.currentThread().isInterrupted
        val isOnline = isOnlineSupplier()
        val isVpnActive = isVpnActiveSupplier()
        val snap = settingsStore.current
        val isCustomProxyActive = isCustomProxyEffectivelyActive(snap)
        val mirror = UrlUtils.baseHost()
        val qualifyingFailure = if (
            callCanceled ||
            isApiOrHttpStatusError ||
            isInterruptedNonTimeout ||
            !isOnline ||
            isVpnActive ||
            isCustomProxyActive
        ) {
            false
        } else {
            isQualifyingTransportFailure(error)
        }
        val isBypassActive = isBypassEffectivelyActive(snap)
        val probeRunning = if (snap.ispBypassEnabled) isProbeBenchmarkRunning() else false
        val selfHealing = selfHealingInFlight.get()
        val nowElapsed = SystemClock.elapsedRealtime()

        val decision = synchronized(circuitBreakerLock) {
            val eval = MetaDpiBypassCoreEngine.evaluateCircuitFailure(
                callCanceled = callCanceled,
                isApiOrHttpStatusError = isApiOrHttpStatusError,
                isInterruptedNonTimeout = isInterruptedNonTimeout,
                isOnline = isOnline,
                isVpnActive = isVpnActive,
                isCustomProxyActive = isCustomProxyActive,
                host = host,
                configuredMirror = mirror,
                isQualifyingFailure = qualifyingFailure,
                ispBypassEnabled = snap.ispBypassEnabled,
                isBypassEffectivelyActive = isBypassActive,
                isProbeBenchmarkRunning = probeRunning,
                isSelfHealingInFlight = selfHealing,
                nowElapsedMs = nowElapsed,
                consecutiveFailures = consecutiveTransportFailures,
                lastFailureWaveElapsedMs = lastFailureWaveElapsedMs,
                lastSelfHealElapsedMs = lastSelfHealElapsedMs
            )
            if (eval.action == DpiCircuitFailureAction.RECORD_FAILURE ||
                eval.action == DpiCircuitFailureAction.TRIGGER_SELF_HEAL
            ) {
                consecutiveTransportFailures = eval.nextConsecutiveFailures
                lastFailureWaveElapsedMs = eval.nextLastFailureWaveElapsedMs
                lastSelfHealElapsedMs = eval.nextLastSelfHealElapsedMs
            }
            eval
        }

        when (decision.action) {
            DpiCircuitFailureAction.MAYBE_AUTO_ENABLE -> maybeAutoEnableOnRuntimeBlock(error, userAgent)
            DpiCircuitFailureAction.TRIGGER_SELF_HEAL -> triggerSelfHealingAsync(userAgent)
            DpiCircuitFailureAction.IGNORE,
            DpiCircuitFailureAction.RECORD_FAILURE -> Unit
        }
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
                cur is NoRouteToHostException ||
                cur is UnknownHostException
            ) {
                return true
            }
            if (MetaDpiBypassCoreEngine.isQualifyingTransportFailureMessage(cur.message)) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun isQualifyingRuntimeBlockError(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is CancellationException) return false
            if (cur is NhentaiApi.HttpStatusException) return false
            if (cur is MetaApiException) {
                if (cur.statusCode != null || cur.apiError !is MetaApiError.NetworkTransport) {
                    return false
                }
            }
            if (cur is InterruptedIOException && cur !is SocketTimeoutException && Thread.currentThread().isInterrupted) {
                return false
            }
            if (cur is SSLException ||
                cur is SocketTimeoutException ||
                cur is UnknownHostException ||
                cur is ConnectException ||
                cur is NoRouteToHostException ||
                cur is SocketException ||
                cur is EOFException
            ) {
                return true
            }
            if (cur is IOException && MetaDpiBypassCoreEngine.isQualifyingRuntimeBlockMessage(cur.message)) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun tryUpdateOnboardingState(
        expectedGen: Long,
        next: OnboardingNetworkProbeState
    ): Boolean {
        return synchronized(onboardingStateLock) {
            if (onboardingManualOverrideGen.get() != expectedGen ||
                settingsStore.current.ispBypassUserExplicitOptOut
            ) {
                false
            } else {
                _onboardingProbeState.value = next
                true
            }
        }
    }

    fun startOnboardingAutoProbeIfNeeded(userAgent: String) {
        val startGen = synchronized(onboardingStateLock) {
            if (settingsStore.current.ispBypassUserExplicitOptOut) {
                _onboardingProbeState.value = OnboardingNetworkProbeState(
                    verdict = OnboardingIspVerdict.USER_DISABLED,
                    headline = "ISP Bypass turned off",
                    detail = "Direct connection will be used. You can enable ISP Bypass anytime in Settings."
                )
                return
            }
            val currentVerdict = _onboardingProbeState.value.verdict
            if (currentVerdict != OnboardingIspVerdict.IDLE &&
                currentVerdict != OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE
            ) {
                return
            }
            if (!onboardingProbeInFlight.compareAndSet(false, true)) return
            onboardingManualOverrideGen.get()
        }
        managerScope.launch {
            try {
                if (synchronized(onboardingStateLock) {
                        onboardingManualOverrideGen.get() != startGen ||
                            settingsStore.current.ispBypassUserExplicitOptOut
                    }
                ) {
                    return@launch
                }
                if (isVpnActiveSupplier()) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.VPN_DETECTED,
                            headline = "External VPN detected",
                            detail = "Direct VPN tunnel active — ISP Bypass paused automatically."
                        )
                    )
                    return@launch
                }
                if (!isOnlineSupplier()) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE,
                            headline = "Offline or unreachable",
                            detail = "No active internet connection detected — you can configure ISP Bypass later in Settings."
                        )
                    )
                    return@launch
                }

                if (!tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.PROBING,
                            headline = "Checking connection...",
                            detail = "Testing direct access quietly in the background."
                        )
                    )
                ) {
                    return@launch
                }

                val directOk = probeDirectSiteAccess(userAgent)
                if (isVpnActiveSupplier()) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.VPN_DETECTED,
                            headline = "External VPN detected",
                            detail = "Direct VPN tunnel active — ISP Bypass paused automatically."
                        )
                    )
                    return@launch
                }
                if (directOk) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.DIRECT_OK,
                            headline = "Direct connection works",
                            detail = "nhentai.net is reachable directly — ISP Bypass not needed."
                        )
                    )
                    return@launch
                }

                val generalInternetOk = probeChinaSafeGeneralInternet()
                if (isVpnActiveSupplier()) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.VPN_DETECTED,
                            headline = "External VPN detected",
                            detail = "Direct VPN tunnel active — ISP Bypass paused automatically."
                        )
                    )
                    return@launch
                }
                if (!generalInternetOk) {
                    tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE,
                            headline = "Offline or unreachable",
                            detail = "Could not verify internet connectivity right now. You can configure ISP Bypass later in Settings."
                        )
                    )
                    return@launch
                }

                if (!tryUpdateOnboardingState(
                        startGen,
                        OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.PROBING,
                            headline = "ISP restriction detected",
                            detail = "Selecting the fastest built-in DoH and DPI bypass strategy..."
                        )
                    )
                ) {
                    return@launch
                }

                val targetCellular = activeOnlineCellular
                val probeResult = runProbeBenchmarkSingleFlight(
                    userAgent = userAgent,
                    targetCellular = targetCellular
                )
                val committed = synchronized(onboardingStateLock) {
                    if (onboardingManualOverrideGen.get() != startGen ||
                        settingsStore.current.ispBypassUserExplicitOptOut
                    ) {
                        false
                    } else if (isVpnActiveSupplier()) {
                        _onboardingProbeState.value = OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.VPN_DETECTED,
                            headline = "External VPN detected",
                            detail = "Direct VPN tunnel active — ISP Bypass paused automatically."
                        )
                        false
                    } else {
                        val winningMode = probeResult.selectedMode
                        if (probeResult.succeeded && winningMode != null) {
                            val winningProvider = probeResult.resolvedDohProvider ?: settingsStore.current.dohProvider
                            settingsStore.setDohProvider(winningProvider)
                            settingsStore.setIspBypassModeForProfile(targetCellular, IspBypassMode.AUTO)
                            settingsStore.setIspBypassAutoResolvedModeForProfile(targetCellular, winningMode)
                            settingsStore.setIspBypassEnabled(true)
                            _runtimeStatus.update { it.copy(lastProbeSummary = probeResult.summary, probeStageLabel = null) }
                            _onboardingProbeState.value = OnboardingNetworkProbeState(
                                verdict = OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK,
                                headline = "ISP Bypass enabled automatically",
                                detail = "Detected ISP restriction and verified ${winningMode.displayLabel} via ${winningProvider.displayLabel}.",
                                resolvedProviderLabel = winningProvider.displayLabel,
                                resolvedStrategyLabel = winningMode.displayLabel
                            )
                            true
                        } else {
                            _onboardingProbeState.value = OnboardingNetworkProbeState(
                                verdict = OnboardingIspVerdict.OFFLINE_OR_UNREACHABLE,
                                headline = "Could not reach nhentai",
                                detail = "Direct access and built-in bypass could not connect right now. Try a VPN or custom proxy in Settings."
                            )
                            false
                        }
                    }
                }
                if (committed) {
                    applyCurrentSettings()
                }
            } finally {
                onboardingProbeInFlight.set(false)
            }
        }
    }

    fun setOnboardingManualToggle(enabled: Boolean, userAgent: String) {
        val myGen: Long
        var shouldRunBenchmark = false
        synchronized(onboardingStateLock) {
            myGen = onboardingManualOverrideGen.incrementAndGet()
            if (!enabled) {
                settingsStore.setIspBypassUserExplicitOptOut(true)
                settingsStore.setIspBypassEnabled(false)
                _onboardingProbeState.value = OnboardingNetworkProbeState(
                    verdict = OnboardingIspVerdict.USER_DISABLED,
                    headline = "ISP Bypass turned off",
                    detail = "Direct connection will be used. You can enable ISP Bypass anytime in Settings."
                )
            } else {
                settingsStore.setIspBypassUserExplicitOptOut(false)
                settingsStore.setIspBypassEnabled(true)
                if (isVpnActiveSupplier()) {
                    _onboardingProbeState.value = OnboardingNetworkProbeState(
                        verdict = OnboardingIspVerdict.VPN_DETECTED,
                        headline = "External VPN detected",
                        detail = "Direct VPN tunnel active — ISP Bypass saved and will auto-resume when VPN disconnects."
                    )
                } else {
                    val snap = settingsStore.current
                    val currentMode = snap.effectiveBypassModeFor(activeOnlineCellular)
                    val currentProvider = snap.dohProvider
                    _onboardingProbeState.value = OnboardingNetworkProbeState(
                        verdict = OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK,
                        headline = "ISP Bypass enabled",
                        detail = "Active with ${currentMode.displayLabel} via ${currentProvider.displayLabel}.",
                        resolvedProviderLabel = currentProvider.displayLabel,
                        resolvedStrategyLabel = currentMode.displayLabel
                    )
                    shouldRunBenchmark = isOnlineSupplier()
                }
            }
        }
        applyCurrentSettingsAsync()
        if (!shouldRunBenchmark) return
        managerScope.launch {
            val targetCellular = activeOnlineCellular
            val probeResult = runProbeBenchmarkSingleFlight(
                userAgent = userAgent,
                targetCellular = targetCellular
            )
            val committed = synchronized(onboardingStateLock) {
                if (onboardingManualOverrideGen.get() != myGen ||
                    settingsStore.current.ispBypassUserExplicitOptOut ||
                    isVpnActiveSupplier()
                ) {
                    false
                } else {
                    val winningMode = probeResult.selectedMode
                    if (probeResult.succeeded && winningMode != null) {
                        val winningProvider = probeResult.resolvedDohProvider ?: settingsStore.current.dohProvider
                        settingsStore.setDohProvider(winningProvider)
                        settingsStore.setIspBypassModeForProfile(targetCellular, IspBypassMode.AUTO)
                        settingsStore.setIspBypassAutoResolvedModeForProfile(targetCellular, winningMode)
                        settingsStore.setIspBypassEnabled(true)
                        _runtimeStatus.update { it.copy(lastProbeSummary = probeResult.summary, probeStageLabel = null) }
                        _onboardingProbeState.value = OnboardingNetworkProbeState(
                            verdict = OnboardingIspVerdict.AUTO_ENABLED_FOR_BLOCK,
                            headline = "ISP Bypass enabled",
                            detail = "Verified ${winningMode.displayLabel} via ${winningProvider.displayLabel}.",
                            resolvedProviderLabel = winningProvider.displayLabel,
                            resolvedStrategyLabel = winningMode.displayLabel
                        )
                        true
                    } else {
                        false
                    }
                }
            }
            if (committed) {
                applyCurrentSettings()
            }
        }
    }

    fun maybeAutoEnableOnRuntimeBlock(error: Throwable, userAgent: String) {
        if (!isOnlineSupplier() || isVpnActiveSupplier()) return
        val snap = settingsStore.current
        if (snap.ispBypassEnabled || snap.ispBypassUserExplicitOptOut || isCustomProxyEffectivelyActive(snap)) return
        if (isProbeBenchmarkRunning() || selfHealingInFlight.get()) return
        if (!isQualifyingRuntimeBlockError(error)) return

        val fingerprint = networkFingerprintSupplier()
        val nowElapsed = SystemClock.elapsedRealtime()
        val cooldownUntil = runtimeAutoEnableCooldownByFingerprint[fingerprint] ?: 0L
        if (!MetaDpiBypassCoreEngine.isRuntimeAutoEnableCooldownElapsed(cooldownUntil, nowElapsed)) return
        if (!runtimeAutoEnableInFlight.compareAndSet(false, true)) return
        runtimeAutoEnableCooldownByFingerprint[fingerprint] = nowElapsed + RUNTIME_AUTO_ENABLE_COOLDOWN_MS

        managerScope.launch {
            try {
                if (!isOnlineSupplier() || isVpnActiveSupplier()) return@launch
                val currentSnap = settingsStore.current
                if (currentSnap.ispBypassEnabled ||
                    currentSnap.ispBypassUserExplicitOptOut ||
                    isCustomProxyEffectivelyActive(currentSnap)
                ) {
                    return@launch
                }
                val generalInternetOk = probeChinaSafeGeneralInternet()
                if (!generalInternetOk) return@launch
                if (!isOnlineSupplier() || isVpnActiveSupplier()) return@launch
                val postGeneralSnap = settingsStore.current
                if (postGeneralSnap.ispBypassEnabled ||
                    postGeneralSnap.ispBypassUserExplicitOptOut ||
                    isCustomProxyEffectivelyActive(postGeneralSnap)
                ) {
                    return@launch
                }
                val targetCellular = activeOnlineCellular
                val probeResult = runProbeBenchmarkSingleFlight(
                    userAgent = userAgent,
                    targetCellular = targetCellular
                )
                val committedInfo = synchronized(onboardingStateLock) {
                    val postProbeSnap = settingsStore.current
                    if (postProbeSnap.ispBypassEnabled ||
                        postProbeSnap.ispBypassUserExplicitOptOut ||
                        isCustomProxyEffectivelyActive(postProbeSnap) ||
                        isVpnActiveSupplier()
                    ) {
                        null
                    } else {
                        val winningMode = probeResult.selectedMode
                        if (probeResult.succeeded && winningMode != null) {
                            val winningProvider = probeResult.resolvedDohProvider ?: postProbeSnap.dohProvider
                            settingsStore.setDohProvider(winningProvider)
                            settingsStore.setIspBypassModeForProfile(targetCellular, IspBypassMode.AUTO)
                            settingsStore.setIspBypassAutoResolvedModeForProfile(targetCellular, winningMode)
                            settingsStore.setIspBypassEnabled(true)
                            _runtimeStatus.update { it.copy(lastProbeSummary = probeResult.summary, probeStageLabel = null) }
                            winningMode to winningProvider
                        } else {
                            null
                        }
                    }
                }
                if (committedInfo != null) {
                    val (winningMode, winningProvider) = committedInfo
                    applyCurrentSettings()
                    MetaLog.i("Runtime ISP block detected; auto-enabled ISP Bypass (${winningMode.displayLabel}, ${winningProvider.displayLabel})")
                    onRuntimeAutoEnabled?.let { cb ->
                        mainHandler.post { cb(RUNTIME_AUTO_ENABLE_MESSAGE) }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("Runtime ISP auto-enable probe ended with error: ${t.message}")
            } finally {
                runtimeAutoEnableInFlight.set(false)
            }
        }
    }

    private suspend fun probeDirectSiteAccess(userAgent: String): Boolean = withContext(Dispatchers.IO) {
        val pool = ConnectionPool(2, 10, TimeUnit.SECONDS)
        val client = OkHttpClient.Builder()
            .connectionPool(pool)
            .proxy(Proxy.NO_PROXY)
            .dns(Dns.SYSTEM)
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        try {
            val outcome = executeVerifiedApiProbe(client, "${UrlUtils.apiBaseUrl()}config", userAgent)
            outcome.validNhentaiApi
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        } finally {
            withContext(NonCancellable) {
                runCatching { pool.evictAll() }
            }
        }
    }

    suspend fun probeChinaSafeGeneralInternet(): Boolean = withContext(Dispatchers.IO) {
        val pool = ConnectionPool(3, 10, TimeUnit.SECONDS)
        val client = OkHttpClient.Builder()
            .connectionPool(pool)
            .proxy(Proxy.NO_PROXY)
            .dns(Dns.SYSTEM)
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(GENERAL_INTERNET_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(GENERAL_INTERNET_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(GENERAL_INTERNET_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(GENERAL_INTERNET_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val winner = CompletableDeferred<Boolean>()
        val remaining = AtomicInteger(CHINA_SAFE_PROBE_SPECS.size)
        val activeCalls = CopyOnWriteArrayList<Call>()
        try {
            coroutineScope {
                val jobs = CHINA_SAFE_PROBE_SPECS.map { spec ->
                    launch(Dispatchers.IO) {
                        if (winner.isCompleted || !isActive) return@launch
                        val passed = try {
                            val req = Request.Builder()
                                .url(spec.url)
                                .get()
                                .build()
                            val call = client.newCall(req)
                            activeCalls.add(call)
                            if (winner.isCompleted || !isActive) {
                                runCatching { call.cancel() }
                                return@launch
                            }
                            call.execute().use { resp ->
                                val bodyText = if (spec.requiredBodyToken == null) {
                                    null
                                } else {
                                    readLimitedUtf8Body(resp.body.byteStream(), 4096)
                                }
                                MetaDpiBypassCoreEngine.isValidGeneralInternetProbeResponse(
                                    statusCode = resp.code,
                                    expectedCode = spec.expectedCode,
                                    requiredBodyToken = spec.requiredBodyToken,
                                    bodyText = bodyText
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            false
                        }
                        if (passed) {
                            if (winner.complete(true)) {
                                for (c in activeCalls) {
                                    runCatching { c.cancel() }
                                }
                            }
                        } else if (remaining.decrementAndGet() == 0) {
                            winner.complete(false)
                        }
                    }
                }
                val reached = try {
                    winner.await()
                } finally {
                    for (c in activeCalls) {
                        runCatching { c.cancel() }
                    }
                    for (j in jobs) {
                        j.cancel()
                    }
                }
                reached
            }
        } finally {
            withContext(NonCancellable) {
                for (c in activeCalls) {
                    runCatching { c.cancel() }
                }
                runCatching { pool.evictAll() }
            }
        }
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
                    if (MetaDpiBypassCoreEngine.shouldNotifyAutoSwitchedStrategy(result.succeeded, chosen, prevEffective) &&
                        chosen != null
                    ) {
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
        synchronized(lifecycleLock) {
            syncWebViewProxyOverride(0)
            stopProxyInternalLocked()
        }
        nioRelay.shutdown()
        dohDns.shutdown()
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
            var opened: ServerSocketChannel? = null
            try {
                if (!nioRelay.ensureStarted()) {
                    activePort = 0
                    return@synchronized 0
                }
                val ssc = ServerSocketChannel.open()
                opened = ssc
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
            } catch (t: Throwable) {
                runCatching { opened?.close() }
                serverChannel = null
                acceptThread = null
                activePort = 0
                if (t is CancellationException) throw t
                MetaLog.e("Failed to start local DPI loopback proxy", t)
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
                        val configBuilder = ProxyConfig.Builder()
                            .addProxyRule("127.0.0.1:$port")
                            .addBypassRule("<local>")
                            .addBypassRule("localhost")
                            .addBypassRule("127.0.0.1")
                            .addBypassRule("[::1]")
                            .addBypassRule("github.com")
                            .addBypassRule("*.github.com")
                            .addBypassRule("*.githubusercontent.com")
                        for (dohHost in IspBypassPolicy.DOH_BOOTSTRAP_HOSTS) {
                            configBuilder.addBypassRule(dohHost)
                        }
                        val config = configBuilder.build()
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
        fixedCustomProxy: CustomUpstreamProxyConfig? = null,
        dns: MetaDohDns = dohDns,
        failedIpMap: ConcurrentHashMap<String, Long> = failedIpCooldownUntilMs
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
                        fixedCustomProxy = fixedCustomProxy,
                        dns = dns,
                        failedIpMap = failedIpMap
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
        fixedCustomProxy: CustomUpstreamProxyConfig? = null,
        dns: MetaDohDns = dohDns,
        failedIpMap: ConcurrentHashMap<String, Long> = failedIpCooldownUntilMs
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
            if (!MetaDpiBypassCoreEngine.isAllowedConnectTunnelRequest(targetHost, targetPort, UrlUtils.baseHost())) {
                writeStatusAndClose(clientOut, "HTTP/1.1 403 Forbidden\r\n\r\n")
                return
            }

            val localPort = clientSocket.localPort
            val activeCustomProxy = when {
                fixedCustomProxy != null -> fixedCustomProxy
                fixedMode != null -> null
                else -> settingsStore.current.customProxyConfig.takeIf { it.isConfiguredAndValid(localPort) }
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
                    dns.lookupOrderedForConnect(targetHost, forceDoh = true)
                }
            } catch (_: Exception) {
                emptyList()
            }
            if (resolvedIps.isEmpty()) {
                writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }

            val connectedUpstream = connectFirstReachableChannel(resolvedIps, targetPort, failedIpMap)
            if (connectedUpstream == null) {
                writeStatusAndClose(clientOut, "HTTP/1.1 502 Bad Gateway\r\n\r\n")
                return
            }
            upstreamChannel = connectedUpstream.first
            val connectedIp = connectedUpstream.second
            val upstreamSocket = upstreamChannel.socket()
            upstreamSocket.soTimeout = HANDSHAKE_READ_TIMEOUT_MS

            clientOut.write(CONNECT_OK_RESPONSE)
            clientOut.flush()

            val activeMode = fixedMode ?: settingsStore.current.effectiveBypassModeFor(activeOnlineCellular)
            val shouldDesync = MetaDpiBypassCoreEngine.shouldApplyTunnelDpiDesync(
                drainingDirect = drainingDirect,
                activeMode = activeMode,
                targetHost = targetHost,
                configuredMirror = UrlUtils.baseHost()
            )

            if (shouldDesync) {
                val ok = forwardFirstPacketWithDesync(
                    clientIn = clientIn,
                    prefetched = headerRead.leftoverBytes,
                    upstreamSocket = upstreamSocket,
                    mode = activeMode,
                    onUpstreamWriteFailed = {
                        if (connectedIp.isNotEmpty()) {
                            failedIpMap[connectedIp] = (System.nanoTime() / 1_000_000L) + IP_COOLDOWN_MS
                        }
                    }
                )
                if (!ok) return
            } else if (headerRead.leftoverBytes.isNotEmpty()) {
                try {
                    val upOut = upstreamSocket.getOutputStream()
                    upOut.write(headerRead.leftoverBytes)
                    upOut.flush()
                } catch (ioe: IOException) {
                    if (connectedIp.isNotEmpty()) {
                        failedIpMap[connectedIp] = (System.nanoTime() / 1_000_000L) + IP_COOLDOWN_MS
                    }
                    throw ioe
                }
            }

            clientSocket.soTimeout = 0
            upstreamSocket.soTimeout = 0
            runCatching { clientSocket.keepAlive = true }
            runCatching { upstreamSocket.keepAlive = true }
            clientChannel.configureBlocking(false)
            upstreamChannel.configureBlocking(false)

            handedOff = relay.registerTunnel(clientChannel, upstreamChannel)
        } catch (ce: CancellationException) {
            throw ce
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
            } catch (t: Throwable) {
                runCatching { ch.close() }
                throw t
            }
        }
        return null
    }

    private fun connectFirstReachableChannel(
        addresses: List<InetAddress>,
        port: Int,
        failedIpMap: ConcurrentHashMap<String, Long> = failedIpCooldownUntilMs
    ): Pair<SocketChannel, String>? {
        val nowMs = System.nanoTime() / 1_000_000L
        val hostAddresses = ArrayList<String>(addresses.size)
        val cooldowns = ArrayList<Long>(addresses.size)
        for (addr in addresses) {
            val hostStr = addr.hostAddress.orEmpty()
            hostAddresses.add(hostStr)
            cooldowns.add(if (hostStr.isEmpty()) 0L else failedIpMap[hostStr] ?: 0L)
        }
        val orderedIndices = MetaDpiBypassCoreEngine.orderUpstreamCandidateIndices(
            hostAddresses = hostAddresses,
            cooldownUntilMs = cooldowns,
            nowMs = nowMs
        )
        for (pos in orderedIndices.indices) {
            val addr = addresses[orderedIndices[pos]]
            val hostStr = addr.hostAddress.orEmpty()
            val hasFallbackRemaining = pos < orderedIndices.lastIndex
            val connectTimeoutMs = if (hasFallbackRemaining) {
                UPSTREAM_FAST_CONNECT_TIMEOUT_MS
            } else {
                UPSTREAM_CONNECT_TIMEOUT_MS
            }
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
                sock.connect(InetSocketAddress(addr, port), connectTimeoutMs)
                failedIpMap.remove(hostStr)
                return ch to hostStr
            } catch (_: IOException) {
                failedIpMap[hostStr] = (System.nanoTime() / 1_000_000L) + IP_COOLDOWN_MS
                runCatching { ch.close() }
            } catch (t: Throwable) {
                runCatching { ch.close() }
                throw t
            }
        }
        return null
    }

    private fun forwardFirstPacketWithDesync(
        clientIn: InputStream,
        prefetched: ByteArray,
        upstreamSocket: Socket,
        mode: IspBypassMode,
        onUpstreamWriteFailed: (() -> Unit)? = null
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

        runCatching { upstreamSocket.tcpNoDelay = true }
        val upstreamOut = upstreamSocket.getOutputStream()
        val splitPos = TlsClientHelloDesync.computeSniSplitOffset(buf, totalRead)
        try {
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
                    upstreamOut.write(buf, 0, 2)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(buf, 2, splitPos - 2)
                    upstreamOut.flush()
                    sleepSegmentGap()
                    upstreamOut.write(buf, splitPos, totalRead - splitPos)
                    upstreamOut.flush()
                }
                IspBypassMode.TLS_MULTI_FRAGMENT -> {
                    writeTlsMultiFragmented(
                        buf = buf,
                        totalRead = totalRead,
                        splitPos = splitPos,
                        upstreamOut = upstreamOut
                    )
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
        } catch (ioe: IOException) {
            onUpstreamWriteFailed?.invoke()
            throw ioe
        }
    }

    private fun writeTlsMultiFragmented(
        buf: ByteArray,
        totalRead: Int,
        splitPos: Int,
        upstreamOut: OutputStream
    ) {
        val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(buf, totalRead, splitPos)
        val sniRange = TlsClientHelloDesync.findSniRange(buf, totalRead)
        if (splitRecords == null) {
            upstreamOut.write(buf, 0, 2)
            upstreamOut.flush()
            sleepJitterGap()
            upstreamOut.write(buf, 2, splitPos - 2)
            upstreamOut.flush()
            sleepJitterGap()
            upstreamOut.write(buf, splitPos, totalRead - splitPos)
            upstreamOut.flush()
            return
        }
        val rec1 = splitRecords.first
        val rec2 = splitRecords.second
        if (sniRange == null || sniRange.first < 5 || sniRange.first >= rec1.size) {
            upstreamOut.write(rec1)
            upstreamOut.flush()
            sleepJitterGap()
            upstreamOut.write(rec2)
            upstreamOut.flush()
            return
        }

        val sniStart1 = sniRange.first
        upstreamOut.write(rec1, 0, sniStart1)
        upstreamOut.flush()
        sleepJitterGap()

        var pos1 = sniStart1
        while (pos1 < rec1.size) {
            val step = ThreadLocalRandom.current().nextInt(3, 6)
            val len = minOf(step, rec1.size - pos1)
            upstreamOut.write(rec1, pos1, len)
            upstreamOut.flush()
            pos1 += len
            sleepJitterGap()
        }

        val headerLen2 = minOf(5, rec2.size)
        upstreamOut.write(rec2, 0, headerLen2)
        upstreamOut.flush()
        sleepJitterGap()

        val remainingSniLen = (sniRange.last + 1 - splitPos).coerceAtLeast(0)
        val sniEnd2 = (headerLen2 + remainingSniLen).coerceAtMost(rec2.size)
        var pos2 = headerLen2
        while (pos2 < sniEnd2) {
            val step = ThreadLocalRandom.current().nextInt(3, 6)
            val len = minOf(step, sniEnd2 - pos2)
            upstreamOut.write(rec2, pos2, len)
            upstreamOut.flush()
            pos2 += len
            if (pos2 < rec2.size) {
                sleepJitterGap()
            }
        }
        if (sniEnd2 < rec2.size) {
            upstreamOut.write(rec2, sniEnd2, rec2.size - sniEnd2)
            upstreamOut.flush()
        }
    }

    private fun sleepSegmentGap() {
        try {
            Thread.sleep(SEGMENT_FLUSH_GAP_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun sleepJitterGap() {
        val gapMs = ThreadLocalRandom.current().nextLong(1L, 4L).coerceIn(1L, MAX_MULTI_FRAG_JITTER_MS)
        try {
            Thread.sleep(gapMs)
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
                probeServer = ssc
                ssc.configureBlocking(true)
                ssc.socket().reuseAddress = true
                ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16)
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
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", probePort)))
                    .connectTimeout(6, TimeUnit.SECONDS)
                    .readTimeout(6, TimeUnit.SECONDS)
                    .writeTimeout(6, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .retryOnConnectionFailure(false)
                    .build()
                val startNs = System.nanoTime()
                val probe = executeVerifiedApiProbe(client, "${UrlUtils.apiBaseUrl()}config", userAgent)
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val ok = probe.validNhentaiApi
                val msg = if (ok) {
                    "Proxy OK (${config.redactedSummary()}) · ${latencyMs} ms"
                } else {
                    "Proxy reachable but API returned HTTP ${probe.statusCode} (${config.redactedSummary()})"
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
        if (isProbeBenchmarkRunning()) return
        managerScope.launch {
            val res = testAndAutoSelect(
                userAgent = userAgent,
                targetCellular = targetCellular,
                preserveAutoConfiguredMode = false
            )
            if (onComplete != null) {
                mainHandler.post { onComplete(res) }
            }
        }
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
        val res = runProbeBenchmarkSingleFlight(
            userAgent = userAgent,
            targetCellular = targetCellular
        )
        val winnerMode = res.selectedMode
        if (res.succeeded && winnerMode != null && !isVpnActiveSupplier()) {
            if (!preserveAutoConfiguredMode) {
                settingsStore.setIspBypassUserExplicitOptOut(false)
            }
            res.resolvedDohProvider?.let { winningProvider ->
                if (winningProvider != settingsStore.current.dohProvider) {
                    settingsStore.setDohProvider(winningProvider)
                }
            }
            settingsStore.setIspBypassEnabled(true)
            if (!preserveAutoConfiguredMode) {
                settingsStore.setIspBypassModeForProfile(targetCellular, winnerMode)
            }
            settingsStore.setIspBypassAutoResolvedModeForProfile(targetCellular, winnerMode)
            applyCurrentSettings()
        }
        _runtimeStatus.update { it.copy(lastProbeSummary = res.summary, probeStageLabel = null) }
        return res
    }

    private suspend fun runProbeBenchmarkSingleFlight(
        userAgent: String,
        targetCellular: Boolean
    ): IspBypassProbeResult {
        val deferred = synchronized(benchmarkLock) {
            val existing = activeTestDeferred
            if (existing != null && existing.isActive) {
                existing
            } else {
                var selfRef: Deferred<IspBypassProbeResult>? = null
                val fresh = managerScope.async(start = CoroutineStart.LAZY) {
                    try {
                        runIsolatedProbeBenchmark(
                            userAgent = userAgent,
                            targetCellular = targetCellular
                        )
                    } finally {
                        synchronized(benchmarkLock) {
                            val self = selfRef
                            if (self != null && activeTestDeferred === self) {
                                activeTestDeferred = null
                            }
                        }
                    }
                }
                selfRef = fresh
                activeTestDeferred = fresh
                fresh.invokeOnCompletion {
                    synchronized(benchmarkLock) {
                        if (activeTestDeferred === fresh) {
                            activeTestDeferred = null
                        }
                    }
                }
                fresh.start()
                fresh
            }
        }
        return deferred.await()
    }

    private suspend fun runIsolatedProbeBenchmark(
        userAgent: String,
        targetCellular: Boolean
    ): IspBypassProbeResult = withContext(Dispatchers.IO) {
        _runtimeStatus.update {
            it.copy(
                isTesting = true,
                probeStageLabel = "Testing DoH..."
            )
        }
        val steps = ArrayList<IspBypassProbeStep>(IspBypassPolicy.AUTO_STRATEGY_ORDER.size)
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
            isOnlineSupplier = isOnlineSupplier,
            hasGlobalIpv6Supplier = hasGlobalIpv6Supplier
        )
        val probeFailedIpCooldownUntilMs = ConcurrentHashMap<String, Long>()

        try {
            probeRelay.ensureStarted()
            val ssc = ServerSocketChannel.open()
            probeServer = ssc
            ssc.configureBlocking(true)
            ssc.socket().reuseAddress = true
            ssc.socket().bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 32)
            probePort = ssc.socket().localPort
            probeAcceptThread = Thread(
                {
                    runAcceptLoop(
                        ssc = ssc,
                        fixedMode = probeModeRef,
                        customRelay = probeRelay,
                        dns = probeDns,
                        failedIpMap = probeFailedIpCooldownUntilMs
                    )
                },
                "meta-dpi-probe-acc"
            ).apply {
                isDaemon = true
                start()
            }

            val apiUrl = "${UrlUtils.apiBaseUrl()}config"
            val thumbUrl = "https://${UrlUtils.thumbHost()}/"
            val imageUrl = "https://${UrlUtils.imageHost()}/"

            for (candidateMode in IspBypassPolicy.AUTO_STRATEGY_ORDER) {
                currentCoroutineContext().ensureActive()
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
                if (MetaDpiBypassCoreEngine.shouldEarlyStopProbe(step)) {
                    break
                }
            }

            val winner = MetaDpiBypassCoreEngine.selectBestProbeStep(steps)
            val resolvedProvider = DohProvider.fromEndpointUrl(probeDns.lastSuccessfulEndpointUrl)
                ?: settingsStore.current.dohProvider
            val summary = MetaDpiBypassCoreEngine.formatProbeSummary(
                winner = winner,
                targetCellular = targetCellular,
                baseHost = UrlUtils.baseHost()
            )

            if (winner != null) {
                IspBypassProbeResult(
                    succeeded = true,
                    selectedMode = winner.mode,
                    latencyMs = if (winner.warmBurstMs > 0L) winner.warmBurstMs else winner.latencyMs,
                    summary = summary,
                    steps = steps,
                    resolvedDohProvider = resolvedProvider
                )
            } else {
                IspBypassProbeResult(
                    succeeded = false,
                    selectedMode = null,
                    latencyMs = 0L,
                    summary = summary,
                    steps = steps,
                    resolvedDohProvider = null
                )
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { probeDispatcher.cancelAll() }
                runCatching { probeServer?.close() }
                probeAcceptThread?.interrupt()
                probeRelay.shutdown()
                runCatching { probeDns.shutdown() }
                runCatching { probeDispatcher.executorService.shutdownNow() }
                _runtimeStatus.update { it.copy(isTesting = false, probeStageLabel = null) }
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
            .followRedirects(false)
            .followSslRedirects(false)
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
        val aborted = AtomicBoolean(false)
        val activeCalls = CopyOnWriteArrayList<Call>()
        val futures = ArrayList<Future<*>>(5)
        val trackCall: (Call) -> Unit = { call ->
            activeCalls.add(call)
            if (aborted.get()) {
                runCatching { call.cancel() }
            }
        }

        return try {
            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: DoH -> API...") }
            val apiProbe = executeVerifiedApiProbe(client, apiUrl, userAgent, trackCall)
            val apiElapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            if (!apiProbe.validNhentaiApi) {
                return IspBypassProbeStep(
                    mode = mode,
                    succeeded = false,
                    statusCode = apiProbe.statusCode,
                    latencyMs = apiElapsedMs,
                    detail = if (apiProbe.statusCode == 200) "API body invalid" else "API HTTP ${apiProbe.statusCode}"
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: CDN...") }
            val cdnFut1 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, thumbUrl, userAgent, trackCall)
            }).also { futures.add(it) }
            val cdnFut2 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, imageUrl, userAgent, trackCall)
            }).also { futures.add(it) }
            val thumbOk = awaitProbeFuture(cdnFut1, 5L)
            val imageOk = awaitProbeFuture(cdnFut2, 5L)
            val cdnPassed = thumbOk && imageOk

            if (!cdnPassed) {
                return IspBypassProbeStep(
                    mode = mode,
                    succeeded = true,
                    statusCode = apiProbe.statusCode,
                    latencyMs = apiElapsedMs,
                    detail = "API OK (${apiElapsedMs} ms), CDN incomplete",
                    cdnPassed = false,
                    warmBurstMs = apiElapsedMs + 2000L
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: Warm burst...") }
            val burstStartNs = System.nanoTime()
            val b1 = probeDispatcher.executorService.submit(Callable {
                executeVerifiedApiProbe(client, apiUrl, userAgent, trackCall).validNhentaiApi
            }).also { futures.add(it) }
            val b2 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, thumbUrl, userAgent, trackCall)
            }).also { futures.add(it) }
            val b3 = probeDispatcher.executorService.submit(Callable {
                executeCdnHeadProbe(client, imageUrl, userAgent, trackCall)
            }).also { futures.add(it) }
            val burstOk = awaitProbeFuture(b1, 5L) &&
                awaitProbeFuture(b2, 5L) &&
                awaitProbeFuture(b3, 5L)
            val warmBurstMs = ((System.nanoTime() - burstStartNs) / 1_000_000L).coerceAtLeast(1L)

            IspBypassProbeStep(
                mode = mode,
                succeeded = true,
                statusCode = apiProbe.statusCode,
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
            aborted.set(true)
            for (f in futures) {
                runCatching { f.cancel(true) }
            }
            for (c in activeCalls) {
                runCatching { c.cancel() }
            }
            runCatching { client.dispatcher.cancelAll() }
            runCatching { pool.evictAll() }
        }
    }

    private fun awaitProbeFuture(future: Future<Boolean>, timeoutSeconds: Long): Boolean {
        return try {
            future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (_: Exception) {
            false
        } finally {
            if (!future.isDone) {
                runCatching { future.cancel(true) }
            }
        }
    }

    private data class ApiProbeOutcome(
        val statusCode: Int,
        val validNhentaiApi: Boolean
    )

    private fun executeVerifiedApiProbe(
        client: OkHttpClient,
        url: String,
        userAgent: String,
        onCallCreated: ((Call) -> Unit)? = null
    ): ApiProbeOutcome {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()
        val call = client.newCall(req)
        onCallCreated?.invoke(call)
        return call.execute().use { resp ->
            val code = resp.code
            val hostOk = HostSecurityPolicy.isSiteHost(resp.request.url.host)
            val bodyText = readLimitedUtf8Body(resp.body.byteStream(), 65_536)
            val valid = code == 200 && hostOk && isValidNhentaiProbeBody(bodyText)
            ApiProbeOutcome(statusCode = code, validNhentaiApi = valid)
        }
    }

    private fun readLimitedUtf8Body(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream(minOf(4096, maxBytes))
        val scratch = ByteArray(4096)
        var remaining = maxBytes
        while (remaining > 0) {
            val n = input.read(scratch, 0, minOf(scratch.size, remaining))
            if (n <= 0) break
            out.write(scratch, 0, n)
            remaining -= n
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun executeCdnHeadProbe(
        client: OkHttpClient,
        url: String,
        userAgent: String,
        onCallCreated: ((Call) -> Unit)? = null
    ): Boolean {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .head()
            .build()
        return try {
            val call = client.newCall(req)
            onCallCreated?.invoke(call)
            call.execute().use { resp ->
                MetaDpiBypassCoreEngine.isValidCdnProbeResponse(resp.request.url.host, resp.code)
            }
        } catch (ce: CancellationException) {
            throw ce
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
        return MetaDpiBypassCoreEngine.findHeaderTerminatorEnd(bytes)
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
            var lastActivityMs: Long = System.nanoTime() / 1_000_000L
            var closed: Boolean = false
        }

        private class SideAttachment(
            val pair: TunnelPair,
            val isClient: Boolean
        )

        private val lock = Any()
        private val running = AtomicBoolean(false)
        private val permanentlyShutdown = AtomicBoolean(false)
        private val pendingRegistrations = ConcurrentLinkedQueue<TunnelPair>()
        private val activeTunnelCount = AtomicInteger(0)
        private val closeAllFlag = AtomicBoolean(false)

        @Volatile
        private var selector: Selector? = null

        @Volatile
        private var relayThread: Thread? = null

        fun ensureStarted(): Boolean {
            if (permanentlyShutdown.get()) return false
            if (running.get() && selector?.isOpen == true) return true
            return synchronized(lock) {
                if (permanentlyShutdown.get()) return@synchronized false
                val existing = selector
                if (running.get() && existing != null && existing.isOpen) return@synchronized true
                val sel = Selector.open()
                try {
                    selector = sel
                    running.set(true)
                    val t = Thread({ runSelectorLoop(sel) }, "meta-dpi-relay").apply {
                        isDaemon = true
                    }
                    relayThread = t
                    t.start()
                    true
                } catch (t: Throwable) {
                    running.set(false)
                    if (selector === sel) {
                        selector = null
                        relayThread = null
                    }
                    runCatching { sel.close() }
                    throw t
                }
            }
        }

        fun registerTunnel(clientCh: SocketChannel, upstreamCh: SocketChannel): Boolean {
            if (permanentlyShutdown.get()) return false
            if (activeTunnelCount.get() >= MAX_ACTIVE_TUNNELS) return false
            val selToWake = synchronized(lock) {
                if (permanentlyShutdown.get()) return@synchronized null
                if (activeTunnelCount.get() >= MAX_ACTIVE_TUNNELS) return@synchronized null
                var sel = selector
                if (!running.get() || sel == null || !sel.isOpen) {
                    if (!ensureStarted()) return@synchronized null
                    sel = selector
                }
                if (permanentlyShutdown.get() || !running.get() || sel == null || !sel.isOpen) {
                    return@synchronized null
                }
                activeTunnelCount.incrementAndGet()
                pendingRegistrations.add(TunnelPair(clientCh, upstreamCh))
                sel
            } ?: return false
            selToWake.wakeup()
            return true
        }

        fun closeAllTunnels() {
            closeAllFlag.set(true)
            selector?.wakeup()
        }

        fun shutdown() {
            closeAllFlag.set(true)
            val sel = synchronized(lock) {
                permanentlyShutdown.set(true)
                running.set(false)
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
                            } else if (nowMs - p.lastActivityMs >= IDLE_TUNNEL_TIMEOUT_MS) {
                                closePair(p)
                                pairIter.remove()
                            }
                        }
                    }
                }
            } finally {
                val drainedPending = ArrayList<TunnelPair>()
                synchronized(lock) {
                    if (selector === sel) {
                        running.set(false)
                        selector = null
                        relayThread = null
                    }
                    if (!running.get() || permanentlyShutdown.get()) {
                        while (true) {
                            val p = pendingRegistrations.poll() ?: break
                            drainedPending.add(p)
                        }
                    }
                }
                for (p in activePairs) {
                    closePair(p)
                }
                activePairs.clear()
                for (p in drainedPending) {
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
            pair.lastActivityMs = nowMs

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
                val written = dstCh.write(pending)
                if (written > 0) {
                    pair.lastActivityMs = System.nanoTime() / 1_000_000L
                }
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
            activeTunnelCount.decrementAndGet().let { if (it < 0) activeTunnelCount.set(0) }
            pair.pendingToClient = null
            pair.pendingToUpstream = null
            runCatching { pair.clientKey?.cancel() }
            runCatching { pair.upstreamKey?.cancel() }
            runCatching { pair.clientCh.close() }
            runCatching { pair.upstreamCh.close() }
        }
    }

    companion object {
        private const val MAX_ACTIVE_TUNNELS: Int = 128
        private const val IDLE_TUNNEL_TIMEOUT_MS: Long = 300_000L

        private data class GeneralInternetProbeSpec(
            val url: String,
            val expectedCode: Int,
            val requiredBodyToken: String? = null
        )

        private val CHINA_SAFE_PROBE_SPECS: List<GeneralInternetProbeSpec> = listOf(
            GeneralInternetProbeSpec(
                url = "https://connectivitycheck.platform.hicloud.com/generate_204",
                expectedCode = 204
            ),
            GeneralInternetProbeSpec(
                url = "https://connect.rom.miui.com/generate_204",
                expectedCode = 204
            ),
            GeneralInternetProbeSpec(
                url = "https://captive.apple.com/hotspot-detect.html",
                expectedCode = 200,
                requiredBodyToken = "Success"
            )
        )

        private const val GENERAL_INTERNET_PROBE_TIMEOUT_MS: Long = 2_500L
        private const val RUNTIME_AUTO_ENABLE_COOLDOWN_MS: Long = MetaDpiBypassCoreEngine.RUNTIME_AUTO_ENABLE_COOLDOWN_MS
        private const val RUNTIME_AUTO_ENABLE_MESSAGE: String = "ISP block detected · Auto-enabled ISP Bypass"
        private const val MAX_CONNECT_HEADER_BYTES: Int = 8192
        private const val HANDSHAKE_READ_TIMEOUT_MS: Int = 10_000
        private const val UPSTREAM_FAST_CONNECT_TIMEOUT_MS: Int = 2_200
        private const val UPSTREAM_CONNECT_TIMEOUT_MS: Int = 5_000
        private const val RELAY_BUFFER_BYTES: Int = 65_536
        private const val SOCKET_BUFFER_BYTES: Int = 131_072
        private const val HALF_CLOSE_DRAIN_TIMEOUT_MS: Long = 5_000L
        private const val SELECTOR_SWEEP_INTERVAL_MS: Long = 1_000L
        private const val IP_COOLDOWN_MS: Long = MetaDpiBypassCoreEngine.IP_COOLDOWN_MS
        private const val SEGMENT_FLUSH_GAP_MS: Long = 2L
        private const val MAX_MULTI_FRAG_JITTER_MS: Long = 5L
        private const val WEBVIEW_CLEAR_FALLBACK_TIMEOUT_MS: Long = 400L
        private val EMPTY_BYTES: ByteArray = ByteArray(0)
        private val CONNECT_OK_RESPONSE: ByteArray =
            "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)

        fun isValidNhentaiProbeBody(body: String): Boolean {
            return MetaDpiBypassCoreEngine.isValidNhentaiProbeBody(body)
        }

        fun parseConnectTarget(rawHeader: String): Pair<String, Int>? {
            return MetaDpiBypassCoreEngine.parseConnectTarget(rawHeader)
        }

        fun performUpstreamHttpConnect(
            input: InputStream,
            output: OutputStream,
            proxy: CustomUpstreamProxyConfig,
            targetHost: String,
            targetPort: Int
        ): ByteArray {
            val authority = MetaDpiBypassCoreEngine.formatUpstreamHttpConnectAuthority(targetHost, targetPort)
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
            while (headerBuf.size() < MAX_CONNECT_HEADER_BYTES) {
                val toRead = minOf(chunk.size, MAX_CONNECT_HEADER_BYTES - headerBuf.size())
                val n = input.read(chunk, 0, toRead)
                if (n <= 0) throw EOFException("Upstream HTTP proxy closed during CONNECT")
                headerBuf.write(chunk, 0, n)
                val bytes = headerBuf.toByteArray()
                val headerEnd = MetaDpiBypassCoreEngine.findHeaderTerminatorEnd(bytes)
                if (headerEnd > 0) {
                    val headerText = String(bytes, 0, headerEnd, Charsets.ISO_8859_1)
                    val code = MetaDpiBypassCoreEngine.parseHttpConnectStatusCode(headerText)
                    if (!MetaDpiBypassCoreEngine.isSuccessfulHttpConnectStatus(code)) {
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
