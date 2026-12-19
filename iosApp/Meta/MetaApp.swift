import BackgroundTasks
import ComposeApp
import Darwin
import Network
import SwiftUI
import UIKit
import WebKit

final class MetaAppDelegate: NSObject, UIApplicationDelegate {
    private var privacyVeilWindow: UIWindow?
    private var downloadsBgTaskId: String?
    private var tagSyncBgTaskId: String?
    private var cacheHygieneBgTaskId: String?
    private var registeredBgTaskIds: Set<String> = []
    private var permitsBgFetch: Bool = false
    private var permitsBgProcessing: Bool = false

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        signal(SIGPIPE, SIG_IGN)
        NSSetUncaughtExceptionHandler { exception in
            let name = exception.name.rawValue
            let reason = exception.reason ?? ""
            let callStack = exception.callStackSymbols.joined(separator: "\n")
            MetaIosRuntimeBridge.shared.recordObjcUncaughtException(
                name: name,
                reason: reason,
                callStack: callStack
            )
        }
        bumpFileDescriptorLimit()
        registerWebViewProxyHandler()
        registerBackgroundTasks()
        registerLifecycleObservers()
        return true
    }

    private func registerWebViewProxyHandler() {
        MetaIosRuntimeBridge.shared.registerWebViewProxyHandler { tokenNumber, portNumber in
            let token = tokenNumber.int64Value
            let port = portNumber.intValue
            DispatchQueue.main.async {
                if #available(iOS 17.0, *) {
                    let store = WKWebsiteDataStore.default()
                    if port > 0 && port <= 65535, let nwPort = NWEndpoint.Port(rawValue: UInt16(port)) {
                        let endpoint = NWEndpoint.hostPort(host: "127.0.0.1", port: nwPort)
                        var config = ProxyConfiguration(httpCONNECTProxy: endpoint)
                        config.excludedDomains = [
                            "localhost",
                            "127.0.0.1",
                            "::1",
                            "github.com",
                            "githubusercontent.com",
                            "githubassets.com",
                            "1.1.1.1",
                            "1.0.0.1",
                            "8.8.8.8",
                            "8.8.4.4",
                            "9.9.9.9",
                            "149.112.112.112",
                            "94.140.14.140",
                            "94.140.14.141",
                            "223.5.5.5",
                            "223.6.6.6",
                            "1.12.12.12",
                            "120.53.53.53",
                            "cloudflare-dns.com",
                            "one.one.one.one",
                            "dns.google",
                            "dns.quad9.net",
                            "dns.adguard-dns.com",
                            "dns.adguard.com",
                            "dns.alidns.com",
                            "doh.pub"
                        ]
                        store.proxyConfigurations = [config]
                        MetaIosRuntimeBridge.shared.notifyWebViewProxyApplied(token: token, applied: true)
                    } else {
                        store.proxyConfigurations = []
                        MetaIosRuntimeBridge.shared.notifyWebViewProxyApplied(token: token, applied: false)
                    }
                } else {
                    MetaIosRuntimeBridge.shared.notifyWebViewProxyApplied(token: token, applied: false)
                }
            }
        }
    }

    func application(
        _ app: UIApplication,
        open url: URL,
        options: [UIApplication.OpenURLOptionsKey: Any] = [:]
    ) -> Bool {
        MetaIosRuntimeBridge.shared.onDeepLink(url: url.absoluteString)
        return true
    }

    private func bumpFileDescriptorLimit() {
        var limit = rlimit()
        if getrlimit(RLIMIT_NOFILE, &limit) == 0 {
            let desired: rlim_t = 2048
            let target = min(limit.rlim_max, max(limit.rlim_cur, desired))
            if target > limit.rlim_cur {
                limit.rlim_cur = target
                _ = setrlimit(RLIMIT_NOFILE, &limit)
            }
        }
    }

    private func registerBackgroundTasks() {
        let modes = Set((Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String]) ?? [])
        permitsBgFetch = modes.contains("fetch")
        permitsBgProcessing = modes.contains("processing")
        let permitted = (Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String]) ?? []
        downloadsBgTaskId = permitted.first(where: { $0.hasSuffix(".downloads") })
        tagSyncBgTaskId = permitted.first(where: { $0.hasSuffix(".tagsync") })
        cacheHygieneBgTaskId = permitted.first(where: { $0.hasSuffix(".cachehygiene") })

        if permitsBgProcessing, let id = downloadsBgTaskId {
            let ok = BGTaskScheduler.shared.register(forTaskWithIdentifier: id, using: nil) { task in
                var completed = false
                let finish: (Bool) -> Void = { success in
                    DispatchQueue.main.async {
                        guard !completed else { return }
                        completed = true
                        task.setTaskCompleted(success: success)
                    }
                }
                task.expirationHandler = {
                    MetaIosRuntimeBridge.shared.cancelBackgroundDownloads()
                    finish(false)
                }
                MetaIosRuntimeBridge.shared.startBackgroundDownloads { success in
                    finish(success.boolValue)
                }
            }
            if ok { registeredBgTaskIds.insert(id) }
        }

        if permitsBgFetch, let id = tagSyncBgTaskId {
            let ok = BGTaskScheduler.shared.register(forTaskWithIdentifier: id, using: nil) { task in
                var completed = false
                let finish: (Bool) -> Void = { success in
                    DispatchQueue.main.async {
                        guard !completed else { return }
                        completed = true
                        task.setTaskCompleted(success: success)
                    }
                }
                task.expirationHandler = {
                    MetaIosRuntimeBridge.shared.cancelBackgroundTagSync()
                    finish(false)
                }
                MetaIosRuntimeBridge.shared.startBackgroundTagSync { success in
                    finish(success.boolValue)
                }
            }
            if ok { registeredBgTaskIds.insert(id) }
        }

        if permitsBgProcessing, let id = cacheHygieneBgTaskId {
            let ok = BGTaskScheduler.shared.register(forTaskWithIdentifier: id, using: nil) { task in
                var completed = false
                let finish: (Bool) -> Void = { success in
                    DispatchQueue.main.async {
                        guard !completed else { return }
                        completed = true
                        task.setTaskCompleted(success: success)
                    }
                }
                task.expirationHandler = {
                    MetaIosRuntimeBridge.shared.cancelBackgroundCacheHygiene()
                    finish(false)
                }
                MetaIosRuntimeBridge.shared.startBackgroundCacheHygiene { success in
                    finish(success.boolValue)
                }
            }
            if ok { registeredBgTaskIds.insert(id) }
        }
    }

    private func registerLifecycleObservers() {
        let center = NotificationCenter.default
        center.addObserver(
            self,
            selector: #selector(handleMemoryWarning),
            name: UIApplication.didReceiveMemoryWarningNotification,
            object: nil
        )
        center.addObserver(
            self,
            selector: #selector(handleWillResignActive),
            name: UIApplication.willResignActiveNotification,
            object: nil
        )
        center.addObserver(
            self,
            selector: #selector(handleDidEnterBackground),
            name: UIApplication.didEnterBackgroundNotification,
            object: nil
        )
        center.addObserver(
            self,
            selector: #selector(handleDidBecomeActive),
            name: UIApplication.didBecomeActiveNotification,
            object: nil
        )
        center.addObserver(
            self,
            selector: #selector(handleProtectedDataWillBecomeUnavailable),
            name: UIApplication.protectedDataWillBecomeUnavailableNotification,
            object: nil
        )
    }

    @objc private func handleMemoryWarning() {
        MetaIosRuntimeBridge.shared.onMemoryWarning()
    }

    @objc private func handleProtectedDataWillBecomeUnavailable() {
        MetaIosRuntimeBridge.shared.onProtectedDataWillBecomeUnavailable()
    }

    @objc private func handleWillResignActive() {
        MetaIosRuntimeBridge.shared.onWillResignActive()
        if MetaIosRuntimeBridge.shared.shouldHideInMultitasking() &&
            !MetaIosRuntimeBridge.shared.isSystemModalOrAuthActive() {
            showPrivacyVeil()
        }
    }

    @objc private func handleDidEnterBackground() {
        MetaIosRuntimeBridge.shared.onEnterBackground()
        if MetaIosRuntimeBridge.shared.shouldHideInMultitasking() &&
            !MetaIosRuntimeBridge.shared.isSystemModalOrAuthActive() {
            showPrivacyVeil()
        }
        scheduleBackgroundTasksIfNeeded()
        let app = UIApplication.shared
        var bgTaskId: UIBackgroundTaskIdentifier = .invalid
        let endTask: () -> Void = {
            DispatchQueue.main.async {
                if bgTaskId != .invalid {
                    app.endBackgroundTask(bgTaskId)
                    bgTaskId = .invalid
                }
            }
        }
        bgTaskId = app.beginBackgroundTask(withName: "MetaResumeFlush") {
            MetaIosRuntimeBridge.shared.cancelBackgroundFlush()
            endTask()
        }
        MetaIosRuntimeBridge.shared.flushBackgroundState {
            endTask()
        }
    }

    private func scheduleBackgroundTasksIfNeeded() {
        if permitsBgProcessing, let id = downloadsBgTaskId, registeredBgTaskIds.contains(id),
           MetaIosRuntimeBridge.shared.hasPendingDownloads() {
            let req = BGProcessingTaskRequest(identifier: id)
            req.requiresNetworkConnectivity = true
            req.requiresExternalPower = false
            do {
                try BGTaskScheduler.shared.submit(req)
            } catch {
                NSLog("Meta BG downloads submit skipped: %@", error.localizedDescription)
            }
        }
        if permitsBgFetch, let id = tagSyncBgTaskId, registeredBgTaskIds.contains(id),
           MetaIosRuntimeBridge.shared.isTagSyncDue() {
            let req = BGAppRefreshTaskRequest(identifier: id)
            req.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
            do {
                try BGTaskScheduler.shared.submit(req)
            } catch {
                NSLog("Meta BG tagsync submit skipped: %@", error.localizedDescription)
            }
        }
        if permitsBgProcessing, let id = cacheHygieneBgTaskId, registeredBgTaskIds.contains(id),
           MetaIosRuntimeBridge.shared.isCacheHygieneDue() {
            let req = BGProcessingTaskRequest(identifier: id)
            req.requiresNetworkConnectivity = false
            req.requiresExternalPower = false
            req.earliestBeginDate = Date(timeIntervalSinceNow: 2 * 3600)
            do {
                try BGTaskScheduler.shared.submit(req)
            } catch {
                NSLog("Meta BG cachehygiene submit skipped: %@", error.localizedDescription)
            }
        }
    }

    @objc private func handleDidBecomeActive() {
        hidePrivacyVeil()
        MetaIosRuntimeBridge.shared.onBecomeActive()
        if !hasPresentedSystemModal() {
            MetaIosRuntimeBridge.shared.resetStaleSystemModalsIfIdle()
        }
    }

    private func hasPresentedSystemModal() -> Bool {
        for scene in UIApplication.shared.connectedScenes {
            guard let ws = scene as? UIWindowScene else { continue }
            for window in ws.windows where window !== privacyVeilWindow {
                if window.rootViewController?.presentedViewController != nil {
                    return true
                }
            }
        }
        return false
    }

    private func showPrivacyVeil() {
        DispatchQueue.main.async {
            if self.privacyVeilWindow != nil { return }
            guard let scene = UIApplication.shared.connectedScenes
                .compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive || $0.activationState == .foregroundInactive })
            else { return }
            let veilWindow = UIWindow(windowScene: scene)
            veilWindow.windowLevel = .normal + 1
            veilWindow.isUserInteractionEnabled = false
            let vc = UIViewController()
            let argb = MetaIosRuntimeBridge.shared.currentThemeBackgroundHex()
            let r = CGFloat((argb >> 16) & 0xFF) / 255.0
            let g = CGFloat((argb >> 8) & 0xFF) / 255.0
            let b = CGFloat(argb & 0xFF) / 255.0
            vc.view.backgroundColor = UIColor(red: r, green: g, blue: b, alpha: 1.0)
            let label = UILabel()
            label.text = MetaIosRuntimeBridge.shared.privacyVeilTitle()
            label.font = UIFont.systemFont(ofSize: 28, weight: .bold)
            label.textColor = (r + g + b) > 1.5 ? UIColor.black : UIColor.white
            label.translatesAutoresizingMaskIntoConstraints = false
            vc.view.addSubview(label)
            NSLayoutConstraint.activate([
                label.centerXAnchor.constraint(equalTo: vc.view.centerXAnchor),
                label.centerYAnchor.constraint(equalTo: vc.view.centerYAnchor)
            ])
            veilWindow.rootViewController = vc
            veilWindow.isHidden = false
            self.privacyVeilWindow = veilWindow
        }
    }

    private func hidePrivacyVeil() {
        DispatchQueue.main.async {
            self.privacyVeilWindow?.isHidden = true
            self.privacyVeilWindow = nil
        }
    }
}

@main
struct MetaApp: App {
    @UIApplicationDelegateAdaptor(MetaAppDelegate.self) var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea(.all)
                .onOpenURL { url in
                    MetaIosRuntimeBridge.shared.onDeepLink(url: url.absoluteString)
                }
        }
    }
}
