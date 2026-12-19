package com.kana.meta.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.kana.meta.MetaIosRuntimeBridge
import com.kana.meta.core.model.ThemeMode
import com.kana.meta.core.policy.HostSecurityPolicy
import com.kana.meta.core.policy.ThemePolicy
import com.kana.meta.core.policy.TurnstileWebViewErrorPolicy
import com.kana.meta.data.prefs.SettingsStore
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.Foundation.NSSelectorFromString
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.NSUserDefaults
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UIScreen
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.alternateIconName
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.concurrent.Volatile
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference

private fun argbToUiColor(argb: Int): UIColor {
    val a = ((argb ushr 24) and 0xFF) / 255.0
    val r = ((argb ushr 16) and 0xFF) / 255.0
    val g = ((argb ushr 8) and 0xFF) / 255.0
    val b = (argb and 0xFF) / 255.0
    return UIColor(red = r, green = g, blue = b, alpha = a)
}

actual object PlatformSystemChrome {
    actual fun syncAppearance(themeMode: ThemeMode, canvasArgb: Int) {
        dispatch_async(dispatch_get_main_queue()) {
            MetaIosRuntimeBridge.notifyThemeChanged(themeMode.isDark)
            val bg = argbToUiColor(canvasArgb)
            val style = if (themeMode.isDark) {
                UIUserInterfaceStyle.UIUserInterfaceStyleDark
            } else {
                UIUserInterfaceStyle.UIUserInterfaceStyleLight
            }
            val scenes = UIApplication.sharedApplication.connectedScenes
            for (scene in scenes) {
                val ws = scene as? UIWindowScene ?: continue
                for (w in ws.windows) {
                    val window = w as? UIWindow ?: continue
                    window.overrideUserInterfaceStyle = style
                    window.backgroundColor = bg
                    window.rootViewController?.view?.backgroundColor = bg
                }
            }
        }
    }

    actual fun setImmersiveStatusBar(hidden: Boolean) {
        dispatch_async(dispatch_get_main_queue()) {
            MetaIosRuntimeBridge.notifyStatusBarHiddenChanged(hidden)
        }
    }
}

actual object PlatformStartupTheme {
    private fun defaults(): NSUserDefaults {
        return NSUserDefaults(suiteName = "com.kana.meta.${SettingsStore.PREFS_NAME}")
            ?: NSUserDefaults.standardUserDefaults
    }

    private fun readBoolSafe(defaults: NSUserDefaults, key: String): Boolean {
        return when (val raw = defaults.objectForKey(key)) {
            is Boolean -> raw
            is NSNumber -> raw.boolValue
            is String -> raw.equals("true", ignoreCase = true)
            else -> false
        }
    }

    actual fun isPersistedDarkTheme(): Boolean {
        val defaults = defaults()
        val themeStr = defaults.objectForKey(SettingsStore.KEY_THEME_SELECT) as? String
        val blackFlag = readBoolSafe(defaults, SettingsStore.KEY_BLACK_THEME)
        return ThemePolicy.resolveStartupMode(themeStr, blackFlag).isDark
    }

    actual fun isPersistedHideMultitasking(): Boolean {
        val defaults = defaults()
        return readBoolSafe(defaults, SettingsStore.KEY_HIDE_MULTITASKING)
    }

    actual fun isPersistedDisguiseActive(): Boolean {
        val defaults = defaults()
        val fakeIcon = readBoolSafe(defaults, SettingsStore.KEY_FAKE_ICON)
        val preset = (defaults.objectForKey(SettingsStore.KEY_LAUNCHER_ICON_PRESET) as? String)?.trim()
        return fakeIcon || preset.equals("calculator", ignoreCase = true)
    }
}

actual object PlatformIme {
    @OptIn(ExperimentalForeignApi::class)
    actual fun dismissKeyboard() {
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.sendAction(
                action = NSSelectorFromString("resignFirstResponder"),
                to = null,
                from = null,
                forEvent = null
            )
        }
    }
}

