package sh.ory.oryclient

import kotlinx.coroutines.flow.Flow
import sh.ory.oryclient.internal.successorOfExpiredFlow

/**
 * Everything [OryClient] can do, split by concern so a screen can depend on
 * just the slice it uses. Fake this (or a slice) in app tests.
 *
 * Some members have a default body that throws [NotImplementedError]. Override
 * the ones your test calls. A minor release may add a member without a default
 * body, and your fake must then implement it. The changelog lists it under
 * "Breaking changes".
 *
 * The `continueExpired…Flow` methods need no override: their default bodies call
 * your fake's get and create methods.
 */
public interface OryClientApi :
    OryLoginFlow,
    OryRegistrationFlow,
    OryVerificationFlow,
    OryRecoveryFlow,
    OrySettingsFlow,
    OrySessionManagement,
    OryDeviceCapabilities,
    OryDeviceEnrollment,
    OryDeviceStepUp,
    OryDeviceLogin,
    OryDeviceManagement

public interface OryLoginFlow {
    /**
     * Starts a fresh native login flow.
     *
     * Set [OryLoginFlowOptions.refresh] to re-authenticate the signed-in user, or
     * [OryLoginFlowOptions.aal] to [OryAuthenticatorAssuranceLevel.AAL2] for a
     * second-factor login. Both send the stored session token.
     *
     * @param options How the flow starts. The default starts a regular sign-in.
     * @return A renderable login [OryFlow].
     * @throws OryClientException.NotAuthenticated when [options] asks for
     *   re-authentication or a second factor and no session is stored.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun createLoginFlow(options: OryLoginFlowOptions = OryLoginFlowOptions()): OryFlow

    /**
     * Fetches an existing login flow by [id].
     *
     * Use it after process death: keep [OryFlow.id] in your `SavedStateHandle`
     * and fetch the flow again. The models are not `Parcelable` on purpose. To
     * continue after [OryClientException.FlowExpired], call
     * [continueExpiredLoginFlow] instead.
     *
     * @param id The flow's id.
     * @return The renderable login [OryFlow].
     * @throws OryClientException.FlowExpired when that flow expired as well.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun getLoginFlow(id: String): OryFlow = throw NotImplementedError("getLoginFlow")

    /**
     * Submits the flow with the user's [values], pressing [action] (one of
     * [OryFlow.actions]). On success the session token is stored. Server-side
     * validation feedback returns [OryFlowResult.Pending] with the flow to
     * re-render.
     *
     * A wrong identifier, password or code is such feedback, not an exception. Show
     * the returned flow again and read the reason from its messages:
     *
     * ```kotlin
     * val result = ory.submitLoginFlow(flow, values, action)
     * if (result is OryFlowResult.Pending) {
     *     val wrongCredentials = result.flow.messages
     *         .firstOrNull { it.id == OryUiMessageId.InvalidCredentials }
     *     passwordError = wrongCredentials?.localizedText(context)
     * }
     * ```
     *
     * A re-authentication ([OryFlow.isRefresh]) or second-factor login
     * ([OryFlow.requestedAal] of [OryAuthenticatorAssuranceLevel.AAL2]) sends the
     * stored session token, and success upgrades that session: its
     * [OrySession.authenticatedAt] or [OrySession.authenticatorAssuranceLevel]
     * changes.
     *
     * @param flow The flow from [createLoginFlow] or [getLoginFlow], or from a prior
     *   [OryFlowResult.Pending].
     * @param values The user's entries, from [OryFlow.makeValues].
     * @param action The submit button the user pressed, from [OryFlow.actions].
     * @return [OryFlowResult.Success] when signed in, or [OryFlowResult.Pending] to
     *   re-render, for example with [OryUiMessageId.InvalidCredentials] after a wrong
     *   password.
     * @throws OryClientException.NotAuthenticated when the flow belongs to a
     *   session and no session is stored.
     * @throws OryClientException.AddressVerificationRequired when the credentials
     *   are correct but the project requires a verified address first. Open the
     *   verification flow it names, then let the user sign in again.
     * @throws OryClientException.CaptchaRequired when the project protects the flow
     *   with a captcha, which the client cannot show.
     * @throws OryClientException.Server for other errors the server reports
     *   instead of the flow, with their [OryErrorId], for example
     *   [OryErrorId.SessionAlreadyAvailable] when a second-factor flow is submitted
     *   after the session already reached that level.
     */
    public suspend fun submitLoginFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryLoginResult>

