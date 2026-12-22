package sh.ory.oryclient

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class LookupSecretTest {

    @Test
    fun `revealed codes list unused codes with their value and used codes with their time`() {
        // Given a settings flow that shows the codes, as Kratos sends it
        val flow = settings()

        // When the codes are read
        val secrets = flow.lookupSecrets

        // Then every code is listed in order, used ones without a value
        assertEquals(12, secrets.size)
        assertEquals(OryLookupSecret("key-0"), secrets[0])
        assertTrue(secrets[1].isUsed)
        assertNull(secrets[1].code)
        assertEquals(Instant.ofEpochSecond(1_629_199_959), secrets[1].usedAt)
        assertEquals(4, secrets.count { it.isUsed })
    }

    @Test
    fun `a settings flow with codes offers regenerate and disable, not reveal or confirm`() {
        val flow = settings()

        assertEquals(OryFieldName.LookupSecretRegenerate, flow.lookupSecretRegenerateAction?.name)
        assertEquals(OryFieldName.LookupSecretDisable, flow.lookupSecretDisableAction?.name)
        assertNull(flow.lookupSecretRevealAction)
        assertNull(flow.lookupSecretConfirmAction)
        assertTrue(OryNodeGroup.LookupSecret in flow.availableMethods)
    }

    @Test
    fun `each action is found by its name in the lookup_secret group`() {
        val flow = OryFlow(
            id = "f",
            kind = OryFlowKind.SETTINGS,
            actions = listOf(
                action(OryFieldName.LookupSecretReveal, OryNodeGroup.LookupSecret),
                action(OryFieldName.LookupSecretConfirm, OryNodeGroup.LookupSecret),
                action(OryFieldName.LookupSecretDisable, OryNodeGroup.Default),
            ),
        )

        assertEquals(OryFieldName.LookupSecretReveal, flow.lookupSecretRevealAction?.name)
        assertEquals(OryFieldName.LookupSecretConfirm, flow.lookupSecretConfirmAction?.name)
        assertNull(flow.lookupSecretDisableAction)
    }

    @Test
    fun `a flow without the codes node has no codes`() {
        val remaining = OryUiMessage(OryUiMessageId(1050025), "You have 8 of 12 backup recovery codes left.", OryUiMessage.Kind.Info)
        val flow = OryFlow(
            id = "f",
            kind = OryFlowKind.SETTINGS,
            nodes = listOf(OryNode("lookup_secret_remaining", OryNodeGroup.LookupSecret, content = OryNodeContent.Text(remaining))),
        )

        assertTrue(flow.lookupSecrets.isEmpty())
    }

    @Test
    fun `the code stays out of the description`() {
        assertFalse(OryLookupSecret("abcd1234").toString().contains("abcd1234"))
    }

    @Test
    fun `the codes stay out of the flow description`() {
        // Given a settings flow that shows the codes
        val flow = settings()

        // When the flow and its codes node are described
        val descriptions = listOf(flow.toString()) + flow.nodes.map { it.toString() }

        // Then no code appears, in the text or in the message context
        assertTrue(descriptions.none { "key-0" in it || "key-11" in it })
    }

    @Test
    fun `a typed backup code is cleared on the next step, like other one-time codes`() {
        val field = OryInputField(OryFieldName.LookupSecret, OryInputField.Kind.Text, group = OryNodeGroup.LookupSecret)
        val flow = OryFlow(
            id = "f",
            kind = OryFlowKind.LOGIN,
            nodes = listOf(OryNode("lookup_secret", OryNodeGroup.LookupSecret, content = OryNodeContent.Input(field))),
        )
        val typed = flow.makeValues().with(OryFieldName.LookupSecret, "abcd1234")

        assertEquals("", flow.makeValues(keeping = typed)[OryFieldName.LookupSecret])
    }

    private fun action(name: OryFieldName, group: OryNodeGroup) =
        OryInputField(name, OryInputField.Kind.Submit, value = "true", group = group)

    private fun settings(): OryFlow = FlowMapper.settings(
        OryJson.decodeFromString(SettingsFlow.serializer(), Fixtures.load("settings-flow-lookup-secrets")),
    )
}
