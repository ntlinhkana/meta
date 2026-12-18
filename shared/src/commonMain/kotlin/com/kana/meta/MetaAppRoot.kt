package com.kana.meta

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.compose.setSingletonImageLoaderFactory
import com.kana.meta.core.policy.DeepLinkParser
import com.kana.meta.data.MetaContainer
import com.kana.meta.platform.IosBackDispatcher
import com.kana.meta.platform.LocalIosBackDispatcher
import com.kana.meta.platform.PlatformLock
import com.kana.meta.platform.PlatformPhotosAndShare
import com.kana.meta.platform.PlatformStartupTheme
import com.kana.meta.platform.withLock
import kotlin.math.abs
import com.kana.meta.ui.components.AppUpdateSheet
import com.kana.meta.ui.components.GlobalImeDismissHost
import com.kana.meta.ui.components.InstantStatusPillHost
import com.kana.meta.ui.navigation.MetaNavHost
import com.kana.meta.ui.screens.auth.CloudflareChallengeOverlay
import com.kana.meta.ui.theme.MetaTheme

object MetaIosRuntimeBridge {
    private val stateLock = PlatformLock()
    private var activeSystemModalCount: Int = 0
    private var themeObserver: ((Boolean) -> Unit)? = null
    private var statusBarObserver: ((Boolean) -> Unit)? = null
    private var webViewProxyHandler: ((Int) -> Unit)? = null
    private val webViewProxyCallbacks = ArrayList<(Boolean) -> Unit>()
    private var pendingWebViewProxyPort: Int? = null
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

    fun registerWebViewProxyHandler(handler: (Int) -> Unit) {
        val pending = stateLock.withLock {
            webViewProxyHandler = handler
            val p = pendingWebViewProxyPort
            pendingWebViewProxyPort = null
            p
        }
        if (pending != null) {
            handler(pending)
        }
    }

    fun applyWebViewProxyPort(port: Int, onResult: (Boolean) -> Unit) {
        val handler = stateLock.withLock {
            val h = webViewProxyHandler
            if (h == null) {
                pendingWebViewProxyPort = port
                null
            } else {
                webViewProxyCallbacks.add(onResult)
                h
            }
        }
        if (handler != null) {
            handler(port)
        } else {
            onResult(false)
        }
    }

    fun notifyWebViewProxyApplied(applied: Boolean) {
        val callbacks = stateLock.withLock {
            val copy = webViewProxyCallbacks.toList()
            webViewProxyCallbacks.clear()
            copy
        }
        for (cb in callbacks) {
            cb(applied)
        }
    }

    fun onMemoryWarning() {
        MetaContainer.getOrNull()?.onMemoryWarning()
    }

    fun onEnterBackground() {
        MetaContainer.getOrNull()?.onEnterBackground()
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

    fun shouldHideInMultitasking(): Boolean {
        return MetaContainer.getOrNull()?.settingsStore?.current?.hideMultitasking ?: false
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
    val rawDeepLink by container.incomingDeepLink.collectAsState()
    val updateState by container.appUpdateManager.state.collectAsState()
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
    val density = LocalDensity.current
    val edgeThresholdPx = with(density) { 20.dp.toPx() }
    val triggerDragPx = with(density) { 64.dp.toPx() }

    MetaTheme(themeMode = settings.themeMode) {
        CompositionLocalProvider(LocalIosBackDispatcher provides iosBackDispatcher) {
            GlobalImeDismissHost(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(iosBackDispatcher, edgeThresholdPx, triggerDragPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (down.position.x > edgeThresholdPx || !iosBackDispatcher.hasActiveHandler()) {
                                    return@awaitEachGesture
                                }
                                val startX = down.position.x
                                val startY = down.position.y
                                var lastX = startX
                                var lastY = startY
                                do {
                                    val event = awaitPointerEvent()
                                    val tracked = event.changes.firstOrNull { it.id == down.id } ?: break
                                    lastX = tracked.position.x
                                    lastY = tracked.position.y
                                } while (tracked.pressed)
                                val dx = lastX - startX
                                val dy = lastY - startY
                                if (dx > triggerDragPx && abs(dx) > abs(dy) * 1.5f) {
                                    iosBackDispatcher.dispatchTop()
                                }
                            }
                        }
                ) {
                    MetaNavHost(
                        container = container,
                        pendingDeepLink = parsedDeepLink,
                        onDeepLinkConsumed = { container.consumeDeepLink(rawDeepLink) }
                    )

                    CloudflareChallengeOverlay(container = container)

                    InstantStatusPillHost(controller = container.statusFeedback)

                    if (updateState.showSheet && updateState.candidate != null) {
                        AppUpdateSheet(
                            state = updateState,
                            onDismiss = { container.appUpdateManager.dismissSheet() },
                            onDownloadIpa = {
                                container.appUpdateManager.startDownload { path ->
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
                }
            }
        }
    }
}