actual object PlatformBiometricAuthenticator {
    @OptIn(ExperimentalForeignApi::class)
    actual fun isAvailable(): Boolean {
        val ctx = LAContext()
        return ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null)
    }

    @OptIn(ExperimentalForeignApi::class)
    actual fun authenticate(
        title: String,
        subtitle: String,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        val ctx = LAContext()
        if (!ctx.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null)) {
            onResult(false, "Biometrics and device passcode are not configured")
            return
        }
        val reason = subtitle.ifBlank { title.ifBlank { "Unlock Meta" } }
        MetaIosRuntimeBridge.beginSystemModalOrAuth()
        ctx.evaluatePolicy(
            policy = LAPolicyDeviceOwnerAuthentication,
            localizedReason = reason
        ) { success, err ->
            dispatch_async(dispatch_get_main_queue()) {
                MetaIosRuntimeBridge.endSystemModalOrAuth()
                val msg = if (success || err == null) {
                    null
                } else {
                    val code = err.code
                    val isCancelled = code == -2L || code == -3L || code == -4L || code == -9L ||
                        err.localizedDescription.lowercase().contains("cancel")
                    if (isCancelled) null else err.localizedDescription
                }
                onResult(success, msg)
            }
        }
    }
}

actual object PlatformAppIconController {
    actual fun supportsAlternateIcons(): Boolean {
        return if (NSThread.isMainThread) {
            UIApplication.sharedApplication.supportsAlternateIcons
        } else {
            true
        }
    }

    actual fun setCalculatorDisguise(
        enabled: Boolean,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        val target = if (enabled) {
            com.kana.meta.core.policy.LauncherIconPreset.CALCULATOR
        } else {
            com.kana.meta.core.policy.LauncherIconPreset.DEFAULT
        }
        setAppIconPreset(target, onResult)
    }

    actual fun setAppIconPreset(
        preset: com.kana.meta.core.policy.LauncherIconPreset,
        onResult: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        dispatch_async(dispatch_get_main_queue()) {
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) {
                onResult(false, "Alternate icons are not supported on this device")
                return@dispatch_async
            }
            val targetName: String? = preset.iosIconName
            if (app.alternateIconName == targetName) {
                onResult(true, null)
                return@dispatch_async
            }
            app.setAlternateIconName(targetName) { error: NSError? ->
                dispatch_async(dispatch_get_main_queue()) {
                    if (error == null) {
                        onResult(true, null)
                    } else {
                        onResult(false, error.localizedDescription)
                    }
                }
            }
        }
    }
}

actual object PlatformAppLocale {
    actual fun applyLanguageCode(code: String) {
        val defaults = NSUserDefaults.standardUserDefaults
        if (code.isBlank() ||
            code.equals("default_value", ignoreCase = true) ||
            code.equals("system", ignoreCase = true) ||
            code.equals("sys", ignoreCase = true)
        ) {
            defaults.removeObjectForKey("AppleLanguages")
        } else {
            defaults.setObject(listOf(code), forKey = "AppleLanguages")
        }
    }
}

actual object PlatformScreenKeeper {
    actual fun setKeepScreenOn(enabled: Boolean) {
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.idleTimerDisabled = enabled
        }
    }
}

actual object PlatformScreenBrightness {
    private var savedSystemBrightness: Double? = null
    private var activeOverrideLevel: Float? = null

    private fun activeScreen(): UIScreen {
        val scenes = UIApplication.sharedApplication.connectedScenes
        var firstWindowScene: UIWindowScene? = null
        for (scene in scenes) {
            val ws = scene as? UIWindowScene ?: continue
            if (firstWindowScene == null) firstWindowScene = ws
            if (ws.activationState == platform.UIKit.UISceneActivationStateForegroundActive) {
                return ws.screen
            }
        }
        return firstWindowScene?.screen ?: UIScreen.mainScreen
    }

    actual fun setOverrideBrightness(levelOrNull: Float?) {
        dispatch_async(dispatch_get_main_queue()) {
            val screen = activeScreen()
            activeOverrideLevel = levelOrNull?.coerceIn(0.01f, 1.0f)
            val override = activeOverrideLevel
            if (override == null) {
                val prev = savedSystemBrightness
                if (prev != null) {
                    screen.brightness = prev.coerceIn(0.01, 1.0)
                    savedSystemBrightness = null
                }
            } else {
                if (savedSystemBrightness == null) {
                    savedSystemBrightness = screen.brightness
                }
                screen.brightness = override.toDouble()
            }
        }
    }

    actual fun onWillResignActive() {
        dispatch_async(dispatch_get_main_queue()) {
            val prev = savedSystemBrightness ?: return@dispatch_async
            activeScreen().brightness = prev.coerceIn(0.01, 1.0)
            savedSystemBrightness = null
        }
    }

    actual fun onDidBecomeActive() {
        dispatch_async(dispatch_get_main_queue()) {
            val override = activeOverrideLevel ?: return@dispatch_async
            val screen = activeScreen()
            if (savedSystemBrightness == null) {
                savedSystemBrightness = screen.brightness
            }
            screen.brightness = override.coerceIn(0.01f, 1.0f).toDouble()
        }
    }
}

