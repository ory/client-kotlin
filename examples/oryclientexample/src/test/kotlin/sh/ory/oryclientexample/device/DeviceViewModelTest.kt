package sh.ory.oryclientexample.device

import androidx.fragment.app.FragmentActivity
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceProtection
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OryEnrolledDevice
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.support.FakeOryClient
import sh.ory.oryclientexample.support.MainDispatcherRule
import sh.ory.oryclientexample.support.testActivity
import sh.ory.oryclientexample.ui.userMessage

class DeviceViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val client = FakeOryClient()
    private val activity = testActivity()
    private val session = FakeOryClient.session()
    private val aal2 = FakeOryClient.session(id = "session-aal2", aal = OryAuthenticatorAssuranceLevel.AAL2)
    private val changedSessions = mutableListOf<OrySession>()

    private fun viewModel() = DeviceViewModel(client, session, deviceName = "Pixel 10") { changedSessions += it }

    @Test
    fun `shows how this device is set up for the signed-in account`() = runTest {
        val enrolled = OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform)
        client.deviceEnrollmentResult = Result.success(enrolled)

        val vm = viewModel()

        assertEquals(enrolled, vm.state.value.enrollment)
        assertEquals(session, client.deviceEnrollmentSession)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL1, vm.state.value.assuranceLevel)
    }

    @Test
    fun `a failed enrollment read keeps the state unknown until it is read again`() = runTest {
        // Given a device whose key record cannot be read
        val failure = OryClientException.Storage(IOException("Disk full."))
        client.deviceEnrollmentResult = Result.failure(failure)
        val vm = viewModel()

        // Then the screen does not claim the device is not set up
        assertNull(vm.state.value.enrollment)
        assertEquals(failure.userMessage(), vm.state.value.loadError)

        // When the read works again
        val enrolled = OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform)
        client.deviceEnrollmentResult = Result.success(enrolled)
        vm.reload()

        // Then the state shows up
        assertEquals(enrolled, vm.state.value.enrollment)
        assertNull(vm.state.value.loadError)
    }

    private fun device(clientKeyId: String, name: String, isCurrentDevice: Boolean) = OryEnrolledDevice(
        clientKeyId = clientKeyId,
        name = name,
        enrolledAt = null,
        platform = OryEnrolledDevice.Platform.Android,
        userVerification = OryDeviceUserVerification.Platform,
        isLocked = false,
        isCurrentDevice = isCurrentDevice,
    )

    @Test
    fun `lists the account's devices`() = runTest {
        val devices = listOf(device("key-1", "Pixel 10", isCurrentDevice = true), device("key-2", "Pixel 8", isCurrentDevice = false))
        client.enrolledDevicesResult = Result.success(devices)

        assertEquals(devices, viewModel().state.value.devices)
    }

    @Test
    fun `a device list that cannot load says why and keeps the screen working`() = runTest {
        val failure = OryClientException.SecondFactorRequired()
        client.enrolledDevicesResult = Result.failure(failure)
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))

        val state = viewModel().state.value

        assertEquals(failure.userMessage(), state.devicesError)
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), state.enrollment)
    }

    @Test
    fun `the device list loads again once setting up stepped the session up`() = runTest {
        // Given a list Ory refuses until the new key steps the session up
        client.enrolledDevicesResult = Result.failure(OryClientException.SecondFactorRequired())
        val listed = listOf(device("key-1", "Pixel 10", isCurrentDevice = true))
        client.afterStepUp = { client.enrolledDevicesResult = Result.success(listed) }
        val vm = viewModel()

        // When the user sets this device up
        vm.enroll(activity, OryDeviceProtection.Biometrics)

        // Then the list shows without the earlier error
        assertEquals(listed, vm.state.value.devices)
        assertNull(vm.state.value.devicesError)
    }

    @Test
    fun `removing another device removes it from the list`() = runTest {
        val other = device("key-2", "Pixel 8", isCurrentDevice = false)
        client.enrolledDevicesResult = Result.success(listOf(device("key-1", "Pixel 10", isCurrentDevice = true), other))
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))
        val vm = viewModel()

        vm.remove(activity, other)

        assertEquals(listOf(other), client.removedDevices)
        assertEquals(listOf("key-1"), vm.state.value.devices.map { it.clientKeyId })
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), vm.state.value.enrollment)
        assertIs<DeviceStatus.Done>(vm.state.value.status)
    }

    @Test
    fun `removing this device marks it as not set up`() = runTest {
        val thisDevice = device("key-1", "Pixel 10", isCurrentDevice = true)
        client.enrolledDevicesResult = Result.success(listOf(thisDevice))
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))
        val vm = viewModel()

        vm.remove(activity, thisDevice)

        assertEquals(OryDeviceEnrollmentState.NotEnrolled, vm.state.value.enrollment)
        assertTrue(vm.state.value.devices.isEmpty())
        assertEquals(listOf<FragmentActivity?>(activity), client.deviceActivities)
    }

    @Test
    fun `forgetting this device keeps the account's key listed`() = runTest {
        client.enrolledDevicesResult = Result.success(listOf(device("key-1", "Pixel 10", isCurrentDevice = true)))
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.EnrolledForAnotherAccount)
        val vm = viewModel()

        vm.forget()

        assertEquals(1, client.forgetCount)
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, vm.state.value.enrollment)
        assertEquals(listOf(false), vm.state.value.devices.map { it.isCurrentDevice })
        assertIs<DeviceStatus.Done>(vm.state.value.status)
    }

    @Test
    fun `offers biometrics only on a device that has them`() {
        client.deviceMethods = emptySet()
        assertFalse(viewModel().canUseBiometrics)

        client.deviceMethods = setOf(OryDeviceAuthenticationMethod.Biometric)
        assertTrue(viewModel().canUseBiometrics)
    }

    @Test
    fun `setting up with biometrics enrolls a biometric key and uses the session it returns`() = runTest {
        // Given an enrollment that returns an AAL2 session
        client.enrollDeviceResult = Result.success(OryAuthenticatedSession(aal2))
        val vm = viewModel()

        // When the user sets it up with biometrics
        vm.enroll(activity, OryDeviceProtection.Biometrics)

        // Then the key is enrolled under the device name with the activity for the prompt, and no
        // separate step-up runs
        assertEquals("Pixel 10" to OryDeviceProtection.Biometrics, client.enrolledDevice)
        assertEquals(listOf<FragmentActivity?>(activity), client.deviceActivities)
        assertEquals(listOf(aal2), changedSessions)
        val state = vm.state.value
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), state.enrollment)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, state.assuranceLevel)
        assertEquals(DeviceStatus.Done("This device is set up and verified."), state.status)
        assertFalse(state.isBusy)
    }

    @Test
    fun `offers a PIN on every device that holds keys`() {
        client.deviceMethods = emptySet()
        assertFalse(viewModel().canUsePin)

        client.deviceMethods = setOf(OryDeviceAuthenticationMethod.Pin)
        assertTrue(viewModel().canUsePin)
    }

    @Test
    fun `checks the PIN with the client's policy while the user types`() {
        val vm = viewModel()

        assertEquals("Use a PIN that does not repeat one character.", vm.pinProblem("1111"))
        assertNull(vm.pinProblem("2580"))
    }

    @Test
    fun `setting up with a PIN enrolls a PIN key and uses the session it returns`() = runTest {
        // Given an enrollment that returns an AAL2 session
        client.enrollDeviceResult = Result.success(OryAuthenticatedSession(aal2))
        val vm = viewModel()

        // When the user sets it up with a PIN
        vm.enroll(activity, OryDeviceProtection.Pin("2580"))

        // Then the PIN key is enrolled and the session has AAL2
        assertEquals("Pixel 10" to OryDeviceProtection.Pin("2580"), client.enrolledDevice)
        assertEquals(listOf(aal2), changedSessions)
        val state = vm.state.value
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin), state.enrollment)
        assertEquals(DeviceStatus.Done("This device is set up and verified."), state.status)
    }

    @Test
    fun `verifying with a PIN key passes the PIN`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin))
        client.authenticateWithDeviceResult = Result.success(OryAuthenticatedSession(aal2))
        val vm = viewModel()

        vm.verify(activity, pin = "2580")

        assertEquals(listOf<String?>("2580"), client.devicePins)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, vm.state.value.assuranceLevel)
    }

    private fun pinDevice(isLocked: Boolean) = OryEnrolledDevice(
        clientKeyId = "key-1",
        name = "Pixel 10",
        enrolledAt = null,
        platform = OryEnrolledDevice.Platform.Android,
        userVerification = OryDeviceUserVerification.Pin,
        isLocked = isLocked,
        isCurrentDevice = true,
    )

    @Test
    fun `resetting the PIN sets the new one and shows the key unlocked`() = runTest {
        // Given this device's PIN key, locked by too many wrong PINs
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin))
        client.enrolledDevicesResult = Result.success(listOf(pinDevice(isLocked = true)))
        val vm = viewModel()

        // When the user sets a new PIN, which unlocks the key
        client.enrolledDevicesResult = Result.success(listOf(pinDevice(isLocked = false)))
        vm.resetPin("7531")

        // Then the client got the new PIN, and the list shows the key unlocked
        assertEquals(listOf("7531"), client.resetPins)
        assertEquals(listOf(false), vm.state.value.devices.map { it.isLocked })
        assertEquals(DeviceStatus.Done("Your PIN is changed. Use the new PIN from now on."), vm.state.value.status)
    }

    @Test
    fun `a PIN reset that needs a second factor shows its user message`() = runTest {
        val failure = OryClientException.SecondFactorRequired()
        client.resetDevicePinResult = Result.failure(failure)
        val vm = viewModel()

        vm.resetPin("7531")

        assertEquals(DeviceStatus.Failed(failure.userMessage()), vm.state.value.status)
        assertFalse(vm.state.value.isBusy)
    }

    @Test
    fun `a wrong PIN shows its user message`() = runTest {
        val failure = OryClientException.DeviceAuthentication.InvalidPin()
        client.authenticateWithDeviceResult = Result.failure(failure)
        val vm = viewModel()

        vm.verify(activity, pin = "9753")

        assertEquals(DeviceStatus.Failed(failure.userMessage()), vm.state.value.status)
        assertTrue(changedSessions.isEmpty())
    }

    @Test
    fun `a dismissed prompt after setting up keeps the device set up`() = runTest {
        client.enrollDeviceResult = Result.failure(
            OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(
                OryClientException.DeviceAuthentication.Cancelled(),
            ),
        )
        val vm = viewModel()

        vm.enroll(activity, OryDeviceProtection.Biometrics)

        val state = vm.state.value
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform), state.enrollment)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL1, state.assuranceLevel)
        assertTrue(changedSessions.isEmpty())
        assertEquals(DeviceStatus.Done("This device is set up. Verify with it to finish."), state.status)
    }

    @Test
    fun `a failed step-up after setting up keeps the device set up and asks to verify`() = runTest {
        client.enrollDeviceResult = Result.failure(
            OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(
                OryClientException.Network(IOException("Offline.")),
            ),
        )
        val vm = viewModel()

        vm.enroll(activity, OryDeviceProtection.None)

        val state = vm.state.value
        assertEquals(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None), state.enrollment)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL1, state.assuranceLevel)
        assertTrue(changedSessions.isEmpty())
        assertEquals(DeviceStatus.Failed("This device is set up. Verify with it to finish."), state.status)
        assertFalse(state.isBusy)
    }

    @Test
    fun `a step-up after setting up that removed the key does not claim that the device is set up`() = runTest {
        val cause = OryClientException.DeviceAuthentication.ReenrollmentRequired()
        client.enrollDeviceResult = Result.failure(OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(cause))
        client.enrollStepUpRemovesKey = true
        val vm = viewModel()

        vm.enroll(activity, OryDeviceProtection.None)

        assertEquals(OryDeviceEnrollmentState.NotEnrolled, vm.state.value.enrollment)
        assertEquals(DeviceStatus.Failed(cause.userMessage()), vm.state.value.status)
    }

    @Test
    fun `verifying with this device steps the session up`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None))
        client.authenticateWithDeviceResult = Result.success(OryAuthenticatedSession(aal2))
        val vm = viewModel()

        vm.verify(activity)

        assertEquals(listOf(aal2), changedSessions)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, vm.state.value.assuranceLevel)
        assertIs<DeviceStatus.Done>(vm.state.value.status)
    }

    @Test
    fun `a verification that removed the key shows this device as not set up`() = runTest {
        // Given a key the account no longer has, which the client removes when Ory rejects it
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None))
        val failure = OryClientException.DeviceAuthentication.KeyNotRegistered()
        client.authenticateWithDeviceResult = Result.failure(failure)
        val vm = viewModel()
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled)

        // When
        vm.verify(activity)

        // Then
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, vm.state.value.enrollment)
        assertEquals(DeviceStatus.Failed(failure.userMessage()), vm.state.value.status)
    }

    @Test
    fun `a device list that removed the key shows this device as not set up`() = runTest {
        // Given this device was removed elsewhere after the screen loaded
        val other = device("key-2", "Pixel 8", isCurrentDevice = false)
        client.enrolledDevicesResult = Result.success(listOf(device("key-1", "Pixel 10", isCurrentDevice = true), other))
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))
        val vm = viewModel()
        client.whenListing = { client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled) }

        // When the user removes another device, which loads the list again
        vm.remove(activity, other)

        // Then
        assertEquals(OryDeviceEnrollmentState.NotEnrolled, vm.state.value.enrollment)
    }

    @Test
    fun `a set-up that needs a recent sign-in asks the user to sign in again`() = runTest {
        client.enrollDeviceResult = Result.failure(OryClientException.ReauthenticationRequired())
        val vm = viewModel()

        vm.enroll(activity, OryDeviceProtection.Biometrics)

        val status = assertIs<DeviceStatus.Failed>(vm.state.value.status)
        assertTrue(status.message.contains("sign in again"))
    }

    @Test
    fun `a failed set-up shows its user message and does not step up`() = runTest {
        val failure = OryClientException.DeviceAuthentication.BiometricsUnavailable()
        client.enrollDeviceResult = Result.failure(failure)
        val vm = viewModel()

        vm.enroll(activity, OryDeviceProtection.Biometrics)

        assertEquals(DeviceStatus.Failed(failure.userMessage()), vm.state.value.status)
        assertTrue(client.deviceActivities.isEmpty())
        assertFalse(vm.state.value.isBusy)
    }
}