    /**
     * Continues a login flow that expired, with the flow to show next.
     *
     * Returns the replacement the server prepared. When it named none, that
     * replacement is gone as well, or it is not the re-authentication that [options]
     * ask for, it creates a new flow with [options].
     *
     * ```kotlin
     * try {
     *     result = ory.submitLoginFlow(flow, values, action)
     * } catch (e: OryClientException.FlowExpired) {
     *     flow = ory.continueExpiredLoginFlow(
     *         e.replacementFlowId,
     *         options, // The options you created the expired flow with.
     *     )
     *     values = flow.makeValues(keeping = values)
     * }
     * ```
     *
     * The replacement says in its [OryFlow.messages] that the previous attempt took
     * too long. A new flow does not: when the returned [OryFlow.id] is not
     * [replacementFlowId], show the exception's
     * [OryClientException.localizedDescription] yourself.
     *
     * @param replacementFlowId The id from
     *   [OryClientException.FlowExpired.replacementFlowId].
     * @param options The options you created the expired flow with. Leave them
     *   out only for a regular sign-in.
     * @return The login [OryFlow] to render next.
     * @throws OryClientException.NotAuthenticated when [options] belong to a
     *   signed-in user and no session is stored.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun continueExpiredLoginFlow(
        replacementFlowId: String?,
        options: OryLoginFlowOptions = OryLoginFlowOptions(),
    ): OryFlow = successorOfExpiredFlow(
        replacementFlowId = replacementFlowId,
        get = ::getLoginFlow,
        create = { createLoginFlow(options) },
        keepsOptions = { it.isRefresh == options.refresh },
    )
}

public interface OryRegistrationFlow {
    /**
     * Starts a fresh native registration flow.
     *
     * The returned [OryFlow] describes the fields to collect — the identity's
     * traits (defined by your project's identity schema) plus a credential such
     * as a password. Render its [OryFlow.nodes] and [OryFlow.actions], then call
     * [submitRegistrationFlow].
     *
     * @param options How the flow starts. The default starts a regular registration.
     * @return A renderable registration [OryFlow].
     * @throws OryClientException on network or server failure.
     */
    public suspend fun createRegistrationFlow(
        options: OryRegistrationFlowOptions = OryRegistrationFlowOptions(),
    ): OryFlow

    /**
     * Fetches an existing registration flow by [id], for example one whose
     * [OryFlow.id] you kept in a `SavedStateHandle` across process death. To
     * continue after [OryClientException.FlowExpired], call
     * [continueExpiredRegistrationFlow] instead.
     *
     * @param id The flow's id.
     * @return The renderable registration [OryFlow].
     * @throws OryClientException.FlowExpired when that flow expired as well.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun getRegistrationFlow(id: String): OryFlow = throw NotImplementedError("getRegistrationFlow")

    /**
     * Submits the flow with the user's [values], pressing [action] (one of
     * [OryFlow.actions]). Hidden fields are included automatically.
     *
     * On success returns [OryFlowResult.Success] with an [OryRegistrationResult]:
     * its [OryRegistrationResult.session] is set (and its token already stored)
     * only when the project signs the user in right after registration, and
     * [OryRegistrationResult.verification] is set when the project asks the user to
     * verify the address. Both can be set at once. Server-side validation feedback
     * returns [OryFlowResult.Pending] with the flow to re-render.
     *
     * @throws OryClientException.CaptchaRequired when the project protects the flow
     *   with a captcha, which the client cannot show.
     * @throws OryClientException on other network, storage or server failures.
     */
    public suspend fun submitRegistrationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRegistrationResult>

