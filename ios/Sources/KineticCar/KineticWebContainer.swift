import SwiftUI
import WebKit

struct KineticWebContainer: UIViewRepresentable {
    func makeUIView(context: Context) -> WKWebView {
        let controller = WKUserContentController()
        controller.addScriptMessageHandler(context.coordinator, contentWorld: .page, name: "kinetic")

        let configuration = WKWebViewConfiguration()
        configuration.userContentController = controller
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.navigationDelegate = context.coordinator
        webView.isOpaque = false
        webView.backgroundColor = UIColor(red: 0.02, green: 0.08, blue: 0.10, alpha: 1)
        webView.scrollView.backgroundColor = webView.backgroundColor
        webView.scrollView.contentInsetAdjustmentBehavior = .never

        if let page = Bundle.main.url(forResource: "Bootstrap", withExtension: "html", subdirectory: "Web") {
            webView.loadFileURL(page, allowingReadAccessTo: page.deletingLastPathComponent())
        }
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandlerWithReply {
        private let allowedMethods: Set<String> = [
            "notification.permission.status",
            "notification.permission.request",
            "notification.reminders.sync",
            "backup.export",
            "backup.import",
            "biometric.status",
            "biometric.enroll",
            "biometric.authenticate",
            "biometric.disable"
        ]

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url,
                  url.isFileURL,
                  isInsideBundledWebResources(url) else {
                decisionHandler(.cancel)
                return
            }
            decisionHandler(.allow)
        }

        func userContentController(
            _ userContentController: WKUserContentController,
            didReceive message: WKScriptMessage,
            replyHandler: @escaping (Any?, String?) -> Void
        ) {
            guard message.name == "kinetic",
                  message.frameInfo.isMainFrame,
                  let sourceURL = message.frameInfo.request.url,
                  sourceURL.isFileURL,
                  isInsideBundledWebResources(sourceURL),
                  let body = message.body as? [String: Any],
                  let method = body["method"] as? String,
                  allowedMethods.contains(method) else {
                replyHandler(["ok": false, "error": "request-not-allowed"], nil)
                return
            }

            // The message boundary is established, but platform services are
            // intentionally not wired until each capability has an implementation
            // and focused tests. Never dispatch arbitrary method names.
            replyHandler([
                "ok": false,
                "method": method,
                "error": "capability-not-implemented"
            ], nil)
        }

        private func isInsideBundledWebResources(_ url: URL) -> Bool {
            guard let root = Bundle.main.resourceURL?.appendingPathComponent("Web", isDirectory: true)
                .standardizedFileURL.path else {
                return false
            }
            let candidate = url.standardizedFileURL.path
            return candidate.hasPrefix(root + "/")
        }
    }
}
