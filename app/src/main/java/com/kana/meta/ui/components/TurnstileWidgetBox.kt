package com.kana.meta.ui.components

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.ui.theme.LocalFluentColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TurnstileWidgetBox(
    siteKey: String,
    resetNonce: Int,
    onTokenReceived: (String) -> Unit,
    onTokenExpired: () -> Unit,
    onWidgetError: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val isDark = fluent.isDark
    val latestOnToken by rememberUpdatedState(onTokenReceived)
    val latestOnExpired by rememberUpdatedState(onTokenExpired)
    val latestOnError by rememberUpdatedState(onWidgetError)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember(siteKey, isDark) { mutableStateOf<WebView?>(null) }

    val baseUrl = remember { UrlUtils.baseUrl() }
    val bgHex = if (fluent.isAmoled) "#0E1015" else if (isDark) "#1B1F26" else "#FFFFFF"
    val themeName = if (isDark) "dark" else "light"
    val safeSiteKey = remember(siteKey) {
        siteKey.replace("\\", "").replace("'", "").replace("\"", "").trim()
    }

    val htmlContent = remember(safeSiteKey, themeName, bgHex) {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
          <style>
            html, body {
              margin: 0;
              padding: 0;
              width: 100%;
              height: 100%;
              background: $bgHex;
              display: flex;
              align-items: center;
              justify-content: center;
              overflow: hidden;
            }
            #cf-box {
              display: flex;
              align-items: center;
              justify-content: center;
              min-height: 65px;
            }
          </style>
          <script src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=metaOnTurnstileLoad" async defer></script>
        </head>
        <body>
          <div id="cf-box"></div>
          <script>
            var metaWidgetId = null;
            function metaOnTurnstileLoad() {
              if (!window.turnstile) return;
              metaWidgetId = window.turnstile.render('#cf-box', {
                sitekey: '$safeSiteKey',
                theme: '$themeName',
                size: 'flexible',
                callback: function(token) {
                  if (window.MetaTurnstileBridge && token) {
                    window.MetaTurnstileBridge.onToken(token);
                  }
                },
                'expired-callback': function() {
                  if (window.MetaTurnstileBridge) {
                    window.MetaTurnstileBridge.onExpired();
                  }
                },
                'error-callback': function(code) {
                  if (window.MetaTurnstileBridge) {
                    window.MetaTurnstileBridge.onError(String(code || 'widget_error'));
                  }
                }
              });
            }
            function metaResetTurnstile() {
              if (window.turnstile && metaWidgetId !== null) {
                window.turnstile.reset(metaWidgetId);
              }
            }
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    LaunchedEffect(resetNonce) {
        if (resetNonce > 0) {
            webViewRef?.evaluateJavascript("metaResetTurnstile();", null)
        }
    }

    DisposableEffect(siteKey, isDark) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface("MetaTurnstileBridge")
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(74.dp),
        shape = RoundedCornerShape(14.dp),
        color = fluent.surface,
        border = BorderStroke(1.dp, fluent.border)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = false
                        settings.useWideViewPort = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        addJavascriptInterface(
                            TurnstileJsBridge(
                                mainHandler = mainHandler,
                                onTokenCb = { latestOnToken(it) },
                                onExpiredCb = { latestOnExpired() },
                                onErrorCb = { latestOnError(it) }
                            ),
                            "MetaTurnstileBridge"
                        )
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                return !HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)
                            }
                        }
                        loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                    }
                }
            )
        }
    }
}

private class TurnstileJsBridge(
    private val mainHandler: Handler,
    private val onTokenCb: (String) -> Unit,
    private val onExpiredCb: () -> Unit,
    private val onErrorCb: (String) -> Unit
) {
    @JavascriptInterface
    fun onToken(token: String?) {
        val clean = token?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            mainHandler.post { onTokenCb(clean) }
        }
    }

    @JavascriptInterface
    fun onExpired() {
        mainHandler.post { onExpiredCb() }
    }

    @JavascriptInterface
    fun onError(code: String?) {
        val clean = code?.trim().orEmpty().ifBlank { "Turnstile verification error" }
        mainHandler.post { onErrorCb(clean) }
    }
}