    /**
     * Continues a registration flow that expired, with the flow to show
     * next.
     *
     * Returns the replacement the server prepared. When it named none, or that
     * replacement is gone as well, it creates a new flow with [options].
     *
     * ```kotlin
     * try {
     *     result = ory.submitRegistrationFlow(flow, values, action)
     * } catch (e: OryClientException.FlowExpired) {
     *     flow = ory.continueExpiredRegistrationFlow(e.replacementFlowId)
     *     values = flow.makeValues(keeping = values)
     * }
     * ```
     *
     * The replacement says in its [OryFlow.messages] that the previous attempt took
     * too long. A new flow does not: when the returned [OryFlow.id] is not
     * [replacementFlowId], show the exception's
     * [OryClientException.localizedDescription] yourself.
     *
     * @param replacementFlowId The id from
     *   [OryClientException.FlowExpired.replacementFlowId].
     * @param options The options you created the expired flow with.
     * @return The registration [OryFlow] to render next.
     * @throws OryClientException on network or server failure.
     */
    public suspend fun continueExpiredRegistrationFlow(
        replacementFlowId: String?,
        options: OryRegistrationFlowOptions = OryRegistrationFlowOptions(),
    ): OryFlow = successorOfExpiredFlow(
        replacementFlowId = replacementFlowId,
        get = ::getRegistrationFlow,
        create = { createRegistrationFlow(options) },
    )
}

public interface OryVerificationFlow {
    /**
     * Starts a fresh native verification flow (to verify an email or phone).
     *
     * @param options How the flow starts. The default starts a regular verification.
     * @return A renderable verification [OryFlow].
     * @throws OryClientException on network or server failure.
     */
    public suspend fun createVerificationFlow(
        options: OryVerificationFlowOptions = OryVerificationFlowOptions(),
    ): OryFlow

    /**
     * Fetches an existing verification flow by [id] — for example the one a
     * registration surfaced in [OryRegistrationResult.verification].
     *
     * @param id The [OryVerificationHandle.flowId].
     * @return The renderable verification [OryFlow].
     * @throws OryClientException.FlowExpired when the flow expired; continue with
     *   [continueExpiredVerificationFlow].
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun getVerificationFlow(id: String): OryFlow

    /**
     * Submits the flow with the user's [values], pressing [action] (one of
     * [OryFlow.actions]).
     *
     * Verification is multi-step: submitting the address sends a code, and
     * submitting the code verifies it. Each intermediate step returns
     * [OryFlowResult.Pending] with the flow to re-render (now showing the code
     * field, or messages); a completed verification returns [OryFlowResult.Success].
     * A wrong code is [OryFlowResult.Pending] with
     * [OryUiMessageId.VerificationCodeInvalidOrAlreadyUsed], not an exception.
     *
     * @throws OryClientException.CaptchaRequired when the project protects the flow
     *   with a captcha, which the client cannot show.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun submitVerificationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryVerificationResult>

    /**
     * Continues a verification flow that expired, with the flow to show
     * next.
     *
     * Returns the replacement the server prepared. When it named none, or that
     * replacement is gone as well, it creates a new flow with [options].
     *
     * ```kotlin
     * val flow = try {
     *     ory.getVerificationFlow(verification.flowId)
     * } catch (e: OryClientException.FlowExpired) {
     *     // The user opened the verification too late.
     *     ory.continueExpiredVerificationFlow(e.replacementFlowId)
     * }
     * ```
     *
     * The replacement says in its [OryFlow.messages] that the previous attempt took
     * too long. A new flow does not: when the returned [OryFlow.id] is not
     * [replacementFlowId], show the exception's
     * [OryClientException.localizedDescription] yourself.
     *
     * @param replacementFlowId The id from
     *   [OryClientException.FlowExpired.replacementFlowId].
     * @param options The options you created the expired flow with.
     * @return The verification [OryFlow] to render next.
     * @throws OryClientException on network or server failure.
     */
    public suspend fun continueExpiredVerificationFlow(
        replacementFlowId: String?,
        options: OryVerificationFlowOptions = OryVerificationFlowOptions(),
    ): OryFlow = successorOfExpiredFlow(
        replacementFlowId = replacementFlowId,
        get = ::getVerificationFlow,
        create = { createVerificationFlow(options) },
    )
}

