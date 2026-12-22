package sh.ory.oryclient

import java.util.Objects

/**
 * Options for [OryLoginFlow.createLoginFlow].
 *
 * Every option has a default, so `OryLoginFlowOptions()` starts a regular login
 * flow, the same flow `createLoginFlow()` starts. Set options in the trailing
 * block.
 *
 * Two options start a flow for the user who is already signed in, instead of a
 * new sign-in:
 *
 * - [refresh]: re-authentication. The user proves a credential again, for
 *   example before a privileged change that failed with
 *   [OryClientException.ReauthenticationRequired].
 * - [aal] set to [OryAuthenticatorAssuranceLevel.AAL2]: second-factor login, for
 *   a session that failed with [OryClientException.SecondFactorRequired].
 *
 * ```kotlin
 * try {
 *     ory.currentSession()
 * } catch (e: OryClientException.SecondFactorRequired) {
 *     val flow = ory.createLoginFlow(OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 })
 *     // Render the second-factor fields, then call submitLoginFlow.
 * }
 * ```
 *
 * Both use the stored session token, so [OryLoginFlow.createLoginFlow] throws
 * [OryClientException.NotAuthenticated] when no session is stored. The client
 * reads the options when the call starts, so changing them afterwards has no
 * effect on that call.
 *
 * @param configure Sets the options that differ from their defaults.
 */
public class OryLoginFlowOptions(configure: OryLoginFlowOptions.() -> Unit = {}) {
    /**
     * Asks the signed-in user to authenticate again, even though their session is
     * valid.
     *
     * Use it when a privileged change, such as a settings update, failed with
     * [OryClientException.ReauthenticationRequired] because the session was
     * established too long ago. A successful submit refreshes the existing session
     * instead of creating a new one. Defaults to `false`.
     */
    public var refresh: Boolean = false

    /**
     * The authenticator assurance level the flow must reach, or `null` for the
     * project's default (a first-factor sign-in).
     *
     * Set [OryAuthenticatorAssuranceLevel.AAL2] to sign the current session in
     * with a second factor. Ory accepts only [OryAuthenticatorAssuranceLevel.AAL1]
     * and [OryAuthenticatorAssuranceLevel.AAL2]; the server rejects any other
     * level. When the session already has the requested level, the server rejects
     * the flow with [OryClientException.Server] and
     * [OryErrorId.SessionAlreadyAvailable], so check
     * [OrySession.authenticatorAssuranceLevel] first. Defaults to `null`.
     */
    public var aal: OryAuthenticatorAssuranceLevel? = null

    init {
        configure()
    }

    override fun equals(other: Any?): Boolean =
        other is OryLoginFlowOptions && refresh == other.refresh && aal == other.aal

    override fun hashCode(): Int = Objects.hash(refresh, aal)

    override fun toString(): String = "OryLoginFlowOptions(refresh=$refresh, aal=$aal)"
}

/** A refresh or second-factor login acts on the stored session, so it sends that session's token. */
internal fun loginBelongsToSession(refresh: Boolean, aal: OryAuthenticatorAssuranceLevel?): Boolean =
    refresh || (aal ?: OryAuthenticatorAssuranceLevel.AAL1) >= OryAuthenticatorAssuranceLevel.AAL2

/**
 * Options for [OryRegistrationFlow.createRegistrationFlow].
 *
 * Every option has a default, so `OryRegistrationFlowOptions()` starts a regular
 * registration flow, the same flow `createRegistrationFlow()` starts. Set options
 * in the trailing block, like [OryLoginFlowOptions].
 *
 * @param configure Sets the options that differ from their defaults.
 */
public class OryRegistrationFlowOptions(configure: OryRegistrationFlowOptions.() -> Unit = {}) {
    init {
        configure()
    }

    override fun equals(other: Any?): Boolean = other is OryRegistrationFlowOptions

    override fun hashCode(): Int = OryRegistrationFlowOptions::class.hashCode()

    override fun toString(): String = "OryRegistrationFlowOptions()"
}

/**
 * Options for [OryVerificationFlow.createVerificationFlow].
 *
 * Every option has a default, so `OryVerificationFlowOptions()` starts a regular
 * verification flow, the same flow `createVerificationFlow()` starts. Set options
 * in the trailing block, like [OryLoginFlowOptions].
 *
 * @param configure Sets the options that differ from their defaults.
 */
public class OryVerificationFlowOptions(configure: OryVerificationFlowOptions.() -> Unit = {}) {
    init {
        configure()
    }

    override fun equals(other: Any?): Boolean = other is OryVerificationFlowOptions

    override fun hashCode(): Int = OryVerificationFlowOptions::class.hashCode()

    override fun toString(): String = "OryVerificationFlowOptions()"
}

/**
 * Options for [OryRecoveryFlow.createRecoveryFlow].
 *
 * Every option has a default, so `OryRecoveryFlowOptions()` starts a regular
 * recovery flow, the same flow `createRecoveryFlow()` starts. Set options in the
 * trailing block, like [OryLoginFlowOptions].
 *
 * @param configure Sets the options that differ from their defaults.
 */
public class OryRecoveryFlowOptions(configure: OryRecoveryFlowOptions.() -> Unit = {}) {
    init {
        configure()
    }

    override fun equals(other: Any?): Boolean = other is OryRecoveryFlowOptions

    override fun hashCode(): Int = OryRecoveryFlowOptions::class.hashCode()

    override fun toString(): String = "OryRecoveryFlowOptions()"
}

/**
 * Options for [OrySettingsFlow.createSettingsFlow].
 *
 * Every option has a default, so `OrySettingsFlowOptions()` starts a regular
 * settings flow, the same flow `createSettingsFlow()` starts. Set options in the
 * trailing block, like [OryLoginFlowOptions].
 *
 * @param configure Sets the options that differ from their defaults.
 */
public class OrySettingsFlowOptions(configure: OrySettingsFlowOptions.() -> Unit = {}) {
    init {
        configure()
    }

    override fun equals(other: Any?): Boolean = other is OrySettingsFlowOptions

    override fun hashCode(): Int = OrySettingsFlowOptions::class.hashCode()

    override fun toString(): String = "OrySettingsFlowOptions()"
}
