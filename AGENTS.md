# OryClient for Android: guide for AI agents

This guide is for AI coding agents that add Ory to an Android app with this
library: sign-in, registration, verification, account recovery, account
settings, and device authentication. It gives the rules, the call for each task,
and the mistakes to avoid. The [README](README.md) explains each topic in full,
and Quick Documentation in Android Studio documents every public symbol and the
exceptions it throws.

This library is not the generated Ory REST SDK `sh.ory:ory-client`, which is for
server-side JVM code. Do not add that SDK to the app. Use the types in this
guide and in Quick Documentation, and do not call Ory endpoints yourself. The
library is Kotlin-only: Java cannot call its `suspend` functions and value
classes.

## Rules

- `OryClient` has no UI. Build each Ory screen from the flow the client returns.
  The Ory project decides which fields a flow has, so never hardcode a form.
- Create one `OryClient` per Ory project, for example in your `Application` or
  your dependency injection setup, and share it. Let view models depend on
  `OryClientApi`, or on the one interface they use, such as `OryLoginFlow`, so
  tests can pass a fake.
- Never read, store, or send the session token. Each sign-in stores it,
  encrypted with an Android Keystore key by default, and `logout()` removes it.
- Offer only the methods in [Supported methods](README.md#supported-methods).
  Hide the fields and buttons of the others.
- Show users `localizedText(context)` of an `OryUiMessage` and
  `localizedDescription(context)` of an exception. Both are in the app's
  language; `OryUiMessage.text` and the exception's `message` are English.
- A wrong password or code does not throw. The submit returns
  `OryFlowResult.Pending` with the reason in the flow's messages.
- A `when` over an `OryClientException` or over a value class, such as
  `OryNodeGroup` or `OryDeviceUserVerification`, needs an `else` branch. Minor
  releases add subclasses and values.
- Call the client from a coroutine, for example in `viewModelScope`. When you
  catch `Exception`, rethrow `CancellationException`.
- Some features need a setting in the Ory project, named in their section below.
  Tell the developer to turn it on; the client cannot.

## Add the library

Resolve dependencies from Maven Central, then add the library to the app module,
as [Installation](README.md#installation) shows:

```kotlin
dependencies {
    implementation("sh.ory:ory-android:0.2.0")
}
```

Name one version, not a range such as `0.2.+`, because a minor release can
change the public API. The package is `sh.ory.oryclient`.

## Configure the client

```kotlin
import sh.ory.oryclient.OryClient
import sh.ory.oryclient.OryClientConfiguration

val ory = OryClient(
    OryClientConfiguration(applicationContext, "https://your-slug.projects.oryapis.com"),
)
```

Optional settings go in the trailing block of `OryClientConfiguration`. Set one
only when the app needs it:

| Setting                                                                         | Use it to                                                             |
| ------------------------------------------------------------------------------- | --------------------------------------------------------------------- |
| `okHttpClient`                                                                  | Share the app's `OkHttpClient`, or set timeouts, a proxy or pins      |
| `pinPolicy`                                                                     | Set the rules a new device PIN must follow                            |
| `biometricPromptTitle`, `biometricPromptSubtitle`, `biometricPromptCancelLabel` | Replace the texts of the biometric prompt                             |
| `sendsInstallationId`                                                           | Turn off the installation ID header, see [Privacy](README.md#privacy) |
| `context`                                                                       | Keep device authentication with your own session storage              |

Give an `OkHttpClient` that you pass a `readTimeout` above 30 seconds, because a
submit can wait that long for web hooks and the default of OkHttp is 10. Do not
add an interceptor or event listener that logs: it sees passwords, codes and the
session token. Do not pin certificates unless the developer asks for it. Then use
`CertificatePinner`, as [Timeouts and certificate
pinning](README.md#timeouts-and-certificate-pinning) shows, and never invent a
pin.

To keep the token somewhere else, pass your own `OrySessionStorage`:
`OryClientConfiguration(projectUrl, sessionStorage) { context = applicationContext }`.

The project URL must use `https`. `http` works only for `localhost`,
`127.0.0.1`, `[::1]` and `10.0.2.2`, the emulator's address of its computer.

An invalid argument, such as any other project URL, throws
`IllegalArgumentException`. Fix the code; do not catch it.

## Find the call

| Task                                            | Call                                                                                 |
| ----------------------------------------------- | ------------------------------------------------------------------------------------ |
| Sign in                                         | `createLoginFlow()`, `submitLoginFlow(flow, values, action)`                         |
| Ask for the second factor                       | `createLoginFlow(OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 })` |
| Confirm the user before a privileged change     | `createLoginFlow(OryLoginFlowOptions { refresh = true })`                            |
| Create an account                               | `createRegistrationFlow()`, `submitRegistrationFlow(flow, values, action)`           |
| Verify an email address or phone number         | `createVerificationFlow()`, `submitVerificationFlow(flow, values, action)`           |
| Recover an account                              | `createRecoveryFlow()`, `submitRecoveryFlow(flow, values, action)`                   |
| Change the password, profile, or second factors | `createSettingsFlow()`, `submitSettingsFlow(flow, values, action)`                   |
| Open a flow by its ID                           | `getLoginFlow(id)`, `getVerificationFlow(id)`, `getSettingsFlow(id)`, …              |
| Replace an expired flow                         | `continueExpiredLoginFlow(replacementFlowId, options)`, and one for each flow        |
| Read the session                                | `currentSession()`                                                                   |
| Sign out                                        | `logout()`                                                                           |
| Follow whether the user is signed in            | `authenticationState`, `currentAuthenticationState()`                                |
| Use a device key                                | See [Device authentication](#device-authentication)                                  |

A settings flow, a second-factor login, and a login with `refresh = true` need a
signed-in user.

## Run a flow

Every flow is the same loop:

1. Create the flow. When `flow.requiresCaptcha` is `true`, tell the user that
   this flow is not available in the app: Ory rejects every submit without a
   solved captcha.
2. Render it (see [Render a flow](#render-a-flow)) and keep `flow.makeValues()`
   in your UI state.
3. Submit the values with the action (button) the user pressed.
4. On `OryFlowResult.Pending`, render `result.flow`. It holds the next step, or
   the same step with validation messages.
   `result.flow.makeValues(keeping = values)` keeps what the user typed, except
   passwords and codes.
5. On `OryFlowResult.Success`, check `result.value` for a next step (see
   [After a flow succeeds](#after-a-flow-succeeds)).

```kotlin
// OryFormValues is immutable: `with` returns a copy.
values = values.with(field, text)
values = values.with(OryFieldName.Identifier, email)

when (val result = ory.submitLoginFlow(flow, values, action)) {
    is OryFlowResult.Success -> route(after = result.value)
    is OryFlowResult.Pending -> {
        values = result.flow.makeValues(keeping = values)
        flow = result.flow
    }
}
```

Hidden fields, such as the CSRF token, are not in `nodes` or in the values. The
client sends them.

## Render a flow

- `flow.nodes` are the visible nodes in display order, and `flow.actions` are
  the buttons. Pass the pressed one as `action`.
- `node.content` is a sealed interface, so a `when` over it can be exhaustive:
  - `is OryNodeContent.Input`: a field, `content.field`. Read `field.kind`
    (`Text`, `Email`, `Password`, `Checkbox`, …),
    `field.label?.localizedText(context)`, `field.isRequired`, and
    `field.autocomplete` for the content type. Read its value with
    `values[field]` and replace it with `values = values.with(field, text)`.
    For a one-time code, `field.maxLength` is the length of the code. Show a
    number keyboard when `field.inputMode` is `null` or
    `OryInputField.InputMode.Numeric`, and `KeyboardType.Ascii` for any other
    value, because the code can have letters.
  - `is OryNodeContent.Text`: text to show, `content.message`, such as the key
    of an authenticator app.
  - `is OryNodeContent.Image`: an image at `content.url`, such as the QR code of
    an authenticator app.
  - `is OryNodeContent.Link`: a link, `content.label` and `content.url`.
- Show `flow.messages` above the form and `node.messages` next to their field.
  Style them by `message.kind` (`Error`, `Info`, `Success`).
- Pass a context whose resources follow the app's language, such as the activity
  or `LocalContext.current`. List the app's languages in `localeFilters`, see
  [Localization](README.md#localization).
- Recognize a message by `message.id`, never by its text:
  `message.id == OryUiMessageId.InvalidCredentials`, or a number for an ID
  without a constant, such as `message.id == OryUiMessageId(4000003)`.
- When `availableMethods` lists more than one method, let the user pick one, and
  preselect `flow.activeMethod`. Show each node and action whose group is the
  chosen method or is not a method at all. Hide the methods the client does not
  complete, and device authentication, which has its own calls:

```kotlin
val hidden = setOf(
    OryNodeGroup.Oidc, OryNodeGroup.Saml, OryNodeGroup.Passkey, OryNodeGroup.Webauthn,
    OryNodeGroup.Captcha, OryNodeGroup.Link, OryNodeGroup.DeviceAuthn,
)
val methods = flow.availableMethods.filter { it !in hidden }
// Keep the user's choice in UI state keyed by `flow.id`. It is null before a choice.
val chosen = picked?.takeIf { it in methods }
    ?: methods.firstOrNull { it == flow.activeMethod } ?: methods.firstOrNull()
fun isShown(group: OryNodeGroup) = group !in hidden && (group !in methods || group == chosen)
val fields = flow.nodes.filter { isShown(it.group) }
val buttons = flow.actions.filter { isShown(it.group) }
```

`OryFlow` also names the buttons and data of common steps. Quick Documentation
on each one explains the step:

- `submittedIdentifier`: the second step of an identifier-first sign-in.
- `previousStepAction`: back to the profile step of a two-step registration.
- `resendCodeAction`: send a new one-time code.
- `totpSetup` and `totpUnlinkAction`: link or unlink an authenticator app in
  settings.
- `lookupSecrets`, `lookupSecretRegenerateAction`, `lookupSecretConfirmAction`,
  `lookupSecretRevealAction`, and `lookupSecretDisableAction`: backup codes in
  settings.

## After a flow succeeds

When a result carries a session, its token is already stored. Check the result
before you show the app:

| Result                  | Property                 | Next step                                                          |
| ----------------------- | ------------------------ | ------------------------------------------------------------------ |
| `OryLoginResult`        | `secondFactorEnrollment` | A settings flow to set up the second factor that is required       |
| `OryLoginResult`        | `verification`           | A verification flow. The user is already signed in.                |
| `OryRegistrationResult` | `session`                | `null` when the project does not sign the user in                  |
| `OryRegistrationResult` | `verification`           | A verification flow to show first. It can come with a `session`.   |
| `OryRecoveryResult`     | `settings`               | A settings flow to set a new password                              |
| `OrySettingsResult`     | `verification`           | A verification flow for a changed address                          |
| `OrySettingsResult`     | `changedMethod`          | The section that changed. After recovery, `Password` completes it. |

Open the flow of an `OrySettingsHandle` with `getSettingsFlow(handle.flowId)`,
and the flow of an `OryVerificationHandle` with
`getVerificationFlow(handle.flowId)`.

Recovery and `secondFactorEnrollment` need the `use_continue_with_transitions`
feature flag in the project. The recovery session has one factor: when the
account has a second factor, `getSettingsFlow(id)` can throw
`SecondFactorRequired` until the user completes a second-factor login.

## Sessions

- `currentSession()` returns the `OrySession`, or throws `NotAuthenticated` when
  no token is stored and `SessionExpired` when Ory rejects it.
- `logout()` ends the session on the server and removes the token. When the
  server cannot be reached or the token cannot be read, it still removes the
  token, then throws.
- `authenticationState` is a `Flow<OryAuthenticationState>`: the current state,
  then every change. The first value can be `SignedOut`, so collect it where a
  session is needed, such as the app's signed-in screens, not on sign-in,
  registration, or recovery screens:

```kotlin
viewModelScope.launch {
    ory.authenticationState.collect { state ->
        if (state == OryAuthenticationState.SignedOut) route = Route.SignIn
    }
}
```

- `OryAuthenticationState.SignedIn` means that a token is stored, not that the
  sign-in is complete. Its `pendingStep` is `OryPendingStep.SecondFactor` or
  `OryPendingStep.SecondFactorEnrollment` while a step is missing, and
  `isDevicePinLocked` tells whether this device's PIN key was locked at the last
  `enrolledDevices()` call. Call `currentAuthenticationState()` once after a
  sign-in to decide the next screen.

## Handle errors

Calls throw a subclass of `OryClientException`, or `CancellationException` when
the coroutine is cancelled. See [Handling errors](README.md#handling-errors).

| Exception                                  | What to do                                                                                     |
| ------------------------------------------ | ---------------------------------------------------------------------------------------------- |
| `NotAuthenticated`, `SessionExpired`       | Show sign-in.                                                                                  |
| `SecondFactorRequired`                     | Keep the session. Ask for the second factor with a login flow or a device key.                 |
| `SecondFactorEnrollmentRequired`           | Let the user set up a second factor in a settings flow.                                        |
| `ReauthenticationRequired`                 | Run a login with `refresh = true`, then retry the change.                                      |
| `AddressVerificationRequired`              | Open `getVerificationFlow(e.verification.flowId)`, then let the user sign in again.            |
| `FlowExpired`                              | Show `continueExpired…Flow(e.replacementFlowId, options)` with `makeValues(keeping = values)`. |
| `CaptchaRequired`                          | The flow cannot be used in the app. Check `flow.requiresCaptcha` before rendering.             |
| `RateLimited`                              | Wait before you retry, at least `e.retryAfterSeconds` seconds when it is set.                  |
| `PinPolicyViolation`                       | Show `e.violation` and ask for another PIN.                                                    |
| `DeviceAuthentication`                     | See [Device authentication](#device-authentication).                                           |
| `Server`                                   | Show `e.messages` with `localizedText(context)`. Match `e.errorId` against `OryErrorId`.       |
| `Network`, `UnexpectedResponse`, `Storage` | Show `e.localizedDescription(context)` and let the user retry.                                 |

A `Server` exception with `errorId == OryErrorId.BrowserLocationChangeRequired`
means that the user pressed a method the client does not complete, such as
social sign-in. Hide those methods.

## Device authentication

A user who is signed in enrolls this device once. Later the device signs the
user in without a password, or provides the second factor. See
[Device authentication](README.md#device-authentication).

| Task                                 | Call                                                                                            |
| ------------------------------------ | ----------------------------------------------------------------------------------------------- |
| Check what the device supports       | `isDeviceAuthenticationAvailable`, `availableDeviceAuthenticationMethods`                       |
| Enroll                               | `enrollDevice(name, protection, activity)`                                                      |
| Read this device's key               | `deviceEnrollment()`: `NotEnrolled` or `Enrolled`                                               |
| Sign in without a password           | `loginWithDevice(pin = pin)` for a PIN key, `loginWithDevice(activity)` for a biometric key     |
| Provide the second factor            | `authenticateWithDevice(pin = pin)` for a PIN key, `authenticateWithDevice(activity)` otherwise |
| List and revoke devices              | `enrolledDevices()`, `removeDevice(device, activity)`, `removeDevice(activity)`                 |
| Remove the key from this device only | `forgetDevice()`                                                                                |
| Set a new PIN for a locked key       | `resetDevicePIN(newPin)`                                                                        |

- The `protection` of `enrollDevice` is `OryDeviceProtection.None`,
  `OryDeviceProtection.Pin(pin)`, or `OryDeviceProtection.Biometrics`. The call
  also raises the session to AAL2 and returns it. Do not call
  `authenticateWithDevice` after it. When it throws
  `DeviceAuthentication.StepUpAfterEnrollmentFailed`, read `deviceEnrollment()`.
  When it returns `Enrolled`, retry only `authenticateWithDevice` and do not
  enroll again. When it returns `NotEnrolled`, the step-up removed a key that
  cannot be used: enroll again.
- Biometric calls take the `FragmentActivity` that hosts the system prompt, and
  its theme must descend from `Theme.AppCompat`. A biometric call without an
  `activity` throws `IllegalArgumentException`.
- Offer sign-in without a password only when a login flow's
  `firstFactorDeviceMethods` contains the method of this device's key:
  `OryDeviceAuthenticationMethod.Pin` for a PIN key,
  `OryDeviceAuthenticationMethod.Biometric` for a biometric key. `loginWithDevice`
  checks its own flow's list too and throws
  `DeviceAuthentication.FirstFactorNotAllowed` before any prompt.
- `Enrolled.userVerification` is a value class: `Pin`, `Platform` (biometrics),
  or `None`. A `when` over it needs an `else` branch.
- Check a new PIN with `ory.pinPolicy.violation(pin)` while the user types.
  Deriving a key from a PIN takes about a second, so show progress.
- Only Ory can tell that a PIN is wrong: the call throws
  `DeviceAuthentication.InvalidPin`. After too many attempts Ory locks the key.
  Let the user sign in another way, then set a new PIN with
  `resetDevicePIN(newPin)`.
- `DeviceAuthentication.Cancelled` means that the user closed the biometric
  prompt. Let them try again.
- `DeviceAuthentication.BiometricsChanged` removes the key from this device.
  Sign the user in another way and offer enrollment again.
- A step-up throws `DeviceAuthentication.KeyNotRegistered` when the signed-in
  account does not have this device's key and
  `DeviceAuthentication.ReenrollmentRequired` when Ory no longer accepts it.
  Offer another second factor, then call `enrolledDevices()` and read
  `deviceEnrollment()` to decide whether to offer enrollment. Do not call
  `forgetDevice()` for these errors: the key may belong to another account.
- `enrolledDevices()` removes this device's key when the account no longer lists
  it. Read `deviceEnrollment()` after `enrolledDevices()`, not before. Signed
  out, a removed PIN key fails like a wrong PIN with
  `DeviceAuthentication.InvalidPin`.
- When `deviceEnrollment(session)` returns `EnrolledForAnotherAccount`, ask the
  user, then call `forgetDevice()` so that the new account can enroll.
- The project must enable the `deviceauthn` method. Sign-in without a password
  also needs its `first_factor` setting. To bind keys to the app, add the
  SHA-256 digest of the app's signing certificate to `android_app_ids`. The
  emulator needs a development project with relaxed attestation. See
  [Example app](README.md#example-app).

## Testing

```kotlin
class ProfileViewModel(private val ory: OrySessionManagement) : ViewModel()

val signedOut = object : OrySessionManagement {
    override suspend fun currentSession(): OrySession = throw OryClientException.SessionExpired()
    override suspend fun logout() = Unit
}
val viewModel = ProfileViewModel(signedOut)
```

- The library ships no stub. Implement the interface the code under test uses,
  such as `OryLoginFlow` or `OrySessionManagement`, as a fake.
- Some interface methods have a default body that throws `NotImplementedError`.
  Override the ones your test calls.
- Build flows and results for tests and previews with their public constructors,
  for example
  `OryFlow(id = "flow-1", kind = OryFlowKind.LOGIN, nodes = nodes, actions = actions)`.
- To test with a real `OryClient` without the Keystore, pass
  `InMemorySessionStorage()` as the `sessionStorage` of
  `OryClientConfiguration(projectUrl, sessionStorage)`. Never use it in the app.

## Before you finish

- [ ] No Ory field or button is hardcoded; every screen renders a flow.
- [ ] Unsupported methods and `OryNodeGroup.DeviceAuthn` nodes are hidden.
- [ ] `Pending` re-renders the flow with its messages.
- [ ] Each result is checked for a next step before the app shows its content.
- [ ] Every `when` over an `OryClientException` or a value class has an `else`
      branch, and `CancellationException` is rethrown.
- [ ] Users see `localizedText(context)` and `localizedDescription(context)`,
      never `text` or `message`.
- [ ] View models depend on `OryClientApi` or one of its interfaces, and tests
      use fakes.
- [ ] The developer knows which Ory project settings the app needs.
