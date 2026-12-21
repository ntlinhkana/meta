package com.kana.meta.ui.components

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.TurnstileWebViewErrorPolicy
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.ui.theme.LocalFluentColors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TurnstileWidgetBox(
    siteKey: String,
    resetNonce: Int,
    onTokenReceived: (String) -> Unit,
    onTokenExpired: () -> Unit,
    onWidgetError: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRetryRequested: (() -> Unit)? = null
) {
    val fluent = LocalFluentColors.current
    val isDark = fluent.isDark
    val surfaceArgb = fluent.surface.toArgb()
    val latestOnToken by rememberUpdatedState(onTokenReceived)
    val latestOnExpired by rememberUpdatedState(onTokenExpired)
    val latestOnError by rememberUpdatedState(onWidgetError)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val disposed = remember { AtomicBoolean(false) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var internalReloadNonce by remember { mutableIntStateOf(0) }
    var widgetReady by remember { mutableStateOf(false) }
    var tokenObtained by remember { mutableStateOf(false) }
    var widgetErrorText by remember { mutableStateOf<String?>(null) }

    val originUrl = remember { "${UrlUtils.baseUrl()}login/" }
    val bgHex = if (fluent.isAmoled) "#0E1015" else if (isDark) "#1B1F26" else "#FFFFFF"
    val themeName = if (isDark) "dark" else "light"
    val safeSiteKey = remember(siteKey) {
        buildString(siteKey.length) {
            for (c in siteKey) {
                if ((c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-') {
                    append(c)
                }
            }
        }
    }
    val loadKey = "$safeSiteKey|$themeName|$resetNonce|$internalReloadNonce"

    val htmlContent = remember(safeSiteKey, themeName, bgHex) {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <style>
            * { box-sizing: border-box; }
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
              width: 100%;
              min-height: 65px;
              display: flex;
              align-items: center;
              justify-content: center;
            }
          </style>
          <script>
            var metaWidgetId = null;
            window.onTurnstileLoad = function() {
              try {
                if (!window.turnstile) {
                  if (window.MetaTurnstile) {
                    window.MetaTurnstile.onError('turnstile_global_missing');
                  }
                  return;
                }
                metaWidgetId = window.turnstile.render('#cf-box', {
                  sitekey: '$safeSiteKey',
                  theme: '$themeName',
                  size: 'flexible',
                  callback: function(token) {
                    if (window.MetaTurnstile && token) {
                      window.MetaTurnstile.onToken(token);
                    }
                  },
                  'expired-callback': function() {
                    if (window.MetaTurnstile) {
                      window.MetaTurnstile.onExpired();
                    }
                  },
                  'error-callback': function(code) {
                    if (window.MetaTurnstile) {
                      window.MetaTurnstile.onError(String(code || 'widget_error'));
                    }
                  }
                });
                if (window.MetaTurnstile) {
                  window.MetaTurnstile.onWidgetRendered();
                }
              } catch (e) {
                if (window.MetaTurnstile) {
                  window.MetaTurnstile.onError('render_exception:' + String(e && e.message ? e.message : e));
                }
              }
            };
          </script>
          <script src="https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit&onload=onTurnstileLoad" async defer onerror="if(window.MetaTurnstile){window.MetaTurnstile.onError('script_load_failed');}"></script>
        </head>
        <body>
          <div id="cf-box"></div>
        </body>
        </html>
        """.trimIndent()
    }

    LaunchedEffect(loadKey) {
        widgetReady = false
        tokenObtained = false
        widgetErrorText = null
        delay(15_000L)
        if (!disposed.get() && !widgetReady && !tokenObtained && widgetErrorText == null) {
            val timeoutMsg = "Cloudflare verification timed out. Check network or tap Retry."
            widgetErrorText = timeoutMsg
            latestOnError("script_timed_out")
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            mainHandler.removeCallbacksAndMessages(null)
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.removeJavascriptInterface("MetaTurnstile")
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(fluent.surface),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp),
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(surfaceArgb)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.loadWithOverviewMode = false
                    settings.useWideViewPort = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    addJavascriptInterface(
                        TurnstileJsBridge(
                            mainHandler = mainHandler,
                            disposed = disposed,
                            onRenderedCb = {
                                widgetReady = true
                                widgetErrorText = null
                            },
                            onTokenCb = { token ->
                                widgetReady = true
                                tokenObtained = true
                                widgetErrorText = null
                                latestOnToken(token)
                            },
                            onExpiredCb = {
                                tokenObtained = false
                                latestOnExpired()
                            },
                            onErrorCb = { code ->
                                tokenObtained = false
                                widgetErrorText = "Turnstile error ($code). Tap Retry."
                                latestOnError(code)
                            }
                        ),
                        "MetaTurnstile"
                    )
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            return true
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            if (request?.isForMainFrame == false) return false
                            val target = request?.url?.toString().orEmpty()
                            return !HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (disposed.get()) return
                            val reqUrl = request?.url?.toString()
                            val isMain = request?.isForMainFrame == true
                            if (TurnstileWebViewErrorPolicy.isFatalResourceError(reqUrl, isMain) && !tokenObtained) {
                                val code = error?.errorCode ?: -1
                                val desc = error?.description?.toString().orEmpty().ifBlank { "network_error" }
                                widgetErrorText = "Unable to load Cloudflare widget ($code: $desc)."
                                latestOnError("webview_error_$code")
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            if (disposed.get()) return
                            val reqUrl = request?.url?.toString()
                            val isMain = request?.isForMainFrame == true
                            val status = errorResponse?.statusCode ?: 0
                            if (TurnstileWebViewErrorPolicy.isFatalHttpError(reqUrl, isMain, status) && !tokenObtained) {
                                widgetErrorText = "Cloudflare verification returned HTTP $status."
                                latestOnError("http_$status")
                            }
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            handler?.cancel()
                            if (disposed.get()) return
                            if (!tokenObtained) {
                                widgetErrorText = "TLS verification failed for Cloudflare widget."
                                latestOnError("ssl_error")
                            }
                        }
                    }
                    tag = loadKey
                    loadDataWithBaseURL(originUrl, htmlContent, "text/html", "UTF-8", originUrl)
                }
            },
            update = { wv ->
                if (disposed.get()) return@AndroidView
                wv.setBackgroundColor(surfaceArgb)
                if (wv.tag != loadKey) {
                    wv.tag = loadKey
                    wv.loadDataWithBaseURL(originUrl, htmlContent, "text/html", "UTF-8", originUrl)
                }
            }
        )

        AnimatedVisibility(
            visible = !widgetReady && !tokenObtained && widgetErrorText == null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
                    .background(fluent.surface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = fluent.accent
                )
                Text(
                    text = "Loading Cloudflare verification...",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }

        val errorMessage = widgetErrorText
        if (errorMessage != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = fluent.surfaceElevated,
                border = BorderStroke(1.dp, fluent.danger.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.danger,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                    )
                    TextButton(
                        onClick = {
                            widgetErrorText = null
                            widgetReady = false
                            tokenObtained = false
                            internalReloadNonce += 1
                            onRetryRequested?.invoke()
                        }
                    ) {
                        Text(
                            text = "Retry",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private class TurnstileJsBridge(
    private val mainHandler: Handler,
    private val disposed: AtomicBoolean,
    private val onRenderedCb: () -> Unit,
    private val onTokenCb: (String) -> Unit,
    private val onExpiredCb: () -> Unit,
    private val onErrorCb: (String) -> Unit
) {
    @JavascriptInterface
    fun onWidgetRendered() {
        if (disposed.get()) return
        mainHandler.post {
            if (disposed.get()) return@post
            onRenderedCb()
        }
    }

    @JavascriptInterface
    fun onToken(token: String?) {
        if (disposed.get()) return
        val clean = token?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            mainHandler.post {
                if (disposed.get()) return@post
                onTokenCb(clean)
            }
        }
    }

    @JavascriptInterface
    fun onExpired() {
        if (disposed.get()) return
        mainHandler.post {
            if (disposed.get()) return@post
            onExpiredCb()
        }
    }

    @JavascriptInterface
    fun onError(code: String?) {
        if (disposed.get()) return
        val clean = code?.trim().orEmpty().ifBlank { "widget_error" }
        mainHandler.post {
            if (disposed.get()) return@post
            onErrorCb(clean)
        }
    }
}
