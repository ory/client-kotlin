package sh.ory.oryclient

import java.util.Objects

/**
 * The result of a completed recovery.
 *
 * Recovery signs the user into a privileged session. Its token is already
 * stored in the configured [OrySessionStorage], so [OryClient.currentSession]
 * and the follow-up settings step are authenticated. Unless the project skips
 * it, [settings] points to the settings flow where the user must choose a new
 * password.
 *
 * The recovery session has the first factor only
 * ([OryAuthenticatorAssuranceLevel.AAL1]). When the account has a second factor
 * and the project requires the highest level available for settings, which is
 * the Ory Network default, fetching [settings] throws
 * [OryClientException.SecondFactorRequired]. Complete a login flow created with
 * `OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 }`, then fetch
 * the settings flow again.
 *
 * ```kotlin
 * when (val result = ory.submitRecoveryFlow(flow, values, action)) {
 *     is OryFlowResult.Success -> {
 *         val settings = result.value.settings
 *         if (settings != null) {
 *             showSetNewPassword(settings) // privileged session active
 *         } else {
 *             showApp() // recovered and signed in; no password step required
 *         }
 *     }
 *     is OryFlowResult.Pending -> render(result.flow) // enter the emailed code, or show messages
 * }
 * ```
 */
public class OryRecoveryResult(
    /**
     * The settings flow the user should complete next to choose a new password,
     * or `null` when the project skips the settings step.
     */
    public val settings: OrySettingsHandle?,
) {
    override fun equals(other: Any?): Boolean =
        other is OryRecoveryResult &&
            settings == other.settings

    override fun hashCode(): Int = Objects.hash(settings)

    override fun toString(): String = "OryRecoveryResult(settings=$settings)"
}

/**
 * A settings flow the user should be sent to next, surfaced by another flow —
 * for example recovery, which lands the user on "set a new password".
 *
 * The referenced flow already exists for the signed-in user; fetch it by
 * [flowId] and render and submit it as a settings flow.
 */
public class OrySettingsHandle(
    /** The id of the settings flow already created for the user. */
    public val flowId: String,
) {
    override fun equals(other: Any?): Boolean =
        other is OrySettingsHandle &&
            flowId == other.flowId

    override fun hashCode(): Int = Objects.hash(flowId)

    override fun toString(): String = "OrySettingsHandle(flowId=$flowId)"
}
