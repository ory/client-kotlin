package sh.ory.oryclient

import androidx.fragment.app.FragmentActivity
import java.util.Objects

/**
 * Whether this device can hold an Ory device key.
 *
 * Device authentication binds a hardware-backed signing key in the Android
 * Keystore to the signed-in identity. The key then proves the device as a
 * second factor ([OryDeviceStepUp.authenticateWithDevice]).
 */
public interface OryDeviceCapabilities {
    /**
     * Whether device authentication can run on this device: the client was
     * configured with a [android.content.Context] (see
     * [OryClientConfiguration.Options.context]) and the Android Keystore is
     * available.
     *
     * It reports what the device can do, not whether a key is enrolled; read
     * [OryDeviceEnrollment.deviceEnrollment] for that. Ory decides whether a key's
     * attestation is good enough, so enrollment can still fail on a device that
     * passes this check, for example when its keys are not hardware-backed.
     */
    public val isDeviceAuthenticationAvailable: Boolean
        get() = throw NotImplementedError("isDeviceAuthenticationAvailable")

    /**
     * The ways a device key on this device can confirm the user:
     * [OryDeviceAuthenticationMethod.Pin] whenever
     * [isDeviceAuthenticationAvailable] is `true`, and
     * [OryDeviceAuthenticationMethod.Biometric] when the device also has strong
     * biometrics enrolled. Empty when [isDeviceAuthenticationAvailable] is
     * `false`.
     *
     * It reflects what the device can do now, not what a key was enrolled with.
     * Offer "Set up with a PIN" when it contains
     * [OryDeviceAuthenticationMethod.Pin], and "Use biometrics" only when it
     * contains [OryDeviceAuthenticationMethod.Biometric].
     */
    public val availableDeviceAuthenticationMethods: Set<OryDeviceAuthenticationMethod>
        get() = throw NotImplementedError("availableDeviceAuthenticationMethods")
}

/**
 * Enrolling this device's key with the signed-in identity.
 */
public interface OryDeviceEnrollment {
    /**
     * The rule a PIN must follow before the client enrolls a device key with it
     * or sets it as the new PIN with [OryDeviceManagement.resetDevicePIN].
     *
     * [OryClient] returns [OryClientConfiguration.pinPolicy]; the default body
     * returns [OryPinPolicy.Default]. Check the PIN the user types with it to
     * show the problem before you call the client:
     *
     * ```kotlin
     * ory.pinPolicy.violation(enteredPin)?.let { violation -> showProblem(violation) }
     * ```
     */
    public val pinPolicy: OryPinPolicy
        get() = OryPinPolicy.Default

    /**
     * Whether this device holds a key, read from local state only. It makes no
     * network call, so it is cheap enough to decide what a screen offers.
     *
     * A key the Android Keystore no longer has, for example after the app's data
     * was restored to another device, reads as
     * [OryDeviceEnrollmentState.NotEnrolled]; the next enrollment replaces its
     * record.
     *
     * @return The enrollment state of this device.
     * @throws OryClientException.Storage when the key record cannot be read.
     */
    public suspend fun deviceEnrollment(): OryDeviceEnrollmentState =
        throw NotImplementedError("deviceEnrollment")

    /**
     * Like [deviceEnrollment], and reports
     * [OryDeviceEnrollmentState.EnrolledForAnotherAccount] when this device's key
     * belongs to another identity than [session]'s. Use it to decide whether the
     * signed-in user can step up with this device.
     *
     * @param session The signed-in session, for example from
     *   [OrySessionManagement.currentSession].
     * @return The enrollment state of this device for [session]'s identity.
     * @throws OryClientException.Storage when the key record cannot be read.
     */
    public suspend fun deviceEnrollment(session: OrySession): OryDeviceEnrollmentState =
        throw NotImplementedError("deviceEnrollment(session)")