/**
 * Recovering access to an account with a one-time code sent to an email address
 * or a phone number, when the user forgot their password.
 */
public interface OryRecoveryFlow {
    /**
     * Starts a fresh native recovery flow.
     *
     * The returned [OryFlow] asks for the address to recover. Render its
     * [OryFlow.nodes] and [OryFlow.actions], then call [submitRecoveryFlow].
     *
     * @param options How the flow starts. The default starts a regular recovery.
     * @return A renderable recovery [OryFlow].
     * @throws OryClientException on network or server failure.
     */
    public suspend fun createRecoveryFlow(options: OryRecoveryFlowOptions = OryRecoveryFlowOptions()): OryFlow

    /**
     * Fetches an existing recovery flow by [id], for example one whose
     * [OryFlow.id] you kept in a `SavedStateHandle` across process death. To
     * continue after [OryClientException.FlowExpired], call
     * [continueExpiredRecoveryFlow] instead.
     *
     * @param id The flow's id.
     * @return The renderable recovery [OryFlow].
     * @throws OryClientException.FlowExpired when that flow expired as well.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun getRecoveryFlow(id: String): OryFlow = throw NotImplementedError("getRecoveryFlow")

    /**
     * Submits the flow with the user's [values], pressing [action] (one of
     * [OryFlow.actions]). Hidden fields are included automatically.
     *
     * Recovery is multi-step, and Ory decides the steps. Each one returns
     * [OryFlowResult.Pending] with the flow to render next, so follow
     * [OryFlow.state] and do not assume that every step appears:
     *
     * 1. [OryFlowState.RecoveryAwaitingAddress]: the user enters a recovery
     *    address of the account.
     * 2. [OryFlowState.RecoveryAwaitingAddressChoice]: the user picks where to
     *    send the code from the account's masked addresses,
     *    [OryFlow.recoveryAddressActions]. Skipped when the account has no other
     *    address than the one entered.
     * 3. [OryFlowState.RecoveryConfirmingAddress]: the user enters the picked
     *    address in full. Skipped when they picked the address they entered in
     *    step 1.
     * 4. [OryFlowState.RecoveryAwaitingCode]: the user enters the code.
     *    [OryFlow.resendCodeAction] sends a new one.
     *
     * [OryFlow.previousStepAction] goes back from steps 3 and 4. Ory does not
     * tell whether an address is right: an unknown one in step 1, or a wrong one
     * in step 3, leads to step 4 as well, and no code arrives. So keep the way
     * back visible there.
     *
     * A project that does not let the user choose the address has two steps
     * instead: [OryFlowState.ChooseMethod] asks for the email address and
     * [OryFlowState.SentEmail] for the code. New Ory Network projects use the four
     * steps above. Rendering [OryFlow.nodes] and [OryFlow.actions] covers both.
     *
     * A wrong code returns the same step with
     * [OryUiMessageId.RecoveryCodeInvalidOrAlreadyUsed]. After too many wrong
     * codes the returned flow is a new one that starts at the address and says why
     * in its [OryFlow.messages]. The same happens when the code of a completed flow
     * is sent again more than a few seconds later. A new code, "Back" or another
     * code in a completed flow returns that flow in [OryFlowState.PassedChallenge]
     * with [OryUiMessageId.RecoveryCodeInvalidOrAlreadyUsed]; it cannot complete
     * again, so start a new recovery flow.
     *
     * On success the user is signed into a privileged session — its token is
     * already stored — and [OryFlowResult.Success] carries an
     * [OryRecoveryResult] whose [OryRecoveryResult.settings] points to the
     * settings flow for choosing a new password.
     *
     * The project must enable the `use_continue_with_transitions` feature flag;
     * otherwise the server cannot hand the session to a native app and the call
     * throws [OryClientException.Server] with status 422.
     *
     * ```kotlin
     * val addressField = if (flow.state == OryFlowState.RecoveryAwaitingAddress) {
     *     OryFieldName.RecoveryAddress
     * } else {
     *     OryFieldName.Email
     * }
     * val values = flow.makeValues().with(addressField, address)
     * val result = ory.submitRecoveryFlow(flow, values, flow.actions.first { it.value == "code" })
     * ```
     *
     * @param flow The flow from [createRecoveryFlow], or from a prior
     *   [OryFlowResult.Pending].
     * @param values The user's entries, from [OryFlow.makeValues].
     * @param action The submit button the user pressed, from [OryFlow.actions].
     * @return [OryFlowResult.Success] when recovered, or [OryFlowResult.Pending]
     *   for the next step.
     * @throws OryClientException.FlowExpired when the flow expired; continue with
     *   [continueExpiredRecoveryFlow].
     * @throws OryClientException.CaptchaRequired when the project protects the flow
     *   with a captcha, which the client cannot show.
     * @throws OryClientException.Storage when the session token cannot be stored.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun submitRecoveryFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRecoveryResult>

    /**
     * Continues a recovery flow that expired, with the flow to show
     * next.
     *
     * Returns the replacement the server prepared. When it named none, or that
     * replacement is gone as well, it creates a new flow with [options].
     *
     * ```kotlin
     * try {
     *     result = ory.submitRecoveryFlow(flow, values, action)
     * } catch (e: OryClientException.FlowExpired) {
     *     flow = ory.continueExpiredRecoveryFlow(e.replacementFlowId)
     *     values = flow.makeValues(keeping = values)
     * }
     * ```
     *
     * The replacement says in its [OryFlow.messages] that the previous attempt took
     * too long. A new flow does not: when the returned [OryFlow.id] is not
     * [replacementFlowId], show the exception's
     * [OryClientException.localizedDescription] yourself.
     *
     * @param replacementFlowId The id from
     *   [OryClientException.FlowExpired.replacementFlowId].
     * @param options The options you created the expired flow with.
     * @return The recovery [OryFlow] to render next.
     * @throws OryClientException on network or server failure.
     */
    public suspend fun continueExpiredRecoveryFlow(
        replacementFlowId: String?,
        options: OryRecoveryFlowOptions = OryRecoveryFlowOptions(),
    ): OryFlow = successorOfExpiredFlow(
        replacementFlowId = replacementFlowId,
        get = ::getRecoveryFlow,
        create = { createRecoveryFlow(options) },
    )
}

