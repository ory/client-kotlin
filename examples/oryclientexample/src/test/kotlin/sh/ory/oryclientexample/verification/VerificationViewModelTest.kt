package sh.ory.oryclientexample.verification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryVerificationResult
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.ui.userMessage

class VerificationViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private fun viewModel(existingFlowId: String? = null) = VerificationViewModel(
        client = client,
        existingFlowId = existingFlowId,
    )

    @Test
    fun `start without an id creates a fresh verification flow`() = runTest {
        val vm = viewModel()

        val state = vm.state.value
        assertIs<VerificationUiState.Form>(state)
        assertEquals("verify-1", state.flow.id)
        assertNull(client.lastVerificationFlowId)
    }

    @Test
    fun `start with an id fetches that existing flow`() = runTest {
        val vm = viewModel(existingFlowId = "verify-42")

        assertIs<VerificationUiState.Form>(vm.state.value)
        assertEquals("verify-42", client.lastVerificationFlowId)
    }

    @Test
    fun `a captcha-protected flow explains itself instead of showing a form that cannot be sent`() = runTest {
        client.createVerificationFlowResult =
            Result.success(OryFlow(id = "flow-1", kind = OryFlowKind.VERIFICATION, requiresCaptcha = true))
        val vm = viewModel()

        assertEquals(VerificationUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `a failed flow load shows the failed state`() = runTest {
        client.createVerificationFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        assertIs<VerificationUiState.Failed>(vm.state.value)
    }

    @Test
    fun `a completed submit moves to the verified state`() = runTest {
        client.submitVerificationResult = Result.success(OryFlowResult.Success(OryVerificationResult()))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<VerificationUiState.Verified>(vm.state.value)
    }

    @Test
    fun `a pending submit re-renders the next step`() = runTest {
        client.submitVerificationResult = Result.success(OryFlowResult.Pending(FakeOryClient.verificationFlow()))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<VerificationUiState.Form>(vm.state.value)
    }

    @Test
    fun `a thrown error surfaces as a submit error and keeps the form`() = runTest {
        client.submitVerificationResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<VerificationUiState.Form>(vm.state.value)
        assertEquals(false, vm.isSubmitting.value)
        assertNotNull(vm.submitError.value)
    }


    @Test
    fun `an expired flow from another screen starts a new verification and says why`() = runTest {
        // Given the verification flow that registration handed over expired
        client.getVerificationFlowResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        client.createVerificationFlowResult = Result.success(FakeOryClient.verificationFlow(id = "verify-new"))

        val vm = viewModel(existingFlowId = "verify-42")

        assertEquals("verify-new", assertIs<VerificationUiState.Form>(vm.state.value).flow.id)
        assertNotNull(vm.submitError.value)
    }

    @Test
    fun `an expired flow whose replacement needs a captcha explains itself`() = runTest {
        // Given the project turned on the captcha while the form was open, and no new flow can be created.
        client.submitVerificationResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "verify-2"))
        val vm = viewModel()
        client.getVerificationFlowResult =
            Result.success(OryFlow(id = "verify-2", kind = OryFlowKind.VERIFICATION, requiresCaptcha = true))
        client.createVerificationFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        // When the user submits the expired form.
        vm.submit(FakeOryClient.submitAction())

        // Then the screen explains the captcha without asking for another flow.
        assertEquals(VerificationUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `an expired flow on submit continues on the replacement`() = runTest {
        client.submitVerificationResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "verify-2"))
        val vm = viewModel()
        client.getVerificationFlowResult = Result.success(FakeOryClient.verificationFlow(id = "verify-2"))

        vm.submit(FakeOryClient.submitAction())

        assertEquals("verify-2", assertIs<VerificationUiState.Form>(vm.state.value).flow.id)
        assertEquals("verify-2", client.lastVerificationFlowId)
    }
}