    /**
     * Creates a signing key in the Android Keystore, registers it with the
     * signed-in identity, and raises the session to
     * [OryAuthenticatorAssuranceLevel.AAL2] with the new key. This device can
     * later prove itself as a second factor again with
     * [OryDeviceStepUp.authenticateWithDevice], and, for a key with a PIN or
     * biometrics, sign in without a password with [OryDeviceLogin.loginWithDevice].
     *
     * The key is an EC P-256 key, in StrongBox where the device has one and in
     * the trusted execution environment otherwise. Its attestation certificate
     * chain carries the nonce of a fresh settings flow, and Ory verifies the chain
     * before it registers the key. [protection] decides what signing asks of the
     * user:
     * - [OryDeviceProtection.None]: nothing; possessing the device is the factor.
     * - [OryDeviceProtection.Pin]: the PIN the user chose. Ory issues a secret
     *   for the key once, and the client keeps it on this device protected by
     *   the PIN; the PIN itself is never sent. Every signature then also proves
     *   the PIN, and only Ory can tell a wrong PIN: it rejects the proof and
     *   counts the attempt. The PIN must follow [pinPolicy]. Deriving a key from
     *   the PIN takes about a second, twice per enrollment, so show progress.
     * - [OryDeviceProtection.Biometrics]: the device's strong biometrics, in the
     *   system prompt on [activity], before every signature. Creating the key
     *   shows no prompt; the step-up after it shows exactly one. Enrolling a new
     *   fingerprint or face invalidates the key; the next signature then throws
     *   [OryClientException.DeviceAuthentication.BiometricsChanged].
     *
     * Once the key is registered and recorded, the key signs an AAL2 login flow,
     * with the proof of the PIN for a PIN key, and the upgraded session token
     * replaces the stored one, as [OryDeviceStepUp.authenticateWithDevice] does. A session that already has
     * AAL2 is returned without a login flow and without a prompt. When this
     * step-up fails, the call throws
     * [OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed]; the
     * enrollment still stands, unless the step-up found that the key cannot be
     * used and removed it. [deviceEnrollment] tells which.
     *
     * This device holds one key at a time. Enrolling again creates a new key and
     * removes the previous one from this device once Ory confirmed the new one;
     * the previous key stays registered with the identity. When enrollment fails
     * or is cancelled before the client starts saving its record, the new key is
     * deleted and the previous one keeps working. Once saving started, both keys
     * stay, so the saved record always names a key this device has.
     *
     * When the project lists `android_app_ids`, Ory accepts only keys of apps
     * signed with one of them: the lowercase-hex SHA-256 of the app's signing
     * certificate. With Play App Signing that is the certificate of Google's app
     * signing key, not of your upload key. Devices whose factory attestation
     * certificates expired, typically made before 2021, enroll only when the
     * project sets `android_allow_expired_factory_certificates`.
     *
     * Enrollment is a settings change, so the project's settings rules apply: a
     * session older than the privileged session age throws
     * [OryClientException.ReauthenticationRequired], and a project that requires
     * the highest assurance level for settings throws
     * [OryClientException.SecondFactorRequired] until the session has the
     * account's second factor.
     *
     * ```kotlin
     * if (ory.isDeviceAuthenticationAvailable) {
     *     try {
     *         val session = ory.enrollDevice(
     *             name = Build.MODEL,
     *             protection = OryDeviceProtection.Biometrics,
     *             activity = requireActivity(),
     *         )
     *         // session has AAL2.
     *     } catch (e: OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed) {
     *         if (ory.deviceEnrollment() is OryDeviceEnrollmentState.Enrolled) {
     *             // The device is enrolled; offer to verify with it:
     *             // ory.authenticateWithDevice(requireActivity())
     *         } else {
     *             // The step-up removed the key; offer to enroll again.
     *         }
     *     }
     * }
     *
     * // With a PIN: check it while the user types, then enroll.
     * if (ory.pinPolicy.violation(chosenPin) == null) {
     *     ory.enrollDevice(Build.MODEL, OryDeviceProtection.Pin(chosenPin))
     * }
     * ```
     *
     * @param name A name the user recognizes the device by in their device list.
     * @param protection What signing asks of the user.
     * @param activity The screen that hosts the biometric prompt of the step-up.
     *   Required when [protection] is [OryDeviceProtection.Biometrics]; a key
     *   without biometrics, such as a PIN key, ignores it. On Android 8 and on
     *   some Android 9 devices the prompt is an AppCompat dialog, so the
     *   activity's theme must descend from `Theme.AppCompat`.
     * @return The AAL2 session.
     * @throws OryClientException.PinPolicyViolation when [protection] is
     *   [OryDeviceProtection.Pin] and its PIN breaks [pinPolicy], before any
     *   request is sent. Nothing changes.
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException.DeviceAuthentication.Unavailable when
     *   [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
     * @throws OryClientException.DeviceAuthentication.NotEnabled when the project
     *   does not enable device authentication, or Ory issued no secret for a
     *   PIN key.
     * @throws OryClientException.DeviceAuthentication.BiometricsUnavailable when
     *   [protection] is [OryDeviceProtection.Biometrics] and the device has no
     *   strong biometrics enrolled. Nothing changes.
     * @throws OryClientException.DeviceAuthentication.EnrolledForAnotherAccount
     *   when this device's key belongs to another identity. Nothing changes.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Failed when the Keystore
     *   cannot create the key, or the secret Ory issued for a PIN key cannot be
     *   opened or protected.
     * @throws OryClientException.Server when Ory rejects the key, for example its
     *   attestation.
     * @throws OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed
     *   when the key was enrolled but the step-up with it failed, for example
     *   because the user dismissed the biometric prompt, the network failed, or
     *   Ory rejected the signature. Its
     *   [OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed.cause]
     *   says why. Read [deviceEnrollment] to choose between retrying only the
     *   step-up with [OryDeviceStepUp.authenticateWithDevice] and enrolling again.
     * @throws OryClientException on other network or server failures before the
     *   key was enrolled.
     * @throws IllegalArgumentException when [protection] is
     *   [OryDeviceProtection.Biometrics] and [activity] is `null`, or
     *   [OryDeviceProtection.Pin] with an empty PIN that a policy of your own
     *   accepts. The default policy throws
     *   [OryClientException.PinPolicyViolation] instead. Nothing changes.
     */
    public suspend fun enrollDevice(
        name: String,
        protection: OryDeviceProtection = OryDeviceProtection.None,
        activity: FragmentActivity? = null,
    ): OryAuthenticatedSession = throw NotImplementedError("enrollDevice")
}

