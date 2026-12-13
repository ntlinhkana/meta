import ComposeApp
import SwiftUI
import UIKit

final class MetaThemeObserver: ObservableObject {
    @Published var isDark: Bool
    @Published var statusBarHidden: Bool

    init() {
        self.isDark = MetaIosRuntimeBridge.shared.isDarkTheme()
        self.statusBarHidden = MetaIosRuntimeBridge.shared.isStatusBarHidden()
        MetaIosRuntimeBridge.shared.registerThemeObserver { [weak self] dark in
            let nextValue = dark.boolValue
            DispatchQueue.main.async {
                if self?.isDark != nextValue {
                    self?.isDark = nextValue
                }
            }
        }
        MetaIosRuntimeBridge.shared.registerStatusBarObserver { [weak self] hidden in
            let nextHidden = hidden.boolValue
            DispatchQueue.main.async {
                if self?.statusBarHidden != nextHidden {
                    self?.statusBarHidden = nextHidden
                }
            }
        }
    }
}

struct ComposeRootView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {
    }
}

struct ContentView: View {
    @StateObject private var themeObserver = MetaThemeObserver()

    var body: some View {
        ComposeRootView()
            .ignoresSafeArea(.all)
            .preferredColorScheme(themeObserver.isDark ? .dark : .light)
            .statusBarHidden(themeObserver.statusBarHidden)
    }
}
