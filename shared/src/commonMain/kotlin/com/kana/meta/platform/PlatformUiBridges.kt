package com.kana.meta.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import com.kana.meta.core.model.ThemeMode
import kotlin.concurrent.Volatile

class IosBackEntry internal constructor(
    @Volatile var id: Long,
    @Volatile var enabled: Boolean,
    @Volatile var onBack: () -> Unit
)

class IosBackDispatcher {
    private val lock = PlatformLock()
    private var nextId: Long = 1L
    private val entries = ArrayList<IosBackEntry>()

    fun registerEntry(entry: IosBackEntry): IosBackEntry = lock.withLock {
        if (entry.id == 0L) {
            entry.id = nextId
            nextId += 1L
        }
        if (entries.none { it.id == entry.id }) {
            entries.add(entry)
        }
        entry
    }

    fun register(onBack: () -> Unit): Long = lock.withLock {
        val id = nextId
        nextId += 1L
        entries.add(IosBackEntry(id = id, enabled = true, onBack = onBack))
        id
    }

    fun unregister(entry: IosBackEntry) {
        lock.withLock {
            entries.removeAll { it.id == entry.id }
        }
    }

    fun unregister(id: Long) {
        lock.withLock {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx >= 0) entries.removeAt(idx)
        }
    }

    fun hasActiveHandler(): Boolean = lock.withLock {
        for (i in entries.lastIndex downTo 0) {
            if (entries[i].enabled) return@withLock true
        }
        false
    }

    fun dispatchTop(): Boolean {
        val top = lock.withLock {
            var found: (() -> Unit)? = null
            for (i in entries.lastIndex downTo 0) {
                if (entries[i].enabled) {
                    found = entries[i].onBack
                    break
                }
            }
            found
        } ?: return false
        top()
        return true
    }
}

class EdgeBackYieldState {
    @Volatile
    var childOwnsEdgeSwipe: Boolean = false
}

val LocalIosBackDispatcher = compositionLocalOf<IosBackDispatcher?> { null }
val LocalEdgeBackYieldState = compositionLocalOf<EdgeBackYieldState?> { null }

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
    fun onWillResignActive()
    fun onDidBecomeActive()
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
