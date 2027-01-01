# Kinetic Car — Proposed iOS Scope Matrix

**Status:** Proposed implementation baseline — not a final removal authorization  
**Reference:** Android V6.0.0, commit `4a7a1eeda2e9ba8809c2bb055e3bde1e647e6ac3`  
**Branch:** `feat/ios-foundation`

## Decision rules

- **Keep:** retain the user outcome and essential workflow, adapting the native implementation to iOS.
- **Simplify:** retain the core outcome but reduce navigation depth, secondary controls, or duplicated presentation.
- **Defer:** do not include in the first iOS implementation milestone; retain in the roadmap.
- **Remove:** excluded from the iOS product scope.
- A proposed classification is not permission to delete user data or remove an existing Android capability. Android remains unchanged.

## Screen and capability matrix

| Android area / observed entry point | Proposed iOS scope | iOS treatment and boundary |
|---|---|---|
| Account sign-in, registration, OTP, session | **Keep** | Preserve current Supabase authentication behavior and account recovery/change-phone flows. Use the existing backend contract; do not alter production backend configuration. |
| Home / dashboard | **Keep** | Preserve active-vehicle summary, key maintenance status, alerts and primary actions. Adapt safe-area, typography and navigation to iPhone. |
| My Vehicles / vehicle picker | **Keep** | Preserve add, edit, select and local vehicle records. Vehicle records remain in the encrypted local vault. |
| Vehicle dashboard | **Keep** | Preserve odometer, oil/service status, health summary and direct links to vehicle records. |
| Reports | **Simplify** | Keep the main expense, fuel, maintenance and vehicle-performance summaries. Make fleet-level/secondary breakdowns subordinate rather than adding another primary destination. |
| Services | **Simplify** | Keep maintenance tracking, parts/OEM records, documents/insurance and pre-trip checks. Present these as a compact service hub; do not silently drop a workflow. |
| Notifications centre | **Keep** | Preserve notification history, read state and user preferences. Reimplement delivery with UserNotifications and iOS lifecycle rules. |
| Local reminders | **Keep** | Preserve opaque reminder scheduling and supported delivery intent where iOS permits. Clearly explain that iOS notification presentation and sound are governed by user permissions and system settings. |
| Remote push notifications | **Keep — staged** | Add APNs registration and optional Firebase Messaging after local notification behavior is stable. Store iOS device registration separately from Android FCM registrations. |
| Settings — general, language, appearance | **Simplify** | Keep language/Arabic RTL and light/dark theme. Consolidate secondary app information and presentation options. |
| Settings — security and encrypted vault | **Keep** | Preserve vault password/recovery behavior and encrypted local storage. Re-enroll biometric unlock on iOS using LocalAuthentication and Keychain; do not port Android biometric ciphertext. |
| Backup and restore | **Keep** | Preserve encrypted export/import, validation and recovery. Use iOS document picker/file coordination. Require cross-platform test vectors before claiming Android↔iOS compatibility. |
| OBD2 diagnostics | **Defer from initial iOS release** | Revisit as a dedicated phase after confirming a specific BLE or MFi adapter and testing it on a physical iPhone. Android Bluetooth Classic SPP support is not portable to iOS. |
| Voice entry | **Defer** | Review native speech recognition/privacy/permission requirements separately; do not assume Android/browser speech behavior transfers to iOS. |
| Wallet | **Remove** | Already cancelled by product decision; no implementation. |
| Billing | **Remove** | Already cancelled by product decision; no implementation. |

## Proposed first-release navigation

1. Home
2. My Vehicles
3. Reports
4. Notifications
5. Services

Settings remains accessible from the app bar, matching the current product structure. Vault and backup remain accessible through the security/storage settings paths rather than becoming extra primary navigation tabs.

## Non-negotiable compatibility and security gates

- Do not modify the Android app or its approved `main` baseline as part of the iOS port.
- Do not move vehicle records or vault payloads into cloud storage.
- Do not change production Supabase schema, Edge Functions, authentication policy, or secrets as part of the iOS foundation.
- Keep the existing encrypted backup envelope compatible; validate both directions with deterministic test vectors and tamper/wrong-key tests.
- Restrict WKWebView navigation to the bundled trusted UI. Expose only explicit, typed, allowlisted native bridge messages.
- Never expose arbitrary native invocation, arbitrary URL loading, raw Bluetooth sockets, or caller-selected Bluetooth UUIDs to JavaScript.
- Do not advertise OBD2 adapter compatibility until tested on a physical iPhone.
- Keep wallet and billing out of all iOS screens, APIs and release planning.

## Approval boundary

This matrix is the working implementation proposal for the first iOS release. The two exclusions (wallet and billing) are already established. The **Simplify** and **Defer** classifications are conservative implementation defaults, not permanent product deletion. Any workflow proposed for permanent removal must be called out explicitly for user confirmation before it is removed.
