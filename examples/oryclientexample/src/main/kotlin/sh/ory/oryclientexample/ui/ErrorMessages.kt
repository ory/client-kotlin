package sh.ory.oryclientexample.ui

import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryPinPolicy

/**
 * The text to show the user for a failed call.
 *
 * `OryClientException.message` is written for developers and logs, as Kotlin
 * exception messages usually are. An app maps each type to its own copy; a
 * translated app would read it from string resources. A server error shows the
 * server's own message when it sends one.
 */
fun OryClientException.userMessage(): String = when (this) {
    is OryClientException.NotAuthenticated -> "You are not signed in."
    is OryClientException.SessionExpired -> "Your session has expired. Please sign in again."
    is OryClientException.SecondFactorRequired -> "Please verify with your second factor to continue."
    is OryClientException.ReauthenticationRequired -> "Please confirm it's you to continue."
    is OryClientException.SecondFactorEnrollmentRequired -> "Please set up a second factor to continue."
    is OryClientException.AddressVerificationRequired -> "Verify ${verification.address} to sign in."
    is OryClientException.FlowExpired -> "This took too long. Please start again."
    is OryClientException.CaptchaRequired -> "This form is protected by a captcha, which this app cannot show."
    is OryClientException.RateLimited -> "Too many attempts. Please wait a moment and try again."
    is OryClientException.Network -> "Ory could not be reached. Check your connection and try again."
    is OryClientException.Server -> messages.firstOrNull()?.text ?: "Something went wrong. Please try again."
    is OryClientException.UnexpectedResponse -> "Something went wrong. Please try again."
    is OryClientException.Storage -> "This device could not keep you signed in."
    is OryClientException.DeviceAuthentication.Unavailable -> "This device cannot sign you in with a device key."
    is OryClientException.DeviceAuthentication.OperationInProgress -> "Please wait for the current step to finish."
    is OryClientException.DeviceAuthentication.NotEnabled -> "Device sign-in is not enabled for this app."
    is OryClientException.DeviceAuthentication.NotEnrolled -> "Set up this device first."
    is OryClientException.DeviceAuthentication.EnrolledForAnotherAccount -> "This device is set up for another account."
    is OryClientException.DeviceAuthentication.Failed -> "This device could not use its key. Please try again."
    is OryClientException.DeviceAuthentication.Cancelled -> "Biometric sign-in was cancelled."
    is OryClientException.DeviceAuthentication.BiometricsUnavailable -> "Biometrics are not available on this device right now."
    is OryClientException.DeviceAuthentication.BiometricsChanged ->
        "Your fingerprints or face changed, so this device's sign-in was removed. Sign in another way and set it up again."
    is OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed -> "This device is set up. Verify with it to finish."
    is OryClientException.DeviceAuthentication.FirstFactorNotAllowed ->
        "This project does not allow signing in with this device without a password. Sign in with your password."
    is OryClientException.DeviceAuthentication.PinRequired -> "Enter this device's PIN."
    is OryClientException.DeviceAuthentication.KeyNotRegistered ->
        "This device is not set up for this account, so it cannot verify it. Verify another way."
    is OryClientException.DeviceAuthentication.ReenrollmentRequired ->
        "This device's key can no longer be used. Set the device up again or verify another way."
    is OryClientException.DeviceAuthentication.InvalidPin ->
        "That PIN is incorrect, or too many wrong PINs locked it. Try again, or sign in with your password."
    is OryClientException.PinPolicyViolation -> violation.userMessage()
}

/** The text that tells the user how to choose a PIN the policy accepts. */
fun OryPinPolicy.Violation.userMessage(): String = when (this) {
    is OryPinPolicy.Violation.TooShort -> "Use a PIN with at least $minimumLength characters."
    is OryPinPolicy.Violation.TooLong -> "Use a PIN with at most $maximumLength characters."
    OryPinPolicy.Violation.RepeatedCharacter -> "Use a PIN that does not repeat one character."
    OryPinPolicy.Violation.SequentialDigits -> "Use a PIN that is not a run of consecutive digits."
    is OryPinPolicy.Violation.Custom -> message
}