/**
 * Raising the signed-in session to the second assurance level with this
 * device's key.
 */
public interface OryDeviceStepUp {
    /**
     * Proves this device's key as a second factor, raising the signed-in session
     * to [OryAuthenticatorAssuranceLevel.AAL2]. The key signs the nonce of an
     * AAL2 login flow, and the upgraded session token replaces the stored one.
     * The enrolled key decides what the user provides:
     * - A key enrolled with [OryDeviceProtection.None] signs without asking.
     * - A PIN key needs [pin]; the signature alone cannot step it up. The client
     *   sends a proof of the PIN with the signature, never the PIN itself.
     * - A key with biometrics first shows the system biometric prompt on
     *   [activity].
     *
     * A session that already has AAL2 is returned without a login flow, a PIN
     * or a prompt. Read [OryDeviceEnrollment.deviceEnrollment] to decide whether
     * to ask for the PIN.
     *
     * ```kotlin
     * val pinKey = OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin)
     * val session = try {
     *     if (ory.deviceEnrollment() == pinKey) {
     *         ory.authenticateWithDevice(pin = enteredPin)
     *     } else {
     *         ory.authenticateWithDevice(activity = requireActivity())
     *     }
     * } catch (e: OryClientException.DeviceAuthentication.InvalidPin) {
     *     // Wrong PIN: let the user try again.
     * }
     * ```
     *
     * @param activity The screen that hosts the biometric prompt. Required for a
     *   key with biometrics; a key without them ignores it. On Android 8 and on
     *   some Android 9 devices the prompt is an AppCompat dialog, so the
     *   activity's theme must descend from `Theme.AppCompat`.
     * @param pin The PIN set at enrollment. Required for a PIN key when the
     *   session is below AAL2; a key without a PIN ignores it.
     * @return The AAL2 session.
     * @throws OryClientException.NotAuthenticated when no session token is stored,
     *   or when a logout or another sign-in replaced the session during the
     *   step-up. The new token is not stored then.
     * @throws OryClientException.DeviceAuthentication.Unavailable when
     *   [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
     * @throws OryClientException.DeviceAuthentication.NotEnrolled when this device
     *   holds no key, or the protected secret of its PIN key can no longer be
     *   used, for example after the app's data was restored to another device.
     *   The key is then removed from this device; enroll again.
     * @throws OryClientException.DeviceAuthentication.PinRequired when the key
     *   has a PIN, the session is below AAL2, and [pin] is `null` or empty. No
     *   login flow is created.
     * @throws OryClientException.DeviceAuthentication.InvalidPin when Ory rejects
     *   the PIN. Every wrong PIN counts toward the project's `pin_max_attempts`.
     *   At the limit Ory locks the key, and even the right PIN throws this;
     *   [OryEnrolledDevice.isLocked] then reports the lock, and
     *   [OryDeviceManagement.resetDevicePIN] sets a new PIN.
     * @throws OryClientException.DeviceAuthentication.EnrolledForAnotherAccount
     *   when this device's key belongs to another identity than the session's.
     *   The key stays.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Cancelled when the user
     *   dismissed the biometric prompt, or [activity] stopped before the user
     *   answered it.
     * @throws OryClientException.DeviceAuthentication.BiometricsUnavailable when
     *   the device's biometrics cannot be used now, for example after too many
     *   attempts.
     * @throws OryClientException.DeviceAuthentication.BiometricsChanged when a
     *   new fingerprint or face invalidated the key. The key is removed from the
     *   device; enroll again.
     * @throws OryClientException.DeviceAuthentication.Failed when the Keystore
     *   cannot sign.
     * @throws OryClientException.DeviceAuthentication.KeyNotRegistered when the
     *   signed-in account does not have this device's key, for example because it
     *   was removed on another device. The key is removed from this device when
     *   the device list of its account confirms that.
     * @throws OryClientException.DeviceAuthentication.ReenrollmentRequired when Ory
     *   no longer accepts this device's key. The key is removed from this device;
     *   enroll again.
     * @throws OryClientException.Server when Ory rejects the signature for another
     *   reason.
     * @throws OryClientException on other network or server failures.
     * @throws IllegalArgumentException when the key has biometrics and [activity]
     *   is `null`, also when the session already has AAL2.
     */
    public suspend fun authenticateWithDevice(
        activity: FragmentActivity? = null,
        pin: String? = null,
    ): OryAuthenticatedSession = throw NotImplementedError("authenticateWithDevice")
}

