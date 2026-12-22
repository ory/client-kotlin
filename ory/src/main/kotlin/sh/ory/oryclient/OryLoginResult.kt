package sh.ory.oryclient

import java.util.Objects

/**
 * The result of a successful sign-in.
 *
 * The session token is already stored in the configured [OrySessionStorage], so
 * later calls such as [OrySessionManagement.currentSession] are authenticated.
 * Check [verification] and [secondFactorEnrollment] before showing your app: the
 * project can ask for one more step.
 *
 * ```kotlin
 * when (val result = ory.submitLoginFlow(flow, values, action)) {
 *     is OryFlowResult.Success -> {
 *         val login = result.value
 *         val enrollment = login.secondFactorEnrollment
 *         val verification = login.verification
 *         when {
 *             enrollment != null -> showSecondFactorSetup(ory.getSettingsFlow(enrollment.flowId))
 *             verification != null -> showVerification(ory.getVerificationFlow(verification.flowId))
 *             else -> showApp(login.session)
 *         }
 *     }
 *     is OryFlowResult.Pending -> render(result.flow)
 * }
 * ```
 *
 * @property session The session the sign-in created or upgraded. When
 *   [secondFactorEnrollment] is set, the session does not yet meet the
 *   project's required assurance level and its [OrySession.identity] is `null`.
 * @property verification The verification the project asks the user to complete
 *   after signing in, when its login hooks send one. The user is already signed in.
 * @property secondFactorEnrollment The settings flow in which the user must add a
 *   second factor, when the project requires one and the user has none. Until
 *   then, [OrySessionManagement.currentSession] throws
 *   [OryClientException.SecondFactorEnrollmentRequired]. Ory sends it only when the
 *   project enables the `use_continue_with_transitions` feature flag.
 */
public class OryLoginResult(
    public val session: OrySession,
    public val verification: OryVerificationHandle? = null,
    public val secondFactorEnrollment: OrySettingsHandle? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is OryLoginResult &&
            session == other.session &&
            verification == other.verification &&
            secondFactorEnrollment == other.secondFactorEnrollment

    override fun hashCode(): Int = Objects.hash(session, verification, secondFactorEnrollment)

    override fun toString(): String =
        "OryLoginResult(session=$session, verification=$verification, " +
            "secondFactorEnrollment=$secondFactorEnrollment)"
}
