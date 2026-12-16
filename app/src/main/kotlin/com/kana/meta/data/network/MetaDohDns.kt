package com.kana.meta.data.network

import android.net.InetAddresses
import android.os.Build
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MetaDohDns(
    private val isEnabledProvider: () -> Boolean,
    private val dohProviderSupplier: () -> DohProvider,
    private val isOnlineSupplier: () -> Boolean = { true },
    private val hasGlobalIpv6Supplier: () -> Boolean = { false },
    private val clockElapsedMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : Dns {

    private data class CacheEntry(
        val addresses: List<InetAddress>,
        val freshUntilMs: Long,
        val staleUntilMs: Long
    )

    private data class NegativeEntry(
        val expiresAtMs: Long,
        val isNxDomain: Boolean
    )

    private data class SingleFlightResult(
        val addresses: List<InetAddress>,
        val isNxDomain: Boolean
    )

    private sealed class DohQueryOutcome {
        data class Success(val addresses: List<InetAddress>, val minTtlSeconds: Long) : DohQueryOutcome()
        data class NoData(val ttlSeconds: Long) : DohQueryOutcome()
        data object NxDomain : DohQueryOutcome()
        data object TransportError : DohQueryOutcome()
    }

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val negativeCache = ConcurrentHashMap<String, NegativeEntry>()
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<SingleFlightResult>>()
    private val swrRefreshing = ConcurrentHashMap.newKeySet<String>()
    private val endpointCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val txIdCounter = AtomicInteger(1)
    private val preferIpv6Family = AtomicBoolean(false)
    private val lastFamilyFlipElapsedMs = AtomicLong(Long.MIN_VALUE / 4)
    private val familyFlipLock = Any()

    val isPreferringIpv6: Boolean
        get() = preferIpv6Family.get()

    private val swrExecutor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "meta-doh-swr").apply { isDaemon = true }
    }

    private val bootstrapClientLazy = lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(NumericLiteralOnlyDns)
            .cookieJar(CookieJar.NO_COOKIES)
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .callTimeout(3000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
    private val bootstrapClient: OkHttpClient by bootstrapClientLazy

    fun clearCache() {
        cache.clear()
        negativeCache.clear()
        endpointCooldownUntilMs.clear()
    }

    fun flipPreferredIpFamilyOn429(
        hasCfClearance: Boolean,
        hasGlobalIpv6: Boolean = hasGlobalIpv6Supplier(),
        customProxyActive: Boolean = false
    ): Boolean {
        if (hasCfClearance || !hasGlobalIpv6 || customProxyActive) {
            return false
        }
        return synchronized(familyFlipLock) {
            val now = clockElapsedMs()
            val lastFlip = lastFamilyFlipElapsedMs.get()
            if (lastFlip > Long.MIN_VALUE / 8 && (now - lastFlip) < FAMILY_FLIP_COOLDOWN_MS) {
                false
            } else {
                preferIpv6Family.set(!preferIpv6Family.get())
                lastFamilyFlipElapsedMs.set(now)
                true
            }
        }
    }

    fun resetPreferredIpFamily() {
        synchronized(familyFlipLock) {
            preferIpv6Family.set(false)
            lastFamilyFlipElapsedMs.set(Long.MIN_VALUE / 4)
        }
    }

    fun orderByPreferredFamily(raw: List<InetAddress>): List<InetAddress> {
        return if (preferIpv6Family.get() && hasGlobalIpv6Supplier()) {
            orderIpv6First(raw)
        } else {
            orderIpv4First(raw)
        }
    }

    fun evictBootstrapConnections() {
        if (bootstrapClientLazy.isInitialized()) {
            runCatching { bootstrapClient.connectionPool.evictAll() }
        }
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
            return orderByPreferredFamily(Dns.SYSTEM.lookup(normalized))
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
            return orderByPreferredFamily(Dns.SYSTEM.lookup(normalized))
        }
        return lookupViaDohWithFallback(normalized, allowSystemFallback = !forceDoh)
    }

    private fun lookupViaDohWithFallback(
        normalizedHost: String,
        allowSystemFallback: Boolean
    ): List<InetAddress> {
        val now = clockElapsedMs()
        val cached = cache[normalizedHost]
        if (cached != null && cached.addresses.isNotEmpty()) {
            if (cached.freshUntilMs > now) {
                return orderByPreferredFamily(cached.addresses)
            }
            if (cached.staleUntilMs > now) {
                triggerBackgroundSwrRefresh(normalizedHost)
                return orderByPreferredFamily(cached.addresses)
            }
            cache.remove(normalizedHost, cached)
        }

        val neg = negativeCache[normalizedHost]
        if (neg != null) {
            if (neg.expiresAtMs > now) {
                if (neg.isNxDomain) {
                    throw UnknownHostException("NXDOMAIN (cached) for $normalizedHost")
                }
                if (allowSystemFallback && !IspBypassPolicy.shouldRouteOkHttpThroughProxy(normalizedHost)) {
                    return orderByPreferredFamily(Dns.SYSTEM.lookup(normalizedHost))
                }
                throw UnknownHostException("DoH temporarily unavailable for $normalizedHost")
            }
            negativeCache.remove(normalizedHost, neg)
        }

        if (!isOnlineSupplier()) {
            throw UnknownHostException("Offline during DoH lookup for $normalizedHost")
        }

        val result = resolveSingleFlight(normalizedHost)
        if (result.addresses.isNotEmpty()) {
            return orderByPreferredFamily(result.addresses)
        }
        if (result.isNxDomain) {
            throw UnknownHostException("NXDOMAIN for $normalizedHost")
        }

        cache[normalizedHost]?.takeIf { it.addresses.isNotEmpty() }?.let { stale ->
            return orderByPreferredFamily(stale.addresses)
        }

        if (allowSystemFallback && !IspBypassPolicy.shouldRouteOkHttpThroughProxy(normalizedHost)) {
            MetaLog.w("DoH lookup returned empty for $normalizedHost; falling back to system DNS")
            return orderByPreferredFamily(Dns.SYSTEM.lookup(normalizedHost))
        }
        if (allowSystemFallback) {
            MetaLog.w("DoH lookup failed for protected host $normalizedHost; attempting system DNS fallback")
            return orderByPreferredFamily(Dns.SYSTEM.lookup(normalizedHost))
        }
        throw UnknownHostException("DoH lookup failed for $normalizedHost")
    }

    private fun triggerBackgroundSwrRefresh(normalizedHost: String) {
        if (!isOnlineSupplier()) return
        if (!swrRefreshing.add(normalizedHost)) return
        runCatching {
            swrExecutor.execute {
                try {
                    resolveSingleFlight(normalizedHost)
                } catch (_: Throwable) {
                } finally {
                    swrRefreshing.remove(normalizedHost)
                }
            }
        }.onFailure {
            swrRefreshing.remove(normalizedHost)
        }
    }

    private fun resolveSingleFlight(normalizedHost: String): SingleFlightResult {
        val created = CompletableFuture<SingleFlightResult>()
        val existing = inFlight.putIfAbsent(normalizedHost, created)
        if (existing != null) {
            return try {
                existing.get(SINGLE_FLIGHT_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                SingleFlightResult(emptyList(), isNxDomain = false)
            }
        }
        return try {
            val fresh = executeDohResolution(normalizedHost)
            created.complete(fresh)
            fresh
        } catch (t: Throwable) {
            val empty = SingleFlightResult(emptyList(), isNxDomain = false)
            created.complete(empty)
            empty
        } finally {
            inFlight.remove(normalizedHost, created)
        }
    }

    private data class RecordBatch(
        val addresses: List<InetAddress>,
        val minTtlSeconds: Long,
        val isNxDomain: Boolean
    )

    private fun resolveRecordType(
        provider: DohProvider,
        normalizedHost: String,
        qtype: Int
    ): RecordBatch {
        val orderedEndpoints = prioritizeHealthyEndpoints(provider.orderedEndpoints(), clockElapsedMs())
        val resolved = ArrayList<InetAddress>(4)
        var minTtlSeconds = IspBypassPolicy.MAX_DNS_TTL_SECONDS
        var sawNxDomain = false
        for (endpoint in orderedEndpoints) {
            when (val outcome = queryEndpoint(endpoint, normalizedHost, qtype)) {
                is DohQueryOutcome.Success -> {
                    endpointCooldownUntilMs.remove(endpoint)
                    resolved.addAll(outcome.addresses)
                    if (outcome.minTtlSeconds in 1L..minTtlSeconds) {
                        minTtlSeconds = outcome.minTtlSeconds
                    }
                    break
                }
                is DohQueryOutcome.NoData -> {
                    endpointCooldownUntilMs.remove(endpoint)
                    break
                }
                DohQueryOutcome.NxDomain -> {
                    endpointCooldownUntilMs.remove(endpoint)
                    sawNxDomain = true
                    break
                }
                DohQueryOutcome.TransportError -> {
                    endpointCooldownUntilMs[endpoint] = clockElapsedMs() + ENDPOINT_COOLDOWN_MS
                }
            }
        }
        return RecordBatch(
            addresses = resolved,
            minTtlSeconds = minTtlSeconds,
            isNxDomain = sawNxDomain
        )
    }

    private fun executeDohResolution(normalizedHost: String): SingleFlightResult {
        val provider = dohProviderSupplier()
        val aaaaFuture = CompletableFuture.supplyAsync(
            { resolveRecordType(provider, normalizedHost, QTYPE_AAAA) },
            swrExecutor
        )
        val v4Batch = resolveRecordType(provider, normalizedHost, QTYPE_A)
        val v6Batch = try {
            val waitMs = if (v4Batch.addresses.isNotEmpty()) AAAA_JOIN_WITH_V4_MS else AAAA_JOIN_WITHOUT_V4_MS
            aaaaFuture.get(waitMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            RecordBatch(emptyList(), IspBypassPolicy.MAX_DNS_TTL_SECONDS, isNxDomain = false)
        }

        val combined = ArrayList<InetAddress>(v4Batch.addresses.size + v6Batch.addresses.size)
        combined.addAll(v4Batch.addresses)
        combined.addAll(v6Batch.addresses)
        val distinct = combined.distinctBy { it.hostAddress }

        if (distinct.isEmpty() && (v4Batch.isNxDomain || v6Batch.isNxDomain)) {
            negativeCache[normalizedHost] = NegativeEntry(
                expiresAtMs = clockElapsedMs() + NXDOMAIN_CACHE_MS,
                isNxDomain = true
            )
            return SingleFlightResult(emptyList(), isNxDomain = true)
        }

        if (distinct.isNotEmpty()) {
            val minTtlSeconds = minOf(v4Batch.minTtlSeconds, v6Batch.minTtlSeconds)
            val clampedTtl = IspBypassPolicy.clampDnsTtlSeconds(minTtlSeconds)
            val finishNow = clockElapsedMs()
            val freshUntil = finishNow + clampedTtl * 1000L
            cache[normalizedHost] = CacheEntry(
                addresses = distinct,
                freshUntilMs = freshUntil,
                staleUntilMs = freshUntil + SWR_STALE_WINDOW_MS
            )
            negativeCache.remove(normalizedHost)
            return SingleFlightResult(distinct, isNxDomain = false)
        }

        negativeCache[normalizedHost] = NegativeEntry(
            expiresAtMs = clockElapsedMs() + TRANSIENT_FAIL_BACKOFF_MS,
            isNxDomain = false
        )
        return SingleFlightResult(emptyList(), isNxDomain = false)
    }

    private fun prioritizeHealthyEndpoints(raw: List<String>, nowMs: Long): List<String> {
        if (raw.size <= 1) return raw
        val healthy = ArrayList<String>(raw.size)
        val cooled = ArrayList<String>(raw.size)
        for (ep in raw) {
            val until = endpointCooldownUntilMs[ep] ?: 0L
            if (until > nowMs) {
                cooled.add(ep)
            } else {
                healthy.add(ep)
            }
        }
        healthy.addAll(cooled)
        return healthy
    }

    private fun queryEndpoint(
        endpointUrl: String,
        hostname: String,
        qtype: Int
    ): DohQueryOutcome {
        val queryBytes = buildDnsQueryPacket(
            hostname = hostname,
            qtype = qtype,
            txId = txIdCounter.getAndIncrement() and 0xFFFF
        ) ?: return DohQueryOutcome.NoData(IspBypassPolicy.MIN_DNS_TTL_SECONDS)
        val request = Request.Builder()
            .url(endpointUrl)
            .header("Accept", DNS_MESSAGE_MIME)
            .header("Content-Type", DNS_MESSAGE_MIME)
            .post(queryBytes.toRequestBody(DNS_MEDIA_TYPE))
            .build()
        return try {
            bootstrapClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return DohQueryOutcome.TransportError
                val body = resp.body.bytes()
                val parsed = parseDnsResponsePacket(body, qtype)
                    ?: return DohQueryOutcome.TransportError
                when {
                    parsed.rcode == RCODE_NXDOMAIN -> DohQueryOutcome.NxDomain
                    parsed.rcode != 0 -> DohQueryOutcome.TransportError
                    parsed.addresses.isEmpty() -> DohQueryOutcome.NoData(parsed.minTtlSeconds)
                    else -> DohQueryOutcome.Success(parsed.addresses, parsed.minTtlSeconds)
                }
            }
        } catch (_: Exception) {
            DohQueryOutcome.TransportError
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
        val minTtlSeconds: Long,
        val rcode: Int = 0
    )

    companion object {
        const val QTYPE_A: Int = 1
        const val QTYPE_AAAA: Int = 28
        private const val RCODE_NXDOMAIN: Int = 3
        private const val SWR_STALE_WINDOW_MS: Long = 15L * 60L * 1000L
        private const val NXDOMAIN_CACHE_MS: Long = 30_000L
        private const val TRANSIENT_FAIL_BACKOFF_MS: Long = 5_000L
        private const val ENDPOINT_COOLDOWN_MS: Long = 120_000L
        private const val FAMILY_FLIP_COOLDOWN_MS: Long = 30_000L
        private const val AAAA_JOIN_WITH_V4_MS: Long = 1_200L
        private const val AAAA_JOIN_WITHOUT_V4_MS: Long = 3_500L
        private const val SINGLE_FLIGHT_WAIT_MS: Long = 8_000L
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

        fun orderIpv6First(raw: List<InetAddress>): List<InetAddress> {
            if (raw.size <= 1) return raw
            val v6 = ArrayList<InetAddress>(raw.size)
            val v4 = ArrayList<InetAddress>(raw.size)
            for (addr in raw) {
                if (addr is Inet6Address) v6.add(addr) else v4.add(addr)
            }
            v6.addAll(v4)
            return v6
        }

        fun parseIpLiteral(raw: String): InetAddress? {
            val clean = raw.trim().removePrefix("[").removeSuffix("]")
            if (clean.isEmpty()) return null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val parsed = runCatching {
                    if (InetAddresses.isNumericAddress(clean)) {
                        InetAddresses.parseNumericAddress(clean)
                    } else {
                        null
                    }
                }.getOrNull()
                if (parsed != null) return parsed
            }
            parseIpv4Bytes(clean)?.let { bytes ->
                return runCatching { InetAddress.getByAddress(bytes) }.getOrNull()
            }
            if (clean.contains(':') && isStrictIpv6Syntax(clean)) {
                return runCatching {
                    val addr = InetAddress.getByName(clean)
                    if (addr is Inet6Address || addr is Inet4Address) addr else null
                }.getOrNull()
            }
            return null
        }

        private fun parseIpv4Bytes(text: String): ByteArray? {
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

        private fun isStrictIpv6Syntax(text: String): Boolean {
            if (text.length < 2 || text.length > 45) return false
            val doubleColonCount = text.split("::").size - 1
            if (doubleColonCount > 1) return false
            val stripped = text.replace("::", ":")
            val groups = stripped.split(':').filter { it.isNotEmpty() }
            if (groups.size > 8) return false
            for (idx in groups.indices) {
                val g = groups[idx]
                if (idx == groups.lastIndex && g.contains('.')) {
                    if (parseIpv4Bytes(g) == null) return false
                } else {
                    if (g.isEmpty() || g.length > 4) return false
                    for (ch in g) {
                        val isHex = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
                        if (!isHex) return false
                    }
                }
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
            if ((flags and 0x8000) == 0) return null
            val rcode = flags and 0x0F
            if (rcode == RCODE_NXDOMAIN) {
                return ParsedDnsAnswer(emptyList(), IspBypassPolicy.MIN_DNS_TTL_SECONDS, rcode = RCODE_NXDOMAIN)
            }
            if (rcode != 0) return null
            val qdCount = readU16(packet, 4)
            val anCount = readU16(packet, 6)
            if (anCount <= 0) return ParsedDnsAnswer(emptyList(), IspBypassPolicy.MIN_DNS_TTL_SECONDS, rcode = 0)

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

            val resolvedTtl = if (minTtl == Long.MAX_VALUE) IspBypassPolicy.MIN_DNS_TTL_SECONDS else minTtl
            return ParsedDnsAnswer(addresses, resolvedTtl, rcode = 0)
        }

        private fun skipDnsName(packet: ByteArray, startOffset: Int): Int? {
            var offset = startOffset
            var jumps = 0
            while (offset < packet.size && jumps < 16) {
                val len = packet[offset].toInt() and 0xFF
                if (len == 0) return offset + 1
                if ((len and 0xC0) == 0xC0) {
                    if (offset + 1 >= packet.size) return null
                    return offset + 2
                }
                if ((len and 0xC0) != 0) return null
                offset += 1 + len
                jumps++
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
