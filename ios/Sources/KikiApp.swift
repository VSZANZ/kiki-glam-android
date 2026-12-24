// KikiApp.swift: the iPhone/iPad app that shows Kiki's Glam Studio.
// The game's files are copied into the "www" folder by the GitHub build (from VSZANZ.github.io).
import SwiftUI
import WebKit

@main
struct KikiApp: App {
    var body: some Scene {
        WindowGroup {
            KikiWebView()
                .ignoresSafeArea(.container, edges: .bottom)
                .background(Color(red: 1.0, green: 0.94, blue: 0.965).ignoresSafeArea())
        }
    }
}

struct KikiWebView: UIViewRepresentable {
    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        context.coordinator.store.attach(to: config)

        let web = WKWebView(frame: .zero, configuration: config)
        web.isOpaque = false
        web.backgroundColor = UIColor(red: 1.0, green: 0.94, blue: 0.965, alpha: 1)
        web.scrollView.bounces = false
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.navigationDelegate = context.coordinator
        context.coordinator.store.webView = web

        if let index = Bundle.main.url(forResource: "index", withExtension: "html", subdirectory: "www") {
            web.loadFileURL(index, allowingReadAccessTo: index.deletingLastPathComponent())
        }
        return web
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        let store = KikiStore()

        // Pages inside the game stay in the app; anything else (e.g. "Open email app") opens outside it.
        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard let url = navigationAction.request.url else { return .cancel }
            if url.isFileURL || url.scheme == "about" { return .allow }
            await UIApplication.shared.open(url)
            return .cancel
        }
    }
}
