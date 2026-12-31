package sh.ory.oryclient

import java.time.Instant
import java.util.Base64
import java.util.Objects
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The kind of self-service flow a screen is driving. */
public enum class OryFlowKind {
    LOGIN,
    REGISTRATION,
    RECOVERY,
    VERIFICATION,
    SETTINGS,
}

/**
 * A server-driven self-service flow. [nodes] contains only the renderable
 * elements (hidden inputs are folded into the submission automatically);
 * [actions] contains the submit/button fields to render as buttons.
 *
 * Two flows are equal when every value matches, including the hidden submission
 * values. A flow returned by a submit is a new value even when its [id] is the
 * same, so a UI that compares flows sees each new step or message.
 *
 * @property id The flow id. Fetch the flow again by this id, for example after
 *   process death.
 * @property kind Which kind of flow this is.
 * @property expiresAt When the flow expires, or `null` when the server sends no
 *   expiry.
 * @property messages Messages about the whole flow, such as invalid credentials.
 * @property nodes The elements to render, in server order.
 * @property actions The buttons to render. Pass the one the user pressed to the
 *   submit call.
 * @property activeMethod The method the user is in the middle of, for example
 *   [OryNodeGroup.Code] after Ory sent a one-time code, or
 *   [OryNodeGroup.IdentifierFirst] after the identifier step of an
 *   identifier-first login. `null` before the user chose a method. A method this
 *   version has no constant for keeps its wire value.
 * @property state The step the flow is at, for example [OryFlowState.SentEmail]
 *   after Ory emailed a one-time code. `null` when the server sends none.
 * @property submittedIdentifier The identifier the user entered on the first
 *   step of an identifier-first login, once the flow is past that step. `null`
 *   on the identifier step and in every other flow. On the second step Ory shows
 *   only the methods of that account and no identifier field: show the
 *   identifier, for example "Signing in as alex@example.com", with a way to
 *   start a new login flow to change it.
 * @property requestedAal The assurance level a login flow must reach, for
 *   example [OryAuthenticatorAssuranceLevel.AAL2] for a second-factor login.
 *   `null` for other flow kinds.
 * @property isRefresh Whether a login flow re-authenticates the signed-in user.
 *   Always `false` for other flow kinds. Use it with [requestedAal] to title the
 *   screen, for example "Confirm it's you" instead of "Sign in".
 * @property firstFactorDeviceMethods The device keys that can sign in to this
 *   project without a password, as a login or settings flow that offers device
 *   authentication lists them. In a login flow, offer "Sign in with this device"
 *   when it contains the method of the key this device holds; see
 *   [OryDeviceEnrollment.deviceEnrollment]. In a settings flow, it tells before
 *   enrolling whether the key will sign in without a password. Empty in other
 *   flows, when device keys are not a first factor, or when Ory does not say;
 *   every enrolled key still works as a second factor.
 * @property requiresCaptcha Whether the project protects this flow with a captcha
 *   challenge. The client cannot show or solve the challenge, so a submit of such
 *   a flow throws [OryClientException.CaptchaRequired]. Check it before you render
 *   a login, registration, recovery or verification flow, and tell the user that
 *   the form is not available in the app.
 */
