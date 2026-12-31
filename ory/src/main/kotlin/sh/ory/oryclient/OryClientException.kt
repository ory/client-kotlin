package sh.ory.oryclient

import android.content.Context
import java.util.Objects
import sh.ory.oryclient.internal.localization.OryLocalizer

/**
 * Errors thrown by [OryClient]. Subclasses exist only where an app acts
 * differently, not per server rule. New subclasses may arrive in minor
 * releases, so a `when` over these must always have an `else` branch. Device
 * authentication errors grow inside [DeviceAuthentication].
 *
 * A wrong password, a wrong code or another rejected form value is not an
 * exception: the submit returns [OryFlowResult.Pending] with the reason in the
 * flow's messages, for example [OryUiMessageId.InvalidCredentials].
 *
 * A cancelled coroutine throws `CancellationException` as usual, never a subclass
 * of this class.
 *
 * Exceptions compare by value: the same subclass with equal properties. One that
 * wraps a platform error ([Network], [UnexpectedResponse], [Storage]) compares
 * the wrapped error by its class, not its message, so two timeouts are equal and
 * a timeout differs from an unknown host.
 *
 * [message] is an English description for logs. Show users [localizedDescription].
 */
public sealed class OryClientException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /**
     * A one-sentence description of this error that is safe to show the user, for
     * example in a dialog, in the app's language.
     *
     * For [Server] it is the [OryUiMessage.localizedText] of the first server
     * message. [message] stays English for logs.
     *
     * The text comes from the library's string resources, translated into the 83
     * languages Ory Elements ships, and follows the locale of [context]'s resources.
     * An app can replace any text with a string resource of the same name, and
     * limit the languages with `androidResources.localeFilters`; see the README.
     *
     * ```kotlin
     * catch (e: OryClientException) {
     *     errorText = e.localizedDescription(context)
     * }
     * ```
     *
     * @param context A context whose resources follow the app's language, such as
     *   the current activity or Compose's `LocalContext.current`.
     * @return The description in the language of [context]'s resources.
     */
    public fun localizedDescription(context: Context): String = describe(OryLocalizer(context))

    internal fun describe(localizer: OryLocalizer): String = when (this) {
        is NotAuthenticated -> localizer.text(R.string.ory_error_not_authenticated)
        is SessionExpired -> localizer.text(R.string.ory_error_session_expired)
        is ReauthenticationRequired -> localizer.text(R.string.ory_error_reauthentication_required)
        is SecondFactorRequired -> localizer.text(R.string.ory_error_second_factor_required)
        is SecondFactorEnrollmentRequired -> localizer.text(R.string.ory_error_second_factor_enrollment_required)
        is AddressVerificationRequired -> localizer.text(R.string.ory_error_address_verification_required)
        is FlowExpired -> localizer.text(R.string.ory_error_flow_expired)
        is CaptchaRequired -> localizer.text(R.string.ory_error_captcha_required)
        is RateLimited -> localizer.text(R.string.ory_error_rate_limited)
        is Network -> localizer.text(R.string.ory_error_network)
        is Server -> messages.firstOrNull()?.let { localizer.message(it) ?: it.text }
            ?: localizer.text(R.string.ory_error_server_status, mapOf("status" to status.toString()))
        is UnexpectedResponse -> localizer.text(R.string.ory_error_unexpected_response)
        is Storage -> localizer.text(R.string.ory_error_storage)
        is PinPolicyViolation -> when (val violation = violation) {
            is OryPinPolicy.Violation.TooShort ->
                localizer.text(R.string.ory_pin_too_short, mapOf("minimum_length" to violation.minimumLength))
            is OryPinPolicy.Violation.TooLong ->
                localizer.text(R.string.ory_pin_too_long, mapOf("maximum_length" to violation.maximumLength))
            OryPinPolicy.Violation.RepeatedCharacter -> localizer.text(R.string.ory_pin_repeated_character)
            OryPinPolicy.Violation.SequentialDigits -> localizer.text(R.string.ory_pin_sequential_digits)
            is OryPinPolicy.Violation.Custom -> violation.message
        }
        is DeviceAuthentication.Unavailable -> localizer.text(R.string.ory_device_unavailable)
        is DeviceAuthentication.OperationInProgress -> localizer.text(R.string.ory_device_operation_in_progress)
        is DeviceAuthentication.NotEnabled -> localizer.text(R.string.ory_device_not_enabled)
        is DeviceAuthentication.NotEnrolled -> localizer.text(R.string.ory_device_not_enrolled)
        is DeviceAuthentication.EnrolledForAnotherAccount -> localizer.text(R.string.ory_device_enrolled_for_another_account)
        is DeviceAuthentication.Cancelled -> localizer.text(R.string.ory_device_cancelled)
        is DeviceAuthentication.BiometricsUnavailable -> localizer.text(R.string.ory_device_biometrics_unavailable)
        is DeviceAuthentication.BiometricsChanged -> localizer.text(R.string.ory_device_biometrics_changed)
        is DeviceAuthentication.FirstFactorNotAllowed -> localizer.text(R.string.ory_device_first_factor_not_allowed)
        is DeviceAuthentication.PinRequired -> localizer.text(R.string.ory_device_pin_required)
        is DeviceAuthentication.InvalidPin -> localizer.text(R.string.ory_device_invalid_pin)
        is DeviceAuthentication.KeyNotRegistered -> localizer.text(R.string.ory_device_key_not_registered)
        is DeviceAuthentication.ReenrollmentRequired -> localizer.text(R.string.ory_device_reenrollment_required)
        is DeviceAuthentication.Failed -> localizer.text(R.string.ory_device_failed)
        is DeviceAuthentication.StepUpAfterEnrollmentFailed -> localizer.text(
            R.string.ory_device_step_up_after_enrollment_failed,
            mapOf("details" to cause.describe(localizer)),
        )
    }

    /** No session token is stored; the user must sign in. */
    public class NotAuthenticated :
        OryClientException("No session token is stored.") {
        override fun equals(other: Any?): Boolean = other is NotAuthenticated

        override fun hashCode(): Int = NotAuthenticated::class.hashCode()
    }

    /**
     * The server no longer accepts the stored session token: a 401 without an
     * error id, or [OryErrorId.SessionInactive]. [OrySessionManagement.currentSession]
     * clears the token when it throws this; other calls keep it. Send the user to
     * sign in again.
     */
    public class SessionExpired :
        OryClientException("The session is expired or was rejected by the server.") {
        override fun equals(other: Any?): Boolean = other is SessionExpired

        override fun hashCode(): Int = SessionExpired::class.hashCode()
    }

    /** The action needs a recent authentication; re-authenticate and retry. */
    public class ReauthenticationRequired :
        OryClientException("The session needs to be refreshed by re-authenticating.") {
        override fun equals(other: Any?): Boolean = other is ReauthenticationRequired

        override fun hashCode(): Int = ReauthenticationRequired::class.hashCode()
    }

    /** The session needs a second factor to proceed. The stored token is kept for step-up. */
    public class SecondFactorRequired :
        OryClientException("The session requires a second authentication factor.") {
        override fun equals(other: Any?): Boolean = other is SecondFactorRequired

        override fun hashCode(): Int = SecondFactorRequired::class.hashCode()
    }

    /** The project requires a second factor, but none is enrolled yet. */
    public class SecondFactorEnrollmentRequired :
        OryClientException("A second authentication factor must be enrolled first.") {
        override fun equals(other: Any?): Boolean = other is SecondFactorEnrollmentRequired

        override fun hashCode(): Int = SecondFactorEnrollmentRequired::class.hashCode()
    }

    /**
     * The credentials were correct, but the project requires a verified email
     * address or phone number before signing in
     * ([OryErrorId.SessionVerifiedAddressRequired], HTTP 403).
     *
     * No session is issued. The server already sent a code or a link to the address,
     * depending on the project's verification method, so open the verification flow,
     * then let the user sign in again:
     *
     * ```kotlin
     * catch (e: OryClientException.AddressVerificationRequired) {
     *     val flow = ory.getVerificationFlow(e.verification.flowId)
     *     // Render it; the code or link went to e.verification.address.
     * }
     * ```
     *
     * @property verification The verification flow the server created for the address.
     */
    public class AddressVerificationRequired(
        public val verification: OryVerificationHandle,
    ) : OryClientException("The address must be verified before signing in.") {
        override fun equals(other: Any?): Boolean =
            other is AddressVerificationRequired && verification == other.verification

        override fun hashCode(): Int = Objects.hash(AddressVerificationRequired::class, verification)
    }

    /**
     * The flow expired before it was submitted (HTTP 410).
     *
     * Flows are short-lived, so this is routine whenever a user is interrupted
     * mid-sign-in. Continue with the flow's `continueExpired…Flow` method, for example
     * [OryLoginFlow.continueExpiredLoginFlow]. It returns the flow to show next. Keep
     * what the user typed with [OryFlow.makeValues].
     *
     * @property replacementFlowId The flow the server already created to replace the
     *   expired one, when it named one. It carries the "this took too long" message.
     */
    public class FlowExpired(
        public val replacementFlowId: String?,
    ) : OryClientException("The flow expired; start over with a new flow.") {
        override fun equals(other: Any?): Boolean =
            other is FlowExpired && replacementFlowId == other.replacementFlowId

        override fun hashCode(): Int = Objects.hash(FlowExpired::class, replacementFlowId)
    }

    /**
     * The project protects this flow with a captcha, and the submit did not carry a
     * solved challenge (HTTP 400 with message [OryUiMessageId.CaptchaFailed]).
     *
     * The client cannot show or solve the challenge, so retrying the same submit
     * fails again. Tell the user that the form is not available in the app.
     * [OryFlow.requiresCaptcha] reports the captcha before the user fills in the
     * form.
     *
     * Thrown by [OryLoginFlow.submitLoginFlow],
     * [OryRegistrationFlow.submitRegistrationFlow],
     * [OryRecoveryFlow.submitRecoveryFlow] and
     * [OryVerificationFlow.submitVerificationFlow].
     */
    public class CaptchaRequired :
        OryClientException("The flow is protected by a captcha, which the client cannot show.") {
        override fun equals(other: Any?): Boolean = other is CaptchaRequired

        override fun hashCode(): Int = CaptchaRequired::class.hashCode()
    }

    /** Too many requests; retry after [retryAfterSeconds] when present. */
    public class RateLimited(
        public val retryAfterSeconds: Long?,
    ) : OryClientException("The request was rate limited.") {
        override fun equals(other: Any?): Boolean =
            other is RateLimited && retryAfterSeconds == other.retryAfterSeconds

        override fun hashCode(): Int = Objects.hash(RateLimited::class, retryAfterSeconds)
    }

    /** The request never produced a server response (connectivity, TLS, DNS). */
    public class Network(cause: Throwable) :
        OryClientException("A network error occurred: ${cause.message ?: cause.javaClass.simpleName}", cause) {
        override fun equals(other: Any?): Boolean = other is Network && sameCauseType(other)

        override fun hashCode(): Int = Objects.hash(Network::class, cause?.javaClass)
    }

    /** The server answered with an error not covered by a more specific case. */
    public class Server(
        public val status: Int,
        public val errorId: OryErrorId?,
        public val messages: List<OryUiMessage>,
    ) : OryClientException("The server responded with status $status${errorId?.let { " ($it)" } ?: ""}.") {
        override fun equals(other: Any?): Boolean =
            other is Server && status == other.status && errorId == other.errorId && messages == other.messages

        override fun hashCode(): Int = Objects.hash(Server::class, status, errorId, messages)
    }

    /** The response (or a request being built) could not be processed. */
    public class UnexpectedResponse(cause: Throwable?) :
        OryClientException(
            "The response could not be processed: " +
                (cause?.message ?: cause?.javaClass?.simpleName ?: "unknown cause") + ".",
            cause,
        ) {
        override fun equals(other: Any?): Boolean = other is UnexpectedResponse && sameCauseType(other)

        override fun hashCode(): Int = Objects.hash(UnexpectedResponse::class, cause?.javaClass)
    }

    /** Reading or writing the session store failed. */
    public class Storage(cause: Throwable) :
        OryClientException("The session store failed: ${cause.message}", cause) {
        override fun equals(other: Any?): Boolean = other is Storage && sameCauseType(other)

        override fun hashCode(): Int = Objects.hash(Storage::class, cause?.javaClass)
    }

    /**
     * The PIN breaks the client's [OryPinPolicy], so it was not enrolled or set.
     *
     * Enrolling a PIN key and [OryDeviceManagement.resetDevicePIN] throw it
     * before any request is sent, so nothing changed on the device or on Ory. Show the violation and
     * ask for another PIN. Check the PIN with [OryDeviceEnrollment.pinPolicy]
     * first to show the problem while the user types.
     *
     * The message describes the violation in English, and [localizedDescription]
     * in the app's language; for [OryPinPolicy.Violation.Custom] both are the
     * policy's own message.
     *
     * @property violation The rule the PIN breaks.
     */
    public class PinPolicyViolation(
        public val violation: OryPinPolicy.Violation,
    ) : OryClientException(violation.description()) {
        override fun equals(other: Any?): Boolean = other is PinPolicyViolation && violation == other.violation

        override fun hashCode(): Int = Objects.hash(PinPolicyViolation::class, violation)
    }

    /**
     * Device authentication could not run. Each subclass names what the app can
     * offer next; see [OryDeviceEnrollment] and [OryDeviceStepUp].
     */
    public sealed class DeviceAuthentication(
        message: String,
        cause: Throwable? = null,
    ) : OryClientException(message, cause) {

        /**
         * This device cannot hold a device key; see
         * [OryDeviceCapabilities.isDeviceAuthenticationAvailable].
         */
        public class Unavailable :
            DeviceAuthentication("Device authentication is not available on this device.") {
            override fun equals(other: Any?): Boolean = other is Unavailable

            override fun hashCode(): Int = Unavailable::class.hashCode()
        }

        /**
         * Another device operation of the same project is running. Operations do
         * not queue, because each one can replace the key the other uses; try
         * again once it finished.
         */
        public class OperationInProgress :
            DeviceAuthentication("Another device operation is in progress.") {
            override fun equals(other: Any?): Boolean = other is OperationInProgress

            override fun hashCode(): Int = OperationInProgress::class.hashCode()
        }

        /** The Ory project does not enable device authentication. */
        public class NotEnabled :
            DeviceAuthentication("Device authentication is not enabled for this Ory project.") {
            override fun equals(other: Any?): Boolean = other is NotEnabled

            override fun hashCode(): Int = NotEnabled::class.hashCode()
        }

        /** This device holds no device key; enroll one with [OryDeviceEnrollment.enrollDevice]. */
        public class NotEnrolled :
            DeviceAuthentication("No device key is enrolled on this device.") {
            override fun equals(other: Any?): Boolean = other is NotEnrolled

            override fun hashCode(): Int = NotEnrolled::class.hashCode()
        }

        /** This device's key belongs to another identity than the signed-in one. */
        public class EnrolledForAnotherAccount :
            DeviceAuthentication("This device's key belongs to another account.") {
            override fun equals(other: Any?): Boolean = other is EnrolledForAnotherAccount

            override fun hashCode(): Int = EnrolledForAnotherAccount::class.hashCode()
        }

        /**
         * The biometric prompt closed without an answer: the user dismissed it,
         * or its activity stopped first, for example when the app went to the
         * background or the screen rotated. Ask again when the user is back.
         */
        public class Cancelled :
            DeviceAuthentication("The user cancelled the biometric prompt.") {
            override fun equals(other: Any?): Boolean = other is Cancelled

            override fun hashCode(): Int = Cancelled::class.hashCode()
        }

        /**
         * The device's strong biometrics cannot be used: none are enrolled, the
         * hardware is unavailable, or the user is locked out after too many
         * attempts.
         */
        public class BiometricsUnavailable :
            DeviceAuthentication("The device's biometrics cannot be used.") {
            override fun equals(other: Any?): Boolean = other is BiometricsUnavailable

            override fun hashCode(): Int = BiometricsUnavailable::class.hashCode()
        }

        /**
         * A new fingerprint or face was enrolled on the device, which invalidated
         * the key. The client removed the key from the device; enroll again after
         * the user signed in another way.
         */
        public class BiometricsChanged :
            DeviceAuthentication("The device's biometrics changed, which invalidated the device key.") {
            override fun equals(other: Any?): Boolean = other is BiometricsChanged

            override fun hashCode(): Int = BiometricsChanged::class.hashCode()
        }

        /**
         * The Ory project does not let this device's key sign in without a password.
         *
         * [OryDeviceLogin.loginWithDevice] throws this before it unlocks the PIN or
         * shows the biometric prompt, when the login flow lists the device keys that
         * may sign in without a password and this key's kind is not among them.
         * The sign-in is never submitted, so no PIN attempt counts, and the key stays
         * on the device: it still steps a session up with
         * [OryDeviceStepUp.authenticateWithDevice]. Sign the user in another
         * way, for example with their password. Check ahead of time with
         * [OryFlow.firstFactorDeviceMethods] of a login flow.
         */
        public class FirstFactorNotAllowed :
            DeviceAuthentication("This Ory project does not let this device's key sign in without a password.") {
            override fun equals(other: Any?): Boolean = other is FirstFactorNotAllowed

            override fun hashCode(): Int = FirstFactorNotAllowed::class.hashCode()
        }

        /**
         * This device's key has a PIN, and the call needs it, but none was given.
         * The signature alone cannot sign in or step up with a PIN key.
         *
         * The call created no login flow and changed nothing. Ask the user for
         * the PIN and pass it to [OryDeviceLogin.loginWithDevice] or
         * [OryDeviceStepUp.authenticateWithDevice].
         */
        public class PinRequired :
            DeviceAuthentication("This device's key needs its PIN.") {
            override fun equals(other: Any?): Boolean = other is PinRequired

            override fun hashCode(): Int = PinRequired::class.hashCode()
        }

        /**
         * Ory rejected the PIN: it is not the one set for this device's key.
         *
         * The device cannot check a PIN itself; a wrong PIN produces a wrong
         * proof, which only Ory detects. Every wrong PIN counts toward the
         * project's `pin_max_attempts`. At the limit Ory locks the key, and
         * then rejects even the right PIN with this same error, so it does not
         * reveal the lock; [OryEnrolledDevice.isLocked] reports it. Let the user
         * try again. A user who forgot the PIN, or whose key is locked, signs in
         * another way and sets a new PIN with [OryDeviceManagement.resetDevicePIN].
         *
         * Signed out, [OryDeviceLogin.loginWithDevice] also throws this for a key
         * that was removed from the account, for example on another device, because
         * Ory answers every failed device sign-in the same way. When the PIN keeps
         * failing, let the user sign in another way: [OryDeviceManagement.enrolledDevices]
         * then removes a key the account no longer has from this device.
         */
        public class InvalidPin :
            DeviceAuthentication("Ory rejected the PIN of this device's key.") {
            override fun equals(other: Any?): Boolean = other is InvalidPin

            override fun hashCode(): Int = InvalidPin::class.hashCode()
        }

        /**
         * The signed-in account does not have this device's key, for example because
         * it was removed on another device or by support.
         *
         * Thrown when the key steps a session up: by
         * [OryDeviceStepUp.authenticateWithDevice], and by calls that step up on the
         * way, such as [OryDeviceManagement.removeDevice]. Offer another second
         * factor.
         *
         * When the device list of the key's account confirms that the key is gone,
         * the client removes the key and its record from this device before it
         * throws. When Ory does not show the complete list, for example before the
         * second factor, the key stays, because it may belong to another account than the signed-in
         * one. Once the session has its second factor, call
         * [OryDeviceManagement.enrolledDevices], which removes a key the account no
         * longer has, then read [OryDeviceEnrollment.deviceEnrollment] to decide
         * whether to offer [OryDeviceEnrollment.enrollDevice].
         */
        public class KeyNotRegistered :
            DeviceAuthentication("The signed-in account does not have this device's key.") {
            override fun equals(other: Any?): Boolean = other is KeyNotRegistered

            override fun hashCode(): Int = KeyNotRegistered::class.hashCode()
        }

        /**
         * Ory no longer accepts this device's key, so the device has to be enrolled
         * again.
         *
         * Thrown when the key steps a session up, like [KeyNotRegistered], when the
         * key was enrolled before Ory recorded how its user is verified, or with
         * relaxed attestation that expired or that the project turned off. The key
         * can never sign again, so the client removes it and its record from this
         * device before it throws: [OryDeviceEnrollment.deviceEnrollment] then reports
         * [OryDeviceEnrollmentState.NotEnrolled]. Offer another second factor, or
         * enroll this device again with [OryDeviceEnrollment.enrollDevice]. The old
         * key stays in [OryDeviceManagement.enrolledDevices] until it is removed.
         */
        public class ReenrollmentRequired :
            DeviceAuthentication("Ory no longer accepts this device's key; enroll the device again.") {
            override fun equals(other: Any?): Boolean = other is ReenrollmentRequired

            override fun hashCode(): Int = ReenrollmentRequired::class.hashCode()
        }

        /**
         * The Android Keystore failed to create or use the key; [cause] holds the
         * platform error. A `KeyStoreException` whose `isTransientFailure` is
         * `true` (Android 13 and later) can be retried.
         */
        public class Failed(cause: Throwable) :
            DeviceAuthentication(
                "The device key operation failed: ${cause.message ?: cause.javaClass.simpleName}.",
                cause,
            ) {
            override fun equals(other: Any?): Boolean = other is Failed && sameCauseType(other)

            override fun hashCode(): Int = Objects.hash(Failed::class, cause?.javaClass)
        }

        /**
         * [OryDeviceEnrollment.enrollDevice] enrolled this device, but raising the
         * session to [OryAuthenticatorAssuranceLevel.AAL2] with the new key failed;
         * [cause] says why, for example [Cancelled] when the user dismissed the
         * biometric prompt.
         *
         * Read [OryDeviceEnrollment.deviceEnrollment] to decide what to offer:
         *
         * - [OryDeviceEnrollmentState.Enrolled]: this device holds the new key. Do
         *   not enroll again; call [OryDeviceStepUp.authenticateWithDevice] to retry
         *   only the step-up.
         * - [OryDeviceEnrollmentState.NotEnrolled]: the step-up found that the key
         *   cannot be used and removed it, for example when [cause] is
         *   [BiometricsChanged]. Enroll again.
         *
         * @property cause The step-up's failure.
         */
        public class StepUpAfterEnrollmentFailed(
            override val cause: OryClientException,
        ) : DeviceAuthentication(
            "This device was enrolled, but the step-up with its key failed: ${cause.message}",
            cause,
        ) {
            override fun equals(other: Any?): Boolean = other is StepUpAfterEnrollmentFailed && cause == other.cause

            override fun hashCode(): Int = Objects.hash(StepUpAfterEnrollmentFailed::class, cause)
        }
    }
}

private fun OryPinPolicy.Violation.description(): String = when (this) {
    is OryPinPolicy.Violation.TooShort -> "Use a PIN with at least $minimumLength characters."
    is OryPinPolicy.Violation.TooLong -> "Use a PIN with at most $maximumLength characters."
    OryPinPolicy.Violation.RepeatedCharacter -> "Use a PIN that does not repeat one character."
    OryPinPolicy.Violation.SequentialDigits -> "Use a PIN that is not a run of consecutive digits."
    is OryPinPolicy.Violation.Custom -> message
}

private fun Throwable.sameCauseType(other: Throwable): Boolean = cause?.javaClass == other.cause?.javaClass
