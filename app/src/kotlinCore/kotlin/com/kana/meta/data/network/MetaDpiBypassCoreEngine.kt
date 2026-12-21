package com.kana.meta.data.network

import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.util.UrlUtils

object MetaDpiBypassCoreEngine {
    const val FAILURE_BURST_COALESCE_MS: Long = 250L
    const val SELF_HEAL_FAILURE_THRESHOLD: Int = 3
    const val SELF_HEAL_COOLDOWN_MS: Long = 60_000L
    const val RUNTIME_AUTO_ENABLE_COOLDOWN_MS: Long = 10L * 60L * 1000L
    const val IP_COOLDOWN_MS: Long = 120_000L
    const val FAST_PASS_BURST_THRESHOLD_MS: Long = 800L

    fun isValidNhentaiProbeBody(body: String): Boolean {
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{")) return false
        return trimmed.contains("image_servers") || trimmed.contains("\"result\"")
    }

    fun isValidCdnProbeResponse(
        finalHost: String?,
        statusCode: Int,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        return HostSecurityPolicy.isSiteHost(finalHost, configuredMirror) &&
            statusCode in 200..499 &&
            statusCode !in 300..399
    }

    fun isValidGeneralInternetProbeResponse(
        statusCode: Int,
        expectedCode: Int,
        requiredBodyToken: String?,
        bodyText: String?
    ): Boolean {
        if (statusCode != expectedCode) return false
        if (requiredBodyToken == null) return true
        return bodyText?.contains(requiredBodyToken) == true
    }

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

    fun findHeaderTerminatorEnd(bytes: ByteArray, length: Int = bytes.size): Int {
        val effectiveLen = minOf(length, bytes.size)
        if (effectiveLen < 4) return -1
        for (i in 0..effectiveLen - 4) {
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

    fun parseHttpConnectStatusCode(headerText: String): Int {
        val firstLine = headerText.lineSequence().firstOrNull()?.trim().orEmpty()
        val statusParts = firstLine.split(' ').filter { it.isNotEmpty() }
        return statusParts.getOrNull(1)?.toIntOrNull() ?: 0
    }

    fun isSuccessfulHttpConnectStatus(statusCode: Int): Boolean = statusCode in 200..299

    fun formatUpstreamHttpConnectAuthority(targetHost: String, targetPort: Int): String {
        return if (targetHost.contains(':')) "[$targetHost]:$targetPort" else "$targetHost:$targetPort"
    }

    fun shouldSelectLocalProxyForOkHttp(
        host: String?,
        customProxyActive: Boolean,
        bypassActive: Boolean,
        effectiveMode: IspBypassMode,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        if (host.isNullOrBlank()) return false
        if (!customProxyActive && !bypassActive) return false
        if (!customProxyActive && effectiveMode == IspBypassMode.DOH_ONLY) return false
        return IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, configuredMirror)
    }

    fun isAllowedConnectTunnelRequest(
        targetHost: String,
        targetPort: Int,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        return (targetPort == 443 || targetPort == 80) &&
            IspBypassPolicy.isAllowedProxyTargetHost(targetHost, configuredMirror)
    }

    fun shouldApplyTunnelDpiDesync(
        drainingDirect: Boolean,
        activeMode: IspBypassMode,
        targetHost: String,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        return !drainingDirect &&
            activeMode != IspBypassMode.DOH_ONLY &&
            IspBypassPolicy.shouldApplyDpiDesync(targetHost, configuredMirror)
    }

    fun isOffSiteRedirectHijack(
        originalHost: String?,
        finalHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        return HostSecurityPolicy.isSiteHost(originalHost, configuredMirror) &&
            !HostSecurityPolicy.isSiteHost(finalHost, configuredMirror)
    }

    fun isQualifyingTransportFailureMessage(message: String?): Boolean {
        val msg = message.orEmpty()
        return msg.contains("CONNECT: 502", ignoreCase = true) ||
            msg.contains("Connection reset", ignoreCase = true) ||
            msg.contains("broken pipe", ignoreCase = true) ||
            msg.contains("Off-site redirect detected", ignoreCase = true)
    }

    fun isQualifyingRuntimeBlockMessage(message: String?): Boolean {
        val msg = message.orEmpty()
        return msg.contains("Off-site redirect detected", ignoreCase = true) ||
            msg.contains("Connection reset", ignoreCase = true) ||
            msg.contains("broken pipe", ignoreCase = true) ||
            msg.contains("CONNECT: 502", ignoreCase = true) ||
            msg.contains("Unable to resolve host", ignoreCase = true) ||
            msg.contains("Failed to connect", ignoreCase = true)
    }

    fun evaluateCircuitSuccess(
        host: String,
        configuredMirror: String,
        consecutiveFailures: Int
    ): DpiCircuitSuccessDecision {
        if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, configuredMirror)) {
            return DpiCircuitSuccessDecision(
                shouldResetFailures = false,
                nextConsecutiveFailures = consecutiveFailures
            )
        }
        return if (consecutiveFailures != 0) {
            DpiCircuitSuccessDecision(
                shouldResetFailures = true,
                nextConsecutiveFailures = 0
            )
        } else {
            DpiCircuitSuccessDecision(
                shouldResetFailures = false,
                nextConsecutiveFailures = 0
            )
        }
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
        val unchanged = DpiCircuitFailureDecision(
            action = DpiCircuitFailureAction.IGNORE,
            nextConsecutiveFailures = consecutiveFailures,
            nextLastFailureWaveElapsedMs = lastFailureWaveElapsedMs,
            nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
        )
        if (callCanceled || isApiOrHttpStatusError || isInterruptedNonTimeout) return unchanged
        if (!isOnline || isVpnActive || isCustomProxyActive) return unchanged
        if (!IspBypassPolicy.shouldRouteOkHttpThroughProxy(host, configuredMirror)) return unchanged
        if (!isQualifyingFailure) return unchanged
        if (!ispBypassEnabled) {
            return unchanged.copy(action = DpiCircuitFailureAction.MAYBE_AUTO_ENABLE)
        }
        if (!isBypassEffectivelyActive) return unchanged
        if (isProbeBenchmarkRunning || isSelfHealingInFlight) return unchanged

        if (nowElapsedMs - lastFailureWaveElapsedMs < failureBurstCoalesceMs) {
            return unchanged
        }

        val nextStreak = consecutiveFailures + 1
        if (nextStreak < selfHealFailureThreshold) {
            return DpiCircuitFailureDecision(
                action = DpiCircuitFailureAction.RECORD_FAILURE,
                nextConsecutiveFailures = nextStreak,
                nextLastFailureWaveElapsedMs = nowElapsedMs,
                nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
            )
        }

        if (lastSelfHealElapsedMs > 0L && nowElapsedMs - lastSelfHealElapsedMs < selfHealCooldownMs) {
            return DpiCircuitFailureDecision(
                action = DpiCircuitFailureAction.RECORD_FAILURE,
                nextConsecutiveFailures = nextStreak,
                nextLastFailureWaveElapsedMs = nowElapsedMs,
                nextLastSelfHealElapsedMs = lastSelfHealElapsedMs
            )
        }

        return DpiCircuitFailureDecision(
            action = DpiCircuitFailureAction.TRIGGER_SELF_HEAL,
            nextConsecutiveFailures = 0,
            nextLastFailureWaveElapsedMs = nowElapsedMs,
            nextLastSelfHealElapsedMs = nowElapsedMs
        )
    }

