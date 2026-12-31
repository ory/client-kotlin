package sh.ory.oryclient.internal.mappers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryJsonValue
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures
import sh.ory.oryclient.support.Sample

class FlowMapperTest {

    private fun loadLoginFlow(fixture: String) =
        FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), Fixtures.load(fixture)))

    @Test
    fun `duplicate hidden inputs submit the first value, as a browser does`() {
        // Given a second-factor code step for an identity with two addresses: Kratos turns each
        // address button into a hidden identifier and sets only the first to the chosen address
        val body = """
            {"id": "login-1", "type": "api", "state": "sent_email", "active": "code",
             "ui": {"action": "https://example.com/self-service/login?flow=login-1", "method": "POST",
              "nodes": [
                {"type": "input", "group": "code", "attributes": {"name": "identifier", "type": "hidden", "value": "chosen@example.com", "node_type": "input"}, "messages": [], "meta": {}},
                {"type": "input", "group": "code", "attributes": {"name": "identifier", "type": "hidden", "value": "+4915112345678", "node_type": "input"}, "messages": [], "meta": {}},
                {"type": "input", "group": "code", "attributes": {"name": "code", "type": "text", "value": "", "node_type": "input"}, "messages": [], "meta": {}},
                {"type": "input", "group": "code", "attributes": {"name": "method", "type": "submit", "value": "code", "node_type": "input"}, "messages": [], "meta": {}},
                {"type": "input", "group": "code", "attributes": {"name": "resend", "type": "submit", "value": "code", "node_type": "input"}, "messages": [], "meta": {}}
              ], "messages": []}}
        """.trimIndent()
        val flow = FlowMapper.login(OryJson.decodeFromString(LoginFlow.serializer(), body))

        // When the user asks for a new code
        val resend = assertNotNull(flow.resendCodeAction)
        val submitted = flow.makeBody(flow.makeValues(), pressing = resend).fields

        // Then the code goes to the address the user chose
        assertEquals("chosen@example.com", submitted["identifier"])
    }

    @Test
    fun `maps the canonical login flow`() {
        val flow = loadLoginFlow("login-flow")

        assertEquals("login-1", flow.id)
        assertEquals(OryFlowKind.LOGIN, flow.kind)
        assertEquals(listOf("identifier", "password"), flow.nodes.map { it.id })
        assertEquals(1, flow.actions.size)
        assertEquals(OryFieldName.Method, flow.actions.single().name)
        assertEquals("password", flow.actions.single().value)
        assertTrue(flow.actions.single().kind.isSubmit)
    }

    @Test
    fun `folds hidden inputs into the submission, not the rendered nodes`() {
        val flow = loadLoginFlow("login-flow")

        assertTrue(flow.nodes.none { it.id == "csrf_token" })
        assertEquals("csrf-abc", flow.submission.values["csrf_token"])
    }

    @Test
    fun `reads labels from node meta with their id and context, and required from attributes`() {
        val flow = loadLoginFlow("login-flow")

        val identifier = (flow.nodes.first().content as OryNodeContent.Input).field
        assertEquals(
            OryUiMessage(
                OryUiMessageId(1_070_002),
                "Email",
                OryUiMessage.Kind.Info,
                mapOf("title" to OryJsonValue.StringValue("Email"), "name" to OryJsonValue.StringValue("identifier")),
            ),
            identifier.label,
        )
        assertEquals(OryUiMessage(OryUiMessageId(1_010_001), "Sign in", OryUiMessage.Kind.Info), flow.actions.single().label)
        assertTrue(identifier.isRequired)
    }

    @Test
    fun `an input label in the attributes wins over the one in node meta`() {
        // Given an input whose attributes and node meta both carry a label.
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [
                  {
                    "type": "input", "group": "password", "messages": [],
                    "meta": {"label": {"id": 1070004, "text": "ID", "type": "info"}},
                    "attributes": {
                      "node_type": "input", "name": "password", "type": "password",
                      "label": {"id": 1070001, "text": "Password", "type": "info"}
                    }
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        // When
        val field = FlowMapper.login(dto).nodes.single().inputField

        // Then
        assertEquals(OryUiMessage(OryUiMessageId(1_070_001), "Password", OryUiMessage.Kind.Info), field?.label)
    }

    @Test
    fun `an unknown group still renders and keeps its wire value`() {
        val flow = loadLoginFlow("login-flow-unknown-group")

        assertEquals(1, flow.nodes.size)
        assertEquals(OryNodeGroup("future_method"), flow.nodes.single().group)
        assertEquals("future_method", flow.nodes.single().group.value)
    }

    @Test
    fun `unknown input type, autocomplete and message values keep their wire values`() {
        // Given a node whose input type, autocomplete hint and message type this version does not know.
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [
                  {
                    "type": "input", "group": "default",
                    "messages": [{"id": 9000001, "text": "Later.", "type": "warning"}],
                    "meta": {},
                    "attributes": {
                      "node_type": "input", "name": "future", "type": "color",
                      "autocomplete": "future-hint", "inputmode": "future-mode", "disabled": false
                    }
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        // When the flow is mapped.
        val node = FlowMapper.login(dto).nodes.single()

        // Then every server value survives as its raw value.
        val field = (node.content as OryNodeContent.Input).field
        assertEquals("color", field.kind.value)
        assertEquals("future-hint", field.autocomplete?.value)
        assertEquals("future-mode", field.inputMode?.value)
        assertEquals("warning", node.messages.single().kind.value)
    }

    @Test
    fun `known values map to their constants and username webauthn stays distinct`() {
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [
                  {
                    "type": "input", "group": "password", "messages": [], "meta": {},
                    "attributes": {
                      "node_type": "input", "name": "identifier", "type": "email",
                      "autocomplete": "username webauthn", "disabled": false
                    }
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val node = FlowMapper.login(dto).nodes.single()

        val field = (node.content as OryNodeContent.Input).field
        assertEquals(OryNodeGroup.Password, node.group)
        assertEquals(OryInputField.Kind.Email, field.kind)
        assertEquals(OryInputField.Autocomplete.UsernameWebauthn, field.autocomplete)
    }

    @Test
    fun `a field without autocomplete has no hint`() {
        val flow = loadLoginFlow("login-flow")

        val fields = flow.nodes.map { (it.content as OryNodeContent.Input).field }
        assertTrue(fields.any { it.autocomplete == null })
        assertTrue(fields.all { it.inputMode == null && it.maxLength == null })
    }

    @Test
    fun `message context keeps every JSON value with its type`() {
        // Given a message whose context holds each kind of JSON value.
        val messages = loginMessages(
            """
            {"id": 1010016, "text": "Link it.", "type": "info",
             "context": {
               "duplicateIdentifier": "a@example.com",
               "min_length": 8,
               "expires_at_unix": 1767225600,
               "ratio": 0.5,
               "huge": 1e30,
               "thousand": 1e3,
               "whole": 2.0,
               "available": true,
               "missing": null,
               "available_credential_types": ["password", "code"],
               "nested": {"provider": "google", "ids": [1, 2]}
             }}
            """,
        )

        // When the flow is mapped, then each value keeps its JSON type.
        assertEquals(OryUiMessage.Kind.Info, messages.single().kind)
        assertEquals(
            mapOf(
                "duplicateIdentifier" to OryJsonValue.StringValue("a@example.com"),
                "min_length" to OryJsonValue.IntValue(8),
                "expires_at_unix" to OryJsonValue.IntValue(1_767_225_600),
                "ratio" to OryJsonValue.DoubleValue(0.5),
                "huge" to OryJsonValue.DoubleValue(1e30),
                "thousand" to OryJsonValue.DoubleValue(1000.0),
                "whole" to OryJsonValue.DoubleValue(2.0),
                "available" to OryJsonValue.BooleanValue(true),
                "missing" to OryJsonValue.Null,
                "available_credential_types" to OryJsonValue.ArrayValue(
                    listOf(OryJsonValue.StringValue("password"), OryJsonValue.StringValue("code")),
                ),
                "nested" to OryJsonValue.ObjectValue(
                    mapOf(
                        "provider" to OryJsonValue.StringValue("google"),
                        "ids" to OryJsonValue.ArrayValue(
                            listOf(OryJsonValue.IntValue(1), OryJsonValue.IntValue(2)),
                        ),
                    ),
                ),
            ),
            messages.single().context,
        )
    }

    @Test
    fun `a string that looks like a number or boolean stays a string`() {
        val messages = loginMessages(
            """{"id": 1, "text": "t", "type": "info", "context": {"code": "0123", "flag": "true"}}""",
        )

        assertEquals(
            mapOf(
                "code" to OryJsonValue.StringValue("0123"),
                "flag" to OryJsonValue.StringValue("true"),
            ),
            messages.single().context,
        )
    }

    @Test
    fun `a captcha that is only script, hidden and div nodes is reported, and none of them is rendered`() {
        // Given a login flow of a captcha-protected project and one without a captcha.
        val captchaFlow = loadLoginFlow("login-flow-captcha-failed")
        val plainFlow = loadLoginFlow("login-flow")

        // Then only the first requires a captcha, and it offers nothing of it to render.
        assertTrue(captchaFlow.requiresCaptcha)
        assertFalse(plainFlow.requiresCaptcha)
        assertEquals(emptyList(), captchaFlow.nodes(OryNodeGroup.Captcha))
        assertEquals(emptyList(), captchaFlow.actions(OryNodeGroup.Captcha))
    }

    @Test
    fun `a message id matches its constant, and an id without one keeps its number`() {
        // Given a wrong password and a message the client has no constant for.
        val messages = loginMessages(
            """{"id": 4000006, "text": "The provided credentials are invalid.", "type": "error"}""",
            """{"id": 4000003, "text": "length must be >= 8, but got 3", "type": "error"}""",
        )

        // When the flow is mapped, then both ids can be compared.
        assertEquals(listOf(OryUiMessageId.InvalidCredentials, OryUiMessageId(4_000_003)), messages.map { it.id })
        assertEquals(4_000_003L, messages.last().id.value)
        assertEquals("4000003", messages.last().id.toString())
    }

    @Test
    fun `a message without a context object has an empty context`() {
        // Given one message without context and one whose context is not an object.
        val messages = loginMessages(
            """{"id": 4000006, "text": "Invalid credentials.", "type": "error"}""",
            """{"id": 4000007, "text": "t", "type": "error", "context": "unexpected"}""",
        )

        // When the flow is mapped, then neither message carries named values.
        assertEquals(listOf(emptyMap<String, OryJsonValue>(), emptyMap()), messages.map { it.context })
    }

    private fun loginMessages(vararg messages: String): List<OryUiMessage> {
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [],
                "messages": [${messages.joinToString(",")}]
              }
            }
            """.trimIndent(),
        )
        return FlowMapper.login(dto).messages
    }

    @Test
    fun `an unknown node type is skipped while the rest stays renderable`() {
        val flow = loadLoginFlow("login-flow-unknown-node-type")

        assertEquals(listOf("identifier"), flow.nodes.map { it.id })
    }

    @Test
    fun `makeValues seeds every visible input`() {
        val flow = loadLoginFlow("login-flow")

        val values = flow.makeValues()

        assertEquals("", values[OryFieldName.Identifier])
        assertEquals("", values[OryFieldName.Password])
    }

    @Test
    fun `makeBody merges submission values, form values, and the pressed action last`() {
        val flow = loadLoginFlow("login-flow")
        val values = flow.makeValues()
            .with(OryFieldName.Identifier, "  user@example.com  ")
            .with(OryFieldName.Password, "  secret  ")
            .with(OryFieldName.Method, "shadowed")

        val body = flow.makeBody(values, pressing = flow.actions.single())

        assertEquals("https://example.com/self-service/login?flow=login-1", body.url.toString())
        assertEquals("csrf-abc", body.fields["csrf_token"])
        assertEquals("user@example.com", body.fields["identifier"], "identifier is email-like and trimmed")
        assertEquals("  secret  ", body.fields["password"], "passwords are never trimmed")
        assertEquals("password", body.fields["method"], "the pressed action wins over form values")
    }

    @Test
    fun `makeBody rejects a flow whose action is not a valid URL`() {
        val flow = Sample.flow(action = "not a url")

        assertFailsWith<OryClientException.UnexpectedResponse> {
            flow.makeBody(flow.makeValues(), pressing = Sample.submitAction())
        }
    }

    @Test
    fun `input values survive as strings regardless of JSON type`() {
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [
                  {
                    "type": "input", "group": "default", "messages": [], "meta": {},
                    "attributes": {"node_type": "input", "name": "count", "type": "number", "value": 42, "disabled": false}
                  },
                  {
                    "type": "input", "group": "default", "messages": [], "meta": {},
                    "attributes": {"node_type": "input", "name": "flag", "type": "checkbox", "value": true, "disabled": false}
                  },
                  {
                    "type": "input", "group": "default", "messages": [], "meta": {},
                    "attributes": {"node_type": "input", "name": "empty", "type": "text", "value": null, "disabled": false}
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val flow = FlowMapper.login(dto)

        val byName = flow.nodes.associate { it.id to (it.content as OryNodeContent.Input).field }
        assertEquals("42", byName.getValue("count").value)
        assertEquals("true", byName.getValue("flag").value)
        assertNull(byName.getValue("empty").value)
    }

    @Test
    fun `text image and anchor nodes map to their content`() {
        val dto = OryJson.decodeFromString(
            LoginFlow.serializer(),
            """
            {
              "id": "f",
              "ui": {
                "action": "https://example.com/x",
                "method": "POST",
                "nodes": [
                  {
                    "type": "text", "group": "default", "messages": [], "meta": {},
                    "attributes": {"node_type": "text", "id": "info", "text": {"id": 1, "text": "Use your code", "type": "info"}}
                  },
                  {
                    "type": "img", "group": "totp", "messages": [], "meta": {},
                    "attributes": {"node_type": "img", "id": "qr", "src": "data:image/png;base64,abc"}
                  },
                  {
                    "type": "a", "group": "default", "messages": [], "meta": {},
                    "attributes": {"node_type": "a", "id": "docs", "href": "https://example.com/help", "title": {"id": 2, "text": "Help", "type": "info"}}
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val flow = FlowMapper.login(dto)

        assertEquals("Use your code", (flow.nodes[0].content as OryNodeContent.Text).text)
        assertEquals(OryNodeContent.Image("data:image/png;base64,abc"), flow.nodes[1].content)
        assertEquals(
            OryNodeContent.Link(OryUiMessage(OryUiMessageId(2), "Help", OryUiMessage.Kind.Info), "https://example.com/help"),
            flow.nodes[2].content,
        )
        assertIs<OryNodeContent.Text>(flow.nodes[0].content)
    }
}
