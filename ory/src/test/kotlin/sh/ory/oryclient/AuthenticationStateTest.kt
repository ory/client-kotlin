package sh.ory.oryclient

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import sh.ory.oryclient.OryAuthenticationState.SignedIn
import sh.ory.oryclient.OryAuthenticationState.SignedOut
import sh.ory.oryclient.internal.DeviceAuthnComponents
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecord
import sh.ory.oryclient.internal.deviceauthn.DevicePinVault
import sh.ory.oryclient.internal.mappers.FlowContinuation
import sh.ory.oryclient.internal.repositories.DeviceLogin
import sh.ory.oryclient.internal.repositories.ListedDeviceKey
import sh.ory.oryclient.internal.repositories.LoginSubmissionOutcome
import sh.ory.oryclient.internal.repositories.RecoverySubmissionOutcome
import sh.ory.oryclient.internal.repositories.RegistrationSubmissionOutcome
import sh.ory.oryclient.support.FakeBiometricPrompter
import sh.ory.oryclient.support.FakeDeviceAuthnRepository
import sh.ory.oryclient.support.FakeDeviceKeys
import sh.ory.oryclient.support.FakeLoginRepository
import sh.ory.oryclient.support.FakePinSealingKeys
import sh.ory.oryclient.support.FakeRecoveryRepository
import sh.ory.oryclient.support.FakeRegistrationRepository
import sh.ory.oryclient.support.FakeSessionRepository
import sh.ory.oryclient.support.FakeSettingsRepository
import sh.ory.oryclient.support.FakeVerificationRepository
import sh.ory.oryclient.support.InMemoryDeviceKeyRecords
import sh.ory.oryclient.support.Sample
import sh.ory.oryclient.support.sessionOf
import sh.ory.oryclient.support.testActivity

@OptIn(ExperimentalCoroutinesApi::class)
class AuthenticationStateTest {

    private val storage = InMemorySessionStorage()
    private val loginRepository = FakeLoginRepository()
    private val registrationRepository = FakeRegistrationRepository()
    private val recoveryRepository = FakeRecoveryRepository()
    private val settingsRepository = FakeSettingsRepository()
    private val sessionRepository = FakeSessionRepository()
    private val deviceRepository = FakeDeviceAuthnRepository()
    private val keys = FakeDeviceKeys()
    private val records = InMemoryDeviceKeyRecords()
    private val sealingKeys = FakePinSealingKeys()

    private val client = OryClient(
        configuration = OryClientConfiguration("https://example.projects.oryapis.com", storage),
        components = OryClientComponents(
            loginRepository = loginRepository,
            registrationRepository = registrationRepository,
            verificationRepository = FakeVerificationRepository(),
            recoveryRepository = recoveryRepository,
            settingsRepository = settingsRepository,
            sessionRepository = sessionRepository,
            storage = storage,
            deviceAuthnRepository = deviceRepository,
            deviceAuthn = DeviceAuthnComponents(keys, records, FakeBiometricPrompter(), sealingKeys),
        ),
    )

