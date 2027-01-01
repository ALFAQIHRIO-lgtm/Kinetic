# Kinetic Car — iOS Port Plan

**Status:** Initial platform-port foundation and inventory  
**Reference baseline:** Android V6.0.0, commit `4a7a1eeda2e9ba8809c2bb055e3bde1e647e6ac3`  
**Development branch:** `feat/ios-foundation`  
**Android source of truth:** `main` remains unchanged by this work.

## 1. Objective

Build a native iOS application for iPhone that preserves the established Kinetic Car product behavior, visual language, data model, security model, and delivery discipline of Android V6.0.0. This is a platform port, not a redesign or a replacement of the Android application.

The iOS scope will be intentionally leaner where platform differences or product priorities justify removing secondary sections. No section is removed until it is recorded in the scope matrix and approved.

## 2. Repository findings

The current Android application is a hybrid architecture:

- The Kinetic user interface is a packaged HTML/CSS/JavaScript application at `app/src/main/assets/kinetic/index.html`.
- Android hosts the packaged UI in a restricted WebView.
- Android-specific behavior is exposed through a narrowly scoped JavaScript bridge (`KineticNative`) implemented in Kotlin.
- A separate Android bridge handles biometric enrollment/authentication.
- Android-native modules provide notifications/reminders, backup file handoff, Bluetooth Classic SPP, and ELM327 diagnostic session gating.
- The root `index.html` and packaged Android UI are intentionally platform-specific copies. They must not be overwritten or assumed byte-identical.

This means the existing UI and suitable platform-neutral JavaScript logic may be reused, but Android Kotlin bridge code cannot be reused as iOS implementation.

## 3. Initial feature inventory

### Core product areas to preserve for the iOS scope review

- Account registration, sign-in, session handling, and account settings.
- Home/dashboard and primary navigation.
- My Vehicles: vehicle records and associated data.
- Reports and vehicle-related records.
- Settings, language/RTL behavior, and light/dark theme.
- Encrypted local vault and recovery flow.
- Encrypted backup export/import and restore validation.
- Notifications and local reminders, adapted to iOS notification rules.
- OBD2 diagnostics, subject to a separate iOS-compatible adapter/transport decision.

### Explicit exclusions

- Wallet and billing remain cancelled and are not part of this port.
- Android-only UI/permission flows are not copied as-is.
- Vendor-specific OBD adapter integrations are not added without a separate request and hardware evidence.
- No production Supabase migration or Edge Function deployment is part of the iOS foundation work.

## 4. Proposed iOS architecture

Use a native iOS application shell with a reviewed WebKit integration for the shared Kinetic web UI, plus a narrowly scoped Swift bridge for capabilities that require iOS APIs. Keep platform-neutral business logic in the shared web layer where this can be done without weakening security.

| Concern | iOS implementation direction |
|---|---|
| App shell and lifecycle | Swift + SwiftUI |
| Existing web UI | WKWebView with strict navigation and origin policy |
| Web/native bridge | WKScriptMessageHandler with an explicit allowlisted message contract |
| Biometric unlock | LocalAuthentication; secrets protected using Keychain and suitable Secure Enclave-backed key design |
| Encrypted vault | Preserve the existing cryptographic format only after reviewing its implementation and compatibility; use CryptoKit / Keychain for iOS key handling |
| Backup files | UIDocumentPicker / Files integration; retain encrypted backup validation in the application layer |
| Local notifications/reminders | UserNotifications; request permission transparently and respect Focus/notification settings |
| Push notifications | APNs, optionally delivered through Firebase Messaging; iOS token registration must be separate from Android FCM token records |
| OBD2 | CoreBluetooth for supported BLE adapters; Bluetooth Classic SPP is not a drop-in iOS capability and must not be promised without supported hardware/MFi evidence |
| Backend | Reuse existing Supabase services where contracts and authorization are platform-neutral |

## 5. Existing vault format findings

The packaged Android web UI contains a Web Crypto vault implementation. The source review confirms these format characteristics:

- Envelope format identifier: `kinetic-car-encrypted`, version `1`.
- Payload cipher: AES-256-GCM.
- Key derivation for password/recovery wraps: PBKDF2-SHA-256 with 600,000 iterations.
- Vault password policy in the current UI: six digits.
- A random 32-byte recovery key is generated for the recovery wrap.
- A random data-encryption key encrypts the serialized garage payload; password and recovery envelopes wrap that key separately.
- AES-GCM uses 12-byte IVs and 128-bit authentication tags, with purpose/version-specific additional authenticated data.

