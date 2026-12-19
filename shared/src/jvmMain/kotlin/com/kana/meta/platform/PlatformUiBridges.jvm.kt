package com.kana.meta.platform

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.ThemePolicy

actual object PlatformSystemChrome {
    actual fun syncAppearance(themeMode: ThemeMode, canvasArgb: Int) {
    }

    actual fun setImmersiveStatusBar(hidden: Boolean) {
    }
}

actual object PlatformStartupTheme {
    actual fun isPersistedDarkTheme(): Boolean = ThemePolicy.resolveStartupMode(null, false).isDark
    actual fun isPersistedHideMultitasking(): Boolean = false
    actual fun isPersistedDisguiseActive(): Boolean = false
}

actual object PlatformIme {
    actual fun dismissKeyboard() {
    }
}

actual object PlatformBiometricAuthenticator {
    actual fun isAvailable(): Boolean = false

    actual fun authenticate(
        title: String,
        subtitle: String,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        onResult(false, "Biometric authentication is unavailable on JVM host")
    }
}

actual object PlatformAppIconController {
    actual fun supportsAlternateIcons(): Boolean = false

    actual fun setCalculatorDisguise(
        enabled: Boolean,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        onResult(true, null)
    }

    actual fun setAppIconPreset(
        preset: com.kana.meta.core.policy.LauncherIconPreset,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        onResult(true, null)
    }
}

actual object PlatformAppLocale {
    actual fun applyLanguageCode(code: String) {
    }
}

actual object PlatformScreenKeeper {
    actual fun setKeepScreenOn(enabled: Boolean) {
    }
}

actual object PlatformScreenBrightness {
    actual fun setOverrideBrightness(levelOrNull: Float?) {
    }

    actual fun onWillResignActive() {
    }

    actual fun onDidBecomeActive() {
    }
}

@Composable
actual fun PlatformBackHandler(
    enabled: Boolean,
    onBack: () -> Unit
) {
}

@Composable
actual fun PlatformTurnstileWebView(
    originUrl: String,
    htmlContent: String,
    loadKey: String,
    surfaceArgb: Int,
    onWidgetRendered: () -> Unit,
    onToken: (String) -> Unit,
    onExpired: () -> Unit,
    onError: (String) -> Unit,
    modifier: Modifier
) {
    Box(modifier = modifier)
}

@Composable
actual fun PlatformCloudflareWebView(
    targetUrl: String,
    userAgent: String,
    onClearanceReady: () -> Unit,
    onUrlChanged: (String) -> Unit,
    modifier: Modifier
) {
    Box(modifier = modifier)
}
