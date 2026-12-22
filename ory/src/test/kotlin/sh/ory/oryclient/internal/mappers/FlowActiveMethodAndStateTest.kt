package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowState
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.dto.RecoveryFlow
import sh.ory.oryclient.internal.dto.RegistrationFlow
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.dto.VerificationFlow
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class FlowActiveMethodAndStateTest {

    private class Kind<T>(
        val name: String,
        val fixture: String,
        val serializer: KSerializer<T>,
        val map: (T) -> OryFlow,
    )

    private val kinds = listOf(
        Kind("login", "login-flow", LoginFlow.serializer(), FlowMapper::login),
        Kind("registration", "registration-flow", RegistrationFlow.serializer(), FlowMapper::registration),
        Kind("recovery", "recovery-flow", RecoveryFlow.serializer(), FlowMapper::recovery),
        Kind("verification", "verification-flow", VerificationFlow.serializer(), FlowMapper::verification),
        Kind("settings", "settings-flow", SettingsFlow.serializer(), FlowMapper::settings),
    )

    @Test
    fun `every flow kind maps a known active method and state`() {
        for (kind in kinds) {
            // Given a flow in which the user chose the code method and Ory sent a code
            val flow = kind.mapWith(active = "code", state = "sent_email")

            // Then both are read
            assertEquals(OryNodeGroup.Code, flow.activeMethod, kind.name)
            assertEquals(OryFlowState.SentEmail, flow.state, kind.name)
        }
    }

    @Test
    fun `every flow kind keeps an active method and state it has no constant for`() {
        for (kind in kinds) {
            // Given values a newer Ory version might send
            val flow = kind.mapWith(active = "future_method", state = "future_state")

            // Then they survive as their wire values
            assertEquals(OryNodeGroup("future_method"), flow.activeMethod, kind.name)
            assertEquals(OryFlowState("future_state"), flow.state, kind.name)
        }
    }

    @Test
    fun `every flow kind maps a missing active method and state to null`() {
        for (kind in kinds) {
            val flow = kind.mapWith(active = null, state = null)

            assertNull(flow.activeMethod, kind.name)
            assertNull(flow.state, kind.name)
            assertNull(flow.submittedIdentifier, kind.name)
        }
    }

    @Test
    fun `the second step of an identifier-first login carries the submitted identifier`() {
        // Given the credentials step after the user entered an identifier
        val flow = FlowMapper.login(
            OryJson.decodeFromString(LoginFlow.serializer(), Fixtures.load("login-flow-identifier-first-credentials")),
        )

        // Then the identifier is read from the hidden identifier-first input
        assertEquals(OryNodeGroup.IdentifierFirst, flow.activeMethod)
        assertEquals(OryFlowState.ChooseMethod, flow.state)
        assertEquals("alex@example.com", flow.submittedIdentifier)
    }

    @Test
    fun `a hidden identifier outside the identifier-first group is not a submitted identifier`() {
        // Given a refresh login, which carries the identifier hidden in the default group
        val json = Fixtures.load("login-flow-identifier-first-credentials")
            .replace("\"group\": \"identifier_first\"", "\"group\": \"default\"")
            .replace("\"active\": \"identifier_first\"", "\"active\": \"password\"")

        val flow = FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), json))

        assertNull(flow.submittedIdentifier)
    }

    private fun <T> Kind<T>.mapWith(active: String?, state: String?): OryFlow {
        val fixture = OryJson.parseToJsonElement(Fixtures.load(fixture)).jsonObject
        val patched = JsonObject(
            fixture - "active" - "state" +
                listOfNotNull(
                    active?.let { "active" to JsonPrimitive(it) },
                    state?.let { "state" to JsonPrimitive(it) },
                ),
        )
        return map(OryJson.decodeFromJsonElement(serializer, patched))
    }
}
