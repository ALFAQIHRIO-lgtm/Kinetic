# Kinetic Car — Android release engineering guide

This repository contains the Kinetic Car web application and an additive native Android application module. The Android package hosts its own reviewed UI copy under `app/src/main/assets/kinetic/`; it is intentionally not assumed byte-identical to the root web `index.html`.

## First stable release identity

- Product: **Kinetic Car**
- Android application ID: `com.kineticcar.app`
- Android namespace: `com.kineticcar.app`
- Release version: `V6.0.0`
- Version code: `16`
- Compile / target SDK: 35; minimum SDK: 26
- Java / Kotlin target: 17
- Android Gradle Plugin: 8.7.3
- Kotlin Gradle Plugin: 2.2.21
- Gradle: 8.14.8
- Firebase Android configuration includes the canonical `com.kineticcar.app` client as well as the side-by-side preview client `com.kineticcar.app.preview574.test165`.

The prior Build #349 / CI Run #400 artifact is a signed **preview** candidate, not the final package identity: `com.kineticcar.app.preview574.test165`, `V6.0.0-beta.349`, versionCode 15. The stable identity change must pass its own CI, signature, package and manifest checks before a final release is generated.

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

Build #349 on main passed CI Run #400: [workflow](https://github.com/ALFAQIHRIO-lgtm/Kinetic/actions/runs/53167628239). Its artifact was signed with APK Signature Scheme v2, contained one signer, and was not debuggable. These automated checks do not replace physical-device acceptance of the APK.

## Release acceptance gates

- [ ] Install the current candidate on a physical Android device; verify launch, navigation, vehicle records, reports, settings, and process restart.
- [ ] Verify encrypted vault unlock, recovery, biometrics, backup export and restore.
- [ ] Verify local reminders and all three notification modes in foreground, background and after process restart.
- [ ] Complete the isolated FCM database concurrency test before any production migration or Edge Function deployment.
- [ ] Verify final stable application ID, versionName, versionCode, Firebase package match, signing identity and non-debuggable manifest in the release APK.
- [ ] Create a signed release artifact and GitHub Release after the candidate passes the required checks.

OTP SMS delivery has already been physically tested and confirmed by the user. ELM327 hardware compatibility is a separate post-merge field-validation item, not a merge blocker.
