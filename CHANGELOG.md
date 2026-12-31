# Changelog

All notable changes to `OryClient` for Android are documented in this file.
Versions are `MAJOR.MINOR.PATCH`. A patch contains only fixes. A minor release
may contain breaking changes.

## Unreleased

## 0.2.0

This release supports recovery in which the user picks the address to send the
code to, which new Ory Network projects use. Read the breaking changes before
you update: a self-hosted server with another origin than `projectUrl` stops
working, and so does an `http` project URL that is not local. The compiler does
not warn you about either. The security fixes send passwords and codes only to
the origin of `projectUrl`, and leave private values out when an app prints a
model.

### Breaking changes

- With a self-hosted server whose `serve.public.base_url` has another origin
  (scheme, host and port) than `projectUrl`, sign-in, registration, recovery and
  verification now fail; give both the same origin. The client sends request
  bodies only to the origin of `projectUrl`. A submit whose flow names another
  origin throws `OryClientException.UnexpectedResponse` and is not sent. A
  redirect that would repeat the body on another origin is not followed and
  throws `OryClientException.Server` with the status of the redirect, such as
  307. Ory Network projects need no change.
- `projectUrl` must use `https`. `http` works only for `localhost`, `127.0.0.1`,
  `[::1]` and `10.0.2.2`; any other URL throws `IllegalArgumentException` when
  the configuration is created. If your app reaches a development server by its
  address in the network, give that server `https`.
- A PIN is the same PIN on every keyboard. The client reads the digits of every
  script as `0` to `9`, so `٢٥٨٠` is `2580`, also for your PIN policy. A PIN that
  was set with digits other than `0` to `9` stops working: let the user sign in
  another way and set a new one with `resetDevicePIN(newPin)`.
- The parameter `preferencesName` of the `OryKeystoreSessionStorage` constructor
  is now `fileName`, the name of a file in `noBackupFilesDir`. Rename it where
  you pass it by name, and keep its value: the token of version 0.1.0 is found
  under the same name.
- The constructor of `OryInputField` has two more parameters, `maxLength` and
  `inputMode`, both with a default. Recompile code that builds a field, such as
  tests and previews.

### Added

- Recovery in which the user chooses the recovery address, which new Ory
  Network projects use: `OryFlow.recoveryAddressActions` lists the masked
  addresses to send the code to, as buttons to press. `resendCodeAction` also
  finds the "Resend code" button of these flows, and `previousStepAction` their
  "Back" button. `OryFieldName.RecoveryAddress`, `RecoverySelectAddress` and
  `RecoveryConfirmAddress` name their fields, and
  `OryUiMessageId.RecoveryCodeSentToMaskedAddress` (1060004) the message that a
  code was sent. Covered by E2E tests. Recovery without the choice works as
  before.
- `OryInputField.maxLength` and `OryInputField.inputMode` tell how long a
  one-time code is and whether it has only digits (`InputMode.Numeric`) or also
  letters (`InputMode.Text`). Show a keyboard with letters for `Text`: such a
  code cannot be typed on a number keyboard.
- `OryClientException.DeviceAuthentication.KeyNotRegistered` and
  `DeviceAuthentication.ReenrollmentRequired`: a step-up names why Ory rejected
  this device's key. `KeyNotRegistered` means the signed-in account does not
  have it, for example because it was removed on another device;
  `ReenrollmentRequired` means Ory no longer accepts it (enrolled before user
  verification, or relaxed attestation that expired or was turned off). Before,
  both were `OryClientException.Server`. The client removes a key that can never
  sign again, so `deviceEnrollment()` reports `NotEnrolled`. After
  `KeyNotRegistered` the key stays when Ory does not show the account's device
  list before the second factor, because it may belong to another account.
- `OryClientException.DeviceAuthentication.FirstFactorNotAllowed`: `loginWithDevice`
  creates its login flow first and throws it, before it unlocks the PIN or shows
  the biometric prompt, when the flow's list of device keys that may sign in
  without a password leaves out this key's kind. Before, the user confirmed the
  prompt or entered the PIN and Ory rejected the signature. The sign-in is not
  submitted, so no PIN attempt counts, and the key stays for step-up. A server
  that sends no list keeps the earlier behavior.
- `enrolledDevices()` removes this device's key and record when the signed-in
  account no longer lists the key, so `deviceEnrollment()` reports
  `NotEnrolled` instead of a key that fails on every use. A failed list, another
  account's list, a key enrolled while the list loads, and a device operation
  that runs meanwhile leave the key alone.

