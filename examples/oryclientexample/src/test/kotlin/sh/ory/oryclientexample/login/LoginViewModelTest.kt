package sh.ory.oryclientexample.login

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryLoginFlowOptions
import sh.ory.oryclient.OryLoginResult
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.ui.userMessage

class LoginViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private var signedIn: OrySession? = null

    private fun viewModel() = LoginViewModel(client, onSignedIn = { signedIn = it })

    @Test
    fun `start loads the login flow into a form and seeds field values`() = runTest {
        val vm = viewModel()

        val state = vm.state.value
        assertIs<LoginUiState.Form>(state)
        assertEquals("login-1", state.flow.id)
        assertEquals(state.flow.makeValues(), vm.formValues)
    }

    @Test
    fun `start creates the flow with the given options`() = runTest {
        val options = OryLoginFlowOptions { refresh = true }
        val vm = LoginViewModel(client, onSignedIn = { signedIn = it }, options = options)

        assertEquals(options, client.lastLoginFlowOptions)
    }

    @Test
    fun `a captcha-protected flow explains itself instead of showing a form that cannot be sent`() = runTest {
        client.createLoginFlowResult =
            Result.success(OryFlow(id = "flow-1", kind = OryFlowKind.LOGIN, requiresCaptcha = true))
        val vm = viewModel()

        assertEquals(LoginUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `a failed flow load shows the failed state`() = runTest {
        client.createLoginFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        assertIs<LoginUiState.Failed>(vm.state.value)
    }

    @Test
    fun `a successful submit reports the session through the callback`() = runTest {
        client.submitLoginResult =
            Result.success(OryFlowResult.Success(OryLoginResult(FakeOryClient.session())))
        val vm = viewModel()
        vm.setValue(field(OryFieldName.Identifier), "user@example.com")

        vm.submit(FakeOryClient.submitAction())

        assertEquals("session-1", signedIn?.id)
        assertEquals("user@example.com", client.lastSubmittedValues?.get(OryFieldName.Identifier))
    }

    @Test
    fun `a pending submit re-renders the returned flow without signing in`() = runTest {
        client.submitLoginResult = Result.success(OryFlowResult.Pending(FakeOryClient.loginFlow()))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<LoginUiState.Form>(vm.state.value)
        assertNull(signedIn)
        assertNull(vm.submitError.value)
    }

    @Test
    fun `wrong credentials point the user at password recovery`() = runTest {
        // Given a server that rejects the password
        val rejected = FakeOryClient.loginFlow(
            messages = listOf(
                FakeOryClient.errorMessage("The provided credentials are invalid.", OryUiMessageId.InvalidCredentials),
            ),
        )
        client.submitLoginResult = Result.success(OryFlowResult.Pending(rejected))
        val vm = viewModel()
        assertFalse(assertIs<LoginUiState.Form>(vm.state.value).emphasizesForgotPassword)

        // When the user submits it
        vm.submit(FakeOryClient.submitAction())

        // Then the form stays and highlights "Forgot password?", without an error of its own
        assertTrue(assertIs<LoginUiState.Form>(vm.state.value).emphasizesForgotPassword)
        assertNull(vm.submitError.value)
    }

    @Test
    fun `a pending submit keeps the typed identifier and clears the password`() = runTest {
        // Given the user typed both fields and the server answers with the same form again
        client.submitLoginResult = Result.success(OryFlowResult.Pending(FakeOryClient.loginFlow()))
        val vm = viewModel()
        vm.setValue(field(OryFieldName.Identifier), "user@example.com")
        vm.setValue(OryInputField(OryFieldName.Password, OryInputField.Kind.Password), "wrong")

        // When the submit returns the pending flow
        vm.submit(FakeOryClient.submitAction())

        // Then the identifier stays and the password must be typed again
        assertEquals("user@example.com", vm.formValues[OryFieldName.Identifier])
        assertEquals("", vm.formValues[OryFieldName.Password])
    }

    @Test
    fun `a thrown error surfaces as a submit error and keeps the form`() = runTest {
        client.submitLoginResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertIs<LoginUiState.Form>(vm.state.value)
        assertNull(signedIn)
        assertEquals(false, vm.isSubmitting.value)
        assertNotNull(vm.submitError.value)
    }

    @Test
    fun `a sign-in that needs a verified address asks the screen to open its verification`() = runTest {
        // Given a project that signs in verified addresses only
        val handle = FakeOryClient.verificationHandle()
        client.submitLoginResult = Result.failure(OryClientException.AddressVerificationRequired(handle))
        val vm = viewModel()

        // When the user signs in with the right password
        vm.submit(FakeOryClient.submitAction())

        // Then the verification is published for the screen, and nobody is signed in
        assertEquals(handle, vm.verificationRequired.value)
        assertNull(signedIn)
        vm.verificationHandled()
        assertNull(vm.verificationRequired.value)
    }

    @Test
    fun `submit is ignored while no flow is loaded`() = runTest {
        client.createLoginFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals(0, client.submitCount)
    }

    private fun field(name: OryFieldName) =
        OryInputField(name = name, kind = OryInputField.Kind.Text)


    @Test
    fun `an expired flow continues on the replacement the server prepared`() = runTest {
        // Given the user took too long and the server prepared a replacement
        client.submitLoginResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "login-2"))
        client.getLoginFlowResult = Result.success(FakeOryClient.loginFlow(id = "login-2"))
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        // Then the form shows the replacement, which explains what happened
        assertEquals("login-2", assertIs<LoginUiState.Form>(vm.state.value).flow.id)
        assertEquals("login-2", client.lastLoginFlowId)
        assertNull(vm.submitError.value)
    }

    @Test
    fun `an expired flow whose replacement needs a captcha explains itself`() = runTest {
        // Given the project turned on the captcha while the form was open, and no new flow can be created.
        client.submitLoginResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "login-2"))
        val vm = viewModel()
        client.getLoginFlowResult =
            Result.success(OryFlow(id = "login-2", kind = OryFlowKind.LOGIN, requiresCaptcha = true))
        client.createLoginFlowResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        // When the user submits the expired form.
        vm.submit(FakeOryClient.submitAction())

        // Then the screen explains the captcha without asking for another flow.
        assertEquals(LoginUiState.Failed(OryClientException.CaptchaRequired().userMessage()), vm.state.value)
    }

    @Test
    fun `an expired flow without a replacement starts a new one and says why`() = runTest {
        client.submitLoginResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        val vm = viewModel()
        client.createLoginFlowResult = Result.success(FakeOryClient.loginFlow(id = "login-3"))

        vm.submit(FakeOryClient.submitAction())

        assertEquals("login-3", assertIs<LoginUiState.Form>(vm.state.value).flow.id)
        assertNotNull(vm.submitError.value)
    }

    @Test
    fun `an expired flow that cannot continue shows why and stays on the form`() = runTest {
        // Given an expired flow whose replacement cannot be fetched right now
        val rateLimited = OryClientException.RateLimited(retryAfterSeconds = 30)
        client.submitLoginResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "login-2"))
        client.getLoginFlowResult = Result.failure(rateLimited)
        val vm = viewModel()
        val expired = assertIs<LoginUiState.Form>(vm.state.value).flow

        vm.submit(FakeOryClient.submitAction())

        // Then the form stays, so the user can try again
        assertEquals(expired, assertIs<LoginUiState.Form>(vm.state.value).flow)
        assertEquals(rateLimited.userMessage(), vm.submitError.value)
    }

    @Test
    fun `a replacement that no longer re-authenticates starts over with the screen's options`() = runTest {
        // Given an expired re-authentication; the server does not carry refresh into the replacement
        client.submitLoginResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "login-2"))
        client.getLoginFlowResult = Result.success(FakeOryClient.loginFlow(id = "login-2", isRefresh = false))
        val vm = LoginViewModel(client, onSignedIn = { signedIn = it }, options = OryLoginFlowOptions { refresh = true })
        client.createLoginFlowResult = Result.success(FakeOryClient.loginFlow(id = "login-3", isRefresh = true))

        vm.submit(FakeOryClient.submitAction())

        // Then a new re-authentication starts
        assertEquals("login-3", assertIs<LoginUiState.Form>(vm.state.value).flow.id)
        assertEquals(true, client.lastLoginFlowOptions?.refresh)
    }

    @Test
    fun `a rejected sign-in shows the server's message`() = runTest {
        client.submitLoginResult = Result.failure(
            OryClientException.Server(
                status = 400,
                errorId = null,
                messages = listOf(FakeOryClient.errorMessage("The request was malformed.")),
            ),
        )
        val vm = viewModel()

        vm.submit(FakeOryClient.submitAction())

        assertEquals("The request was malformed.", vm.submitError.value)
    }
}
