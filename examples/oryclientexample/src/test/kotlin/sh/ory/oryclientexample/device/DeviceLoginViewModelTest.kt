package sh.ory.oryclientexample.device

import androidx.fragment.app.FragmentActivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.support.testActivity
import sh.ory.oryclientexample.ui.userMessage

class DeviceLoginViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private val activity = testActivity()
    private val signedIn = mutableListOf<OrySession>()

    private fun viewModel() = DeviceLoginViewModel(client) { signedIn += it }

    @Test
    fun `signing in with this device hands over the new session`() = runTest {
        // Given a device key that signs in
        val session = FakeOryClient.session(aal = OryAuthenticatorAssuranceLevel.AAL2)
        client.loginWithDeviceResult = Result.success(OryAuthenticatedSession(session))
        val vm = viewModel()

        // When the user signs in on this activity
        vm.signIn(activity)

        // Then the prompt used the activity and the app gets the session
        assertEquals(listOf<FragmentActivity?>(activity), client.deviceActivities)
        assertEquals(listOf(session), signedIn)
        assertNull(vm.errorMessage.value)
        assertFalse(vm.isBusy.value)
    }

    @Test
    fun `signing in with the PIN passes it and hands over the new session`() = runTest {
        val session = FakeOryClient.session(aal = OryAuthenticatorAssuranceLevel.AAL2)
        client.loginWithDeviceResult = Result.success(OryAuthenticatedSession(session))
        val vm = viewModel()

        vm.signInWithPin("2580")

        assertEquals(listOf<String?>("2580"), client.devicePins)
        assertEquals(listOf(session), signedIn)
        assertFalse(vm.isBusy.value)
    }

    @Test
    fun `a wrong PIN shows its user message`() = runTest {
        val failure = OryClientException.DeviceAuthentication.InvalidPin()
        client.loginWithDeviceResult = Result.failure(failure)
        val vm = viewModel()

        vm.signInWithPin("9753")

        assertEquals(failure.userMessage(), vm.errorMessage.value)
        assertTrue(signedIn.isEmpty())
    }

    @Test
    fun `a dismissed prompt shows no error`() = runTest {
        client.loginWithDeviceResult = Result.failure(OryClientException.DeviceAuthentication.Cancelled())
        val vm = viewModel()

        vm.signIn(activity)

        assertNull(vm.errorMessage.value)
        assertTrue(signedIn.isEmpty())
        assertFalse(vm.isBusy.value)
    }

    @Test
    fun `a device without a biometric key points to the password`() = runTest {
        client.loginWithDeviceResult = Result.failure(OryClientException.DeviceAuthentication.NotEnrolled())
        val vm = viewModel()

        vm.signIn(activity)

        assertTrue(vm.errorMessage.value.orEmpty().contains("password"))
    }

    @Test
    fun `other failures show their user message`() = runTest {
        val failure = OryClientException.DeviceAuthentication.BiometricsChanged()
        client.loginWithDeviceResult = Result.failure(failure)
        val vm = viewModel()

        vm.signIn(activity)

        assertEquals(failure.userMessage(), vm.errorMessage.value)
    }
}