### Changed

- Without an `OkHttpClient` of the app, a call waits 60 seconds for new data from
  the server, as on iOS, instead of 10. A submit can wait 30 seconds for your
  project's web hooks, so before, an app could report a network error for a
  registration that succeeded. A client that you pass keeps its own timeouts: give
  it a `readTimeout` above 30 seconds. The README also explains how to set a proxy
  and pin certificates.

### Fixed

- `logout()` clears the stored token also when reading it fails. It still throws
  `OryClientException.Storage`, because the session was not revoked and may
  still be valid on the server. Before, the token stayed on the device.
- `logout()` throws `OryClientException.UnexpectedResponse` when the server
  answers with another success status than 204, for example after a redirect.
  Before, it reported a logout although the session was not revoked.
- Sending a code, a new code or "Back" again in a recovery flow that was
  already completed returns `OryFlowResult.Pending` with Ory's message instead
  of a recovery without a session.
- A recovery address is sent without the spaces around it, as email addresses
  are.

### Security

- Passwords, codes and every other request body go only to the origin (scheme,
  host and port) of `projectUrl`, as requests with a session token already did.
  See "Breaking changes" for self-hosted servers.
- `projectUrl` must use `https`, except for `localhost` and the address of the
  computer in the emulator. See "Breaking changes".
- The encrypted session token and the device key record are kept in files that
  Auto Backup and a transfer to a new device leave out, instead of
  SharedPreferences. Values from version 0.1.0 move on first use, so users stay
  signed in and enrolled.
- `toString` leaves out private values, as a guard against logging them by
  mistake with a flow, a result or an error. `OryInputField` leaves out `value`, and
  `OryVerificationHandle` leaves out `address`. `OryUiMessage` shows only its
  `id` and `kind` and leaves out `text` and `context`, because they can contain
  the address the user entered or a backup code. Names, kinds and ids stay, and
  the properties still return the values. If you search your logs for the
  English text of a message, search for its id instead, or log `text` yourself.
- `OryClientException.UnexpectedResponse` has no excerpt of the response any more.
  Before, `message`, and with it a crash report, had an excerpt of a response the
  client could not decode, which could hold the session token. `message` can still
  quote one value: text that Ory sends where the client expects a number or
  `true`/`false`. The fields the client reads that way hold nothing private.
- Interceptors of an `OkHttpClient` that you pass no longer find the header with the
  session token in `Response.request` and `Response.networkResponse`. The request
  they get never had it. Event listeners still see the header.
- The client does not store responses in the HTTP cache of an `OkHttpClient` that
  you pass. Ory forbids caching them, and now they also stay off the disk when a
  proxy or a server drops that header.

## 0.1.0

First public alpha release.

- Self-service flows: sign-in, registration, email verification, account
  recovery, and account settings, exposed as renderable flow data (`OryFlow`,
  `OryNode`) with submit methods. Users sign in and register with a password or
  a one-time code, including two-step registration and identifier-first sign-in.
- Second factors: an authenticator app (TOTP) and backup codes, set up in
  settings and used at sign-in. `OryLoginFlowOptions` re-authenticates a session
  or steps it up to a second factor.
- Session handling with the session token encrypted by an Android Keystore key
  by default, replaceable through `OrySessionStorage`. `authenticationState`
  reports sign-in and sign-out as a `Flow`.
- Device authentication with a PIN or biometrics, backed by the Android Keystore
  and key attestation, including passwordless sign-in, PIN reset, and device
  management.
- Typed errors (`OryClientException`) mapped from Ory's error responses, and
  calls that continue a flow after it expires.
- Ory's messages, error descriptions, and the default biometric prompt texts
  translated into the 83 languages that Ory Elements ships.
- An `Ory-Client` header with the library and Android versions, for example
  `ory-client-kotlin/0.1.0 (Android 16)`, so Ory can see which versions are
  still in use. It holds no user or device identifier.
- An `Ory-Client-Installation-Id` header with a random ID per app install, which
  an app can turn off.
- Public constructors for the models and `InMemorySessionStorage`, for fakes of
  `OryClientApi` in integrators' tests.
- `examples/oryclientexample`: a Jetpack Compose app showing the full
  integration.
- `AGENTS.md`: a guide for AI coding agents that add the library to an app.
