package com.kana.meta.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import com.kana.meta.core.model.ThemeMode

class IosBackDispatcher {
    private val lock = PlatformLock()
    private var nextId: Long = 1L
    private val entries = ArrayList<Pair<Long, () -> Unit>>()

    fun register(onBack: () -> Unit): Long = lock.withLock {
        val id = nextId
        nextId += 1L
        entries.add(id to onBack)
        id
    }

    fun unregister(id: Long) {
        lock.withLock {
            val idx = entries.indexOfFirst { it.first == id }
            if (idx >= 0) entries.removeAt(idx)
        }
    }

    fun hasActiveHandler(): Boolean = lock.withLock { entries.isNotEmpty() }

    fun dispatchTop(): Boolean {
        val top = lock.withLock { entries.lastOrNull()?.second } ?: return false
        top()
        return true
    }
}

val LocalIosBackDispatcher = compositionLocalOf<IosBackDispatcher?> { null }

expect object PlatformSystemChrome {
    fun syncAppearance(themeMode: ThemeMode, canvasArgb: Int)
    fun setImmersiveStatusBar(hidden: Boolean)
}

expect object PlatformStartupTheme {
    fun isPersistedDarkTheme(): Boolean
    fun isPersistedHideMultitasking(): Boolean
    fun isPersistedDisguiseActive(): Boolean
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
    fun setAppIconPreset(
        preset: com.kana.meta.core.policy.LauncherIconPreset,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    )
}

expect object PlatformAppLocale {
    fun applyLanguageCode(code: String)
}

expect object PlatformScreenKeeper {
    fun setKeepScreenOn(enabled: Boolean)
}

expect object PlatformScreenBrightness {
    fun setOverrideBrightness(levelOrNull: Float?)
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
