package com.kana.meta.core.policy

import com.kana.meta.core.util.UrlUtils
import java.util.Locale

enum class IspBypassMode(
    val storageKey: Int,
    val displayLabel: String,
    val shortLabel: String
) {
    AUTO(0, "Auto", "Auto"),
    TLS_RECORD_SPLIT(1, "TLS Record Split", "TLS Record"),
    TCP_SNI_SPLIT(2, "TCP SNI Split", "TCP Split"),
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
            "https://8.8.8.8/dns-query",
            "https://9.9.9.9/dns-query"
        )
    ),
    GOOGLE(
        storageKey = 1,
        displayLabel = "Google 8.8.8.8",
        primaryUrl = "https://8.8.8.8/dns-query",
        fallbackUrls = listOf(
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://9.9.9.9/dns-query"
        )
    ),
    QUAD9(
        storageKey = 2,
        displayLabel = "Quad9 9.9.9.9",
        primaryUrl = "https://9.9.9.9/dns-query",
        fallbackUrls = listOf(
            "https://1.1.1.1/dns-query",
            "https://1.0.0.1/dns-query",
            "https://8.8.8.8/dns-query"
        )
    );

    fun orderedEndpoints(): List<String> = listOf(primaryUrl) + fallbackUrls

    companion object {
        fun fromStorageKey(key: Int): DohProvider {
            return entries.firstOrNull { it.storageKey == key } ?: CLOUDFLARE
        }
    }
}

object IspBypassPolicy {
    const val MIN_DNS_TTL_SECONDS: Long = 60L
    const val MAX_DNS_TTL_SECONDS: Long = 3600L
    const val MAX_CLIENT_HELLO_BUFFER_BYTES: Int = 8192
    const val OOB_DUMMY_BYTE: Int = 0x61

    private val DOH_BOOTSTRAP_HOSTS: Set<String> = setOf(
        "1.1.1.1",
        "1.0.0.1",
        "8.8.8.8",
        "8.8.4.4",
        "9.9.9.9",
        "149.112.112.112",
        "cloudflare-dns.com",
        "one.one.one.one",
        "dns.google",
        "dns.quad9.net"
    )

    val AUTO_DETECT_ORDER: List<IspBypassMode> = listOf(
        IspBypassMode.DOH_ONLY,
        IspBypassMode.TLS_RECORD_SPLIT,
        IspBypassMode.TCP_SNI_SPLIT,
        IspBypassMode.OOB_DESYNC
    )

    fun normalizeHost(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
    }

    fun isLoopbackOrForbiddenTarget(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host == "::1" || host == "::" || host == "0:0:0:0:0:0:0:1" || host == "0:0:0:0:0:0:0:0") return true
        if (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
        if (host == "0.0.0.0" || host.startsWith("127.") || host.startsWith("169.254.")) return true
        return false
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

    fun shouldRouteOkHttpThroughProxy(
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
        return shouldRouteOkHttpThroughProxy(rawHost, configuredMirror)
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
        System.arraycopy(buf, 5, rec1, 5, firstPayloadLen)

        val trailingLen = (length - recordEnd).coerceAtLeast(0)
        val rec2 = ByteArray(5 + secondPayloadLen + trailingLen)
        rec2[0] = buf[0]
        rec2[1] = buf[1]
        rec2[2] = buf[2]
        rec2[3] = ((secondPayloadLen ushr 8) and 0xFF).toByte()
        rec2[4] = (secondPayloadLen and 0xFF).toByte()
        System.arraycopy(buf, splitOffsetInRecord, rec2, 5, secondPayloadLen)
        if (trailingLen > 0) {
            System.arraycopy(buf, recordEnd, rec2, 5 + secondPayloadLen, trailingLen)
        }
        return rec1 to rec2
    }

    private fun findSecondLevelDomainRange(buf: ByteArray, start: Int, endExclusive: Int): IntRange? {
        if (endExclusive - start < 3) return null
        var lastDot = -1
        for (i in endExclusive - 1 downTo start) {
            if (buf[i] == '.'.code.toByte()) {
                lastDot = i
                break
            }
        }
        if (lastDot <= start) return null
        var prevDot = start - 1
        for (i in lastDot - 1 downTo start) {
            if (buf[i] == '.'.code.toByte()) {
                prevDot = i
                break
            }
        }
        val sldStart = prevDot + 1
        return if (sldStart < lastDot) sldStart until lastDot else null
    }

    private fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }
}
