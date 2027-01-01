import Foundation
import UniformTypeIdentifiers
import UIKit
import WebKit

/// Presents the system document picker for already-encrypted Kinetic backups.
final class KineticBackupDocumentService: NSObject, UIDocumentPickerDelegate {
    private weak var webView: WKWebView?
    private var pendingExportURL: URL?
    private var operationInProgress = false
    private let maximumBackupBytes = 10 * 1024 * 1024

    init(webView: WKWebView) {
        self.webView = webView
    }

    func exportBackup(filename: String, content: String) -> Bool {
        guard !operationInProgress,
              filename.range(of: "^[A-Za-z0-9][A-Za-z0-9._-]{0,119}\\.json$", options: .regularExpression) != nil else {
            return false
        }
        let data = Data(content.utf8)
        guard !data.isEmpty, data.count <= maximumBackupBytes else { return false }
        guard let presenter = presenterViewController() else { return false }

        let temporaryURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("kinetic-export-" + UUID().uuidString, isDirectory: true)
            .appendingPathComponent(filename)
        do {
            try FileManager.default.createDirectory(
                at: temporaryURL.deletingLastPathComponent(),
                withIntermediateDirectories: true
            )
            try data.write(to: temporaryURL, options: .atomic)
        } catch {
            return false
        }

        let picker = UIDocumentPickerViewController(forExporting: [temporaryURL], asCopy: true)
        picker.delegate = self
        picker.shouldShowFileExtensions = true
        pendingExportURL = temporaryURL
        operationInProgress = true
        presenter.present(picker, animated: true)
        return true
    }

    func importBackup() -> Bool {
        guard !operationInProgress, let presenter = presenterViewController() else { return false }
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: [.json],
            asCopy: true
        )
        picker.delegate = self
        picker.allowsMultipleSelection = false
        operationInProgress = true
        presenter.present(picker, animated: true)
        return true
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        defer { finishOperation() }
        guard let url = urls.first else {
            notifyBackupOpened("")
            return
        }

        if pendingExportURL != nil {
            notifyBackupSaved(true)
            return
        }

        let didAccess = url.startAccessingSecurityScopedResource()
        defer {
            if didAccess { url.stopAccessingSecurityScopedResource() }
        }

        do {
            let values = try url.resourceValues(forKeys: [.fileSizeKey])
            guard let size = values.fileSize, size >= 0, size <= maximumBackupBytes else {
                notifyBackupOpened("")
                return
            }
            let data = try Data(contentsOf: url, options: [.mappedIfSafe])
            guard data.count <= maximumBackupBytes,
                  let content = String(data: data, encoding: .utf8) else {
                notifyBackupOpened("")
                return
            }
            notifyBackupOpened(content)
        } catch {
            notifyBackupOpened("")
        }
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        if pendingExportURL != nil {
            notifyBackupSaved(false)
        } else {
            notifyBackupOpened("")
        }
        finishOperation()
    }

    private func presenterViewController() -> UIViewController? {
        guard var presenter = webView?.window?.rootViewController else { return nil }
        while let presented = presenter.presentedViewController {
            presenter = presented
        }
        return presenter
    }

    private func finishOperation() {
        if let url = pendingExportURL {
            try? FileManager.default.removeItem(at: url.deletingLastPathComponent())
        }
        pendingExportURL = nil
        operationInProgress = false
    }

    private func notifyBackupSaved(_ success: Bool) {
        let value = success ? "true" : "false"
        DispatchQueue.main.async { [weak self] in
            self?.webView?.evaluateJavaScript(
                "window.onNativeBackupSaved && window.onNativeBackupSaved(\\(value));",
                completionHandler: nil
            )
        }
    }

    private func notifyBackupOpened(_ content: String) {
        guard let data = try? JSONSerialization.data(withJSONObject: content, options: [.fragmentsAllowed]),
              let literal = String(data: data, encoding: .utf8) else { return }
        DispatchQueue.main.async { [weak self] in
            self?.webView?.evaluateJavaScript(
                "window.onNativeBackupOpened && window.onNativeBackupOpened(\\(literal));",
                completionHandler: nil
            )
        }
    }
}
