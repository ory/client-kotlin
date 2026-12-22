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
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.support.testActivity
import sh.ory.oryclientexample.ui.userMessage

class DeviceStepUpViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private val activity = testActivity()
    private val verified = mutableListOf<OrySession>()

    private fun viewModel() = DeviceStepUpViewModel(client) { verified += it }

    @Test
    fun `offers this device only when it holds a key`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))
        assertTrue(viewModel().isEnrolled.value)

        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled)
        assertFalse(viewModel().isEnrolled.value)
    }

    @Test
    fun `verifying with this device hands over the AAL2 session`() = runTest {
        val aal2 = FakeOryClient.session(aal = OryAuthenticatorAssuranceLevel.AAL2)
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None))
        client.authenticateWithDeviceResult = Result.success(OryAuthenticatedSession(aal2))
        val vm = viewModel()

        vm.verify(activity)

        assertEquals(listOf<FragmentActivity?>(activity), client.deviceActivities)
        assertEquals(listOf(aal2), verified)
        assertFalse(vm.isBusy.value)
    }

    @Test
    fun `a PIN key asks for its PIN and passes it`() = runTest {
        // Given a device with a PIN key
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin))
        val vm = viewModel()
        assertTrue(vm.usesPin.value)

        // When the user verifies with the PIN
        vm.verify(activity, pin = "2580")

        // Then the client got the PIN and the app the session
        assertEquals(listOf<String?>("2580"), client.devicePins)
        assertEquals(1, verified.size)
    }

    @Test
    fun `a biometric key does not ask for a PIN`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))

        assertFalse(viewModel().usesPin.value)
    }

    @Test
    fun `a dismissed prompt shows no error`() = runTest {
        client.authenticateWithDeviceResult = Result.failure(OryClientException.DeviceAuthentication.Cancelled())
        val vm = viewModel()

        vm.verify(activity)

        assertNull(vm.errorMessage.value)
        assertTrue(verified.isEmpty())
    }

    @Test
    fun `a failure shows its user message`() = runTest {
        val failure = OryClientException.DeviceAuthentication.BiometricsChanged()
        client.authenticateWithDeviceResult = Result.failure(failure)
        val vm = viewModel()

        vm.verify(activity)

        assertEquals(failure.userMessage(), vm.errorMessage.value)
    }
}
