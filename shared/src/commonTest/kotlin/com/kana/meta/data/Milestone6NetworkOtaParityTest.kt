package com.kana.meta.data

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.model.AuthUserInfo
import com.kana.meta.core.model.GalleryDetail
import com.kana.meta.core.model.Language
import com.kana.meta.core.model.LocalGalleryItem
import com.kana.meta.core.model.Tag
import com.kana.meta.core.model.TagList
import com.kana.meta.core.model.TagType
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.DohProvider
import com.kana.meta.core.policy.NhentaiRateLimiter
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HostFilteredCookieJar
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.MetaDohDns
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.data.reader.ImageHeaderProber
import com.kana.meta.data.reader.ProbedImageFormat
import com.kana.meta.data.tags.CompactGlobalCountLookup
import com.kana.meta.data.tags.CompactTagCorpus
import com.kana.meta.data.tags.OfflineSimilarityEngine
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformCookie
import com.kana.meta.platform.PlatformFs
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okio.IOException
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Milestone6NetworkOtaParityTest {

    @Test
    fun authRefreshCoordinatorAbortsWhenSessionClearedConcurrently() = runTest {
        val coordinator = AuthRefreshCoordinator()
        var activeRefresh: String? = "refresh_initial"
        var persistedAccess: String? = null
        var cleared = false

        val outcome = coordinator.refreshIfNeeded(
            failedAccessToken = "access_old",
            currentAccessTokenProvider = { null },
            currentRefreshTokenProvider = { activeRefresh },
            performRefreshCall = { _ ->
                activeRefresh = null
                RefreshHttpResult.Success(
                    AuthSessionPayload(
                        accessToken = "access_stale",
                        refreshToken = "refresh_stale",
                        user = AuthUserInfo(id = 1, username = "u", slug = "u", avatarUrl = null)
                    )
                )
            },
            onSessionRefreshed = { session ->
                persistedAccess = session.accessToken
                activeRefresh = session.refreshToken
            },
            onSessionExpired = {
                cleared = true
            }
        )

        assertTrue(outcome is AuthRefreshOutcome.SessionExpired)
        assertNull(persistedAccess)
        assertFalse(cleared)
    }

    @Test
    fun httpClientProviderInvalidates401ApiKeyAndReplaysPublicGetAnonymously() = runTest {
        val seenAuthHeaders = ArrayList<String?>()
        var apiKeyInvalidated = false
        val mockEngine = MockEngine { request ->
            seenAuthHeaders.add(request.headers[HttpHeaders.Authorization])
            if (request.headers[HttpHeaders.Authorization] == "Key bad-key-123") {
                respond(
                    content = """{"error":"invalid key"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            } else {
                respond(
                    content = """{"result":[]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        }
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        authStore.saveApiKey("bad-key-123", valid = true)
        val provider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            rateLimiter = NhentaiRateLimiter(),
            onApiKeyInvalidated = { apiKeyInvalidated = true }
        )

        val result = provider.executeApiRequest(url = "https://nhentai.net/api/v2/galleries/search?query=test")
        assertEquals(200, result.statusCode)
        assertTrue(result.bodyText.contains("result"))
        assertTrue(apiKeyInvalidated)
        assertEquals(listOf("Key bad-key-123", null), seenAuthHeaders)
        assertFalse(authStore.hasValidApiKey())
    }

    @Test
    fun hostFilteredCookieJarRemovesRequestedAuthCookies() {
        val jar = HostFilteredCookieJar(InMemoryKeyValueStore())
        jar.putAll(
            listOf(
                PlatformCookie(name = "sessionid", value = "abc", domain = "nhentai.net"),
                PlatformCookie(name = "cf_clearance", value = "keep", domain = "nhentai.net"),
                PlatformCookie(name = "csrftoken", value = "def", domain = "nhentai.net")
            )
        )
        jar.removeCookies(setOf("sessionid", "csrftoken"))
        val header = jar.buildCookieHeader("nhentai.net").orEmpty()
        assertFalse(header.contains("sessionid"))
        assertFalse(header.contains("csrftoken"))
        assertTrue(header.contains("cf_clearance=keep"))
    }

    @Test
    fun cloudflareChallengeBridgeCancelsInFlightWaitOnForegroundLoss() = runTest {
        val bridge = CloudflareChallengeBridge()
        bridge.setAppForegrounded(true)
        val deferred = async {
            bridge.awaitChallengeResolution("https://nhentai.net/api/v2/galleries/1")
        }
        while (bridge.activeChallenge.value == null) {
            delay(10L)
        }
        bridge.setAppForegrounded(false)
        val solved = deferred.await()
        assertFalse(solved)
        assertNull(bridge.activeChallenge.value)
    }

    @Test
    fun metaDohDnsDoesNotFallBackToSystemDnsAndRejectsOversizedResponse() = runTest {
        var systemCalls = 0
        val dns = MetaDohDns(
            isEnabledProvider = { true },
            dohProviderSupplier = { DohProvider.CLOUDFLARE },
            systemResolver = {
                systemCalls++
                listOf("1.2.3.4")
            },
            customDohTransport = { _, _ -> ByteArray(70 * 1024) { 0x41 } }
        )
        val resolved = dns.resolveOrdered("nhentai.net", forceDoh = true)
        assertTrue(resolved.isEmpty())
        assertEquals(0, systemCalls)
    }

    @Test
    fun nhentaiRateLimiterRefundsPermitOnTransportIoExceptionOnly() = runTest {
        val delays = ArrayList<Long>()
        val clockMs = 10_000L
        val limiter = NhentaiRateLimiter(
            clockElapsedMs = { clockMs },
            delayFn = { ms -> delays.add(ms) }
        )
        try {
            limiter.execute(
                method = "GET",
                host = "nhentai.net",
                encodedPath = "/api/v2/galleries/1",
                isAuthenticated = false,
                statusExtractor = { 200 },
                retryAfterExtractor = { null }
            ) {
                throw IOException("connection reset by peer")
            }
        } catch (_: IOException) {
        }

        val immediate = limiter.execute(
            method = "GET",
            host = "nhentai.net",
            encodedPath = "/api/v2/galleries/1",
            isAuthenticated = false,
            statusExtractor = { 200 },
            retryAfterExtractor = { null }
        ) {
            "ok"
        }
        assertEquals("ok", immediate)
        assertTrue(delays.isEmpty())

        try {
            limiter.execute(
                method = "GET",
                host = "nhentai.net",
                encodedPath = "/api/v2/galleries/2",
                isAuthenticated = false,
                statusExtractor = { 200 },
                retryAfterExtractor = { null }
            ) {
                throw NhentaiApi.HttpStatusException(403, "Forbidden")
            }
        } catch (_: NhentaiApi.HttpStatusException) {
        }
    }

    @Test
    fun defaultPowSolverRejectsImpossibleDifficultyFast() = runTest {
        val solver = DefaultPoWSolver()
        assertTrue(solver.solve(challenge = "abc", difficulty = 257) is PowSolveResult.RequiresImplementation)
        assertTrue(solver.solve(challenge = "", difficulty = 8) is PowSolveResult.RequiresImplementation)
        assertEquals(PowSolveResult.Solved("", ""), solver.solve(challenge = "abc", difficulty = -1))
    }

    @Test
    fun offlineSimilarityEngineIncludesSparseSameCreatorMatches() {
        val creator = Tag(id = 1, name = "test creator", count = 5, type = TagType.ARTIST)
        val anchor = GalleryDetail(
            id = 100,
            mediaId = 200,
            titlePretty = "Anchor Work",
            titleEnglish = "Anchor Work",
            titleJapanese = "",
            favoriteCount = 10,
            uploadDateMillis = 1000L,
            pageCount = 12,
            coverUrl = "",
            thumbnailUrl = "",
            pages = emptyList(),
            tags = TagList(mapOf(TagType.ARTIST to listOf(creator))),
            language = Language.ENGLISH,
            localFolderPath = "/downloads/100"
        )
        val candidate = LocalGalleryItem(
            id = 101,
            folderPath = "/downloads/101",
            folderName = "101",
            title = "Other Unrelated Work",
            coverFilePath = "/downloads/101/001.jpg",
            pageFiles = emptyList(),
            uploadDateMillis = 900L,
            lastModifiedMillis = 900L,
            favoriteCount = 5,
            tags = TagList(mapOf(TagType.ARTIST to listOf(creator))),
            language = Language.ENGLISH,
            hasNomediaMetadata = true,
            detail = null,
            sortTitle = "other unrelated work",
            sortDateMillis = 900L,
            sortPageCount = 10,
            sortArtist = "test creator",
            sortGroup = ""
        )
        val rec = OfflineSimilarityEngine.recommendNativeOrFallback(
            corpusId = 0,
            anchorDetail = anchor,
            localItems = listOf(candidate),
            localLookup = mapOf(101 to candidate),
            allowNative = false
        )
        assertEquals(listOf(101), rec.similarInLibrary.map { it.id })
    }

    @Test
    fun compactGlobalCountLookupFoldsNonAsciiUtf8AndHandlesProbing() {
        val nameA = "Caf\u00C9"
        val nameB = "caf\u00E9"
        val bytesA = nameA.encodeToByteArray()
        val corpus = CompactTagCorpus(
            ids = intArrayOf(10),
            types = byteArrayOf(TagType.TAG.id.toByte()),
            counts = intArrayOf(4321),
            nameOffsets = intArrayOf(0, bytesA.size),
            nameBytes = bytesA
        )
        val lookup = CompactGlobalCountLookup.build(corpus)
        assertEquals(4321, lookup.lookup(TagType.TAG.id, nameB))
        assertEquals(10, lookup.lookupExactId(TagType.TAG.id, "  $nameB  "))
    }

    @Test
    fun imageHeaderProberHandlesMultiFfPaddingAndRejectsMalformedSofLen() {
        val padded = ByteArray(48)
        padded[0] = 0xFF.toByte()
        padded[1] = 0xD8.toByte()
        for (i in 2 until 30) {
            padded[i] = 0xFF.toByte()
        }
        padded[30] = 0xC0.toByte()
        padded[31] = 0x00
        padded[32] = 0x0B
        padded[33] = 0x08
        padded[34] = 0x03
        padded[35] = 0x20
        padded[36] = 0x02
        padded[37] = 0x58

        val root = PlatformFs.createTempDir("m6_jpg_test")
        try {
            val paddedPath = root / "padded.jpg"
            PlatformFs.fileSystem.sink(paddedPath).buffer().use { it.write(padded) }
            val probedPadded = ImageHeaderProber.probeFile(paddedPath, verifyTail = false)
            assertNotNull(probedPadded)
            assertEquals(ProbedImageFormat.JPEG, probedPadded.format)
            assertEquals(600, probedPadded.width)
            assertEquals(800, probedPadded.height)

            val malformed = ByteArray(24)
            malformed[0] = 0xFF.toByte()
            malformed[1] = 0xD8.toByte()
            malformed[2] = 0xFF.toByte()
            malformed[3] = 0xC0.toByte()
            malformed[4] = 0x00
            malformed[5] = 0x05
            malformed[6] = 0x08
            malformed[7] = 0x01
            malformed[8] = 0xE0.toByte()
            malformed[9] = 0x02
            malformed[10] = 0x80.toByte()
            assertNull(ImageHeaderProber.probeBuffer(malformed))
        } finally {
            PlatformFs.deleteRecursively(root)
        }
    }

    @Test
    fun authStoreSuppressesAuthorizationHeaderAfterApiKeyInvalidated() {
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        authStore.saveApiKey("secret-api-key-v1", valid = true)
        assertEquals("Key secret-api-key-v1", authStore.getAuthorizationHeader())

        authStore.setApiKeyValid(false)
        assertFalse(authStore.hasValidApiKey())
        assertNull(authStore.getAuthorizationHeader())
    }

    @Test
    fun httpClientProviderInvalidates401ApiKeyAfterCloudflareChallengeReplay() = runTest {
        val seenAuthHeaders = ArrayList<String?>()
        var requestStep = 0
        var apiKeyInvalidated = false
        val mockEngine = MockEngine { request ->
            seenAuthHeaders.add(request.headers[HttpHeaders.Authorization])
            requestStep += 1
            when (requestStep) {
                1 -> respond(
                    content = """<html><title>Just a moment...</title><script>window._cf_chl_opt={};</script></html>""",
                    status = HttpStatusCode.Forbidden,
                    headers = headersOf(HttpHeaders.ContentType, "text/html")
                )
                2 -> respond(
                    content = """{"error":"invalid api key"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
                else -> respond(
                    content = """{"result":[{"id":123}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        }
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        authStore.saveApiKey("post-cf-bad-key", valid = true)
        val bridge = CloudflareChallengeBridge()
        bridge.setAppForegrounded(true)

        val provider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = bridge,
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            cookieImporter = { emptyList() },
            rateLimiter = NhentaiRateLimiter(),
            onApiKeyInvalidated = { apiKeyInvalidated = true }
        )

        val requestJob = async {
            provider.executeApiRequest(url = "https://nhentai.net/api/v2/galleries/search?query=test")
        }
        while (bridge.activeChallenge.value == null) {
            delay(10L)
        }
        bridge.complete(true)

        val result = requestJob.await()
        provider.close()
        assertEquals(200, result.statusCode)
        assertTrue(apiKeyInvalidated)
        assertFalse(authStore.hasValidApiKey())
        assertNull(authStore.getAuthorizationHeader())
        assertEquals(listOf("Key post-cf-bad-key", "Key post-cf-bad-key", null), seenAuthHeaders)
    }

    @Test
    fun pascalPowSolverMatchesDefaultFastPathOnNonPositiveDifficulty() = runTest {
        val solver = PascalPoWSolver()
        val res = solver.solve(challenge = "nonempty-challenge", difficulty = 0)
        assertEquals(PowSolveResult.Solved("", ""), res)
    }
}
