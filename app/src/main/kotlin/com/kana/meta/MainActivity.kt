package com.kana.meta

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.core.policy.DeepLinkTarget
import com.kana.meta.core.policy.LauncherIconController
import com.kana.meta.core.util.CrashCaptureHandler
import com.kana.meta.data.MetaContainer
import com.kana.meta.ui.components.AppUpdateSheet
import com.kana.meta.ui.components.FluentBottomSheetHostProvider
import com.kana.meta.ui.components.FluentBottomSheetPortalOverlay
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.InstantStatusPillHost
import com.kana.meta.ui.components.LucianThemeRevealHost
import com.kana.meta.ui.navigation.MetaNavHost
import com.kana.meta.ui.screens.auth.CloudflareChallengeOverlay
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.MetaTheme
import com.kana.meta.ui.theme.resolveRawFluentTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var container: MetaContainer
    private val pendingDeepLink = MutableStateFlow<DeepLinkTarget?>(null)
    private val volumeKeyEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    private var screenOffReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && ::container.isInitialized) {
                container.onScreenTurnedOff()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        container = MetaContainer.get(this)
        val initialSnap = container.settingsStore.current
        val initialSecure = initialSnap.hideMultitasking || initialSnap.isCalculatorDisguiseActive
        if (initialSecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(!(initialSecure || initialSnap.hasCredentialsLock))
        }
        val startupTheme = initialSnap.themeMode
        val startupCanvasArgb = resolveRawFluentTokens(this, startupTheme).canvas.toArgb()
        window.setBackgroundDrawable(startupCanvasArgb.toDrawable())
        val startupInsets = WindowCompat.getInsetsController(window, window.decorView)
        val lightSystemBars = !startupTheme.isDark
        startupInsets.isAppearanceLightStatusBars = lightSystemBars
        startupInsets.isAppearanceLightNavigationBars = lightSystemBars

        registerScreenOffReceiverSafely()
        handleIncomingIntent(intent)

        setContent {
            val themeModeFlow = remember(container) {
                container.settingsStore.state.map { it.themeMode }.distinctUntilChanged()
            }
            val secureWindowFlow = remember(container) {
                container.settingsStore.state
                    .map { it.hideMultitasking || it.isCalculatorDisguiseActive }
                    .distinctUntilChanged()
            }
            val credentialsLockFlow = remember(container) {
                container.settingsStore.state
                    .map { it.hasCredentialsLock }
                    .distinctUntilChanged()
            }
            val reduceMotionFlow = remember(container) {
                container.settingsStore.state.map { it.reduceMotion }.distinctUntilChanged()
            }
            val themeMode by themeModeFlow.collectAsState(initial = startupTheme)
            val secureWindow by secureWindowFlow.collectAsState(
                initial = initialSnap.hideMultitasking || initialSnap.isCalculatorDisguiseActive
            )
            val hasCredentialsLock by credentialsLockFlow.collectAsState(
                initial = initialSnap.hasCredentialsLock
            )
            val reduceMotion by reduceMotionFlow.collectAsState(initial = initialSnap.reduceMotion)
            val isSessionLocked by container.isSessionLocked.collectAsState()
            val fontState by container.fontStore.state.collectAsState()
            val deepLink by pendingDeepLink.collectAsState()

            LaunchedEffect(Unit) {
                container.appUpdateManager.checkOnStartupIfEnabled()
            }

            LaunchedEffect(secureWindow, hasCredentialsLock) {
                if (secureWindow) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    setRecentsScreenshotEnabled(!(secureWindow || hasCredentialsLock))
                }
            }

            MetaTheme(
                themeMode = themeMode,
                fontFamily = fontState.fontFamily,
                reduceMotion = reduceMotion,
                isSessionLocked = isSessionLocked
            ) {
                LucianThemeRevealHost(
                    currentMode = themeMode,
                    onCommitTheme = { nextMode ->
                        container.settingsStore.setThemeMode(nextMode)
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    FluentBottomSheetHostProvider {
                        GlobalImeDismissHost(modifier = Modifier.fillMaxSize()) {
                            MetaNavHost(
                                container = container,
                                pendingDeepLink = deepLink,
                                onDeepLinkConsumed = { pendingDeepLink.value = null },
                                volumeKeyEvents = volumeKeyEvents
                            )
                            CloudflareChallengeOverlay(container = container)
                            FluentBottomSheetPortalOverlay(modifier = Modifier.fillMaxSize())
                            InstantStatusPillHost(controller = container.statusFeedback)
                        }
                        AppUpdateOverlayHost(
                            container = container,
                            activity = this
                        )
                        LastSessionCrashDialogHost(
                            container = container,
                            context = this
                        )
                    }
                }
            }
        }
    }

    private fun registerScreenOffReceiverSafely() {
        if (screenOffReceiverRegistered) return
        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenOffReceiverRegistered = true
        } catch (_: Throwable) {
            screenOffReceiverRegistered = false
        }
    }

    override fun onStart() {
        super.onStart()
        if (::container.isInitialized) {
            container.cloudflareBridge.setAppForegrounded(true)
            container.evaluateLockOnForeground()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::container.isInitialized) {
            container.cloudflareBridge.setAppForegrounded(true)
            container.evaluateLockOnForeground()
            val maxHz = runCatching {
                val d = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    display
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay
                }
                d?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
            }.getOrDefault(0f)
            container.onAppForegrounded(maxHz)
        }
    }

    override fun onPause() {
        super.onPause()
        if (::container.isInitialized) {
            container.onAppPaused()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && ::container.isInitialized) {
            container.cloudflareBridge.setAppForegrounded(false)
            container.onAppBackgrounded()
            LauncherIconController.applyPendingAliasOnMinimizeIfNeeded(
                context = this,
                targetPreset = container.settingsStore.current.launcherIconPreset
            )
        }
    }

    override fun onDestroy() {
        if (screenOffReceiverRegistered) {
            try {
                unregisterReceiver(screenOffReceiver)
            } catch (_: IllegalArgumentException) {
            }
            screenOffReceiverRegistered = false
        }
        super.onDestroy()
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
        if (container.isSessionLocked.value) return false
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
    if (!updateState.showSheet) return
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val disguiseFlow = remember(container) {
        container.settingsStore.state
            .map { it.isCalculatorDisguiseActive }
            .distinctUntilChanged()
    }
    val isCalculatorDisguiseActive by disguiseFlow.collectAsState(
        initial = container.settingsStore.current.isCalculatorDisguiseActive
    )
    var canInstallPackages by remember {
        mutableStateOf(container.appUpdateManager.canRequestPackageInstalls(activity))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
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

    val installScope = rememberCoroutineScope()
    fun installOrRequestPermission(apkFile: File) {
        if (container.rootManager.isSilentOtaActive()) {
            val allowDowngrade = container.rootManager.currentSettings.silentOtaAllowDowngrade
            container.statusFeedback.show("Installing update silently...")
            installScope.launch {
                val res = com.kana.meta.core.util.runSuspendCatching {
                    container.rootManager.trySilentOtaInstall(apkFile, allowDowngrade)
                }.getOrElse { err ->
                    com.kana.meta.data.root.RootOpResult.Err(-5, err.message ?: "Silent OTA failed")
                }
                if (res.isOk) {
                    container.statusFeedback.show("Update installed silently")
                } else {
                    canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
                    if (canInstallPackages) {
                        val launched = container.appUpdateManager.launchApkInstaller(activity, apkFile)
                        if (!launched) {
                            container.statusFeedback.show("Unable to open package installer")
                        }
                    } else {
                        try {
                            installPermLauncher.launch(
                                container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                            )
                        } catch (_: android.content.ActivityNotFoundException) {
                            container.statusFeedback.show("Cannot open install permission settings on this device")
                        }
                    }
                }
            }
            return
        }
        canInstallPackages = container.appUpdateManager.canRequestPackageInstalls(activity)
        if (canInstallPackages) {
            val launched = container.appUpdateManager.launchApkInstaller(activity, apkFile)
            if (!launched) {
                container.statusFeedback.show("Unable to open package installer")
            }
        } else {
            try {
                installPermLauncher.launch(
                    container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                )
            } catch (_: android.content.ActivityNotFoundException) {
                container.statusFeedback.show("Cannot open install permission settings on this device")
            }
        }
    }

    if (!isSessionLocked && updateState.candidate != null) {
        AppUpdateSheet(
            state = updateState,
            canInstallPackages = canInstallPackages,
            onDismiss = { container.appUpdateManager.dismissSheet() },
            onDismissLater = { container.appUpdateManager.dismissLater() },
            onDownloadAndInstall = {
                container.appUpdateManager.startDownload()
            },
            onInstallReadyApk = {
                val path = updateState.downloadedApkPath
                if (!path.isNullOrBlank()) {
                    installOrRequestPermission(File(path))
                }
            },
            onRequestInstallPermission = {
                try {
                    installPermLauncher.launch(
                        container.appUpdateManager.buildUnknownSourcesSettingsIntent(activity)
                    )
                } catch (_: android.content.ActivityNotFoundException) {
                    container.statusFeedback.show("Cannot open install permission settings on this device")
                }
            },
            onCancelDownload = { container.appUpdateManager.cancelDownload() },
            isCalculatorDisguiseActive = isCalculatorDisguiseActive,
            onTogglePauseResume = { container.appUpdateManager.togglePauseResume() },
            onReDownload = { container.appUpdateManager.reDownload() }
        )
    }
}

@Composable
private fun LastSessionCrashDialogHost(
    container: MetaContainer,
    context: Context
) {
    val fluent = LocalFluentColors.current
    val scope = rememberCoroutineScope()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    var crashReport by remember { mutableStateOf<String?>(null) }
    var dismissedInSession by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            CrashCaptureHandler.readLastCrashLog(context)
        }
        crashReport = loaded
    }

    val activeReport = crashReport
    if (isSessionLocked || dismissedInSession || activeReport.isNullOrBlank()) return

    fun clearAndDismiss() {
        dismissedInSession = true
        crashReport = null
        scope.launch(Dispatchers.IO) {
            CrashCaptureHandler.clearLastCrashLog(context)
        }
    }

    AlertDialog(
        onDismissRequest = { clearAndDismiss() },
        containerColor = fluent.surfaceElevated,
        titleContentColor = fluent.textPrimary,
        textContentColor = fluent.textSecondary,
        title = {
            Text(
                text = "Meta crashed during your last session",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = fluent.textPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "A local crash trace was saved before exit. Copy it to share the exact stacktrace, or dismiss to delete the log.",
                    style = MaterialTheme.typography.bodySmall,
                    color = fluent.textSecondary
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = fluent.sunken,
                    border = BorderStroke(1.dp, fluent.border)
                ) {
                    Text(
                        text = activeReport,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = fluent.textPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val copied = try {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Meta Crash Log", activeReport))
                            true
                        } else {
                            false
                        }
                    } catch (_: Throwable) {
                        false
                    }
                    container.statusFeedback.show(
                        if (copied) "Crash log copied to clipboard" else "Could not access system clipboard"
                    )
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = fluent.accent,
                    contentColor = fluent.onAccent
                )
            ) {
                Text("Copy Crash Log")
            }
        },
        dismissButton = {
            TextButton(onClick = { clearAndDismiss() }) {
                Text("Dismiss", color = fluent.textSecondary)
            }
        }
    )
}
