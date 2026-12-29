import SwiftUI
import Riffle

// Bridges IosStatusBarBridge.Listener to SwiftUI's status-bar modifiers so the reader's immersive
// mode hides the system status bar and the resolved app-chrome theme drives its content colour.
// UIViewControllerBasedStatusBarAppearance=NO is set in Info.plist so this app-level override wins
// over Readium's child EPUBNavigatorViewController.
private class StatusBarState: NSObject, ObservableObject, IosStatusBarBridgeListener {
    @Published var isHidden = false
    @Published var lightContent = false

    func onHiddenChanged(hidden: Bool) {
        DispatchQueue.main.async {
            self.isHidden = hidden
        }
    }

    func onLightContentChanged(lightContent: Bool) {
        DispatchQueue.main.async {
            self.lightContent = lightContent
        }
    }
}

struct ContentView: View {
    @StateObject private var statusBarState = StatusBarState()

    var body: some View {
        ComposeView()
            .ignoresSafeArea(.all)
            .statusBarHidden(statusBarState.isHidden)
            // .dark scheme → white (light) status-bar content; .light → dark content.
            .preferredColorScheme(statusBarState.lightContent ? .dark : .light)
            .onAppear {
                IosStatusBarBridge.shared.setListener(listener: statusBarState)
            }
    }
}

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