public class OryFlow internal constructor(
    public val id: String,
    public val kind: OryFlowKind,
    public val expiresAt: Instant?,
    public val messages: List<OryUiMessage>,
    public val nodes: List<OryNode>,
    public val actions: List<OryInputField>,
    public val activeMethod: OryNodeGroup?,
    public val state: OryFlowState?,
    public val submittedIdentifier: String?,
    public val requestedAal: OryAuthenticatorAssuranceLevel?,
    public val isRefresh: Boolean,
    public val firstFactorDeviceMethods: Set<OryDeviceAuthenticationMethod>,
    public val requiresCaptcha: Boolean,
    internal val submission: OrySubmission,
) {
    /** Creates a flow without submission data, for tests and previews. */
    public constructor(
        id: String,
        kind: OryFlowKind,
        expiresAt: Instant? = null,
        messages: List<OryUiMessage> = emptyList(),
        nodes: List<OryNode> = emptyList(),
        actions: List<OryInputField> = emptyList(),
        activeMethod: OryNodeGroup? = null,
        state: OryFlowState? = null,
        submittedIdentifier: String? = null,
        requestedAal: OryAuthenticatorAssuranceLevel? = null,
        isRefresh: Boolean = false,
        firstFactorDeviceMethods: Set<OryDeviceAuthenticationMethod> = emptySet(),
        requiresCaptcha: Boolean = false,
    ) : this(
        id,
        kind,
        expiresAt,
        messages,
        nodes,
        actions,
        activeMethod,
        state,
        submittedIdentifier,
        requestedAal,
        isRefresh,
        firstFactorDeviceMethods,
        requiresCaptcha,
        OrySubmission.PLACEHOLDER,
    )

    override fun equals(other: Any?): Boolean =
        other is OryFlow &&
            id == other.id &&
            kind == other.kind &&
            expiresAt == other.expiresAt &&
            messages == other.messages &&
            nodes == other.nodes &&
            actions == other.actions &&
            activeMethod == other.activeMethod &&
            state == other.state &&
            submittedIdentifier == other.submittedIdentifier &&
            requestedAal == other.requestedAal &&
            isRefresh == other.isRefresh &&
            firstFactorDeviceMethods == other.firstFactorDeviceMethods &&
            requiresCaptcha == other.requiresCaptcha &&
            submission == other.submission

    override fun hashCode(): Int =
        Objects.hash(
            id,
            kind,
            expiresAt,
            messages,
            nodes,
            actions,
            activeMethod,
            state,
            submittedIdentifier,
            requestedAal,
            isRefresh,
            firstFactorDeviceMethods,
            requiresCaptcha,
            submission,
        )

    override fun toString(): String =
        "OryFlow(id=$id, kind=$kind, expiresAt=$expiresAt, messages=$messages, nodes=$nodes, actions=$actions, " +
            "activeMethod=$activeMethod, state=$state, requestedAal=$requestedAal, isRefresh=$isRefresh, " +
            "firstFactorDeviceMethods=$firstFactorDeviceMethods, requiresCaptcha=$requiresCaptcha)"

    /**
     * The authentication methods the user can choose between, in the order the
     * server lists them, for example `[Password, Code]` for a login that offers a
     * password and a one-time code.
     *
     * Each entry is the group of at least one action. Groups that only carry
     * shared or step-navigation fields ([OryNodeGroup.Default],
     * [OryNodeGroup.IdentifierFirst], [OryNodeGroup.Captcha]) are left out, and so
     * is [OryNodeGroup.Profile] except in a settings flow, where it is the profile
     * section. Offer a method picker when there is more than one, then render every
     * node and action that does not belong to another method. That keeps the
     * shared ones, such as the identifier field and the Continue button of an
     * identifier-first step, which belong to no method:
     *
     * ```kotlin
     * val methods = flow.availableMethods
     * val method = methods.firstOrNull { it == flow.activeMethod } ?: methods.firstOrNull()
     * fun isShown(group: OryNodeGroup) = group !in methods || group == method
     * val fields = flow.nodes.filter { isShown(it.group) }
     * val buttons = flow.actions.filter { isShown(it.group) }
     * ```
     *
     * Social sign-in ([OryNodeGroup.Oidc]) and SSO ([OryNodeGroup.Saml]) are listed
     * when the project offers them, although this client cannot complete them.
     */
    public val availableMethods: List<OryNodeGroup>
        get() {
            val shared = buildSet {
                add(OryNodeGroup.Default)
                add(OryNodeGroup.IdentifierFirst)
                add(OryNodeGroup.Captcha)
                if (kind != OryFlowKind.SETTINGS) add(OryNodeGroup.Profile)
            }
            return actions.map { it.group }.filter { it !in shared }.distinct()
        }

    /**
     * The button that returns to the previous step, in a two-step registration and
     * in a recovery where the user can choose the address. Press it with
     * [makeValues]. `null` on the first step and in flows without step navigation.
     *
     * Two-step registration first collects the profile (the identity traits) with
     * the [OryNodeGroup.Profile] action, then offers the credential methods in
     * [availableMethods]. This action goes from the credential step to the profile
     * step, where the user can change their details, or from the one-time-code step
     * to the credential methods.
     *
     * In a recovery flow it goes from [OryFlowState.RecoveryConfirmingAddress] and
     * [OryFlowState.RecoveryAwaitingCode] to the address choice, or to the address
     * field when there was nothing to choose. The address choice has no such
     * button: to let the user enter another address there, start a new recovery
     * flow.
     *
     * Identifier-first login has no such button: the identifier step is followed
     * by the methods for that account. To let the user change the identifier,
     * start a new login flow.
     */
    public val previousStepAction: OryInputField?
        get() = actions.firstOrNull { it.name == OryFieldName.Screen }

    /**
     * The button that sends a new one-time code, once the flow has sent one.
     *
     * Show it next to the code field as "Resend code". Press it with the form's
     * values; the client sends the `code` field empty, so neither a code the user
     * typed nor one the server prefilled is checked. The server sends a new code
     * and returns [OryFlowResult.Pending] with the same step:
     *
     * ```kotlin
     * flow.resendCodeAction?.let { resend ->
     *     val result = ory.submitLoginFlow(flow, values, resend)
     * }
     * ```
     *
     * The step after sending a code carries a message saying so:
     *
     * - login: [OryUiMessageId.LoginCodeSent], or
     *   [OryUiMessageId.LoginCodeSentForAuthenticatedUser] for a re-authentication
     *   or a second factor;
     * - registration: [OryUiMessageId.RegistrationCodeSent];
     * - recovery: [OryUiMessageId.RecoveryCodeSent], or
     *   [OryUiMessageId.RecoveryCodeSentToMaskedAddress] when the user can choose
     *   the recovery address;
     * - verification: [OryUiMessageId.VerificationEmailCodeSent], or
     *   [OryUiMessageId.VerificationPhoneCodeSent] for a phone number.
     *
     * `null` before a code was sent and in flows without one-time codes.
     */
    public val resendCodeAction: OryInputField?
        get() {
            val names = buildSet {
                add(OryFieldName.Resend)
                add(OryFieldName.Email)
                if (state == OryFlowState.RecoveryAwaitingCode) add(OryFieldName.RecoveryConfirmAddress)
            }
            return actions.firstOrNull { it.group == OryNodeGroup.Code && it.name in names }
        }

    /**
     * The recovery addresses the user can choose from, one button per address, in
     * a recovery flow at [OryFlowState.RecoveryAwaitingAddressChoice]. Empty in
     * every other flow and step.
     *
     * The [OryInputField.label] is the masked address, for example
     * `al****@example.com`. Press the one the user picks with [makeValues]:
     *
     * ```kotlin
     * for (address in flow.recoveryAddressActions) {
     *     Button(onClick = { submit(flow, address) }) {
     *         Text(address.label?.localizedText(LocalContext.current).orEmpty())
     *     }
     * }
     * ```
     *
     * The [OryInputField.value] is an opaque token that is valid in this flow
     * only. Do not show, store or compare it.
     *
     * See [OryRecoveryFlow.submitRecoveryFlow] for the steps before and after this
     * one.
     */
    public val recoveryAddressActions: List<OryInputField>
        get() = actions.filter { it.group == OryNodeGroup.Code && it.name == OryFieldName.RecoverySelectAddress }

    /**
     * The QR code and secret for linking an authenticator app, in a settings flow
     * that offers it. `null` when the project does not enable TOTP, or when an app
     * is already linked; then [totpUnlinkAction] is set instead.
     *
     * The QR code is decoded on the first read and the same setup is returned
     * after that, so reading it while rendering is cheap.
     */
    public val totpSetup: OryTotpSetup? by lazy {
        var qrCode: ByteArray? = null
        var secret: String? = null
        for (node in nodes(OryNodeGroup.Totp)) {
            val content = node.content
            when {
                node.id == "totp_qr" && content is OryNodeContent.Image -> qrCode = dataUrlContents(content.url)
                node.id == "totp_secret_key" && content is OryNodeContent.Text -> secret = content.text
            }
        }
        val png = qrCode
        val key = secret
        if (png != null && key != null) OryTotpSetup(png, key) else null
    }

    /**
     * The settings button that unlinks the authenticator app, when one is linked.
     * Press it with [makeValues]. Unlinking is a privileged change, like linking.
     */
    public val totpUnlinkAction: OryInputField?
        get() = actions.firstOrNull { it.group == OryNodeGroup.Totp && it.name == OryFieldName.TotpUnlink }

    /**
     * The backup codes a settings flow shows, in server order. Empty until the
     * user pressed [lookupSecretRevealAction] or [lookupSecretRegenerateAction],
     * and in other flows.
     *
     * Backup codes are a second factor for when the authenticator app is out of
     * reach. A settings flow offers them in four steps, each an
     * [OryNodeGroup.LookupSecret] action pressed with [makeValues]:
     *
     * 1. [lookupSecretRegenerateAction] creates a new set and returns it as
     *    [OryFlowResult.Pending] with [lookupSecrets] filled.
     * 2. [lookupSecretConfirmAction] saves that set, after the user stored the
     *    codes. Until then the old set, if any, keeps working.
     * 3. [lookupSecretRevealAction] shows the saved set again, with used codes
     *    marked.
     * 4. [lookupSecretDisableAction] turns backup codes off.
     *
     * Each is a privileged change, so on an older session the submit throws
     * [OryClientException.ReauthenticationRequired].
     *
     * To sign in with a code, submit it as [OryFieldName.LookupSecret] in a
     * second-factor login flow (`OryLoginFlowOptions { aal = AAL2 }`), pressing its
     * [OryNodeGroup.LookupSecret] action.
     */
    public val lookupSecrets: List<OryLookupSecret>
        get() {
            val list = nodes(OryNodeGroup.LookupSecret).firstOrNull { it.id == "lookup_secret_codes" }
            val message = (list?.content as? OryNodeContent.Text)?.message ?: return emptyList()
            val entries = message.context["secrets"] as? OryJsonValue.ArrayValue ?: return emptyList()
            return entries.values.mapNotNull(::lookupSecret)
        }

    /** The settings button that shows the saved backup codes, when the user has some. */
    public val lookupSecretRevealAction: OryInputField?
        get() = lookupSecretAction(OryFieldName.LookupSecretReveal)

    /** The settings button that creates a new set of backup codes. */
    public val lookupSecretRegenerateAction: OryInputField?
        get() = lookupSecretAction(OryFieldName.LookupSecretRegenerate)

    /**
     * The settings button that saves a newly created set, offered after
     * [lookupSecretRegenerateAction].
     */
    public val lookupSecretConfirmAction: OryInputField?
        get() = lookupSecretAction(OryFieldName.LookupSecretConfirm)

    /** The settings button that turns backup codes off, when the user has some. */
    public val lookupSecretDisableAction: OryInputField?
        get() = lookupSecretAction(OryFieldName.LookupSecretDisable)

    private fun lookupSecretAction(name: OryFieldName): OryInputField? =
        actions.firstOrNull { it.group == OryNodeGroup.LookupSecret && it.name == name }

    /**
     * The visible nodes of one method, in server order.
     *
     * @param group The method, for example from [availableMethods].
     * @return The nodes whose [OryNode.group] is [group].
     */
    public fun nodes(group: OryNodeGroup): List<OryNode> = nodes.filter { it.group == group }

    /**
     * The actions of one method, in server order.
     *
     * @param group The method, for example from [availableMethods].
     * @return The actions whose [OryInputField.group] is [group].
     */
    public fun actions(group: OryNodeGroup): List<OryInputField> = actions.filter { it.group == group }

    /**
     * Returns form values seeded with the current value of every visible input,
     * or an empty string where the server sent none.
     *
     * Hidden inputs, such as the CSRF token, are not part of the values; the
     * submit call sends them for you. Keep the returned values in your UI state,
     * replace them with [OryFormValues.with] as the user types, and pass them to
     * the submit call for this flow.
     *
     * @return Values for this flow's visible inputs.
     */
    public fun makeValues(): OryFormValues = OryFormValues(seededFrom = this)

    /**
     * Form values for this flow that keep what the user typed into an earlier one.
     *
     * Use it when a submit returns the next step as [OryFlowResult.Pending], or when
     * you replace an expired flow, so the user does not type the same entries
     * again. The values start as [makeValues] and take each non-empty value from
     * [keeping] for an input this flow still has:
     *
     * - Passwords and one-time codes (an emailed or texted code, an
     *   authenticator-app code, a backup code) are cleared, also when the server
     *   prefilled them, so the user enters them again on the new step.
     * - Values of inputs this flow no longer has are dropped, so they are not
     *   submitted.
     * - Where the user left an input empty, the server's prefilled value stays.
     *
     * A kept value replaces the server's prefilled one, also when it was the
     * earlier flow's prefilled value. To start from the server's values only, use
     * [makeValues].
     *
     * ```kotlin
     * when (val result = ory.submitLoginFlow(flow, values, action)) {
     *     is OryFlowResult.Pending -> {
     *         values = result.flow.makeValues(keeping = values)
     *         flow = result.flow
     *     }
     *     is OryFlowResult.Success -> showApp()
     * }
     * ```
     *
     * @param keeping The values the user entered into the earlier flow.
     * @return Values for this flow with the user's entries kept, except passwords
     *   and one-time codes.
     */
    public fun makeValues(keeping: OryFormValues): OryFormValues =
        nodes.mapNotNull { it.inputField }.fold(makeValues()) { values, field ->
            when {
                field.isEnteredOnEveryStep -> values.with(field, "")
                keeping[field].isNotEmpty() -> values.with(field, keeping[field])
                else -> values
            }
        }

    internal val belongsToSession: Boolean
        get() = kind == OryFlowKind.LOGIN && loginBelongsToSession(isRefresh, requestedAal)

    internal fun makeBody(values: OryFormValues, pressing: OryInputField): SubmissionBody {
        val url = submission.action.toHttpUrlOrNull()
            ?: throw OryClientException.UnexpectedResponse(
                IllegalArgumentException("The flow's action is not a valid URL: ${submission.action}"),
            )

        val fields = submission.values.toMutableMap()
        val inputsByName = nodes
            .mapNotNull { (it.content as? OryNodeContent.Input)?.field }
            .associateBy { it.name.wireName }
        for ((name, value) in values.wireValues()) {
            val isEmailLike = inputsByName[name]?.isEmailLike ?: false
            fields[name] = if (isEmailLike) value.trim() else value
        }
        // A prefilled code, as Ory sets after a link in a code email was opened,
        // would be checked instead of a new code being sent.
        if (pressing == resendCodeAction) {
            fields[OryFieldName.Code.wireName] = ""
        }
        fields[pressing.name.wireName] = pressing.value ?: ""

        return SubmissionBody(url, fields)
    }
}

