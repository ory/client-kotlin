package sh.ory.oryclient

/**
 * The wire name of a form field. Well-known names are available as constants;
 * any other name coming from the server is representable as-is.
 */
@JvmInline
public value class OryFieldName(public val wireName: String) {

    public companion object {
        public val Identifier: OryFieldName = OryFieldName("identifier")
        public val Password: OryFieldName = OryFieldName("password")
        public val Code: OryFieldName = OryFieldName("code")
        public val TotpCode: OryFieldName = OryFieldName("totp_code")
        public val TotpUnlink: OryFieldName = OryFieldName("totp_unlink")
        public val LookupSecretReveal: OryFieldName = OryFieldName("lookup_secret_reveal")
        public val LookupSecretRegenerate: OryFieldName = OryFieldName("lookup_secret_regenerate")
        public val LookupSecretConfirm: OryFieldName = OryFieldName("lookup_secret_confirm")
        public val LookupSecretDisable: OryFieldName = OryFieldName("lookup_secret_disable")
        public val LookupSecret: OryFieldName = OryFieldName("lookup_secret")
        public val Provider: OryFieldName = OryFieldName("provider")
        public val Method: OryFieldName = OryFieldName("method")
        public val CsrfToken: OryFieldName = OryFieldName("csrf_token")

        /**
         * The step navigation of a two-step registration, and of a recovery where
         * the user can choose the address. See [OryFlow.previousStepAction].
         */
        public val Screen: OryFieldName = OryFieldName("screen")

        /** The button that sends a new one-time code in a login or registration flow. */
        public val Resend: OryFieldName = OryFieldName("resend")

        /**
         * The address field of a recovery or verification flow. Once a code was
         * sent, a button with this name sends a new one.
         */
        public val Email: OryFieldName = OryFieldName("email")

        /**
         * The address field of a recovery flow at
         * [OryFlowState.RecoveryAwaitingAddress]: an email address or a phone
         * number.
         */
        public val RecoveryAddress: OryFieldName = OryFieldName("recovery_address")

        /**
         * A button for one of the masked recovery addresses. See
         * [OryFlow.recoveryAddressActions].
         */
        public val RecoverySelectAddress: OryFieldName = OryFieldName("recovery_select_address")

        /**
         * The field of a recovery flow at [OryFlowState.RecoveryConfirmingAddress]
         * where the user enters the chosen address in full. Once a code was sent, a
         * button with this name sends a new one.
         */
        public val RecoveryConfirmAddress: OryFieldName = OryFieldName("recovery_confirm_address")
    }
}
