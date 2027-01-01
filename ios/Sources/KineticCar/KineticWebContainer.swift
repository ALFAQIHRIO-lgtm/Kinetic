import SwiftUI
import WebKit

struct KineticWebContainer: UIViewRepresentable {
    func makeUIView(context: Context) -> WKWebView {
        let controller = WKUserContentController()
        controller.addScriptMessageHandler(context.coordinator, contentWorld: .page, name: "kinetic")
        controller.addUserScript(WKUserScript(
            source: context.coordinator.biometricBootstrapScript(),
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        ))

        let configuration = WKWebViewConfiguration()
        configuration.userContentController = controller
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: configuration)
        webView.navigationDelegate = context.coordinator
        webView.isOpaque = false
        webView.backgroundColor = UIColor(red: 0.02, green: 0.08, blue: 0.10, alpha: 1)
        webView.scrollView.backgroundColor = webView.backgroundColor
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        context.coordinator.attach(webView: webView)

        if let page = Bundle.main.url(forResource: "index", withExtension: "html", subdirectory: "Web") {
            webView.loadFileURL(page, allowingReadAccessTo: page.deletingLastPathComponent())
        }
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {}

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandlerWithReply {
        private let allowedMethods = KineticBridgeContract.allowedMethods
        private let biometricService = KineticBiometricService()
        private var backupService: KineticBackupDocumentService?

        func attach(webView: WKWebView) {
            backupService = KineticBackupDocumentService(webView: webView)
        }

        func biometricBootstrapScript() -> String {
            let status = biometricService.status()
            let data = (try? JSONSerialization.data(withJSONObject: status, options: [.fragmentsAllowed])) ?? Data("{}".utf8)
            let statusJSON = String(data: data, encoding: .utf8) ?? "{}"
            return """
            (() => {
              const status = \(statusJSON);
              let sequence = 0;
              const invoke = (method, payload = {}) => {
                const requestId = 'ios_' + Date.now().toString(36) + '_' + (++sequence).toString(36);
                return window.webkit.messageHandlers.kinetic.postMessage({
                  version: 1, requestId, method, payload
                });
              };
              window.KineticBackup = {
                exportFile: (filename, content) => invoke('backup.export', { filename, content }).then(result => {
                  if (!result || !result.ok) window.onNativeBackupSaved?.(false);
                  return result || { ok: false, error: 'bridge-error' };
                }).catch(() => {
                  window.onNativeBackupSaved?.(false);
                  return { ok: false, error: 'bridge-error' };
                }),
                importFile: () => invoke('backup.import').then(result => {
                  if (!result || !result.ok) window.onNativeBackupOpened?.('');
                  return result || { ok: false, error: 'bridge-error' };
                }).catch(() => {
                  window.onNativeBackupOpened?.('');
                  return { ok: false, error: 'bridge-error' };
                })
              };
              window.KineticBiometric = {
                getStatus: () => JSON.stringify(status),
                enroll: (secret) => {
                  invoke('biometric.enroll', { secret }).then(result => {
                    if (result && result.ok) {
                      status.enabled = true;
                      status.keyAvailable = true;
                      status.credentialStored = true;
                    }
                    window.onNativeBiometricEnrolled?.(
                      !!(result && result.ok),
                      (result && (result.value || result.error)) || 'bridge-error'
                    );
                  }).catch(() => window.onNativeBiometricEnrolled?.(false, 'bridge-error'));
                },
                authenticate: () => {
                  invoke('biometric.authenticate').then(result => {
                    if (result && result.error === 'credential-invalidated') {
                      status.enabled = false;
                      status.keyAvailable = false;
                      status.credentialStored = false;
                    }
                    window.onNativeBiometricUnlocked?.(
                      !!(result && result.ok),
                      (result && (result.value || result.error)) || 'bridge-error'
                    );
                  }).catch(() => window.onNativeBiometricUnlocked?.(false, 'bridge-error'));
                },
                disable: () => {
                  invoke('biometric.disable').then(result => {
                    if (result && result.ok) {
                      status.enabled = false;
                      status.keyAvailable = false;
                      status.credentialStored = false;
                    }
                    window.onNativeBiometricDisabled?.(!!(result && result.ok));
                  }).catch(() => window.onNativeBiometricDisabled?.(false));
                }
              };
            })();
            """
        }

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
                  let requestId = KineticBridgeContract.validatedRequestId(
                    body["requestId"],
                    version: body["version"]
                  ),
                  let method = body["method"] as? String,
                  allowedMethods.contains(method),
                  body["payload"] == nil || body["payload"] is [String: Any] else {
                replyHandler(["ok": false, "error": "request-not-allowed"], nil)
                return
            }

            let payload = body["payload"] as? [String: Any] ?? [:]
            if method == "backup.export" {
                guard let filename = payload["filename"] as? String,
                      let content = payload["content"] as? String,
                      content.utf8.count <= 10 * 1024 * 1024,
                      let backupService,
                      backupService.exportBackup(filename: filename, content: content) else {
                    replyHandler([
                        "ok": false,
                        "requestId": requestId,
                        "method": method,
                        "error": "backup-export-rejected"
                    ], nil)
                    return
                }
                replyHandler(["ok": true, "requestId": requestId, "method": method, "value": "accepted"], nil)
                return
            }
            if method == "backup.import" {
                guard let backupService, backupService.importBackup() else {
                    replyHandler([
                        "ok": false,
                        "requestId": requestId,
                        "method": method,
                        "error": "backup-import-rejected"
                    ], nil)
                    return
                }
                replyHandler(["ok": true, "requestId": requestId, "method": method, "value": "accepted"], nil)
                return
            }
            guard method.hasPrefix("biometric.") else {
                replyHandler([
                    "ok": false,
                    "requestId": requestId,
                    "method": method,
                    "error": "capability-not-implemented"
                ], nil)
                return
            }

            biometricService.perform(method: method, payload: payload) { result in
                var response = result
                response["requestId"] = requestId
                response["method"] = method
                DispatchQueue.main.async {
                    replyHandler(response, nil)
                }
            }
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
