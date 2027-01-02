# Kinetic Car — Android Engineering Status

**Document status:** Active engineering record — V6.0.2 audit branch candidate  
**Current Android release candidate on this branch:** `V6.0.2` (`versionCode` 18)  
**Current main baseline:** `V6.0.1` (`versionCode` 17); this draft branch is not merged.  
**Latest Android CI:** [PR #102 checks](https://github.com/ALFAQIHRIO-lgtm/Kinetic/pull/102) — pending final validation  
**Repository:** `ALFAQIHRIO-lgtm/Kinetic`  
**Historical device-tested baseline:** Build #377 — `V6.0.0-beta.349` (`versionCode` 15); retained below as historical acceptance evidence.

## 1. Purpose and scope

This document records the Android-native diagnostic foundation implemented in Kinetic Car, the automated evidence available, and the capabilities that remain unverified. It is an engineering status record for the V6.0.2 audit branch.

The Android work is additive to the existing application. V6.0.1 remains the stable source baseline on `main`; this draft branch advances the Android candidate to V6.0.2. Build #377 and earlier PR references in this document are historical engineering evidence, not current release identifiers.

## 2. Current implementation

The repository contains an Android Gradle application module:

- Application ID / namespace: `com.kineticcar.app`
- Kotlin Gradle Plugin: 2.2.21
- Android Gradle Plugin: 8.7.3
- Gradle: 8.14.8
- Compile / target SDK: 35
- Minimum SDK: 26
- Java toolchain in CI: JDK 17
- Android version on this branch: `V6.0.2` (`versionCode` 18); `main` remains V6.0.1 until merge
- Stable application ID: `com.kineticcar.app` (`namespace`: `com.kineticcar.app`)
- Debug preview application ID suffix: `.preview574.test165`

The Android launcher hosts the packaged Kinetic web UI through a restricted WebView. The Android asset copy is platform-specific and includes Android-specific cleanup and OBD2 integration. Native Bluetooth Classic SPP transport, an ELM327 protocol engine, and a strict diagnostic session gate are implemented. Physical adapter/ECU interoperability remains unverified until field validation.

## 3. Diagnostic architecture

### 3.1 Transport boundary

`DiagnosticTransport` defines the transport contract:

- connection state;
- connect using an explicitly supplied device and service UUID;
- byte-oriented read and write;
- close / resource release.

`AndroidBluetoothClassicTransport` implements Android Bluetooth Classic RFCOMM socket handling. The current bridge uses the standard SPP UUID and routes protocol traffic through `Elm327ProtocolEngine` / `DiagnosticTransportElmChannel`.

The standard SPP UUID and ELM327 protocol define the current generic adapter path; they are not a claim of compatibility with every Bluetooth OBD2 adapter.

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

The command gate is intentionally strict: `canSendDiagnosticCommands` is true only in `SESSION_READY`, after the generic ELM327 adapter verification succeeds. 

## 5. Android Bluetooth permissions and UI

The Android manifest retains the Bluetooth permissions needed for paired Classic device access and Android 12+ Bluetooth Connect. Unused BLE scanning and location permissions were removed because BLE discovery is not exposed by the current bridge. The Android launcher hosts the app-owned Kinetic web UI in a restricted WebView. The Android bridge lists already-paired Classic devices and initiates standard SPP connections. The ELM327 protocol handshake must complete before the session becomes ready. A paired-device listing alone does not prove adapter compatibility.

The user interface reports session/transport states and does not fabricate live vehicle data or DTC results.

## 6. Automated verification

GitHub Actions workflow: `.github/workflows/android-build.yml`

The workflow uses JDK 17 and Android SDK 35 and now runs:

1. Deno type-check and lint for all three FCM Edge Functions.
2. Android/WebView version metadata consistency check.
3. WebView zoom, Android asset, light-theme and OBD decoder JavaScript regression tests.
4. `:app:lintDebug`.
5. `:app:testDebugUnitTest`.
6. `:app:assembleDebug` and debug APK artifact upload.
7. Release APK assembly and signature/manifest verification when release-signing secrets are available.

### Historical verified run (not V6.0.2)

- Run: [Android build #55](https://github.com/ALFAQIHR-lgtm/Kinetic/actions/runs/52187893807)
- Commit: `b9e651c09285c45c3456e9e65103559e2e9b67c8`
- Result: **success**
- Verified steps: diagnostic session JVM unit tests, debug APK assembly and artifact upload.
- Artifact: `KineticCar-debug-apk` (approximately 1.31 MB).

The historical run above is not evidence that the current V6.0.2 audit branch passes. Current branch validation is tracked by PR #102.

### Test coverage represented in this branch

The JVM test suite includes:

- session-controller state and command-gate tests;
- callback-generation gate tests;
- connection-attempt single-winner lifecycle tests;
- fake-transport connection-manager tests for successful connection, pending disconnect, timeout cleanup, transport failure, overlapping attempts, queued callback suppression after close, timeout/disconnect race behavior and retry after timeout.

These are automated unit tests with fake transports and controlled callbacks. They do **not** prove physical Bluetooth interoperability, ECU communication, or correctness of vehicle-specific diagnostic data.

## 7. ELM327-compatible OBD2 scope

The current implementation targets generic ELM327-compatible Bluetooth Classic SPP adapters. Vendor-specific adapter integrations are outside the active project scope. The ELM327 handshake is not proof that every adapter or vehicle ECU is compatible; physical pairing, protocol initialization, read-only data, reconnect and failure behavior must be validated on supported hardware.

## 8. Release and safety gates

Before treating the ELM327-compatible OBD2 path as field-validated:
1. Verify Bluetooth Classic SPP pairing and Android permission behavior.
2. Verify adapter handshake and ECU protocol initialization on a real vehicle.
3. Compare read-only live data with an independent trusted diagnostic reference.
4. Test disconnect/reconnect, timeouts, malformed responses and unsupported ECUs.
5. Keep destructive or vehicle-specific operations behind separate capability checks, explicit user confirmation and safe preconditions.

## 9. Current status summary

| Area | Status |
|---|---|
| Android Gradle project and native launcher | Implemented; latest verified CI build passes |
| Android WebView host for the packaged Kinetic UI | Implemented in source; physical-device validation pending |
| Paired Bluetooth device inventory | Exposed through the native WebView bridge; paired Classic devices only |
| Generic RFCOMM transport abstraction | Implemented |
| Asynchronous connection manager | Implemented |
| Timeout, cancellation and stale-callback protections | Implemented with JVM tests |
| Session state and diagnostic command gate | Implemented |
| ECU data / DTC / live-data decoding | Requires vehicle/ECU field validation |
| Production release readiness | Not established |

## 10. Change control

This branch is a draft engineering workstream. Keep the pull request in Draft until the code and CI results have been reviewed. Do not merge it into `main` as part of documentation work alone. Update this document when implementation or verification status changes, and distinguish code that exists from behavior demonstrated on physical hardware.


## 11. Current WebView bridge contract — version 3

The trusted local WebView exposes a versioned native bridge named `KineticNative`. The current implementation is **not read-only**. It provides narrowly scoped native operations:

- notification permission status/request, notification display, notification history retrieval and read-state updates;
- opaque local-reminder schedule synchronization and diagnostics;
- native backup file open/save handoff;
- FCM token status and refresh;
- paired Bluetooth Classic device listing, Bluetooth Connect permission requests, connection and disconnection;
- diagnostic command execution through the native ELM327 protocol engine, gated by a verified `SESSION_READY` state;
- a native confirmation step for the destructive Mode 04 clear-codes operation.

The bridge does not expose arbitrary socket access, caller-selected UUIDs, raw transport streams, or arbitrary navigation. The current Classic connection uses the standard SPP UUID and ELM327 protocol engine. This is generic ELM327 support; physical adapter/ECU compatibility remains subject to field validation. BLE scanning/connection through the native bridge remains unavailable.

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
- BLE discovery and connection are not exposed by the current bridge; unused native BLE scan code and scan/location permissions were removed in the V6.0.2 audit branch.
- Do not infer compatibility with every adapter or vehicle ECU from a successful generic ELM327 handshake.

## 14. Build #317 verification and next regression gates

Build #317 commit `b9ceb8916955de2283108aa538b55df1329a0a2c` passed Android CI, including JVM tests, signed release APK assembly, APK signature verification, and manifest/version checks. The user subsequently confirmed the OBD2 screen's layout and theme on a physical Android device.

The user's visual approval does not by itself validate every Bluetooth adapter, diagnostic command, notification lifecycle, vault lifecycle, or backup/restore edge case. These remain in the staged physical-device regression plan. Build #317 is historical development evidence; it is not the current release baseline.


## 15. Historical Build #377 acceptance evidence (V6.0.0-beta.349)

- **Historical Build #377:** `V6.0.0-beta.349`, `versionCode 15`; CI run [53154316750](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53154316750) passed. This is not the current release.
- The user physically tested pinch-to-zoom prevention and touch response on **Home, Reports, My Vehicles and Settings**; all four passed. User feedback: touch response was excellent and this was the most stable version tested.
- The user also confirmed full Android-device review and successful operation of **notifications and backup/restore**. Preserve these accepted behaviors; do not make unrelated changes without a concrete defect and regression coverage.
- PR #90 status and its integration work are historical; consult the live GitHub pull request record for current state.
- The OBD2 implementation remains generic Bluetooth Classic SPP/ELM327. Physical adapter/ECU interoperability is still a separate gate.
- Follow-up hardening now aborts protocol fallback after a missing prompt/stream desynchronization and moves the FCM test cooldown to a database-backed atomic RPC. The migration and Edge Function changes are **not deployed**; they require migration review, deployment approval and integration verification.


## 16. V6.0.2 audit branch alignment

- Stable `main` baseline: `V6.0.1`, `versionCode 17`.
- Draft Android candidate on `fix/v6.0.2-audit-hardening`: `V6.0.2`, `versionCode 18`.
- Stable package / namespace remains `com.kineticcar.app`.
- The branch adds Android bridge, ELM327 stream, reminder, notification, backup, biometric, maintenance and FCM hardening.
- CI checks for the current branch are tracked in [PR #102](https://github.com/ALFAQIHR-lgtm/Kinetic/pull/102). Do not describe the candidate as validated until the latest run completes successfully.
- The FCM cooldown-release migration is repository code only; it has not been deployed to Supabase and requires staging/concurrency verification.
- V6.0.0-beta.349 / Build #377 details above remain historical test evidence and must not be presented as the current release.