**Porting rule:** do not redesign or silently migrate this format. First extract the complete format contract and build cross-platform test vectors. The iOS implementation must open Android-generated backups and Android must be able to restore iOS-generated backups. Native biometric convenience credentials are platform-specific and must be re-enrolled on each platform; they must never replace the vault password or recovery key.

## 6. Security and compatibility requirements

- Keep the WebView restricted to the app-owned bundled UI and explicitly approved remote API origins.
- Never expose arbitrary URL loading, raw sockets, arbitrary Bluetooth UUIDs, or unrestricted native method invocation to JavaScript.
- Keep vehicle data and vault payloads local and encrypted according to the existing product security model; do not introduce cloud vehicle-data storage.
- Keep secrets out of source control and use separate iOS signing credentials in protected CI secrets.
- Do not reuse Android Keystore keys or Android biometric ciphertext as if they were portable to iOS.
- Treat APNs device tokens and Android FCM tokens as separate platform registrations.
- Preserve Arabic RTL, typography, theme consistency, accessibility, and responsive behavior.
- Do not claim OBD2 adapter compatibility until the exact adapter transport is verified on a physical iPhone.

## 7. Delivery stages

1. **Inventory and scope freeze:** map screens, navigation, web/native calls, data storage, encryption, backup format, and backend contracts; record sections to retain, simplify, or omit.
2. **iOS shell:** create the iOS project, app identity, lifecycle, WKWebView container, strict content policy, and build/test workflow.
3. **Account and shared UI:** connect the reviewed shared UI to the iOS shell and validate sign-in, navigation, RTL, themes, and session behavior.
4. **Secure local data:** implement Keychain/LocalAuthentication integration and prove encrypted vault and recovery behavior.
5. **Backup and restore:** implement iOS file handoff and cross-platform encrypted backup compatibility tests.
6. **Notifications:** implement local reminders and APNs/FCM integration with iOS-specific permission and delivery tests.
7. **OBD2 decision and implementation:** choose supported BLE/MFi adapter scope based on hardware evidence, then implement and test the iOS transport separately.
8. **Release verification:** automated CI, TestFlight candidate, physical iPhone regression, issue remediation, and release approval.

## 8. Acceptance gates

- Android V6.0.0 source and release identity remain untouched.
- iOS source is developed only on the dedicated branch until reviewed.
- Each stage has automated tests and a reviewable change set.
- Vault and backup tests include tamper detection, wrong-key behavior, recovery, and cross-platform format compatibility.
- Notification tests cover permission granted/denied and foreground/background delivery within iOS policy.
- OBD2 support is stated only for tested adapter models and protocols.
- No production backend changes are made without a separately approved and isolated verification plan.

## 8.5 Current iOS foundation implementation status

The initial iOS target now packages the current Android web UI source as `ios/Resources/Web/index.html` and loads that local copy from the SwiftUI-hosted WKWebView. The packaged iOS copy only changes the user-facing biometric-unavailable wording; the Android source remains untouched.

The iOS target currently provides a fail-closed, origin-restricted WebKit message boundary and a typed method allowlist. The allowlisted backup, biometric and notification methods still return `capability-not-implemented`; no native iOS backup, biometric, notification scheduler, or OBD2 transport should be considered implemented yet. The full Android `KineticNative` synchronous interface is not source-compatible with WebKit's asynchronous reply model and requires an explicit Promise-based adapter plus audited call-site changes.

## 9. Scope matrix and implementation defaults

The observed Android navigation and feature inventory have now been mapped in [IOS-SCOPE-MATRIX.md](./IOS-SCOPE-MATRIX.md). It proposes the first-release navigation and classifies each area as Keep, Simplify, Defer, or Remove. Wallet and billing are excluded as already cancelled. Other Simplify/Defer classifications are conservative implementation defaults, not permanent removal authorization.

The working classifications are:

- **Keep:** preserve the Android capability.
- **Simplify:** retain the primary user outcome with a smaller workflow.
- **Defer:** leave out of the first iOS release but keep documented.
- **Remove:** wallet and billing only, based on the existing product decision.

Before a workflow is permanently removed, identify it explicitly and obtain confirmation. The next engineering stage is the iOS shell and bridge contract, with OBD2 kept out of the initial iOS release until a BLE/MFi adapter is selected and physically verified.
