package com.kana.meta.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AuthHygieneAndContractAuditTest {

    private fun resolveMainSrcDir(): File {
        val candidates = listOf(
            File("src/main/java/com/kana/meta"),
            File("app/src/main/java/com/kana/meta")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Unable to locate main source dir from ${File(".").absolutePath}")
    }

    @Test
    fun turnstileAndTemporaryBrowserWebViewsPreserveSystemUaAndThirdPartyCookies() {
        val src = resolveMainSrcDir()
        val turnstile = File(src, "ui/components/TurnstileWidgetBox.kt").readText()
        val browserFallback = File(src, "ui/screens/auth/TemporaryBrowserLoginSheet.kt").readText()

        assertFalse("TurnstileWidgetBox must not override userAgentString", turnstile.contains("userAgentString"))
        assertTrue("TurnstileWidgetBox must enable third-party cookies", turnstile.contains("setAcceptThirdPartyCookies(this, true)"))
        assertTrue("TurnstileWidgetBox must load nhentai origin via loadDataWithBaseURL", turnstile.contains("loadDataWithBaseURL("))

        assertFalse("TemporaryBrowserLoginOverlay must not override userAgentString", browserFallback.contains("userAgentString"))
        assertTrue("TemporaryBrowserLoginOverlay must enable third-party cookies", browserFallback.contains("setAcceptThirdPartyCookies(this, true)"))
        assertTrue("TemporaryBrowserLoginOverlay must watch access_token cookie", browserFallback.contains("LoginManager.LOGIN_COOKIE"))
        assertFalse("TemporaryBrowserLoginOverlay must not watch legacy sessionid=", browserFallback.contains("sessionid="))
    }

    @Test
    fun httpClientSeparates401From403AndUsesDedicatedRefreshClient() {
        val src = resolveMainSrcDir()
        val http = File(src, "data/network/HttpClientProvider.kt").readText()

        assertTrue("HttpClientProvider must expose dedicated authRefreshClient", http.contains("val authRefreshClient: OkHttpClient"))
        assertTrue("AuthHeaderInterceptor must gate refresh strictly on HTTP 401", http.contains("if (response.code != 401"))
        assertFalse("AuthHeaderInterceptor must never wipe session on 403", http.contains("response.code == 403)\n"))
        assertTrue("Cloudflare interceptor must delegate to ApiErrorParser.isCloudflareManagedChallenge", http.contains("ApiErrorParser.isCloudflareManagedChallenge("))
    }

    @Test
    fun nhentaiApiRetiresHtmlIdentityScrapingAndParsesBareIntCommentCount() {
        val src = resolveMainSrcDir()
        val api = File(src, "data/network/NhentaiApi.kt").readText()

        assertFalse("NhentaiApi must not import Jsoup for identity scraping", api.contains("org.jsoup.Jsoup"))
        assertFalse("NhentaiApi must not retain scrapeSignedInIdentity", api.contains("scrapeSignedInIdentity"))
        assertTrue("NhentaiApi must use /api/v2/user", api.contains("fetchCurrentUser()"))
        assertTrue("NhentaiApi must parse bare-integer comment counts", api.contains("ApiErrorParser.parseCommentCount(body)"))
    }

    @Test
    fun commentsScreenUsesOnDemandComposerSheetAndNeverLogsOutOn403() {
        val src = resolveMainSrcDir()
        val comments = File(src, "ui/screens/comments/CommentsScreen.kt").readText()

        assertTrue("CommentsScreen must host CommentComposerSheet", comments.contains("private fun CommentComposerSheet("))
        assertTrue("CommentComposerSheet must use ModalBottomSheet", comments.contains("ModalBottomSheet("))
        assertFalse("CommentsScreen must never call logout on comment failure", comments.contains("loginManager.logout("))
    }
}
