# Kinetic Car — WebView Bridge Contract

**Status:** Bridge contract v1 scaffold implemented; WebView host integration is not yet enabled.  
**Platform:** Android Native / Kotlin  
**Baseline:** Kinetic Car 5.6.4 Beta — Sprint 12.2 (Login UX)

## 1. Objective

Define a narrow, versioned boundary between trusted Kinetic web UI content and the Android host. The first increment is deliberately read-only. It proves that the JavaScript-facing contract can report native bridge version, diagnostic session state and capability flags without granting access to Bluetooth transport or vehicle commands.

## 2. Implemented contract

Kotlin class: `KineticWebBridge`  
JavaScript interface name: `KineticNative`  
Contract version: `1`

Methods exposed to JavaScript:

| Method | Return | Scope |
|---|---|---|
| `getBridgeVersion()` | String | Returns contract version |
| `getDiagnosticStatus()` | JSON string | Current state and command gate |
| `getCapabilities()` | JSON string | Explicit allow-listed capability flags |

Capability response currently declares:
- diagnostic session status: available;
- paired-device listing through the web bridge: unavailable;
- Bluetooth connection through the web bridge: unavailable;
- raw transport access: unavailable;
- diagnostic command API: unavailable;
- XTOOL A30M protocol verified: false.

The status response reflects `DiagnosticSessionController`. Command eligibility is true only when the controller is in `SESSION_READY`. This does not create a JavaScript command method; the bridge remains read-only.

## 3. Explicitly excluded surface

Do not expose any of the following through `addJavascriptInterface`:

- `BluetoothDevice`, `BluetoothSocket`, InputStream or OutputStream;
- caller-provided service UUIDs;
- arbitrary byte-array writes or raw RFCOMM operations;
- arbitrary Android intents, activity launching or permissions;
- filesystem, preferences, credentials, tokens or arbitrary network access;
- generic method dispatch or reflection;
- DTC clear, active tests, coding, resets or actuator commands.

A web page must never be able to bypass the native session state gate.

## 4. WebView host integration gate

The bridge contract class is implemented and unit-tested, but the current `MainActivity` still renders the native paired-device screen and does not instantiate a WebView. Therefore the bridge is **not yet attached to a WebView**, and the web UI cannot call it in this revision.

Before attaching it:
1. Package and load the reviewed, app-owned Kinetic web UI from a controlled local asset origin.
2. Disable cleartext traffic and unnecessary file/content access; enable JavaScript only for the trusted app UI that requires it.
3. Do not load arbitrary remote URLs in the bridge-enabled WebView.
4. Add the interface only after the trusted local content is loaded; remove it when navigating away.
5. Restrict navigation to the app's own asset origin and deny external navigation inside the privileged WebView.
6. Add lifecycle handling, renderer failure handling and tests for navigation/origin policy.
7. Verify the bridge on physical Android devices and inspect the packaged UI's use of local storage, downloads, external links and service workers before switching the launcher screen.

The bridge must not be attached to untrusted pages. Android's JavaScript interface is a privileged boundary; origin restrictions are therefore mandatory.

## 5. Future API evolution

Version 1 is read-only. Any future write-capable API requires:
- a new explicitly reviewed method, not a generic command executor;
- strict argument validation and bounded payload sizes;
- native permission and session-state checks;
- an audited capability check for the exact adapter, ECU and vehicle;
- explicit user confirmation for state-changing operations;
- unit tests and physical-device validation.

The XTOOL A30M path remains disabled until its exact Bluetooth profile, service UUID and protocol are verified for the user's hardware revision.

## 6. Verification

The bridge contract unit tests cover:
- stable version and allow-listed capability flags;
- no Bluetooth connection, raw transport or diagnostic command API exposure;
- command eligibility remaining false before `SESSION_READY`.

These are JVM contract tests. They do not verify a live WebView, a physical Bluetooth device or A30M interoperability.
