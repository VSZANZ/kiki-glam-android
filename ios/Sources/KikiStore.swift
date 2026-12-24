// KikiStore.swift: the one-time "Full game" purchase for Kiki's Glam Studio (StoreKit 2, iOS 15+).
// The game calls  window.webkit.messageHandlers.kikiStore.postMessage({cmd: "query" | "buy" | "restore"})
// and this file answers with  window.kikiStore({owned: true/false, price: "NZ$6.99", state: "ready"|"pending"|"cancelled"|"error"|"unavailable"}).
// Only whether the full game is owned, its price and a status word are passed to the game.
import StoreKit
import WebKit

@MainActor
final class KikiStore: NSObject, WKScriptMessageHandler {
    static let productID = "kiki_full_game"

    weak var webView: WKWebView?
    private var product: Product?
    private var updates: Task<Void, Never>?

    override init() {
        super.init()
        // Purchases approved later (Ask to Buy), on another device, or refunds.
        updates = Task { [weak self] in
            for await result in Transaction.updates {
                if case .verified(let t) = result { await t.finish() }
                await self?.refresh()
            }
        }
    }

    /// Call this on the WKWebViewConfiguration before creating the web view.
    func attach(to config: WKWebViewConfiguration) {
        config.userContentController.add(self, name: "kikiStore")
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any], let cmd = body["cmd"] as? String else { return }
        Task {
            switch cmd {
            case "buy": await buy()
            case "restore":
                try? await AppStore.sync()      // asks the App Store for this Apple ID's purchases
                await refresh()
            default: await refresh()
            }
        }
    }

    private func loadProduct() async {
        if product == nil { product = try? await Product.products(for: [Self.productID]).first }
    }

    func refresh() async {
        await loadProduct()
        var owned = false
        for await result in Transaction.currentEntitlements {
            if case .verified(let t) = result, t.productID == Self.productID, t.revocationDate == nil { owned = true }
        }
        send(owned: owned, state: product == nil ? "unavailable" : "ready")
    }

    private func buy() async {
        await loadProduct()
        guard let product else { send(owned: nil, state: "unavailable"); return }
        do {
            switch try await product.purchase() {
            case .success(let verification):
                if case .verified(let t) = verification {
                    await t.finish()
                    send(owned: true, state: "ready")
                } else {
                    send(owned: nil, state: "error")
                }
            case .pending: send(owned: nil, state: "pending")          // e.g. Ask to Buy is waiting for a parent
            case .userCancelled: send(owned: nil, state: "cancelled")
            @unknown default: send(owned: nil, state: "error")
            }
        } catch {
            send(owned: nil, state: "error")
        }
    }

    private func send(owned: Bool?, state: String) {
        var m: [String: Any] = ["state": state]
        if let owned { m["owned"] = owned }
        if let price = product?.displayPrice { m["price"] = price }
        guard let data = try? JSONSerialization.data(withJSONObject: m),
              let json = String(data: data, encoding: .utf8) else { return }
        webView?.evaluateJavaScript("window.kikiStore&&window.kikiStore(\(json))", completionHandler: nil)
    }
}
