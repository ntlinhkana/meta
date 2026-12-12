package com.kana.meta.ui.screens.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.kana.meta.R
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.sync.LoginManager
import com.kana.meta.ui.components.FluentIconButton
import com.kana.meta.ui.components.FluentTopBar
import com.kana.meta.ui.theme.LocalFluentColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TemporaryBrowserLoginOverlay(
    container: MetaContainer,
    initialPath: String = "login/",
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val startUrl = remember(initialPath) { "${UrlUtils.baseUrl()}${initialPath.trimStart('/')}" }
    var currentUrl by remember(startUrl) { mutableStateOf(startUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var completedOnce by remember { mutableStateOf(false) }

    fun tryCaptureSession(explicitTrigger: Boolean) {
        if (completedOnce) return
        runCatching { CookieManager.getInstance().flush() }
        val rawCookies = runCatching {
            CookieManager.getInstance().getCookie(UrlUtils.baseUrl()).orEmpty()
        }.getOrDefault("")
        val hasAccessToken = rawCookies.contains("${LoginManager.LOGIN_COOKIE}=")
        if (hasAccessToken || explicitTrigger) {
            val captured = container.loginManager.onWebViewLoginCompleted()
            if (captured) {
                completedOnce = true
                container.statusFeedback.show("Signed in to nhentai")
                onSignedIn()
            } else if (explicitTrigger) {
                container.statusFeedback.show("No active session found yet. Complete sign in first.")
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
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
            subtitle = currentUrl,
            onBack = onDismiss,
            actions = {
                FluentIconButton(
                    iconRes = R.drawable.ic_check,
                    contentDescription = "Complete browser sign in",
                    tint = fluent.accent,
                    onClick = { tryCaptureSession(explicitTrigger = true) }
                )
            }
        )

        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val target = request?.url?.toString().orEmpty()
                            return !HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) currentUrl = url
                            tryCaptureSession(explicitTrigger = false)
                        }
                    }
                    loadUrl(startUrl)
                }
            }
        )
    }
}
