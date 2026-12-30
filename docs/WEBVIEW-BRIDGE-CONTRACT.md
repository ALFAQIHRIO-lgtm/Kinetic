# Kinetic Car — Android WebView Bridge Contract

**Status:** Implemented in the Android preview; automated JVM tests cover bridge state, protocol parsing and URL policy. Physical adapter/vehicle validation remains pending.
**Platform:** Android Native / Kotlin
**Product baseline:** Kinetic Car 5.6.4 Beta — Sprint 12.2 (Login UX)
**Preview:** Kinetic Car 5.7.4 Android preview

## 1. Trust boundary

The Android host loads the packaged Kinetic UI from the exact HTTPS WebViewAssetLoader origin. The bridge is installed only in this app-owned WebView. Top-level navigation is restricted to the trusted local asset origin; remote API resources are restricted to the configured Supabase HTTPS origin. Do not relax these rules for external pages, OAuth redirects or arbitrary URLs.

The bridge is privileged. Any method exposed with `@JavascriptInterface` is callable by JavaScript in the loaded page, so every method must validate inputs and enforce native state/permission checks. The packaged UI and root web UI must remain synchronized where the Android feature depends on the same behavior.

## 2. Implemented bridge

- JavaScript interface: `KineticNative`
- Contract version: `3`
- Paired Classic device listing: `getPairedDevices()`
- Bluetooth permission state/request: `getBluetoothPermissionStatus()`, `requestBluetoothPermissions()`
- Classic SPP connection: `connectClassic(deviceAddress)`
- Diagnostic session state: `getDiagnosticStatus()`
- Capability flags: `getCapabilities()`
- Allowlisted diagnostic request: `executeDiagnosticCommand(command)`
- Disconnect: `disconnect()`
- Existing backup file methods: `saveBackupFile(...)`, `openBackupFile()`

Only already-paired Bluetooth Classic devices are accepted. The bridge does not accept a caller-provided service UUID, arbitrary socket, raw byte stream, arbitrary intent, or filesystem path. The Classic connection uses the standard Serial Port Profile UUID. This does not prove compatibility with every adapter that advertises SPP.

BLE discovery scaffolding exists, but native BLE GATT connection is not enabled through this bridge: `bleScan=false` and `bleConnect=false`.

## 3. Diagnostic session gate

Bluetooth pairing, RFCOMM connection, adapter initialization, ECU protocol response and a ready diagnostic session are separate states. Diagnostic commands are rejected until the native session reaches `SESSION_READY`.

The ELM327 engine serializes requests, frames responses using the adapter prompt, bounds response size/time, and validates commands. The supported OBD service modes are:
- Mode 01: current powertrain data;
- Mode 02: freeze-frame data;
- Mode 03: stored diagnostic trouble codes;
- Mode 04: clear diagnostic trouble codes;
- Mode 07: pending diagnostic trouble codes;
- Mode 09: vehicle information;
- Mode 0A: permanent diagnostic trouble codes.

Mode 04 is retained for the UI's explicit confirmation flow. It can erase diagnostic/readiness and freeze-frame information; it does not repair the underlying fault. Actuator, coding, ECU configuration and other state-changing service modes are not part of the supported request allowlist.

A generation gate invalidates asynchronous protocol-verification work when a new attempt starts or a user disconnects. A stale worker must not publish SESSION_READY or overwrite the disconnected state with an error.

## 4. WebView and data protections

- JavaScript bridge is installed before the trusted local document loads.
- Arbitrary top-level navigation, mixed content, pop-ups, file URL access and untrusted remote resource origins are blocked.
- Phone account authentication is handled by Supabase phone OTP; Resala remains in Sandbox until live delivery is explicitly approved and verified.
- Account sign-in does not upload the encrypted local garage vault or vehicle profiles.
- Backup/restore remains separate from Bluetooth and account authentication.
- The XTOOL A30M protocol remains unverified and must not be represented as supported merely because a Bluetooth device is paired or an SPP socket opens.

## 5. Verification limits and release gates

Automated tests can validate state transitions, stale-attempt invalidation, command allowlisting and response framing. They cannot establish physical interoperability with a particular adapter or vehicle.

Before enabling the feature for general use:
1. Test pairing and connection on a physical Android device.
2. Verify adapter initialization and a positive Mode 01 PID-support response.
3. Confirm live data and DTC reads against a known-good vehicle/adapter combination.
4. Test disconnect during connection and during protocol verification.
5. Confirm Mode 04 requires the UI confirmation and clearly warns about erased readiness/freeze-frame data.
6. Test reconnects, timeouts, permission denial, Bluetooth disabled, adapter power loss and app background/foreground.
7. Validate the exact XTOOL A30M hardware revision separately using vendor documentation or a verified protocol specification.

No test result should be described as proof of XTOOL A30M compatibility until that hardware has been physically validated.
