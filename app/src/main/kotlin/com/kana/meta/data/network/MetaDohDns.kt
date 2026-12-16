package com.kana.meta.data.network

import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.util.MetaLog
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MetaDohDns(
    private val isEnabledProvider: () -> Boolean,
    private val dohProviderSupplier: () -> DohProvider,
    private val clockElapsedMs: () -> Long = System::currentTimeMillis
) : Dns {

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val txIdCounter = AtomicInteger(1)

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(NumericLiteralOnlyDns)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun clearCache() {
        cache.clear()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val normalized = IspBypassPolicy.normalizeHost(hostname)
        if (normalized.isEmpty()) {
            throw UnknownHostException("Empty hostname")
        }
        parseIpLiteral(normalized)?.let { return listOf(it) }
        if (!isEnabledProvider() ||
            IspBypassPolicy.isLoopbackOrForbiddenTarget(normalized) ||
            IspBypassPolicy.isDohBootstrapHost(normalized) ||
            IspBypassPolicy.isOtaOrExcludedHost(normalized)
        ) {
            return Dns.SYSTEM.lookup(normalized)
        }
        return lookupViaDohWithFallback(normalized, allowSystemFallback = true)
    }

    fun lookupOrderedForConnect(
        hostname: String,
        forceDoh: Boolean = false
    ): List<InetAddress> {
        val normalized = IspBypassPolicy.normalizeHost(hostname)
        if (normalized.isEmpty()) {
            throw UnknownHostException("Empty hostname")
        }
        parseIpLiteral(normalized)?.let { return listOf(it) }
        if (!forceDoh && !isEnabledProvider()) {
            return orderIpv4First(Dns.SYSTEM.lookup(normalized))
        }
        return lookupViaDohWithFallback(normalized, allowSystemFallback = true)
    }

    private fun lookupViaDohWithFallback(
        normalizedHost: String,
        allowSystemFallback: Boolean
    ): List<InetAddress> {
        val now = clockElapsedMs()
        cache[normalizedHost]?.let { cached ->
            if (cached.expiresAtMs > now && cached.addresses.isNotEmpty()) {
                return cached.addresses
            }
            cache.remove(normalizedHost, cached)
        }

        val provider = dohProviderSupplier()
        val endpoints = provider.orderedEndpoints()
        val resolvedIpv4 = ArrayList<InetAddress>(4)
        var minTtlSeconds = IspBypassPolicy.MAX_DNS_TTL_SECONDS

        for (endpoint in endpoints) {
            val resA = queryEndpoint(endpoint, normalizedHost, QTYPE_A)
            if (resA != null && resA.addresses.isNotEmpty()) {
                resolvedIpv4.addAll(resA.addresses)
                if (resA.minTtlSeconds in 1L..minTtlSeconds) {
                    minTtlSeconds = resA.minTtlSeconds
                }
                break
            }
        }

        val ordered = if (resolvedIpv4.isNotEmpty()) {
            resolvedIpv4.distinctBy { it.hostAddress }
        } else {
            val resolvedIpv6 = ArrayList<InetAddress>(4)
            for (endpoint in endpoints) {
                val resAaaa = queryEndpoint(endpoint, normalizedHost, QTYPE_AAAA)
                if (resAaaa != null && resAaaa.addresses.isNotEmpty()) {
                    resolvedIpv6.addAll(resAaaa.addresses)
                    if (resAaaa.minTtlSeconds in 1L..minTtlSeconds) {
                        minTtlSeconds = resAaaa.minTtlSeconds
                    }
                    break
                }
            }
            resolvedIpv6.distinctBy { it.hostAddress }
        }

        if (ordered.isNotEmpty()) {
            val clampedTtl = IspBypassPolicy.clampDnsTtlSeconds(minTtlSeconds)
            cache[normalizedHost] = CacheEntry(
                addresses = ordered,
                expiresAtMs = now + clampedTtl * 1000L
            )
            return ordered
        }

        if (allowSystemFallback) {
            MetaLog.w("DoH lookup returned empty for $normalizedHost; falling back to system DNS")
            return orderIpv4First(Dns.SYSTEM.lookup(normalizedHost))
        }
        throw UnknownHostException("DoH lookup failed for $normalizedHost")
    }

    private fun queryEndpoint(
        endpointUrl: String,
        hostname: String,
        qtype: Int
    ): ParsedDnsAnswer? {
        val queryBytes = buildDnsQueryPacket(
            hostname = hostname,
            qtype = qtype,
            txId = txIdCounter.getAndIncrement() and 0xFFFF
        ) ?: return null
        val request = Request.Builder()
            .url(endpointUrl)
            .header("Accept", DNS_MESSAGE_MIME)
            .header("Content-Type", DNS_MESSAGE_MIME)
            .post(queryBytes.toRequestBody(DNS_MEDIA_TYPE))
            .build()
        return try {
            bootstrapClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body.bytes()
                parseDnsResponsePacket(body, qtype)
            }
        } catch (_: Exception) {
            null
        }
    }

    private object NumericLiteralOnlyDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val literal = parseIpLiteral(hostname)
            if (literal != null) return listOf(literal)
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    data class ParsedDnsAnswer(
        val addresses: List<InetAddress>,
        val minTtlSeconds: Long
    )

    companion object {
        const val QTYPE_A: Int = 1
        const val QTYPE_AAAA: Int = 28
        private const val DNS_MESSAGE_MIME: String = "application/dns-message"
        private val DNS_MEDIA_TYPE = DNS_MESSAGE_MIME.toMediaType()

        fun orderIpv4First(raw: List<InetAddress>): List<InetAddress> {
            if (raw.size <= 1) return raw
            val v4 = ArrayList<InetAddress>(raw.size)
            val v6 = ArrayList<InetAddress>(raw.size)
            for (addr in raw) {
                if (addr is Inet4Address) v4.add(addr) else v6.add(addr)
            }
            v4.addAll(v6)
            return v4
        }

        fun parseIpLiteral(raw: String): InetAddress? {
            val clean = raw.trim().removePrefix("[").removeSuffix("]")
            if (clean.isEmpty()) return null
            if (isIpv4Literal(clean)) {
                return runCatching { InetAddress.getByName(clean) }.getOrNull()
            }
            if (clean.contains(':') && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
                return runCatching {
                    val addr = InetAddress.getByName(clean)
                    if (addr is Inet6Address || addr is Inet4Address) addr else null
                }.getOrNull()
            }
            return null
        }

        private fun isIpv4Literal(text: String): Boolean {
            val parts = text.split('.')
            if (parts.size != 4) return false
            for (part in parts) {
                if (part.isEmpty() || part.length > 3) return false
                var num = 0
                for (ch in part) {
                    if (ch !in '0'..'9') return false
                    num = num * 10 + (ch - '0')
                }
                if (num > 255) return false
            }
            return true
        }

        fun buildDnsQueryPacket(hostname: String, qtype: Int, txId: Int = 0x1234): ByteArray? {
            val clean = hostname.trim().trimEnd('.').lowercase(Locale.ROOT)
            if (clean.isEmpty() || clean.length > 253) return null
            val labels = clean.split('.')
            val out = ByteArrayOutputStream(64)
            out.write((txId ushr 8) and 0xFF)
            out.write(txId and 0xFF)
            out.write(0x01)
            out.write(0x00)
            out.write(0x00)
            out.write(0x01)
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
            out.write(0x00)
            for (label in labels) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                if (bytes.isEmpty() || bytes.size > 63) return null
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0x00)
            out.write((qtype ushr 8) and 0xFF)
            out.write(qtype and 0xFF)
            out.write(0x00)
            out.write(0x01)
            return out.toByteArray()
        }

        fun parseDnsResponsePacket(packet: ByteArray, expectedQtype: Int): ParsedDnsAnswer? {
            if (packet.size < 12) return null
            val flags = readU16(packet, 2)
            val rcode = flags and 0x0F
            if (rcode != 0) return null
            val qdCount = readU16(packet, 4)
            val anCount = readU16(packet, 6)
            if (anCount <= 0) return ParsedDnsAnswer(emptyList(), IspBypassPolicy.MIN_DNS_TTL_SECONDS)

            var offset = 12
            repeat(qdCount) {
                val next = skipDnsName(packet, offset) ?: return null
                if (next + 4 > packet.size) return null
                offset = next + 4
            }

            val addresses = ArrayList<InetAddress>(anCount.coerceAtMost(16))
            var minTtl = Long.MAX_VALUE
            repeat(anCount) {
                val afterName = skipDnsName(packet, offset) ?: return null
                if (afterName + 10 > packet.size) return null
                val rtype = readU16(packet, afterName)
                val rclass = readU16(packet, afterName + 2)
                val ttl = readU32(packet, afterName + 4)
                val rdLen = readU16(packet, afterName + 8)
                val rdataStart = afterName + 10
                val rdataEnd = rdataStart + rdLen
                if (rdataEnd > packet.size) return null

                if (rclass == 1 && rtype == expectedQtype) {
                    if (expectedQtype == QTYPE_A && rdLen == 4) {
                        val rawIp = packet.copyOfRange(rdataStart, rdataEnd)
                        runCatching { InetAddress.getByAddress(rawIp) }.getOrNull()?.let { addr ->
                            addresses.add(addr)
                            if (ttl < minTtl) minTtl = ttl
                        }
                    } else if (expectedQtype == QTYPE_AAAA && rdLen == 16) {
                        val rawIp = packet.copyOfRange(rdataStart, rdataEnd)
                        runCatching { InetAddress.getByAddress(rawIp) }.getOrNull()?.let { addr ->
                            addresses.add(addr)
                            if (ttl < minTtl) minTtl = ttl
                        }
                    }
                }
                offset = rdataEnd
            }

            val resolvedTtl = if (minTtl == Long.MAX_VALUE) {
                IspBypassPolicy.MIN_DNS_TTL_SECONDS
            } else {
                minTtl
            }
            return ParsedDnsAnswer(addresses, resolvedTtl)
        }

        private fun skipDnsName(packet: ByteArray, startOffset: Int): Int? {
            var pos = startOffset
            var hops = 0
            while (pos < packet.size) {
                val len = packet[pos].toInt() and 0xFF
                if (len == 0) return pos + 1
                if ((len and 0xC0) == 0xC0) {
                    if (pos + 1 >= packet.size) return null
                    return pos + 2
                }
                if ((len and 0xC0) != 0) return null
                pos += 1 + len
                hops += 1
                if (hops > 64) return null
            }
            return null
        }

        private fun readU16(buf: ByteArray, offset: Int): Int {
            return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
        }

        private fun readU32(buf: ByteArray, offset: Int): Long {
            return ((buf[offset].toLong() and 0xFFL) shl 24) or
                ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
                ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
                (buf[offset + 3].toLong() and 0xFFL)
        }
    }
}
