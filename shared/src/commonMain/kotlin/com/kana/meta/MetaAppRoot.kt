package com.kana.meta

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.setSingletonImageLoaderFactory
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.core.policy.DisguisePrivacyPolicy
import com.kana.meta.core.util.CrashCaptureStore
import com.kana.meta.data.MetaContainer
import com.kana.meta.data.update.AppBuildInfo
import com.kana.meta.platform.EdgeBackYieldState
import com.kana.meta.platform.IosBackDispatcher
import com.kana.meta.platform.LocalEdgeBackYieldState
import com.kana.meta.platform.LocalIosBackDispatcher
import com.kana.meta.platform.PlatformCrashHandler
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPaths
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformScreenBrightness
import com.kana.meta.platform.PlatformStartupTheme
import com.kana.meta.platform.withLock
import kotlin.math.abs
import com.kana.meta.ui.components.AppUpdateSheet
import com.kana.meta.ui.components.ExportJobPhase
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.InstantStatusPillHost
import com.kana.meta.ui.components.LucianFileExportModal
import com.kana.meta.ui.components.LucianThemeRevealHost
import com.kana.meta.ui.navigation.MetaNavHost
import com.kana.meta.ui.screens.auth.CloudflareChallengeOverlay
import com.kana.meta.ui.screens.pin.PinLockScreen
import com.kana.meta.ui.theme.LocalFluentColors
import com.kana.meta.ui.theme.MetaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object MetaIosRuntimeBridge {
    private val stateLock = PlatformLock()
    private var activeSystemModalCount: Int = 0
    private var themeObserver: ((Boolean) -> Unit)? = null
    private var statusBarObserver: ((Boolean) -> Unit)? = null
    private var webViewProxyHandler: ((Long, Int) -> Unit)? = null
    private var nextWebViewProxyToken: Long = 1L
    private val webViewProxyCallbacks = HashMap<Long, (Boolean) -> Unit>()
    private val pendingWebViewProxyRequests = ArrayList<Pair<Long, Int>>()
    private var hasExplicitThemeNotification: Boolean = false
    private var lastKnownDark: Boolean = true
    private var lastKnownStatusBarHidden: Boolean = false
    private var pendingColdStartDeepLink: String? = null

    fun beginSystemModalOrAuth() {
        stateLock.withLock {
            activeSystemModalCount += 1
        }
    }

    fun endSystemModalOrAuth() {
        stateLock.withLock {
            if (activeSystemModalCount > 0) {
                activeSystemModalCount -= 1
            }
        }
    }

    fun resetStaleSystemModalsIfIdle() {
        stateLock.withLock {
            activeSystemModalCount = 0
        }
    }

    fun isSystemModalOrAuthActive(): Boolean {
        return stateLock.withLock { activeSystemModalCount > 0 }
    }

    fun isDarkTheme(): Boolean {
        MetaContainer.getOrNull()?.settingsStore?.current?.themeMode?.isDark?.let { return it }
        val (notified, cached) = stateLock.withLock { hasExplicitThemeNotification to lastKnownDark }
        return if (notified) cached else PlatformStartupTheme.isPersistedDarkTheme()
    }

    fun isStatusBarHidden(): Boolean {
        return stateLock.withLock { lastKnownStatusBarHidden }
    }

    fun registerThemeObserver(observer: (Boolean) -> Unit) {
        val currentDark = isDarkTheme()
        stateLock.withLock {
            themeObserver = observer
            lastKnownDark = currentDark
        }
        observer(currentDark)
    }

    fun notifyThemeChanged(isDark: Boolean) {
        val obs = stateLock.withLock {
            hasExplicitThemeNotification = true
            lastKnownDark = isDark
            themeObserver
        }
        obs?.invoke(isDark)
    }

    fun registerStatusBarObserver(observer: (Boolean) -> Unit) {
        val currentHidden = stateLock.withLock {
            statusBarObserver = observer
            lastKnownStatusBarHidden
        }
        observer(currentHidden)
    }

    fun notifyStatusBarHiddenChanged(hidden: Boolean) {
        val obs = stateLock.withLock {
            lastKnownStatusBarHidden = hidden
            statusBarObserver
        }
        obs?.invoke(hidden)
    }

    fun registerWebViewProxyHandler(handler: (Long, Int) -> Unit) {
        val pending = stateLock.withLock {
            webViewProxyHandler = handler
            val copy = pendingWebViewProxyRequests.toList()
            pendingWebViewProxyRequests.clear()
            copy
        }
        for ((token, port) in pending) {
            handler(token, port)
        }
    }

    fun applyWebViewProxyPort(port: Int, onResult: (Boolean) -> Unit) {
        val (token, handler) = stateLock.withLock {
            val tok = nextWebViewProxyToken
            nextWebViewProxyToken += 1L
            webViewProxyCallbacks[tok] = onResult
            val h = webViewProxyHandler
            if (h == null) {
                pendingWebViewProxyRequests.add(tok to port)
                tok to null
            } else {
                tok to h
            }
        }
        if (handler != null) {
            handler(token, port)
        }
    }

    fun notifyWebViewProxyApplied(token: Long, applied: Boolean) {
        val callback = stateLock.withLock {
            webViewProxyCallbacks.remove(token)
        }
        callback?.invoke(applied)
    }

    internal fun resetWebViewProxyStateForTest() {
        stateLock.withLock {
            webViewProxyHandler = null
            nextWebViewProxyToken = 1L
            webViewProxyCallbacks.clear()
            pendingWebViewProxyRequests.clear()
        }
    }

    fun onMemoryWarning() {
        MetaContainer.getOrNull()?.onMemoryWarning()
    }

    fun onEnterBackground() {
        MetaContainer.getOrNull()?.onEnterBackground()
    }

    fun onWillResignActive() {
        PlatformScreenBrightness.onWillResignActive()
    }

    fun onProtectedDataWillBecomeUnavailable() {
        MetaContainer.getOrNull()?.onProtectedDataWillBecomeUnavailable()
    }

    fun onBecomeActive() {
        PlatformScreenBrightness.onDidBecomeActive()
        MetaContainer.getOrNull()?.onBecomeActive()
    }

    fun cancelBackgroundFlush() {
        MetaContainer.getOrNull()?.cancelBackgroundFlush()
    }

    fun recordObjcUncaughtException(name: String, reason: String, callStack: String) {
        PlatformCrashHandler.recordNativeException(
            name = name.ifBlank { "NSException" },
            reason = reason,
            callStack = callStack
        )
    }

    fun flushBackgroundState(onComplete: () -> Unit) {
        val container = MetaContainer.getOrNull()
        if (container == null) {
            onComplete()
            return
        }
        container.flushResumePageBeforeBackground(onComplete)
    }

    fun hasPendingDownloads(): Boolean {
        return MetaContainer.getOrNull()?.downloadRepository?.hasPendingOrActiveDownloads() ?: false
    }

    fun isTagSyncDue(): Boolean {
        return MetaContainer.getOrNull()?.tagsRefreshScheduler?.isSyncDue() ?: false
    }

    fun startBackgroundDownloads(onComplete: (Boolean) -> Unit) {
        MetaContainer.get().downloadRepository.startBackgroundDownloadTask(onComplete)
    }

    fun cancelBackgroundDownloads() {
        MetaContainer.getOrNull()?.downloadRepository?.cancelBackgroundDownloadTask()
    }

    fun startBackgroundTagSync(onComplete: (Boolean) -> Unit) {
        MetaContainer.get().tagsRefreshScheduler.runBackgroundRefresh(onComplete)
    }

    fun cancelBackgroundTagSync() {
        MetaContainer.getOrNull()?.tagsRefreshScheduler?.cancelBackgroundRefresh()
    }

    fun isCacheHygieneDue(): Boolean {
        return MetaContainer.getOrNull()?.cacheHygieneManager?.isBackgroundHygieneDue() ?: false
    }

    fun startBackgroundCacheHygiene(onComplete: (Boolean) -> Unit) {
        MetaContainer.get().cacheHygieneManager.startBackgroundHygiene(onComplete)
    }

    fun cancelBackgroundCacheHygiene() {
        MetaContainer.getOrNull()?.cacheHygieneManager?.cancelBackgroundHygiene()
    }

    fun onDeepLink(url: String) {
        if (url.isBlank()) return
        val container = MetaContainer.getOrNull()
        if (container != null) {
            container.submitDeepLink(url)
        } else {
            stateLock.withLock {
                pendingColdStartDeepLink = url
            }
        }
    }

    fun consumePendingColdStartDeepLink(): String? {
        return stateLock.withLock {
            val buffered = pendingColdStartDeepLink
            pendingColdStartDeepLink = null
            buffered
        }
    }

    fun isCalculatorDisguiseActive(): Boolean {
        MetaContainer.getOrNull()?.settingsStore?.current?.let { return it.isCalculatorDisguiseActive }
        return PlatformStartupTheme.isPersistedDisguiseActive()
    }

    fun privacyVeilTitle(): String {
        return DisguisePrivacyPolicy.maskAppName(isCalculatorDisguiseActive())
    }

    fun shouldHideInMultitasking(): Boolean {
        MetaContainer.getOrNull()?.settingsStore?.current?.let { snap ->
            return snap.hideMultitasking || snap.isCalculatorDisguiseActive
        }
        return PlatformStartupTheme.isPersistedHideMultitasking() ||
            PlatformStartupTheme.isPersistedDisguiseActive()
    }

    fun currentThemeBackgroundHex(): Long {
        MetaContainer.getOrNull()?.let { return it.currentThemeBackgroundHex() }
        return if (isDarkTheme()) 0xFF000000L else 0xFFF7F7FAL
    }
}

