# Kinetic Car — iOS Native Bridge Contract

**Status:** Foundation contract; native capabilities are not yet implemented  
**Implementation:** Swift / WKWebView / WKScriptMessageHandlerWithReply  
**Bridge name:** `kinetic`  
**Contract version:** 1

## 1. Message envelope

The page may send a message only from the trusted, bundled main-frame document. The message body is a dictionary with this shape:

```json
{
  "version": 1,
  "requestId": "opaque-request-id",
  "method": "notification.permission.status",
  "payload": {}
}
```

The native reply is asynchronous and returns a structured value through WebKit's reply handler:

```json
{
  "ok": true,
  "requestId": "opaque-request-id",
  "result": {}
}
```

Failures use a stable machine-readable `error` code. Do not include secrets, tokens, file contents, personal vehicle records, or raw exception messages in logs.

## 2. Allowlisted methods

| Method | Responsibility | Required boundary |
|---|---|---|
| `notification.permission.status` | Read current notification authorization | Return authorization state only. |
| `notification.permission.request` | Request notification authorization | Trigger the system prompt only after an explicit user action. |
| `notification.reminders.sync` | Synchronize local reminder schedule | Accept opaque reminder IDs, supported categories, trigger time, language and delivery preference only. Never accept vehicle names, odometer values, document numbers or vault data. |
| `backup.export` | Export encrypted backup | Use the iOS document picker/file APIs. Export only the already-encrypted backup envelope. |
| `backup.import` | Import encrypted backup | Read a user-selected file and pass the encrypted envelope to the web vault validator; enforce file-size and format bounds. |
| `biometric.status` | Read LocalAuthentication availability/enrollment state | Do not return biometric templates or key material. |
| `biometric.enroll` | Enroll the platform biometric shortcut | Only after the web vault has verified the vault password; protect the credential with Keychain/Secure Enclave-appropriate controls. |
| `biometric.authenticate` | Authenticate and release the vault credential to the trusted page | Require a system authentication result; keep the credential in memory only as long as needed; never log or persist it in plaintext. |
| `biometric.disable` | Remove the biometric shortcut | Must not delete or alter the encrypted vault or recovery material. |

OBD2 methods are intentionally absent from version 1 because the iOS adapter transport and supported hardware have not been selected.

## 3. Security requirements

- Accept messages only from the main frame and only when its URL is inside the app's bundled `Web/` resource directory.
- Reject unknown methods, malformed envelopes, unsupported versions, invalid request IDs and unexpected payload types.
- Never expose arbitrary selector invocation, dynamic method names, filesystem paths, arbitrary URL loading, raw sockets, or caller-selected Bluetooth UUIDs.
- Use native file pickers rather than allowing JavaScript to browse arbitrary filesystem paths.
- Keep reminder payloads privacy-minimal and opaque.
- Do not store vehicle records or vault payloads in iCloud or Supabase as part of this port.
- Do not log authentication credentials, backup contents, notification tokens or user vehicle data.
- Ensure all asynchronous work is lifecycle-aware; discard late replies after the WebView is torn down.

## 4. Compatibility with the Android web layer

The Android `KineticNative` and `KineticBiometric` interfaces include synchronous return values for some operations. WebKit message handlers are asynchronous. The iOS implementation must therefore use an explicit Promise-based JavaScript adapter and update each affected web call site to await/handle completion. Do not emulate synchronous native behavior with blocking waits or assume that renaming the bridge is sufficient.

Before sharing the full packaged Android HTML with iOS, audit every call site and classify it as:
- platform-neutral web behavior;
- asynchronous native capability requiring the iOS adapter;
- Android-only behavior to hide or replace on iOS.

## 5. Current implementation status

The initial Swift shell currently:
- installs the `kinetic` message handler;
- checks main-frame and bundled-file origin;
- rejects methods outside the explicit allowlist;
- returns `capability-not-implemented` for allowlisted methods until the corresponding service and tests are added.

This is an intentional fail-closed foundation. It is not yet a working backup, notification, biometric, or OBD2 implementation.
