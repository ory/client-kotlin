package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals

class ResendCodeBodyTest {

    @Test
    fun `resend sends the code empty in a login flow`() =
        assertResendSendsEmptyCode(OryFlowKind.LOGIN, resendButton)

    @Test
    fun `resend sends the code empty in a registration flow`() =
        assertResendSendsEmptyCode(OryFlowKind.REGISTRATION, resendButton)

    @Test
    fun `resend sends the code empty in a recovery flow`() =
        assertResendSendsEmptyCode(OryFlowKind.RECOVERY, emailButton)

    @Test
    fun `resend sends the code empty in a verification flow`() =
        assertResendSendsEmptyCode(OryFlowKind.VERIFICATION, emailButton)

    @Test
    fun `the code submit button keeps the code`() {
        // Given a code step whose code field holds a code
        val flow = codeStep(OryFlowKind.LOGIN, resendButton)

        // When the code submit button is pressed
        val body = flow.makeBody(flow.makeValues(), pressing = codeSubmit)

        // Then the code is sent
        assertEquals("123456", body.fields["code"])
    }

    private fun assertResendSendsEmptyCode(kind: OryFlowKind, resend: OryInputField) {
        // Given a code step whose code field the server prefilled, as after an emailed link was opened
        val flow = codeStep(kind, resend)

        // When the resend button is pressed with the prefilled values
        val body = flow.makeBody(flow.makeValues(), pressing = checkNotNull(flow.resendCodeAction))

        // Then the code is sent empty, so the server sends a new one
        assertEquals("", body.fields["code"])
        assertEquals(resend.value, body.fields[resend.name.wireName])
    }

    private fun codeStep(kind: OryFlowKind, resend: OryInputField): OryFlow {
        val code = OryInputField(OryFieldName.Code, OryInputField.Kind.Text, value = "123456", group = OryNodeGroup.Code)
        return OryFlow(
            id = "flow-1",
            kind = kind,
            expiresAt = null,
            messages = emptyList(),
            nodes = listOf(OryNode(id = "code", group = OryNodeGroup.Code, content = OryNodeContent.Input(code))),
            actions = listOf(codeSubmit, resend),
            activeMethod = OryNodeGroup.Code,
            state = null,
            submittedIdentifier = null,
            requestedAal = null,
            isRefresh = false,
            firstFactorDeviceMethods = emptySet(),
            requiresCaptcha = false,
            submission = OrySubmission(
                action = "https://example.com/self-service/flow?flow=flow-1",
                method = "POST",
                values = mapOf("csrf_token" to "csrf-abc"),
            ),
        )
    }

    private val codeSubmit =
        OryInputField(OryFieldName.Method, OryInputField.Kind.Submit, value = "code", group = OryNodeGroup.Code)
    private val resendButton =
        OryInputField(OryFieldName.Resend, OryInputField.Kind.Submit, value = "code", group = OryNodeGroup.Code)
    private val emailButton =
        OryInputField(OryFieldName.Email, OryInputField.Kind.Submit, value = "user@example.com", group = OryNodeGroup.Code)
}
