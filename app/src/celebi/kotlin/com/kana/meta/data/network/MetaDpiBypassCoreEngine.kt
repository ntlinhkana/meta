package com.kana.meta.data.network

import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.scalacore.network.NetworkFacade

object MetaDpiBypassCoreEngine {
    const val FAILURE_BURST_COALESCE_MS: Long = 250L
    const val SELF_HEAL_FAILURE_THRESHOLD: Int = 3
    const val SELF_HEAL_COOLDOWN_MS: Long = 60_000L
    const val RUNTIME_AUTO_ENABLE_COOLDOWN_MS: Long = 10L * 60L * 1000L
    const val IP_COOLDOWN_MS: Long = 120_000L
    const val FAST_PASS_BURST_THRESHOLD_MS: Long = 800L

    fun isValidNhentaiProbeBody(body: String): Boolean =
        NetworkFacade.isValidNhentaiProbeBody(body)

    fun isValidCdnProbeResponse(
        finalHost: String?,
        statusCode: Int,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.isValidCdnProbeResponse(
        finalHost,
        statusCode,
        configuredMirror,
        UrlUtils.ORIGINAL_HOST
    )

    fun isValidGeneralInternetProbeResponse(
        statusCode: Int,
        expectedCode: Int,
        requiredBodyToken: String?,
        bodyText: String?
    ): Boolean = NetworkFacade.isValidGeneralInternetProbeResponse(
        statusCode,
        expectedCode,
        requiredBodyToken,
        bodyText
    )

    fun parseConnectTarget(rawHeader: String): Pair<String, Int>? {
        val dto = NetworkFacade.parseConnectTarget(rawHeader) ?: return null
        return dto.host to dto.port
    }

    fun findHeaderTerminatorEnd(bytes: ByteArray, length: Int = bytes.size): Int =
        NetworkFacade.findHttpHeaderTerminatorEnd(bytes, length)

    fun parseHttpConnectStatusCode(headerText: String): Int =
        NetworkFacade.parseHttpConnectStatusCode(headerText)

    fun isSuccessfulHttpConnectStatus(statusCode: Int): Boolean =
        NetworkFacade.isSuccessfulHttpConnectStatus(statusCode)

    fun formatUpstreamHttpConnectAuthority(targetHost: String, targetPort: Int): String =
        NetworkFacade.formatUpstreamHttpConnectAuthority(targetHost, targetPort)

    fun shouldSelectLocalProxyForOkHttp(
        host: String?,
        customProxyActive: Boolean,
        bypassActive: Boolean,
        effectiveMode: IspBypassMode,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.shouldSelectLocalProxyForOkHttp(
        host,
        customProxyActive,
        bypassActive,
        effectiveMode.storageKey,
        configuredMirror,
        UrlUtils.ORIGINAL_HOST
    )

    fun isAllowedConnectTunnelRequest(
        targetHost: String,
        targetPort: Int,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.isAllowedConnectTunnelRequest(
        targetHost,
        targetPort,
        configuredMirror,
        UrlUtils.ORIGINAL_HOST
    )

    fun shouldApplyTunnelDpiDesync(
        drainingDirect: Boolean,
        activeMode: IspBypassMode,
        targetHost: String,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.shouldApplyTunnelDpiDesync(
        drainingDirect,
        activeMode.storageKey,
        targetHost,
        configuredMirror,
        UrlUtils.ORIGINAL_HOST
    )

    fun isOffSiteRedirectHijack(
        originalHost: String?,
        finalHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean = NetworkFacade.isOffSiteRedirectHijack(
        originalHost,
        finalHost,
        configuredMirror,
        UrlUtils.ORIGINAL_HOST
    )

    fun isQualifyingTransportFailureMessage(message: String?): Boolean =
        NetworkFacade.isQualifyingTransportErrorMessage(message)

    fun isQualifyingRuntimeBlockMessage(message: String?): Boolean =
        NetworkFacade.isQualifyingRuntimeBlockErrorMessage(message)

    fun evaluateCircuitSuccess(
        host: String,
        configuredMirror: String,
        consecutiveFailures: Int
    ): DpiCircuitSuccessDecision {
        val dto = NetworkFacade.evaluateCircuitSuccessCore(
            host,
            configuredMirror,
            UrlUtils.ORIGINAL_HOST,
            consecutiveFailures
        )
        return DpiCircuitSuccessDecision(
            shouldResetFailures = dto.shouldResetFailures,
            nextConsecutiveFailures = dto.nextConsecutiveFailures
        )
    }

    fun evaluateCircuitFailure(
        callCanceled: Boolean,
        isApiOrHttpStatusError: Boolean,
        isInterruptedNonTimeout: Boolean,
        isOnline: Boolean,
        isVpnActive: Boolean,
        isCustomProxyActive: Boolean,
        host: String,
        configuredMirror: String,
        isQualifyingFailure: Boolean,
        ispBypassEnabled: Boolean,
        isBypassEffectivelyActive: Boolean,
        isProbeBenchmarkRunning: Boolean,
        isSelfHealingInFlight: Boolean,
        nowElapsedMs: Long,
        consecutiveFailures: Int,
        lastFailureWaveElapsedMs: Long,
        lastSelfHealElapsedMs: Long,
        failureBurstCoalesceMs: Long = FAILURE_BURST_COALESCE_MS,
        selfHealFailureThreshold: Int = SELF_HEAL_FAILURE_THRESHOLD,
        selfHealCooldownMs: Long = SELF_HEAL_COOLDOWN_MS
    ): DpiCircuitFailureDecision {
        val dto = NetworkFacade.evaluateCircuitFailureCore(
            callCanceled,
            isApiOrHttpStatusError,
            isInterruptedNonTimeout,
            isOnline,
            isVpnActive,
            isCustomProxyActive,
            host,
            configuredMirror,
            UrlUtils.ORIGINAL_HOST,
            isQualifyingFailure,
            ispBypassEnabled,
            isBypassEffectivelyActive,
            isProbeBenchmarkRunning,
            isSelfHealingInFlight,
            nowElapsedMs,
            consecutiveFailures,
            lastFailureWaveElapsedMs,
            lastSelfHealElapsedMs,
            failureBurstCoalesceMs,
            selfHealFailureThreshold,
            selfHealCooldownMs
        )
        val action = when (dto.actionOrd) {
            1 -> DpiCircuitFailureAction.MAYBE_AUTO_ENABLE
            2 -> DpiCircuitFailureAction.RECORD_FAILURE
            3 -> DpiCircuitFailureAction.TRIGGER_SELF_HEAL
            else -> DpiCircuitFailureAction.IGNORE
        }
        return DpiCircuitFailureDecision(
            action = action,
            nextConsecutiveFailures = dto.nextConsecutiveFailures,
            nextLastFailureWaveElapsedMs = dto.nextLastFailureWaveElapsedMs,
            nextLastSelfHealElapsedMs = dto.nextLastSelfHealElapsedMs
        )
    }

    fun isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean =
        NetworkFacade.isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs, nowElapsedMs)

    fun shouldEarlyStopProbe(step: IspBypassProbeStep): Boolean =
        NetworkFacade.shouldStopProbeEarly(step.succeeded, step.cdnPassed, step.warmBurstMs)

    fun selectBestProbeStep(steps: List<IspBypassProbeStep>): IspBypassProbeStep? {
        val n = steps.size
        if (n == 0) return null
        val modes = IntArray(n)
        val succeeded = BooleanArray(n)
        val cdnPassed = BooleanArray(n)
        val latencyMs = LongArray(n)
        val warmBurstMs = LongArray(n)
        for (i in 0 until n) {
            val s = steps[i]
            modes[i] = s.mode.storageKey
            succeeded[i] = s.succeeded
            cdnPassed[i] = s.cdnPassed
            latencyMs[i] = s.latencyMs
            warmBurstMs[i] = s.warmBurstMs
        }
        val dto = NetworkFacade.selectProbeWinner(
            modes,
            succeeded,
            cdnPassed,
            latencyMs,
            warmBurstMs,
            false,
            UrlUtils.ORIGINAL_HOST
        )
        val idx = dto.winnerIndex
        return if (idx in 0 until n) steps[idx] else null
    }

    fun formatProbeSummary(
        winner: IspBypassProbeStep?,
        targetCellular: Boolean,
        baseHost: String
    ): String = NetworkFacade.formatProbeSummary(
        winner != null,
        winner?.mode?.storageKey ?: 0,
        winner?.cdnPassed ?: false,
        winner?.latencyMs ?: 0L,
        winner?.warmBurstMs ?: 0L,
        targetCellular,
        baseHost
    )

    fun shouldNotifyAutoSwitchedStrategy(
        probeSucceeded: Boolean,
        selectedMode: IspBypassMode?,
        previousEffectiveMode: IspBypassMode
    ): Boolean = NetworkFacade.shouldNotifyAutoSwitchedStrategy(
        probeSucceeded,
        selectedMode != null,
        selectedMode?.storageKey ?: -1,
        previousEffectiveMode.storageKey
    )

    fun orderUpstreamCandidateIndices(
        hostAddresses: List<String>,
        cooldownUntilMs: List<Long>,
        nowMs: Long
    ): IntArray {
        val count = minOf(hostAddresses.size, cooldownUntilMs.size)
        if (count == 0) return IntArray(0)
        val hosts = Array(count) { hostAddresses[it] }
        val cools = LongArray(count) { cooldownUntilMs[it] }
        return NetworkFacade.orderUpstreamCandidateIndices(hosts, cools, nowMs)
    }

    fun buildRoutingKey(
        prefEnabled: Boolean,
        vpnActive: Boolean,
        effectiveMode: IspBypassMode,
        port: Int,
        isCellular: Boolean,
        customProxyActive: Boolean,
        customProxyRedactedSummary: String,
        usernameHash: Int,
        passwordHash: Int
    ): String = NetworkFacade.buildRoutingKey(
        prefEnabled,
        vpnActive,
        effectiveMode.storageKey,
        port,
        isCellular,
        customProxyActive,
        customProxyRedactedSummary,
        usernameHash,
        passwordHash
    )
}