/**
 * Reads one entry of the codes node's `secrets` context: `secret` for an unused
 * code, `used_at` for a used one.
 */
private fun lookupSecret(entry: OryJsonValue): OryLookupSecret? {
    val context = ((entry as? OryJsonValue.ObjectValue)?.values?.get("context") as? OryJsonValue.ObjectValue)?.values
        ?: return null
    (context["secret"] as? OryJsonValue.StringValue)?.let { return OryLookupSecret(it.value) }
    if ("used_at" !in context && "used_at_unix" !in context) return null
    val usedAt = (context["used_at"] as? OryJsonValue.StringValue)?.value
    return OryLookupSecret(usedAt = usedAt?.let { runCatching { Instant.parse(it) }.getOrNull() })
}

/** Decodes a base64 `data:` URL, which is how Ory embeds the TOTP QR code. */
private fun dataUrlContents(url: String): ByteArray? {
    if (!url.startsWith("data:")) return null
    val comma = url.indexOf(',').takeIf { it >= 0 } ?: return null
    if (!url.substring(0, comma).endsWith(";base64")) return null
    return runCatching { Base64.getDecoder().decode(url.substring(comma + 1)) }.getOrNull()
}

internal data class OrySubmission(
    val action: String,
    val method: String,
    val values: Map<String, String>,
) {
    companion object {
        val PLACEHOLDER = OrySubmission(action = "", method = "POST", values = emptyMap())
    }
}

internal data class SubmissionBody(
    val url: HttpUrl,
    val fields: Map<String, String>,
)
