package sh.ory.oryclient

/**
 * The step a flow is at, as Ory reports it, for example [ChooseMethod] before
 * the user picked a method, or [SentEmail] after Ory emailed a one-time code.
 *
 * Read it from [OryFlow.state] together with [OryFlow.activeMethod] to decide
 * which screen to show:
 *
 * ```kotlin
 * when {
 *     flow.activeMethod == OryNodeGroup.Code && flow.state == OryFlowState.SentEmail -> askForCode()
 *     flow.activeMethod == OryNodeGroup.Code && flow.state == OryFlowState.ChooseMethod -> askForAddress()
 *     else -> renderForm(flow.nodes)
 * }
 * ```
 *
 * Ory marks this field as experimental and may add values. An open set: a state
 * added by a newer Ory version keeps its wire [value]. Compare with the
 * constants and fall back to rendering the form for anything else, including a
 * `null` state. A `when` over states needs an `else` branch.
 *
 * @property value The state as Ory sends it, for example `sent_email`.
 */
@JvmInline
public value class OryFlowState(public val value: String) {

    override fun toString(): String = value

    public companion object {
        /**
         * The user has not chosen a method yet, or a code method still needs the
         * address to send to. The first state of login, registration and
         * verification flows, and of a recovery flow unless the project lets the
         * user choose a recovery address (then [RecoveryAwaitingAddress]).
         */
        public val ChooseMethod: OryFlowState = OryFlowState("choose_method")

        /** Ory sent a one-time code or a link to the user's address. Show the code field. */
        public val SentEmail: OryFlowState = OryFlowState("sent_email")

        /**
         * The user entered a valid code or opened a valid link. A recovery flow
         * continues with a settings flow; a verification flow is complete.
         */
        public val PassedChallenge: OryFlowState = OryFlowState("passed_challenge")

        /** A settings flow that shows its form. The first state of every settings flow. */
        public val ShowForm: OryFlowState = OryFlowState("show_form")

        /** A settings flow whose last change was saved. */
        public val Success: OryFlowState = OryFlowState("success")

        /**
         * A recovery flow that waits for a recovery address of the account. The
         * first step when the project lets the user choose a recovery address.
         */
        public val RecoveryAwaitingAddress: OryFlowState = OryFlowState("recovery_awaiting_address")

        /**
         * A recovery flow that waits for the user to choose one of several recovery
         * addresses. Show [OryFlow.recoveryAddressActions].
         */
        public val RecoveryAwaitingAddressChoice: OryFlowState = OryFlowState("recovery_awaiting_address_choice")

        /** A recovery flow that waits for the user to enter the masked address they chose in full. */
        public val RecoveryConfirmingAddress: OryFlowState = OryFlowState("recovery_confirming_address")

        /**
         * A recovery flow that waits for the code sent to the recovery address. Ory
         * also shows this step for an address it does not know, and sends no code
         * then.
         */
        public val RecoveryAwaitingCode: OryFlowState = OryFlowState("recovery_awaiting_code")
    }
}
