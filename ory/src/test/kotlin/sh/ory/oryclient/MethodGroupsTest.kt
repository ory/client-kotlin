package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.dto.RegistrationFlow
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class MethodGroupsTest {

    @Test
    fun `every action carries the group of its node`() {
        // Given a login flow with password, code and social sign-in
        val flow = login("login-flow-password-and-code")

        // Then each button knows which method it submits
        assertEquals(
            listOf(OryNodeGroup.Password, OryNodeGroup.Code, OryNodeGroup.Oidc),
            flow.actions.map { it.group },
        )
        assertEquals(OryNodeGroup.Default, flow.nodes.first().inputField?.group)
    }

    @Test
    fun `available methods are the groups of the actions in server order`() {
        val flow = login("login-flow-password-and-code")

        assertEquals(
            listOf(OryNodeGroup.Password, OryNodeGroup.Code, OryNodeGroup.Oidc),
            flow.availableMethods,
        )
    }

    @Test
    fun `shared and step navigation groups are not methods`() {
        // Given a flow whose actions include shared groups
        val flow = flow(
            OryFlowKind.LOGIN,
            action(OryNodeGroup.Default),
            action(OryNodeGroup.IdentifierFirst),
            action(OryNodeGroup.Captcha),
            action(OryNodeGroup.Profile),
            action(OryNodeGroup.Password),
            action(OryNodeGroup.Password, value = "other"),
        )

        // Then only the password method is offered, once
        assertEquals(listOf(OryNodeGroup.Password), flow.availableMethods)
    }

    @Test
    fun `profile is a method of a settings flow`() {
        val flow = settings("settings-flow")

        assertEquals(listOf(OryNodeGroup.Profile, OryNodeGroup.Password), flow.availableMethods)
    }

    @Test
    fun `the second step of a two-step registration lists the credential methods`() {
        val flow = registration("registration-flow-credential-selection")

        assertEquals(listOf(OryNodeGroup.Password), flow.availableMethods)
    }

    @Test
    fun `previousStepAction is the back button of a two-step registration`() {
        // Given the credential step of a two-step registration, as Kratos sends it
        val credentials = registration("registration-flow-credential-selection")
        val profile = flow(OryFlowKind.REGISTRATION, action(OryNodeGroup.Profile))

        // Then it offers a way back, and the profile step does not
        assertEquals(OryFieldName.Screen, credentials.previousStepAction?.name)
        assertEquals("previous", credentials.previousStepAction?.value)
        assertNull(profile.previousStepAction)
        assertTrue(profile.availableMethods.isEmpty())
    }

    @Test
    fun `previousStepAction is also the back button of a one-time-code registration step`() {
        // Given the code step of a two-step registration, which goes back with screen=credential-selection
        val back = OryInputField(OryFieldName.Screen, OryInputField.Kind.Submit, value = "credential-selection", group = OryNodeGroup.Profile)
        val codeStep = flow(OryFlowKind.REGISTRATION, action(OryNodeGroup.Code), back)

        // Then it is the step's way back
        assertEquals(back, codeStep.previousStepAction)
    }

    @Test
    fun `nodes and actions filter by group`() {
        val flow = login("login-flow-password-and-code")

        assertEquals(listOf("password"), flow.nodes(OryNodeGroup.Password).map { it.id })
        assertEquals(listOf("identifier"), flow.nodes(OryNodeGroup.Default).map { it.id })
        assertEquals(listOf("code"), flow.actions(OryNodeGroup.Code).map { it.value })
        assertTrue(flow.nodes(OryNodeGroup.Totp).isEmpty())
    }

    @Test
    fun `a regular login flow requests the first factor and is not a refresh`() {
        val flow = login("login-flow-password-and-code")

        assertEquals(OryAuthenticatorAssuranceLevel.AAL1, flow.requestedAal)
        assertFalse(flow.isRefresh)
    }

    @Test
    fun `a second-factor refresh login reports its assurance level and refresh`() {
        // Given a login flow the server started with aal2 and refresh
        val json = Fixtures.load("login-flow-password-and-code")
            .replace("\"refresh\": false", "\"refresh\": true")
            .replace("\"requested_aal\": \"aal1\"", "\"requested_aal\": \"aal2\"")

        // When it is mapped
        val flow = FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), json))

        // Then the flow says so
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, flow.requestedAal)
        assertTrue(flow.isRefresh)
    }

    @Test
    fun `flows other than login have no requested level and are not a refresh`() {
        val flow = settings("settings-flow")

        assertNull(flow.requestedAal)
        assertFalse(flow.isRefresh)
    }

    @Test
    fun `a login flow without the fields has no requested level`() {
        val flow = login("login-flow")

        assertNull(flow.requestedAal)
        assertFalse(flow.isRefresh)
    }

    @Test
    fun `resendCodeAction finds the code resend button of each flow kind`() {
        val login = flow(
            OryFlowKind.LOGIN,
            action(OryNodeGroup.Code),
            OryInputField(OryFieldName.Resend, OryInputField.Kind.Submit, value = "code", group = OryNodeGroup.Code),
        )
        val recovery = flow(
            OryFlowKind.RECOVERY,
            action(OryNodeGroup.Code),
            OryInputField(OryFieldName.Email, OryInputField.Kind.Submit, value = "user@example.com", group = OryNodeGroup.Code),
        )
        val beforeSending = flow(OryFlowKind.LOGIN, action(OryNodeGroup.Code))

        assertEquals(OryFieldName.Resend, login.resendCodeAction?.name)
        assertEquals(OryFieldName.Email, recovery.resendCodeAction?.name)
        assertNull(beforeSending.resendCodeAction)
    }

    private fun action(group: OryNodeGroup, value: String = group.value) =
        OryInputField(OryFieldName.Method, OryInputField.Kind.Submit, value = value, group = group)

    private fun flow(kind: OryFlowKind, vararg actions: OryInputField) =
        OryFlow(id = "flow-1", kind = kind, actions = actions.toList())

    private fun login(fixture: String): OryFlow =
        FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), Fixtures.load(fixture)))

    private fun registration(fixture: String): OryFlow =
        FlowMapper.registration(OryJson.decodeFromString(RegistrationFlow.serializer(), Fixtures.load(fixture)))

    private fun settings(fixture: String): OryFlow =
        FlowMapper.settings(OryJson.decodeFromString(SettingsFlow.serializer(), Fixtures.load(fixture)))
}