/**
 * Signing in without a password with this device's key.
 */
public interface OryDeviceLogin {
    /**
     * Signs in with this device's PIN or biometric key, as the first factor: no
     * password and no stored session needed. The key signs the nonce of a login
     * flow, and the new session token is stored. Ory counts the key as two
     * factors, so the session has [OryAuthenticatorAssuranceLevel.AAL2]. The
     * enrolled key decides what the user provides:
     * - A PIN key needs [pin]. The client sends a proof of the PIN with the
     *   signature, never the PIN itself, and shows no prompt. Deriving a key
     *   from the PIN takes about a second, so show progress.
     * - A key with biometrics shows the biometric prompt on [activity]; [pin] is
     *   ignored.
     *
     * The project must enable device keys as a first factor. Offer this only when
     * [OryFlow.firstFactorDeviceMethods] of a login flow contains the method of
     * the key this device holds, which [OryDeviceEnrollment.deviceEnrollment]
     * tells: [OryDeviceAuthenticationMethod.Pin] for a key enrolled with
     * [OryDeviceProtection.Pin], and [OryDeviceAuthenticationMethod.Biometric]
     * for one enrolled with [OryDeviceProtection.Biometrics].
     *
     * The call creates the login flow first and reads which kinds of device key it
     * lets sign in without a password. When the flow lists them and this key's kind
     * is not among them, the call throws
     * [OryClientException.DeviceAuthentication.FirstFactorNotAllowed] before it
     * unlocks the PIN or shows the biometric prompt, so the user never confirms a
     * sign-in Ory would reject. A server that sends no list decides when the
     * signature is submitted.
     *
     * ```kotlin
     * val pinKey = OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin)
     * val session = try {
     *     if (ory.deviceEnrollment() == pinKey) {
     *         ory.loginWithDevice(pin = enteredPin)
     *     } else {
     *         ory.loginWithDevice(activity = requireActivity())
     *     }
     * } catch (e: OryClientException.DeviceAuthentication.InvalidPin) {
     *     // Wrong PIN: let the user try again.
     * }
     * ```
     *
     * @param activity The screen that hosts the biometric prompt. Required for a
     *   key with biometrics; a PIN key ignores it. On Android 8 and on some
     *   Android 9 devices the prompt is an AppCompat dialog, so the activity's
     *   theme must descend from `Theme.AppCompat`.
     * @param pin The PIN set at enrollment. Required for a PIN key; a key
     *   without a PIN ignores it.
     * @return The new session.
     * @throws OryClientException.DeviceAuthentication.Unavailable when
     *   [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
     * @throws OryClientException.DeviceAuthentication.NotEnrolled when this device
     *   holds no key, or a key without a PIN or biometrics, which cannot sign in
     *   alone. Also when the protected secret of its PIN key can no longer be
     *   used, for example after the app's data was restored to another device;
     *   the key is then removed from this device.
     * @throws OryClientException.DeviceAuthentication.PinRequired when the key
     *   has a PIN and [pin] is `null` or empty, before any request is sent.
     * @throws OryClientException.DeviceAuthentication.InvalidPin when Ory rejects
     *   the PIN. Every wrong PIN counts toward the project's `pin_max_attempts`.
     *   At the limit Ory locks the key, and even the right PIN throws this;
     *   [OryEnrolledDevice.isLocked] then reports the lock. The user signs in
     *   another way and sets a new PIN with [OryDeviceManagement.resetDevicePIN].
     * @throws OryClientException.DeviceAuthentication.NotEnabled when the project
     *   does not offer device keys as a first factor.
     * @throws OryClientException.DeviceAuthentication.FirstFactorNotAllowed when
     *   the login flow lists the device keys that may sign in without a password
     *   and this key's kind is not among them. The sign-in is not submitted and
     *   the key stays.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Cancelled when the user
     *   dismissed the biometric prompt, or [activity] stopped before the user
     *   answered it.
     * @throws OryClientException.DeviceAuthentication.BiometricsUnavailable when
     *   the device's biometrics cannot be used now.
     * @throws OryClientException.DeviceAuthentication.BiometricsChanged when a
     *   new fingerprint or face invalidated the key. The key is removed from the
     *   device; sign in another way and enroll again.
     * @throws OryClientException.Server when Ory rejects the signature. Signed out,
     *   Ory answers every failed device sign-in the same way, so a biometric key
     *   that was removed from the account fails like this, and a removed PIN key
     *   with [OryClientException.DeviceAuthentication.InvalidPin]. Let the user sign
     *   in another way, then call [OryDeviceManagement.enrolledDevices], which
     *   removes a key the account no longer has from this device.
     * @throws OryClientException on other network or server failures.
     * @throws IllegalArgumentException when the key has biometrics and [activity]
     *   is `null`, before any request is sent.
     */
    public suspend fun loginWithDevice(
        activity: FragmentActivity? = null,
        pin: String? = null,
    ): OryAuthenticatedSession = throw NotImplementedError("loginWithDevice")
}

