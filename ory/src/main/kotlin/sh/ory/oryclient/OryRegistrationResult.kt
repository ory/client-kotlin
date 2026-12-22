package sh.ory.oryclient

import java.util.Objects

/**
 * The result of a successful registration.
 *
 * What comes next depends on your project's configuration:
 *
 * - **Sign in after registration on:** [session] is present and its token has
 *   already been stored in the configured [OrySessionStorage].
 * - **Verification on:** when the server names the verification flow, which the
 *   `show_verification_ui` registration hook asks it to do, [verification]
 *   carries the address the server sent a code to; fetch the flow with
 *   [OryClient.getVerificationFlow] and render it. When the server sends a code
 *   without naming its flow, [verification] is `null`.
 * - **When both are present:** show the verification first, then your app's
 *   content; a project that requires a verified address to sign in rejects the
 *   next sign-in until the address is verified.
 * - **When neither is present:** the account exists but the user still has to
 *   sign in.
 *
 * ```kotlin
 * when (val result = ory.submitRegistrationFlow(flow, values, action)) {
 *     is OryFlowResult.Success -> {
 *         val registration = result.value
 *         val verification = registration.verification
 *         when {
 *             verification != null -> showVerification(verification)
 *             registration.session != null -> showApp()
 *             else -> showSignIn()
 *         }
 *     }
 *     is OryFlowResult.Pending -> render(result.flow)
 * }
 * ```
 */
public class OryRegistrationResult(
    /** The identity that was created. */
    public val identity: OryIdentity,
    /**
     * The session, if the project signs the user in right after registration.
     * When present, its token is already stored in the configured
     * [OrySessionStorage].
     */
    public val session: OryAuthenticatedSession?,
    /**
     * The verification the user should complete next, when the server names it,
     * as the `show_verification_ui` registration hook asks it to. It can be set
     * together with [session].
     */
    public val verification: OryVerificationHandle? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is OryRegistrationResult &&
            identity == other.identity &&
            session == other.session &&
            verification == other.verification

    override fun hashCode(): Int = Objects.hash(identity, session, verification)

    override fun toString(): String =
        "OryRegistrationResult(identity=$identity, session=$session, " +
            "verification=$verification)"
}
