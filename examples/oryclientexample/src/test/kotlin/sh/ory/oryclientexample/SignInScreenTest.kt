package sh.ory.oryclientexample

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclientexample.support.FakeOryClient

class SignInScreenTest {

    private val client = FakeOryClient()

    @Test
    fun `a device with a biometric key signs in with it`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Platform))

        assertEquals(Screen.DeviceLogin(withPin = false), signInScreen(client))
    }

    @Test
    fun `a device with a PIN key signs in with its PIN`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin))

        assertEquals(Screen.DeviceLogin(withPin = true), signInScreen(client))
    }

    @Test
    fun `every other device signs in with a login flow`() = runTest {
        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.None))
        assertEquals(Screen.Login, signInScreen(client))

        client.deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled)
        assertEquals(Screen.Login, signInScreen(client))

        client.deviceEnrollmentResult = Result.failure(OryClientException.Storage(IOException("Disk full.")))
        assertEquals(Screen.Login, signInScreen(client))
    }
}