/**
 * Whether this device holds a device key, from
 * [OryDeviceEnrollment.deviceEnrollment].
 */
public sealed class OryDeviceEnrollmentState {
    /** This device holds no key. */
    public data object NotEnrolled : OryDeviceEnrollmentState()

    /** This device holds a key that [userVerification] protects. */
    public class Enrolled(
        /** What the key asks of the user before it signs. */
        public val userVerification: OryDeviceUserVerification,
    ) : OryDeviceEnrollmentState() {
        override fun equals(other: Any?): Boolean =
            other is Enrolled && userVerification == other.userVerification

        override fun hashCode(): Int = Objects.hash(userVerification)

        override fun toString(): String = "Enrolled(userVerification=$userVerification)"
    }

    /** This device holds a key of another identity than the given session's. */
    public data object EnrolledForAnotherAccount : OryDeviceEnrollmentState()
}

/**
 * What a device key asks of the user before it signs.
 *
 * @property value The wire value, for example `none`.
 */
@JvmInline
public value class OryDeviceUserVerification(public val value: String) {
    override fun toString(): String = value

    public companion object {
        /** The key signs without asking the user; possessing the device is the factor. */
        public val None: OryDeviceUserVerification = OryDeviceUserVerification("none")

        /** The key asks for the device's strong biometrics before it signs. */
        public val Platform: OryDeviceUserVerification = OryDeviceUserVerification("platform")

        /** Every signature of the key also proves a PIN the user chose for it. */
        public val Pin: OryDeviceUserVerification = OryDeviceUserVerification("pin")
    }
}

