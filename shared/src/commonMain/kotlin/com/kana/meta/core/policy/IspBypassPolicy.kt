package com.kana.meta.core.policy

import androidx.compose.runtime.Immutable
import com.kana.meta.core.util.UrlUtils

enum class CustomProxyType(
    val storageKey: Int,
    val displayLabel: String
) {
    NONE(0, "Off"),
    HTTP(1, "HTTP"),
    SOCKS5(2, "SOCKS5");

    companion object {
        fun fromStorageKey(key: Int): CustomProxyType {
            return entries.firstOrNull { it.storageKey == key } ?: NONE
        }
    }
}

@Immutable
data class CustomUpstreamProxyConfig(
    val type: CustomProxyType = CustomProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
) {
    val normalizedHost: String
        get() = IspBypassPolicy.normalizeHost(host)

    val hasCredentials: Boolean
        get() = username.isNotEmpty() || password.isNotEmpty()

    fun isConfiguredAndValid(localGatewayPort: Int = 0): Boolean {
        return type != CustomProxyType.NONE && validationError(localGatewayPort) == null
    }

    fun validationError(localGatewayPort: Int = 0): String? {
        if (type == CustomProxyType.NONE) return null
        val cleanHost = normalizedHost
        if (cleanHost.isEmpty()) return "Proxy host is required."
        if (cleanHost.length > 253) return "Proxy host is too long."
        for (ch in cleanHost) {
            if (ch.isWhitespace() ||
                ch == '/' ||
                ch == '@' ||
                ch == '?' ||
                ch == '#' ||
                ch == '\\' ||
                ch == '\r' ||
                ch == '\n'
            ) {
                return "Proxy host contains invalid characters."
            }
        }
        if (port !in 1..65535) return "Proxy port must be between 1 and 65535."
        if (isLoopbackHost(cleanHost) && localGatewayPort > 0 && port == localGatewayPort) {
            return "Proxy port cannot point back to Meta's local gateway port."
        }
        if (username.encodeToByteArray().size > 255 ||
            password.encodeToByteArray().size > 255
        ) {
            return "Proxy credentials exceed 255 bytes."
        }
        return null
    }

    fun redactedSummary(): String {
        if (type == CustomProxyType.NONE) return "Off"
        val displayHost = normalizedHost.ifEmpty { "<unset>" }
        val displayPort = if (port in 1..65535) port.toString() else "?"
        val authSuffix = if (hasCredentials) " (auth)" else ""
        return "${type.displayLabel} $displayHost:$displayPort$authSuffix"
    }

    override fun toString(): String = "CustomUpstreamProxyConfig(${redactedSummary()})"

    companion object {
        fun isLoopbackHost(rawHost: String): Boolean {
            val h = IspBypassPolicy.normalizeHost(rawHost)
            return h == "127.0.0.1" ||
                h == "localhost" ||
                h == "::1" ||
                h == "0:0:0:0:0:0:0:1"
        }
    }
}

enum class IspBypassMode(
    val storageKey: Int,
    val displayLabel: String,
    val shortLabel: String
) {
    AUTO(0, "Auto", "Auto"),
    TLS_RECORD_SPLIT(1, "TLS Record Split", "TLS Record"),
    TCP_SNI_SPLIT(2, "TCP SNI Split", "TCP Split"),
    TLS_MULTI_FRAGMENT(5, "TLS Multi-Fragment", "Multi-Frag"),
    OOB_DESYNC(3, "OOB Desync", "OOB"),
    DOH_ONLY(4, "DoH Only", "DoH Only");

    companion object {
        fun fromStorageKey(key: Int): IspBypassMode {
            return entries.firstOrNull { it.storageKey == key } ?: AUTO
        }
    }
}

