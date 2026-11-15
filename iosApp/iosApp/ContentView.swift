import SwiftUI
import UIKit
import ComposeApp

struct ComposeView: UIViewControllerRepresentable {
    let container: IOSAppContainer

    func makeUIViewController(context: Context) -> UIViewController {
        let controller = container.host.makeViewController()
        container.native.presenter = controller
        return controller
    }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

final class IOSAppContainer: ObservableObject {
    let native: IOSNativeServices
    let host: IOSAppHost

    init() {
        let native = IOSNativeServices()
        self.native = native
        self.host = IOSAppHost(bridge: native)
    }

    deinit { native.cancelImagePick(); host.close() }
}

struct ContentView: View {
    @StateObject private var container = IOSAppContainer()

    var body: some View {
        ComposeView(container: container)
            .ignoresSafeArea()
            .onOpenURL { url in
                guard url.scheme == "com.wcwdfu.cannect", url.host == "auth", url.path == "/callback" else { return }
                container.host.handleAuthCallback(url: url.absoluteString)
            }
    }
}
