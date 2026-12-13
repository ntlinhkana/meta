package com.kana.meta.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kana.meta.core.model.ThemeMode

expect object PlatformSystemChrome {
    fun syncAppearance(themeMode: ThemeMode, canvasArgb: Int)
    fun setImmersiveStatusBar(hidden: Boolean)
}

expect object PlatformStartupTheme {
    fun isPersistedDarkTheme(): Boolean
}

expect object PlatformIme {
    fun dismissKeyboard()
}

expect object PlatformBiometricAuthenticator {
    fun isAvailable(): Boolean
    fun authenticate(
        title: String,
        subtitle: String,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    )
}

expect object PlatformAppIconController {
    fun supportsAlternateIcons(): Boolean
    fun setCalculatorDisguise(
        enabled: Boolean,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    )
}

expect object PlatformAppLocale {
    fun applyLanguageCode(code: String)
}

expect object PlatformScreenKeeper {
    fun setKeepScreenOn(enabled: Boolean)
}

@Composable
expect fun PlatformBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit
)

@Composable
expect fun PlatformTurnstileWebView(
    originUrl: String,
    htmlContent: String,
    loadKey: String,
    surfaceArgb: Int,
    onWidgetRendered: () -> Unit,
    onToken: (String) -> Unit,
    onExpired: () -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier = Modifier
)

@Composable
expect fun PlatformCloudflareWebView(
    targetUrl: String,
    userAgent: String,
    onClearanceReady: () -> Unit,
    onUrlChanged: (String) -> Unit,
    modifier: Modifier = Modifier
)