enum class DohProvider(
    val storageKey: Int,
    val displayLabel: String,
    val primaryUrl: String,
    val fallbackUrls: List<String>
) {
    CLOUDFLARE(
        storageKey = 0,
        displayLabel = "Cloudflare 1.1.1.1",
        primaryUrl = "https://1.1.1.1/dns-query",
        fallbackUrls = listOf(
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://94.140.14.141/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://dns.alidns.com/dns-query",
            "https://doh.pub/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    ADGUARD(
        storageKey = 3,
        displayLabel = "AdGuard 94.140.14.140",
        primaryUrl = "https://94.140.14.140/dns-query",
        fallbackUrls = listOf(
            "https://94.140.14.141/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://dns.alidns.com/dns-query",
            "https://doh.pub/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    QUAD9(
        storageKey = 2,
        displayLabel = "Quad9 9.9.9.9",
        primaryUrl = "https://9.9.9.9/dns-query",
        fallbackUrls = listOf(
            "https://149.112.112.112/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://94.140.14.141/dns-query",
            "https://dns.alidns.com/dns-query",
            "https://doh.pub/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    GOOGLE(
        storageKey = 1,
        displayLabel = "Google 8.8.8.8",
        primaryUrl = "https://8.8.8.8/dns-query",
        fallbackUrls = listOf(
            "https://8.8.4.4/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://dns.alidns.com/dns-query",
            "https://doh.pub/dns-query",
            "https://223.5.5.5/dns-query",
            "https://1.12.12.12/dns-query"
        )
    ),
    ALIDNS(
        storageKey = 4,
        displayLabel = "AliDNS 223.5.5.5",
        primaryUrl = "https://223.5.5.5/dns-query",
        fallbackUrls = listOf(
            "https://dns.alidns.com/dns-query",
            "https://223.6.6.6/dns-query",
            "https://doh.pub/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://1.12.12.12/dns-query",
            "https://120.53.53.53/dns-query"
        )
    ),
    DNSPOD(
        storageKey = 5,
        displayLabel = "DNSPod doh.pub",
        primaryUrl = "https://doh.pub/dns-query",
        fallbackUrls = listOf(
            "https://1.12.12.12/dns-query",
            "https://120.53.53.53/dns-query",
            "https://dns.alidns.com/dns-query",
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://94.140.14.140/dns-query",
            "https://9.9.9.9/dns-query",
            "https://149.112.112.112/dns-query",
            "https://223.5.5.5/dns-query",
            "https://223.6.6.6/dns-query"
        )
    );

    fun orderedEndpoints(): List<String> = listOf(primaryUrl) + fallbackUrls

    companion object {
        fun fromStorageKey(key: Int): DohProvider {
            return entries.firstOrNull { it.storageKey == key } ?: CLOUDFLARE
        }

        fun fromEndpointUrl(url: String?): DohProvider? {
            if (url.isNullOrBlank()) return null
            val lower = url.trim().lowercase()
            return when {
                lower.contains("1.1.1.1") || lower.contains("1.0.0.1") -> CLOUDFLARE
                lower.contains("94.140.14.140") || lower.contains("94.140.14.141") -> ADGUARD
                lower.contains("9.9.9.9") || lower.contains("149.112.112.112") -> QUAD9
                lower.contains("8.8.8.8") || lower.contains("8.8.4.4") -> GOOGLE
                lower.contains("223.5.5.5") || lower.contains("223.6.6.6") || lower.contains("dns.alidns.com") -> ALIDNS
                lower.contains("doh.pub") || lower.contains("1.12.12.12") || lower.contains("120.53.53.53") -> DNSPOD
                else -> null
            }
        }
    }
}

object IspBypassPolicy {
    const val MIN_DNS_TTL_SECONDS: Long = 60L
    const val MAX_DNS_TTL_SECONDS: Long = 3600L
    const val MAX_CLIENT_HELLO_BUFFER_BYTES: Int = 16_640
    const val OOB_DUMMY_BYTE: Int = 0x61

    val DOH_BOOTSTRAP_HOSTS: Set<String> = setOf(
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

    val AUTO_STRATEGY_ORDER: List<IspBypassMode> = listOf(
        IspBypassMode.DOH_ONLY,
        IspBypassMode.TLS_RECORD_SPLIT,
        IspBypassMode.TCP_SNI_SPLIT,
        IspBypassMode.TLS_MULTI_FRAGMENT,
        IspBypassMode.OOB_DESYNC
    )

    val AUTO_DETECT_ORDER: List<IspBypassMode> = AUTO_STRATEGY_ORDER

    fun normalizeHost(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase()
    }

    fun isIpLiteral(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (parseStrictIpv4Bytes(host) != null) return true
        val zoneIdx = host.indexOf('%')
        val cleanV6 = if (zoneIdx >= 0) host.substring(0, zoneIdx) else host
        return cleanV6.contains(':') && parseStrictIpv6Bytes(cleanV6) != null
    }

    fun isLoopbackOrForbiddenTarget(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost")) return true

        parseStrictIpv4Bytes(host)?.let { ip ->
            return isForbiddenIpv4Bytes(ip)
        }

        if (host.contains(':')) {
            val zoneIdx = host.indexOf('%')
            val cleanV6 = if (zoneIdx >= 0) host.substring(0, zoneIdx) else host
            if (cleanV6 == "::1" || cleanV6 == "::" || cleanV6 == "0:0:0:0:0:0:0:1" || cleanV6 == "0:0:0:0:0:0:0:0") {
                return true
            }
            if (cleanV6.startsWith("fe80:") || cleanV6.startsWith("fe9") || cleanV6.startsWith("fea") || cleanV6.startsWith("feb")) {
                return true
            }
            if (cleanV6.startsWith("fc") || cleanV6.startsWith("fd") || cleanV6.startsWith("ff")) {
                return true
            }
            val parsedV6 = parseStrictIpv6Bytes(cleanV6) ?: return true
            return isForbiddenIpv6Bytes(parsedV6)
        }
        return false
    }

    fun parseStrictIpv4Bytes(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part[0] == '0') return null
            var num = 0
            for (ch in part) {
                if (ch !in '0'..'9') return null
                num = num * 10 + (ch - '0')
            }
            if (num > 255) return null
            out[i] = num.toByte()
        }
        return out
    }

    fun parseStrictIpv6Bytes(rawText: String): ByteArray? {
        val text = rawText.trim().removePrefix("[").removeSuffix("]")
        val zoneIdx = text.indexOf('%')
        val clean = if (zoneIdx >= 0) text.substring(0, zoneIdx) else text
        if (clean.length < 2 || clean.length > 45) return null

        val doubleColonIdx = clean.indexOf("::")
        if (doubleColonIdx >= 0 && clean.indexOf("::", doubleColonIdx + 2) >= 0) return null

        val out = ByteArray(16)
        if (doubleColonIdx < 0) {
            val parts = clean.split(':')
            var outIdx = 0
            for (i in parts.indices) {
                val p = parts[i]
                if (p.isEmpty()) return null
                if (i == parts.lastIndex && p.contains('.')) {
                    val v4 = parseStrictIpv4Bytes(p) ?: return null
                    if (outIdx + 4 != 16) return null
                    v4.copyInto(out, outIdx)
                    outIdx += 4
                } else {
                    val word = parseHexHextet(p) ?: return null
                    if (outIdx + 2 > 16) return null
                    out[outIdx++] = ((word ushr 8) and 0xFF).toByte()
                    out[outIdx++] = (word and 0xFF).toByte()
                }
            }
            return if (outIdx == 16) out else null
        }

        val leftStr = clean.substring(0, doubleColonIdx)
        val rightStr = clean.substring(doubleColonIdx + 2)
        val leftParts = if (leftStr.isEmpty()) emptyList() else leftStr.split(':')
        val rightParts = if (rightStr.isEmpty()) emptyList() else rightStr.split(':')

        val leftBytes = ArrayList<Int>(16)
        for (p in leftParts) {
            val word = parseHexHextet(p) ?: return null
            leftBytes.add((word ushr 8) and 0xFF)
            leftBytes.add(word and 0xFF)
        }

        val rightBytes = ArrayList<Int>(16)
        for (i in rightParts.indices) {
            val p = rightParts[i]
            if (p.isEmpty()) return null
            if (i == rightParts.lastIndex && p.contains('.')) {
                val v4 = parseStrictIpv4Bytes(p) ?: return null
                for (b in v4) rightBytes.add(b.toInt() and 0xFF)
            } else {
                val word = parseHexHextet(p) ?: return null
                rightBytes.add((word ushr 8) and 0xFF)
                rightBytes.add(word and 0xFF)
            }
        }

        val zeroPadBytes = 16 - (leftBytes.size + rightBytes.size)
        if (zeroPadBytes < 2) return null
        var pos = 0
        for (b in leftBytes) out[pos++] = b.toByte()
        pos += zeroPadBytes
        for (b in rightBytes) out[pos++] = b.toByte()
        return out
    }

    private fun parseHexHextet(token: String): Int? {
        if (token.isEmpty() || token.length > 4) return null
        var acc = 0
        for (ch in token) {
            val v = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return null
            }
            acc = (acc shl 4) or v
        }
        return acc
    }

    fun isForbiddenIpv4Bytes(b: ByteArray): Boolean {
        if (b.size != 4) return true
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if (b0 == 0 || b0 == 10 || b0 == 127) return true
        if (b0 == 100 && b1 in 64..127) return true
        if (b0 == 169 && b1 == 254) return true
        if (b0 == 172 && b1 in 16..31) return true
        if (b0 == 192 && b1 == 168) return true
        if (b0 >= 224) return true
        return false
    }

    fun isForbiddenIpv6Bytes(b: ByteArray): Boolean {
        if (b.size != 16) return true
        var allZero = true
        for (i in 0 until 15) {
            if (b[i].toInt() != 0) {
                allZero = false
                break
            }
        }
        val last = b[15].toInt() and 0xFF
        if (allZero && (last == 0 || last == 1)) return true
        val first = b[0].toInt() and 0xFF
        val second = b[1].toInt() and 0xFF
        if ((first and 0xFE) == 0xFC) return true
        if (first == 0xFE && (second and 0xC0) == 0x80) return true
        if (first == 0xFF) return true
        var isV4Mapped = true
        for (i in 0 until 10) {
            if (b[i].toInt() != 0) {
                isV4Mapped = false
                break
            }
        }
        if (isV4Mapped && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF) {
            val v4 = byteArrayOf(b[12], b[13], b[14], b[15])
            return isForbiddenIpv4Bytes(v4)
        }
        if (isRfc6052Nat64Bytes(b)) {
            return isForbiddenIpv4Bytes(byteArrayOf(b[12], b[13], b[14], b[15]))
        }
        return false
    }

    fun isGlobalUnicastIpv6Bytes(b: ByteArray): Boolean {
        if (b.size != 16) return false
        if (isForbiddenIpv6Bytes(b)) return false
        val first = b[0].toInt() and 0xFF
        return (first and 0xE0) == 0x20
    }

    fun isRfc6052Nat64Bytes(b: ByteArray): Boolean {
        if (b.size != 16) return false
        val prefixMatch = (b[0].toInt() and 0xFF) == 0x00 &&
            (b[1].toInt() and 0xFF) == 0x64 &&
            (b[2].toInt() and 0xFF) == 0xFF &&
            (b[3].toInt() and 0xFF) == 0x9B
        if (!prefixMatch) return false
        if ((b[4].toInt() and 0xFF) == 0x00 && (b[5].toInt() and 0xFF) == 0x01) {
            return true
        }
        for (i in 4 until 12) {
            if (b[i].toInt() != 0) return false
        }
        return true
    }

    fun formatIpv4Bytes(b: ByteArray): String {
        return "${b[0].toInt() and 0xFF}.${b[1].toInt() and 0xFF}.${b[2].toInt() and 0xFF}.${b[3].toInt() and 0xFF}"
    }

    fun formatIpv6Bytes(b: ByteArray): String {
        val hex = CharArray(39)
        var pos = 0
        for (i in 0 until 8) {
            if (i > 0) hex[pos++] = ':'
            val hi = b[i * 2].toInt() and 0xFF
            val lo = b[i * 2 + 1].toInt() and 0xFF
            val word = (hi shl 8) or lo
            val digits = word.toString(16)
            for (c in digits) hex[pos++] = c
        }
        return hex.concatToString(0, pos)
    }

    fun isAllowedProxyTargetHost(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host)) {
            return false
        }
        if (HostSecurityPolicy.isSiteHost(host, configuredMirror)) return true
        return HostSecurityPolicy.belongsToSite(host, "cloudflare.com") ||
            HostSecurityPolicy.belongsToSite(host, "cloudflareinsights.com") ||
            HostSecurityPolicy.belongsToSite(host, "hcaptcha.com") ||
            HostSecurityPolicy.belongsToSite(host, "recaptcha.net") ||
            HostSecurityPolicy.belongsToSite(host, "google.com") ||
            HostSecurityPolicy.belongsToSite(host, "gstatic.com")
    }

    fun isDohBootstrapHost(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        return host in DOH_BOOTSTRAP_HOSTS
    }

    fun isOtaOrExcludedHost(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        return HostSecurityPolicy.belongsToSite(host, "github.com") ||
            HostSecurityPolicy.belongsToSite(host, "githubusercontent.com") ||
            HostSecurityPolicy.belongsToSite(host, "githubassets.com")
    }

    fun shouldRouteThroughLoopbackGateway(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (isLoopbackOrForbiddenTarget(host) || isDohBootstrapHost(host) || isOtaOrExcludedHost(host)) {
            return false
        }
        return HostSecurityPolicy.isSiteHost(host, configuredMirror)
    }

    fun shouldApplyDpiDesync(
        rawHost: String?,
        configuredMirror: String = UrlUtils.baseHost()
    ): Boolean {
        return shouldRouteThroughLoopbackGateway(rawHost, configuredMirror)
    }

    fun resolveEffectiveMode(
        configuredMode: IspBypassMode,
        autoResolvedMode: IspBypassMode
    ): IspBypassMode {
        if (configuredMode != IspBypassMode.AUTO) return configuredMode
        return if (autoResolvedMode == IspBypassMode.AUTO) {
            IspBypassMode.TLS_RECORD_SPLIT
        } else {
            autoResolvedMode
        }
    }

    fun clampDnsTtlSeconds(rawTtlSeconds: Long): Long {
        return rawTtlSeconds.coerceIn(MIN_DNS_TTL_SECONDS, MAX_DNS_TTL_SECONDS)
    }
}