/**
 * Managing the signed-in user's account: change the password, update profile
 * traits, and manage authentication factors. Every call needs a stored session.
 */
public interface OrySettingsFlow {
    /**
     * Starts a fresh native settings flow for the signed-in user.
     *
     * The returned [OryFlow] can offer several sections, grouped by
     * [OryNode.group] (for example profile and password), each with its own
     * action in [OryFlow.actions].
     *
     * @param options How the flow starts. The default starts a regular settings flow.
     * @return A renderable settings [OryFlow].
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException.SessionExpired when the server rejects the stored token.
     * @throws OryClientException.SecondFactorRequired when the project requires the
     *   highest assurance level available for settings and the session has not
     *   completed the account's second factor. Complete a login flow with
     *   `aal = OryAuthenticatorAssuranceLevel.AAL2`, then retry.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun createSettingsFlow(options: OrySettingsFlowOptions = OrySettingsFlowOptions()): OryFlow

    /**
     * Fetches an existing settings flow by [id] — for example the one recovery
     * surfaced in [OryRecoveryResult.settings] to set a new password.
     *
     * @param id The [OrySettingsHandle.flowId].
     * @return The renderable settings [OryFlow].
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException.FlowExpired when the flow expired; continue with
     *   [continueExpiredSettingsFlow].
     * @throws OryClientException.SecondFactorRequired when the project requires the
     *   highest assurance level available for settings and the session has not
     *   completed the account's second factor. Complete a login flow with
     *   `aal = OryAuthenticatorAssuranceLevel.AAL2`, then retry.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun getSettingsFlow(id: String): OryFlow

    /**
     * Submits the fields for one settings section, pressing that section's
     * [action] (one of [OryFlow.actions]). Hidden fields are included
     * automatically.
     *
     * An accepted change returns [OryFlowResult.Success] with the identity the
     * server stored and the section that changed, in
     * [OrySettingsResult.changedMethod]. When the project asks the user to verify a
     * changed address, it also carries [OrySettingsResult.verification]. Depending
     * on the project, the change is applied once that verification completes or is
     * already saved with the new address unverified; see
     * [OrySettingsResult.identity]. Complete the verification flow either way.
     * Validation feedback returns [OryFlowResult.Pending] with the flow to
     * re-render.
     *
     * ```kotlin
     * val values = flow.makeValues()
     *     .with(OryFieldName.Password, newPassword)
     * val result = ory.submitSettingsFlow(flow, values, flow.actions.first { it.value == "password" })
     * ```
     *
     * @param flow The flow from [createSettingsFlow] or [getSettingsFlow], or from
     *   a prior [OryFlowResult.Pending].
     * @param values The user's entries, from [OryFlow.makeValues].
     * @param action The submit button the user pressed, from [OryFlow.actions].
     * @return [OryFlowResult.Success] when saved, or [OryFlowResult.Pending] to
     *   re-render.
     * @throws OryClientException.ReauthenticationRequired when the change needs a
     *   more recent sign-in. The user stays signed in; have them prove their
     *   credential again, then retry.
     * @throws OryClientException.SecondFactorRequired when the project requires the
     *   highest assurance level available for settings and the session has not
     *   completed the account's second factor. Complete a login flow with
     *   `aal = OryAuthenticatorAssuranceLevel.AAL2`, then retry.
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun submitSettingsFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OrySettingsResult>

    /**
     * Continues a settings flow that expired, with the flow to show
     * next.
     *
     * Returns the replacement the server prepared. When it named none, or that
     * replacement is gone as well, it creates a new flow with [options].
     *
     * ```kotlin
     * try {
     *     result = ory.submitSettingsFlow(flow, values, action)
     * } catch (e: OryClientException.FlowExpired) {
     *     flow = ory.continueExpiredSettingsFlow(e.replacementFlowId)
     *     values = flow.makeValues(keeping = values)
     * }
     * ```
     *
     * The replacement says in its [OryFlow.messages] that the previous attempt took
     * too long. A new flow does not: when the returned [OryFlow.id] is not
     * [replacementFlowId], show the exception's
     * [OryClientException.localizedDescription] yourself.
     *
     * @param replacementFlowId The id from
     *   [OryClientException.FlowExpired.replacementFlowId].
     * @param options The options you created the expired flow with.
     * @return The settings [OryFlow] to render next.
     * @throws OryClientException for the same reasons as [createSettingsFlow].
     */
    public suspend fun continueExpiredSettingsFlow(
        replacementFlowId: String?,
        options: OrySettingsFlowOptions = OrySettingsFlowOptions(),
    ): OryFlow = successorOfExpiredFlow(
        replacementFlowId = replacementFlowId,
        get = ::getSettingsFlow,
        create = { createSettingsFlow(options) },
    )
}

