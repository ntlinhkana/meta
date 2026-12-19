package com.kana.meta.platform

import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.TlsClientHelloDesync
import okio.ByteString.Companion.toByteString
import kotlin.random.Random

expect object PlatformSystemDns {
    fun resolve(hostname: String): List<String>
}

expect object PlatformWebViewProxy {
    fun applyLoopbackProxyPort(port: Int, onApplied: (Boolean) -> Unit)
}

interface DpiRelayHandler {
    fun resolveMode(targetHost: String): IspBypassMode
    fun activeCustomProxy(localPort: Int): CustomUpstreamProxyConfig?
    fun isBypassActive(): Boolean
    fun resolveTargetIps(targetHost: String, forceDoh: Boolean): List<String>
    fun shouldApplyDesync(targetHost: String): Boolean
    fun isAllowedHost(targetHost: String): Boolean
    fun isIpOnCooldown(ip: String): Boolean = false
    fun onUpstreamIpFailed(ip: String) {}
    fun onUpstreamIpSucceeded(ip: String) {}
    fun onRelayStoppedUnexpectedly() {}
    fun allowLoopbackTargetForTest(): Boolean = false
}

expect class PlatformDpiRelay(handler: DpiRelayHandler) {
    val boundPort: Int
    fun start(): Int
    fun isListeningHealthy(): Boolean
    fun closeAllTunnels()
    fun stop()
}

sealed interface DesyncAction {
    data class WriteSlice(val data: ByteArray, val offset: Int, val length: Int) : DesyncAction
    data class SleepMs(val durationMs: Int) : DesyncAction
    data class SendOob(val byteValue: Int) : DesyncAction
}

object DpiRelayProtocol {
    const val MAX_CONNECT_HEADER_BYTES: Int = 8192
    const val HANDSHAKE_READ_TIMEOUT_MS: Int = 10_000
    const val UPSTREAM_FAST_CONNECT_TIMEOUT_MS: Int = 2_200
    const val UPSTREAM_CONNECT_TIMEOUT_MS: Int = 5_000
    private const val SEGMENT_FLUSH_GAP_MS: Int = 2

    val CONNECT_OK_RESPONSE: ByteArray =
        "HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray()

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

