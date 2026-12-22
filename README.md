# OryClient for Android

A headless Kotlin client for [Ory](https://www.ory.com) identity, for native
Android apps. For server-side JVM code, use the generated REST SDK
`sh.ory:ory-client` instead. `OryClient` drives Ory's self-service flows —
sign-in, registration, recovery, email verification, account settings — and
device authentication with a PIN or biometrics, backed by the Android Keystore
and key attestation.

`OryClient` has no UI. It gives you flow data to render and methods to submit,
so the screens stay yours.

The library is Kotlin-only. Its API uses `suspend` functions and value classes,
which Java cannot call.

> **Alpha.** The public API may still change between `0.x` releases. See
> [Compatibility and stability](#compatibility-and-stability).

## Requirements

| Requirement           | Minimum          |
| --------------------- | ---------------- |
| `minSdk`              | 26 (Android 8.0) |
| `compileSdk`          | 35               |
| Kotlin                | 2.2              |
| Android Gradle plugin | 8.7              |
| JDK that runs Gradle  | 17               |

You also need an Ory project.

CI builds a consumer app with exactly these minimums on every change.

## Supported methods

OryClient completes these methods, and each is covered by end-to-end tests
against Ory:

| Method                   | Where                                                                                                            |
| ------------------------ | ---------------------------------------------------------------------------------------------------------------- |
| Password                 | Sign-in, registration, re-authentication, changing the password in settings                                      |
| One-time code            | Passwordless sign-in and registration, verification, recovery                                                    |
| Profile traits           | Registration (including two-step registration) and settings                                                      |
| Identifier-first sign-in | Sign-in that asks for the identifier first                                                                       |
| Authenticator app (TOTP) | Linking and unlinking in settings, second factor at sign-in                                                      |
| Backup codes             | Creating, confirming, and showing them in settings, second factor at sign-in                                     |
| Device authentication    | Second factor with a device key, passwordless sign-in and second factor with a PIN, PIN reset, device management |

Biometric device keys use the same calls. The end-to-end tests run on emulators
without biometrics, so they do not cover them yet.

It does not complete social sign-in (OpenID Connect), SAML, passkeys, security
keys (WebAuthn), captchas, or magic links. When your project enables one of
them, its fields and buttons still arrive in flows, so hide them (see
[Signing in](#signing-in)). Submitting social sign-in throws
`OryClientException.Server` with the error ID
`OryErrorId.BrowserLocationChangeRequired`.

A project that protects sign-in, registration, recovery or verification with a
captcha cannot be used natively: Ory rejects every submit without a solved
challenge, and OryClient cannot show one. `flow.requiresCaptcha` reports it
before the user fills in the form, and a submit throws
`OryClientException.CaptchaRequired`.

## Installation

The library is on Maven Central. Make sure your build resolves from it, for
example in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

Then add the dependency to your app module's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("sh.ory:ory-android:0.1.0")
}
```

Name one version, not a range such as `0.1.+`. Gradle picks a higher version
only when another dependency asks for it. If Renovate or Dependabot updates your
dependencies, do not merge minor updates automatically, because they can break
your build. Libraries compiled against `OryClient` must be rebuilt for each
minor version. See [Compatibility and stability](#compatibility-and-stability).

The package is `sh.ory.oryclient`; the client type is `OryClient`. OkHttp and
AndroidX Fragment come with it, because they are part of its public API.

Device authentication relies on the key attestation of the Android Keystore,
which Ory verifies at enrollment. To bind device keys to your app, add the
SHA-256 digest of your app's signing certificate, as hex without colons, to your
Ory project's `selfservice.methods.deviceauthn.config.android_app_ids`. With
Play App Signing, use the certificate of Google's app signing key, not of your
upload key. Sign-in, registration, and verification do not need this.

## Getting started

Create one client and share it, for example from your `Application` or your
dependency injection setup:

```kotlin
import sh.ory.oryclient.OryClient
import sh.ory.oryclient.OryClientConfiguration

val ory = OryClient(
    OryClientConfiguration(applicationContext, "https://your-slug.projects.oryapis.com"),
)
```

By default the session token is stored encrypted: an AES-GCM key in the Android
Keystore, the ciphertext in app-private storage. Both are scoped to the project
URL, so the user stays signed in across launches, and clients for different Ory
projects keep separate sessions.

Optional settings go in a trailing block, for example a shared `OkHttpClient`:

```kotlin
val configuration = OryClientConfiguration(applicationContext, projectUrl) {
    okHttpClient = appOkHttpClient
}
```

To store the token somewhere else, pass your own `OrySessionStorage` to
`OryClientConfiguration(projectUrl, sessionStorage)`. That constructor takes no
context, so set `context` in the options block to keep device authentication
available.

## Signing in

Ory decides which fields a sign-in needs, so you render what the flow gives you
rather than hardcoding a form:

```kotlin
val flow = ory.createLoginFlow()

// `flow.nodes` is what to render; `flow.actions` are the buttons.
val values = flow.makeValues()
    .with(OryFieldName.Identifier, email)
    .with(OryFieldName.Password, password)

val action = flow.actions(OryNodeGroup.Password).first()

when (val result = ory.submitLoginFlow(flow, values, action)) {
    is OryFlowResult.Success -> {
        // Signed in. The token is already stored. `verification` and
        // `secondFactorEnrollment` name a step the project asks for next, if any.
        println(result.value.session.identity?.id)
    }
    is OryFlowResult.Pending -> {
        // Not done: render `result.flow` again. It carries the validation
        // messages, or the next step.
        render(result.flow, result.flow.makeValues(keeping = values))
    }
}
```

A wrong identifier or password does not throw. The submit returns `Pending` with
the message `OryUiMessageId.InvalidCredentials` (4000006) in
`result.flow.messages`, so the user can correct the form. Compare message IDs
with the constants on `OryUiMessageId`, or with a number for an ID that has no
constant: `message.id == OryUiMessageId(4000003)`.

`OryFormValues` is immutable: `with` returns a copy. Keep the current values in
your UI state and replace them as the user types. `makeValues(keeping = …)`
carries what the user typed into the next step, except passwords and codes.

When the project signs in verified addresses only, a correct password for an
unverified address throws `OryClientException.AddressVerificationRequired` with
the verification flow the server already started. Open it with
`getVerificationFlow(e.verification.flowId)`, then let the user sign in again.

When the project offers several methods — for example a password and a one-time
code — `flow.availableMethods` lists them. Show one at a time: render every node
and action whose group is the chosen method or is not in `availableMethods`. The
second part keeps shared and step-navigation controls, such as the identifier
and the Continue button of an identifier-first step, which belong to no method.

Hide the methods OryClient does not complete. Device authentication has its own
methods, such as `loginWithDevice(pin = …)`, so its fields do not belong in the
form either:

```kotlin
val hidden = setOf(
    OryNodeGroup.Oidc, OryNodeGroup.Saml, OryNodeGroup.Passkey, OryNodeGroup.Webauthn,
    OryNodeGroup.Captcha, OryNodeGroup.Link, OryNodeGroup.DeviceAuthn,
)
val methods = flow.availableMethods.filter { it !in hidden }
val chosenMethod = methods.firstOrNull() // or the one picked in your method picker
fun isShown(group: OryNodeGroup) = group !in hidden && (group !in methods || group == chosenMethod)
val fields = flow.nodes.filter { isShown(it.group) }
val buttons = flow.actions.filter { isShown(it.group) }
```

`createRegistrationFlow()` and `submitRegistrationFlow(flow, values, action)`
work the same way, as do the verification, recovery, and settings flow methods.
Recovery signs the user in and returns the settings flow for a new password in
`result.value.settings`; open it with `getSettingsFlow(settings.flowId)`. The
project must enable the `use_continue_with_transitions` feature flag for
recovery.

Reading and ending the session:

```kotlin
val session = ory.currentSession() // throws NotAuthenticated when signed out
ory.logout()                       // revokes server-side, then clears local state
```

### Observing the authentication state

`authenticationState` is a `Flow` of `OryAuthenticationState`: first the
current state, then every change. It changes whenever the client stores or
clears the token, so an app can return to sign-in from anywhere and pick its
first screen on launch without polling:

```kotlin
viewModelScope.launch {
    ory.authenticationState.collect { state ->
        when (state) {
            OryAuthenticationState.SignedOut -> route = Route.SignIn
            is OryAuthenticationState.SignedIn ->
                if (route == Route.Launch) route = routeForStoredSession()
        }
    }
}
```

- The first value comes from the stored token, so nothing is sent before that
  read. A read that fails counts as `SignedOut`.
- Only changes are sent, and a slow collector gets the latest state. A step-up
  that replaces the token sends nothing.
- `SignedIn` means a token is stored, not that the journey is complete:
  recovery stores the token before the new password is set. Let the journey's
  result decide when to show the app, and use `SignedIn` to pick the first
  screen on launch.
- `SignedIn.pendingStep` is the second factor or the enrollment the client
  learned is still required, and `SignedIn.isDevicePinLocked` whether this
  device's PIN key is locked, as of the last `enrolledDevices()` call.
- `currentAuthenticationState()` reads the latest value once, for example right
  after a sign-in returns.
- To hold it in a `StateFlow`, convert it in a scope you own:
  `ory.authenticationState.stateIn(viewModelScope, SharingStarted.Eagerly, null)`.

## Device authentication

Enroll once from a signed-in session, then sign in on that device without a
password.

```kotlin
// Check what this device can do before offering it.
if (OryDeviceAuthenticationMethod.Pin in ory.availableDeviceAuthenticationMethods) {
    ory.enrollDevice(Build.MODEL, OryDeviceProtection.Pin(chosenPin))
}

// On later launches:
val enrollment = ory.deviceEnrollment() as? OryDeviceEnrollmentState.Enrolled
when (enrollment?.userVerification) {
    OryDeviceUserVerification.Pin -> ory.loginWithDevice(pin = enteredPin)
    OryDeviceUserVerification.Platform -> ory.loginWithDevice(activity) // Shows the biometric prompt.
    else -> showPasswordSignIn()
}
```

`OryDeviceUserVerification` is a value class, not an enum, because Ory can add
values. A `when` over it needs an `else` branch.

The protection you enroll with decides what the device can do. The enrolled key
decides how each call verifies the user, so the same two calls cover every
protection:

| Protection at enrollment         | Step up to AAL2                     | Passwordless sign-in         |
| -------------------------------- | ----------------------------------- | ---------------------------- |
| `OryDeviceProtection.None`       | `authenticateWithDevice()`          | Not available                |
| `OryDeviceProtection.Pin(pin)`   | `authenticateWithDevice(pin = pin)` | `loginWithDevice(pin = pin)` |
| `OryDeviceProtection.Biometrics` | `authenticateWithDevice(activity)`  | `loginWithDevice(activity)`  |

Passwordless sign-in needs the project's `first_factor` setting for device keys.
Offer it only when a login flow's `firstFactorDeviceMethods` contains the method
of the key this device holds.

Biometric calls take the `FragmentActivity` that hosts the system prompt. On
Android 8 and on some Android 9 devices the prompt is an AppCompat dialog, so
the activity's theme must descend from `Theme.AppCompat`. A biometric key is
bound to the fingerprints and faces enrolled on the device. When the user adds
one later, the next biometric call throws
`OryClientException.DeviceAuthentication.BiometricsChanged` and removes the key
from the device: sign the user in another way and offer enrollment again.

The PIN never leaves the device and is never sent to Ory. Ory issues a secret
for the key once, the client keeps it on the device protected by the PIN, and
every signature also proves the PIN. **The server is the only thing that can
tell you a PIN is wrong**, and it counts failed attempts — after the project's
limit the key locks. Recover with `resetDevicePIN(newPin)`, which proves the
device by its key rather than by the old PIN. Deriving a key from the PIN takes
about a second, so show progress.

`OryClient` checks every new PIN against a PIN policy before `enrollDevice` and
`resetDevicePIN`, and throws `OryClientException.PinPolicyViolation` for a PIN
that breaks it. The default policy, `OryPinPolicy.Default`, accepts 4 to 32
characters and rejects a PIN that repeats one character (`1111`) or is a run of
consecutive digits (`1234`, `9876`). Pass your own policy in the configuration's
options block. It replaces the default, so call `OryPinPolicy.Default` inside it
to keep the default rules:

```kotlin
val sixDigits = OryPinPolicy { pin ->
    OryPinPolicy.Default.violation(pin) ?: when {
        pin.length < 6 -> OryPinPolicy.Violation.TooShort(minimumLength = 6)
        pin.length > 6 -> OryPinPolicy.Violation.TooLong(maximumLength = 6)
        !pin.all(Char::isDigit) -> OryPinPolicy.Violation.Custom(getString(R.string.pin_digits_only))
        else -> null
    }
}
val ory = OryClient(OryClientConfiguration(applicationContext, projectUrl) { pinPolicy = sixDigits })
```

Call `ory.pinPolicy.violation(pin)` while the user types to show the problem
before calling `OryClient`.

### Managing devices

An account can hold several enrolled devices, so give users a way to see and
revoke them — a lost phone should not stay able to sign in, and an account is
capped at 30 enrolled keys.

```kotlin
ory.enrolledDevices().forEach { device ->
    println(device.name + if (device.isCurrentDevice) " (this device)" else "")
}

ory.removeDevice(lostPhone)   // revoke another device
ory.removeDevice()            // revoke this one
```

When another account signs in on the device, `deviceEnrollment(session)` reports
`OryDeviceEnrollmentState.EnrolledForAnotherAccount`. Call `forgetDevice()` to
drop the key from this device, after asking the user, so the new account can
enroll.

## Handling errors

Failures from Ory, the network, session storage, and device authentication throw
a subclass of `OryClientException`. Catch the cases you can act on, and always
keep a fallback — new subclasses are added as Ory grows new conditions:

```kotlin
try {
    ory.enrollDevice(deviceName, OryDeviceProtection.Pin(pin))
} catch (e: OryClientException.SecondFactorRequired) {
    // Valid session, but this change needs a second factor first. Start one with
    // createLoginFlow(OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 }).
} catch (e: OryClientException.ReauthenticationRequired) {
    // Still signed in, but the session is too old for a privileged change. Ask again with
    // createLoginFlow(OryLoginFlowOptions { refresh = true }).
} catch (e: OryClientException.FlowExpired) {
    // Flows are short-lived. Show the flow that continues this one:
    // continueExpiredLoginFlow(e.replacementFlowId, options).
} catch (e: OryClientException.Server) {
    // Anything else the server said. `e.errorId` is the stable discriminator,
    // `e.messages` is user-facing text you can show as-is.
    show(e.messages.map { it.localizedText(context) })
} catch (e: OryClientException) {
    showGenericError()
}
```

A `when` over an `OryClientException` needs an `else` branch for the same
reason. Show users `e.localizedDescription(context)`: a sentence in the app's
language. `e.message` stays English, for logs. Device authentication errors are
grouped under `OryClientException.DeviceAuthentication`, for example
`DeviceAuthentication.Cancelled`. Validation feedback is not an exception: it
comes back as `OryFlowResult.Pending`. Cancelling the coroutine that awaits a
call throws `CancellationException` as usual, so rethrow it when you catch
`Exception`.

An invalid argument throws `IllegalArgumentException` instead, for example a
project URL that is not an http(s) URL, or a biometric device call without an
`activity`. These are programming errors to fix, not conditions to catch. Quick
Documentation in Android Studio documents every case, including which methods
throw it.

## Localization

The library speaks your app's language. Exception descriptions
(`OryClientException.localizedDescription(context)`), the default biometric
prompt texts, and every message Ory sends (`OryUiMessage.localizedText(context)`:
validation errors, hints, field labels and link labels) come translated into the
83 languages that Ory Elements ships, as string resources of the library. You do
not need to translate them yourself.

```kotlin
Text(message.localizedText(LocalContext.current))
Text(field.label?.localizedText(LocalContext.current) ?: field.name.wireName)
errorText = exception.localizedDescription(context)
```

Pass a context whose resources follow the app's language, such as the activity
or Compose's `LocalContext.current`. `localizedText` fills in the message's
context: dates and numbers for the locale, lists joined for the language, and
field names such as "password" translated. For a message the library has no
translation for, for example one added by a newer Ory version, it returns
`text`, the English text as Ory sent it.

Android picks the resources by the app's locale, like for any library. A library
that ships more languages than your app would show its texts in a device
language your app does not support. List your app's languages in its Gradle
build, so the build drops the library's other translations:

```kotlin
android {
    androidResources {
        localeFilters += listOf("en", "de", "pl")
    }
}
```

Use the same list for the per-app language setting
(`androidResources.generateLocaleConfig`) when your app offers one.

To change a text, define a string resource with the same name in your app, for
example `ory_error_session_expired` in `res/values/strings.xml` and its
translations. The library's resources are named `ory_*`; Ory messages are
`ory_message_<id>`. Their values are ICU MessageFormat patterns: keep the
`{arguments}` and plural syntax. To use your own wording for one message in
code instead, match its `id` and build the text from its `context`.

To use your own biometric prompt texts, set `biometricPromptTitle` and
`biometricPromptCancelLabel` in `OryClientConfiguration`'s options.

## Testing

Depend on `OryClientApi`, or only the slice a screen uses, such as
`OryLoginFlow` or `OrySessionManagement`, and pass a fake in tests:

```kotlin
class ProfileViewModel(private val ory: OrySessionManagement) : ViewModel()

val signedOut = object : OrySessionManagement {
    override suspend fun currentSession(): OrySession = throw OryClientException.SessionExpired()
    override suspend fun logout() = Unit
}
val viewModel = ProfileViewModel(signedOut)
```

Some methods have a default body that throws `NotImplementedError`. Override the
ones your test calls. A minor release may add a method without a default body,
and your fake must then implement it. Models such as `OryFlow` and
`OryEnrolledDevice` have public constructors for tests and previews, for example
`OryFlow(id = "flow-1", kind = OryFlowKind.LOGIN)`. `InMemorySessionStorage`
replaces the Keystore-backed storage, so tests never touch the real Keystore.

## Example app

`examples/oryclientexample` is a small Jetpack Compose app covering sign-in,
registration, verification, recovery, settings, PIN and biometric enrollment,
passwordless sign-in, and second-factor step-up.

1. Set your Ory project's public API URL in the `oryProjectUrl` Gradle property.
   Add it to `~/.gradle/gradle.properties` so Android Studio picks it up:

   ```properties
   oryProjectUrl=https://your-slug.projects.oryapis.com
   ```

   Or pass it on the command line:
   `./gradlew :examples:oryclientexample:installDebug -PoryProjectUrl=https://your-slug.projects.oryapis.com`.
   Without it, the app uses a placeholder URL.

2. Open this directory in Android Studio and run the `examples.oryclientexample`
   configuration.
3. To try device authentication, enable the `deviceauthn` method in that
   project. Sign in or register before enrolling a device. Passwordless device
   sign-in also needs the `first_factor` setting.

The emulator's Keystore is not hardware-backed, so Ory accepts its keys only
when the project enables relaxed attestation
(`selfservice.methods.deviceauthn.config.insecure_allow_relaxed_attestation`).
Ory Network permits this setting only on development projects. A physical device
with a hardware-backed Keystore enrolls without it. If the project lists
`android_app_ids`, add the digest of the certificate that signs your build;
debug builds are signed with your local debug keystore. Devices whose factory
attestation certificates expired, typically made before 2021, enroll only when
the project sets `android_allow_expired_factory_certificates`.

## Compatibility and stability

`OryClient` is in alpha.

- **Versions.** Versions are `MAJOR.MINOR.PATCH`, and the same rules apply
  before and after 1.0. A **patch** (`1.0.0` to `1.0.1`) contains only fixes and
  is safe to take automatically. A **minor** release (`1.0` to `1.1`) adds
  features and may change or remove public API, so your code may need changes:
  read the [changelog](CHANGELOG.md) first. A **major** release needs a
  migration.
- **Backend.** `OryClient` works with Ory Network and with self-hosted Ory
  Kratos from the Ory Enterprise License (OEL). Each release passes its
  end-to-end tests against the OEL Kratos build from the same source commit.
  With OEL, run a recent Kratos version. Device authentication is not available
  in open-source Ory Kratos.
- **Support for older releases.** Fixes ship in new releases only, so update to
  the latest version. Every request carries an `Ory-Client` header with the
  library and Android versions, for example
  `ory-client-kotlin/0.1.0 (Android 16)`, so Ory can see which versions are
  still in use. A backend change that breaks an older release is announced in
  the changelog first.

## Privacy

By default, requests to your project carry an `Ory-Client-Installation-Id`
header: a random UUID created on first use and kept in `noBackupFilesDir`, which Auto
Backup never copies. It tells Ory whether a request comes from a new install and
holds nothing about the user or the device. Read it with
`OryInstallationId.current(context)`. Declare it as "Device or other IDs" in
your app's Data safety form, or turn it off:

```kotlin
val configuration = OryClientConfiguration(context, projectUrl) {
    sendsInstallationId = false
}
```

## Building and testing

This section is for working on the library itself. You need JDK 17 or newer to
run Gradle; the Gradle toolchain resolver downloads a matching JDK for
compilation. Use Android Studio for the example app.

| Module                       | Purpose                                            |
| ---------------------------- | -------------------------------------------------- |
| `:ory`                       | The library (`sh.ory.oryclient`).                  |
| `:examples:oryclientexample` | Jetpack Compose example app consuming the library. |

```sh
./gradlew build
```

runs lint, unit tests, the public API check, and assembles the library and the
example app (the release build runs R8). To run only the library's unit tests:

```sh
./gradlew :ory:test
```

The public API is recorded in `ory/api/ory.api`. When you change it on purpose,
update the file and commit it with the change:

```sh
./gradlew :ory:apiDump
```

## License

Apache 2.0. See [LICENSE](LICENSE).
