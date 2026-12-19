package com.kana.meta.core

import com.kana.meta.core.model.AuthSessionPayload
import com.kana.meta.core.model.AuthUserInfo
import com.kana.meta.core.model.SortType
import com.kana.meta.core.policy.AuthRefreshCoordinator
import com.kana.meta.core.policy.AuthRefreshOutcome
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.core.policy.OtaUpdatePolicy
import com.kana.meta.core.policy.RefreshHttpResult
import com.kana.meta.core.util.UriParser
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreKmpParityExtensionsTest {

    @Test
    fun customMetaSchemeDeepLinksParseCleanlyForIos() {
        assertEquals(DeepLinkTarget.GalleryDetail(177013), DeepLinkParser.parse("meta://g/177013"))
        assertEquals(DeepLinkTarget.ReaderPage(177013, 5), DeepLinkParser.parse("meta://g/177013/5"))
        assertEquals(DeepLinkTarget.Favorites, DeepLinkParser.parse("meta://favorites"))
        assertEquals(DeepLinkTarget.Random, DeepLinkParser.parse("meta://random"))
        assertEquals(
            DeepLinkTarget.Search("full color", SortType.POPULAR_WEEKLY),
            DeepLinkParser.parse("meta://search?q=full%20color&sort=popular-week")
        )
        assertNull(DeepLinkParser.parse("https://evil.example.com/g/177013"))
    }

    @Test
    fun uriParserHandlesPercentEncodingAndRejectsMalformedSpaces() {
        assertNull(UriParser.parse("https://nhentai.net/g/177 013"))
        val parsed = UriParser.parse("https://nhentai.net/tag/big-breasts/?sort=popular-week#top")
        assertEquals("https", parsed?.scheme)
        assertEquals("nhentai.net", parsed?.host)
        assertEquals("/tag/big-breasts/", parsed?.rawPath)
        assertEquals("sort=popular-week", parsed?.rawQuery)
        assertEquals("top", parsed?.rawFragment)
        assertEquals("hello world!", UriParser.decodeUrlComponent("hello+world%21"))
    }

    @Test
    fun authRefreshCoordinatorReusesFreshTokenAndNeverClearsOnTransientFailure() = runTest {
        val coord = AuthRefreshCoordinator()
        var currentAccess = "tok-old"
        var currentRefresh = "ref-1"
        var refreshCalls = 0
        var expiredCalls = 0

        val transient = coord.refreshIfNeeded(
            failedAccessToken = "tok-old",
            currentAccessTokenProvider = { currentAccess },
            currentRefreshTokenProvider = { currentRefresh },
            performRefreshCall = {
                refreshCalls++
                RefreshHttpResult.TransientError("timeout")
            },
            onSessionRefreshed = {},
            onSessionExpired = { expiredCalls++ }
        )
        assertTrue(transient is AuthRefreshOutcome.TransientFailure)
        assertEquals(0, expiredCalls)
        assertEquals(1, refreshCalls)

        val newSession = AuthSessionPayload(
            accessToken = "tok-new",
            refreshToken = "ref-2",
            user = AuthUserInfo(1, "kana", "kana", null)
        )
        val refreshed = coord.refreshIfNeeded(
            failedAccessToken = "tok-old",
            currentAccessTokenProvider = { currentAccess },
            currentRefreshTokenProvider = { currentRefresh },
            performRefreshCall = {
                refreshCalls++
                RefreshHttpResult.Success(newSession)
            },
            onSessionRefreshed = {
                currentAccess = it.accessToken
                currentRefresh = it.refreshToken
            },
            onSessionExpired = { expiredCalls++ }
        )
        assertTrue(refreshed is AuthRefreshOutcome.Refreshed)
        assertEquals("tok-new", currentAccess)

        val reused = coord.refreshIfNeeded(
            failedAccessToken = "tok-old",
            currentAccessTokenProvider = { currentAccess },
            currentRefreshTokenProvider = { currentRefresh },
            performRefreshCall = {
                refreshCalls++
                RefreshHttpResult.Unauthorized("should not run")
            },
            onSessionRefreshed = {},
            onSessionExpired = { expiredCalls++ }
        )
        assertEquals(AuthRefreshOutcome.ReusedFreshToken("tok-new"), reused)
        assertEquals(2, refreshCalls)
        assertEquals(0, expiredCalls)
    }

    @Test
    fun otaUpdatePolicyFormatsIosIpaFileName() {
        assertEquals("Meta_iOS_1.0_12.ipa", OtaUpdatePolicy.formatIpaFileName("1.0(12)", 100012))
    }
}
