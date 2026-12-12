package com.kana.meta

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.InstantStatusPillHost
import com.kana.meta.ui.navigation.MetaNavHost
import com.kana.meta.ui.screens.auth.CloudflareChallengeOverlay
import com.kana.meta.ui.theme.MetaTheme
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : AppCompatActivity() {

    private lateinit var container: MetaContainer
    private val pendingDeepLink = MutableStateFlow<DeepLinkTarget?>(null)
    private val volumeKeyEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        container = MetaContainer.get(this)
        val startupTheme = container.settingsStore.current.themeMode
        val startupCanvasArgb = resolveRawFluentTokens(this, startupTheme).canvas.toArgb()
        window.setBackgroundDrawable(ColorDrawable(startupCanvasArgb))
        val startupInsets = WindowCompat.getInsetsController(window, window.decorView)
        val lightSystemBars = !startupTheme.isDark
        startupInsets.isAppearanceLightStatusBars = lightSystemBars
        startupInsets.isAppearanceLightNavigationBars = lightSystemBars

        handleIncomingIntent(intent)

        setContent {
            val settings by container.settingsStore.state.collectAsState()
            val deepLink by pendingDeepLink.collectAsState()

            LaunchedEffect(settings.hideMultitasking) {
                if (settings.hideMultitasking) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            MetaTheme(themeMode = settings.themeMode) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MetaNavHost(
                        container = container,
                        pendingDeepLink = deepLink,
                        onDeepLinkConsumed = { pendingDeepLink.value = null },
                        volumeKeyEvents = volumeKeyEvents
                    )
                    CloudflareChallengeOverlay(container = container)
                    InstantStatusPillHost(controller = container.statusFeedback)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            container.settingsStore.current.volumeOverride &&
            volumeKeyEvents.subscriptionCount.value > 0
        ) {
            volumeKeyEvents.tryEmit(keyCode)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataString = intent?.dataString ?: return
        val parsed = DeepLinkParser.parse(dataString)
        if (parsed != null) {
            pendingDeepLink.value = parsed
        }
    }
}
