import Foundation

enum KineticBridgeContract {
    static let allowedMethods: Set<String> = [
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

    static func validatedRequestId(_ value: Any?, version: Any?) -> String? {
        guard let version = version as? Int, version == 1,
              let requestId = value as? String,
              requestId.range(of: "^[A-Za-z0-9_-]{1,64}$", options: .regularExpression) != nil else {
            return nil
        }
        return requestId
    }
}
