# Kinetic Car — Android Engineering Status

**Document status:** Active engineering record — refreshed for Build #377 acceptance and PR #90 hardening  
**User-tested Android baseline:** Build #377 — `V6.0.0-beta.349` (`versionCode` 15)  
**Android version:** `V6.0.0-beta.349` (versionCode `15`)  
**Repository:** `ALFAQIHRIO-lgtm/Kinetic`  
**Current review:** PR #90; follow-up hardening branch `fix/pr90-obd2-fcm-hardening`  
**Build #377 CI:** [Run 53154316750](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53154316750) — successful build, signing and manifest verification. The user confirmed the touch/zoom regression checks on a physical Android device.

## 1. Purpose and scope

This document records the Android-native diagnostic foundation implemented in Kinetic Car, the automated evidence available, and the capabilities that remain unverified. It is an engineering status record, not a declaration that XTOOL A30M integration is complete.

The Android work is additive to the existing application. Build #377 is the current user-approved Android development baseline. Its approval does not authorize merging PR #68 or changing `main`.

## 2. Current implementation

The repository contains an Android Gradle application module:

- Application ID / namespace: `com.kineticcar.app`
- Kotlin: 2.0.21
- Android Gradle Plugin: 8.7.3
- Gradle: 8.9
- Compile / target SDK: 35
- Minimum SDK: 26
- Java toolchain in CI: JDK 17
- Android version: `V6.0.0 beta android- release- test167` (`versionCode` 15)
- Configured application ID: `com.kineticcar.app.preview574.test165` (`namespace`: `com.kineticcar.app`)

The Android launcher hosts the packaged Kinetic web UI through a restricted WebView. The Android asset copy is platform-specific and includes Android-specific cleanup and OBD2 integration. Native Bluetooth Classic SPP transport, an ELM327 protocol engine, and a strict diagnostic session gate are implemented. Generic ELM327 operation is not evidence of XTOOL A30M compatibility.

## 3. Diagnostic architecture

### 3.1 Transport boundary

`DiagnosticTransport` defines the transport contract:

- connection state;
- connect using an explicitly supplied device and service UUID;
- byte-oriented read and write;
- close / resource release.

`AndroidBluetoothClassicTransport` implements Android Bluetooth Classic RFCOMM socket handling. The current bridge uses the standard SPP UUID and routes protocol traffic through `Elm327ProtocolEngine` / `DiagnosticTransportElmChannel`.

The standard SPP UUID and generic ELM327 protocol must not be treated as a verified XTOOL A30M UUID or protocol. A30M-specific interoperability remains unverified.

### 3.2 Connection manager

`DiagnosticConnectionManager` owns asynchronous connection attempts, timeout scheduling, cancellation, transport cleanup and listener callbacks. Its responsibilities include:

- execute blocking connection work away from the UI thread;
- enforce a bounded connection timeout;
- close transports when an attempt is cancelled, expires, fails or the manager is closed;
- prevent stale callbacks from a previous attempt from changing the current attempt's state;
- reject new attempts after manager closure;
- dispatch callbacks through an injectable dispatcher for deterministic JVM tests.

### 3.3 Attempt lifecycle and callback generations

Each attempt uses a single-winner terminal lifecycle. Completion, cancellation and timeout compete to claim the terminal state; only the winner may finish the attempt. The manager also uses a generation gate so callbacks queued by an older attempt are ignored after a newer attempt supersedes it.

Cancellation claims the terminal lifecycle before cancelling scheduled/worker tasks and closing the transport. This ordering prevents a late worker from publishing a successful connection after cancellation has already won.

### 3.4 Session state gate

`DiagnosticSessionController` models permission, pairing, transport, protocol verification and session readiness. Diagnostic command execution remains prohibited unless the state reaches `SESSION_READY`. A Bluetooth socket alone is not protocol verification.

## 4. Session state model

The controller uses these states:

- `IDLE`
- `PERMISSION_REQUIRED`
- `PERMISSION_GRANTED`
- `DEVICE_NOT_PAIRED`
- `DEVICE_PAIRED`
- `TRANSPORT_CONNECTING`
- `TRANSPORT_CONNECTED`
- `PROTOCOL_VERIFICATION_REQUIRED`
- `PROTOCOL_VERIFIED`
- `SESSION_READY`
- `ERROR`

The command gate is intentionally strict: `canSendDiagnosticCommands` is true only in `SESSION_READY`, after the generic ELM327 adapter verification succeeds. This is not an A30M-specific protocol verification and must not be represented as proof of A30M compatibility.

