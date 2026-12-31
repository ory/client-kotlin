package sh.ory.oryclientexample.recovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryFlowState
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryNode
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryRecoveryResult
import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.ui.userMessage

class RecoveryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private var recoveredCalls = 0

    private fun viewModel() = RecoveryViewModel(client = client, onRecovered = { recoveredCalls += 1 })

    @Test
    fun `start creates a recovery flow and shows its form`() = runTest {
        val vm = viewModel()

        val state = vm.state.value
        assertIs<RecoveryUiState.Form>(state)
        assertEquals("recovery-1", state.flow.id)
        assertEquals(state.flow.makeValues(), vm.formValues)
    }

    @Test
    fun `a captcha-protected flow explains itself instead of showing a form that cannot be sent`() = runTest {
        client.createRecoveryFlowResult =
            Result.success(OryFlow(id = "flow-1", kind = OryFlowKind.RECOVERY, requiresCaptcha = true))
        val vm = viewModel()

        assertEquals(RecoveryUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `a failed flow load shows the failed state`() = runTest {
        client.createRecoveryFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        assertIs<RecoveryUiState.Failed>(vm.state.value)
    }

    @Test
    fun `submitting the address sends the typed value and renders the code step`() = runTest {
        val codeStep = FakeOryClient.recoveryFlow(id = "recovery-1", field = OryFieldName.Code)
        client.submitRecoveryResult = Result.success(OryFlowResult.Pending(codeStep))
        val vm = viewModel()
        val form = assertIs<RecoveryUiState.Form>(vm.state.value)
        val emailField = (form.flow.nodes.single().content as OryNodeContent.Input).field
        vm.setValue(emailField, "user@example.com")

        vm.submit(FakeOryClient.codeAction())

        assertEquals("user@example.com", client.lastSubmittedValues?.get(OryFieldName("email")))
        val next = assertIs<RecoveryUiState.Form>(vm.state.value)
        assertEquals(listOf(OryFieldName.Code.wireName), next.flow.nodes.map { it.id })
        assertEquals(next.flow.makeValues(), vm.formValues)
    }

    @Test
    fun `recovery shows each step Ory returns, and the way back from the code to the address choice`() = runTest {
        // Given a recovery whose account has a second address
        val choose = OryInputField(OryFieldName.RecoverySelectAddress, OryInputField.Kind.Submit, value = "token", group = OryNodeGroup.Code)
        val back = OryInputField(OryFieldName.Screen, OryInputField.Kind.Submit, value = "previous", group = OryNodeGroup.Code)
        val resend = OryInputField(OryFieldName.RecoveryConfirmAddress, OryInputField.Kind.Submit, value = "b@example.org", group = OryNodeGroup.Code)
        val code = OryInputField(OryFieldName.Code, OryInputField.Kind.Text, group = OryNodeGroup.Code)
        val choice = OryFlow("recovery-1", OryFlowKind.RECOVERY, actions = listOf(choose), state = OryFlowState.RecoveryAwaitingAddressChoice)
        val codeStep = OryFlow(
            "recovery-1",
            OryFlowKind.RECOVERY,
            nodes = listOf(OryNode("code", OryNodeGroup.Code, content = OryNodeContent.Input(code))),
            actions = listOf(FakeOryClient.codeAction(), resend, back),
            state = OryFlowState.RecoveryAwaitingCode,
        )
        client.submitRecoveryResult = Result.success(OryFlowResult.Pending(choice))
        val vm = viewModel()
        fun shownFlow() = assertIs<RecoveryUiState.Form>(vm.state.value).flow

        // When the address is entered, then the choice is shown
        vm.submit(FakeOryClient.codeAction())
        assertEquals(listOf(choose), shownFlow().recoveryAddressActions)

        // When an address is chosen that needs no confirmation, then the code step follows
        client.submitRecoveryResult = Result.success(OryFlowResult.Pending(codeStep))
        vm.submit(choose)
        assertEquals(resend, shownFlow().resendCodeAction)

        // When a new code is requested, then the typed one is cleared
        vm.setValue(code, "123456")
        vm.submit(resend)
        assertEquals("", vm.formValues[code])

        // When the user goes back, then the choice is shown again
        client.submitRecoveryResult = Result.success(OryFlowResult.Pending(choice))
        vm.submit(assertNotNull(shownFlow().previousStepAction))
        assertEquals(choice, shownFlow())
    }

    @Test
    fun `a completed recovery with a settings handle asks for a new password`() = runTest {
        client.submitRecoveryResult = Result.success(
            OryFlowResult.Success(OryRecoveryResult(settings = OrySettingsHandle("settings-1"))),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.codeAction())

        val state = assertIs<RecoveryUiState.SetNewPassword>(vm.state.value)
        assertEquals(OrySettingsHandle("settings-1"), state.settings)
        assertEquals(0, recoveredCalls)
    }

    @Test
    fun `a saved new password completes recovery`() = runTest {
        client.submitRecoveryResult = Result.success(
            OryFlowResult.Success(OryRecoveryResult(settings = OrySettingsHandle("settings-1"))),
        )
        val vm = viewModel()
        vm.submit(FakeOryClient.codeAction())

        vm.passwordChanged()

        assertIs<RecoveryUiState.Recovered>(vm.state.value)
        assertEquals(0, recoveredCalls, "the user confirms before leaving the recovery screen")
    }

    @Test
    fun `a completed recovery without a settings step is recovered right away`() = runTest {
        client.submitRecoveryResult = Result.success(OryFlowResult.Success(OryRecoveryResult(settings = null)))
        val vm = viewModel()

        vm.submit(FakeOryClient.codeAction())

        assertIs<RecoveryUiState.Recovered>(vm.state.value)
    }

    @Test
    fun `a failed submit keeps the form and shows the error`() = runTest {
        client.submitRecoveryResult = Result.failure(OryClientException.RateLimited(retryAfterSeconds = null))
        val vm = viewModel()

        vm.submit(FakeOryClient.codeAction())

        assertIs<RecoveryUiState.Form>(vm.state.value)
        assertNotNull(vm.submitError.value)
        assertFalse(vm.isSubmitting.value)
    }

    @Test
    fun `finish after recovery hands over to the app`() = runTest {
        client.submitRecoveryResult = Result.success(OryFlowResult.Success(OryRecoveryResult(settings = null)))
        val vm = viewModel()
        vm.submit(FakeOryClient.codeAction())

        vm.finish()

        assertEquals(1, recoveredCalls)
    }

    @Test
    fun `finish before the new password is saved does nothing`() = runTest {
        client.submitRecoveryResult = Result.success(
            OryFlowResult.Success(OryRecoveryResult(settings = OrySettingsHandle("settings-1"))),
        )
        val vm = viewModel()
        vm.submit(FakeOryClient.codeAction())

        vm.finish()

        assertEquals(0, recoveredCalls)
        assertIs<RecoveryUiState.SetNewPassword>(vm.state.value)
    }

    @Test
    fun `finish before recovery completes does nothing`() = runTest {
        val vm = viewModel()

        vm.finish()

        assertEquals(0, recoveredCalls)
        assertTrue(vm.state.value is RecoveryUiState.Form)
    }


    @Test
    fun `an expired flow continues on the replacement the server prepared`() = runTest {
        client.submitRecoveryResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "recovery-2"))
        client.getRecoveryFlowResult = Result.success(FakeOryClient.recoveryFlow(id = "recovery-2"))
        val vm = viewModel()

        vm.submit(FakeOryClient.codeAction())

        assertEquals("recovery-2", assertIs<RecoveryUiState.Form>(vm.state.value).flow.id)
        assertEquals("recovery-2", client.lastRecoveryFlowId)
    }

    @Test
    fun `an expired flow whose replacement needs a captcha explains itself`() = runTest {
        // Given the project turned on the captcha while the form was open, and no new flow can be created.
        client.submitRecoveryResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "recovery-2"))
        val vm = viewModel()
        client.getRecoveryFlowResult =
            Result.success(OryFlow(id = "recovery-2", kind = OryFlowKind.RECOVERY, requiresCaptcha = true))
        client.createRecoveryFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        // When the user submits the expired form.
        vm.submit(FakeOryClient.submitAction())

        // Then the screen explains the captcha without asking for another flow.
        assertEquals(RecoveryUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `an expired flow without a replacement starts a new one and says why`() = runTest {
        client.submitRecoveryResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        val vm = viewModel()
        client.createRecoveryFlowResult = Result.success(FakeOryClient.recoveryFlow(id = "recovery-3"))

        vm.submit(FakeOryClient.codeAction())

        assertEquals("recovery-3", assertIs<RecoveryUiState.Form>(vm.state.value).flow.id)
        assertNotNull(vm.submitError.value)
    }
}
