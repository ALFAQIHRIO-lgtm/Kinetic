# Kinetic Car — Android foundation preview

This repository now includes an initial native Android application module alongside the existing web application.

## Current scope
- Native Android launcher activity.
- Runtime permission request for listing paired Bluetooth devices on Android 12+.
- Paired-device inventory screen.
- Generic RFCOMM transport abstraction requiring an explicitly supplied service UUID.
- No OBD commands, guessed XTOOL handshake, or claim of a validated vehicle session.

## XTOOL A30M status
The A30M device family is the intended adapter profile. Its exact service UUID, framing, authentication and diagnostic protocol have not been verified for this hardware revision. The transport must remain unused for A30M until XTOOL supplies a documented SDK/protocol or an authorized interoperability specification is validated.

Pair the adapter through Android Settings first. This preview only lists already-paired devices; it does not scan, connect, or send bytes.

## Build
Open this repository in Android Studio with JDK 17 and Android SDK Platform 35 installed. Android Gradle Plugin 8.7.3 is configured. The repository does not yet include the Gradle wrapper; Android Studio can import the project using its installed Gradle distribution.

Application ID: `com.kineticcar.app`

## Next engineering gates
1. Verify Gradle build in CI / Android Studio.
2. Confirm exact A30M hardware and firmware identifiers.
3. Obtain XTOOL's written SDK/API or protocol authorization and technical documentation.
4. Implement and test the device-specific adapter only after the protocol is established.
5. Add the typed WebView bridge after the native session layer is validated.
