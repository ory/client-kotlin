package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import sh.ory.oryclient.internal.dto.RecoveryFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.Fixtures

class RecoveryAddressStepsTest {

    // Steps

    @Test
    fun `the address step asks for a recovery address and offers nothing to go back to`() {
        val flow = flow(AWAITING_ADDRESS)

        assertEquals(OryFlowState.RecoveryAwaitingAddress, flow.state)
        assertEquals(listOf(OryFieldName.RecoveryAddress.wireName), flow.nodes.map { it.id })
        assertTrue(flow.recoveryAddressActions.isEmpty())
        assertNull(flow.previousStepAction)
        assertNull(flow.resendCodeAction)
    }

    @Test
    fun `the choice step lists every masked address in server order and nothing else to press`() {
        val flow = flow(AWAITING_ADDRESS_CHOICE)

        assertEquals(OryFlowState.RecoveryAwaitingAddressChoice, flow.state)
        assertTrue(flow.nodes.isEmpty())
        assertEquals(listOf("al****@example.com", "ba****@example.org"), flow.recoveryAddressActions.map { it.label?.text })
        assertEquals(flow.actions, flow.recoveryAddressActions)
        assertNull(flow.previousStepAction)
        assertNull(flow.resendCodeAction)
    }

    @Test
    fun `the confirmation step asks for the address in full, with a way back and no resend`() {
        val flow = flow(CONFIRMING_ADDRESS)

        assertEquals(OryFlowState.RecoveryConfirmingAddress, flow.state)
        assertEquals(listOf(OryFieldName.RecoveryConfirmAddress.wireName), flow.nodes.map { it.id })
        assertTrue(flow.recoveryAddressActions.isEmpty())
        assertEquals("previous", flow.previousStepAction?.value)
        assertNull(flow.resendCodeAction)
    }

    @Test
    fun `the code step names the masked address and offers a new code and a way back`() {
        val flow = flow(AWAITING_CODE)

        assertEquals(OryFlowState.RecoveryAwaitingCode, flow.state)
        assertEquals(listOf(OryFieldName.Code.wireName), flow.nodes.map { it.id })
        assertEquals(listOf(OryUiMessageId.RecoveryCodeSentToMaskedAddress), flow.messages.map { it.id })
        assertEquals(OryJsonValue.StringValue("ba****@example.org"), flow.messages.single().context["masked_address"])
        assertTrue(flow.recoveryAddressActions.isEmpty())
        assertEquals("previous", flow.previousStepAction?.value)
        assertEquals(OryFieldName.RecoveryConfirmAddress, flow.resendCodeAction?.name)
    }

    @Test
    fun `the code step tells how long a code is and which characters it has`() {
        for ((wireMode, inputMode) in listOf("numeric" to OryInputField.InputMode.Numeric, "text" to OryInputField.InputMode.Text)) {
            // Given a project with codes of eight of these characters
            val flow = flow(AWAITING_CODE) {
                it.replace("\"inputmode\": \"numeric\"", "\"inputmode\": \"$wireMode\"").replace("\"maxlength\": 6", "\"maxlength\": 8")
            }

            // Then the field says so
            val code = (flow.nodes.single().content as OryNodeContent.Input).field
            assertEquals(inputMode, code.inputMode)
            assertEquals(8, code.maxLength)
        }
    }

    @Test
    fun `a confirmation button is a resend only on the code step`() {
        val button = OryInputField(
            OryFieldName.RecoveryConfirmAddress,
            OryInputField.Kind.Submit,
            value = "backup@example.org",
            group = OryNodeGroup.Code,
        )
        val otherStates = listOf(
            null,
            OryFlowState.RecoveryAwaitingAddress,
            OryFlowState.RecoveryAwaitingAddressChoice,
            OryFlowState.RecoveryConfirmingAddress,
            OryFlowState.SentEmail,
        )

        for (state in otherStates) {
            assertNull(OryFlow("f", OryFlowKind.RECOVERY, actions = listOf(button), state = state).resendCodeAction, "$state")
        }
        val codeStep = OryFlow("f", OryFlowKind.RECOVERY, actions = listOf(button), state = OryFlowState.RecoveryAwaitingCode)
        assertEquals(button, codeStep.resendCodeAction)
    }

