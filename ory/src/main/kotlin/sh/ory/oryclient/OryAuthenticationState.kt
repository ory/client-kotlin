package sh.ory.oryclient

import java.util.Objects

/**
 * Whether the client holds a session token, and what it knows is still missing, as reported by
 * [OrySessionManagement.authenticationState].
 *
 * The state follows the stored token, not the server: [SignedIn] means a token is stored, not
 * that the server still accepts it and not that the user finished the journey. Recovery stores
 * the token before the user sets a new password, and a sign-in can still need a verification.
 * Decide when to show your app from the result of the journey (for example [OryLoginResult]) or
 * from [OrySessionManagement.currentSession].
 *
 * The type has two cases and a `when` over it can be exhaustive. What the client learns about a
 * session is a property of [SignedIn], so new information does not add a case:
 *
 * ```kotlin
 * ory.authenticationState.collect { state ->
 *     when (state) {
 *         OryAuthenticationState.SignedOut -> showSignIn()
 *         is OryAuthenticationState.SignedIn ->
 *             if (state.pendingStep == OryPendingStep.SecondFactor) showSecondFactor()
 *     }
 * }
 * ```
 */
public sealed interface OryAuthenticationState {

    /**
     * No session token is stored. Calls that need a session throw
     * [OryClientException.NotAuthenticated].
     */
    public data object SignedOut : OryAuthenticationState

    /**
     * A session token is stored, so calls that need a session send it. The properties say what
     * the client has learned is still missing.
     *
     * The client learns this from responses it already receives and sends no request to keep the
     * values current. The one exception: a sign-in that falls short of the assurance level
     * without naming the missing step makes one session check to tell a step-up from an
     * enrollment. A value is therefore what the client last saw, and `null` or `false` means
     * "nothing the client knows of", not a confirmation from the server.
     *
     * The public constructor exists for tests and previews.
     *
     * @property pendingStep The step the project still requires before the session is complete,
     *   or `null` when the client knows of none. The client sets it from a sign-in whose session
     *   does not meet the project's assurance level (the response then has no
     *   [OrySession.identity]), and from [OryClientException.SecondFactorRequired] and
     *   [OryClientException.SecondFactorEnrollmentRequired] thrown by
     *   [OrySessionManagement.currentSession], a settings flow call, or
     *   [OryDeviceManagement.enrolledDevices]. It clears it when
     *   [OrySessionManagement.currentSession] succeeds, when a sign-in returns a complete session,
     *   and when a device step-up reaches AAL2.
     * @property isDevicePinLocked Whether this device's PIN key is locked after too many wrong
     *   PINs, as of the last time the client read the device list. The server never reveals a
     *   lock in a sign-in response, so the client learns it only from
     *   [OryDeviceManagement.enrolledDevices]. Call it after a sign-in without the PIN, for
     *   example with a password, to offer [OryDeviceManagement.resetDevicePIN]. A PIN sign-in, a
     *   PIN reset, and enrolling, removing or forgetting this device's key set it back to
     *   `false`. It survives a sign-out, because the key stays locked until it is reset.
     */
    public class SignedIn(
        public val pendingStep: OryPendingStep? = null,
        public val isDevicePinLocked: Boolean = false,
    ) : OryAuthenticationState {
        override fun equals(other: Any?): Boolean =
            other is SignedIn &&
                pendingStep == other.pendingStep &&
                isDevicePinLocked == other.isDevicePinLocked

        override fun hashCode(): Int = Objects.hash(pendingStep, isDevicePinLocked)

        override fun toString(): String = "SignedIn(pendingStep=$pendingStep, isDevicePinLocked=$isDevicePinLocked)"
    }
}

/**
 * A step the project requires before a signed-in session is complete, reported in
 * [OryAuthenticationState.SignedIn.pendingStep].
 *
 * New subtypes are added in minor releases. Give a `when` over it an `else` branch, so a new step
 * does not break your build:
 *
 * ```kotlin
 * when (val step = state.pendingStep) {
 *     null -> showApp()
 *     OryPendingStep.SecondFactor -> showSecondFactor()
 *     is OryPendingStep.SecondFactorEnrollment -> showEnrollment(step.settings)
 *     else -> showApp()
 * }
 * ```
 */
public sealed interface OryPendingStep {

    /**
     * The user has a second factor and must use it: complete a login flow created with
     * `OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 }`, or call
     * [OryDeviceStepUp.authenticateWithDevice] on a device with an enrolled key.
     */
    public data object SecondFactor : OryPendingStep

    /**
     * The user has no second factor and must add one in a settings flow.
     *
     * The public constructor exists for tests and previews.
     *
     * @property settings The settings flow the server already created, when it sent one with the
     *   sign-in (projects with the `use_continue_with_transitions` feature flag). Open it with
     *   [OrySettingsFlow.getSettingsFlow]. When it is `null`, call
     *   [OrySettingsFlow.createSettingsFlow].
     */
    public class SecondFactorEnrollment(
        public val settings: OrySettingsHandle?,
    ) : OryPendingStep {
        override fun equals(other: Any?): Boolean =
            other is SecondFactorEnrollment && settings == other.settings

        override fun hashCode(): Int = Objects.hash(settings)

        override fun toString(): String = "SecondFactorEnrollment(settings=$settings)"
    }
}
