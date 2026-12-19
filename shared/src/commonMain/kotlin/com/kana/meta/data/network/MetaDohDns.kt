package com.kana.meta.data.network

import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.util.MetaLog
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.platform.HttpClientRole
import com.kana.meta.platform.PlatformHttpEngineFactory
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformSystemDns
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.withLock
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

data class ResolvedIpAddress(
    val address: String,
    val isIpv6: Boolean
)

class MetaDohDns(
    private val isEnabledProvider: () -> Boolean,
    private val dohProviderSupplier: () -> DohProvider,
    private val isOnlineSupplier: () -> Boolean = { true },
    private val hasGlobalIpv6Supplier: () -> Boolean = { false },
    private val isIpv6OnlySupplier: () -> Boolean = { false },
    private val clockElapsedMs: () -> Long = { PlatformTime.elapsedRealtimeMillis() },
    private val systemResolver: (String) -> List<String> = { PlatformSystemDns.resolve(it) },
    private val customDohTransport: (suspend (endpointUrl: String, queryBytes: ByteArray) -> ByteArray?)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private data class CacheEntry(
        val addresses: List<ResolvedIpAddress>,
        val freshUntilMs: Long,
        val staleUntilMs: Long
    )

    private data class NegativeEntry(
        val expiresAtMs: Long,
        val isNxDomain: Boolean,
        val allEndpointsTransportFailed: Boolean = false
    )

    private data class SingleFlightResult(
        val addresses: List<ResolvedIpAddress>,
        val isNxDomain: Boolean,
        val allEndpointsTransportFailed: Boolean = false
    )

    private sealed class DohQueryOutcome {
        data class Success(val addresses: List<ResolvedIpAddress>, val minTtlSeconds: Long) : DohQueryOutcome()
        data class NoData(val ttlSeconds: Long) : DohQueryOutcome()
        data object NxDomain : DohQueryOutcome()
        data object TransportError : DohQueryOutcome()
    }

    private data class RecordBatch(
        val addresses: List<ResolvedIpAddress>,
        val minTtlSeconds: Long,
        val isNxDomain: Boolean,
        val allEndpointsTransportFailed: Boolean = false
    )

    data class ParsedDnsAnswer(
        val addresses: List<ResolvedIpAddress>,
        val minTtlSeconds: Long,
        val rcode: Int = 0,
        val rejectedBogonCount: Int = 0
    )

    private val stateLock = PlatformLock()
    private val cache = HashMap<String, CacheEntry>()
    private val systemResolvedCache = HashMap<String, List<ResolvedIpAddress>>()
    private val negativeCache = HashMap<String, NegativeEntry>()
    private val inFlight = HashMap<String, CompletableDeferred<SingleFlightResult>>()
    private val swrRefreshing = HashSet<String>()
    private val endpointCooldownUntilMs = HashMap<String, Long>()
    private val dnsScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    @Volatile
    private var lastSuccessfulEndpointUrlRef: String? = null

    @Volatile
    private var preferIpv6Family: Boolean = false

    @Volatile
    private var lastFamilyFlipElapsedMs: Long = Long.MIN_VALUE / 4

    val isPreferringIpv6: Boolean
        get() = preferIpv6Family

    val lastSuccessfulEndpointUrl: String?
        get() = lastSuccessfulEndpointUrlRef

    private var bootstrapClientRef: HttpClient? = null
    private var shutDownFlag: Boolean = false
    private var cacheGeneration: Long = 0L

    private fun getOrCreateBootstrapClient(): HttpClient {
        return stateLock.withLock {
            if (shutDownFlag) throw CancellationException("MetaDohDns shutdown")
            bootstrapClientRef ?: HttpClient(PlatformHttpEngineFactory.create(HttpClientRole.DOH_BOOTSTRAP)) {
                expectSuccess = false
            }.also { bootstrapClientRef = it }
        }
    }

    fun clearCache() {
        stateLock.withLock {
            cacheGeneration += 1L
            cache.clear()
            systemResolvedCache.clear()
            negativeCache.clear()
            endpointCooldownUntilMs.clear()
        }
    }

    fun hasDualStackGlobalCandidates(hostname: String): Boolean {
        val normalized = IspBypassPolicy.normalizeHost(hostname)
        if (normalized.isEmpty()) return false
        val cached = stateLock.withLock {
            cache[normalized]?.addresses?.takeIf { it.isNotEmpty() }
                ?: systemResolvedCache[normalized]?.takeIf { it.isNotEmpty() }
        }
        val candidates = cached ?: if (!isEnabledProvider() && isOnlineSupplier()) {
            val sys = resolveSystemAddresses(normalized)
            if (sys.isNotEmpty()) {
                stateLock.withLock { systemResolvedCache[normalized] = sys }
            }
            sys
        } else {
            emptyList()
        }
        return hasGlobalDualStack(candidates)
    }

    fun flipPreferredIpFamilyOn429(
        hasCfClearance: Boolean,
        hasGlobalIpv6: Boolean = hasGlobalIpv6Supplier(),
        customProxyActive: Boolean = false,
        hostname: String = UrlUtils.baseHost()
    ): Boolean {
        if (hasCfClearance || !hasGlobalIpv6 || customProxyActive) {
            return false
        }
        if (!hasDualStackGlobalCandidates(hostname)) {
            return false
        }
        return stateLock.withLock {
            val now = clockElapsedMs()
            val lastFlip = lastFamilyFlipElapsedMs
            if (lastFlip > Long.MIN_VALUE / 8 && (now - lastFlip) < FAMILY_FLIP_COOLDOWN_MS) {
                false
            } else {
                preferIpv6Family = !preferIpv6Family
                lastFamilyFlipElapsedMs = now
                true
            }
        }
    }

    fun resetPreferredIpFamily() {
        stateLock.withLock {
            preferIpv6Family = false
            lastFamilyFlipElapsedMs = Long.MIN_VALUE / 4
        }
    }

    fun orderByPreferredFamily(raw: List<ResolvedIpAddress>): List<ResolvedIpAddress> {
        return if (isIpv6OnlySupplier() || (preferIpv6Family && hasGlobalIpv6Supplier())) {
            orderIpv6First(raw)
        } else {
            orderIpv4First(raw)
        }
    }

    fun evictBootstrapConnections() {
        val old = stateLock.withLock {
            val prev = bootstrapClientRef
            bootstrapClientRef = null
            prev
        }
        if (old != null) {
            runCatching { old.close() }
        }
    }

    fun shutdown() {
        val old = stateLock.withLock {
            shutDownFlag = true
            val prev = bootstrapClientRef
            bootstrapClientRef = null
            prev
        }
        dnsScope.cancel()
        if (old != null) {
            runCatching { old.close() }
        }
    }

    fun resolveOrderedBlocking(hostname: String, forceDoh: Boolean = false): List<String> {
        val normalized = IspBypassPolicy.normalizeHost(hostname)
        if (normalized.isEmpty()) return emptyList()
        parseIpLiteral(normalized)?.let { return listOf(it.address) }

        if (!forceDoh && !isEnabledProvider()) {
            return orderByPreferredFamily(resolveSystemAddresses(normalized)).map { it.address }
        }

        val now = clockElapsedMs()
        val fastCached = stateLock.withLock {
            val entry = cache[normalized]
            if (entry != null && entry.addresses.isNotEmpty()) {
                when {
                    entry.freshUntilMs > now -> entry.addresses to false
                    entry.staleUntilMs > now -> entry.addresses to true
                    else -> null
                }
            } else {
                null
            }
        }
        if (fastCached != null) {
            if (fastCached.second) {
                triggerBackgroundSwrRefresh(normalized)
            }
            return orderByPreferredFamily(fastCached.first).map { it.address }
        }

        return runCatching {
            runBlocking(ioDispatcher) {
                resolveOrdered(normalized, forceDoh)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun resolveOrdered(hostname: String, forceDoh: Boolean = false): List<String> {
        val normalized = IspBypassPolicy.normalizeHost(hostname)
        if (normalized.isEmpty()) return emptyList()
        parseIpLiteral(normalized)?.let { return listOf(it.address) }

        if ((!forceDoh && !isEnabledProvider()) ||
            IspBypassPolicy.isLoopbackOrForbiddenTarget(normalized)
        ) {
            val resolved = resolveSystemAddresses(normalized)
            if (resolved.isNotEmpty()) {
                stateLock.withLock { systemResolvedCache[normalized] = resolved }
            }
            return orderByPreferredFamily(resolved).map { it.address }
        }

        return lookupViaDohWithFallback(normalized, allowSystemFallback = !forceDoh && !isEnabledProvider(), forceDoh = forceDoh)
            .map { it.address }
    }

    private fun resolveSystemAddresses(normalizedHost: String): List<ResolvedIpAddress> {
        val raw = runCatching { systemResolver(normalizedHost) }.getOrNull().orEmpty()
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<ResolvedIpAddress>(raw.size)
        for (ip in raw) {
            val parsed = parseIpLiteral(ip) ?: continue
            out.add(parsed)
        }
        return out
    }

    private fun resolveSystemFiltered(normalizedHost: String): List<ResolvedIpAddress> {
        val raw = resolveSystemAddresses(normalizedHost)
        if (raw.isEmpty()) return emptyList()
        val filtered = raw.filter { !IspBypassPolicy.isLoopbackOrForbiddenTarget(it.address) }
        if (filtered.isNotEmpty()) {
            stateLock.withLock { systemResolvedCache[normalizedHost] = filtered }
        }
        return filtered
    }

    private suspend fun lookupViaDohWithFallback(
        normalizedHost: String,
        allowSystemFallback: Boolean,
        forceDoh: Boolean = false
    ): List<ResolvedIpAddress> {
        val canFallbackToSystem = allowSystemFallback && !isEnabledProvider() && !forceDoh
        val now = clockElapsedMs()
        val cacheCheck = stateLock.withLock {
            val cached = cache[normalizedHost]
            if (cached != null && cached.addresses.isNotEmpty()) {
                when {
                    cached.freshUntilMs > now -> return@withLock Pair(cached.addresses, 1)
                    cached.staleUntilMs > now -> return@withLock Pair(cached.addresses, 2)
                    else -> cache.remove(normalizedHost)
                }
            }
            val neg = negativeCache[normalizedHost]
            if (neg != null) {
                if (neg.expiresAtMs > now) {
                    return@withLock Pair(emptyList<ResolvedIpAddress>(), if (neg.isNxDomain) -1 else if (neg.allEndpointsTransportFailed) -3 else -2)
                }
                negativeCache.remove(normalizedHost)
            }
            null
        }
        if (cacheCheck != null) {
            when (cacheCheck.second) {
                1 -> return orderByPreferredFamily(cacheCheck.first)
                2 -> {
                    triggerBackgroundSwrRefresh(normalizedHost)
                    return orderByPreferredFamily(cacheCheck.first)
                }
                -1 -> return emptyList()
                -2, -3 -> {
                    if (canFallbackToSystem) {
                        val sysFiltered = resolveSystemFiltered(normalizedHost)
                        if (sysFiltered.isNotEmpty()) {
                            return orderByPreferredFamily(sysFiltered)
                        }
                    }
                    return emptyList()
                }
            }
        }

        if (!isOnlineSupplier()) {
            return emptyList()
        }

        val result = resolveSingleFlight(normalizedHost)
        if (result.addresses.isNotEmpty()) {
            return orderByPreferredFamily(result.addresses)
        }
        if (result.isNxDomain) {
            return emptyList()
        }

        val stale = stateLock.withLock { cache[normalizedHost]?.addresses?.takeIf { it.isNotEmpty() } }
        if (stale != null) {
            return orderByPreferredFamily(stale)
        }

        if (canFallbackToSystem) {
            val sysFiltered = resolveSystemFiltered(normalizedHost)
            if (sysFiltered.isNotEmpty()) {
                MetaLog.w("DoH lookup failed for $normalizedHost (blackout=${result.allEndpointsTransportFailed}); using bogon-filtered system DNS fallback")
                return orderByPreferredFamily(sysFiltered)
            }
        }
        return emptyList()
    }

    private fun triggerBackgroundSwrRefresh(normalizedHost: String) {
        if (!isOnlineSupplier()) return
        val added = stateLock.withLock { swrRefreshing.add(normalizedHost) }
        if (!added) return
        dnsScope.launch {
            try {
                resolveSingleFlight(normalizedHost)
            } catch (_: Throwable) {
            } finally {
                stateLock.withLock { swrRefreshing.remove(normalizedHost) }
            }
        }
    }

    private suspend fun resolveSingleFlight(normalizedHost: String): SingleFlightResult {
        val (deferred, isOwner) = stateLock.withLock {
            val existing = inFlight[normalizedHost]
            if (existing != null) {
                existing to false
            } else {
                val created = CompletableDeferred<SingleFlightResult>()
                inFlight[normalizedHost] = created
                created to true
            }
        }
        if (!isOwner) {
            return withTimeoutOrNull(SINGLE_FLIGHT_WAIT_MS) { deferred.await() }
                ?: SingleFlightResult(emptyList(), isNxDomain = false)
        }
        return try {
            val fresh = executeDohResolution(normalizedHost)
            deferred.complete(fresh)
            fresh
        } catch (ce: CancellationException) {
            deferred.complete(SingleFlightResult(emptyList(), isNxDomain = false))
            throw ce
        } catch (_: Throwable) {
            val empty = SingleFlightResult(emptyList(), isNxDomain = false)
            deferred.complete(empty)
            empty
        } finally {
            stateLock.withLock {
                if (inFlight[normalizedHost] === deferred) {
                    inFlight.remove(normalizedHost)
                }
            }
        }
    }

    private suspend fun executeDohResolution(normalizedHost: String): SingleFlightResult {
        val genAtStart = stateLock.withLock { cacheGeneration }
        val provider = dohProviderSupplier()
        val aaaaDeferred = dnsScope.async {
            resolveRecordType(provider, normalizedHost, QTYPE_AAAA)
        }
        val v4Batch = resolveRecordType(provider, normalizedHost, QTYPE_A)
        val waitMs = if (v4Batch.addresses.isNotEmpty()) AAAA_JOIN_WITH_V4_MS else AAAA_JOIN_WITHOUT_V4_MS
        val v6Timed = withTimeoutOrNull(waitMs) {
            aaaaDeferred.await()
        }
        val aaaaTimedOut = v6Timed == null
        val v6Batch = v6Timed ?: RecordBatch(
            addresses = emptyList(),
            minTtlSeconds = IspBypassPolicy.MAX_DNS_TTL_SECONDS,
            isNxDomain = false,
            allEndpointsTransportFailed = false
        )

        if (aaaaTimedOut) {
            dnsScope.launch {
                val lateV6 = withTimeoutOrNull(10_000L) {
                    runCatching { aaaaDeferred.await() }.getOrNull()
                }
                if (lateV6 != null) {
                    mergeLateAaaaIntoCache(normalizedHost, genAtStart, lateV6)
                }
            }
        }

        val combined = ArrayList<ResolvedIpAddress>(v4Batch.addresses.size + v6Batch.addresses.size)
        combined.addAll(v4Batch.addresses)
        combined.addAll(v6Batch.addresses)
        val distinct = combined.distinctBy { it.address }

        if (distinct.isEmpty() && (v4Batch.isNxDomain || v6Batch.isNxDomain)) {
            stateLock.withLock {
                if (cacheGeneration == genAtStart) {
                    negativeCache[normalizedHost] = NegativeEntry(
                        expiresAtMs = clockElapsedMs() + NXDOMAIN_CACHE_MS,
                        isNxDomain = true,
                        allEndpointsTransportFailed = false
                    )
                }
            }
            return SingleFlightResult(emptyList(), isNxDomain = true, allEndpointsTransportFailed = false)
        }

        if (distinct.isNotEmpty()) {
            val minTtlSeconds = minOf(v4Batch.minTtlSeconds, v6Batch.minTtlSeconds)
            val clampedTtl = IspBypassPolicy.clampDnsTtlSeconds(minTtlSeconds)
            val finishNow = clockElapsedMs()
            val freshUntil = finishNow + clampedTtl * 1000L
            stateLock.withLock {
                if (cacheGeneration == genAtStart) {
                    cache[normalizedHost] = CacheEntry(
                        addresses = distinct,
                        freshUntilMs = freshUntil,
                        staleUntilMs = freshUntil + SWR_STALE_WINDOW_MS
                    )
                    negativeCache.remove(normalizedHost)
                }
            }
            return SingleFlightResult(distinct, isNxDomain = false, allEndpointsTransportFailed = false)
        }

        val blackout = v4Batch.allEndpointsTransportFailed && v6Batch.allEndpointsTransportFailed
        stateLock.withLock {
            if (cacheGeneration == genAtStart) {
                negativeCache[normalizedHost] = NegativeEntry(
                    expiresAtMs = clockElapsedMs() + TRANSIENT_FAIL_BACKOFF_MS,
                    isNxDomain = false,
                    allEndpointsTransportFailed = blackout
                )
            }
        }
        return SingleFlightResult(emptyList(), isNxDomain = false, allEndpointsTransportFailed = blackout)
    }

    private fun mergeLateAaaaIntoCache(
        normalizedHost: String,
        expectedGeneration: Long,
        lateV6: RecordBatch
    ) {
        if (lateV6.addresses.isEmpty()) return
        val clampedV6Ttl = IspBypassPolicy.clampDnsTtlSeconds(lateV6.minTtlSeconds)
        val now = clockElapsedMs()
        val v6FreshUntil = now + clampedV6Ttl * 1000L
        val v6StaleUntil = v6FreshUntil + SWR_STALE_WINDOW_MS
        stateLock.withLock {
            if (cacheGeneration != expectedGeneration) return@withLock
            val existing = cache[normalizedHost]
            if (existing != null && existing.addresses.isNotEmpty()) {
                val merged = ArrayList<ResolvedIpAddress>(existing.addresses.size + lateV6.addresses.size)
                merged.addAll(existing.addresses)
                merged.addAll(lateV6.addresses)
                cache[normalizedHost] = existing.copy(
                    addresses = merged.distinctBy { it.address },
                    freshUntilMs = minOf(existing.freshUntilMs, v6FreshUntil),
                    staleUntilMs = minOf(existing.staleUntilMs, v6StaleUntil)
                )
            } else {
                cache[normalizedHost] = CacheEntry(
                    addresses = lateV6.addresses.distinctBy { it.address },
                    freshUntilMs = v6FreshUntil,
                    staleUntilMs = v6StaleUntil
                )
            }
            negativeCache.remove(normalizedHost)
        }
    }

    private suspend fun resolveRecordType(
        provider: DohProvider,
        normalizedHost: String,
        qtype: Int
    ): RecordBatch {
        val orderedEndpoints = prioritizeHealthyEndpoints(provider.orderedEndpoints(), clockElapsedMs())
        val resolved = ArrayList<ResolvedIpAddress>(4)
        var minTtlSeconds = IspBypassPolicy.MAX_DNS_TTL_SECONDS
        var sawNxDomain = false
        var attempted = 0
        var transportErrors = 0
        for (endpoint in orderedEndpoints) {
            attempted++
            when (val outcome = queryEndpoint(endpoint, normalizedHost, qtype)) {
                is DohQueryOutcome.Success -> {
                    stateLock.withLock { endpointCooldownUntilMs.remove(endpoint) }
                    lastSuccessfulEndpointUrlRef = endpoint
                    resolved.addAll(outcome.addresses)
                    if (outcome.minTtlSeconds in 1L..minTtlSeconds) {
                        minTtlSeconds = outcome.minTtlSeconds
                    }
                    break
                }
                is DohQueryOutcome.NoData -> {
                    stateLock.withLock { endpointCooldownUntilMs.remove(endpoint) }
                    break
                }
                DohQueryOutcome.NxDomain -> {
                    stateLock.withLock { endpointCooldownUntilMs.remove(endpoint) }
                    sawNxDomain = true
                    break
                }
                DohQueryOutcome.TransportError -> {
                    transportErrors++
                    stateLock.withLock {
                        endpointCooldownUntilMs[endpoint] = clockElapsedMs() + ENDPOINT_COOLDOWN_MS
                    }
                }
            }
        }
        return RecordBatch(
            addresses = resolved,
            minTtlSeconds = minTtlSeconds,
            isNxDomain = sawNxDomain,
            allEndpointsTransportFailed = attempted > 0 && transportErrors == attempted
        )
    }

    private fun prioritizeHealthyEndpoints(raw: List<String>, nowMs: Long): List<String> {
        if (raw.size <= 1) return raw
        val healthy = ArrayList<String>(raw.size)
        val cooled = ArrayList<String>(raw.size)
        stateLock.withLock {
            for (ep in raw) {
                val until = endpointCooldownUntilMs[ep] ?: 0L
                if (until > nowMs) {
                    cooled.add(ep)
                } else {
                    healthy.add(ep)
                }
            }
        }
        healthy.addAll(cooled)
        return healthy
    }

    private suspend fun queryEndpoint(
        endpointUrl: String,
        hostname: String,
        qtype: Int
    ): DohQueryOutcome {
        val queryBytes = buildDnsQueryPacket(
            hostname = hostname,
            qtype = qtype,
            txId = 0
        ) ?: return DohQueryOutcome.NoData(IspBypassPolicy.MIN_DNS_TTL_SECONDS)

        return try {
            val body = if (customDohTransport != null) {
                customDohTransport.invoke(endpointUrl, queryBytes)
                    ?: return DohQueryOutcome.TransportError
            } else {
                val resp = getOrCreateBootstrapClient().post(endpointUrl) {
                    header(HttpHeaders.Accept, DNS_MESSAGE_MIME)
                    contentType(ContentType.parse(DNS_MESSAGE_MIME))
                    setBody(queryBytes)
                }
                if (!resp.status.isSuccess()) return DohQueryOutcome.TransportError
                val declaredLen = resp.contentLength()
                if (declaredLen != null && declaredLen > MAX_DOH_RESPONSE_BYTES.toLong()) {
                    return DohQueryOutcome.TransportError
                }
                val channel = resp.bodyAsChannel()
                val rawBuf = ByteArray(MAX_DOH_RESPONSE_BYTES + 1)
                var totalRead = 0
                val scratch = ByteArray(4096)
                while (totalRead <= MAX_DOH_RESPONSE_BYTES) {
                    val n = channel.readAvailable(scratch, 0, minOf(scratch.size, (MAX_DOH_RESPONSE_BYTES + 1) - totalRead))
                    if (n < 0) break
                    if (n > 0) {
                        scratch.copyInto(rawBuf, totalRead, 0, n)
                        totalRead += n
                    }
                }
                if (totalRead > MAX_DOH_RESPONSE_BYTES) return DohQueryOutcome.TransportError
                rawBuf.copyOf(totalRead)
            }
            val parsed = parseDnsResponsePacket(body, qtype)
                ?: return DohQueryOutcome.TransportError
            when {
                parsed.rcode == RCODE_NXDOMAIN -> DohQueryOutcome.NxDomain
                parsed.rcode != 0 -> DohQueryOutcome.TransportError
                parsed.addresses.isEmpty() && parsed.rejectedBogonCount > 0 -> DohQueryOutcome.TransportError
                parsed.addresses.isEmpty() -> DohQueryOutcome.NoData(parsed.minTtlSeconds)
                else -> DohQueryOutcome.Success(parsed.addresses, parsed.minTtlSeconds)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            DohQueryOutcome.TransportError
        }
    }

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
        private const val MAX_DOH_RESPONSE_BYTES: Int = 65_536
        private const val DNS_MESSAGE_MIME: String = "application/dns-message"

        fun orderIpv4First(raw: List<ResolvedIpAddress>): List<ResolvedIpAddress> {
            if (raw.size <= 1) return raw
            val v4 = ArrayList<ResolvedIpAddress>(raw.size)
            val v6 = ArrayList<ResolvedIpAddress>(raw.size)
            for (addr in raw) {
                if (!addr.isIpv6) v4.add(addr) else v6.add(addr)
            }
            v4.addAll(v6)
            return v4
        }

        fun orderIpv6First(raw: List<ResolvedIpAddress>): List<ResolvedIpAddress> {
            if (raw.size <= 1) return raw
            val v6 = ArrayList<ResolvedIpAddress>(raw.size)
            val v4 = ArrayList<ResolvedIpAddress>(raw.size)
            for (addr in raw) {
                if (addr.isIpv6) v6.add(addr) else v4.add(addr)
            }
            v6.addAll(v4)
            return v6
        }

        fun parseIpLiteral(raw: String): ResolvedIpAddress? {
            val clean = raw.trim().removePrefix("[").removeSuffix("]")
            if (clean.isEmpty()) return null
            IspBypassPolicy.parseStrictIpv4Bytes(clean)?.let {
                return ResolvedIpAddress(clean, isIpv6 = false)
            }
            if (clean.contains(':')) {
                val zoneIdx = clean.indexOf('%')
                val noZone = if (zoneIdx >= 0) clean.substring(0, zoneIdx) else clean
                IspBypassPolicy.parseStrictIpv6Bytes(noZone)?.let {
                    return ResolvedIpAddress(noZone, isIpv6 = true)
                }
            }
            return null
        }

        fun isValidGlobalIpv4Candidate(ip: String): Boolean {
            val b = IspBypassPolicy.parseStrictIpv4Bytes(ip) ?: return false
            return !IspBypassPolicy.isForbiddenIpv4Bytes(b)
        }

        fun isValidGlobalIpv6Candidate(ip: String): Boolean {
            val b = IspBypassPolicy.parseStrictIpv6Bytes(ip) ?: return false
            if (IspBypassPolicy.isRfc6052Nat64Bytes(b)) return false
            return IspBypassPolicy.isGlobalUnicastIpv6Bytes(b)
        }

        fun hasGlobalDualStack(addresses: List<ResolvedIpAddress>): Boolean {
            var hasV4 = false
            var hasV6 = false
            for (addr in addresses) {
                if (!addr.isIpv6) {
                    if (!hasV4 && isValidGlobalIpv4Candidate(addr.address)) hasV4 = true
                } else {
                    if (!hasV6 && isValidGlobalIpv6Candidate(addr.address)) hasV6 = true
                }
                if (hasV4 && hasV6) return true
            }
            return false
        }

        fun buildDnsQueryPacket(hostname: String, qtype: Int, txId: Int = 0): ByteArray? {
            val clean = hostname.trim().trimEnd('.').lowercase()
            if (clean.isEmpty() || clean.length > 253) return null
            val labels = clean.split('.')
            val encodedLabels = ArrayList<ByteArray>(labels.size)
            var labelsBytesLen = 0
            for (label in labels) {
                val bytes = label.encodeToByteArray()
                if (bytes.isEmpty() || bytes.size > 63) return null
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    if (v > 0x7F) return null
                }
                encodedLabels.add(bytes)
                labelsBytesLen += 1 + bytes.size
            }
            val out = ByteArray(12 + labelsBytesLen + 1 + 4)
            out[0] = ((txId ushr 8) and 0xFF).toByte()
            out[1] = (txId and 0xFF).toByte()
            out[2] = 0x01
            out[3] = 0x00
            out[4] = 0x00
            out[5] = 0x01
            var pos = 12
            for (lb in encodedLabels) {
                out[pos++] = lb.size.toByte()
                lb.copyInto(out, destinationOffset = pos)
                pos += lb.size
            }
            out[pos++] = 0x00
            out[pos++] = ((qtype ushr 8) and 0xFF).toByte()
            out[pos++] = (qtype and 0xFF).toByte()
            out[pos++] = 0x00
            out[pos] = 0x01
            return out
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

            val addresses = ArrayList<ResolvedIpAddress>(anCount.coerceAtMost(16))
            var minTtl = Long.MAX_VALUE
            var rejectedBogons = 0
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
                        if (IspBypassPolicy.isForbiddenIpv4Bytes(rawIp)) {
                            rejectedBogons++
                        } else {
                            addresses.add(ResolvedIpAddress(IspBypassPolicy.formatIpv4Bytes(rawIp), isIpv6 = false))
                            if (ttl < minTtl) minTtl = ttl
                        }
                    } else if (expectedQtype == QTYPE_AAAA && rdLen == 16) {
                        val rawIp = packet.copyOfRange(rdataStart, rdataEnd)
                        if (IspBypassPolicy.isForbiddenIpv6Bytes(rawIp)) {
                            rejectedBogons++
                        } else {
                            addresses.add(ResolvedIpAddress(IspBypassPolicy.formatIpv6Bytes(rawIp), isIpv6 = true))
                            if (ttl < minTtl) minTtl = ttl
                        }
                    }
                }
                offset = rdataEnd
            }

            val resolvedTtl = if (minTtl == Long.MAX_VALUE) IspBypassPolicy.MIN_DNS_TTL_SECONDS else minTtl
            return ParsedDnsAnswer(addresses, resolvedTtl, rcode = 0, rejectedBogonCount = rejectedBogons)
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
