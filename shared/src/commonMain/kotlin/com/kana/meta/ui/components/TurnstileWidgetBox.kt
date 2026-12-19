package com.kana.meta.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import com.kana.meta.core.util.UrlUtils
import com.kana.meta.platform.PlatformTurnstileWebView
import com.kana.meta.ui.theme.LocalFluentColors
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile

private class TurnstileDisposeGuard {
    @Volatile
    var disposed: Boolean = false
}

@Composable
fun TurnstileWidgetBox(
    siteKey: String,
    resetNonce: Int,
    onTokenReceived: (String) -> Unit,
    onTokenExpired: () -> Unit,
    onWidgetError: (String) -> Unit,
    onRetryRequested: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val fluent = LocalFluentColors.current
    val isDark = fluent.isDark
    val surfaceArgb = fluent.surface.toArgb()
    val latestOnToken by rememberUpdatedState(onTokenReceived)
    val latestOnExpired by rememberUpdatedState(onTokenExpired)
    val latestOnError by rememberUpdatedState(onWidgetError)
    val disposeGuard = remember { TurnstileDisposeGuard() }

    DisposableEffect(Unit) {
        disposeGuard.disposed = false
        onDispose {
            disposeGuard.disposed = true
        }
    }

    var internalReloadNonce by remember { mutableIntStateOf(0) }
    var widgetReady by remember { mutableStateOf(false) }
    var tokenObtained by remember { mutableStateOf(false) }
    var widgetErrorText by remember { mutableStateOf<String?>(null) }

    val originUrl = remember { "${UrlUtils.baseUrl()}login/" }
    val bgHex = if (fluent.isAmoled) "#0E1015" else if (isDark) "#1B1F26" else "#FFFFFF"
    val themeName = if (isDark) "dark" else "light"
    val safeSiteKey = remember(siteKey) {
        siteKey.replace("\\", "").replace("'", "").replace("\"", "").trim()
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
        if (disposeGuard.disposed) return@LaunchedEffect
        widgetReady = false
        tokenObtained = false
        widgetErrorText = null
        delay(15_000L)
        if (!disposeGuard.disposed && !widgetReady && !tokenObtained && widgetErrorText == null) {
            widgetErrorText = "Cloudflare verification timed out. Check network or tap Retry."
            latestOnError("script_timed_out")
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
        PlatformTurnstileWebView(
            originUrl = originUrl,
            htmlContent = htmlContent,
            loadKey = loadKey,
            surfaceArgb = surfaceArgb,
            onWidgetRendered = {
                if (!disposeGuard.disposed) {
                    widgetReady = true
                    widgetErrorText = null
                }
            },
            onToken = { token ->
                if (!disposeGuard.disposed) {
                    widgetReady = true
                    tokenObtained = true
                    widgetErrorText = null
                    latestOnToken(token)
                }
            },
            onExpired = {
                if (!disposeGuard.disposed) {
                    tokenObtained = false
                    latestOnExpired()
                }
            },
            onError = { code ->
                if (!disposeGuard.disposed) {
                    tokenObtained = false
                    widgetErrorText = "Turnstile error ($code). Tap Retry."
                    latestOnError(code)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp)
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

        if (widgetErrorText != null) {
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
                        text = widgetErrorText!!,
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