/** Reading, observing and ending the current session. */
public interface OrySessionManagement {
    /**
     * The client's authentication state: first the current state, then every change.
     *
     * The state changes whenever the client stores or clears the session token: a sign-in,
     * registration, recovery or device sign-in stores one; [logout] clears it, and so does
     * [currentSession] when the server rejects the token. While signed in, it also changes when
     * the client learns that a second factor is pending or that this device's PIN is locked; see
     * [OryAuthenticationState.SignedIn]. Use it to leave your app on sign-out from anywhere, and
     * to pick the first screen on launch, without polling.
     *
     * ```kotlin
     * // In a ViewModel. The collection ends with viewModelScope.
     * viewModelScope.launch {
     *     ory.authenticationState.collect { state ->
     *         when (state) {
     *             OryAuthenticationState.SignedOut -> route = Route.SignIn
     *             is OryAuthenticationState.SignedIn ->
     *                 if (route == Route.Launch) route = routeForStoredSession()
     *         }
     *     }
     * }
     * ```
     *
     * Semantics:
     * - Every collector sees the same state, so several parts of an app can collect it at once.
     *   Cancelling the collecting coroutine stops only that collector.
     * - The first value is the current state. On first use the client reads the stored token; if
     *   that read fails, for example because the storage is not available yet, the state is
     *   [OryAuthenticationState.SignedOut] until a later read or write succeeds. Nothing is sent
     *   before that read, so a launch screen never sees a placeholder.
     * - A value is sent only when the state changes. Replacing the token alone, without a change
     *   to [OryAuthenticationState.SignedIn], sends nothing.
     * - A collector that falls behind receives the latest state, not every intermediate one, as
     *   with a `StateFlow`.
     * - The state reflects changes made through this client. Clients that share one
     *   [OrySessionStorage] do not see each other's changes, so create one client and share it.
     *
     * To hold the state in a `StateFlow`, for example for Compose, convert it in a scope you own:
     * `ory.authenticationState.stateIn(viewModelScope, SharingStarted.Eagerly, null)`. The `null`
     * stands for "not read yet".
     *
     * This is a `Flow`, not a `StateFlow`, because the first value needs a read from
     * [OrySessionStorage], which suspends; a `StateFlow` would need a value before that read.
     *
     * [OryAuthenticationState.SignedIn] means a token is stored, not that the journey is
     * complete. Recovery stores the token before the user sets a new password, and a sign-in can
     * still need a verification. Let the journey's own result decide when to show your app.
     */
    public val authenticationState: Flow<OryAuthenticationState>
        get() = throw NotImplementedError("authenticationState")

