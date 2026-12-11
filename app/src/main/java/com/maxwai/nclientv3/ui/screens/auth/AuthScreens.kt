package com.maxwai.nclientv3.ui.screens.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.maxwai.nclientv3.R
import com.maxwai.nclientv3.core.policy.HostSecurityPolicy
import com.maxwai.nclientv3.core.util.UrlUtils
import com.maxwai.nclientv3.data.MetaContainer
import com.maxwai.nclientv3.ui.components.FluentCard
import com.maxwai.nclientv3.ui.components.FluentIconButton
import com.maxwai.nclientv3.ui.components.FluentTopBar
import com.maxwai.nclientv3.ui.theme.LocalFluentColors
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val loginUrl = remember { "${UrlUtils.baseUrl()}login/" }
    var currentUrl by remember { mutableStateOf(loginUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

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
            title = "Sign In to nhentai",
            subtitle = currentUrl,
            onBack = onBack,
            actions = {
                FluentIconButton(
                    iconRes = R.drawable.ic_check,
                    contentDescription = "Complete sign in",
                    tint = fluent.accent,
                    onClick = {
                        runCatching { CookieManager.getInstance().flush() }
                        val imported = container.httpProvider.importWebViewCookies()
                        container.loginManager.onWebViewLoginCompleted()
                        Toast.makeText(
                            context,
                            if (imported > 0) "Session synced ($imported cookies)" else "Session checked",
                            Toast.LENGTH_SHORT
                        ).show()
                        onBack()
                    }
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
                            val cookies = CookieManager.getInstance().getCookie(UrlUtils.baseUrl()).orEmpty()
                            if (cookies.contains("sessionid=")) {
                                runCatching { CookieManager.getInstance().flush() }
                                container.httpProvider.importWebViewCookies()
                                container.loginManager.onWebViewLoginCompleted()
                            }
                        }
                    }
                    loadUrl(loginUrl)
                }
            }
        )
    }
}

@Composable
fun ApiKeyScreen(
    container: MetaContainer,
    onBack: () -> Unit
) {
    val fluent = LocalFluentColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(container.authStore.getApiKey().orEmpty()) }
    var masked by remember { mutableStateOf(true) }
    var validating by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        FluentTopBar(
            title = "API Key Authentication",
            onBack = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            FluentCard {
                Text(
                    text = "Connect nhentai v2 API Key",
                    style = MaterialTheme.typography.titleMedium,
                    color = fluent.textPrimary
                )
                Text(
                    text = "Step 1: Generate a personal API key in your nhentai account settings.\nStep 2: Paste it below to validate and enable authenticated favorite sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("nhentai API Key") },
                singleLine = true,
                visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
                trailingIcon = {
                    FluentIconButton(
                        iconRes = if (masked) R.drawable.ic_meta_eye else R.drawable.ic_meta_eye_off,
                        contentDescription = "Toggle visibility",
                        onClick = { masked = !masked },
                        size = 36.dp,
                        iconSize = 18.dp
                    )
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (!statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = fluent.surfaceElevated,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Text(
                        text = statusMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = fluent.textPrimary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        container.authStore.clearApiKey()
                        container.loginManager.refreshLocalFlags()
                        apiKey = ""
                        statusMessage = "API key cleared."
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Clear Key")
                }
                Button(
                    onClick = {
                        val trimmed = apiKey.trim()
                        if (trimmed.isEmpty()) return@Button
                        validating = true
                        statusMessage = "Validating API key..."
                        scope.launch {
                            val ok = runCatching { container.api.validateApiKey(trimmed) }.getOrDefault(false)
                            validating = false
                            if (ok) {
                                container.authStore.saveApiKey(trimmed, valid = true)
                                container.loginManager.refreshLocalFlags()
                                container.loginManager.ensureIdentityLoaded(force = true)
                                Toast.makeText(context, "API key verified and saved", Toast.LENGTH_SHORT).show()
                                onBack()
                            } else {
                                statusMessage = "API key was rejected by nhentai. Verify the key and try again."
                            }
                        }
                    },
                    enabled = !validating && apiKey.isNotBlank(),
                    modifier = Modifier.weight(1.3f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = fluent.accent,
                        contentColor = fluent.onAccent
                    )
                ) {
                    Text(if (validating) "Validating..." else "Verify & Save")
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CloudflareChallengeOverlay(
    container: MetaContainer
) {
    val challenge by container.cloudflareBridge.activeChallenge.collectAsState()
    val active = challenge ?: return
    val fluent = LocalFluentColors.current
    var challengeWebView by remember(active.url) { mutableStateOf<WebView?>(null) }

    DisposableEffect(active.url) {
        onDispose {
            challengeWebView?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
            challengeWebView = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(fluent.canvas)
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            FluentTopBar(
                title = "Security Check",
                subtitle = "Complete verification to continue",
                onBack = { container.cloudflareBridge.complete(false) },
                actions = {
                    FluentIconButton(
                        iconRes = R.drawable.ic_check,
                        contentDescription = "Done",
                        tint = fluent.accent,
                        onClick = {
                            runCatching { CookieManager.getInstance().flush() }
                            container.httpProvider.importWebViewCookies()
                            container.cloudflareBridge.complete(true)
                        }
                    )
                }
            )
            AndroidView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        challengeWebView = this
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
                                val cookies = CookieManager.getInstance().getCookie(UrlUtils.baseUrl()).orEmpty()
                                if (cookies.contains("cf_clearance=")) {
                                    runCatching { CookieManager.getInstance().flush() }
                                    container.httpProvider.importWebViewCookies()
                                    container.cloudflareBridge.complete(true)
                                }
                            }
                        }
                        loadUrl(active.url)
                    }
                }
            )
        }
    }
}
