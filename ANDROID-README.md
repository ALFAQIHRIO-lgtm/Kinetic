# Kinetic Car — Android application engineering guide

This repository contains the existing Kinetic Car web application and an additive native Android application module.

## Approved baseline

- Current user-tested Android UI baseline: **Build #317** (`b9ceb8916955de2283108aa538b55df1329a0a2c`).
- Android version: `V6.0.0 beta android- release- test167` (versionCode `15`).
- Configured application ID: `com.kineticcar.app.preview574.test165` (verify package identity before treating an APK as an in-place production update).
- The Android work is additive; it does not replace or rewrite the approved root web application.

## Android implementation

- Native Android launcher hosting the packaged web application through AndroidX `WebViewAssetLoader`.
- Android package omits references to absent PWA manifest/icon assets; PWA installability and service-worker behavior are not claimed.
- Strict WebView URL policy: local app-assets origin for navigation; configured Supabase HTTPS origin for remote API resources only.
- Version 3 `KineticNative` bridge for notification permission and history, local reminder scheduling, backup file selection, paired Classic Bluetooth discovery/connection, protocol-gated ELM327 commands, and diagnostic session/capability status.
- Main-frame load and renderer-failure cleanup, with a native fallback screen.
- Native Bluetooth Classic SPP transport with protocol verification through the ELM327 engine; this is not verified XTOOL A30M support.
- Asynchronous connection manager with timeout, cancellation, transport cleanup and stale-callback protections.
- Diagnostic session state controller with a strict protocol-verification / session-ready command gate.
- JVM unit tests and GitHub Actions Android build.

## Current build configuration

- Application ID: `com.kineticcar.app`
- Android Gradle Plugin: 8.7.3
- Kotlin: 2.0.21
- Gradle: 8.9
- Compile / target SDK: 35
- Minimum SDK: 26
- CI JDK: 17

## XTOOL A30M status

The intended hardware is the user's earlier A30M unit, not an assumed A30M V2.0 or later revision. Its exact Bluetooth service UUID, profile, framing, authentication and diagnostic protocol have not been verified. No XTOOL-specific adapter or diagnostic command path is enabled. Do not assume ELM327 compatibility or substitute a guessed SPP UUID.

A Bluetooth transport connection alone must not be described as a validated vehicle diagnostic session.

## WebView authentication boundary

The packaged UI uses Supabase phone OTP (`/auth/v1/otp` and `/auth/v1/verify`) through the configured HTTPS API origin. The SMS Hook forwards Supabase-generated OTP values to Resala; the current Resala Sandbox mode accepts test requests but does not deliver real SMS. Do not switch to live delivery until the provider response, Libyana/Almadar delivery and actual fees have been verified. Phone account sessions are separate from the encrypted local garage vault: signing in does not upload vehicle data or replace the local-vault access gate. The WebView continues to block untrusted top-level navigation; no redirect allowlist relaxation is required.

In the preview, open **Settings → Phone account** to register or sign in. The account flow is optional and separate from the first-run encrypted-vault password/recovery-key flow; users can continue in local-only mode. This preview installs as a separate app so it cannot overwrite the existing 5.7.3 installation. Export an encrypted backup from the existing app, install the preview beside it, and restore the backup there; keep the original app installed until the preview is validated.

## Build and automated verification

GitHub Actions runs JVM unit tests, assembles the signed release APK, verifies its signature and manifest, and uploads the release artifact.

Latest user-tested build: **Build #317**, commit `b9ceb8916955de2283108aa538b55df1329a0a2c`; Android CI, signed APK, signature and manifest verification succeeded. The user confirmed successful physical-device testing of the OBD2 UI. [Build #317 workflow](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/52986814796). Unit tests use fake transports and pure policy tests; they do not establish physical A30M interoperability or real-device WebView behavior.

## Engineering documentation

- [Android Engineering Status](docs/KINETIC-ANDROID-ENGINEERING-STATUS.md)
- [XTOOL A30M Android Integration Status](docs/XTOOL-A30M-ANDROID-INTEGRATION.md)
- [XTOOL A30M Protocol Research](docs/XTOOL-A30M-PROTOCOL-RESEARCH.md)
- [WebView Bridge Contract](docs/WEBVIEW-BRIDGE-CONTRACT.md)

## Next validation gates

1. Pass CI on the latest WebView policy and lifecycle changes.
2. Install the generated debug APK on a physical Android device and validate local UI rendering, local storage and app restart.
3. Test the Supabase phone OTP request through the enabled HTTPS Send SMS Hook in Sandbox, then complete a real OTP verification only after live SMS delivery is explicitly approved and verified.
4. Confirm exact A30M hardware and firmware identifiers.
5. Obtain a vendor SDK/API or authorized protocol specification for that hardware revision.
6. Verify transport and read-only ECU behavior on physical hardware before enabling broader or vehicle-specific diagnostic capabilities.
