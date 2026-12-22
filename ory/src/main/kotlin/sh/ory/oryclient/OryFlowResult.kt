package sh.ory.oryclient

/**
 * The outcome of submitting a flow. Server-side validation feedback is not an
 * exception: it comes back as [Pending] carrying the flow to re-render (with
 * its messages), mirroring Ory's 400-with-flow contract.
 *
 * A `when` over the result can be exhaustive. A new outcome, such as a sign-in
 * that continues in the browser, would add a subtype, which the changelog lists
 * as a breaking change.
 */
public sealed interface OryFlowResult<out T> {

    /**
     * The flow completed.
     *
     * @property value What the flow produced, for example the session of a login.
     */
    public data class Success<T>(val value: T) : OryFlowResult<T>

    /**
     * The flow needs more input. Render [flow] again, with its messages, and submit it.
     *
     * A wrong password or one-time code ends here too, not in an exception. In
     * login, registration, recovery and verification flows the reason is in
     * [OryFlow.messages], for example [OryUiMessageId.InvalidCredentials] or
     * [OryUiMessageId.LoginCodeInvalidOrAlreadyUsed].
     *
     * Feedback about one field is in that node's [OryNode.messages], for example a
     * password that is too short, or a wrong code when the user links an
     * authenticator app in a settings flow.
     *
     * @property flow The flow as the server returned it, with its next step or feedback.
     */
    public data class Pending(val flow: OryFlow) : OryFlowResult<Nothing>
}