    /**
     * The client's authentication state right now: the value [authenticationState] sent last.
     *
     * Read it when a journey ends, to route on what the client learned from it without waiting
     * for a collector. A sign-in updates the state before it returns, so the value already
     * reflects that sign-in:
     *
     * ```kotlin
     * is OryFlowResult.Success -> {
     *     val state = ory.currentAuthenticationState()
     *     val step = (state as? OryAuthenticationState.SignedIn)?.pendingStep
     *     when {
     *         state == OryAuthenticationState.SignedOut -> showSignIn()
     *         step == null -> showApp(result.value.session)
     *         step is OryPendingStep.SecondFactorEnrollment -> showEnrollment(step.settings)
     *         else -> showSecondFactor()
     *     }
     * }
     * ```
     *
     * On first use the client reads the stored token, as for [authenticationState]. A failed read
     * counts as [OryAuthenticationState.SignedOut]; this function does not throw.
     *
     * @return The current [OryAuthenticationState].
     */
    public suspend fun currentAuthenticationState(): OryAuthenticationState =
        throw NotImplementedError("currentAuthenticationState")

    /**
     * The current session, checked against the server. Throws
     * [OryClientException.NotAuthenticated] when no token is stored and
     * [OryClientException.SessionExpired] (clearing the stored token) when the
     * server rejects it.
     *
     * A success clears a pending step in [authenticationState].
     * [OryClientException.SecondFactorRequired] and
     * [OryClientException.SecondFactorEnrollmentRequired] keep the token and set
     * [OryAuthenticationState.SignedIn.pendingStep].
     */
    public suspend fun currentSession(): OrySession

    /**
     * Revokes the session server-side and clears the stored token. The local
     * token is cleared even when it cannot be read, when the server call fails, or
     * when the calling coroutine is cancelled before the server answers, for
     * example because its `viewModelScope` ended; the failure or the
     * `CancellationException` is still thrown afterwards. Either way
     * [authenticationState] becomes [OryAuthenticationState.SignedOut].
     *
     * After a failure or a cancellation the session can still be active on the
     * server until it expires.
     *
     * @throws OryClientException.Storage when the stored token cannot be read, so it
     *   is cleared but not revoked, or cannot be cleared, so it stays on this device.
     * @throws OryClientException when the server call fails.
     */
    public suspend fun logout()
}
