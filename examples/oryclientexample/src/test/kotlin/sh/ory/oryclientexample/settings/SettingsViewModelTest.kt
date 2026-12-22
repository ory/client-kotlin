package sh.ory.oryclientexample.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OrySettingsResult
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.ui.userMessage

class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private var passwordChangedCalls = 0

    private fun viewModel(existingFlowId: String? = null) = SettingsViewModel(
        client = client,
        existingFlowId = existingFlowId,
        onPasswordChanged = { passwordChangedCalls += 1 },
    )

    private fun saved(changedMethod: OryNodeGroup, verification: Boolean = false) = Result.success(
        OryFlowResult.Success(
            OrySettingsResult(
                identity = FakeOryClient.identity(),
                changedMethod = changedMethod,
                verification = if (verification) FakeOryClient.verificationHandle(flowId = "verify-9") else null,
            ),
        ),
    )

    @Test
    fun `start without an id creates a fresh settings flow`() = runTest {
        val vm = viewModel()

        assertIs<SettingsUiState.Form>(vm.state.value)
        assertNull(client.lastSettingsFlowId)
    }

    @Test
    fun `start with an id fetches that existing flow`() = runTest {
        val vm = viewModel(existingFlowId = "settings-42")

        assertIs<SettingsUiState.Form>(vm.state.value)
        assertEquals("settings-42", client.lastSettingsFlowId)
    }

    @Test
    fun `a failed flow load shows the failed state`() = runTest {
        client.createSettingsFlowResult = Result.failure(OryClientException.NotAuthenticated())
        val vm = viewModel()

        assertIs<SettingsUiState.Failed>(vm.state.value)
    }

    @Test
    fun `a validation error re-renders the returned flow`() = runTest {
        client.submitSettingsResult = Result.success(OryFlowResult.Pending(FakeOryClient.settingsFlow(id = "settings-2")))
        val vm = viewModel()

        vm.submit(FakeOryClient.methodAction("password"))

        val state = assertIs<SettingsUiState.Form>(vm.state.value)
        assertEquals("settings-2", state.flow.id)
        assertEquals(0, passwordChangedCalls)
    }

    @Test
    fun `a saved password reports the change`() = runTest {
        client.submitSettingsResult = saved(OryNodeGroup.Password)
        val vm = viewModel()
        val passwordField = (FakeOryClient.settingsFlow().nodes.last().content as OryNodeContent.Input).field
        vm.setValue(passwordField, "n3w-p4ssw0rd")

        vm.submit(FakeOryClient.methodAction("password"))

        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals("n3w-p4ssw0rd", client.lastSubmittedValues?.get(OryFieldName.Password))
        assertEquals(1, passwordChangedCalls)
    }

    @Test
    fun `a saved profile does not count as a password change`() = runTest {
        client.submitSettingsResult = saved(OryNodeGroup.Profile)
        val vm = viewModel()

        vm.submit(FakeOryClient.methodAction("profile"))

        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals(0, passwordChangedCalls)
    }

    @Test
    fun `a changed address that needs verification shows the verification step`() = runTest {
        client.submitSettingsResult = saved(OryNodeGroup.Profile, verification = true)
        val vm = viewModel()

        vm.submit(FakeOryClient.methodAction("profile"))

        val state = assertIs<SettingsUiState.Verification>(vm.state.value)
        assertEquals("verify-9", state.handle.flowId)
    }

    @Test
    fun `finishing the verification step shows the saved state`() = runTest {
        client.submitSettingsResult = saved(OryNodeGroup.Profile, verification = true)
        val vm = viewModel()
        vm.submit(FakeOryClient.methodAction("profile"))

        vm.verificationFinished()

        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals(0, passwordChangedCalls)
    }

    @Test
    fun `a saved password that also needs a verification is reported once that finishes`() = runTest {
        // Given a saved password whose response also asks to verify an address.
        client.submitSettingsResult = saved(OryNodeGroup.Password, verification = true)
        val vm = viewModel()
        vm.submit(FakeOryClient.methodAction("password"))
        assertIs<SettingsUiState.Verification>(vm.state.value)
        assertEquals(0, passwordChangedCalls)

        // When the user finishes the verification.
        vm.verificationFinished()

        // Then the password change is reported.
        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals(1, passwordChangedCalls)
    }

    @Test
    fun `a change needing re-authentication asks the user to confirm it is them`() = runTest {
        client.submitSettingsResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()

        vm.submit(FakeOryClient.methodAction("password"))

        assertEquals(SettingsConfirmation.Reauthentication, vm.confirmation.value)
        assertIs<SettingsUiState.Form>(vm.state.value)
        assertEquals(0, passwordChangedCalls)
    }

    @Test
    fun `a completed re-authentication retries the same change`() = runTest {
        // Given a password change that needed re-authentication
        client.submitSettingsResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()
        val action = FakeOryClient.methodAction("password")
        vm.submit(action)

        // When the refresh login succeeds and the retry is saved
        client.submitSettingsResult = saved(OryNodeGroup.Password)
        vm.confirmed(vm.confirmationAttempt)

        // Then the change was submitted again and saved
        assertNull(vm.confirmation.value)
        assertEquals(2, client.submitCount)
        assertEquals(action, client.lastSubmittedAction)
        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals(1, passwordChangedCalls)
    }

    @Test
    fun `cancelling the re-authentication keeps the form with an explanation`() = runTest {
        client.submitSettingsResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()
        vm.submit(FakeOryClient.methodAction("password"))

        vm.cancelConfirmation()

        assertNull(vm.confirmation.value)
        assertIs<SettingsUiState.Form>(vm.state.value)
        assertNotNull(vm.submitError.value)
        assertEquals(1, client.submitCount)
    }

    @Test
    fun `each confirmation starts its own login flow`() = runTest {
        client.submitSettingsResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()
        vm.submit(FakeOryClient.methodAction("password"))
        val first = vm.confirmationAttempt
        vm.cancelConfirmation()

        vm.submit(FakeOryClient.methodAction("password"))

        assertNotEquals(first, vm.confirmationAttempt)
    }

    @Test
    fun `a settings flow that needs the second factor asks for it instead of failing`() = runTest {
        // Given a recovery session without the second factor the project requires for settings
        client.getSettingsFlowResult = Result.failure(OryClientException.SecondFactorRequired())

        // When recovery's settings flow is loaded
        val vm = viewModel(existingFlowId = "settings-42")

        // Then the screen asks for the second factor
        assertEquals(SettingsConfirmation.SecondFactor, vm.confirmation.value)
        assertIs<SettingsUiState.Loading>(vm.state.value)
    }

    @Test
    fun `a completed second factor loads the same flow so recovery can set the password`() = runTest {
        // Given recovery's settings flow needed the second factor
        client.getSettingsFlowResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel(existingFlowId = "settings-42")

        // When the second factor is completed and the new password saved
        client.getSettingsFlowResult = Result.success(FakeOryClient.settingsFlow(id = "settings-42"))
        vm.confirmed(vm.confirmationAttempt)
        client.submitSettingsResult = saved(OryNodeGroup.Password)
        vm.submit(FakeOryClient.methodAction("password"))

        // Then the same flow was loaded again and the password change was reported
        assertNull(vm.confirmation.value)
        assertEquals("settings-42", client.lastSettingsFlowId)
        assertIs<SettingsUiState.Saved>(vm.state.value)
        assertEquals(1, passwordChangedCalls)
    }

    @Test
    fun `a change that needs the second factor is retried after it`() = runTest {
        // Given a change rejected for a missing second factor
        client.submitSettingsResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel()
        val action = FakeOryClient.methodAction("password")
        vm.submit(action)
        assertEquals(SettingsConfirmation.SecondFactor, vm.confirmation.value)

        // When the second factor is completed
        client.submitSettingsResult = saved(OryNodeGroup.Password)
        vm.confirmed(vm.confirmationAttempt)

        // Then the same change was submitted again and saved
        assertEquals(2, client.submitCount)
        assertEquals(action, client.lastSubmittedAction)
        assertIs<SettingsUiState.Saved>(vm.state.value)
    }

    @Test
    fun `cancelling the second factor before the flow loads explains the failure`() = runTest {
        client.getSettingsFlowResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel(existingFlowId = "settings-42")
        assertEquals(SettingsConfirmation.SecondFactor, vm.confirmation.value)

        vm.cancelConfirmation()

        assertNull(vm.confirmation.value)
        assertIs<SettingsUiState.Failed>(vm.state.value)
    }


    @Test
    fun `an expired settings flow continues on the replacement the server prepared`() = runTest {
        client.submitSettingsResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = "settings-2"))
        client.getSettingsFlowResult = Result.success(FakeOryClient.settingsFlow(id = "settings-2"))
        val vm = viewModel()

        vm.submit(FakeOryClient.methodAction("password"))

        assertEquals("settings-2", assertIs<SettingsUiState.Form>(vm.state.value).flow.id)
        assertEquals("settings-2", client.lastSettingsFlowId)
        assertNull(vm.submitError.value)
    }

    @Test
    fun `an expired flow from recovery that cannot continue shows why in place of the form`() = runTest {
        val rateLimited = OryClientException.RateLimited(retryAfterSeconds = 30)
        client.getSettingsFlowResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        client.createSettingsFlowResult = Result.failure(rateLimited)

        val vm = viewModel(existingFlowId = "settings-42")

        assertEquals(rateLimited.userMessage(), assertIs<SettingsUiState.Failed>(vm.state.value).message)
    }

    @Test
    fun `an expired flow from recovery that needs the second factor continues after it`() = runTest {
        // Given recovery handed over an expired flow and a new one needs the second factor
        client.getSettingsFlowResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        client.createSettingsFlowResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel(existingFlowId = "settings-42")
        assertEquals(SettingsConfirmation.SecondFactor, vm.confirmation.value)

        // When the second factor is completed
        client.createSettingsFlowResult = Result.success(FakeOryClient.settingsFlow(id = "settings-new"))
        vm.confirmed(vm.confirmationAttempt)

        // Then the new settings flow is shown
        assertEquals("settings-new", assertIs<SettingsUiState.Form>(vm.state.value).flow.id)
    }

    @Test
    fun `an expired flow from recovery starts a new settings flow and says why`() = runTest {
        client.getSettingsFlowResult = Result.failure(OryClientException.FlowExpired(replacementFlowId = null))
        client.createSettingsFlowResult = Result.success(FakeOryClient.settingsFlow(id = "settings-new"))

        val vm = viewModel(existingFlowId = "settings-42")

        assertEquals("settings-new", assertIs<SettingsUiState.Form>(vm.state.value).flow.id)
        assertNotNull(vm.submitError.value)
    }

    @Test
    fun `a sign-in from a dismissed confirmation does not complete a later one`() = runTest {
        // Given a confirmation the user dismissed, and a second one for the next attempt
        client.submitSettingsResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()
        vm.submit(FakeOryClient.methodAction("password"))
        val dismissed = vm.confirmationAttempt
        vm.cancelConfirmation()
        vm.submit(FakeOryClient.methodAction("password"))

        // When the dismissed attempt's sign-in finishes late
        client.submitSettingsResult = saved(OryNodeGroup.Password)
        vm.confirmed(dismissed)

        // Then the second attempt still waits for its own sign-in
        assertEquals(SettingsConfirmation.Reauthentication, vm.confirmation.value)
        assertEquals(2, client.submitCount)
    }
}
