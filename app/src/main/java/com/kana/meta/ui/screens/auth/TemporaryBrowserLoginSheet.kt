package com.kana.meta.ui.screens.auth

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.sync.LoginManager
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TemporaryBrowserLoginOverlay(
    container: MetaContainer,
    initialPath: String = "login/",
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val startUrl = remember(initialPath) { "${UrlUtils.baseUrl()}${initialPath.trimStart('/')}" }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var verifyingSession by remember { mutableStateOf(false) }
    var completedOnce by remember { mutableStateOf(false) }

    fun readSiteCookies(): String {
        return runCatching {
            CookieManager.getInstance().getCookie(UrlUtils.baseUrl()).orEmpty()
        }.getOrDefault("")
    }

    fun tryCaptureSession(explicitTrigger: Boolean) {
        if (completedOnce || verifyingSession) return
        runCatching { CookieManager.getInstance().flush() }
        val rawCookies = readSiteCookies()
        val hasAccessToken = rawCookies.contains("${LoginManager.LOGIN_COOKIE}=")
        if (!hasAccessToken && !explicitTrigger) return

        verifyingSession = true
        scope.launch {
            val captured = container.loginManager.onWebViewLoginCompleted()
            if (captured) {
                val verifiedUser = runCatching { container.api.fetchCurrentUser() }.getOrNull()
                if (verifiedUser != null) {
                    runCatching { CookieManager.getInstance().flush() }
                    container.loginManager.ensureIdentityLoaded(force = true)
                    completedOnce = true
                    verifyingSession = false
                    container.statusFeedback.show("Signed in as ${verifiedUser.username}")
                    onSignedIn()
                    return@launch
                }
            }
            verifyingSession = false
            if (explicitTrigger) {
                container.statusFeedback.show(
                    "No active session detected yet. Confirm the age gate and complete sign in first."
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        while (isActive && !completedOnce) {
            delay(1_200L)
            if (!verifyingSession && readSiteCookies().contains("${LoginManager.LOGIN_COOKIE}=")) {
                tryCaptureSession(explicitTrigger = false)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "Browser Sign In (Temporary)",
            subtitle = if (verifyingSession) {
                "Verifying nhentai session..."
            } else {
                "Confirm age gate if prompted, then sign in. Meta closes automatically."
            },
            onBack = onDismiss,
            actions = {
                TextButton(
                    enabled = !verifyingSession,
                    onClick = { tryCaptureSession(explicitTrigger = true) }
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fluent.accent
                    )
                }
            }
        )

        if (verifyingSession) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                color = fluent.accent,
                trackColor = fluent.border
            )
        }

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            if (request?.isForMainFrame == false) return false
                            val target = request?.url?.toString().orEmpty()
                            return !HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            runCatching { CookieManager.getInstance().flush() }
                            tryCaptureSession(explicitTrigger = false)
                        }

                        override fun doUpdateVisitedHistory(
                            view: WebView?,
                            url: String?,
                            isReload: Boolean
                        ) {
                            runCatching { CookieManager.getInstance().flush() }
                            tryCaptureSession(explicitTrigger = false)
                        }
                    }
                    loadUrl(startUrl)
                }
            }
        )
    }
}