    fun isRuntimeAutoEnableCooldownElapsed(cooldownUntilMs: Long, nowElapsedMs: Long): Boolean {
        return cooldownUntilMs <= nowElapsedMs
    }

    fun shouldEarlyStopProbe(step: IspBypassProbeStep): Boolean {
        return step.succeeded && step.cdnPassed && step.warmBurstMs in 1L..FAST_PASS_BURST_THRESHOLD_MS
    }

    fun selectBestProbeStep(steps: List<IspBypassProbeStep>): IspBypassProbeStep? {
        var bestFullPass: IspBypassProbeStep? = null
        var bestApiOnlyPass: IspBypassProbeStep? = null
        for (step in steps) {
            if (!step.succeeded) continue
            if (step.cdnPassed) {
                val prev = bestFullPass
                if (prev == null || step.warmBurstMs < prev.warmBurstMs) {
                    bestFullPass = step
                }
            } else {
                val prev = bestApiOnlyPass
                if (prev == null || step.latencyMs < prev.latencyMs) {
                    bestApiOnlyPass = step
                }
            }
        }
        return bestFullPass ?: bestApiOnlyPass
    }

    fun formatProbeSummary(
        winner: IspBypassProbeStep?,
        targetCellular: Boolean,
        baseHost: String
    ): String {
        val profileLabel = if (targetCellular) "Cellular" else "Wi-Fi"
        return if (winner != null) {
            if (winner.cdnPassed) {
                "$profileLabel: ${winner.mode.displayLabel} · API+CDN OK (${winner.warmBurstMs} ms warm)"
            } else {
                "$profileLabel: ${winner.mode.displayLabel} · API OK (${winner.latencyMs} ms)"
            }
        } else {
            "No bypass strategy reached $baseHost ($profileLabel). Try another DoH provider."
        }
    }

    fun shouldNotifyAutoSwitchedStrategy(
        probeSucceeded: Boolean,
        selectedMode: IspBypassMode?,
        previousEffectiveMode: IspBypassMode
    ): Boolean {
        return probeSucceeded && selectedMode != null && selectedMode != previousEffectiveMode
    }

    fun orderUpstreamCandidateIndices(
        hostAddresses: List<String>,
        cooldownUntilMs: List<Long>,
        nowMs: Long
    ): IntArray {
        val count = minOf(hostAddresses.size, cooldownUntilMs.size)
        val healthy = ArrayList<Int>(count)
        val cooled = ArrayList<Int>(count)
        for (i in 0 until count) {
            val hostStr = hostAddresses[i]
            if (hostStr.isEmpty() || IspBypassPolicy.isLoopbackOrForbiddenTarget(hostStr)) continue
            if (cooldownUntilMs[i] > nowMs) {
                cooled.add(i)
            } else {
                healthy.add(i)
            }
        }
        val out = IntArray(healthy.size + cooled.size)
        var pos = 0
        for (idx in healthy) {
            out[pos++] = idx
        }
        for (idx in cooled) {
            out[pos++] = idx
        }
        return out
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
    ): String {
        val customSig = "$customProxyActive|$customProxyRedactedSummary|$usernameHash|$passwordHash"
        return "$prefEnabled|$vpnActive|${effectiveMode.storageKey}|$port|$isCellular|$customSig"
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
}
