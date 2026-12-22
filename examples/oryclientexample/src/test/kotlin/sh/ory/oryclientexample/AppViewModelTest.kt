package sh.ory.oryclientexample

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryAuthenticationState
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryPendingStep
import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule

class AppViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private fun viewModel() = AppViewModel(client)

    private fun signedIn(pendingStep: OryPendingStep? = null) {
        client.authenticationStateValue.value = OryAuthenticationState.SignedIn(pendingStep)
    }

    @Test
    fun `a stored valid session routes straight to signed in`() = runTest {
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()

        val state = vm.state.value
        assertIs<AppUiState.SignedIn>(state)
        assertEquals("session-1", state.session.id)
    }

    @Test
    fun `no stored session routes to signed out without asking the server`() = runTest {
        val vm = viewModel()

        assertIs<AppUiState.SignedOut>(vm.state.value)
        assertEquals(0, client.currentSessionCount)
    }

    @Test
    fun `a stored session that needs a second factor routes to step-up`() = runTest {
        signedIn()
        client.currentSessionResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel()

        assertIs<AppUiState.NeedsSecondFactor>(vm.state.value)
    }

    @Test
    fun `a cleared token returns to sign-in from anywhere`() = runTest {
        // Given a signed-in app
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()

        // When the client clears the token, for example after the server rejected it
        client.authenticationStateValue.value = OryAuthenticationState.SignedOut

        // Then the app returns to sign-in
        assertIs<AppUiState.SignedOut>(vm.state.value)
    }

    @Test
    fun `a token stored during a journey does not enter the app`() = runTest {
        // Given a signed-out app in the recovery journey
        val vm = viewModel()

        // When recovery stores the token before the new password is set
        signedIn()

        // Then the journey stays in charge
        assertIs<AppUiState.SignedOut>(vm.state.value)
        assertEquals(0, client.currentSessionCount)
    }

    @Test
    fun `a completed second factor routes to the signed-in screen`() = runTest {
        signedIn()
        client.currentSessionResult = Result.failure(OryClientException.SecondFactorRequired())
        val vm = viewModel()

        vm.onSecondFactorCompleted(FakeOryClient.session())

        assertIs<AppUiState.SignedIn>(vm.state.value)
    }

    @Test
    fun `a sign-in enters with its session without asking the server again`() = runTest {
        val vm = viewModel()
        signedIn()

        vm.onSignedIn(FakeOryClient.session(id = "session-login"))

        val state = assertIs<AppUiState.SignedIn>(vm.state.value)
        assertEquals("session-login", state.session.id)
        assertEquals(0, client.currentSessionCount)
    }

    @Test
    fun `a sign-in with a pending second factor routes to step-up`() = runTest {
        // Given a password sign-in after which the client knows a second factor is pending
        val vm = viewModel()
        signedIn(OryPendingStep.SecondFactor)

        // When the login journey reports the session
        vm.onSignedIn(FakeOryClient.session())

        // Then the app asks for the second factor instead of entering
        assertIs<AppUiState.NeedsSecondFactor>(vm.state.value)
    }

    @Test
    fun `a sign-in with a pending enrollment enters the app`() = runTest {
        val vm = viewModel()
        signedIn(OryPendingStep.SecondFactorEnrollment(OrySettingsHandle("settings-1")))

        vm.onSignedIn(FakeOryClient.session())

        assertIs<AppUiState.SignedIn>(vm.state.value)
    }

    @Test
    fun `a store that finished a journey is evaluated with the server`() = runTest {
        val vm = viewModel()
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session(id = "session-recovered"))

        vm.evaluateSession()

        val state = assertIs<AppUiState.SignedIn>(vm.state.value)
        assertEquals("session-recovered", state.session.id)
    }

    @Test
    fun `sign out only revokes the session and the state returns to sign-in`() = runTest {
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()

        vm.signOut()
        assertEquals(1, client.logoutCount)
        client.authenticationStateValue.value = OryAuthenticationState.SignedOut

        assertIs<AppUiState.SignedOut>(vm.state.value)
    }

    @Test
    fun `sign out ignores a failed revoke`() = runTest {
        client.logoutResult = Result.failure(OryClientException.Server(500, null, emptyList()))
        val vm = viewModel()

        vm.signOut()

        assertEquals(1, client.logoutCount)
    }

    @Test
    fun `sign out leaves the app when the token could not be cleared`() = runTest {
        // Given a signed-in user whose token storage fails
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        client.logoutResult = Result.failure(OryClientException.Storage(RuntimeException("keystore")))
        val vm = viewModel()

        // When the user signs out
        vm.signOut()

        // Then the app returns to sign-in although the client still reports signed in
        assertIs<AppUiState.SignedOut>(vm.state.value)
    }

    @Test
    fun `refresh re-reads the session and clears the refreshing flag`() = runTest {
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()

        vm.refresh()

        assertIs<AppUiState.SignedIn>(vm.state.value)
        assertEquals(false, vm.isRefreshing.value)
    }

    @Test
    fun `refresh keeps the user in when the server cannot be reached`() = runTest {
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()
        client.currentSessionResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        vm.refresh()

        assertIs<AppUiState.SignedIn>(vm.state.value)
        assertEquals(false, vm.isRefreshing.value)
    }

    @Test
    fun `a refresh that answers after a sign-out does not re-enter the app`() = runTest {
        // Given a signed-in app
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()

        // When the token is cleared before the refresh answer is routed
        client.authenticationStateValue.value = OryAuthenticationState.SignedOut
        vm.refresh()

        // Then the app stays at sign-in
        assertIs<AppUiState.SignedOut>(vm.state.value)
    }

    @Test
    fun `refresh of a revoked session returns to sign-in`() = runTest {
        signedIn()
        client.currentSessionResult = Result.success(FakeOryClient.session())
        val vm = viewModel()
        client.currentSessionResult = Result.failure(OryClientException.SessionExpired())

        vm.refresh()

        assertIs<AppUiState.SignedOut>(vm.state.value)
    }
}
