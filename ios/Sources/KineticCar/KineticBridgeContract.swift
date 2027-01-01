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
}
