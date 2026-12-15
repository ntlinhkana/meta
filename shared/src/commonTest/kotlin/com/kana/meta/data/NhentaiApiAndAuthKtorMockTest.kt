package com.kana.meta.data

import com.kana.meta.core.model.MetaApiError
import com.kana.meta.core.model.MetaApiException
import com.kana.meta.data.auth.DefaultPoWSolver
import com.kana.meta.data.auth.PascalPoWSolver
import com.kana.meta.data.auth.PowSolveResult
import com.kana.meta.data.network.CloudflareChallengeBridge
import com.kana.meta.data.network.HostFilteredCookieJar
import com.kana.meta.data.network.HttpClientProvider
import com.kana.meta.data.network.NhentaiApi
import com.kana.meta.data.prefs.MetaAuthStore
import com.kana.meta.platform.InMemoryKeyValueStore
import com.kana.meta.platform.PlatformCookie
import com.kana.meta.platform.PlatformCrypto
import com.kana.meta.platform.PlatformUserAgent
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NhentaiApiAndAuthKtorMockTest {

    @Test
    fun singleFlight401RefreshesTokenAndReplaysRequest() = runTest {
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        authStore.saveUserSession("old_access", "ref_token_1")

        var userCalls = 0
        val apiEngine = MockEngine { req ->
            userCalls++
            val auth = req.headers[HttpHeaders.Authorization]
            if (auth == "User old_access") {
                respond(
                    content = """{"error":"Token expired"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            } else {
                assertEquals("User fresh_access", auth)
                respond(
                    content = """{"id":42,"username":"kana","slug":"kana","avatar_url":"/avatars/42.png"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            }
        }
        val authEngine = MockEngine { req ->
            assertTrue(req.url.encodedPath.endsWith("/api/v2/auth/refresh"))
            respond(
                content = """{"access_token":"fresh_access","refresh_token":"ref_token_2","user":{"id":42,"username":"kana","slug":"kana"}}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }

        val provider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = apiEngine,
            authEngine = authEngine,
            imageEngine = apiEngine
        )
        val api = NhentaiApi(provider)
        val user = api.fetchCurrentUser()
        assertEquals("kana", user.username)
        assertEquals(2, userCalls)
        assertEquals("fresh_access", authStore.getUserToken())
        assertEquals("ref_token_2", authStore.getRefreshToken())
        provider.close()
    }

    @Test
    fun json403CaptchaDoesNotLogoutOrTriggerCloudflareAnd429ParsesRetryAfter() = runTest {
        val authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore())
        authStore.saveUserSession("valid_access", "ref_token_1")
        val cfBridge = CloudflareChallengeBridge()

        val mockEngine = MockEngine { req ->
            when {
                req.url.encodedPath.endsWith("/comments") -> respond(
                    content = """{"error":"CAPTCHA required","captcha_required":true,"captcha_public_key":"0x4AAAA_KEY"}""",
                    status = HttpStatusCode.Forbidden,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                req.url.encodedPath.endsWith("/comments/count") -> respond(
                    content = "17",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString())
                )
                else -> respond(
                    content = """{"error":"Slow down"}""",
                    status = HttpStatusCode.TooManyRequests,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                        HttpHeaders.RetryAfter to listOf("45")
                    )
                )
            }
        }

        val provider = HttpClientProvider(
            authStore = authStore,
            cloudflareBridge = cfBridge,
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            authEngine = mockEngine,
            imageEngine = mockEngine
        )
        val api = NhentaiApi(provider)

        val ex403 = assertFailsWith<MetaApiException> {
            api.postComment(177013, "hello", "ch", "0", null)
        }
        assertTrue(ex403.apiError is MetaApiError.ForbiddenCaptcha)
        assertEquals("0x4AAAA_KEY", (ex403.apiError as MetaApiError.ForbiddenCaptcha).captchaPublicKey)
        assertNull(cfBridge.activeChallenge.value)
        assertEquals("valid_access", authStore.getUserToken())

        assertEquals(17, api.fetchCommentCount(177013))

        val ex429 = assertFailsWith<MetaApiException> {
            api.fetchGalleryDetail(177013)
        }
        assertTrue(ex429.apiError is MetaApiError.RateLimited)
        assertEquals(45, (ex429.apiError as MetaApiError.RateLimited).retryAfterSeconds)
        provider.close()
    }

    @Test
    fun powSolverAndCookieJarHostFilteringWorkCleanly() = runTest {
        val solver = PascalPoWSolver(DefaultPoWSolver())
        val solved = solver.solve("meta-ios-challenge:", difficulty = 10)
        assertTrue(solved is PowSolveResult.Solved)
        val hash = PlatformCrypto.sha256("meta-ios-challenge:${solved.nonce}".encodeToByteArray())
        assertTrue(DefaultPoWSolver.hasLeadingZeroBits(hash, 10))

        val jar = HostFilteredCookieJar(InMemoryKeyValueStore())
        jar.saveFromResponseHeaders(
            "nhentai.net",
            listOf("cf_clearance=abc123; Domain=.nhentai.net; Path=/; Max-Age=3600; Secure")
        )
        jar.saveFromResponseHeaders(
            "evil.example.com",
            listOf("tracker=bad; Domain=evil.example.com; Path=/; Max-Age=3600")
        )
        assertNotNull(jar.getCookie("cf_clearance"))
        assertNull(jar.getCookie("tracker"))
        assertTrue(jar.buildCookieHeader("i.nhentai.net")?.contains("cf_clearance=abc123") == true)
        assertNull(jar.buildCookieHeader("evil.example.com"))
    }

    @Test
    fun imageClientAttachesSafariUaAndSiteCookiesOnlyToSiteHosts() = runTest {
        val jar = HostFilteredCookieJar(InMemoryKeyValueStore())
        jar.saveFromResponseHeaders(
            "nhentai.net",
            listOf("cf_clearance=img_tok_99; Domain=.nhentai.net; Path=/; Max-Age=3600; Secure")
        )
        var siteUa: String? = null
        var siteCookie: String? = null
        var thirdPartyUa: String? = null
        var thirdPartyCookie: String? = null

        val imageEngine = MockEngine { req ->
            if (req.url.host == "i.nhentai.net") {
                siteUa = req.headers[HttpHeaders.UserAgent]
                siteCookie = req.headers[HttpHeaders.Cookie]
            } else {
                thirdPartyUa = req.headers[HttpHeaders.UserAgent]
                thirdPartyCookie = req.headers[HttpHeaders.Cookie]
            }
            respond(content = "OK", status = HttpStatusCode.OK)
        }

        val provider = HttpClientProvider(
            authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore()),
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = jar,
            apiEngine = imageEngine,
            authEngine = imageEngine,
            imageEngine = imageEngine
        )
        provider.imageClient.get("https://i.nhentai.net/galleries/123/1.webp")
        provider.imageClient.get("https://cdn.thirdparty.example/banner.png")

        assertEquals(PlatformUserAgent.current(), siteUa)
        assertTrue(siteCookie?.contains("cf_clearance=img_tok_99") == true)
        assertEquals(PlatformUserAgent.current(), thirdPartyUa)
        assertNull(thirdPartyCookie)
        provider.close()
    }

    @Test
    fun setOnlineFavoriteOmitsJsonContentTypeOnEmptyBody() = runTest {
        var capturedMethod: HttpMethod? = null
        var capturedContentType: String? = null

        val mockEngine = MockEngine { req ->
            capturedMethod = req.method
            capturedContentType = req.body.contentType?.toString() ?: req.headers[HttpHeaders.ContentType]
            respond(
                content = """{"favorited":true}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }

        val provider = HttpClientProvider(
            authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore()),
            cloudflareBridge = CloudflareChallengeBridge(),
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = mockEngine,
            authEngine = mockEngine,
            imageEngine = mockEngine
        )
        val api = NhentaiApi(provider)
        val (code, ok) = api.setOnlineFavorite(177013, favorite = true)
        assertEquals(200, code)
        assertTrue(ok)
        assertEquals(HttpMethod.Post, capturedMethod)
        assertNull(capturedContentType)
        provider.close()
    }

    @Test
    fun cloudflareHtml403AwaitsCookieImportAndRetriesOnceWithFreshClearance() = runTest {
        val cfBridge = CloudflareChallengeBridge()
        var attempts = 0
        var retryCookieHeader: String? = null

        val apiEngine = MockEngine { req ->
            attempts++
            if (attempts == 1) {
                respond(
                    content = "<!DOCTYPE html><html><head><title>Just a moment...</title></head><body>cf-turnstile</body></html>",
                    status = HttpStatusCode.Forbidden,
                    headers = headersOf(
                        HttpHeaders.ContentType to listOf("text/html; charset=utf-8"),
                        "cf-mitigated" to listOf("challenge")
                    )
                )
            } else {
                retryCookieHeader = req.headers[HttpHeaders.Cookie]
                respond(
                    content = """{"id":42,"username":"kana","slug":"kana"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
            }
        }

        val provider = HttpClientProvider(
            authStore = MetaAuthStore(InMemoryKeyValueStore(), InMemoryKeyValueStore()),
            cloudflareBridge = cfBridge,
            cookieJar = HostFilteredCookieJar(InMemoryKeyValueStore()),
            apiEngine = apiEngine,
            authEngine = apiEngine,
            imageEngine = apiEngine,
            cookieImporter = {
                listOf(
                    PlatformCookie(
                        name = "cf_clearance",
                        value = "fresh_cf_val_777",
                        domain = "nhentai.net",
                        path = "/",
                        expiresAtMillis = 0L,
                        secure = true,
                        httpOnly = true
                    )
                )
            }
        )
        val api = NhentaiApi(provider)

        val deferred = async { api.fetchCurrentUser() }
        while (cfBridge.activeChallenge.value == null) {
            delay(5L)
        }
        cfBridge.complete(true)

        val user = deferred.await()
        assertEquals("kana", user.username)
        assertEquals(2, attempts)
        assertTrue(retryCookieHeader?.contains("cf_clearance=fresh_cf_val_777") == true)
        provider.close()
    }

    @Test
    fun cloudflareBridgePostSolveGraceWindowSuppressesDuplicateChallengeWithinFiveSeconds() = runTest {
        var clock = 10_000L
        val bridge = CloudflareChallengeBridge(clockMs = { clock })
        val first = async { bridge.awaitChallengeResolution("https://nhentai.net/api/v2/galleries") }
        while (bridge.activeChallenge.value == null) {
            delay(5L)
        }
        bridge.complete(true)
        assertTrue(first.await())

        clock += 2_500L
        assertTrue(bridge.awaitChallengeResolution("https://nhentai.net/api/v2/galleries?page=2"))
        assertNull(bridge.activeChallenge.value)

        clock += 3_000L
        val second = async { bridge.awaitChallengeResolution("https://nhentai.net/api/v2/galleries?page=3") }
        while (bridge.activeChallenge.value == null) {
            delay(5L)
        }
        bridge.complete(false)
        assertFalse(second.await())
    }
}
