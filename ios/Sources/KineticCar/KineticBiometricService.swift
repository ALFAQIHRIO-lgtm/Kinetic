import Foundation
import LocalAuthentication
import Security

/// Device-local biometric shortcut for the encrypted vault credential.
/// The vault itself remains encrypted by the existing cross-platform web layer.
final class KineticBiometricService {
    private let service = "com.kineticcar.ios.vault-biometric"
    private let account = "vault-password-v1"
    private let enabledKey = "kinetic.biometric.enabled.v1"

    func status() -> [String: Any] {
        let context = LAContext()
        var error: NSError?
        let available = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error)
        let enabled = UserDefaults.standard.bool(forKey: enabledKey)
        return [
            "available": available,
            "enabled": enabled,
            "canAuthenticate": available ? 0 : -1,
            "keyAvailable": enabled,
            "credentialStored": enabled,
            "biometryType": biometryName(context.biometryType)
        ]
    }

    func perform(
        method: String,
        payload: [String: Any],
        completion: @escaping ([String: Any]) -> Void
    ) {
        switch method {
        case "biometric.enroll":
            guard let secret = payload["secret"] as? String,
                  !secret.isEmpty,
                  secret.utf8.count <= 256 else {
                completion(["ok": false, "error": "invalid-secret"])
                return
            }
            enroll(secret: secret, completion: completion)

        case "biometric.authenticate":
            authenticate(completion: completion)

        case "biometric.disable":
            disable(completion: completion)

        default:
            completion(["ok": false, "error": "capability-not-implemented"])
        }
    }

    private func enroll(secret: String, completion: @escaping ([String: Any]) -> Void) {
        let context = LAContext()
        context.evaluatePolicy(
            .deviceOwnerAuthenticationWithBiometrics,
            localizedReason: "تفعيل الدخول بالبصمة إلى خزنة Kinetic Car"
        ) { [weak self] success, error in
            guard let self else { return }
            guard success else {
                completion(["ok": false, "error": self.authenticationErrorCode(error)])
                return
            }

            let data = Data(secret.utf8)
            let accessError = UnsafeMutablePointer<Unmanaged<CFError>?>.allocate(capacity: 1)
            accessError.initialize(to: nil)
            defer {
                accessError.pointee?.release()
                accessError.deinitialize(count: 1)
                accessError.deallocate()
            }

            guard let access = SecAccessControlCreateWithFlags(
                kCFAllocatorDefault,
                kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
                .biometryCurrentSet,
                accessError
            ) else {
                completion(["ok": false, "error": "secure-storage-unavailable"])
                return
            }

            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: self.service,
                kSecAttrAccount as String: self.account
            ]
            let update: [String: Any] = [kSecValueData as String: data]
            let updateStatus = SecItemUpdate(query as CFDictionary, update as CFDictionary)

            let saveStatus: OSStatus
            if updateStatus == errSecItemNotFound {
                var add = query
                add[kSecAttrAccessControl as String] = access
                add[kSecValueData as String] = data
                saveStatus = SecItemAdd(add as CFDictionary, nil)
            } else {
                saveStatus = updateStatus
            }

            guard saveStatus == errSecSuccess else {
                completion(["ok": false, "error": "secure-storage-write-failed"])
                return
            }
            UserDefaults.standard.set(true, forKey: self.enabledKey)
            completion(["ok": true, "value": "enabled"])
        }
    }

    private func authenticate(completion: @escaping ([String: Any]) -> Void) {
        guard UserDefaults.standard.bool(forKey: enabledKey) else {
            completion(["ok": false, "error": "not-enrolled"])
            return
        }

        let context = LAContext()
        context.localizedFallbackTitle = "استخدام كلمة المرور"
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
            kSecUseAuthenticationContext as String: context,
            kSecUseOperationPrompt as String: "فتح خزنة Kinetic Car"
        ]

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            var item: CFTypeRef?
            let result = SecItemCopyMatching(query as CFDictionary, &item)
            guard result == errSecSuccess, let secretData = item as? Data,
                  let secret = String(data: secretData, encoding: .utf8),
                  !secret.isEmpty else {
                let error = self?.keychainAuthenticationError(result) ?? "authentication-failed"
                DispatchQueue.main.async {
                    completion(["ok": false, "error": error])
                }
                return
            }
            DispatchQueue.main.async {
                completion(["ok": true, "value": secret])
            }
        }
    }

    private func disable(completion: @escaping ([String: Any]) -> Void) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        let result = SecItemDelete(query as CFDictionary)
        guard result == errSecSuccess || result == errSecItemNotFound else {
            completion(["ok": false, "error": "secure-storage-delete-failed"])
            return
        }
        UserDefaults.standard.set(false, forKey: enabledKey)
        completion(["ok": true, "value": "disabled"])
    }

    private func authenticationErrorCode(_ error: Error?) -> String {
        guard let error = error as? LAError else { return "authentication-failed" }
        switch error.code {
        case .userCancel, .appCancel, .systemCancel: return "cancelled"
        case .biometryNotAvailable, .biometryNotEnrolled, .biometryLockout: return "biometric-unavailable"
        default: return "authentication-failed"
        }
    }

    private func keychainAuthenticationError(_ status: OSStatus) -> String {
        switch status {
        case errSecUserCanceled: return "cancelled"
        case errSecAuthFailed, errSecItemNotFound:
            UserDefaults.standard.set(false, forKey: enabledKey)
            return "credential-invalidated"
        default: return "authentication-failed"
        }
    }

    private func biometryName(_ type: LABiometryType) -> String {
        switch type {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        case .opticID: return "Optic ID"
        case .none: return "none"
        @unknown default: return "unknown"
        }
    }
}
