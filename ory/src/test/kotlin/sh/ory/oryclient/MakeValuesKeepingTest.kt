package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class MakeValuesKeepingTest {

    private val identifier = OryInputField(OryFieldName.Identifier, OryInputField.Kind.Text)
    private val password = OryInputField(OryFieldName.Password, OryInputField.Kind.Password)

    @Test
    fun `keeps a typed value the next flow still asks for`() {
        // Given the user typed an identifier
        val previous = flow(identifier, password).makeValues().with(identifier, "user@example.com")

        // When the next flow still asks for it
        val values = flow(identifier, password).makeValues(keeping = previous)

        // Then it is kept
        assertEquals("user@example.com", values[identifier])
    }

    @Test
    fun `clears a typed password`() {
        val previous = flow(identifier, password).makeValues().with(password, "s3cret")

        val values = flow(identifier, password).makeValues(keeping = previous)

        assertEquals("", values[password])
    }

    @Test
    fun `clears a password the next flow prefills`() {
        // Given the next flow prefills its password
        val prefilled = OryInputField(OryFieldName.Password, OryInputField.Kind.Password, value = "from-server")

        // When keeping the typed values
        val values = flow(prefilled).makeValues(keeping = OryFormValues().with(password, "s3cret"))

        // Then the password is still cleared
        assertEquals("", values[prefilled])
    }

    @Test
    fun `clears one-time codes`() {
        // Given every kind of one-time code input, by name and by autocomplete hint
        val codes = listOf(
            OryInputField(OryFieldName.Code, OryInputField.Kind.Text),
            OryInputField(OryFieldName.TotpCode, OryInputField.Kind.Text),
            OryInputField(OryFieldName.LookupSecret, OryInputField.Kind.Text),
            OryInputField(
                OryFieldName("custom_code"),
                OryInputField.Kind.Text,
                value = "prefilled",
                autocomplete = OryInputField.Autocomplete.OneTimeCode,
            ),
        )
        val previous = codes.fold(OryFormValues()) { values, field -> values.with(field, "123456") }

        // When the next flow asks for them again
        val values = flow(*codes.toTypedArray()).makeValues(keeping = previous)

        // Then all are empty
        for (field in codes) {
            assertEquals("", values[field], field.name.wireName)
        }
    }

    @Test
    fun `drops the value of an input the next flow no longer has`() {
        val previous = flow(identifier).makeValues().with(identifier, "user@example.com")

        val values = flow(password).makeValues(keeping = previous)

        assertEquals(flow(password).makeValues(), values)
    }

    @Test
    fun `keeps the server value where the user left an input empty`() {
        val prefilled = OryInputField(OryFieldName.Identifier, OryInputField.Kind.Text, value = "from-server")

        val values = flow(prefilled).makeValues(keeping = OryFormValues().with(identifier, ""))

        assertEquals("from-server", values[prefilled])
    }

    @Test
    fun `prefers the typed value over the server value`() {
        val prefilled = OryInputField(OryFieldName.Identifier, OryInputField.Kind.Text, value = "from-server")

        val values = flow(prefilled).makeValues(keeping = OryFormValues().with(identifier, "typed"))

        assertEquals("typed", values[prefilled])
    }

    @Test
    fun `inputField returns the field of an input node and null for other content`() {
        val input = OryNode("identifier", OryNodeGroup.Default, content = OryNodeContent.Input(identifier))

        assertSame(identifier, input.inputField)
        assertNull(OryNode("t", OryNodeGroup.Default, content = OryNodeContent.Text(OryUiMessage(OryUiMessageId(1), "Hi", OryUiMessage.Kind.Info))).inputField)
        assertNull(OryNode("i", OryNodeGroup.Totp, content = OryNodeContent.Image("data:,")).inputField)
        assertNull(OryNode("a", OryNodeGroup.Default, content = OryNodeContent.Link(OryUiMessage(OryUiMessageId(1), "Help", OryUiMessage.Kind.Info), "https://example.com")).inputField)
    }

    private fun flow(vararg fields: OryInputField): OryFlow = OryFlow(
        id = "flow-1",
        kind = OryFlowKind.LOGIN,
        nodes = fields.map { OryNode(it.name.wireName, OryNodeGroup.Password, content = OryNodeContent.Input(it)) },
    )
}
