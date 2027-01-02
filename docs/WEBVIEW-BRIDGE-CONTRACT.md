# Kinetic Car — WebView Bridge Contract

**Status:** Implemented Android bridge, version 3. The current stable application release is V6.0.1 (`versionCode` 17); latest Android CI Run #437 passed. Historical physical-device acceptance evidence for Build #377 is retained in section 7. OBD2 adapter interoperability remains a separate hardware gate.  
**Platform:** Android Native / Kotlin  
**Current stable release:** `V6.0.1`, versionCode `17`, application ID `com.kineticcar.app`  
**Latest Android CI:** [Run #437](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53220241080)

## 1. Purpose and trust boundary

The Android app loads its packaged, app-owned Kinetic UI through AndroidX `WebViewAssetLoader`. The JavaScript bridge is named `KineticNative` and is installed only in that trusted local WebView.

**Important:** Bridge version 3 is not read-only. It exposes narrowly scoped native operations for notifications, backup file handoff, local reminders, Bluetooth Classic and protocol-gated diagnostic commands. It does not expose arbitrary sockets, arbitrary UUID selection, raw byte streams, or arbitrary top-level navigation.

## 2. Version and capability surface

- Bridge name: `KineticNative`
- Bridge version: `3`
- Native status: `getDiagnosticStatus()`
- Capability metadata: `getCapabilities()`
- Bluetooth Classic SPP: supported for already-paired devices, subject to Android permissions and protocol verification.
- BLE scan/connect through this bridge: unavailable.
- Diagnostic command API: available only after the native session reaches `SESSION_READY`.
- Vendor-specific adapter integrations: outside the active project scope.

The capability response must be treated as a declaration of implemented code paths, not proof that a particular physical adapter or vehicle is compatible.

## 3. Native method groups

### Notifications and local reminders

- `getNotificationPermissionStatus()` / `requestNotificationPermission()`
- `showNotification(title, body, notificationId)`
- `getRemoteNotifications()`
- `markRemoteNotificationRead(notificationId)`
- `markAllRemoteNotificationsRead()`
- `syncLocalReminders(payload)`
- `getLocalReminderDiagnostics()`
- `scheduleLocalReminderDiagnosticTest()`
- `getFcmTokenStatus()` / `refreshFcmToken()`

Local reminder payloads accept only opaque reminder IDs, one-way fingerprints, supported categories, trigger times, language and one of the supported delivery modes. Vehicle names, odometer values, document numbers and vault payloads must not cross this bridge. Supported local delivery modes are `visual_sound`, `visual_silent`, and `sound_only`.

### Backup file handoff

- `saveBackupFile(filename, content)`
- `openBackupFile()`

The bridge hands file selection and content transfer to native Android activity handlers. It enforces filename/content bounds; the encrypted backup format and vault validation remain responsibilities of the web application.

### Bluetooth Classic and diagnostics

- `getBluetoothPermissionStatus()`
- `requestBluetoothPermissions()`
- `getPairedDevices()`
- `connectClassic(deviceAddress)`
- `disconnect()`
- `executeDiagnosticCommand(command)`
- `requestClearCodesConfirmation()`
- `consumeClearCodesApproval()`

Connection requests accept only a syntactically valid address belonging to an already-bonded device. The native implementation uses the standard Bluetooth Classic SPP UUID and an ELM327 protocol engine. It does not allow JavaScript to provide an arbitrary UUID or access the raw socket.

Diagnostic commands are gated by `DiagnosticSessionController`; the bridge rejects them unless the session is `SESSION_READY`. The Mode 04 clear-codes operation additionally requires an explicit native confirmation and a short-lived, one-use approval.

A successful generic ELM327 handshake does not prove compatibility with every adapter or vehicle ECU. Validate each supported adapter/ECU combination on physical hardware.

## 4. WebView security controls

- The packaged UI is loaded from the exact HTTPS app-assets origin through `WebViewAssetLoader`.
- Top-level navigation is restricted to the trusted local app-assets origin/path.
- Remote resource access is restricted to the configured Supabase HTTPS host.
- File URL cross-origin access, mixed content, pop-up windows and arbitrary external navigation are disabled.
- The bridge is attached before the trusted local document loads and is not intentionally exposed to external pages.
- Main-frame load failure and renderer termination trigger a native fallback and WebView cleanup.

The root web `index.html` and packaged Android `app/src/main/assets/kinetic/index.html` are platform-specific copies; do not overwrite one with the other without reviewing intentional Android differences.

## 5. Automated test coverage

The repository includes JVM tests for:
- URL allow/deny policy and malformed origins;
- bridge version/capability declarations;
- diagnostic session command gating;
- Bluetooth connection lifecycle and stale callback suppression;
- ELM327 protocol parsing/command behavior using test transports;
- local reminder parsing, delivery-mode handling and scheduling decisions.

Automated tests do not prove physical adapter interoperability, all Android background execution behavior, real FCM delivery, live Supabase/OTP delivery, or complete vault/backup lifecycle behavior. Those require separate integration and physical-device checks.

## 6. Regression gates

Before release, validate on a physical Android device:
1. notification permission granted/denied and each of the three local delivery modes;
2. app foreground, secondary page, background, process termination and reboot behavior;
3. local notification history, tap routing and read-state updates;
4. backup export/import and recovery behavior;
5. Bluetooth permission, paired-device discovery, connect/disconnect and protocol failure paths;
6. diagnostic commands only after verified session readiness, including cancellation of clear-codes confirmation;
7. exact adapter identity and protocol compatibility before claiming support for a named vendor device.

Builds #317 and #377 are historical evidence only; V6.0.1 is the current stable release baseline. The user's physical-device acceptance of notifications and backup/restore is recorded below; it does not establish adapter/ECU protocol compatibility.


## 7. Latest physical-device acceptance

The user confirmed successful Android-device review of:
- pinch-to-zoom prevention and touch behavior on Home, Reports, My Vehicles and Settings;
- notifications;
- backup and restore.

Preserve these accepted behaviors and require targeted regression tests for any change affecting them. These results do not establish Bluetooth adapter or ECU protocol compatibility. Generic ELM327 operation remains subject to physical adapter/ECU validation.

PR #90 and its Build #349 integration work are historical references; use the live GitHub PR state for any current review status. The database-backed FCM test rate-limit migration is not deployed and must not be treated as active until deployment and integration checks are completed.