    fun findHeaderTerminatorEnd(bytes: ByteArray, length: Int = bytes.size): Int {
        for (i in 0..(length - 4)) {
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

    fun buildUpstreamHttpConnectRequest(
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
            val rawCreds = "${proxy.username}:${proxy.password}".encodeToByteArray()
            val encoded = rawCreds.toByteString().base64()
            req.append("Proxy-Authorization: Basic ").append(encoded).append("\r\n")
        }
        req.append("\r\n")
        return req.toString().encodeToByteArray()
    }

    fun parseUpstreamHttpConnectStatus(headerText: String): Int {
        val firstLine = headerText.lineSequence().firstOrNull()?.trim().orEmpty()
        val parts = firstLine.split(' ').filter { it.isNotEmpty() }
        return parts.getOrNull(1)?.toIntOrNull() ?: 0
    }

    fun buildSocks5Greeting(hasCredentials: Boolean): ByteArray {
        return if (hasCredentials) {
            byteArrayOf(0x05, 0x02, 0x00, 0x02)
        } else {
            byteArrayOf(0x05, 0x01, 0x00)
        }
    }

    fun buildSocks5UserPassAuth(username: String, password: String): ByteArray? {
        val uBytes = username.encodeToByteArray()
        val pBytes = password.encodeToByteArray()
        if (uBytes.size > 255 || pBytes.size > 255) return null
        val authPacket = ByteArray(3 + uBytes.size + pBytes.size)
        authPacket[0] = 0x01
        authPacket[1] = uBytes.size.toByte()
        uBytes.copyInto(authPacket, destinationOffset = 2)
        authPacket[2 + uBytes.size] = pBytes.size.toByte()
        pBytes.copyInto(authPacket, destinationOffset = 3 + uBytes.size)
        return authPacket
    }

    fun buildSocks5DomainConnectRequest(targetHost: String, targetPort: Int): ByteArray? {
        val hostBytes = targetHost.encodeToByteArray()
        if (hostBytes.isEmpty() || hostBytes.size > 255) return null
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05
        req[1] = 0x01
        req[2] = 0x00
        req[3] = 0x03
        req[4] = hostBytes.size.toByte()
        hostBytes.copyInto(req, destinationOffset = 5)
        req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
        return req
    }

    fun planDesyncActions(
        buf: ByteArray,
        totalRead: Int,
        mode: IspBypassMode
    ): List<DesyncAction> {
        if (totalRead <= 0) return emptyList()
        val splitPos = TlsClientHelloDesync.computeSniSplitOffset(buf, totalRead)
        if (splitPos <= 5 || splitPos >= totalRead) {
            return listOf(DesyncAction.WriteSlice(buf, 0, totalRead))
        }
        return when (mode) {
            IspBypassMode.TLS_RECORD_SPLIT -> {
                val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(buf, totalRead, splitPos)
                if (splitRecords != null) {
                    listOf(
                        DesyncAction.WriteSlice(splitRecords.first, 0, splitRecords.first.size),
                        DesyncAction.SleepMs(SEGMENT_FLUSH_GAP_MS),
                        DesyncAction.WriteSlice(splitRecords.second, 0, splitRecords.second.size)
                    )
                } else {
                    listOf(
                        DesyncAction.WriteSlice(buf, 0, splitPos),
                        DesyncAction.SleepMs(SEGMENT_FLUSH_GAP_MS),
                        DesyncAction.WriteSlice(buf, splitPos, totalRead - splitPos)
                    )
                }
            }
            IspBypassMode.TCP_SNI_SPLIT -> {
                listOf(
                    DesyncAction.WriteSlice(buf, 0, 2),
                    DesyncAction.SleepMs(SEGMENT_FLUSH_GAP_MS),
                    DesyncAction.WriteSlice(buf, 2, splitPos - 2),
                    DesyncAction.SleepMs(SEGMENT_FLUSH_GAP_MS),
                    DesyncAction.WriteSlice(buf, splitPos, totalRead - splitPos)
                )
            }
            IspBypassMode.TLS_MULTI_FRAGMENT -> {
                buildMultiFragmentActions(buf, totalRead, splitPos)
            }
            IspBypassMode.OOB_DESYNC -> {
                listOf(
                    DesyncAction.WriteSlice(buf, 0, splitPos),
                    DesyncAction.SendOob(IspBypassPolicy.OOB_DUMMY_BYTE),
                    DesyncAction.SleepMs(SEGMENT_FLUSH_GAP_MS),
                    DesyncAction.WriteSlice(buf, splitPos, totalRead - splitPos)
                )
            }
            IspBypassMode.DOH_ONLY,
            IspBypassMode.AUTO -> {
                listOf(DesyncAction.WriteSlice(buf, 0, totalRead))
            }
        }
    }

    private fun buildMultiFragmentActions(
        buf: ByteArray,
        totalRead: Int,
        splitPos: Int
    ): List<DesyncAction> {
        val actions = ArrayList<DesyncAction>(24)
        val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(buf, totalRead, splitPos)
        val sniRange = TlsClientHelloDesync.findSniRange(buf, totalRead)
        if (splitRecords == null) {
            actions.add(DesyncAction.WriteSlice(buf, 0, 2))
            actions.add(DesyncAction.SleepMs(jitterMs()))
            actions.add(DesyncAction.WriteSlice(buf, 2, splitPos - 2))
            actions.add(DesyncAction.SleepMs(jitterMs()))
            actions.add(DesyncAction.WriteSlice(buf, splitPos, totalRead - splitPos))
            return actions
        }
        val rec1 = splitRecords.first
        val rec2 = splitRecords.second
        if (sniRange == null || sniRange.first < 5 || sniRange.first >= rec1.size) {
            actions.add(DesyncAction.WriteSlice(rec1, 0, rec1.size))
            actions.add(DesyncAction.SleepMs(jitterMs()))
            actions.add(DesyncAction.WriteSlice(rec2, 0, rec2.size))
            return actions
        }

        val sniStart1 = sniRange.first
        actions.add(DesyncAction.WriteSlice(rec1, 0, sniStart1))
        actions.add(DesyncAction.SleepMs(jitterMs()))

        var pos1 = sniStart1
        while (pos1 < rec1.size) {
            val step = Random.nextInt(3, 6)
            val len = minOf(step, rec1.size - pos1)
            actions.add(DesyncAction.WriteSlice(rec1, pos1, len))
            pos1 += len
            actions.add(DesyncAction.SleepMs(jitterMs()))
        }

        val headerLen2 = minOf(5, rec2.size)
        actions.add(DesyncAction.WriteSlice(rec2, 0, headerLen2))
        actions.add(DesyncAction.SleepMs(jitterMs()))

        val remainingSniLen = (sniRange.last + 1 - splitPos).coerceAtLeast(0)
        val sniEnd2 = (headerLen2 + remainingSniLen).coerceAtMost(rec2.size)
        var pos2 = headerLen2
        while (pos2 < sniEnd2) {
            val step = Random.nextInt(3, 6)
            val len = minOf(step, sniEnd2 - pos2)
            actions.add(DesyncAction.WriteSlice(rec2, pos2, len))
            pos2 += len
            if (pos2 < rec2.size) {
                actions.add(DesyncAction.SleepMs(jitterMs()))
            }
        }
        if (sniEnd2 < rec2.size) {
            actions.add(DesyncAction.WriteSlice(rec2, sniEnd2, rec2.size - sniEnd2))
        }
        return actions
    }

    private fun jitterMs(): Int = Random.nextInt(1, 4)

    fun orderCandidateIps(
        ips: List<String>,
        allowLoopback: Boolean = false,
        isOnCooldown: (String) -> Boolean
    ): List<String> {
        if (ips.isEmpty()) return emptyList()
        val healthy = ArrayList<String>(ips.size)
        val cooled = ArrayList<String>(ips.size)
        for (ip in ips) {
            if (ip.isBlank() || (!allowLoopback && IspBypassPolicy.isLoopbackOrForbiddenTarget(ip))) continue
            if (isOnCooldown(ip)) {
                cooled.add(ip)
            } else {
                healthy.add(ip)
            }
        }
        healthy.addAll(cooled)
        return healthy
    }
}
