# Kinetic Car — Android Engineering Status

**Document status:** Active engineering record (updated for Build #318 audit)  
**User-tested Android baseline:** Build #317 — `b9ceb8916955de2283108aa538b55df1329a0a2c`  
**Android version:** `V6.0.0 beta android- release- test167` (versionCode `15`)  
**Repository:** `ALFAQIHRIO-lgtm/Kinetic`  
**Audit branch:** `feat/build318-project-audit-and-core-stability`  
**Build #317 CI:** [Run 52986814796](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/52986814796) — successful signed release build and manifest/signature verification; Build #317 UI was subsequently confirmed by the user on a physical Android device.

## 1. Purpose and scope

This document records the Android-native diagnostic foundation implemented in Kinetic Car, the automated evidence available, and the capabilities that remain unverified. It is an engineering status record, not a declaration that XTOOL A30M integration is complete.

The Android work is additive to the existing application. Build #317 is the current user-approved Android development baseline. Its approval does not authorize merging PR #68 or changing `main`.

## 2. Current implementation

The repository contains an Android Gradle application module:

- Application ID / namespace: `com.kineticcar.app`
- Kotlin: 2.0.21
- Android Gradle Plugin: 8.7.3
- Gradle: 8.9
- Compile / target SDK: 35
- Minimum SDK: 26
- Java toolchain in CI: JDK 17
- Preview version: `5.7.1-android-preview`

The Android launcher hosts the packaged Kinetic web UI through a restricted WebView. The Android asset copy includes platform-specific cleanup and an OBD2 BLE availability guard; the root web UI remains the approved baseline. Native RFCOMM transport and diagnostic session components remain an additive foundation; they do not yet provide a validated vehicle diagnostic session or XTOOL-specific protocol adapter.

## 3. Diagnostic architecture

### 3.1 Transport boundary

`DiagnosticTransport` defines the transport contract:

- connection state;
- connect using an explicitly supplied device and service UUID;
- byte-oriented read and write;
- close / resource release.

`AndroidBluetoothClassicTransport` implements Android Bluetooth Classic RFCOMM socket handling. It deliberately does not select a vendor UUID, invent protocol framing, or send diagnostic commands.

The UUID must come from verified documentation or an independently validated device-specific specification. A generic SPP UUID must not be treated as the A30M UUID without evidence.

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

The command gate is intentionally strict: `canSendDiagnosticCommands` is true only in `SESSION_READY`. The current A30M path has no verified protocol implementation, so it must not be represented as a ready diagnostic session.

## 5. Android Bluetooth permissions and UI

The Android manifest includes legacy Bluetooth permissions with their SDK bounds and the Android 12+ connect permission. The current Android launcher hosts the app-owned Kinetic web UI in a restricted WebView. The generic RFCOMM transport and connection manager remain native foundations; no A30M service UUID or protocol has been enabled. Pairing/discovery and the device-specific connection flow are not treated as complete simply because a device appears in the paired list.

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


## 11. WebView bridge contract — initial increment

A versioned, read-only JavaScript bridge contract is attached to the trusted local WebView in `KineticWebBridge`:

- bridge name: `KineticNative`;
- contract version: `1`;
- read-only methods: bridge version, diagnostic session status and capability flags;
- no Bluetooth connection, raw transport, UUID selection or diagnostic command method is exposed.

The app-owned page is loaded through `WebViewAssetLoader`. `KineticWebViewPolicy` restricts top-level navigation to the exact local asset origin/path and remote resources to the exact configured Supabase HTTPS host. JVM tests cover the URL policy. Main-frame load failure and renderer termination trigger bridge removal and WebView cleanup. Physical-device, Supabase authentication and external email-link behavior remain unverified. See `docs/WEBVIEW-BRIDGE-CONTRACT.md`.


## 12. Local WebView host implementation

- The approved web UI is packaged at `app/src/main/assets/kinetic/index.html`. The Android copy removes references to absent PWA icons/manifest and absent service-worker registration; the root web application remains untouched.
- `MainActivity` now hosts that app-owned asset through AndroidX `WebViewAssetLoader` using the HTTPS app-assets origin.
- JavaScript and DOM storage are enabled for the trusted local application. File/content access, mixed content, pop-up windows and arbitrary navigation are disabled.
- Resource interception permits the local app-assets origin and the configured Supabase project host only; other remote resources are blocked.
- The read-only `KineticNative` bridge is attached to the trusted local page. It exposes bridge version, diagnostic status and capability metadata only.
- `KineticWebViewPolicy` centralizes exact-origin checks: only the app-assets origin can navigate, and only the configured Supabase HTTPS origin can supply remote resources.
- JVM tests cover allowed and rejected origins, malformed URLs, user-info authorities and non-standard ports.
- Main-frame load errors and renderer termination remove the bridge and destroy the failed WebView before showing a native fallback.
- CI run #52 validates the packaged Android copy, JVM tests, debug APK assembly and artifact upload. Physical Android WebView testing remains pending. Supabase authentication/network behavior, email-link return behavior, PWA service-worker behavior, and actual device rendering still require runtime validation.
- No Bluetooth device enumeration, transport socket, XTOOL UUID, raw bytes or diagnostic command API is exposed to JavaScript.


## 13. Android OBD2 BLE runtime guard

The packaged Android page checks for `navigator.bluetooth.requestDevice` at runtime. The generic BLE connect control is disabled when Web Bluetooth is unavailable, and connection attempts fail closed with an explanatory message. XTOOL A30M remains explicitly unavailable from the web page; no native Bluetooth or diagnostic-command method is exposed through `KineticNative`. This is a capability guard, not proof that Web Bluetooth is supported by every Android WebView version.


## 14. OBD2 screen ↔ native bridge status display

The packaged OBD2 screen now consumes the read-only `KineticNative` bridge to display native session state and capability flags. It does not expose or enable native Bluetooth transport or diagnostic commands. The change is committed as `fcaf62e32eb4d7db592c86f5aa71e65226a329ca`; automated CI verification for this latest UI integration is pending. The latest fully verified build before this UI integration is #55, which passed JVM tests, APK assembly and artifact upload on commit `b9e651c09285c45c3456e9e65103559e2e9b67c8`.