object TlsClientHelloDesync {
    fun isTlsHandshakeHeader(buf: ByteArray, length: Int): Boolean {
        if (length < 5) return false
        val contentType = buf[0].toInt() and 0xFF
        val major = buf[1].toInt() and 0xFF
        val minor = buf[2].toInt() and 0xFF
        return contentType == 0x16 && major == 0x03 && minor in 0x00..0x04
    }

    fun readTlsRecordLength(buf: ByteArray): Int {
        if (buf.size < 5) return -1
        return ((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF)
    }

    fun isTlsClientHello(buf: ByteArray, length: Int): Boolean {
        if (!isTlsHandshakeHeader(buf, length) || length < 44) return false
        val handshakeType = buf[5].toInt() and 0xFF
        return handshakeType == 0x01
    }

    fun findSniRange(buf: ByteArray, length: Int): IntRange? {
        if (!isTlsClientHello(buf, length)) return null
        val recPayloadLen = readTlsRecordLength(buf)
        val recordEnd = (5 + recPayloadLen).coerceAtMost(length)
        if (recordEnd < 44) return null

        var offset = 43
        val sessionIdLen = buf[offset].toInt() and 0xFF
        offset += 1 + sessionIdLen
        if (offset + 2 > recordEnd) return null

        val cipherSuitesLen = readU16(buf, offset)
        offset += 2 + cipherSuitesLen
        if (offset + 1 > recordEnd) return null

        val compMethodsLen = buf[offset].toInt() and 0xFF
        offset += 1 + compMethodsLen
        if (offset + 2 > recordEnd) return null

        val extTotalLen = readU16(buf, offset)
        offset += 2
        val extEnd = (offset + extTotalLen).coerceAtMost(recordEnd)

        while (offset + 4 <= extEnd) {
            val extType = readU16(buf, offset)
            val extLen = readU16(buf, offset + 2)
            offset += 4
            if (offset + extLen > extEnd) return null
            if (extType == 0x0000) {
                if (extLen < 5) return null
                var sniOffset = offset + 2
                val listEnd = (offset + 2 + readU16(buf, offset)).coerceAtMost(offset + extLen)
                while (sniOffset + 3 <= listEnd) {
                    val nameType = buf[sniOffset].toInt() and 0xFF
                    val nameLen = readU16(buf, sniOffset + 1)
                    val hostStart = sniOffset + 3
                    val hostEnd = hostStart + nameLen
                    if (hostEnd > listEnd) return null
                    if (nameType == 0x00 && nameLen > 0) {
                        return hostStart until hostEnd
                    }
                    sniOffset = hostEnd
                }
                return null
            }
            offset += extLen
        }
        return null
    }

    fun computeSniSplitOffset(buf: ByteArray, length: Int): Int {
        if (!isTlsClientHello(buf, length)) return -1
        val recPayloadLen = readTlsRecordLength(buf)
        val recordEnd = (5 + recPayloadLen).coerceAtMost(length)
        if (recPayloadLen < 2 || recordEnd <= 6) return -1

        val sniRange = findSniRange(buf, length)
        if (sniRange != null) {
            val hostStart = sniRange.first
            val hostEndExclusive = sniRange.last + 1
            val sldRange = findSecondLevelDomainRange(buf, hostStart, hostEndExclusive)
            val splitPos = if (sldRange != null) {
                val sldLen = sldRange.last - sldRange.first + 1
                if (sldLen <= 1) sldRange.first + 1 else sldRange.first + (sldLen / 2)
            } else {
                val hostLen = hostEndExclusive - hostStart
                hostStart + (hostLen / 2).coerceAtLeast(1)
            }
            if (splitPos > 5 && splitPos < recordEnd) {
                return splitPos
            }
        }
        return 6.coerceAtMost(recordEnd - 1)
    }

    fun splitTlsRecordAt(buf: ByteArray, length: Int, splitOffsetInRecord: Int): Pair<ByteArray, ByteArray>? {
        if (!isTlsHandshakeHeader(buf, length)) return null
        val origRecLen = readTlsRecordLength(buf)
        val recordEnd = 5 + origRecLen
        if (origRecLen < 2 || recordEnd > length) return null
        if (splitOffsetInRecord <= 5 || splitOffsetInRecord >= recordEnd) return null

        val firstPayloadLen = splitOffsetInRecord - 5
        val secondPayloadLen = origRecLen - firstPayloadLen
        if (firstPayloadLen <= 0 || secondPayloadLen <= 0) return null

        val rec1 = ByteArray(5 + firstPayloadLen)
        rec1[0] = buf[0]
        rec1[1] = buf[1]
        rec1[2] = buf[2]
        rec1[3] = ((firstPayloadLen ushr 8) and 0xFF).toByte()
        rec1[4] = (firstPayloadLen and 0xFF).toByte()
        buf.copyInto(rec1, destinationOffset = 5, startIndex = 5, endIndex = 5 + firstPayloadLen)

        val trailingLen = (length - recordEnd).coerceAtLeast(0)
        val rec2 = ByteArray(5 + secondPayloadLen + trailingLen)
        rec2[0] = buf[0]
        rec2[1] = buf[1]
        rec2[2] = buf[2]
        rec2[3] = ((secondPayloadLen ushr 8) and 0xFF).toByte()
        rec2[4] = (secondPayloadLen and 0xFF).toByte()
        buf.copyInto(
            rec2,
            destinationOffset = 5,
            startIndex = splitOffsetInRecord,
            endIndex = splitOffsetInRecord + secondPayloadLen
        )
        if (trailingLen > 0) {
            buf.copyInto(
                rec2,
                destinationOffset = 5 + secondPayloadLen,
                startIndex = recordEnd,
                endIndex = recordEnd + trailingLen
            )
        }
        return rec1 to rec2
    }

    private val COMPOUND_TLDS: Set<String> = setOf(
        "co.uk",
        "or.id",
        "com.tr",
        "com.br",
        "ne.jp",
        "co.jp",
        "com.cn"
    )

    internal fun findSecondLevelDomainRange(buf: ByteArray, start: Int, endExclusive: Int): IntRange? {
        if (endExclusive - start < 3) return null
        val labelStarts = IntArray(16)
        val labelEnds = IntArray(16)
        var labelCount = 0
        var curStart = start
        for (i in start until endExclusive) {
            if (buf[i] == '.'.code.toByte()) {
                if (i > curStart && labelCount < labelStarts.size) {
                    labelStarts[labelCount] = curStart
                    labelEnds[labelCount] = i
                    labelCount++
                }
                curStart = i + 1
            }
        }
        if (endExclusive > curStart && labelCount < labelStarts.size) {
            labelStarts[labelCount] = curStart
            labelEnds[labelCount] = endExclusive
            labelCount++
        }
        if (labelCount < 2) return null
        var sldIndex = labelCount - 2
        if (labelCount >= 3) {
            val secondLast = asciiLowerSlice(buf, labelStarts[labelCount - 2], labelEnds[labelCount - 2])
            val last = asciiLowerSlice(buf, labelStarts[labelCount - 1], labelEnds[labelCount - 1])
            if ("$secondLast.$last" in COMPOUND_TLDS) {
                sldIndex = labelCount - 3
            }
        }
        val sldStart = labelStarts[sldIndex]
        val sldEnd = labelEnds[sldIndex]
        return if (sldStart < sldEnd) sldStart until sldEnd else null
    }

    private fun asciiLowerSlice(buf: ByteArray, start: Int, endExclusive: Int): String {
        val len = endExclusive - start
        if (len <= 0) return ""
        val chars = CharArray(len)
        for (i in 0 until len) {
            val raw = (buf[start + i].toInt() and 0xFF).toChar()
            chars[i] = if (raw in 'A'..'Z') (raw.code + 32).toChar() else raw
        }
        return chars.concatToString()
    }

    private fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }
}