## 5. Android Bluetooth permissions and UI

The Android manifest includes legacy Bluetooth permissions with their SDK bounds and the Android 12+ connect permission. The current Android launcher hosts the app-owned Kinetic web UI in a restricted WebView. The Android bridge can list already-paired Classic devices and initiate a standard SPP connection. The ELM327 protocol handshake must complete before the session becomes ready. No A30M-specific service UUID or protocol has been enabled; a paired-device listing alone does not prove adapter compatibility.

The user interface reports session/transport states and does not fabricate live vehicle data, DTC results or a successful A30M connection.

## 6. Automated verification

GitHub Actions workflow: `.github/workflows/android-build.yml`

The workflow uses JDK 17 and Android SDK 35 and runs:

1. `:app:testDebugUnitTest`
2. `:app:assembleDebug`
3. Debug APK artifact upload.

### Latest verified run

- Run: [Android build #55](https://github.com/ALFAQIHR-lgtm/Kinetic/actions/runs/52187893807)
- Commit: `b9e651c09285c45c3456e9e65103559e2e9b67c8`
- Result: **success**
- Verified steps: diagnostic session JVM unit tests, debug APK assembly and artifact upload.
- Artifact: `KineticCar-debug-apk` (approximately 1.31 MB).

### Test coverage represented in this branch

The JVM test suite includes:

- session-controller state and command-gate tests;
- callback-generation gate tests;
- connection-attempt single-winner lifecycle tests;
- fake-transport connection-manager tests for successful connection, pending disconnect, timeout cleanup, transport failure, overlapping attempts, queued callback suppression after close, timeout/disconnect race behavior and retry after timeout.

These are automated unit tests with fake transports and controlled callbacks. They do **not** prove physical Bluetooth interoperability, connection to a real A30M, ECU communication, or correctness of a vendor diagnostic protocol.

## 7. XTOOL A30M — explicit integration boundary

The target hardware is the user's earlier XTOOL A30M unit, not an assumed A30M V2.0 or later revision.

The reviewed public XTOOL materials describe Bluetooth connectivity and diagnostic capabilities of the vendor's product/application. They do not establish a public third-party SDK, the exact RFCOMM service UUID for this unit, protocol framing, authentication, command payloads or response formats.

Therefore, the following remain **not implemented / not verified**:

- exact device hardware and firmware identification;
- verified service UUID and Bluetooth profile for this unit;
- vendor SDK/API or authorized interoperability specification;
- protocol handshake, framing, authentication and error model;
- ECU discovery and vehicle-specific diagnostic request/response decoding;
- comparison of read-only results with the official XTOOL Anyscan application on the same vehicle.

No guessed UUID, ELM327 assumption, undocumented byte sequence or unverified diagnostic command may be introduced as a shortcut.

Official references:
- https://www.xtooltech.com/products/diagnostic-tools-a30m/
- https://www.xtooltech.com/obd2-code-reader-a30m-user-manual.pdf
- https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createRfcommSocketToServiceRecord(java.util.UUID)

## 8. Release and safety gates

Before enabling an A30M diagnostic session:

1. Record the exact hardware revision, label details and firmware version.
2. Obtain XTOOL's written SDK/API or protocol documentation for that revision, or an authorized and reproducible interoperability specification.
3. Verify pairing, reconnect, permission denial/regrant and app-restart behavior on physical Android hardware.
4. Verify the service/profile and handshake without sending unsupported diagnostic operations.
5. Validate ECU identification and read-only values against the official XTOOL application on the same vehicle.
6. Test malformed responses, disconnects, timeouts, duplicate responses and unsupported ECUs.
7. Expose each diagnostic capability only after vehicle/ECU-specific validation.

DTC clearing, active tests, resets, coding, adaptations and actuator operations require separate capability checks, explicit user confirmation and safe preconditions. A transport connection must never unlock them.

## 9. Current status summary

| Area | Status |
|---|---|
| Android Gradle project and native launcher | Implemented; latest verified CI build passes |
| Android WebView host for the packaged Kinetic UI | Implemented in source; physical-device validation pending |
| Paired Bluetooth device inventory | Native foundation exists; not exposed through the WebView bridge |
| Generic RFCOMM transport abstraction | Implemented |
| Asynchronous connection manager | Implemented |
| Timeout, cancellation and stale-callback protections | Implemented with JVM tests |
| Session state and diagnostic command gate | Implemented |
| XTOOL A30M UUID / vendor protocol | Not verified; not implemented |
| Real A30M connection | Not verified |
| ECU data / DTC / live-data decoding | Not implemented in the native A30M path |
| Production release readiness | Not established |

## 10. Change control

This branch is a draft engineering workstream. Keep the pull request in Draft until the code and CI results have been reviewed. Do not merge it into `main` as part of documentation work alone. Update this document when implementation or verification status changes, and distinguish code that exists from behavior demonstrated on physical hardware.


## 11. Current WebView bridge contract — version 3

The trusted local WebView exposes a versioned native bridge named `KineticNative`. The current implementation is **not read-only**. It provides narrowly scoped native operations:

- notification permission status/request, notification display, notification history retrieval and read-state updates;
- opaque local-reminder schedule synchronization and diagnostics;
- native backup file open/save handoff;
- FCM token status and refresh;
- paired Bluetooth Classic device listing, permission requests, connection and disconnection;
- diagnostic command execution through the native ELM327 protocol engine, gated by a verified `SESSION_READY` state;
- a native confirmation step for the destructive Mode 04 clear-codes operation.

The bridge does not expose arbitrary socket access, caller-selected UUIDs, raw transport streams, or arbitrary navigation. The current Classic connection uses the standard SPP UUID and ELM327 protocol engine. This is generic ELM327 support; it does **not** establish XTOOL A30M protocol compatibility. BLE scanning/connection through the native bridge remains unavailable.

## 12. Local WebView host and security boundary

- The packaged Android UI is `app/src/main/assets/kinetic/index.html`; it is a platform-specific copy and is intentionally not assumed byte-identical to the root web `index.html`.
- `MainActivity` loads the packaged asset through AndroidX `WebViewAssetLoader` at the HTTPS app-assets origin.
- JavaScript and DOM storage are enabled for the app-owned page. File URL access, mixed content, pop-up windows and arbitrary top-level navigation are disabled.
- Resource interception permits the local app-assets origin and the configured Supabase project host only.
- The native bridge is installed before the trusted page loads. The bridge-enabled WebView is not navigated to external pages.
- Main-frame load errors and renderer termination trigger a native fallback and cleanup.
- Automated tests cover URL policy, bridge capabilities, session command gating, transport lifecycle, and local reminder scheduling. These tests do not replace physical-device testing of every native lifecycle path or external service.

## 13. Android OBD2 capability and hardware limitations

- The current Android bridge supports paired Bluetooth Classic SPP connection and routes diagnostic requests through the native ELM327 protocol engine.
- Diagnostic commands are rejected until the adapter handshake/protocol verification succeeds and the session reaches `SESSION_READY`.
- Clearing DTCs requires an explicit native confirmation and a short-lived approval token.
- BLE native connection is not implemented in the current bridge.
- The user's exact XTOOL A30M hardware revision, service behavior and vendor protocol are not verified. Do not claim A30M support or infer compatibility from a successful generic ELM327 handshake.

## 14. Build #317 verification and next regression gates

Build #317 commit `b9ceb8916955de2283108aa538b55df1329a0a2c` passed Android CI, including JVM tests, signed release APK assembly, APK signature verification, and manifest/version checks. The user subsequently confirmed the OBD2 screen's layout and theme on a physical Android device.

The user's visual approval does not by itself validate every Bluetooth adapter, diagnostic command, notification lifecycle, vault lifecycle, or backup/restore edge case. These remain in the staged physical-device regression plan. Build #317 is the current development baseline; PR #68 remains separate and is not merged into `main`.


## 15. Build #377 acceptance and current regression evidence

- **Build #377:** `V6.0.0-beta.349`, `versionCode 15`; CI run [53154316750](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53154316750) passed.
- The user physically tested pinch-to-zoom prevention and touch response on **Home, Reports, My Vehicles and Settings**; all four passed. User feedback: touch response was excellent and this was the most stable version tested.
- The user also confirmed full Android-device review and successful operation of **notifications and backup/restore**. Preserve these accepted behaviors; do not make unrelated changes without a concrete defect and regression coverage.
- PR #90 remains a Draft and must not be merged until the review findings are resolved and the final CI/review gates pass.
- The OBD2 implementation remains generic Bluetooth Classic SPP/ELM327. Physical adapter/ECU interoperability is still a separate gate; do not claim XTOOL A30M support without exact-device validation.
- Follow-up hardening now aborts protocol fallback after a missing prompt/stream desynchronization and moves the FCM test cooldown to a database-backed atomic RPC. The migration and Edge Function changes are **not deployed**; they require migration review, deployment approval and integration verification.
