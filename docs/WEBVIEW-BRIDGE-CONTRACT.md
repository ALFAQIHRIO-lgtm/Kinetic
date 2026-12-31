# Kinetic Car — WebView Bridge Contract

**Status:** WebView host implemented; automated URL-policy tests added. Build #317 passed CI and the user confirmed physical-device UI testing; broader WebView lifecycle regression remains part of the release checklist.  
**Platform:** Android Native / Kotlin  
**User-tested Android baseline:** Build #317 (`b9ceb8916955de2283108aa538b55df1329a0a2c`)

## 1. Objective

Define a narrow, versioned boundary between the trusted, app-owned Kinetic web UI and the Android host. The bridge is deliberately read-only: it reports its version, diagnostic session state and capability metadata. It does not provide Bluetooth transport or vehicle-command access.

## 2. Implemented contract

Kotlin class: `KineticWebBridge`  
JavaScript interface name: `KineticNative`  
Contract version: `1`

| Method | Return | Scope |
|---|---|---|
| `getBridgeVersion()` | String | Returns contract version |
| `getDiagnosticStatus()` | JSON string | Current state and command gate |
| `getCapabilities()` | JSON string | Explicit allow-listed capability flags |

Capability metadata declares:
- diagnostic session status: available;
- paired-device listing through the web bridge: unavailable;
- Bluetooth connection through the web bridge: unavailable;
- raw transport access: unavailable;
- diagnostic command API: unavailable;
- XTOOL A30M protocol verified: false.

The status response reflects `DiagnosticSessionController`. Command eligibility is true only when the controller is in `SESSION_READY`. This does not create a JavaScript command method; the bridge remains read-only.

## 3. WebView host implementation

- The Android asset `app/src/main/assets/kinetic/index.html` is a platform-specific packaged copy of the approved web UI. It omits PWA manifest/icon references and service-worker registration because those referenced assets/worker are absent; the root web UI remains unchanged.
- `MainActivity` loads the packaged page through AndroidX `WebViewAssetLoader` at the HTTPS app-assets origin.
- JavaScript and DOM storage are enabled for the app-owned UI. File/content access, file-URL cross-origin access, mixed content, pop-up windows and arbitrary navigation are disabled.
- `KineticWebViewPolicy` is the single URL-policy implementation used by the host:
  - top-level navigation is permitted only to the exact HTTPS app-assets origin and the `/assets/kinetic/` path;
  - remote resources are permitted only from the exact HTTPS Supabase project host;
  - user-info authorities, non-standard ports, lookalike hosts, malformed URLs and all other origins are rejected.
- The read-only bridge is installed before the trusted local document executes. The host never navigates the bridge-enabled WebView to an external page.
- Main-frame load failures and WebView renderer termination remove the bridge and destroy the failed WebView before showing a native fallback screen.
- The bridge is removed and the WebView is destroyed during activity teardown.

## 4. Explicitly excluded surface

Do not expose any of the following through `addJavascriptInterface`:
- `BluetoothDevice`, `BluetoothSocket`, InputStream or OutputStream;
- caller-provided service UUIDs;
- arbitrary byte-array writes or raw RFCOMM operations;
- arbitrary Android intents, activity launching or permissions;
- filesystem, preferences, credentials, tokens or arbitrary network access;
- generic method dispatch or reflection;
- DTC clearing, active tests, coding, resets or actuator commands.

A web page must never be able to bypass the native session state gate. URL restrictions and the Content Security Policy are defense-in-depth; they do not turn an untrusted page into a trusted one.

## 5. Authentication and external navigation

The packaged web UI currently configures Supabase email sign-up with an email redirect to the configured Netlify site. The privileged WebView intentionally blocks external top-level navigation; it does not currently implement OAuth provider pop-ups or external redirect hand-off. Any future OAuth or deep-link flow must be designed explicitly (for example, a verified HTTPS app link or a system-browser flow) without exposing the JavaScript bridge to the external page. Do not weaken the WebView allowlist to make an authentication redirect work.

Supabase API requests remain limited to the configured Supabase HTTPS origin. The root page Content Security Policy also limits `connect-src` to that origin.

## 6. Future API evolution

Version 1 is read-only. Any future write-capable API requires:
- a new explicitly reviewed method, not a generic command executor;
- strict argument validation and bounded payload sizes;
- native permission and session-state checks;
- an audited capability check for the exact adapter, ECU and vehicle;
- explicit user confirmation for state-changing operations;
- unit tests and physical-device validation.

The XTOOL A30M path remains disabled until its exact Bluetooth profile, service UUID and protocol are verified for the user's hardware revision.

## 7. Verification and remaining gates

JVM tests cover:
- stable bridge version and allow-listed read-only capability flags;
- command eligibility remaining false before `SESSION_READY`;
- exact app-assets navigation origin and path;
- exact Supabase resource origin;
- rejection of lookalike hosts, user-info authorities, non-standard ports, malformed URLs and non-HTTPS schemes.

These tests validate the pure URL policy and bridge contract. They do not verify a live WebView, physical Android rendering, Supabase authentication behavior, email-link return behavior, or XTOOL interoperability. Those require runtime testing on a physical Android device.


## 8. OBD2 screen bridge status integration

The packaged OBD2 screen now reads the read-only `KineticNative` bridge when present. It displays the native session state and the bridge-reported Bluetooth/diagnostic-command capability flags. In a normal browser without the native bridge, it reports that the Android app is required. This is status visibility only: the bridge still exposes no Bluetooth connection method, no paired-device listing and no diagnostic command API. The new UI integration is committed as `fcaf62e32eb4d7db592c86f5aa71e65226a329ca`; CI verification for this commit is pending.
