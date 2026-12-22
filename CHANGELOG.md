# Changelog

All notable changes to `OryClient` for Android are documented in this file.
Versions are `MAJOR.MINOR.PATCH`. A patch contains only fixes. A minor release
may contain breaking changes.

## Unreleased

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