    private val completeSession = sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1)
    private val sessionWithoutIdentity = Sample.session(aal = OryAuthenticatorAssuranceLevel.AAL1)
    private val enrollmentFlow = OrySettingsHandle("settings-enroll")

    // The first state

    @Test
    fun `the first state follows the stored token`() = runTest {
        assertEquals(SignedOut, client.currentAuthenticationState())

        storage.store("ory_st_1")

        assertEquals(SignedIn(), newClient().currentAuthenticationState())
    }

    @Test
    fun `a collector gets the current state first, then every change`() = runTest {
        storage.store("ory_st_1")
        val first = collecting()
        val second = collecting()

        client.logout()

        assertEquals(listOf(SignedIn(), SignedOut), first)
        assertEquals(listOf(SignedIn(), SignedOut), second)
    }

    // Storing the token

    @Test
    fun `a login that returns a complete session signs in and asks the server nothing more`() = runTest {
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(completeSession, "ory_st_1"))

        submitLogin()

        assertEquals(SignedIn(), client.currentAuthenticationState())
        assertEquals(0, sessionRepository.whoamiCalls)
    }

    @Test
    fun `a registration that returns a token signs in`() = runTest {
        registrationRepository.submitResult = Result.success(
            RegistrationSubmissionOutcome.Success(completeSession.identity!!, completeSession, "ory_st_1", verification = null),
        )

        client.submitRegistrationFlow(Sample.flow(), Sample.flow().makeValues(), Sample.submitAction())

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `a recovery that returns a token signs in before the new password is set`() = runTest {
        recoveryRepository.submitResult = Result.success(RecoverySubmissionOutcome.Completed("ory_st_1", "settings-1"))

        client.submitRecoveryFlow(Sample.flow(), Sample.flow().makeValues(), Sample.submitAction("code"))

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `a PIN sign-in signs in and clears a known PIN lock`() = runTest {
        // Given a locked PIN key the client saw in the device list
        val record = pinKeyOnThisDevice()
        storage.store("ory_st_password")
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))
        client.enrolledDevices()
        client.logout()
        deviceRepository.submitLoginResult = Result.success(DeviceLogin(completeSession, "ory_st_pin"))

        // When the user signs in with the PIN after a reset elsewhere
        client.loginWithDevice(pin = PIN)

        // Then the client is signed in and the lock is gone
        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `a biometric sign-in signs in`() = runTest {
        thisDevice(OryDeviceUserVerification.Platform)
        deviceRepository.submitLoginResult = Result.success(DeviceLogin(completeSession, "ory_st_1"))

        client.loginWithDevice(testActivity())

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `a device step-up that replaces the token stays signed in without a new value`() = runTest {
        // Given an AAL1 session with a pending second factor and a key on this device
        storage.store("aal1-token")
        thisDevice()
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        assertFailsWith<OryClientException.SecondFactorRequired> { client.currentSession() }
        val sent = collecting()

        // When the device steps up
        client.authenticateWithDevice()

        // Then the token is replaced and the step is no longer pending
        assertEquals("aal2-token", storage.sessionToken())
        assertEquals(listOf(SignedIn(OryPendingStep.SecondFactor), SignedIn()), sent)
    }

    @Test
    fun `a device step-up that finds the session at AAL2 clears the pending step`() = runTest {
        storage.store("ory_st_1")
        thisDevice()
        settingsRepository.flowResult = Result.failure(OryClientException.SecondFactorRequired())
        assertFailsWith<OryClientException.SecondFactorRequired> { client.createSettingsFlow() }
        sessionRepository.sessionResult = Result.success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL2))

        client.authenticateWithDevice()

        assertEquals(SignedIn(), client.currentAuthenticationState())
        assertEquals(0, deviceRepository.logins)
    }

    // Clearing the token

    @Test
    fun `logout signs out`() = runTest {
        storage.store("ory_st_1")

        client.logout()

        assertEquals(SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `logout signs out even when the server revoke fails`() = runTest {
        storage.store("ory_st_1")
        sessionRepository.revokeResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        assertFailsWith<OryClientException.Network> { client.logout() }

        assertEquals(SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `a session the server rejects signs out`() = runTest {
        storage.store("ory_st_1")
        sessionRepository.sessionResult = Result.failure(OryClientException.SessionExpired())

        assertFailsWith<OryClientException.SessionExpired> { client.currentSession() }

        assertEquals(SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `removing this device keeps the session`() = runTest {
        storage.store("ory_st_1")
        thisDevice()

        client.removeDevice()

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    // The pending step after a sign-in

    @Test
    fun `a login with an enrollment hint has the enrollment pending without asking the server`() = runTest {
        loginRepository.submitResult = Result.success(
            LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1", FlowContinuation(settings = enrollmentFlow)),
        )

        submitLogin()

        assertEquals(SignedIn(OryPendingStep.SecondFactorEnrollment(enrollmentFlow)), client.currentAuthenticationState())
        assertEquals(0, sessionRepository.whoamiCalls)
    }

    @Test
    fun `a login without identity and without a hint asks the server which step is pending`() = runTest {
        val answers = listOf(
            Result.failure<OrySession>(OryClientException.SecondFactorRequired()) to OryPendingStep.SecondFactor,
            Result.failure<OrySession>(OryClientException.SecondFactorEnrollmentRequired()) to
                OryPendingStep.SecondFactorEnrollment(settings = null),
            Result.success(completeSession) to null,
        )
        for ((whoami, expected) in answers) {
            // Given a login whose session falls short of the project's assurance level
            loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1"))
            sessionRepository.sessionResult = whoami
            sessionRepository.whoamiCalls = 0

            // When the user signs in
            submitLogin()

            // Then one session check tells which step is pending
            assertEquals(SignedIn(expected), client.currentAuthenticationState())
            assertEquals(1, sessionRepository.whoamiCalls)
            assertEquals("ory_st_1", sessionRepository.lastToken)
        }
    }

    @Test
    fun `a login without identity keeps a second factor pending when the session check fails`() = runTest {
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1"))
        sessionRepository.sessionResult = Result.failure(OryClientException.Network(RuntimeException("offline")))

        submitLogin()

        assertEquals(SignedIn(OryPendingStep.SecondFactor), client.currentAuthenticationState())
    }

    @Test
    fun `a sign-out during the session check of a sign-in stays signed out`() = runTest {
        // Given a login whose session falls short of the assurance level
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1"))
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())

        // When the user signs out while the client checks the session
        sessionRepository.duringCurrentSession = { client.logout() }
        submitLogin()

        // Then the check's answer does not bring the session back
        assertEquals(null, storage.sessionToken())
        assertEquals(OryAuthenticationState.SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `a session check that rejects the new session signs out`() = runTest {
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1"))
        sessionRepository.sessionResult = Result.failure(OryClientException.SessionExpired())

        submitLogin()

        assertEquals(null, storage.sessionToken())
        assertEquals(OryAuthenticationState.SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `a device sign-in without identity asks the server which step is pending`() = runTest {
        thisDevice(OryDeviceUserVerification.Platform)
        deviceRepository.submitLoginResult = Result.success(DeviceLogin(sessionWithoutIdentity, "ory_st_1"))
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorEnrollmentRequired())

        client.loginWithDevice(testActivity())

        assertEquals(SignedIn(OryPendingStep.SecondFactorEnrollment(settings = null)), client.currentAuthenticationState())
    }

    @Test
    fun `a sign-in cancelled during the session check still stores the token`() = runTest {
        // Given a login whose session falls short of the assurance level
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1"))
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        lateinit var signIn: Job
        sessionRepository.duringCurrentSession = {
            signIn.cancel()
            yield()
        }

        // When the caller is cancelled while the client checks the session
        signIn = launch { submitLogin() }
        signIn.join()

        // Then the session Ory already created is kept
        assertEquals("ory_st_1", storage.sessionToken())
        assertEquals(SignedIn(OryPendingStep.SecondFactor), client.currentAuthenticationState())
    }

    // The pending step from later calls

    @Test
    fun `a session that needs a second factor stays signed in with the step pending`() = runTest {
        storage.store("ory_st_1")
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())

        assertFailsWith<OryClientException.SecondFactorRequired> { client.currentSession() }

        assertEquals(SignedIn(OryPendingStep.SecondFactor), client.currentAuthenticationState())
        assertEquals("ory_st_1", storage.sessionToken())
    }

    @Test
    fun `a session check that reports an enrollment keeps the settings flow the login named`() = runTest {
        loginRepository.submitResult = Result.success(
            LoginSubmissionOutcome.Success(sessionWithoutIdentity, "ory_st_1", FlowContinuation(settings = enrollmentFlow)),
        )
        submitLogin()
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorEnrollmentRequired())

        assertFailsWith<OryClientException.SecondFactorEnrollmentRequired> { client.currentSession() }

        assertEquals(SignedIn(OryPendingStep.SecondFactorEnrollment(enrollmentFlow)), client.currentAuthenticationState())
    }

    @Test
    fun `a successful session check clears the pending step`() = runTest {
        storage.store("ory_st_1")
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        assertFailsWith<OryClientException.SecondFactorRequired> { client.currentSession() }
        sessionRepository.sessionResult = Result.success(completeSession)

        client.currentSession()

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `a settings flow call that needs a second factor records the pending step`() = runTest {
        storage.store("ory_st_1")
        settingsRepository.getFlowResult = Result.failure(OryClientException.SecondFactorEnrollmentRequired())

        assertFailsWith<OryClientException.SecondFactorEnrollmentRequired> { client.getSettingsFlow("settings-1") }

        assertEquals(SignedIn(OryPendingStep.SecondFactorEnrollment(settings = null)), client.currentAuthenticationState())
    }

    @Test
    fun `a settings submit that needs a second factor records the pending step`() = runTest {
        storage.store("ory_st_1")
        settingsRepository.submitResult = Result.failure(OryClientException.SecondFactorRequired())

        assertFailsWith<OryClientException.SecondFactorRequired> {
            client.submitSettingsFlow(Sample.flow(), Sample.flow().makeValues(), Sample.submitAction())
        }

        assertEquals(SignedIn(OryPendingStep.SecondFactor), client.currentAuthenticationState())
    }

    @Test
    fun `a device list that needs a second factor records the pending step`() = runTest {
        storage.store("ory_st_1")
        deviceRepository.listedKeys = Result.failure(OryClientException.SecondFactorRequired())

        assertFailsWith<OryClientException.SecondFactorRequired> { client.enrolledDevices() }

        assertEquals(SignedIn(OryPendingStep.SecondFactor), client.currentAuthenticationState())
    }

    @Test
    fun `a requirement learned for a session that was signed out meanwhile is dropped`() = runTest {
        // Given a session check in flight
        storage.store("ory_st_1")
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())
        sessionRepository.duringCurrentSession = { client.logout() }

        // When the user signs out before the server answers
        assertFailsWith<OryClientException.SecondFactorRequired> { client.currentSession() }

        // Then the answer does not sign the client back in
        assertEquals(SignedOut, client.currentAuthenticationState())
    }

    // The PIN lock

    @Test
    fun `the device list reports this device's PIN lock`() = runTest {
        storage.store("ory_st_1")
        val record = pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))

        client.enrolledDevices()

        assertEquals(SignedIn(isDevicePinLocked = true), client.currentAuthenticationState())
    }

    @Test
    fun `another device's lock is not this device's lock`() = runTest {
        storage.store("ory_st_1")
        pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed("other-key", state = "locked")))

        client.enrolledDevices()

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `an unreadable device list leaves a known lock as it is`() = runTest {
        storage.store("ory_st_1")
        val record = pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))
        client.enrolledDevices()
        deviceRepository.listedKeys = Result.failure(OryClientException.Network(RuntimeException("offline")))

        assertFailsWith<OryClientException.Network> { client.enrolledDevices() }

        assertEquals(SignedIn(isDevicePinLocked = true), client.currentAuthenticationState())
    }

    @Test
    fun `an unreadable device key record leaves a known lock as it is`() = runTest {
        // Given a lock the client already knows of
        storage.store("ory_st_1")
        val record = pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))
        client.enrolledDevices()

        // When the list reads but this device's key record does not
        records.failRead = RuntimeException("preferences unavailable")
        client.enrolledDevices()

        // Then the lock is kept
        assertEquals(SignedIn(isDevicePinLocked = true), client.currentAuthenticationState())
    }

    @Test
    fun `an unreadable device list reports no lock`() = runTest {
        storage.store("ory_st_1")
        pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.failure(OryClientException.Network(RuntimeException("offline")))

        assertFailsWith<OryClientException.Network> { client.enrolledDevices() }

        assertEquals(SignedIn(), client.currentAuthenticationState())
    }

    @Test
    fun `forgetting the device clears a known lock`() = runTest {
        storage.store("ory_st_1")
        val record = pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))
        client.enrolledDevices()

        client.forgetDevice()

        assertEquals(SignedIn(), client.currentAuthenticationState())
        assertNull(records.record)
    }

    @Test
    fun `a known lock survives a sign-out and shows again after a password sign-in`() = runTest {
        storage.store("ory_st_1")
        val record = pinKeyOnThisDevice()
        deviceRepository.listedKeys = Result.success(listOf(listed(record.clientKeyId, state = "locked")))
        client.enrolledDevices()

        client.logout()
        assertEquals(SignedOut, client.currentAuthenticationState())
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Success(completeSession, "ory_st_2"))
        submitLogin()

        assertEquals(SignedIn(isDevicePinLocked = true), client.currentAuthenticationState())
    }

    private fun newClient(): OryClient = OryClient(
        configuration = OryClientConfiguration("https://example.projects.oryapis.com", storage),
        components = OryClientComponents(
            loginRepository = loginRepository,
            registrationRepository = registrationRepository,
            verificationRepository = FakeVerificationRepository(),
            recoveryRepository = recoveryRepository,
            settingsRepository = settingsRepository,
            sessionRepository = sessionRepository,
            storage = storage,
            deviceAuthnRepository = deviceRepository,
        ),
    )

    private suspend fun submitLogin() {
        client.submitLoginFlow(Sample.flow(), Sample.flow().makeValues(), Sample.submitAction())
    }

    /** Collects every state the client sends from now on, starting with the current one. */
    private fun TestScope.collecting(): List<OryAuthenticationState> {
        val sent = mutableListOf<OryAuthenticationState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { client.authenticationState.toList(sent) }
        return sent
    }

    private suspend fun thisDevice(
        userVerification: OryDeviceUserVerification = OryDeviceUserVerification.None,
    ): DeviceKeyRecord {
        val record = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload("this-device"),
            keyAlias = "this-device",
            userVerification = userVerification.value,
            identityId = "identity-1",
        )
        records.write(record)
        return record
    }

    private suspend fun pinKeyOnThisDevice(): DeviceKeyRecord {
        val record = DeviceKeyRecord(
            schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
            clientKeyId = keys.preload("pin-key"),
            keyAlias = "pin-key",
            userVerification = OryDeviceUserVerification.Pin.value,
            identityId = "identity-1",
            pinSecret = DevicePinVault(sealingKeys, "test.pin.").seal(deviceRepository.pinSecret.copyOf(), PIN.toByteArray()),
        )
        records.write(record)
        return record
    }

    private fun listed(clientKeyId: String, state: String = "confirmed") = ListedDeviceKey(
        clientKeyId = clientKeyId,
        name = "Pixel 10",
        createdAt = Instant.parse("2026-11-01T10:00:00Z"),
        platform = "Android",
        state = state,
        userVerification = "pin",
    )

    private companion object {
        const val PIN = "2580"
    }
}
