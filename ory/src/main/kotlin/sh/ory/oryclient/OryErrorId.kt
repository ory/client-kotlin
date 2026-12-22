package sh.ory.oryclient

/**
 * The machine-readable identifier Ory attaches to an error response, for example
 * `session_aal2_required`.
 *
 * This is the stable way to tell server conditions apart; the message text is
 * for people and may be reworded. [OryClientException] already has a subclass
 * for each condition an app must act on, so use this only for a distinction the
 * client does not model:
 *
 * ```kotlin
 * catch (e: OryClientException.Server) {
 *     if (e.errorId == OryErrorId.IdentityDisabled) showAccountSuspended()
 * }
 * ```
 *
 * Deliberately not an enum: Ory adds ids over time, and an id this version does
 * not know still keeps its wire value.
 *
 * @property value The id as sent by Ory.
 */
@JvmInline
public value class OryErrorId(public val value: String) {

    override fun toString(): String = value

    public companion object {
        /**
         * The session is valid but too old for a privileged change. Surfaces as
         * [OryClientException.ReauthenticationRequired].
         */
        public val SessionRefreshRequired: OryErrorId = OryErrorId("session_refresh_required")

        /** The flow expired. Surfaces as [OryClientException.FlowExpired]. */
        public val SelfServiceFlowExpired: OryErrorId = OryErrorId("self_service_flow_expired")

        /** The flow was replaced by a newer one, typically because it was continued twice. */
        public val SelfServiceFlowReplaced: OryErrorId = OryErrorId("self_service_flow_replaced")

        /** The requested flow is not enabled for this project. */
        public val SelfServiceFlowDisabled: OryErrorId = OryErrorId("self_service_flow_disabled")

        /** The flow can only continue in a browser. */
        public val BrowserLocationChangeRequired: OryErrorId = OryErrorId("browser_location_change_required")

        /**
         * A session already exists, so this flow cannot continue, for example a
         * second-factor login submitted after the session already reached that level.
         */
        public val SessionAlreadyAvailable: OryErrorId = OryErrorId("session_already_available")

        /**
         * The project requires a verified email address or phone number before signing
         * in. Surfaces as [OryClientException.AddressVerificationRequired] when the
         * server names the verification flow.
         */
        public val SessionVerifiedAddressRequired: OryErrorId = OryErrorId("session_verified_address_required")

        /** A first factor is required before a second one can be added. */
        public val SessionAal1Required: OryErrorId = OryErrorId("session_aal1_required")

        /** A second factor is required. Surfaces as [OryClientException.SecondFactorRequired]. */
        public val SessionAal2Required: OryErrorId = OryErrorId("session_aal2_required")

        /**
         * A second factor must be enrolled first. Surfaces as
         * [OryClientException.SecondFactorEnrollmentRequired].
         */
        public val SessionAal2EnrollmentRequired: OryErrorId = OryErrorId("session_aal2_enrollment_required")

        /**
         * The session must sign in with a specific credential before it can be used,
         * for example to link a sign-in method. The session stays valid. Surfaces as
         * [OryClientException.Server] with status 403.
         */
        public val SessionCredentialRequired: OryErrorId = OryErrorId("session_credential_required")

        /** No active session. Surfaces as [OryClientException.SessionExpired]. */
        public val SessionInactive: OryErrorId = OryErrorId("session_inactive")

        /** The requested return URL is not on the project's allow list. */
        public val SelfServiceFlowReturnToForbidden: OryErrorId =
            OryErrorId("self_service_flow_return_to_forbidden")

        /** The flow was started by a different identity than the one continuing it. */
        public val SecurityIdentityMismatch: OryErrorId = OryErrorId("security_identity_mismatch")

        /** The account is disabled. The app cannot fix this; direct the user to support. */
        public val IdentityDisabled: OryErrorId = OryErrorId("identity_disabled")

        /** CSRF validation failed. Native flows do not use CSRF cookies, so this is unexpected. */
        public val SecurityCsrfViolation: OryErrorId = OryErrorId("security_csrf_violation")
    }
}
