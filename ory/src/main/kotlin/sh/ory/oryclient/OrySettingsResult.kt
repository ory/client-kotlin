package sh.ory.oryclient

import java.util.Objects

/**
 * The result of an accepted settings submission.
 *
 * Returned by [OryClient.submitSettingsFlow] when the server accepted the
 * change. Always check [verification] before showing a plain "saved"
 * confirmation: when it is present, the user still has to verify a changed
 * address. [changedMethod] tells what was changed, for example that recovery is
 * complete because the user set a new password.
 *
 * ```kotlin
 * when (val result = ory.submitSettingsFlow(flow, values, action)) {
 *     is OryFlowResult.Success -> {
 *         val verification = result.value.verification
 *         if (verification != null) {
 *             val next = ory.getVerificationFlow(verification.flowId)
 *             renderVerification(next) // submit the emailed code with submitVerificationFlow
 *         } else if (result.value.changedMethod == OryNodeGroup.Password) {
 *             showPasswordChanged()
 *         } else {
 *             showSaved(result.value.identity)
 *         }
 *     }
 *     is OryFlowResult.Pending -> renderSettings(result.flow)
 * }
 * ```
 */
public class OrySettingsResult(
    /**
     * The identity as the server stored it after this submission.
     *
     * When [verification] is present, what this contains depends on the
     * project's settings hooks. With `verify_new_address`, the change waits for
     * verification, so this still has the current traits. With
     * `show_verification_ui`, the change is already saved, so this has the new
     * traits and the new address is unverified.
     */
    public val identity: OryIdentity,
    /**
     * The settings section the user changed: [OryNodeGroup.Password] for a new
     * password, [OryNodeGroup.Profile] for the identity's traits,
     * [OryNodeGroup.Totp] for an authenticator app, and so on.
     *
     * It is the [OryInputField.group] of the action you submitted, one of
     * [OryFlow.availableMethods]. Use it instead of checking which button the user
     * pressed. After [OryClient.submitRecoveryFlow], recovery is complete once a
     * settings submission reports [OryNodeGroup.Password]; saving another section
     * does not set a new password.
     *
     * When [verification] is present, the change can still wait for that
     * verification; see [identity].
     */
    public val changedMethod: OryNodeGroup,
    /**
     * The verification the user should complete next for a changed address, when
     * the server names it, as the `verify_new_address` and `show_verification_ui`
     * settings hooks ask it to. Without them this is `null`, also when Ory sends a
     * code to the new address because the project verifies addresses with a code.
     * Let the user verify the address in a flow from
     * [OryClient.createVerificationFlow], which sends a code of its own when they
     * submit the address.
     *
     * Fetch it with [OryClient.getVerificationFlow] and complete it with
     * [OryClient.submitVerificationFlow]. After successful verification, call
     * [OryClient.currentSession] to read the identity with the change applied
     * and the address verified.
     */
    public val verification: OryVerificationHandle? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is OrySettingsResult &&
            identity == other.identity &&
            changedMethod == other.changedMethod &&
            verification == other.verification

    override fun hashCode(): Int = Objects.hash(identity, changedMethod, verification)

    override fun toString(): String =
        "OrySettingsResult(identity=$identity, changedMethod=$changedMethod, verification=$verification)"
}
