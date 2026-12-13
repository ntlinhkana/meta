import BackgroundTasks
import ComposeApp
import Darwin
import SwiftUI
import UIKit

final class MetaAppDelegate: NSObject, UIApplicationDelegate {
    private var privacyVeilWindow: UIWindow?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        bumpFileDescriptorLimit()
        registerBackgroundTasks()
        registerLifecycleObservers()
        return true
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
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: "com.kana.meta.downloads",
            using: nil
        ) { task in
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
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: "com.kana.meta.tagsync",
            using: nil
        ) { task in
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
    }

    @objc private func handleMemoryWarning() {
        MetaIosRuntimeBridge.shared.onMemoryWarning()
    }

    @objc private func handleWillResignActive() {
        if MetaIosRuntimeBridge.shared.shouldHideInMultitasking() &&
            !MetaIosRuntimeBridge.shared.isSystemModalOrAuthActive() {
            showPrivacyVeil()
        }
    }

    @objc private func handleDidEnterBackground() {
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
            endTask()
        }
        MetaIosRuntimeBridge.shared.flushBackgroundState {
            endTask()
        }
    }

    private func scheduleBackgroundTasksIfNeeded() {
        if MetaIosRuntimeBridge.shared.hasPendingDownloads() {
            let req = BGProcessingTaskRequest(identifier: "com.kana.meta.downloads")
            req.requiresNetworkConnectivity = true
            req.requiresExternalPower = false
            do {
                try BGTaskScheduler.shared.submit(req)
            } catch {
                NSLog("Meta BG downloads submit skipped: %@", error.localizedDescription)
            }
        }
        if MetaIosRuntimeBridge.shared.isTagSyncDue() {
            let req = BGAppRefreshTaskRequest(identifier: "com.kana.meta.tagsync")
            req.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
            do {
                try BGTaskScheduler.shared.submit(req)
            } catch {
                NSLog("Meta BG tagsync submit skipped: %@", error.localizedDescription)
            }
        }
    }

    @objc private func handleDidBecomeActive() {
        hidePrivacyVeil()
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
            label.text = "Meta"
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
