package sh.ory.oryclientexample.registration

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryRegistrationResult
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.ui.userMessage

class RegistrationViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private var signedIn: OrySession? = null

    private fun viewModel() = RegistrationViewModel(client = client, onSignedIn = { signedIn = it })

    @Test
    fun `start loads the registration flow into a form and seeds field values`() = runTest {
        val vm = viewModel()

        val state = vm.state.value
        assertIs<RegistrationUiState.Form>(state)
        assertEquals("registration-1", state.flow.id)
        assertEquals(state.flow.makeValues(), vm.formValues)
    }

    @Test
    fun `a captcha-protected flow explains itself instead of showing a form that cannot be sent`() = runTest {
        client.createRegistrationFlowResult =
            Result.success(OryFlow(id = "flow-1", kind = OryFlowKind.REGISTRATION, requiresCaptcha = true))
        val vm = viewModel()

        assertEquals(RegistrationUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `a failed flow load shows the failed state`() = runTest {
        client.createRegistrationFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        assertIs<RegistrationUiState.Failed>(vm.state.value)
    }

    @Test
    fun `a registration that signs in reports the session`() = runTest {
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(
                OryRegistrationResult(
                    identity = FakeOryClient.identity(),
                    session = OryAuthenticatedSession(FakeOryClient.session()),
                ),
            ),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals("session-1", signedIn?.id)
        assertNull(vm.next.value)
    }

    @Test
    fun `a registration requiring verification reports the handle`() = runTest {
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(
                OryRegistrationResult(
                    identity = FakeOryClient.identity(),
                    session = null,
                    verification = FakeOryClient.verificationHandle(),
                ),
            ),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertNull(signedIn)
        assertEquals(RegistrationNext.Verify(FakeOryClient.verificationHandle()), vm.next.value)
    }

    @Test
    fun `a registration that signs in and asks for verification verifies first`() = runTest {
        // Given a project that signs in after registration and verifies addresses
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(
                OryRegistrationResult(
                    identity = FakeOryClient.identity(),
                    session = OryAuthenticatedSession(FakeOryClient.session()),
                    verification = FakeOryClient.verificationHandle(),
                ),
            ),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        // Then the screen opens the verification before the app
        assertEquals(RegistrationNext.Verify(FakeOryClient.verificationHandle(), signedIn = true), vm.next.value)
        assertNull(signedIn)
    }

    @Test
    fun `a registration with neither session nor verification reports account created`() = runTest {
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(
                OryRegistrationResult(identity = FakeOryClient.identity(), session = null),
            ),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals(RegistrationNext.SignIn, vm.next.value)
        assertNull(signedIn)
    }

    @Test
    fun `the next step is cleared once the screen navigated to it`() = runTest {
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(OryRegistrationResult(identity = FakeOryClient.identity(), session = null)),
        )
        val vm = viewModel()
        vm.submit(FakeOryClient.submitAction())

        vm.nextHandled()

        assertNull(vm.next.value)
    }

    @Test
    fun `a pending submit re-renders the returned flow without routing`() = runTest {
        client.submitRegistrationResult = Result.success(OryFlowResult.Pending(FakeOryClient.registrationFlow()))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<RegistrationUiState.Form>(vm.state.value)
        assertNull(signedIn)
        assertNull(vm.next.value)
    }

    @Test
    fun `a thrown error surfaces as a submit error and keeps the form`() = runTest {
        client.submitRegistrationResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<RegistrationUiState.Form>(vm.state.value)
        assertEquals(false, vm.isSubmitting.value)
        assertNotNull(vm.submitError.value)
    }

    @Test
    fun `submit is ignored while no flow is loaded`() = runTest {
        client.createRegistrationFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals(0, client.submitCount)
    }

    @Test
    fun `submitted values include the user's entries`() = runTest {
        client.submitRegistrationResult = Result.success(
            OryFlowResult.Success(
                OryRegistrationResult(identity = FakeOryClient.identity(), session = null),
            ),
        )
        val vm = viewModel()
        vm.setValue(field(OryFieldName("traits.email")), "new@example.com")

        vm.submit(FakeOryClient.submitAction())

        assertEquals("new@example.com", client.lastSubmittedValues?.get(OryFieldName("traits.email")))
    }

    private fun field(name: OryFieldName) =
        OryInputField(name = name, kind = OryInputField.Kind.Text)


    @Test
    fun `an expired flow continues on the replacement the server prepared`() = runTest {
        client.submitRegistrationResult =
            Result.failure(OryClientException.FlowExpired(replacementFlowId = "registration-2"))
        client.getRegistrationFlowResult = Result.success(FakeOryClient.registrationFlow(id = "registration-2"))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals("registration-2", assertIs<RegistrationUiState.Form>(vm.state.value).flow.id)
        assertEquals("registration-2", client.lastRegistrationFlowId)
    }

    @Test
    fun `an expired flow whose replacement needs a captcha explains itself`() = runTest {
        // Given the project turned on the captcha while the form was open, and no new flow can be created.
        client.submitRegistrationResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "registration-2"))
        val vm = viewModel()
        client.getRegistrationFlowResult =
            Result.success(OryFlow(id = "registration-2", kind = OryFlowKind.REGISTRATION, requiresCaptcha = true))
        client.createRegistrationFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        // When the user submits the expired form.
        vm.submit(FakeOryClient.submitAction())

        // Then the screen explains the captcha without asking for another flow.
        assertEquals(RegistrationUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `an expired flow without a replacement starts a new one and says why`() = runTest {
        client.submitRegistrationResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        val vm = viewModel()
        client.createRegistrationFlowResult = Result.success(FakeOryClient.registrationFlow(id = "registration-3"))

        vm.submit(FakeOryClient.submitAction())

        assertEquals("registration-3", assertIs<RegistrationUiState.Form>(vm.state.value).flow.id)
        assertNotNull(vm.submitError.value)
    }
}