/**
 * A way a device key asks the user to confirm before it signs, for example in
 * [OryFlow.firstFactorDeviceMethods].
 *
 * @property value A stable name, for example `biometric`.
 */
@JvmInline
public value class OryDeviceAuthenticationMethod(public val value: String) {
    override fun toString(): String = value

    public companion object {
        /** The key asks for the device's strong biometrics. */
        public val Biometric: OryDeviceAuthenticationMethod = OryDeviceAuthenticationMethod("biometric")

        /** The key asks for a PIN the user chose for it. */
        public val Pin: OryDeviceAuthenticationMethod = OryDeviceAuthenticationMethod("pin")
    }
}

/**
 * What a device key asks of the user before it signs; see
 * [OryDeviceEnrollment.enrollDevice].
 */
public sealed class OryDeviceProtection {
    /** The key signs without asking the user; possessing the device is the factor. */
    public data object None : OryDeviceProtection()

    /**
     * Every signature of the key also proves [pin], so the key can sign in
     * without a password. The PIN never leaves the device, and only Ory can tell
     * a wrong one.
     *
     * Pass the PIN as the user typed it. The client reads the decimal digits of
     * every script as `0` to `9`, for the policy and for the key, so a PIN
     * enrolled as `٢٥٨٠` also signs in as `2580`. All other characters stay as
     * typed.
     *
     * [toString] leaves the PIN out, so the value is safe to log.
     *
     * @property pin The PIN the user chose. It must follow
     *   [OryDeviceEnrollment.pinPolicy].
     */
    public class Pin(public val pin: String) : OryDeviceProtection() {
        override fun equals(other: Any?): Boolean = other is Pin && pin == other.pin

        override fun hashCode(): Int = Objects.hash(Pin::class, pin)

        override fun toString(): String = "Pin(pin=<hidden>)"
    }

    /**
     * The key asks for the device's strong biometrics before every signature,
     * and a new fingerprint or face invalidates it.
     */
    public data object Biometrics : OryDeviceProtection()
}
