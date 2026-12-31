package sh.ory.oryclient

/**
 * The identifier of an [OryUiMessage], for example `4000006` for wrong credentials.
 *
 * The id is the stable way to recognize a message; its text is for people and may
 * be reworded. Compare it with the constants, or create an id that has no constant
 * from its number:
 *
 * ```kotlin
 * if (flow.messages.any { it.id == OryUiMessageId.InvalidCredentials }) {
 *     highlightForgotPassword()
 * }
 * if (message.id == OryUiMessageId(4000003)) showMinimumLength(message.context)
 * ```
 *
 * Deliberately not an enum: Ory adds ids over time, and an id this version does
 * not know still keeps its number. A `when` over ids needs an `else` branch.
 *
 * @property value The numeric id as sent by Ory.
 */
@JvmInline
public value class OryUiMessageId(public val value: Long) {

    override fun toString(): String = value.toString()

    public companion object {
        /**
         * The identifier or password is wrong (`4000006`). A login submit returns it
         * in the messages of [OryFlowResult.Pending], not as an exception.
         */
        public val InvalidCredentials: OryUiMessageId = OryUiMessageId(4_000_006)

        /**
         * The captcha challenge was not solved (`4000038`). A submit rejected for it
         * throws [OryClientException.CaptchaRequired].
         */
        public val CaptchaFailed: OryUiMessageId = OryUiMessageId(4_000_038)

        /** The login code is wrong or was already used (`4010008`). */
        public val LoginCodeInvalidOrAlreadyUsed: OryUiMessageId = OryUiMessageId(4_010_008)

        /** The recovery code is wrong or was already used (`4060006`). */
        public val RecoveryCodeInvalidOrAlreadyUsed: OryUiMessageId = OryUiMessageId(4_060_006)

        /** The verification code is wrong or was already used (`4070006`). */
        public val VerificationCodeInvalidOrAlreadyUsed: OryUiMessageId = OryUiMessageId(4_070_006)

        /** A login code was sent to the address the user entered (`1010014`). */
        public val LoginCodeSent: OryUiMessageId = OryUiMessageId(1_010_014)

        /**
         * A code was sent to an address of the signed-in user, for a second factor or
         * a re-authentication (`1010025`).
         */
        public val LoginCodeSentForAuthenticatedUser: OryUiMessageId = OryUiMessageId(1_010_025)

        /** A registration code was sent to the email address the user entered (`1040005`). */
        public val RegistrationCodeSent: OryUiMessageId = OryUiMessageId(1_040_005)

        /** A recovery code was sent to the email address the user entered (`1060003`). */
        public val RecoveryCodeSent: OryUiMessageId = OryUiMessageId(1_060_003)

        /**
         * A recovery code was sent to the address the message names in masked form
         * (`1060004`). Sent instead of [RecoveryCodeSent] when the project lets the
         * user choose the recovery address. The address is `masked_address` in
         * [OryUiMessage.context].
         */
        public val RecoveryCodeSentToMaskedAddress: OryUiMessageId = OryUiMessageId(1_060_004)

        /** A verification code was sent to the email address (`1080003`). */
        public val VerificationEmailCodeSent: OryUiMessageId = OryUiMessageId(1_080_003)

        /** A verification code was sent to the phone number (`1080004`). */
        public val VerificationPhoneCodeSent: OryUiMessageId = OryUiMessageId(1_080_004)
    }
}
