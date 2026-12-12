package com.kana.meta

import android.content.Intent
import android.graphics.drawable.ColorDrawable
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
            val settings by container.settingsStore.state.collectAsState()
            val deepLink by pendingDeepLink.collectAsState()
            val updateState by container.appUpdateManager.state.collectAsState()
            var canInstallPackages by remember {
                mutableStateOf(container.appUpdateManager.canRequestPackageInstalls(this))
            }

            val installPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) {
                canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(this)
                val readyPath = container.appUpdateManager.state.value.downloadedApkPath
                if (canInstallPackages && !readyPath.isNullOrBlank()) {
                    val file = File(readyPath)
                    if (file.isFile) {
                        val launched = container.appUpdateManager.launchApkInstaller(this, file)
                        if (!launched) {
                            container.statusFeedback.show("Unable to open package installer")
                        }
                    }
                }
            }

            fun installOrRequestPermission(apkFile: File) {
                canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(this)
                if (canInstallPackages) {
                    val launched = container.appUpdateManager.launchApkInstaller(this, apkFile)
                    if (!launched) {
                        container.statusFeedback.show("Unable to open package installer")
                    }
                } else {
                    installPermLauncher.launch(
                        container.appUpdateManager.buildUnknownSourcesSettingsIntent(this)
                    )
                }
            }

            LaunchedEffect(Unit) {
                container.appUpdateManager.checkOnStartupIfEnabled()
            }

            LaunchedEffect(settings.hideMultitasking) {
                if (settings.hideMultitasking) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            MetaTheme(themeMode = settings.themeMode) {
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

                if (updateState.showSheet && updateState.candidate != null) {
                    AppUpdateSheet(
                        state = updateState,
                        canInstallPackages = canInstallPackages,
                        onDismiss = { container.appUpdateManager.dismissSheet() },
                        onDownloadAndInstall = {
                            container.appUpdateManager.startDownload { apkFile ->
                                canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(this)
                                if (canInstallPackages) {
                                    container.appUpdateManager.launchApkInstaller(this, apkFile)
                                } else {
                                    installPermLauncher.launch(
                                        container.appUpdateManager.buildUnknownSourcesSettingsIntent(this)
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
                                container.appUpdateManager.buildUnknownSourcesSettingsIntent(this)
                            )
                        },
                        onCancelDownload = { container.appUpdateManager.cancelDownload() }
                    )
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