@Composable
actual fun PlatformBackHandler(
    enabled: Boolean,
    onBack: () -> Unit
) {
    val dispatcher = LocalIosBackDispatcher.current ?: return
    val latestOnBack by rememberUpdatedState(onBack)
    val entry = remember(dispatcher) {
        com.kana.meta.platform.IosBackEntry(id = 0L, enabled = enabled, onBack = { latestOnBack() })
    }
    SideEffect {
        entry.enabled = enabled
        entry.onBack = { latestOnBack() }
    }
    DisposableEffect(dispatcher, entry) {
        dispatcher.registerEntry(entry)
        onDispose {
            dispatcher.unregister(entry)
        }
    }
}

@OptIn(ExperimentalNativeApi::class)
private class WeakTurnstileMessageHandler(
    holder: TurnstileWebViewHolder,
    onMessage: (Map<*, *>) -> Unit
) : NSObject(), WKScriptMessageHandlerProtocol {
    private var holderRef: WeakReference<TurnstileWebViewHolder>? = WeakReference(holder)
    private var callback: ((Map<*, *>) -> Unit)? = onMessage

    fun detach() {
        holderRef = null
        callback = null
    }

    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage
    ) {
        val h = holderRef?.get() ?: return
        if (h.disposed) return
        val cb = callback ?: return
        val body = didReceiveScriptMessage.body as? Map<*, *> ?: return
        dispatch_async(dispatch_get_main_queue()) {
            val activeHolder = holderRef?.get() ?: return@dispatch_async
            if (!activeHolder.disposed) {
                cb(body)
            }
        }
    }
}

private class TurnstileNavigationDelegate(
    private val isDisposed: () -> Boolean,
    private val isTokenObtained: () -> Boolean,
    private val onFatalError: (String) -> Unit
) : NSObject(), WKNavigationDelegateProtocol {

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit
    ) {
        if (isDisposed()) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
            return
        }
        val isMain = decidePolicyForNavigationAction.targetFrame?.isMainFrame() ?: true
        if (!isMain) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        val target = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
        if (target.isEmpty() || target == "about:blank" || HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        } else {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        }
    }

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationResponse: WKNavigationResponse,
        decisionHandler: (WKNavigationResponsePolicy) -> Unit
    ) {
        if (isDisposed()) {
            decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel)
            return
        }
        val isMain = decidePolicyForNavigationResponse.isForMainFrame()
        val url = decidePolicyForNavigationResponse.response.URL?.absoluteString
        val httpResp = decidePolicyForNavigationResponse.response as? platform.Foundation.NSHTTPURLResponse
        val status = httpResp?.statusCode?.toInt() ?: 200
        if (status >= 400 && TurnstileWebViewErrorPolicy.isFatalHttpError(url, isMain, status) && !isTokenObtained()) {
            onFatalError("http_$status")
        }
        decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
    }

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        didFailNavigation: WKNavigation?,
        withError: NSError
    ) {
        if (isDisposed()) return
        val code = withError.code.toInt()
        if (code == -999 || isTokenObtained()) return
        onFatalError("webview_error_$code")
    }

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        didFailProvisionalNavigation: WKNavigation?,
        withError: NSError
    ) {
        if (isDisposed()) return
        val code = withError.code.toInt()
        if (code == -999 || isTokenObtained()) return
        onFatalError("webview_error_$code")
    }

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
        if (isDisposed() || isTokenObtained()) return
        onFatalError("webcontent_terminated")
    }
}