    // Submissions

    @Test
    fun `the entered address is sent without the spaces around it`() {
        // Given the address step, whose field Ory sends as plain text
        val flow = flow(AWAITING_ADDRESS)
        val values = flow.makeValues().with(OryFieldName.RecoveryAddress, " alex@example.com\n")

        // When the user continues
        val body = flow.makeBody(values, pressing = submitAction(flow))

        // Then
        assertEquals(
            mapOf("csrf_token" to "csrf-rec", "recovery_address" to "alex@example.com", "method" to "code"),
            body.fields,
        )
    }

    @Test
    fun `choosing an address sends the server's token unchanged, with the address entered before`() {
        // Given two addresses to choose from
        val flow = flow(AWAITING_ADDRESS_CHOICE)
        val chosen = flow.recoveryAddressActions.last()

        // When the user picks the second one
        val body = flow.makeBody(flow.makeValues(), pressing = chosen)

        // Then
        assertEquals(
            mapOf(
                "csrf_token" to "csrf-rec",
                "method" to "code",
                "recovery_address" to "alex@example.com",
                "recovery_select_address" to chosen.value,
            ),
            body.fields,
        )
    }

    @Test
    fun `confirming sends the full address without the spaces around it`() {
        for ((kind, typed) in listOf("email" to "backup@example.org ", "tel" to " +4915112345678\n")) {
            // Given the confirmation of an email address or of a phone number
            val flow = flow(CONFIRMING_ADDRESS) { it.replace(""""type": "email"""", """"type": "$kind"""") }
            val values = flow.makeValues().with(OryFieldName.RecoveryConfirmAddress, typed)

            // When
            val body = flow.makeBody(values, pressing = submitAction(flow))

            // Then
            assertEquals(
                mapOf(
                    "csrf_token" to "csrf-rec",
                    "method" to "code",
                    "recovery_address" to "alex@example.com",
                    "recovery_confirm_address" to typed.trim(),
                ),
                body.fields,
                kind,
            )
        }
    }

    @Test
    fun `going back names the previous screen`() {
        for (step in listOf(CONFIRMING_ADDRESS, AWAITING_CODE)) {
            // Given a step after the choice
            val flow = flow(step)

            // When
            val body = flow.makeBody(flow.makeValues(), pressing = checkNotNull(flow.previousStepAction))

            // Then the address entered first goes along, from which Ory builds the choice again
            assertEquals("previous", body.fields["screen"], step)
            assertEquals("alex@example.com", body.fields["recovery_address"], step)
        }
    }

    @Test
    fun `resending sends the typed code empty, with the address the code goes to`() {
        // Given a code step where the user typed a code
        val flow = flow(AWAITING_CODE)
        val values = flow.makeValues().with(OryFieldName.Code, "123456")

        // When
        val body = flow.makeBody(values, pressing = checkNotNull(flow.resendCodeAction))

        // Then
        assertEquals("", body.fields["code"])
        assertEquals("backup@example.org", body.fields["recovery_confirm_address"])
    }

    @Test
    fun `submitting the code sends it, without asking for a new one`() {
        // Given
        val flow = flow(AWAITING_CODE)
        val values = flow.makeValues().with(OryFieldName.Code, "123456")

        // When
        val body = flow.makeBody(values, pressing = submitAction(flow))

        // Then
        assertEquals("123456", body.fields["code"])
        assertNull(body.fields["recovery_confirm_address"])
    }

    private fun flow(fixture: String, edit: (String) -> String = { it }): OryFlow =
        FlowMapper.recovery(OryJson.decodeFromString(RecoveryFlow.serializer(), edit(Fixtures.load(fixture))))

    private fun submitAction(flow: OryFlow): OryInputField = flow.actions.single { it.name == OryFieldName.Method }

    private companion object {
        const val AWAITING_ADDRESS = "recovery-v2-awaiting-address"
        const val AWAITING_ADDRESS_CHOICE = "recovery-v2-awaiting-address-choice"
        const val CONFIRMING_ADDRESS = "recovery-v2-confirming-address"
        const val AWAITING_CODE = "recovery-v2-awaiting-code"
    }
}
