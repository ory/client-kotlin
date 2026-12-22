package sh.ory.oryclient.support

import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryNode
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OrySubmission

internal object Sample {

    fun session(
        id: String = "session-1",
        aal: OryAuthenticatorAssuranceLevel = OryAuthenticatorAssuranceLevel.AAL1,
    ): OrySession = OrySession(
        id = id,
        isActive = true,
        expiresAt = null,
        authenticatedAt = null,
        authenticatorAssuranceLevel = aal,
        identity = null,
    )

    fun inputField(
        name: OryFieldName,
        kind: OryInputField.Kind = OryInputField.Kind.Text,
        value: String? = null,
    ): OryInputField = OryInputField(name = name, kind = kind, value = value)

    fun submitAction(value: String = "password", group: OryNodeGroup = OryNodeGroup.Default): OryInputField =
        OryInputField(name = OryFieldName.Method, kind = OryInputField.Kind.Submit, value = value, group = group)

    fun flow(
        action: String = "https://example.com/self-service/login?flow=login-1",
        values: Map<String, String> = mapOf("csrf_token" to "csrf-abc"),
        fields: List<OryInputField> = listOf(
            inputField(OryFieldName.Identifier),
            inputField(OryFieldName.Password, kind = OryInputField.Kind.Password),
        ),
        requestedAal: OryAuthenticatorAssuranceLevel? = null,
        isRefresh: Boolean = false,
    ): OryFlow = OryFlow(
        id = "login-1",
        kind = OryFlowKind.LOGIN,
        expiresAt = null,
        messages = emptyList(),
        nodes = fields.map {
            OryNode(
                id = it.name.wireName,
                group = OryNodeGroup.Password,
                content = OryNodeContent.Input(it),
            )
        },
        actions = listOf(submitAction()),
        activeMethod = null,
        state = null,
        submittedIdentifier = null,
        requestedAal = requestedAal,
        isRefresh = isRefresh,
        firstFactorDeviceMethods = emptySet(),
        requiresCaptcha = false,
        submission = OrySubmission(action = action, method = "POST", values = values),
    )
}