@OptIn(ExperimentalForeignApi::class, ExperimentalComposeUiApi::class)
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
    val latestRendered by rememberUpdatedState(onWidgetRendered)
    val latestToken by rememberUpdatedState(onToken)
    val latestExpired by rememberUpdatedState(onExpired)
    val latestError by rememberUpdatedState(onError)

    val holder = remember { TurnstileWebViewHolder() }

    val turnstileBridgeScript = remember {
        """
        window.MetaTurnstile = {
          onWidgetRendered: function() {
            if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.MetaTurnstile) {
              window.webkit.messageHandlers.MetaTurnstile.postMessage({type: 'rendered'});
            }
          },
          onToken: function(t) {
            if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.MetaTurnstile) {
              window.webkit.messageHandlers.MetaTurnstile.postMessage({type: 'token', value: String(t || '')});
            }
          },
          onExpired: function() {
            if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.MetaTurnstile) {
              window.webkit.messageHandlers.MetaTurnstile.postMessage({type: 'expired'});
            }
          },
          onError: function(c) {
            if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.MetaTurnstile) {
              window.webkit.messageHandlers.MetaTurnstile.postMessage({type: 'error', value: String(c || 'widget_error')});
            }
          }
        };
        """.trimIndent()
    }

    fun cleanupWebView(view: WKWebView?) {
        if (holder.cleanedUp) return
        holder.cleanedUp = true
        holder.disposed = true
        holder.handler?.detach()
        holder.controller?.removeScriptMessageHandlerForName("MetaTurnstile")
        holder.controller?.removeAllUserScripts()
        (view ?: holder.webView)?.let { wv ->
            wv.stopLoading()
            wv.navigationDelegate = null
        }
        holder.webView = null
        holder.controller = null
        holder.handler = null
        holder.delegate = null
    }

    DisposableEffect(Unit) {
        holder.disposed = false
        holder.cleanedUp = false
        onDispose {
            cleanupWebView(holder.webView)
        }
    }

    UIKitView(
        modifier = modifier,
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true
        ),
        factory = {
            val contentController = WKUserContentController()
            val bridgeUserScript = WKUserScript(
                source = turnstileBridgeScript,
                injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                forMainFrameOnly = true
            )
            contentController.addUserScript(bridgeUserScript)
            val msgHandler = WeakTurnstileMessageHandler(holder = holder) { payload ->
                if (holder.disposed) return@WeakTurnstileMessageHandler
                when (payload["type"] as? String) {
                    "rendered" -> latestRendered()
                    "token" -> {
                        val tok = (payload["value"] as? String)?.trim().orEmpty()
                        if (tok.isNotEmpty()) {
                            holder.tokenObtained = true
                            latestToken(tok)
                        }
                    }
                    "expired" -> {
                        holder.tokenObtained = false
                        latestExpired()
                    }
                    "error" -> {
                        holder.tokenObtained = false
                        val code = (payload["value"] as? String)?.trim().orEmpty().ifBlank { "widget_error" }
                        latestError(code)
                    }
                }
            }
            contentController.addScriptMessageHandler(msgHandler, name = "MetaTurnstile")

            val config = WKWebViewConfiguration().apply {
                userContentController = contentController
                websiteDataStore = WKWebsiteDataStore.defaultDataStore()
            }
            val navDelegate = TurnstileNavigationDelegate(
                isDisposed = { holder.disposed },
                isTokenObtained = { holder.tokenObtained },
                onFatalError = { code -> if (!holder.disposed) latestError(code) }
            )
            val webView = WKWebView(frame = CGRectMake(0.0, 0.0, 320.0, 76.0), configuration = config).apply {
                autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
                opaque = false
                backgroundColor = argbToUiColor(surfaceArgb)
                scrollView.scrollEnabled = false
                scrollView.bounces = false
                scrollView.backgroundColor = UIColor.clearColor
                navigationDelegate = navDelegate
                customUserAgent = PlatformUserAgent.current()
            }
            holder.controller = contentController
            holder.handler = msgHandler
            holder.delegate = navDelegate
            holder.webView = webView
            holder.lastLoadKey = loadKey
            holder.tokenObtained = false
            val baseNsUrl = NSURL.URLWithString(originUrl)
            webView.loadHTMLString(htmlContent, baseURL = baseNsUrl)
            webView
        },
        update = { webView ->
            webView.backgroundColor = argbToUiColor(surfaceArgb)
            if (holder.lastLoadKey != loadKey) {
                holder.lastLoadKey = loadKey
                holder.tokenObtained = false
                val baseNsUrl = NSURL.URLWithString(originUrl)
                webView.loadHTMLString(htmlContent, baseURL = baseNsUrl)
            }
        },
        onRelease = { view ->
            cleanupWebView(view)
        }
    )
}

