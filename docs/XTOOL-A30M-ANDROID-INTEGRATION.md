# XTOOL Anyscan A30M — Android integration plan

Status: device profile registered in Kinetic Car; native transport and vendor protocol are NOT implemented.

## Verified device facts

Based on XTOOL's published A30M product information and user manual:

- The A30M is a wireless, full-system diagnostic interface intended to work with XTOOL's mobile application.
- Published functions include ECU information, DTC read/clear, live data, freeze-frame data and active tests.
- The hardware specification lists Bluetooth 3.0/4.0 compatibility with EDR (the exact revision may vary by hardware/firmware generation; confirm the user's unit label/manual).
- The vendor advertises full-system coverage and vehicle-dependent special functions. These claims do not imply that a third-party application can invoke them through a public API.

References:
- https://www.xtooltech.com/products/diagnostic-tools-a30m/
- https://www.xtooltech.com/obd2-code-reader-a30m-user-manual.pdf
- https://www.xtoolusa.com.cn/US/ProductsView/IVCI3.html

## Current repository architecture

The repository currently contains only `index.html` (a browser/PWA application). There is no Android Gradle project, Kotlin source set, Android manifest, Bluetooth service, or native bridge in this repository.

The current Web Bluetooth path is not a substitute for Android Bluetooth Classic RFCOMM/SPP. Do not advertise A30M as connected through the generic BLE/ELM327 path.

## Required Android architecture

Create a native Android host (Kotlin) with a narrow bridge to the existing web UI:

1. `DiagnosticTransport` interface — connect, disconnect, read, write, connection state and capability metadata.
2. `AndroidBluetoothClassicTransport` — Android Bluetooth Classic discovery/pairing and RFCOMM socket handling, with runtime permission handling for Android 12+ (`BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN`) and legacy permission handling where required.
3. `XtoolA30mAdapter` — device-specific protocol implementation. Keep this disabled until XTOOL supplies a documented SDK/protocol or a lawful, tested interoperability specification is available.
4. `ElmBleAdapter` — separate transport for known BLE ELM327 adapters; do not conflate with A30M.
5. `DiagnosticSessionService` — serialize requests, enforce timeouts, handle disconnects, and tag every response with source ECU, protocol and timestamp.
6. `WebView bridge` — expose only typed, allow-listed operations to the UI; never expose arbitrary Bluetooth writes or raw privileged Android APIs to page JavaScript.

## Safety and capability gates

- A Bluetooth link alone is not proof of an OBD session. Require a validated protocol handshake before showing “connected to vehicle”.
- Start with read-only identification and supported read operations.
- DTC clear (Mode 04), active tests, resets, coding, adaptations and actuator commands must remain separately gated with explicit confirmation and preconditions.
- Never infer that a function is supported because another scan tool advertises it. Validate per vehicle, ECU, software version and market.
- Store raw response, decoded value, ECU address, timestamp, units and decoder version for traceability.
- No fabricated PIDs, DTC definitions, ECU coverage or “successful” status.

## Acceptance tests before enabling A30M in production

1. Confirm exact A30M hardware/firmware revision and Android pairing behavior.
2. Obtain XTOOL's written third-party SDK/API or protocol authorization and integration documentation.
3. Pair and reconnect reliably across app restarts and Android permission denial/regrant.
4. Validate ECU identification and read-only data against XTOOL Anyscan on the same vehicle.
5. Compare DTCs and live values across multiple sessions; test timeouts, malformed frames and disconnects.
6. Keep unsupported operations unavailable; only then expose individually validated features.

## Current user-facing state

A30M is listed as the selected device profile, but connection is intentionally disabled in the web-only build. This is an honest capability boundary, not a completed integration. The generic BLE profile remains separate.
