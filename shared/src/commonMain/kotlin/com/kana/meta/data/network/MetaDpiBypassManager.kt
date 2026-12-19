package com.kana.meta.data.network

import androidx.compose.runtime.Immutable
import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UriParser
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.prefs.MetaSettingsSnapshot
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.platform.DpiRelayHandler
import com.kana.meta.platform.HttpProxyConfig
import com.kana.meta.platform.NetworkErrorKind
import com.kana.meta.platform.PlatformDpiRelay
import com.kana.meta.platform.PlatformHttpEngineFactory
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformUserAgent
import com.kana.meta.platform.PlatformWebViewProxy
import com.kana.meta.platform.TransportKind
import com.kana.meta.platform.classifyPlatformNetworkError
import com.kana.meta.platform.withLock
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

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
    val isTestingCustomProxy: Boolean = false
)

class MetaDpiBypassManager(
    private val settingsStore: SettingsStore,
    private val isOnlineSupplier: () -> Boolean = { true },
    private val isVpnActiveSupplier: () -> Boolean = { false },
    private val hasGlobalIpv6Supplier: () -> Boolean = { false },
    private val isIpv6OnlySupplier: () -> Boolean = { false },
    initialIsCellular: Boolean = false,
    private val onRoutingChanged: (HttpProxyConfig?) -> Unit = {},
    private val onAutoSwitchedStrategy: ((IspBypassMode) -> Unit)? = null,
    private val networkFingerprintSupplier: () -> String = { "default" },
    private val onRuntimeAutoEnabled: ((String) -> Unit)? = null
) {
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = PlatformLock()
    private val benchmarkLock = PlatformLock()
    private val onboardingStateLock = PlatformLock()
    private val failureStateLock = PlatformLock()

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var activeOnlineCellular: Boolean = initialIsCellular

    @Volatile
    private var lastAppliedWebViewPort: Int = -1

    @Volatile
    private var webViewSyncGen: Long = 0L

    @Volatile
    private var lastAppliedRoutingKey: String? = null

    private var activeTestDeferred: Deferred<IspBypassProbeResult>? = null

    @Volatile
    private var isTestingCustomProxyFlag: Boolean = false

    @Volatile
    private var onboardingProbeInFlight: Boolean = false

    @Volatile
    private var onboardingManualOverrideGen: Long = 0L

    @Volatile
    private var runtimeAutoEnableInFlight: Boolean = false

    @Volatile
    private var selfHealingInFlight: Boolean = false

    private val failedIpCooldownUntilMs = HashMap<String, Long>()
    private var consecutiveTransportFailures: Int = 0
    private var lastFailureWaveElapsedMs: Long = 0L
    private var lastSelfHealElapsedMs: Long = 0L
    private val runtimeAutoEnableCooldownByFingerprint = HashMap<String, Long>()

    private fun isProbeBenchmarkRunning(): Boolean {
        return benchmarkLock.withLock { activeTestDeferred?.isActive == true }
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

    val dohDns: MetaDohDns = MetaDohDns(
        isEnabledProvider = { isBypassEffectivelyActive() && !isCustomProxyEffectivelyActive() },
        dohProviderSupplier = { settingsStore.current.dohProvider },
        isOnlineSupplier = isOnlineSupplier,
        hasGlobalIpv6Supplier = hasGlobalIpv6Supplier,
        isIpv6OnlySupplier = isIpv6OnlySupplier
    )

    private val relayHandler = object : DpiRelayHandler {
        override fun resolveMode(targetHost: String): IspBypassMode {
            return settingsStore.current.effectiveBypassModeFor(activeOnlineCellular)
        }

        override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig? {
            return settingsStore.current.customProxyConfig.takeIf { it.isConfiguredAndValid(localPort) }
        }

        override fun isBypassActive(): Boolean = isBypassEffectivelyActive()

        override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> {
            return dohDns.resolveOrderedBlocking(targetHost, forceDoh = forceDoh)
        }

        override fun shouldApplyDesync(targetHost: String): Boolean {
            return IspBypassPolicy.shouldApplyDpiDesync(targetHost, UrlUtils.baseHost())
        }

        override fun isAllowedHost(targetHost: String): Boolean {
            return IspBypassPolicy.isAllowedProxyTargetHost(targetHost, UrlUtils.baseHost())
        }

        override fun isIpOnCooldown(ip: String): Boolean {
            val now = PlatformTime.elapsedRealtimeMillis()
            val until = failureStateLock.withLock { failedIpCooldownUntilMs[ip] ?: 0L }
            return until > now
        }

        override fun onUpstreamIpFailed(ip: String) {
            failureStateLock.withLock {
                failedIpCooldownUntilMs[ip] = PlatformTime.elapsedRealtimeMillis() + IP_COOLDOWN_MS
            }
        }

        override fun onUpstreamIpSucceeded(ip: String) {
            failureStateLock.withLock {
                failedIpCooldownUntilMs.remove(ip)
            }
        }

        override fun onRelayStoppedUnexpectedly() {
            val snap = settingsStore.current
            if (isBypassEffectivelyActive(snap) || snap.customProxyConfig.isConfiguredAndValid(0)) {
                MetaLog.w("Loopback DPI relay exited unexpectedly; restarting gateway.")
                applyCurrentSettingsAsync()
            }
        }
    }

    private val dpiRelay = PlatformDpiRelay(relayHandler)

    fun isBypassEffectivelyActive(snap: MetaSettingsSnapshot = settingsStore.current): Boolean {
        return snap.ispBypassEnabled && !isVpnActiveSupplier()
    }

    fun isCustomProxyEffectivelyActive(snap: MetaSettingsSnapshot = settingsStore.current): Boolean {
        return snap.customProxyConfig.isConfiguredAndValid(activePort)
    }

    fun currentHttpProxyConfig(): HttpProxyConfig? {
        val snap = settingsStore.current
        val bypassActive = isBypassEffectivelyActive(snap)
        val customActive = isCustomProxyEffectivelyActive(snap)
        val port = activePort
        return if ((bypassActive || customActive) && port > 0) {
            HttpProxyConfig("127.0.0.1", port)
        } else {
            null
        }
    }

    fun closeActiveTunnels() {
        dpiRelay.closeAllTunnels()
    }

    fun ensureRelayHealthyOnForegroundResume() {
        managerScope.launch {
            val snap = settingsStore.current
            val needed = isBypassEffectivelyActive(snap) || snap.customProxyConfig.isConfiguredAndValid(activePort)
            if (needed && !dpiRelay.isListeningHealthy()) {
                MetaLog.w("Loopback DPI relay socket reclaimed during background suspension; rebinding.")
                applyCurrentSettings()
            }
        }
    }

    fun applyCurrentSettingsAsync(onApplied: (() -> Unit)? = null) {
        managerScope.launch {
            applyCurrentSettings()
            onApplied?.invoke()
        }
    }

    fun onDohProviderChangedAsync() {
        managerScope.launch {
            onDohProviderChanged()
        }
    }

    fun onVpnStateChanged(vpnActive: Boolean) {
        failureStateLock.withLock {
            consecutiveTransportFailures = 0
            failedIpCooldownUntilMs.clear()
        }
        dohDns.resetPreferredIpFamily()
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        applyCurrentSettingsAsync()
        MetaLog.i("External VPN state changed: active=$vpnActive")
    }

    fun applyCurrentSettings() {
        var notifyRoutingConfig: Pair<Boolean, HttpProxyConfig?> = false to null
        lifecycleLock.withLock {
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
                port = dpiRelay.start()
                activePort = port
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
                activePort = 0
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
                        customProxySummary = customProxyCfg.redactedSummary()
                    )
                }
            }
            val customSig = "$customProxyActive|${customProxyCfg.redactedSummary()}|${customProxyCfg.username.hashCode()}|${customProxyCfg.password.hashCode()}"
            val nextKey = "$prefEnabled|$vpnActive|${effective.storageKey}|$port|$isCell|$customSig"
            val changed = lastAppliedRoutingKey != nextKey
            lastAppliedRoutingKey = nextKey
            if (changed) {
                val cfg = if (port > 0) HttpProxyConfig("127.0.0.1", port) else null
                notifyRoutingConfig = true to cfg
            }
        }
        if (notifyRoutingConfig.first) {
            dpiRelay.closeAllTunnels()
            onRoutingChanged(notifyRoutingConfig.second)
        }
    }

    private fun stopProxyIfInactive() {
        lifecycleLock.withLock {
            if (!isBypassEffectivelyActive() && !isCustomProxyEffectivelyActive()) {
                dpiRelay.stop()
                activePort = 0
            }
        }
    }

    fun onOnlineTransportSwitched(newTransport: TransportKind) {
        if (newTransport == TransportKind.OFFLINE) return
        val nextCellular = newTransport == TransportKind.CELLULAR
        var proxyToNotify: HttpProxyConfig? = null
        val changed = lifecycleLock.withLock {
            if (activeOnlineCellular == nextCellular) {
                proxyToNotify = null
                false
            } else {
                activeOnlineCellular = nextCellular
                val snap = settingsStore.current
                val effective = snap.effectiveBypassModeFor(nextCellular)
                val customProxyCfg = snap.customProxyConfig
                val customProxyActive = customProxyCfg.isConfiguredAndValid(activePort)
                val customSig = "$customProxyActive|${customProxyCfg.redactedSummary()}|${customProxyCfg.username.hashCode()}|${customProxyCfg.password.hashCode()}"
                lastAppliedRoutingKey = "${snap.ispBypassEnabled}|${isVpnActiveSupplier()}|${effective.storageKey}|$activePort|$nextCellular|$customSig"
                _runtimeStatus.update {
                    it.copy(
                        activeProfileCellular = nextCellular,
                        effectiveMode = effective
                    )
                }
                proxyToNotify = if (activePort > 0) HttpProxyConfig("127.0.0.1", activePort) else null
                true
            }
        }
        if (changed) {
            failureStateLock.withLock {
                consecutiveTransportFailures = 0
                failedIpCooldownUntilMs.clear()
            }
            dohDns.resetPreferredIpFamily()
            dohDns.clearCache()
            dohDns.evictBootstrapConnections()
            dpiRelay.closeAllTunnels()
            onRoutingChanged(proxyToNotify)
            MetaLog.i("Switched ISP Bypass profile to ${if (nextCellular) "Cellular" else "Wi-Fi"} (port=$activePort)")
        }
    }

    fun onDohProviderChanged() {
        failureStateLock.withLock {
            consecutiveTransportFailures = 0
            failedIpCooldownUntilMs.clear()
        }
        dohDns.clearCache()
        dohDns.evictBootstrapConnections()
        dpiRelay.closeAllTunnels()
        onRoutingChanged(currentHttpProxyConfig())
    }

    fun onProtectedTransportSuccess(host: String) {
        if (!IspBypassPolicy.shouldRouteThroughLoopbackGateway(host, UrlUtils.baseHost())) return
        failureStateLock.withLock {
            if (consecutiveTransportFailures != 0) {
                consecutiveTransportFailures = 0
            }
        }
    }

    fun onProtectedTransportFailure(
        host: String,
        error: Throwable,
        userAgent: String,
        callCanceled: Boolean
    ) {
        if (callCanceled) return
        if (error is MetaApiException || error is NhentaiApi.HttpStatusException) return
        if (!isOnlineSupplier() || isVpnActiveSupplier()) return
        val snap = settingsStore.current
        if (isCustomProxyEffectivelyActive(snap)) return
        if (!IspBypassPolicy.shouldRouteThroughLoopbackGateway(host, UrlUtils.baseHost())) return
        if (!isQualifyingRuntimeBlockError(error)) return
        if (!snap.ispBypassEnabled) {
            maybeAutoEnableOnRuntimeBlock(error, userAgent)
            return
        }
        if (!isBypassEffectivelyActive(snap)) return
        if (isProbeBenchmarkRunning() || selfHealingInFlight) return

        val shouldHeal = failureStateLock.withLock {
            val nowElapsed = PlatformTime.elapsedRealtimeMillis()
            if (nowElapsed - lastFailureWaveElapsedMs < FAILURE_BURST_COALESCE_MS) {
                return@withLock false
            }
            lastFailureWaveElapsedMs = nowElapsed
            consecutiveTransportFailures += 1
            if (consecutiveTransportFailures < SELF_HEAL_FAILURE_THRESHOLD) {
                return@withLock false
            }
            if (lastSelfHealElapsedMs > 0L && nowElapsed - lastSelfHealElapsedMs < SELF_HEAL_COOLDOWN_MS) {
                return@withLock false
            }
            lastSelfHealElapsedMs = nowElapsed
            consecutiveTransportFailures = 0
            if (selfHealingInFlight) {
                false
            } else {
                selfHealingInFlight = true
                true
            }
        }
        if (shouldHeal) {
            triggerSelfHealingAsync(userAgent)
        }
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
            val kind = classifyPlatformNetworkError(cur)
            if (kind == NetworkErrorKind.DNS_FAILURE ||
                kind == NetworkErrorKind.TIMEOUT ||
                kind == NetworkErrorKind.TLS_ERROR ||
                kind == NetworkErrorKind.CONNECTION_RESET
            ) {
                return true
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("Off-site redirect detected", ignoreCase = true) ||
                msg.contains("Connection reset", ignoreCase = true) ||
                msg.contains("broken pipe", ignoreCase = true) ||
                msg.contains("CONNECT: 502", ignoreCase = true) ||
                msg.contains("502 Bad Gateway", ignoreCase = true) ||
                msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("Failed to connect", ignoreCase = true)
            ) {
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
        return onboardingStateLock.withLock {
            if (onboardingManualOverrideGen != expectedGen ||
                settingsStore.current.ispBypassUserExplicitOptOut
            ) {
                false
            } else {
                _onboardingProbeState.value = next
                true
            }
        }
    }

    fun startOnboardingAutoProbeIfNeeded(userAgent: String = PlatformUserAgent.current()) {
        val startGen = onboardingStateLock.withLock {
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
            if (onboardingProbeInFlight) return
            onboardingProbeInFlight = true
            onboardingManualOverrideGen
        }
        managerScope.launch {
            try {
                val cancelled = onboardingStateLock.withLock {
                    onboardingManualOverrideGen != startGen || settingsStore.current.ispBypassUserExplicitOptOut
                }
                if (cancelled) return@launch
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
                            detail = "${UrlUtils.baseHost()} is reachable directly — ISP Bypass not needed."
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
                val probeResult = runProbeBenchmarkSingleFlight(userAgent, targetCellular)
                val committed = onboardingStateLock.withLock {
                    if (onboardingManualOverrideGen != startGen ||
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
                                headline = "Could not reach ${UrlUtils.baseHost()}",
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
                onboardingStateLock.withLock { onboardingProbeInFlight = false }
            }
        }
    }

    fun setOnboardingManualToggle(enabled: Boolean, userAgent: String = PlatformUserAgent.current()) {
        val (myGen, shouldRunBenchmark) = onboardingStateLock.withLock {
            onboardingManualOverrideGen += 1L
            val gen = onboardingManualOverrideGen
            var benchmark = false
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
                    benchmark = isOnlineSupplier()
                }
            }
            gen to benchmark
        }
        applyCurrentSettingsAsync()
        if (!shouldRunBenchmark) return
        managerScope.launch {
            val targetCellular = activeOnlineCellular
            val probeResult = runProbeBenchmarkSingleFlight(userAgent, targetCellular)
            val committed = onboardingStateLock.withLock {
                if (onboardingManualOverrideGen != myGen ||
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

    fun maybeAutoEnableOnRuntimeBlock(error: Throwable, userAgent: String = PlatformUserAgent.current()) {
        if (!isOnlineSupplier() || isVpnActiveSupplier()) return
        val snap = settingsStore.current
        if (snap.ispBypassEnabled || snap.ispBypassUserExplicitOptOut || isCustomProxyEffectivelyActive(snap)) return
        if (isProbeBenchmarkRunning() || selfHealingInFlight) return
        if (!isQualifyingRuntimeBlockError(error)) return

        val fingerprint = networkFingerprintSupplier()
        val nowElapsed = PlatformTime.elapsedRealtimeMillis()
        val allowed = failureStateLock.withLock {
            val cooldownUntil = runtimeAutoEnableCooldownByFingerprint[fingerprint] ?: 0L
            if (cooldownUntil > nowElapsed || runtimeAutoEnableInFlight) {
                false
            } else {
                runtimeAutoEnableInFlight = true
                runtimeAutoEnableCooldownByFingerprint[fingerprint] = nowElapsed + RUNTIME_AUTO_ENABLE_COOLDOWN_MS
                true
            }
        }
        if (!allowed) return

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
                val probeResult = runProbeBenchmarkSingleFlight(userAgent, targetCellular)
                val committedInfo = onboardingStateLock.withLock {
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
                    onRuntimeAutoEnabled?.invoke(RUNTIME_AUTO_ENABLE_MESSAGE)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("Runtime ISP auto-enable probe ended with error: ${t.message}")
            } finally {
                failureStateLock.withLock { runtimeAutoEnableInFlight = false }
            }
        }
    }

    private suspend fun probeDirectSiteAccess(userAgent: String): Boolean = withContext(Dispatchers.IO) {
        val client = HttpClient(
            PlatformHttpEngineFactory.createProbeEngine(proxyConfig = null, timeoutMs = 4_000L, followRedirects = false)
        ) {
            expectSuccess = false
            followRedirects = false
        }
        try {
            executeVerifiedApiProbe(client, "${UrlUtils.apiBaseUrl()}config", userAgent).validNhentaiApi
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { client.close() }
        }
    }

    suspend fun probeChinaSafeGeneralInternet(): Boolean = withContext(Dispatchers.IO) {
        val client = HttpClient(
            PlatformHttpEngineFactory.createProbeEngine(
                proxyConfig = null,
                timeoutMs = GENERAL_INTERNET_PROBE_TIMEOUT_MS,
                followRedirects = false
            )
        ) {
            expectSuccess = false
            followRedirects = false
        }
        val winner = CompletableDeferred<Boolean>()
        val lock = PlatformLock()
        var remaining = CHINA_SAFE_PROBE_SPECS.size
        try {
            coroutineScope {
                val jobs = CHINA_SAFE_PROBE_SPECS.map { spec ->
                    launch(Dispatchers.IO) {
                        if (winner.isCompleted || !isActive) return@launch
                        val passed = try {
                            val resp = client.get(spec.url)
                            val token = spec.requiredBodyToken
                            if (token == null) {
                                resp.status.value == spec.expectedCode
                            } else {
                                val bodyText = readBoundedTextUtf8(resp, 4_096)
                                resp.status.value == spec.expectedCode && bodyText.contains(token)
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            false
                        }
                        if (passed) {
                            winner.complete(true)
                        } else {
                            val allDone = lock.withLock {
                                remaining -= 1
                                remaining <= 0
                            }
                            if (allDone) {
                                winner.complete(false)
                            }
                        }
                    }
                }
                val reached = try {
                    winner.await()
                } finally {
                    for (j in jobs) j.cancel()
                }
                reached
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { client.close() }
            }
        }
    }

    private fun triggerSelfHealingAsync(userAgent: String) {
        managerScope.launch {
            try {
                if (!isOnlineSupplier() || isVpnActiveSupplier() || !isBypassEffectivelyActive()) return@launch
                val targetCellular = activeOnlineCellular
                val snap = settingsStore.current
                val prevEffective = snap.effectiveBypassModeFor(targetCellular)
                val configured = snap.configuredBypassModeFor(targetCellular)

                MetaLog.w("ISP Bypass circuit breaker tripped (3+ transport waves); flushing pools & DoH cache")
                failureStateLock.withLock { failedIpCooldownUntilMs.clear() }
                dohDns.clearCache()
                dohDns.evictBootstrapConnections()
                dpiRelay.closeAllTunnels()
                onRoutingChanged(currentHttpProxyConfig())

                if (configured == IspBypassMode.AUTO && isOnlineSupplier() && !isVpnActiveSupplier()) {
                    val result = testAndAutoSelect(
                        userAgent = userAgent,
                        targetCellular = targetCellular,
                        preserveAutoConfiguredMode = true
                    )
                    val chosen = result.selectedMode
                    if (result.succeeded && chosen != null && chosen != prevEffective) {
                        onAutoSwitchedStrategy?.invoke(chosen)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MetaLog.w("ISP Bypass self-healing cycle ended with error: ${t.message}")
            } finally {
                failureStateLock.withLock { selfHealingInFlight = false }
            }
        }
    }

    fun launchTestCustomProxy(
        config: CustomUpstreamProxyConfig,
        userAgent: String = PlatformUserAgent.current(),
        onComplete: (Boolean, String) -> Unit
    ) {
        val validationErr = config.validationError(activePort)
        if (config.type == CustomProxyType.NONE) {
            onComplete(false, "Select HTTP or SOCKS5 first.")
            return
        }
        if (validationErr != null) {
            onComplete(false, validationErr)
            return
        }
        val started = lifecycleLock.withLock {
            if (isTestingCustomProxyFlag) false else {
                isTestingCustomProxyFlag = true
                true
            }
        }
        if (!started) return
        _runtimeStatus.update { it.copy(isTestingCustomProxy = true) }
        managerScope.launch {
            val probeHandler = object : DpiRelayHandler {
                override fun resolveMode(targetHost: String): IspBypassMode = IspBypassMode.DOH_ONLY
                override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig = config
                override fun isBypassActive(): Boolean = false
                override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> = emptyList()
                override fun shouldApplyDesync(targetHost: String): Boolean = false
                override fun isAllowedHost(targetHost: String): Boolean {
                    return IspBypassPolicy.isAllowedProxyTargetHost(targetHost, UrlUtils.baseHost())
                }
            }
            val probeRelay = PlatformDpiRelay(probeHandler)
            var probeClient: HttpClient? = null
            try {
                val probePort = probeRelay.start()
                if (probePort <= 0) {
                    onComplete(false, "Unable to start local proxy test relay.")
                    return@launch
                }
                probeClient = HttpClient(
                    PlatformHttpEngineFactory.createProbeEngine(
                        proxyConfig = HttpProxyConfig("127.0.0.1", probePort),
                        timeoutMs = 7_000L,
                        followRedirects = false
                    )
                ) {
                    expectSuccess = false
                    followRedirects = false
                }
                val startMs = PlatformTime.elapsedRealtimeMillis()
                val probe = executeVerifiedApiProbe(probeClient, "${UrlUtils.apiBaseUrl()}config", userAgent)
                val latencyMs = (PlatformTime.elapsedRealtimeMillis() - startMs).coerceAtLeast(1L)
                val ok = probe.validNhentaiApi
                val msg = if (ok) {
                    "Proxy OK (${config.redactedSummary()}) · $latencyMs ms"
                } else {
                    "Proxy reachable but API returned HTTP ${probe.statusCode} (${config.redactedSummary()})"
                }
                onComplete(ok, msg)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                val reason = e::class.simpleName ?: "Error"
                onComplete(false, "Proxy test failed (${config.redactedSummary()}): $reason")
            } finally {
                withContext(NonCancellable) {
                    runCatching { probeClient?.close() }
                    runCatching { probeRelay.stop() }
                    _runtimeStatus.update { it.copy(isTestingCustomProxy = false) }
                    lifecycleLock.withLock { isTestingCustomProxyFlag = false }
                }
            }
        }
    }

    fun launchTestAndAutoSelect(
        userAgent: String = PlatformUserAgent.current(),
        targetCellular: Boolean = activeOnlineCellular,
        onComplete: ((IspBypassProbeResult) -> Unit)? = null
    ) {
        if (isVpnActiveSupplier()) {
            onComplete?.invoke(
                IspBypassProbeResult(
                    succeeded = false,
                    selectedMode = null,
                    latencyMs = 0L,
                    summary = "External VPN active — disconnect VPN to benchmark ISP bypass.",
                    steps = emptyList()
                )
            )
            return
        }
        if (isProbeBenchmarkRunning()) return
        managerScope.launch {
            val res = testAndAutoSelect(
                userAgent = userAgent,
                targetCellular = targetCellular,
                preserveAutoConfiguredMode = false
            )
            onComplete?.invoke(res)
        }
    }

    suspend fun testAndAutoSelect(
        userAgent: String = PlatformUserAgent.current(),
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
        val res = runProbeBenchmarkSingleFlight(userAgent, targetCellular)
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
        val deferred = benchmarkLock.withLock {
            val existing = activeTestDeferred
            if (existing != null && existing.isActive) {
                existing
            } else {
                var selfRef: Deferred<IspBypassProbeResult>? = null
                val fresh = managerScope.async(start = CoroutineStart.LAZY) {
                    try {
                        runIsolatedProbeBenchmark(userAgent, targetCellular)
                    } finally {
                        benchmarkLock.withLock {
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
                    benchmarkLock.withLock {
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

        val probeModeLock = PlatformLock()
        var probeMode = IspBypassMode.TLS_RECORD_SPLIT

        val probeDns = MetaDohDns(
            isEnabledProvider = { true },
            dohProviderSupplier = { settingsStore.current.dohProvider },
            isOnlineSupplier = isOnlineSupplier,
            hasGlobalIpv6Supplier = hasGlobalIpv6Supplier
        )
        val probeCooldownLock = PlatformLock()
        val probeFailedIpCooldownUntilMs = HashMap<String, Long>()
        val probeHandler = object : DpiRelayHandler {
            override fun resolveMode(targetHost: String): IspBypassMode = probeModeLock.withLock { probeMode }
            override fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig? = null
            override fun isBypassActive(): Boolean = true
            override fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String> {
                return probeDns.resolveOrderedBlocking(targetHost, forceDoh = true)
            }
            override fun shouldApplyDesync(targetHost: String): Boolean {
                return IspBypassPolicy.shouldApplyDpiDesync(targetHost, UrlUtils.baseHost())
            }
            override fun isAllowedHost(targetHost: String): Boolean {
                return IspBypassPolicy.isAllowedProxyTargetHost(targetHost, UrlUtils.baseHost())
            }
            override fun isIpOnCooldown(ip: String): Boolean {
                val now = PlatformTime.elapsedRealtimeMillis()
                return probeCooldownLock.withLock {
                    val until = probeFailedIpCooldownUntilMs[ip] ?: return@withLock false
                    if (until > now) true else {
                        probeFailedIpCooldownUntilMs.remove(ip)
                        false
                    }
                }
            }
            override fun onUpstreamIpFailed(ip: String) {
                val until = PlatformTime.elapsedRealtimeMillis() + IP_COOLDOWN_MS
                probeCooldownLock.withLock { probeFailedIpCooldownUntilMs[ip] = until }
            }
            override fun onUpstreamIpSucceeded(ip: String) {
                probeCooldownLock.withLock { probeFailedIpCooldownUntilMs.remove(ip) }
            }
        }
        val probeRelay = PlatformDpiRelay(probeHandler)
        var bestFullPass: IspBypassProbeStep? = null
        var bestApiOnlyPass: IspBypassProbeStep? = null

        try {
            val probePort = probeRelay.start()
            val apiUrl = "${UrlUtils.apiBaseUrl()}config"
            val thumbUrl = "https://${UrlUtils.thumbHost()}/"
            val imageUrl = "https://${UrlUtils.imageHost()}/"

            for (candidateMode in IspBypassPolicy.AUTO_STRATEGY_ORDER) {
                currentCoroutineContext().ensureActive()
                probeModeLock.withLock { probeMode = candidateMode }
                val step = runThreeStageProbe(
                    mode = candidateMode,
                    apiUrl = apiUrl,
                    thumbUrl = thumbUrl,
                    imageUrl = imageUrl,
                    proxyPort = probePort,
                    userAgent = userAgent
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
            val resolvedProvider = DohProvider.fromEndpointUrl(probeDns.lastSuccessfulEndpointUrl)
                ?: settingsStore.current.dohProvider

            if (winner != null) {
                val summary = if (winner.cdnPassed) {
                    "$profileLabel: ${winner.mode.displayLabel} · API+CDN OK (${winner.warmBurstMs} ms warm)"
                } else {
                    "$profileLabel: ${winner.mode.displayLabel} · API OK (${winner.latencyMs} ms)"
                }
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
                    summary = "No bypass strategy reached ${UrlUtils.baseHost()} ($profileLabel). Try another DoH provider.",
                    steps = steps,
                    resolvedDohProvider = null
                )
            }
        } finally {
            withContext(NonCancellable) {
                runCatching { probeRelay.stop() }
                runCatching { probeDns.shutdown() }
                _runtimeStatus.update { it.copy(isTesting = false, probeStageLabel = null) }
            }
        }
    }

    private suspend fun runThreeStageProbe(
        mode: IspBypassMode,
        apiUrl: String,
        thumbUrl: String,
        imageUrl: String,
        proxyPort: Int,
        userAgent: String
    ): IspBypassProbeStep = coroutineScope {
        if (proxyPort <= 0) {
            return@coroutineScope IspBypassProbeStep(
                mode = mode,
                succeeded = false,
                statusCode = 0,
                latencyMs = 0L,
                detail = "Probe proxy bind failed"
            )
        }
        val client = HttpClient(
            PlatformHttpEngineFactory.createProbeEngine(
                proxyConfig = HttpProxyConfig("127.0.0.1", proxyPort),
                timeoutMs = 4_500L,
                followRedirects = false
            )
        ) {
            expectSuccess = false
            followRedirects = false
        }
        val startMs = PlatformTime.elapsedRealtimeMillis()
        try {
            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: DoH -> API...") }
            val apiProbe = executeVerifiedApiProbe(client, apiUrl, userAgent)
            val apiElapsedMs = (PlatformTime.elapsedRealtimeMillis() - startMs).coerceAtLeast(1L)
            if (!apiProbe.validNhentaiApi) {
                return@coroutineScope IspBypassProbeStep(
                    mode = mode,
                    succeeded = false,
                    statusCode = apiProbe.statusCode,
                    latencyMs = apiElapsedMs,
                    detail = if (apiProbe.statusCode == 200) "API body invalid" else "API HTTP ${apiProbe.statusCode}"
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: CDN...") }
            val cdnThumbDef = async(Dispatchers.IO) { executeCdnHeadProbe(client, thumbUrl, userAgent) }
            val cdnImageDef = async(Dispatchers.IO) { executeCdnHeadProbe(client, imageUrl, userAgent) }
            val cdnPassed = withTimeoutOrNull(5_000L) {
                cdnThumbDef.await() && cdnImageDef.await()
            } ?: run {
                cdnThumbDef.cancel()
                cdnImageDef.cancel()
                false
            }

            if (!cdnPassed) {
                return@coroutineScope IspBypassProbeStep(
                    mode = mode,
                    succeeded = true,
                    statusCode = apiProbe.statusCode,
                    latencyMs = apiElapsedMs,
                    detail = "API OK ($apiElapsedMs ms), CDN incomplete",
                    cdnPassed = false,
                    warmBurstMs = apiElapsedMs + 2_000L
                )
            }

            _runtimeStatus.update { it.copy(probeStageLabel = "Testing ${mode.shortLabel}: Warm burst...") }
            val burstStartMs = PlatformTime.elapsedRealtimeMillis()
            val b1 = async(Dispatchers.IO) { executeVerifiedApiProbe(client, apiUrl, userAgent).validNhentaiApi }
            val b2 = async(Dispatchers.IO) { executeCdnHeadProbe(client, thumbUrl, userAgent) }
            val b3 = async(Dispatchers.IO) { executeCdnHeadProbe(client, imageUrl, userAgent) }
            val burstOk = withTimeoutOrNull(5_000L) {
                b1.await() && b2.await() && b3.await()
            } ?: run {
                b1.cancel()
                b2.cancel()
                b3.cancel()
                false
            }
            val warmBurstMs = (PlatformTime.elapsedRealtimeMillis() - burstStartMs).coerceAtLeast(1L)

            IspBypassProbeStep(
                mode = mode,
                succeeded = true,
                statusCode = apiProbe.statusCode,
                latencyMs = apiElapsedMs,
                detail = if (burstOk) "API+CDN OK ($warmBurstMs ms warm)" else "API+CDN cold OK",
                cdnPassed = burstOk,
                warmBurstMs = if (burstOk) warmBurstMs else apiElapsedMs + 1_500L
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val elapsedMs = (PlatformTime.elapsedRealtimeMillis() - startMs).coerceAtLeast(1L)
            IspBypassProbeStep(
                mode = mode,
                succeeded = false,
                statusCode = 0,
                latencyMs = elapsedMs,
                detail = e::class.simpleName ?: "ProbeError"
            )
        } finally {
            runCatching { client.close() }
        }
    }

    private data class ApiProbeOutcome(
        val statusCode: Int,
        val validNhentaiApi: Boolean
    )

    private suspend fun executeVerifiedApiProbe(
        client: HttpClient,
        url: String,
        userAgent: String
    ): ApiProbeOutcome {
        val resp = client.get(url) {
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Accept, "application/json")
        }
        val code = resp.status.value
        val finalHost = UriParser.parse(resp.call.request.url.toString())?.host
        val hostOk = HostSecurityPolicy.isSiteHost(finalHost)
        val bodyText = runCatching { readBoundedTextUtf8(resp, 65_536) }.getOrDefault("")
        val valid = code == 200 && hostOk && isValidNhentaiProbeBody(bodyText)
        return ApiProbeOutcome(statusCode = code, validNhentaiApi = valid)
    }

    private suspend fun readBoundedTextUtf8(resp: HttpResponse, maxBytes: Int): String {
        val channel = resp.bodyAsChannel()
        val out = ByteArray(maxBytes)
        var filled = 0
        val scratch = ByteArray(4096)
        while (filled < maxBytes) {
            val n = channel.readAvailable(scratch, 0, minOf(scratch.size, maxBytes - filled))
            if (n < 0) break
            if (n > 0) {
                scratch.copyInto(out, filled, 0, n)
                filled += n
            }
        }
        return out.decodeToString(0, filled)
    }

    private suspend fun executeCdnHeadProbe(
        client: HttpClient,
        url: String,
        userAgent: String
    ): Boolean {
        return try {
            val resp = client.head(url) {
                header(HttpHeaders.UserAgent, userAgent)
            }
            val finalHost = UriParser.parse(resp.call.request.url.toString())?.host
            val code = resp.status.value
            HostSecurityPolicy.isSiteHost(finalHost) && code in 200..499 && code !in 300..399
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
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
        webViewSyncGen += 1L
        val gen = webViewSyncGen
        PlatformWebViewProxy.applyLoopbackProxyPort(port) { applied ->
            if (gen == webViewSyncGen) {
                _runtimeStatus.update { it.copy(webViewProxyApplied = applied && port > 0) }
            }
            if (port == 0) {
                onCleared?.invoke()
            }
        }
    }

    fun shutdown() {
        lifecycleLock.withLock {
            syncWebViewProxyOverride(0)
            dpiRelay.stop()
            activePort = 0
        }
        dohDns.shutdown()
        managerScope.cancel()
    }

    companion object {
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
        private const val RUNTIME_AUTO_ENABLE_COOLDOWN_MS: Long = 10L * 60L * 1000L
        private const val RUNTIME_AUTO_ENABLE_MESSAGE: String = "ISP block detected · Auto-enabled ISP Bypass"
        private const val IP_COOLDOWN_MS: Long = 120_000L
        private const val FAST_PASS_BURST_THRESHOLD_MS: Long = 800L
        private const val FAILURE_BURST_COALESCE_MS: Long = 250L
        private const val SELF_HEAL_FAILURE_THRESHOLD: Int = 3
        private const val SELF_HEAL_COOLDOWN_MS: Long = 60_000L

        fun isValidNhentaiProbeBody(body: String): Boolean {
            val trimmed = body.trimStart()
            if (!trimmed.startsWith("{")) return false
            return trimmed.contains("image_servers") || trimmed.contains("\"result\"")
        }
    }
}