@Composable
fun MetaAppRoot() {
    val container = remember { MetaContainer.get() }
    setSingletonImageLoaderFactory { container.imageLoader }

    val settings by container.settingsStore.state.collectAsState()
    val fontState by container.fontStore.state.collectAsState()
    val isSessionLocked by container.isSessionLocked.collectAsState()
    val rawDeepLink by container.incomingDeepLink.collectAsState()
    val updateState by container.appUpdateManager.state.collectAsState()
    val exportJobState by container.downloadRepository.exportJobState.collectAsState()
    val parsedDeepLink = remember(rawDeepLink) {
        rawDeepLink?.let { DeepLinkParser.parse(it) }
    }

    LaunchedEffect(container) {
        MetaIosRuntimeBridge.consumePendingColdStartDeepLink()?.let { buffered ->
            container.submitDeepLink(buffered)
        }
        container.appUpdateManager.checkOnStartupIfEnabled()
    }

    val iosBackDispatcher = remember { IosBackDispatcher() }
    val edgeBackYieldState = remember { EdgeBackYieldState() }
    val density = LocalDensity.current
    val edgeThresholdPx = with(density) { 20.dp.toPx() }
    val triggerDragPx = with(density) { 64.dp.toPx() }

    MetaTheme(
        themeMode = settings.themeMode,
        reduceMotion = settings.reduceMotion,
        fontFamily = fontState.fontFamily
    ) {
        LucianThemeRevealHost(
            currentMode = settings.themeMode,
            onCommitTheme = { nextMode -> container.settingsStore.setThemeMode(nextMode) }
        ) {
            CompositionLocalProvider(
                LocalIosBackDispatcher provides iosBackDispatcher,
                LocalEdgeBackYieldState provides edgeBackYieldState
            ) {
            val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
            GlobalImeDismissHost(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(iosBackDispatcher, edgeBackYieldState, edgeThresholdPx, triggerDragPx, isSessionLocked, isRtlLayout) {
                            awaitEachGesture {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = PointerEventPass.Initial
                                )
                                if (isSessionLocked ||
                                    !iosBackDispatcher.hasActiveHandler() ||
                                    edgeBackYieldState.childOwnsEdgeSwipe
                                ) {
                                    return@awaitEachGesture
                                }
                                val widthPx = size.width.toFloat()
                                val inEdge = if (isRtlLayout) {
                                    down.position.x >= (widthPx - edgeThresholdPx).coerceAtLeast(0f)
                                } else {
                                    down.position.x <= edgeThresholdPx
                                }
                                if (!inEdge) {
                                    return@awaitEachGesture
                                }
                                val startX = down.position.x
                                val startY = down.position.y
                                var lastX = startX
                                var lastY = startY
                                val slop = viewConfiguration.touchSlop
                                var claimed = false
                                var aborted = false
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val tracked = event.changes.firstOrNull { it.id == down.id } ?: break
                                    lastX = tracked.position.x
                                    lastY = tracked.position.y
                                    val dx = if (isRtlLayout) startX - lastX else lastX - startX
                                    val dy = lastY - startY
                                    if (!claimed) {
                                        if (edgeBackYieldState.childOwnsEdgeSwipe) {
                                            aborted = true
                                            break
                                        }
                                        if (abs(dy) > slop && abs(dy) > abs(dx)) {
                                            aborted = true
                                            break
                                        }
                                        if (dx > slop && abs(dx) > abs(dy) * 1.5f) {
                                            claimed = true
                                            tracked.consume()
                                        }
                                    } else {
                                        tracked.consume()
                                    }
                                } while (tracked.pressed)
                                if (aborted || !claimed) return@awaitEachGesture
                                val finalDx = if (isRtlLayout) startX - lastX else lastX - startX
                                val finalDy = lastY - startY
                                if (finalDx > triggerDragPx && abs(finalDx) > abs(finalDy) * 1.5f) {
                                    iosBackDispatcher.dispatchTop()
                                }
                            }
                        }
                ) {
                    val lockedMaskModifier = if (isSessionLocked) {
                        Modifier
                            .fillMaxSize()
                            .clearAndSetSemantics {}
                            .focusProperties { canFocus = false }
                    } else {
                        Modifier.fillMaxSize()
                    }
                    val lockFocusManager = LocalFocusManager.current
                    val lockKeyboardController = LocalSoftwareKeyboardController.current
                    LaunchedEffect(isSessionLocked) {
                        if (isSessionLocked) {
                            lockFocusManager.clearFocus(force = true)
                            lockKeyboardController?.hide()
                        }
                    }

                    Box(modifier = lockedMaskModifier) {
                        MetaNavHost(
                            container = container,
                            pendingDeepLink = parsedDeepLink,
                            onDeepLinkConsumed = { container.consumeDeepLink(rawDeepLink) }
                        )

                        CloudflareChallengeOverlay(container = container)

                        InstantStatusPillHost(controller = container.statusFeedback)
                    }

                    if (!isSessionLocked && updateState.showSheet && updateState.candidate != null) {
                        AppUpdateSheet(
                            state = updateState,
                            isCalculatorDisguiseActive = settings.isCalculatorDisguiseActive,
                            onDismiss = { container.appUpdateManager.dismissSheet() },
                            onDismissLater = { container.appUpdateManager.dismissLater() },
                            onDownloadIpa = {
                                container.appUpdateManager.startDownload { path ->
                                    PlatformPhotosAndShare.shareFile(path, path.name)
                                }
                            },
                            onTogglePauseResume = {
                                container.appUpdateManager.togglePauseResume { path ->
                                    PlatformPhotosAndShare.shareFile(path, path.name)
                                }
                            },
                            onShareReadyIpa = {
                                if (!container.appUpdateManager.shareDownloadedIpa()) {
                                    container.statusFeedback.show("IPA package not found; tap Download .ipa")
                                }
                            },
                            onOpenInSideloader = {
                                if (!container.appUpdateManager.openInSideStoreOrAltStore()) {
                                    container.statusFeedback.show("Unable to open external download link")
                                }
                            },
                            onCopyUrl = {
                                if (container.appUpdateManager.copyDownloadUrl()) {
                                    container.statusFeedback.show("Download URL copied")
                                }
                            },
                            onCancelDownload = {
                                container.appUpdateManager.cancelDownload()
                            }
                        )
                    }

                    if (!isSessionLocked && exportJobState.phase != ExportJobPhase.IDLE && !exportJobState.modalDismissed) {
                        LucianFileExportModal(
                            state = exportJobState,
                            onDismiss = { container.downloadRepository.dismissExportModal() },
                            onRunInBackground = { container.downloadRepository.runExportInBackground() },
                            onCancel = { container.downloadRepository.cancelActiveExport() },
                            onRetry = { container.downloadRepository.retryFailedExport() },
                            onShare = { path ->
                                PlatformPhotosAndShare.shareFile(path, path.name)
                            },
                            onSharePaths = { paths ->
                                PlatformPhotosAndShare.shareFiles(paths, exportJobState.title.ifBlank { "Exports" })
                            }
                        )
                    }

                    if (!isSessionLocked) {
                        LastSessionCrashDialogHost(
                            container = container,
                            disguiseActive = settings.isCalculatorDisguiseActive
                        )
                    }

                    if (isSessionLocked) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(100f)
                        ) {
                            PinLockScreen(
                                disguiseActive = settings.isCalculatorDisguiseActive,
                                slideToUnlockEnabled = settings.slideToUnlockEnabled,
                                onUnlocked = { container.setSessionLocked(false) }
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun LastSessionCrashDialogHost(
    container: MetaContainer,
    disguiseActive: Boolean
) {
    var crashLog by remember { mutableStateOf<String?>(null) }
    var checked by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fluent = LocalFluentColors.current
    val appTitle = DisguisePrivacyPolicy.maskAppName(disguiseActive)

    LaunchedEffect(container) {
        if (checked) return@LaunchedEffect
        checked = true
        val loaded = withContext(Dispatchers.IO) {
            CrashCaptureStore.readLastCrashLog(PlatformPaths.appSupportDir)
        }
        if (!loaded.isNullOrBlank()) {
            crashLog = loaded
        }
    }

    val activeLog = crashLog ?: return
    val previewText = remember(activeLog) {
        activeLog.lineSequence().take(36).joinToString("\n")
    }
    AlertDialog(
        onDismissRequest = {
            crashLog = null
            scope.launch(Dispatchers.IO) {
                CrashCaptureStore.clearLastCrashLog(PlatformPaths.appSupportDir)
            }
        },
        containerColor = fluent.surfaceElevated,
        titleContentColor = fluent.textPrimary,
        textContentColor = fluent.textSecondary,
        title = {
            Text(
                text = "$appTitle crashed during your last session",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = previewText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = fluent.textSecondary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    PlatformPhotosAndShare.copyToClipboard(activeLog)
                    container.statusFeedback.show("Crash log copied to clipboard")
                    crashLog = null
                    scope.launch(Dispatchers.IO) {
                        CrashCaptureStore.clearLastCrashLog(PlatformPaths.appSupportDir)
                    }
                }
            ) {
                Text("Copy Crash Log", color = fluent.accent)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    crashLog = null
                    scope.launch(Dispatchers.IO) {
                        CrashCaptureStore.clearLastCrashLog(PlatformPaths.appSupportDir)
                    }
                }
            ) {
                Text("Dismiss", color = fluent.textSecondary)
            }
        }
    )
}
