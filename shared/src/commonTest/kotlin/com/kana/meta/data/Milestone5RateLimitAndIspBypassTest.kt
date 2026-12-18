package com.kana.meta.data

import com.kana.meta.core.model.Language
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.core.model.SortType
import com.kana.meta.core.model.TagType
import com.kana.meta.core.model.TitleType
import com.kana.meta.core.policy.ApiRequestPriority
import com.kana.meta.core.policy.CustomProxyType
import com.kana.meta.core.policy.CustomUpstreamProxyConfig
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.IspBypassMode
import com.kana.meta.core.policy.IspBypassPolicy
import com.kana.meta.core.policy.NhentaiRateLimiter
import com.kana.meta.core.policy.OnlineQueryCompiler
import com.kana.meta.core.policy.RateLimitBucket
import com.kana.meta.core.policy.TlsClientHelloDesync
import com.kana.meta.data.db.EntriesDatabaseHelper
import com.kana.meta.data.db.MetaDatabase
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HostFilteredCookieJar
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.MetaDohDns
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.network.ResolvedIpAddress
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.prefs.SearchHistoryStore
import com.kana.meta.data.prefs.SettingsStore
import com.kana.meta.data.storage.BackupManager
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformFs
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformTime
import com.kana.meta.platform.PlatformZip
import com.kana.meta.platform.withLock
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone5RateLimitAndIspBypassTest {

    @Test
    fun rateLimiterClassifiesAll15BucketsAndEnforcesGcraSpeculativeReserve() = runTest {
        assertEquals(15, RateLimitBucket.entries.size)
        assertEquals(RateLimitBucket.SEARCH, NhentaiRateLimiter.classify("GET", "/api/v2/search"))
        assertEquals(RateLimitBucket.GALLERIES_LIST, NhentaiRateLimiter.classify("GET", "/api/v2/galleries"))
        assertEquals(RateLimitBucket.GALLERIES_POPULAR, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/popular"))
        assertEquals(RateLimitBucket.GALLERIES_TAGGED, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/tagged"))
        assertEquals(RateLimitBucket.GALLERY_RANDOM, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/random"))
        assertEquals(RateLimitBucket.GALLERY_DETAIL, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/177013"))
        assertEquals(RateLimitBucket.GALLERY_RELATED, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/177013/related"))
        assertEquals(RateLimitBucket.GALLERY_COMMENTS, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/177013/comments"))
        assertEquals(RateLimitBucket.GALLERY_COMMENT_COUNT, NhentaiRateLimiter.classify("GET", "/api/v2/galleries/177013/comments/count"))
        assertEquals(RateLimitBucket.FAVORITES_READ, NhentaiRateLimiter.classify("GET", "/api/v2/favorites"))
        assertEquals(RateLimitBucket.FAVORITE_WRITE, NhentaiRateLimiter.classify("POST", "/api/v2/galleries/177013/favorite"))
        assertEquals(RateLimitBucket.FAVORITE_WRITE, NhentaiRateLimiter.classify("DELETE", "/api/v2/galleries/177013/favorite"))
        assertEquals(RateLimitBucket.USER_PROFILE, NhentaiRateLimiter.classify("GET", "/api/v2/users/42"))
        assertEquals(RateLimitBucket.TAGS_READ, NhentaiRateLimiter.classify("GET", "/api/v2/tags/12"))
        assertEquals(RateLimitBucket.TAGS_IDS, NhentaiRateLimiter.classify("GET", "/api/v2/tags/ids"))
        assertEquals(RateLimitBucket.TAGS_SEARCH, NhentaiRateLimiter.classify("GET", "/api/v2/tags/search"))

        var clockMs = 1_000_000L
        val delays = mutableListOf<Long>()
        val limiter = NhentaiRateLimiter(
            clockElapsedMs = { clockMs },
            delayFn = { ms ->
                delays.add(ms)
                clockMs += ms
            },
            retryJitterMsProvider = { 160L }
        )

        repeat(4) {
            limiter.execute<Pair<Int, String?>>(
                host = "nhentai.net",
                method = "GET",
                encodedPath = "/api/v2/galleries/popular",
                isAuthenticated = false,
                priority = ApiRequestPriority.FOREGROUND,
                statusExtractor = { it.first },
                retryAfterExtractor = { it.second }
            ) { 200 to null }
        }
        assertTrue(limiter.currentWindowUsage(RateLimitBucket.GALLERIES_POPULAR) == 4)
        assertFalse(limiter.hasSpeculativeHeadroom(RateLimitBucket.GALLERIES_POPULAR, isAuthenticated = false))

        assertFailsWith<MetaApiException> {
            limiter.execute<Pair<Int, String?>>(
                host = "nhentai.net",
                method = "GET",
                encodedPath = "/api/v2/galleries/popular",
                isAuthenticated = false,
                priority = ApiRequestPriority.BACKGROUND_SPECULATIVE,
                statusExtractor = { it.first },
                retryAfterExtractor = { it.second }
            ) { 200 to null }
        }

        val prevTime = clockMs
        limiter.execute<Pair<Int, String?>>(
            host = "nhentai.net",
            method = "GET",
            encodedPath = "/api/v2/galleries/popular",
            isAuthenticated = false,
            priority = ApiRequestPriority.FOREGROUND,
            statusExtractor = { it.first },
            retryAfterExtractor = { it.second }
        ) { 200 to null }
        assertTrue(clockMs > prevTime, "GCRA spacing should delay calls beyond burst allowance")
        assertTrue(delays.isNotEmpty())
    }

    @Test
    fun rateLimiterReplaysSingleGet429NeverReplaysPost429AndRefundsCanceledAttempt() = runTest {
        var clockMs = 2_000_000L
        var callbackCount = 0
        val limiter = NhentaiRateLimiter(
            clockElapsedMs = { clockMs },
            delayFn = { ms -> clockMs += ms },
            onRateLimited429 = { _, _, _ -> callbackCount++ },
            retryJitterMsProvider = { 200L }
        )

        var getCalls = 0
        val getResult = limiter.execute<Pair<Int, String?>>(
            host = "nhentai.net",
            method = "GET",
            encodedPath = "/api/v2/galleries/1001",
            isAuthenticated = true,
            priority = ApiRequestPriority.FOREGROUND,
            statusExtractor = { it.first },
            retryAfterExtractor = { it.second }
        ) {
            getCalls++
            if (getCalls == 1) 429 to "1" else 200 to null
        }
        assertEquals(200, getResult.first)
        assertEquals(2, getCalls)
        assertEquals(0, callbackCount)

        limiter.clearCooldownsForHostSwitch()
        var postCalls = 0
        val postResult = limiter.execute<Pair<Int, String?>>(
            host = "nhentai.net",
            method = "POST",
            encodedPath = "/api/v2/galleries/1001/favorite",
            isAuthenticated = true,
            priority = ApiRequestPriority.FOREGROUND,
            statusExtractor = { it.first },
            retryAfterExtractor = { it.second }
        ) {
            postCalls++
            429 to "2"
        }
        assertEquals(429, postResult.first)
        assertEquals(1, postCalls, "Non-idempotent POST 429 must never auto-replay")
        assertEquals(1, callbackCount)

        limiter.clearCooldownsForHostSwitch()
        val beforeCancelUsage = limiter.currentWindowUsage(RateLimitBucket.SEARCH)
        assertFailsWith<CancellationException> {
            limiter.execute<Pair<Int, String?>>(
                host = "nhentai.net",
                method = "GET",
                encodedPath = "/api/v2/search",
                isAuthenticated = false,
                priority = ApiRequestPriority.FOREGROUND,
                statusExtractor = { it.first },
                retryAfterExtractor = { it.second }
            ) {
                throw CancellationException("caller canceled")
            }
        }
        assertEquals(beforeCancelUsage, limiter.currentWindowUsage(RateLimitBucket.SEARCH))
    }

    @Test
    fun taggedOffloadCoalescingAndDetailedFavoriteResultWorkEndToEnd() = runTest {
        val hitPaths = mutableListOf<String>()
        val lock = com.kana.meta.platform.PlatformLock()
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        val apiEngine = MockEngine { req ->
            val path = req.url.encodedPath
            lock.withLock { hitPaths.add(path) }
            when (path) {
                "/api/v2/galleries/tagged", "/api/v2/search" -> respond(
                    content = """{"result":[{"id":555,"media_id":"999","title":"Tagged Sample","thumbnail":"/t.webp","cover":"/c.webp","num_pages":12,"tag_ids":[12227]}],"num_pages":1}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                "/api/v2/galleries/777" -> {
                    delay(20L)
                    respond(
                        content = """{"id":777,"media_id":"888","title":{"english":"Coalesced","japanese":"Coalesced","pretty":"Coalesced"},"images":{"pages":[{"t":"w","w":800,"h":1200}],"cover":{"t":"w","w":350,"h":500},"thumbnail":{"t":"w","w":250,"h":350}},"num_pages":1,"num_favorites":5,"tags":[],"upload_date":1700000000}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                "/api/v2/galleries/random" -> respond(
                    content = """{"id":888}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                "/api/v2/galleries/888" -> respond(
                    content = """{"id":888,"media_id":"889","title":{"english":"Random","japanese":"Random","pretty":"Random"},"images":{"pages":[{"t":"w","w":800,"h":1200}],"cover":{"t":"w","w":350,"h":500},"thumbnail":{"t":"w","w":250,"h":350}},"num_pages":1,"num_favorites":1,"tags":[],"upload_date":1700000000}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                "/api/v2/galleries/777/favorite" -> respond(
                    content = """{"error":"slow down"}""",
                    status = HttpStatusCode.TooManyRequests,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                        HttpHeaders.RetryAfter to listOf("12")
                    )
                )
                else -> respond("{}", HttpStatusCode.NotFound)
            }
        }
        val provider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = apiEngine,
            authEngine = apiEngine,
            imageEngine = apiEngine
        )
        val api = NhentaiApi(
            httpProvider = provider,
            exactTagIdLookup = { type, name -> if (type == TagType.TAG && name == "sole female") 35762 else 0 }
        )

        val langFeed = api.fetchHomeFeed(page = 1, sort = SortType.RECENT_ALL_TIME, feedLanguage = Language.ENGLISH, globalTags = emptyList(), titleType = TitleType.PRETTY)
        assertEquals(1, langFeed.galleries.size)
        assertEquals("/api/v2/galleries/tagged", hitPaths.last())

        val singleSearch = api.searchGalleries(rawQuery = "tag:\"sole female\"", page = 1, sort = SortType.POPULAR_ALL_TIME, titleType = TitleType.PRETTY)
        assertEquals(1, singleSearch.galleries.size)
        assertEquals("/api/v2/galleries/tagged", hitPaths.last())

        val multiSearch = api.searchGalleries(rawQuery = "english -yaoi", page = 1, sort = SortType.RECENT_ALL_TIME, titleType = TitleType.PRETTY)
        assertEquals(1, multiSearch.galleries.size)
        assertEquals("/api/v2/search", hitPaths.last())

        val (d1, d2) = coroutineScope {
            listOf(
                async { api.fetchGalleryDetail(777, includeRelatedAndFav = false) },
                async { api.fetchGalleryDetail(777, includeRelatedAndFav = false) }
            ).awaitAll()
        }
        assertEquals(777, d1.id)
        assertEquals(777, d2.id)
        assertEquals(1, hitPaths.count { it == "/api/v2/galleries/777" })

        val r1 = api.fetchRandomGallery().id
        val r2 = api.fetchRandomGallery().id
        assertEquals(888, r1)
        assertEquals(888, r2)
        assertEquals(2, hitPaths.count { it == "/api/v2/galleries/random" })

        val favRes = api.setOnlineFavoriteDetailed(777, favorite = true)
        assertEquals(429, favRes.statusCode)
        assertFalse(favRes.ok)
        assertEquals(12, favRes.retryAfterSeconds)

        provider.close()
    }

    @Test
    fun ispBypassPolicyBogonsCompoundTldAndTlsClientHelloDesyncMatchSpec() {
        assertEquals(byteArrayOf(8, 8, 8, 8).toList(), IspBypassPolicy.parseStrictIpv4Bytes("8.8.8.8")?.toList())
        assertNull(IspBypassPolicy.parseStrictIpv4Bytes("256.1.1.1"))
        assertTrue(IspBypassPolicy.isForbiddenIpv4Bytes(byteArrayOf(127, 0, 0, 1)))
        assertTrue(IspBypassPolicy.isForbiddenIpv4Bytes(byteArrayOf(10, 0, 0, 5)))
        assertTrue(IspBypassPolicy.isForbiddenIpv4Bytes(byteArrayOf(169.toByte(), 254.toByte(), 1, 1)))
        assertFalse(IspBypassPolicy.isForbiddenIpv4Bytes(byteArrayOf(104, 16, 1, 1)))

        val cloudflareV6 = IspBypassPolicy.parseStrictIpv6Bytes("2606:4700::6810:101")
        assertNotNull(cloudflareV6)
        assertTrue(IspBypassPolicy.isGlobalUnicastIpv6Bytes(cloudflareV6))
        assertFalse(IspBypassPolicy.isForbiddenIpv6Bytes(cloudflareV6))

        val nat64V6 = IspBypassPolicy.parseStrictIpv6Bytes("64:ff9b::10.0.0.1")
        assertNotNull(nat64V6)
        assertTrue(IspBypassPolicy.isRfc6052Nat64Bytes(nat64V6))
        assertTrue(IspBypassPolicy.isForbiddenIpv6Bytes(nat64V6))

        val hello = buildSyntheticClientHello("i.nhentai.net")
        assertTrue(TlsClientHelloDesync.isTlsClientHello(hello, hello.size))
        val sniRange = TlsClientHelloDesync.findSniRange(hello, hello.size)
        assertNotNull(sniRange)
        assertEquals("i.nhentai.net", hello.decodeToString(sniRange.first, sniRange.last + 1))

        val splitOffset = TlsClientHelloDesync.computeSniSplitOffset(hello, hello.size)
        assertTrue(splitOffset in (sniRange.first - 5) until (sniRange.last - 5 + 1))
        val splitRecords = TlsClientHelloDesync.splitTlsRecordAt(hello, hello.size, splitOffset)
        assertNotNull(splitRecords)
        val (recA, recB) = splitRecords
        assertEquals(0x16, recA[0].toInt() and 0xFF)
        assertEquals(0x16, recB[0].toInt() and 0xFF)
        val payloadA = recA.copyOfRange(5, recA.size)
        val payloadB = recB.copyOfRange(5, recB.size)
        assertEquals(hello.copyOfRange(5, hello.size).toList(), (payloadA + payloadB).toList())

        val proxy = CustomUpstreamProxyConfig(CustomProxyType.SOCKS5, "10.0.0.2", 1080, "alice", "s3cr3t")
        assertNull(proxy.validationError(9090))
        assertFalse(proxy.redactedSummary().contains("s3cr3t"))
        assertFalse(proxy.redactedSummary().contains("alice"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun metaDohDnsParsesWirePacketsFiltersBogonsAndFlipsFamilyOn429() = runTest {
        val query = MetaDohDns.buildDnsQueryPacket("nhentai.net", qtype = 1, txId = 0x1234)
        assertNotNull(query)
        val respPacket = buildTestDnsAnswerPacket(
            query = query,
            records = listOf(
                1 to byteArrayOf(127, 0, 0, 1),
                1 to byteArrayOf(104, 16, 123, 45)
            ),
            ttlSeconds = 120L
        )
        val parsed = MetaDohDns.parseDnsResponsePacket(respPacket, expectedQtype = 1)
        assertNotNull(parsed)
        assertEquals(1, parsed.rejectedBogonCount)
        assertEquals(listOf("104.16.123.45"), parsed.addresses.map { it.address })
        assertEquals(120L, parsed.minTtlSeconds)

        var familyFlipDns: MetaDohDns? = null
        familyFlipDns = MetaDohDns(
            isEnabledProvider = { true },
            dohProviderSupplier = { DohProvider.CLOUDFLARE },
            hasGlobalIpv6Supplier = { true },
            customDohTransport = { _, req ->
                val qtype = ((req[req.size - 4].toInt() and 0xFF) shl 8) or (req[req.size - 3].toInt() and 0xFF)
                if (qtype == 1) {
                    buildTestDnsAnswerPacket(req, listOf(1 to byteArrayOf(104, 16, 1, 2)), 180L)
                } else {
                    val v6 = IspBypassPolicy.parseStrictIpv6Bytes("2606:4700::6810:102")!!
                    buildTestDnsAnswerPacket(req, listOf(28 to v6), 180L)
                }
            },
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )
        val initialOrdered = familyFlipDns.resolveOrdered("nhentai.net", forceDoh = true)
        assertEquals("104.16.1.2", initialOrdered.first())
        val flippedToV6 = familyFlipDns.flipPreferredIpFamilyOn429(
            hasCfClearance = false,
            hasGlobalIpv6 = true,
            customProxyActive = false
        )
        assertTrue(flippedToV6, "Expected IPv4/IPv6 dual-stack flip on 429; resolved=$initialOrdered")
        assertTrue(familyFlipDns.isPreferringIpv6)
        val v6Ordered = familyFlipDns.resolveOrdered("nhentai.net", forceDoh = true)
        assertTrue(v6Ordered.first().contains(":"))
        val blockedWithCf = familyFlipDns.flipPreferredIpFamilyOn429(
            hasCfClearance = true,
            hasGlobalIpv6 = true,
            customProxyActive = false
        )
        assertFalse(blockedWithCf, "Must preserve IP family when cf_clearance binds IP")
        familyFlipDns.shutdown()
    }

    @Test
    fun backupExcludesProxyUsernameAndPasswordOnExportAndImport() = runTest {
        val fs = PlatformFs.fileSystem
        val root = PlatformPaths.cacheDir / "m5_backup_proxy_redact_${PlatformTime.currentTimeMillis()}"
        fs.createDirectories(root)
        try {
            val dbHelper = EntriesDatabaseHelper(root / "Entries.db")
            val database = MetaDatabase(dbHelper)
            val storeA = InMemoryKeyValueStore()
            val proxyAuthA = InMemoryKeyValueStore()
            val settingsA = SettingsStore(storeA, proxyAuthPrefs = proxyAuthA)
            settingsA.setIspBypassEnabled(true)
            settingsA.setIspBypassModeForProfile(isCellular = false, mode = IspBypassMode.TCP_SNI_SPLIT)
            settingsA.setCustomProxy(
                CustomUpstreamProxyConfig(
                    type = CustomProxyType.HTTP,
                    host = "proxy.example.org",
                    port = 8080,
                    username = "secretUser",
                    password = "superSecretPassword!"
                )
            )
            val backupMgrA = BackupManager(
                database = database,
                settingsStore = settingsA,
                searchHistoryStore = SearchHistoryStore(InMemoryKeyValueStore()),
                appSupportDir = root / "appA"
            )
            val backupZip = root / "export.zip"
            val exportRes = backupMgrA.exportToPath(backupZip)
            assertTrue(exportRes.success, exportRes.message)
            val zipBytes = fs.read(backupZip) { readByteArray() }.decodeToString()
            assertFalse(zipBytes.contains("secretUser"))
            assertFalse(zipBytes.contains("superSecretPassword!"))

            val tamperedZip = root / "tampered.zip"
            val rewritten = LinkedHashMap<String, ByteArray>()
            PlatformZip.readZipEntries(backupZip) { name, readBytes ->
                val raw = readBytes()
                if (name == "Settings.json") {
                    val text = raw.decodeToString()
                    val injected = text.trimEnd().removeSuffix("}") +
                        ""","custom_proxy_username":"injectedUser","custom_proxy_password":"injectedPass"}"""
                    rewritten[name] = injected.encodeToByteArray()
                } else {
                    rewritten[name] = raw
                }
            }
            PlatformZip.writeZip(tamperedZip) { writer ->
                for ((name, bytes) in rewritten) {
                    writer.writeEntryBytes(name, bytes)
                }
            }

            val dbHelperB = EntriesDatabaseHelper(root / "EntriesB.db")
            val settingsB = SettingsStore(InMemoryKeyValueStore(), proxyAuthPrefs = InMemoryKeyValueStore())
            val backupMgrB = BackupManager(
                database = MetaDatabase(dbHelperB),
                settingsStore = settingsB,
                searchHistoryStore = SearchHistoryStore(InMemoryKeyValueStore()),
                appSupportDir = root / "appB"
            )
            val importRes = backupMgrB.importFromPath(tamperedZip)
            assertTrue(importRes.success, importRes.message)
            assertTrue(settingsB.current.ispBypassEnabled)
            assertEquals("proxy.example.org", settingsB.current.customProxyHost)
            assertEquals(8080, settingsB.current.customProxyPort)
            assertEquals("", settingsB.current.customProxyUsername)
            assertEquals("", settingsB.current.customProxyPassword)
            dbHelper.close()
            dbHelperB.close()
        } finally {
            runCatching { fs.deleteRecursively(root) }
        }
    }

    private fun buildSyntheticClientHello(sniHost: String): ByteArray {
        val hostBytes = sniHost.encodeToByteArray()
        val sniEntryLen = 1 + 2 + hostBytes.size
        val sniListLen = sniEntryLen
        val sniExtDataLen = 2 + sniListLen
        val extensionsLen = 4 + sniExtDataLen

        val body = ArrayList<Byte>()
        body.add(0x03); body.add(0x03)
        repeat(32) { body.add(0x11) }
        body.add(0x00)
        body.add(0x00); body.add(0x02)
        body.add(0x13); body.add(0x01)
        body.add(0x01); body.add(0x00)
        body.add(((extensionsLen ushr 8) and 0xFF).toByte())
        body.add((extensionsLen and 0xFF).toByte())
        body.add(0x00); body.add(0x00)
        body.add(((sniExtDataLen ushr 8) and 0xFF).toByte())
        body.add((sniExtDataLen and 0xFF).toByte())
        body.add(((sniListLen ushr 8) and 0xFF).toByte())
        body.add((sniListLen and 0xFF).toByte())
        body.add(0x00)
        body.add(((hostBytes.size ushr 8) and 0xFF).toByte())
        body.add((hostBytes.size and 0xFF).toByte())
        for (b in hostBytes) body.add(b)

        val hsLen = body.size
        val recLen = 4 + hsLen
        val out = ByteArray(5 + recLen)
        out[0] = 0x16; out[1] = 0x03; out[2] = 0x01
        out[3] = ((recLen ushr 8) and 0xFF).toByte()
        out[4] = (recLen and 0xFF).toByte()
        out[5] = 0x01
        out[6] = ((hsLen ushr 16) and 0xFF).toByte()
        out[7] = ((hsLen ushr 8) and 0xFF).toByte()
        out[8] = (hsLen and 0xFF).toByte()
        for (i in body.indices) {
            out[9 + i] = body[i]
        }
        return out
    }

    private fun buildTestDnsAnswerPacket(
        query: ByteArray,
        records: List<Pair<Int, ByteArray>>,
        ttlSeconds: Long
    ): ByteArray {
        val out = ArrayList<Byte>(query.size + records.size * 28)
        for (b in query) out.add(b)
        out[2] = 0x81.toByte()
        out[3] = 0x80.toByte()
        out[6] = ((records.size ushr 8) and 0xFF).toByte()
        out[7] = (records.size and 0xFF).toByte()
        for ((rtype, rdata) in records) {
            out.add(0xC0.toByte()); out.add(0x0C)
            out.add(((rtype ushr 8) and 0xFF).toByte()); out.add((rtype and 0xFF).toByte())
            out.add(0x00); out.add(0x01)
            out.add(((ttlSeconds ushr 24) and 0xFF).toByte())
            out.add(((ttlSeconds ushr 16) and 0xFF).toByte())
            out.add(((ttlSeconds ushr 8) and 0xFF).toByte())
            out.add((ttlSeconds and 0xFF).toByte())
            out.add(((rdata.size ushr 8) and 0xFF).toByte()); out.add((rdata.size and 0xFF).toByte())
            for (b in rdata) out.add(b)
        }
        return out.toByteArray()
    }
}