private class TurnstileWebViewHolder {
    @Volatile
    var disposed: Boolean = false
    @Volatile
    var cleanedUp: Boolean = false
    var webView: WKWebView? = null
    var controller: WKUserContentController? = null
    var handler: WeakTurnstileMessageHandler? = null
    var delegate: TurnstileNavigationDelegate? = null
    var lastLoadKey: String = ""
    var tokenObtained: Boolean = false
}

private class CloudflareNavigationDelegate(
    private val isDisposed: () -> Boolean,
    private val initialClearanceProvider: () -> String?,
    private val lastUrlProvider: () -> String,
    private val onUrl: (String) -> Unit,
    private val onPossibleClearance: () -> Unit
) : NSObject(), WKNavigationDelegateProtocol {
    private var clearanceDispatched: Boolean = false

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit
    ) {
        if (isDisposed()) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
            return
        }
        val isMain = decidePolicyForNavigationAction.targetFrame?.isMainFrame() ?: true
        if (!isMain) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        val target = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
        if (target.isEmpty() || target == "about:blank" || HostSecurityPolicy.isAllowedChallengeNavigationUrl(target)) {
            if (target.isNotEmpty()) onUrl(target)
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
        } else {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        }
    }

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
        if (isDisposed()) return
        val urlToReload = lastUrlProvider()
        if (urlToReload.isNotBlank()) {
            NSURL.URLWithString(urlToReload)?.let { nsUrl ->
                webView.loadRequest(NSURLRequest.requestWithURL(nsUrl))
            }
        }
    }

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        if (isDisposed() || clearanceDispatched) return
        val currentUrl = webView.URL?.absoluteString.orEmpty()
        if (currentUrl.isNotEmpty()) onUrl(currentUrl)
        WKWebsiteDataStore.defaultDataStore().httpCookieStore.getAllCookies { list ->
            if (isDisposed()) return@getAllCookies
            var latestClearance: String? = null
            if (list != null) {
                for (item in list) {
                    val cookie = item as? platform.Foundation.NSHTTPCookie ?: continue
                    if (cookie.name == "cf_clearance" && cookie.value.isNotEmpty()) {
                        latestClearance = cookie.value
                        break
                    }
                }
            }
            val initial = initialClearanceProvider()
            val hasFreshClearance = !latestClearance.isNullOrEmpty() &&
                (initial.isNullOrEmpty() || latestClearance != initial)
            if (hasFreshClearance && !clearanceDispatched && !isDisposed()) {
                webView.evaluateJavaScript("document.title") { titleResult, _ ->
                    if (isDisposed()) return@evaluateJavaScript
                    val title = (titleResult as? String)?.trim().orEmpty().lowercase()
                    val isInterstitial = title.contains("just a moment") ||
                        title.contains("attention required") ||
                        title.contains("checking your browser")
                    if (!isInterstitial && !clearanceDispatched && !isDisposed()) {
                        clearanceDispatched = true
                        dispatch_async(dispatch_get_main_queue()) {
                            if (!isDisposed()) {
                                onPossibleClearance()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class, ExperimentalComposeUiApi::class)
@Composable
actual fun PlatformCloudflareWebView(
    targetUrl: String,
    userAgent: String,
    onClearanceReady: () -> Unit,
    onUrlChanged: (String) -> Unit,
    modifier: Modifier
) {
    val latestClearance by rememberUpdatedState(onClearanceReady)
    val latestUrlChanged by rememberUpdatedState(onUrlChanged)
    val holder = remember { CloudflareWebViewHolder() }

    fun cleanupWebView(view: WKWebView?) {
        if (holder.cleanedUp) return
        holder.cleanedUp = true
        holder.disposed = true
        (view ?: holder.webView)?.let { wv ->
            wv.stopLoading()
            wv.navigationDelegate = null
        }
        holder.webView = null
        holder.delegate = null
    }

    DisposableEffect(Unit) {
        holder.disposed = false
        holder.cleanedUp = false
        onDispose {
            cleanupWebView(holder.webView)
        }
    }

    UIKitView(
        modifier = modifier,
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true
        ),
        factory = {
            val dataStore = WKWebsiteDataStore.defaultDataStore()
            val config = WKWebViewConfiguration().apply {
                websiteDataStore = dataStore
            }
            val delegate = CloudflareNavigationDelegate(
                isDisposed = { holder.disposed },
                initialClearanceProvider = { holder.initialClearance },
                lastUrlProvider = { holder.lastUrl },
                onUrl = { u -> if (!holder.disposed) latestUrlChanged(u) },
                onPossibleClearance = { if (!holder.disposed) latestClearance() }
            )
            val initialFrame = UIScreen.mainScreen.bounds
            val webView = WKWebView(frame = initialFrame, configuration = config).apply {
                autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
                opaque = false
                backgroundColor = argbToUiColor(MetaIosRuntimeBridge.currentThemeBackgroundHex().toInt())
                navigationDelegate = delegate
                customUserAgent = userAgent.ifBlank { PlatformUserAgent.current() }
            }
            holder.webView = webView
            holder.delegate = delegate
            holder.lastUrl = targetUrl
            holder.initialClearanceCaptured = false
            dataStore.httpCookieStore.getAllCookies { existing ->
                if (holder.disposed) return@getAllCookies
                var captured: String? = null
                if (existing != null) {
                    for (item in existing) {
                        val c = item as? platform.Foundation.NSHTTPCookie ?: continue
                        if (c.name == "cf_clearance" && c.value.isNotEmpty()) {
                            captured = c.value
                            break
                        }
                    }
                }
                dispatch_async(dispatch_get_main_queue()) {
                    if (holder.disposed) return@dispatch_async
                    val activeWebView = holder.webView ?: return@dispatch_async
                    holder.initialClearance = captured
                    holder.initialClearanceCaptured = true
                    val urlToLoad = holder.lastUrl
                    if (urlToLoad.isNotBlank()) {
                        NSURL.URLWithString(urlToLoad)?.let { nsUrl ->
                            activeWebView.loadRequest(NSURLRequest.requestWithURL(nsUrl))
                        }
                    }
                }
            }
            webView
        },
        update = { webView ->
            webView.backgroundColor = argbToUiColor(MetaIosRuntimeBridge.currentThemeBackgroundHex().toInt())
            if (!holder.disposed && holder.lastUrl != targetUrl && targetUrl.isNotBlank()) {
                holder.lastUrl = targetUrl
                if (holder.initialClearanceCaptured) {
                    NSURL.URLWithString(targetUrl)?.let { nsUrl ->
                        webView.loadRequest(NSURLRequest.requestWithURL(nsUrl))
                    }
                }
            }
        },
        onRelease = { view ->
            cleanupWebView(view)
        }
    )
}

private class CloudflareWebViewHolder {
    @Volatile
    var disposed: Boolean = false
    @Volatile
    var cleanedUp: Boolean = false
    var webView: WKWebView? = null
    var delegate: CloudflareNavigationDelegate? = null
    var lastUrl: String = ""
    var initialClearance: String? = null
    var initialClearanceCaptured: Boolean = false
}
