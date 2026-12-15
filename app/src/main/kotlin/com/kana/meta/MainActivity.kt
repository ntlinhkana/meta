package com.kana.meta

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.core.policy.LauncherIconController
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.AppUpdateSheet
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.InstantStatusPillHost
import com.kana.meta.ui.navigation.MetaNavHost
import com.kana.meta.ui.screens.auth.CloudflareChallengeOverlay
import com.kana.meta.ui.theme.MetaTheme
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File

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
            val themeModeFlow = remember(container) {
                container.settingsStore.state.map { it.themeMode }.distinctUntilChanged()
            }
            val hideMultitaskingFlow = remember(container) {
                container.settingsStore.state.map { it.hideMultitasking }.distinctUntilChanged()
            }
            val themeMode by themeModeFlow.collectAsState(initial = startupTheme)
            val hideMultitasking by hideMultitaskingFlow.collectAsState(
                initial = container.settingsStore.current.hideMultitasking
            )
            val fontState by container.fontStore.state.collectAsState()
            val deepLink by pendingDeepLink.collectAsState()

            LaunchedEffect(Unit) {
                container.appUpdateManager.checkOnStartupIfEnabled()
            }

            LaunchedEffect(hideMultitasking) {
                if (hideMultitasking) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            MetaTheme(
                themeMode = themeMode,
                fontFamily = fontState.fontFamily
            ) {
                GlobalImeDismissHost(modifier = Modifier.fillMaxSize()) {
                    MetaNavHost(
                        container = container,
                        pendingDeepLink = deepLink,
                        onDeepLinkConsumed = { pendingDeepLink.value = null },
                        volumeKeyEvents = volumeKeyEvents
                    )
                    CloudflareChallengeOverlay(container = container)
                    InstantStatusPillHost(controller = container.statusFeedback)
                }
                AppUpdateOverlayHost(
                    container = container,
                    activity = this
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::container.isInitialized) {
            container.onAppForegrounded()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && ::container.isInitialized) {
            LauncherIconController.applyPendingAliasOnMinimizeIfNeeded(
                context = this,
                targetPreset = container.settingsStore.current.launcherIconPreset
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun shouldConsumeReaderVolumeKey(keyCode: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false
        }
        if (!::container.isInitialized) return false
        val snap = container.settingsStore.current
        if (!snap.volumeOverride || volumeKeyEvents.subscriptionCount.value <= 0) {
            return false
        }
        if (snap.volumeYieldToPlayingMedia) {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val musicActive = runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
            if (musicActive) {
                return false
            }
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (shouldConsumeReaderVolumeKey(keyCode)) {
            if (event?.repeatCount == 0) {
                volumeKeyEvents.tryEmit(keyCode)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (shouldConsumeReaderVolumeKey(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataString = intent?.dataString ?: return
        val parsed = DeepLinkParser.parse(dataString)
        if (parsed != null) {
            pendingDeepLink.value = parsed
        }
    }
}

@Composable
private fun AppUpdateOverlayHost(
    container: MetaContainer,
    activity: MainActivity
) {
    val updateState by container.appUpdateManager.state.collectAsState()
    var canInstallPackages by remember {
        mutableStateOf(container.appUpdateManager.canRequestPackageInstalls(activity))
    }

    val installPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
        val readyPath = container.appUpdateManager.state.value.downloadedApkPath
        if (canInstallPackages && !readyPath.isNullOrBlank()) {
            val file = File(readyPath)
            if (file.isFile) {
                val launched = container.appUpdateManager.launchApkInstaller(activity, file)
                if (!launched) {
                    container.statusFeedback.show("Unable to open package installer")
                }
            }
        }
    }

    fun installOrRequestPermission(apkFile: File) {
        canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
        if (canInstallPackages) {
            val launched = container.appUpdateManager.launchApkInstaller(activity, apkFile)
            if (!launched) {
                container.statusFeedback.show("Unable to open package installer")
            }
        } else {
            installPermLauncher.launch(
                container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
            )
        }
    }

    if (updateState.showSheet && updateState.candidate != null) {
        AppUpdateSheet(
            state = updateState,
            canInstallPackages = canInstallPackages,
            onDismiss = { container.appUpdateManager.dismissSheet() },
            onDownloadAndInstall = {
                container.appUpdateManager.startDownload { apkFile ->
                    canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
                    if (canInstallPackages) {
                        container.appUpdateManager.launchApkInstaller(activity, apkFile)
                    } else {
                        installPermLauncher.launch(
                            container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                        )
                    }
                }
            },
            onInstallReadyApk = {
                val path = updateState.downloadedApkPath
                if (!path.isNullOrBlank()) {
                    installOrRequestPermission(File(path))
                }
            },
            onRequestInstallPermission = {
                installPermLauncher.launch(
                    container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                )
            },
            onCancelDownload = { container.appUpdateManager.cancelDownload() }
        )
    }
}
