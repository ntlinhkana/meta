package com.kana.meta.core

import com.kana.meta.core.policy.TurnstileWebViewErrorPolicy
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
    fun turnstileWidgetBoxFixesScriptRaceRecompositionReloadsAndErrorFallback() {
        val src = resolveMainSrcDir()
        val turnstile = File(src, "ui/components/TurnstileWidgetBox.kt").readText()

        assertFalse("TurnstileWidgetBox must not override userAgentString", turnstile.contains("userAgentString"))
        assertTrue("TurnstileWidgetBox must enable third-party cookies", turnstile.contains("setAcceptThirdPartyCookies(this, true)"))
        assertTrue("TurnstileWidgetBox must set explicit MATCH_PARENT layoutParams", turnstile.contains("ViewGroup.LayoutParams.MATCH_PARENT"))
        assertTrue("TurnstileWidgetBox must use explicit render=explicit&onload= callback", turnstile.contains("api.js?render=explicit&onload=onTurnstileLoad"))

        val onloadDefIdx = turnstile.indexOf("window.onTurnstileLoad = function()")
        val scriptTagIdx = turnstile.indexOf("api.js?render=explicit&onload=onTurnstileLoad")
        assertTrue("window.onTurnstileLoad must be defined before Turnstile <script> tag", onloadDefIdx in 1 until scriptTagIdx)

        assertTrue("TurnstileWidgetBox must attach script onerror callback", turnstile.contains("onerror="))
        assertTrue("TurnstileWidgetBox must pass non-null historyUrl to loadDataWithBaseURL", turnstile.contains("loadDataWithBaseURL(originUrl, htmlContent, \"text/html\", \"UTF-8\", originUrl)"))
        assertTrue("TurnstileWidgetBox must guard update block against recomposition reloads", turnstile.contains("if (wv.tag != loadKey)"))
        assertTrue("TurnstileWidgetBox must include WebChromeClient and WebViewClient error callbacks", turnstile.contains("onReceivedError(") && turnstile.contains("WebChromeClient()"))
        assertTrue("TurnstileWidgetBox must delegate HTTP/resource filtering to TurnstileWebViewErrorPolicy", turnstile.contains("TurnstileWebViewErrorPolicy.isFatalHttpError") && turnstile.contains("TurnstileWebViewErrorPolicy.isFatalResourceError"))
        assertTrue("TurnstileWidgetBox must expose Retry UI and 15s timeout watchdog", turnstile.contains("Text(\"Retry\")") && turnstile.contains("15_000L"))
    }

    @Test
    fun turnstileErrorPolicyIgnoresPat401AndChallengePlatformSubresources() {
        assertFalse(
            TurnstileWebViewErrorPolicy.isFatalHttpError(
                url = "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/pat/9b1234/token",
                isForMainFrame = false,
                statusCode = 401
            )
        )
        assertFalse(
            TurnstileWebViewErrorPolicy.isFatalHttpError(
                url = "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/orchestrate/chl_api/v1",
                isForMainFrame = false,
                statusCode = 403
            )
        )
        assertFalse(
            TurnstileWebViewErrorPolicy.isFatalHttpError(
                url = "https://nhentai.net/favicon.ico",
                isForMainFrame = false,
                statusCode = 404
            )
        )
        assertTrue(
            TurnstileWebViewErrorPolicy.isFatalHttpError(
                url = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onTurnstileLoad",
                isForMainFrame = false,
                statusCode = 502
            )
        )
        assertTrue(
            TurnstileWebViewErrorPolicy.isFatalHttpError(
                url = "https://nhentai.net/login/",
                isForMainFrame = true,
                statusCode = 500
            )
        )
        assertFalse(
            TurnstileWebViewErrorPolicy.isFatalResourceError(
                url = "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/pat/abc",
                isForMainFrame = false
            )
        )
        assertTrue(
            TurnstileWebViewErrorPolicy.isFatalResourceError(
                url = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onTurnstileLoad",
                isForMainFrame = false
            )
        )
    }

    @Test
    fun browserFallbackAndChallengeOverlayDoNotAbortOnPat401Subresources() {
        val src = resolveMainSrcDir()
        val browserFallback = File(src, "ui/screens/auth/TemporaryBrowserLoginSheet.kt").readText()
        val authScreens = File(src, "ui/screens/auth/AuthScreens.kt").readText()

        assertFalse("TemporaryBrowserLoginOverlay must not fail on subresource HTTP errors", browserFallback.contains("onReceivedHttpError("))
        val cfOverlayIdx = authScreens.indexOf("fun CloudflareChallengeOverlay(")
        assertTrue(cfOverlayIdx > 0)
        val cfOverlaySnippet = authScreens.substring(cfOverlayIdx)
        assertFalse("CloudflareChallengeOverlay must not fail on subresource HTTP errors", cfOverlaySnippet.contains("onReceivedHttpError("))
    }

    @Test
    fun temporaryBrowserLoginHandlesAgeGateSpaRedirectsAndDualCookieCapture() {
        val src = resolveMainSrcDir()
        val browserFallback = File(src, "ui/screens/auth/TemporaryBrowserLoginSheet.kt").readText()

        assertFalse("TemporaryBrowserLoginOverlay must not override userAgentString", browserFallback.contains("userAgentString"))
        assertTrue("TemporaryBrowserLoginOverlay must enable third-party cookies", browserFallback.contains("setAcceptThirdPartyCookies(this, true)"))
        assertTrue("TemporaryBrowserLoginOverlay must watch access_token cookie", browserFallback.contains("LoginManager.LOGIN_COOKIE"))
        assertFalse("TemporaryBrowserLoginOverlay must not watch legacy sessionid=", browserFallback.contains("sessionid="))
        assertTrue("TemporaryBrowserLoginOverlay must observe SPA history updates", browserFallback.contains("doUpdateVisitedHistory("))
        assertTrue("TemporaryBrowserLoginOverlay must verify captured session via GET /api/v2/user", browserFallback.contains("fetchCurrentUser()"))
        assertTrue("TemporaryBrowserLoginOverlay must flush cookies across age-gate navigation", browserFallback.contains("CookieManager.getInstance().flush()"))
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

    @Test
    fun zeroLocalProbeSecretsHardcodedInAppSources() {
        val src = resolveMainSrcDir()
        val offenders = mutableListOf<String>()
        for (file in src.walkTopDown().filter { it.isFile && it.extension == "kt" }) {
            val content = file.readText()
            if (content.contains("ayaya_ayaya3") || content.contains("kanariakafka1")) {
                offenders.add(file.name)
            }
        }
        assertTrue("Local probe credentials must never appear in app sources: $offenders", offenders.isEmpty())
    }
}
