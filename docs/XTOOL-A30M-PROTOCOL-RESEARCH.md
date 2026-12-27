# XTOOL A30M Protocol Research Notes

## Scope and compatibility warning

This note concerns the user's original A30M unit (described as the hardware revision before A30M V2.0). XTOOL's current product pages and newer 2026 datasheet must not automatically be treated as specifications for that earlier hardware revision.

## What official material confirms

- XTOOL's A30M user manual (Version 2.5, October 2025) describes wireless Bluetooth communication between the scanner and the Anyscan mobile application.
- The manual describes diagnosis features after the device is connected to the mobile device successfully through Bluetooth. It documents ECU information, DTC read/clear, live data, freeze frame and actuation tests.
- The older manual lists Bluetooth 3.0 / 4.0 compatibility with EDR.
- XTOOL's current A30M product page advertises full-system diagnostics, active tests, DTC, live data and freeze-frame features.
- A newer XTOOL A30M datasheet uploaded in December 2026 lists Bluetooth 5.2. This is a newer published specification and is not proof that the earlier A30M hardware has the same Bluetooth implementation.

## What the reviewed official material does not establish

The reviewed public materials do not provide:
- A third-party SDK or public developer API for the A30M.
- A confirmed RFCOMM service UUID for the user's exact hardware revision.
- A documented command/response protocol, framing rules, authentication handshake, or diagnostic payload format for direct third-party access.

## Engineering decisions

1. Do not assume the A30M speaks ELM327 commands.
2. Do not hard-code the generic SPP UUID as an A30M UUID.
3. Do not send guessed bytes or diagnostic commands.
4. Keep the native RFCOMM transport generic and require a verified service UUID supplied by a trusted source.
5. Treat a successful Bluetooth socket connection as transport connectivity only, not as a verified diagnostic protocol or a ready vehicle session.
6. Before implementing the A30M adapter, obtain written protocol/SDK information from XTOOL for the exact hardware revision, or perform a controlled and lawful protocol investigation with the user's device and compare behavior against the official Anyscan app.

## Official references

- XTOOL A30M product page: https://en.xtooltech.com/products/diagnostic-tools-a30m/
- XTOOL A30M user manual (Version 2.5, 2025-10): https://www.xtooltech.com/obd2-code-reader-a30m-user-manual.pdf
- Newer A30M datasheet (uploaded 2026-12-24): https://www.xtooltech.com/uploads/file/20261224/A30M.pdf
- Android BluetoothDevice RFCOMM API: https://developer.android.com/reference/android/bluetooth/BluetoothDevice#createRfcommSocketToServiceRecord(java.util.UUID)
