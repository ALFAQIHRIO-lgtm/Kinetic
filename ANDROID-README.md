# Kinetic Car — Android release engineering guide

This repository contains the Kinetic Car web application and an additive native Android application module. The Android package hosts its own reviewed UI copy under `app/src/main/assets/kinetic/`; it is intentionally not assumed byte-identical to the root web `index.html`.

## Release identity — V6.0.2

- Product: **Kinetic Car**
- Android application ID: `com.kineticcar.app`
- Android namespace: `com.kineticcar.app`
- Release version: `V6.0.2`
- Version code: `19`
- Release baseline: `main` at commit `ca37b211ce8d60233438bce7a6c4e45e8f6cc60b` (merged)
- Post-merge CI Run #546: [successful](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53321599947), including Android lint, unit/regression tests, signed Release APK assembly, and APK signature/manifest verification.
- Release notes: [`RELEASE_NOTES_V6.0.2.md`](RELEASE_NOTES_V6.0.2.md)
- Compile / target SDK: 35; minimum SDK: 26
- Java / Kotlin target: 17
- Android Gradle Plugin: 8.7.3
- Kotlin Gradle Plugin: 2.2.21
- Gradle: 8.14.8
- Firebase Android configuration includes the canonical `com.kineticcar.app` client as well as the side-by-side preview client `com.kineticcar.app.preview574.test165`.

Build #349 / CI Run #400 and its `V6.0.0-beta.349` preview APK are historical evidence only. The V6.0.2 candidate retains the stable package ID `com.kineticcar.app` and uses versionCode 19. The debug build retains the side-by-side preview suffix `com.kineticcar.app.preview574.test165`.

Preview and stable application IDs are different Android packages. Android does not automatically share private app data between them. Use Kinetic's encrypted backup/export and restore path when moving data between the preview and stable package. Do not uninstall the previous app until the restored data has been checked.

## Android implementation

- Native Android launcher hosting the packaged web application through AndroidX `WebViewAssetLoader`.
- Strict WebView URL policy: local app-assets origin for navigation; configured Supabase HTTPS origin for remote API resources only.
- Version 3 `KineticNative` bridge for notification permission and history, local reminder scheduling, backup file selection, paired Bluetooth Classic discovery/connection, protocol-gated ELM327 commands, and diagnostic session/capability status.
- Native biometric unlock via AndroidX BiometricPrompt and Android Keystore; vault password and recovery key remain fallback methods.
- Main-frame load and renderer-failure cleanup, with a native fallback screen.
- Native Bluetooth Classic SPP transport with protocol verification through the ELM327 engine; physical adapter/ECU compatibility remains subject to field validation.
- JVM unit tests and GitHub Actions Android build.

## Notifications and FCM

- Android delivery modes: visible notification with sound, visible silent notification, and sound-only.
- FCM token registration, rotation reconciliation, account device association and in-app notification history exist in the source tree.
- The user has confirmed successful real OTP SMS delivery through Resala; OTP delivery is not an outstanding release gate.
- The atomic FCM test-notification cooldown migration and updated Edge Function exist in the repository but are **not deployed to the production Supabase project**.
- Production FCM deployment remains blocked until the atomic rate-limit behavior passes a concurrent test on an isolated non-production database. Do not apply the migration or deploy the updated function to production before that gate passes.

## OBD2 scope

The Android OBD2 scope is generic ELM327-compatible Bluetooth Classic SPP. It does not include iOS or vendor-specific adapter integrations. A Bluetooth transport connection alone is not a validated diagnostic session. Physical ELM327/ECU verification is post-merge field validation and does not block source-code merge; do not claim universal adapter or vehicle compatibility.

## CI and release verification

GitHub Actions runs:
1. Deno type-check and lint for the FCM test Edge Function.
2. WebView zoom and light-theme regression tests, plus OBD decoder tests.
3. Android diagnostic JVM unit tests.
4. Debug and signed Release APK assembly.
5. APK signature verification and manifest/version/package assertions.
6. Release APK artifact upload.

The accepted full-width pre-trip tile passed Android CI Run #544: [workflow](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53320513133). V6.0.2 was merged to `main` at `ca37b211ce8d60233438bce7a6c4e45e8f6cc60b`; its post-merge CI Run #546 [completed successfully](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53321599947), including signed Release APK assembly and signature/manifest verification. The workflow artifact is temporary and expires after 14 days; a durable GitHub Release attachment is still required. Historical Build #349 / Run #400 evidence is retained in the V6.0.0 acceptance record. Automated checks do not replace physical-device acceptance of the current APK.

## Release acceptance gates

- [ ] Install the current candidate on a physical Android device; verify launch, navigation, vehicle records, reports, settings, and process restart.
- [ ] Verify encrypted vault unlock, recovery, biometrics, backup export and restore.
- [ ] Verify local reminders and all three notification modes in foreground, background and after process restart.
- [ ] Complete the isolated FCM database concurrency test before any production migration or Edge Function deployment.
- [ ] Verify final stable application ID, versionName, versionCode, Firebase package match, signing identity and non-debuggable manifest in the release APK.
- [x] Merge V6.0.2 to `main` and pass post-merge CI, including signed APK assembly and signature/manifest verification (Run #546).
- [ ] Create Git tag `v6.0.2` pointing to `ca37b211ce8d60233438bce7a6c4e45e8f6cc60b` and publish a GitHub Release with the signed APK attached. The current GitHub Actions artifact is temporary.

OTP SMS delivery has already been physically tested and confirmed by the user. ELM327 hardware compatibility is a separate post-merge field-validation item, not a merge blocker.
