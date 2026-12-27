# XTOOL A30M — Android Integration Status

**Status:** Integration research and generic Android transport foundation exist. A30M-specific protocol integration is not implemented or verified.

## Hardware scope

This document targets the user's earlier XTOOL A30M hardware, not an assumed A30M V2.0 or later revision. XTOOL's published A30M material describes wireless Bluetooth operation with the vendor application and diagnostic features such as ECU information, DTC, live data, freeze frame and active tests. Those product capabilities do not establish a public third-party API.

The older user manual reviewed for this project lists Bluetooth 3.0/4.0 compatibility with EDR. A newer product datasheet must not be applied retroactively to the user's earlier hardware without checking its label and firmware.

## Current Kinetic Android implementation

The repository now contains a native Android Gradle application. The relevant layers are:

- `DiagnosticTransport`: generic byte transport contract.
- `AndroidBluetoothClassicTransport`: Android RFCOMM socket implementation requiring an explicitly supplied service UUID.
- `DiagnosticConnectionManager`: asynchronous connection attempts, timeout, cancellation, transport cleanup and listener callback control.
- `ConnectionAttemptLifecycle` and callback-generation gate: single-winner terminal completion and stale callback suppression.
- `DiagnosticSessionController`: permission, pairing, transport, protocol-verification and session-ready state gate.

The current Android screen lists already-paired devices. The transport layer is generic; it does not contain a confirmed A30M UUID, A30M handshake, protocol framing, authentication, or diagnostic command implementation.

See [Kinetic Android Engineering Status](KINETIC-ANDROID-ENGINEERING-STATUS.md) for the full architecture, CI evidence, test scope and release gates.

## What remains unknown

The reviewed public documentation does not establish the following for the user's exact unit:

- confirmed RFCOMM service UUID and Bluetooth service/profile;
- public third-party SDK/API or authorized protocol specification;
- authentication and initialization handshake;
- message framing, command payloads, response formats and error handling.

Do not assume ELM327 compatibility. Do not use a guessed generic SPP UUID as the A30M UUID. Do not send guessed bytes or diagnostic commands.

## Required verification before enabling A30M

1. Record the exact A30M hardware revision and firmware.
2. Obtain XTOOL's written SDK/API or protocol documentation for that revision, or an authorized reproducible interoperability specification.
3. Verify pairing and transport behavior on physical Android hardware.
4. Validate the protocol handshake and ECU identification.
5. Compare read-only results against the official XTOOL Anyscan app on the same vehicle.
6. Test reconnects, permission changes, malformed frames, timeouts and disconnects.
7. Enable individual diagnostic capabilities only after they have been validated for the relevant ECU and vehicle.

DTC clearing, active tests, coding, resets and actuator operations require separate safety gates and explicit user confirmation.

## Official references

- https://www.xtooltech.com/products/diagnostic-tools-a30m/
- https://www.xtooltech.com/obd2-code-reader-a30m-user-manual.pdf
- https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createRfcommSocketToServiceRecord(java.util.UUID)
