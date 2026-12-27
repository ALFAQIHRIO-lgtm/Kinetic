# Kinetic Car — Android foundation preview

This repository contains the existing web application and an additive native Android application module.

## Current Android scope

- Native Android launcher activity.
- Android Bluetooth permission handling for the supported SDK ranges.
- Paired-device inventory screen.
- Generic Bluetooth Classic RFCOMM transport abstraction requiring an explicitly supplied service UUID.
- Asynchronous connection manager with timeout, cancellation and transport cleanup.
- Connection-attempt lifecycle and callback-generation protections.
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
- Preview version: `5.7.1-android-preview`

## XTOOL A30M status

The intended hardware is the user's earlier A30M unit. Its exact Bluetooth service UUID, profile, framing, authentication and diagnostic protocol have not been verified. No XTOOL-specific adapter or diagnostic command path is enabled. Do not assume ELM327 compatibility or substitute a guessed SPP UUID.

The current screen can list devices already paired through Android settings. A listed or Bluetooth-connected device must not be described as a validated vehicle diagnostic session.

## Build and automated verification

GitHub Actions runs JVM unit tests, assembles the debug APK and uploads the artifact. See the workflow at `.github/workflows/android-build.yml`.

Latest verified run: [Android build #34](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/52184021984) — success for commit `ff4df807296b91e0b98d0c25398c77f99eb535fa`.

The unit tests use fake transports and controlled callbacks. They do not establish physical A30M interoperability.

## WebView bridge status

A versioned read-only bridge contract (`KineticNative`, v1) is implemented and unit-tested. It exposes only bridge version, diagnostic status and capability metadata. It is not yet attached to a WebView; trusted local UI packaging and navigation/origin restrictions are required first. No Bluetooth or diagnostic command API is exposed.

## Engineering documentation

- [Android Engineering Status](docs/KINETIC-ANDROID-ENGINEERING-STATUS.md)
- [XTOOL A30M Android Integration Status](docs/XTOOL-A30M-ANDROID-INTEGRATION.md)
- [XTOOL A30M Protocol Research](docs/XTOOL-A30M-PROTOCOL-RESEARCH.md)
- [WebView Bridge Contract](docs/WEBVIEW-BRIDGE-CONTRACT.md)

## Next gates

1. Confirm the exact A30M hardware and firmware identifiers.
2. Obtain a vendor SDK/API or authorized protocol specification for that revision.
3. Verify transport and protocol behavior on physical Android hardware.
4. Validate read-only ECU data against the official XTOOL application.
5. Implement and expose device-specific diagnostic capabilities only after validation.


## Android WebView host

The Android preview now packages the existing root `index.html` into app-owned assets and loads it through AndroidX WebViewAssetLoader. The WebView is restricted to the local app-assets origin plus the configured Supabase API host for network resources. The `KineticNative` JavaScript bridge is read-only; it does not expose Bluetooth or diagnostic commands. See [the WebView bridge contract](docs/WEBVIEW-BRIDGE-CONTRACT.md) and [engineering status](docs/KINETIC-ANDROID-ENGINEERING-STATUS.md). CI and real-device validation are still required.
