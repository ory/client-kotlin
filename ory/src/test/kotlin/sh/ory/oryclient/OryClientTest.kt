package sh.ory.oryclient

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.mappers.FlowContinuation
import sh.ory.oryclient.internal.repositories.LoginSubmissionOutcome
import sh.ory.oryclient.internal.repositories.RecoverySubmissionOutcome
import sh.ory.oryclient.internal.repositories.RegistrationSubmissionOutcome
import sh.ory.oryclient.internal.repositories.SettingsSubmissionOutcome
import sh.ory.oryclient.internal.repositories.VerificationSubmissionOutcome
import sh.ory.oryclient.support.FakeDeviceAuthnRepository
import sh.ory.oryclient.support.FakeLoginRepository
import sh.ory.oryclient.support.FakeRecoveryRepository
import sh.ory.oryclient.support.FakeRegistrationRepository
import sh.ory.oryclient.support.FakeSessionRepository
import sh.ory.oryclient.support.FakeSettingsRepository
import sh.ory.oryclient.support.FakeVerificationRepository
import sh.ory.oryclient.support.Sample
import sh.ory.oryclient.support.ThrowingSessionStorage

class OryClientTest {

    private val loginRepository = FakeLoginRepository()
    private val registrationRepository = FakeRegistrationRepository()
    private val verificationRepository = FakeVerificationRepository()
    private val recoveryRepository = FakeRecoveryRepository()
    private val settingsRepository = FakeSettingsRepository()
    private val sessionRepository = FakeSessionRepository()
    private val storage = InMemorySessionStorage()

    private fun client(sessionStorage: OrySessionStorage = storage): OryClient = OryClient(
        configuration = OryClientConfiguration(
            projectUrl = "https://example.projects.oryapis.com",
            sessionStorage = sessionStorage,
        ),
        components = OryClientComponents(
            loginRepository = loginRepository,
            registrationRepository = registrationRepository,
            verificationRepository = verificationRepository,
            recoveryRepository = recoveryRepository,
            settingsRepository = settingsRepository,
            sessionRepository = sessionRepository,
            storage = sessionStorage,
            deviceAuthnRepository = FakeDeviceAuthnRepository(),
        ),
    )

    @Test
    fun `configuration rejects a blank biometric prompt title or cancel label`() {
        assertFailsWith<IllegalArgumentException> {
            OryClientConfiguration("https://example.projects.oryapis.com", storage) { biometricPromptTitle = " " }
        }
        assertFailsWith<IllegalArgumentException> {
            OryClientConfiguration("https://example.projects.oryapis.com", storage) { biometricPromptCancelLabel = "" }
        }
    }

    @Test
    fun `the installation ID is sent unless the app turns it off`() {
        val url = "https://example.projects.oryapis.com"

        assertTrue(OryClientConfiguration(url, storage).sendsInstallationId)
        assertFalse(OryClientConfiguration(url, storage) { sendsInstallationId = false }.sendsInstallationId)
    }

    @Test
    fun `configuration rejects an invalid project url`() {
        assertFailsWith<IllegalArgumentException> {
            OryClientConfiguration(projectUrl = "  ", sessionStorage = storage)
        }
        assertFailsWith<IllegalArgumentException> {
            OryClientConfiguration(projectUrl = "not a url", sessionStorage = storage)
        }
    }

    @Test
    fun `configuration allows http only for a server on the same machine`() {
        val allowed = listOf(
            "https://example.projects.oryapis.com",
            "http://localhost:4433",
            "http://LOCALHOST",
            "http://127.0.0.1:4433",
            "http://[::1]:4433",
            "http://10.0.2.2:4433",
        )
        val refused = listOf(
            "http://example.projects.oryapis.com",
            "http://192.168.1.10:4433",
            "http://localhost.example.com",
            "http://127.0.0.1.example.com",
            "http://10.0.2.20",
            "http://localhost@example.com",
        )

        for (url in allowed) OryClientConfiguration(url, storage)
        for (url in refused) {
            val error = assertFailsWith<IllegalArgumentException>(url) { OryClientConfiguration(url, storage) }
            assertContains(error.message.orEmpty(), "must use https")
        }
    }

    @Test
    fun `a successful login submit stores the token`() = runTest {
        loginRepository.submitResult =
            Result.success(LoginSubmissionOutcome.Success(Sample.session(), token = "ory_st_1"))
        val flow = Sample.flow()

        val result = client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Success<OryLoginResult>>(result)
        assertEquals("ory_st_1", storage.sessionToken())
        assertNull(loginRepository.lastSubmitToken, "a basic login submit is unauthenticated")
    }

    @Test
    fun `a login success hands over the next steps the server names`() = runTest {
        // Given a sign-in after which the project asks to verify the address and add a second factor
        val verification = OryVerificationHandle(flowId = "verification-1", address = "user@example.com")
        loginRepository.submitResult = Result.success(
            LoginSubmissionOutcome.Success(
                Sample.session(),
                token = "ory_st_1",
                continuation = FlowContinuation(verification = verification, settings = OrySettingsHandle("settings-1")),
            ),
        )
        val flow = Sample.flow()

        // When the login is submitted
        val result = client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        // Then the result carries the session and both next steps
        assertEquals(
            OryFlowResult.Success(
                OryLoginResult(Sample.session(), verification = verification, secondFactorEnrollment = OrySettingsHandle("settings-1")),
            ),
            result,
        )
    }

    @Test
    fun `a regular login flow is created without the session token`() = runTest {
        storage.store("ory_st_1")
        loginRepository.flowResult = Result.success(Sample.flow())

        client().createLoginFlow()

        assertEquals(Triple(false, null, null), loginRepository.lastCreate)
    }

    @Test
    fun `a refresh or second-factor login flow is created with the stored token`() = runTest {
        // Given a stored session
        storage.store("ory_st_1")
        loginRepository.flowResult = Result.success(Sample.flow())

        // When the app asks for re-authentication, then for a second factor
        client().createLoginFlow(OryLoginFlowOptions { refresh = true })
        val refresh = loginRepository.lastCreate
        client().createLoginFlow(OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL2 })
        val secondFactor = loginRepository.lastCreate

        // Then both requests carry the options and the token
        assertEquals(Triple(true, null, "ory_st_1"), refresh)
        assertEquals(Triple(false, OryAuthenticatorAssuranceLevel.AAL2, "ory_st_1"), secondFactor)
    }

    @Test
    fun `a refresh login flow without a stored session throws NotAuthenticated before any network call`() =
        runTest {
            assertFailsWith<OryClientException.NotAuthenticated> {
                client().createLoginFlow(OryLoginFlowOptions { refresh = true })
            }
            assertNull(loginRepository.lastCreate)
        }

    @Test
    fun `a first-factor aal option does not need a session`() = runTest {
        loginRepository.flowResult = Result.success(Sample.flow())

        client().createLoginFlow(OryLoginFlowOptions { aal = OryAuthenticatorAssuranceLevel.AAL1 })

        assertEquals(Triple(false, OryAuthenticatorAssuranceLevel.AAL1, null), loginRepository.lastCreate)
    }

    @Test
    fun `a second-factor login submit sends the stored token and stores the upgraded one`() = runTest {
        // Given a stored session and an aal2 flow
        storage.store("ory_st_1")
        loginRepository.submitResult =
            Result.success(LoginSubmissionOutcome.Success(Sample.session(), token = "ory_st_upgraded"))
        val flow = Sample.flow(requestedAal = OryAuthenticatorAssuranceLevel.AAL2)

        // When the user submits the second factor
        val result = client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        // Then the request carried the stored token and the returned one is stored
        assertIs<OryFlowResult.Success<OryLoginResult>>(result)
        assertEquals("ory_st_1", loginRepository.lastSubmitToken)
        assertEquals("ory_st_upgraded", storage.sessionToken())
    }

    @Test
    fun `a login flow uses the options as they were when the call started`() = runTest {
        // Given refresh options that the app changes while the stored token is read
        val options = OryLoginFlowOptions { refresh = true }
        val sessionStorage = object : OrySessionStorage by storage {
            override suspend fun sessionToken(): String? {
                options.refresh = false
                return "ory_st_1"
            }
        }
        loginRepository.flowResult = Result.success(Sample.flow())

        // When the flow is created
        client(sessionStorage).createLoginFlow(options)

        // Then the request is still a refresh
        assertEquals(Triple(true, null, "ory_st_1"), loginRepository.lastCreate)
    }

    @Test
    fun `a refresh login submit sends the stored token`() = runTest {
        storage.store("ory_st_1")
        loginRepository.submitResult =
            Result.success(LoginSubmissionOutcome.Success(Sample.session(), token = "ory_st_1"))
        val flow = Sample.flow(isRefresh = true)

        client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        assertEquals("ory_st_1", loginRepository.lastSubmitToken)
    }

    @Test
    fun `a first-factor login submit ignores a stored token`() = runTest {
        storage.store("ory_st_old")
        loginRepository.submitResult =
            Result.success(LoginSubmissionOutcome.Success(Sample.session(), token = "ory_st_new"))
        val flow = Sample.flow(requestedAal = OryAuthenticatorAssuranceLevel.AAL1)

        client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        assertNull(loginRepository.lastSubmitToken)
        assertEquals("ory_st_new", storage.sessionToken())
    }

    @Test
    fun `a successful submit without a token stores nothing`() = runTest {
        loginRepository.submitResult =
            Result.success(LoginSubmissionOutcome.Success(Sample.session(), token = null))
        val flow = Sample.flow()

        client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        assertNull(storage.sessionToken())
    }

    @Test
    fun `a pending submit passes the re-rendered flow through`() = runTest {
        val rerendered = Sample.flow(action = "https://example.com/again")
        loginRepository.submitResult = Result.success(LoginSubmissionOutcome.Pending(rerendered))
        val flow = Sample.flow()

        val result = client().submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Pending>(result)
        assertEquals(rerendered, result.flow)
        assertNull(storage.sessionToken())
    }

    @Test
    fun `registration that signs in stores the token and returns the session`() = runTest {
        registrationRepository.submitResult = Result.success(
            RegistrationSubmissionOutcome.Success(
                identity = identity(),
                session = Sample.session(),
                token = "ory_st_reg",
                verification = null,
            ),
        )
        val flow = Sample.flow()

        val result = client().submitRegistrationFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Success<OryRegistrationResult>>(result)
        assertNotNull(result.value.session)
        assertNull(result.value.verification)
        assertEquals("ory_st_reg", storage.sessionToken())
    }

    @Test
    fun `registration requiring verification returns the handle and stores no token`() = runTest {
        registrationRepository.submitResult = Result.success(
            RegistrationSubmissionOutcome.Success(
                identity = identity(),
                session = null,
                token = null,
                verification = OryVerificationHandle(flowId = "verify-1", address = "user@example.com"),
            ),
        )
        val flow = Sample.flow()

        val result = client().submitRegistrationFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Success<OryRegistrationResult>>(result)
        assertNull(result.value.session)
        assertEquals("verify-1", result.value.verification?.flowId)
        assertEquals("user@example.com", result.value.verification?.address)
        assertNull(storage.sessionToken())
    }

    @Test
    fun `a pending registration submit passes the re-rendered flow through`() = runTest {
        val rerendered = Sample.flow(action = "https://example.com/again")
        registrationRepository.submitResult = Result.success(RegistrationSubmissionOutcome.Pending(rerendered))
        val flow = Sample.flow()

        val result = client().submitRegistrationFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Pending>(result)
        assertEquals(rerendered, result.flow)
        assertNull(storage.sessionToken())
    }

    @Test
    fun `a completed verification submit is a success`() = runTest {
        verificationRepository.submitResult = Result.success(VerificationSubmissionOutcome.Completed)
        val flow = Sample.flow()

        val result = client().submitVerificationFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Success<OryVerificationResult>>(result)
    }

    @Test
    fun `a pending verification submit passes the next-step flow through`() = runTest {
        val nextStep = Sample.flow(action = "https://example.com/verify/next")
        verificationRepository.submitResult = Result.success(VerificationSubmissionOutcome.Pending(nextStep))
        val flow = Sample.flow()

        val result = client().submitVerificationFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Pending>(result)
        assertEquals(nextStep, result.flow)
    }

    @Test
    fun `getVerificationFlow forwards the id`() = runTest {
        verificationRepository.getFlowResult = Result.success(Sample.flow())

        client().getVerificationFlow("verify-42")

        assertEquals("verify-42", verificationRepository.lastRequestedId)
    }

    @Test
    fun `a completed recovery stores the privileged token and returns the settings handle`() = runTest {
        recoveryRepository.submitResult = Result.success(
            RecoverySubmissionOutcome.Completed(token = "ory_st_recovered", settingsFlowId = "settings-1"),
        )
        val flow = Sample.flow(action = "https://example.com/self-service/recovery?flow=recovery-1")

        val result = client().submitRecoveryFlow(flow, flow.makeValues(), Sample.submitAction("code"))

        assertIs<OryFlowResult.Success<OryRecoveryResult>>(result)
        assertEquals(OrySettingsHandle(flowId = "settings-1"), result.value.settings)
        assertEquals("ory_st_recovered", storage.sessionToken())
        assertEquals(
            "https://example.com/self-service/recovery?flow=recovery-1",
            recoveryRepository.lastSubmitUrl.toString(),
        )
        assertEquals("code", recoveryRepository.lastSubmitFields?.get("method"))
    }

    @Test
    fun `a completed recovery without a settings step returns no handle`() = runTest {
        recoveryRepository.submitResult = Result.success(
            RecoverySubmissionOutcome.Completed(token = "ory_st_recovered", settingsFlowId = null),
        )
        val flow = Sample.flow()

        val result = client().submitRecoveryFlow(flow, flow.makeValues(), Sample.submitAction("code"))

        assertIs<OryFlowResult.Success<OryRecoveryResult>>(result)
        assertNull(result.value.settings)
        assertEquals("ory_st_recovered", storage.sessionToken())
    }

    @Test
    fun `a pending recovery submit passes the next-step flow through and stores nothing`() = runTest {
        val nextStep = Sample.flow(action = "https://example.com/recovery/next")
        recoveryRepository.submitResult = Result.success(RecoverySubmissionOutcome.Pending(nextStep))
        val flow = Sample.flow()

        val result = client().submitRecoveryFlow(flow, flow.makeValues(), Sample.submitAction("code"))

        assertIs<OryFlowResult.Pending>(result)
        assertEquals(nextStep, result.flow)
        assertNull(storage.sessionToken())
    }

    @Test
    fun `a recovery token that cannot be stored surfaces as a Storage error`() = runTest {
        recoveryRepository.submitResult = Result.success(
            RecoverySubmissionOutcome.Completed(token = "ory_st_recovered", settingsFlowId = "settings-1"),
        )
        val flow = Sample.flow()

        assertFailsWith<OryClientException.Storage> {
            client(ThrowingSessionStorage()).submitRecoveryFlow(flow, flow.makeValues(), Sample.submitAction("code"))
        }
    }

    @Test
    fun `settings calls without a stored token throw NotAuthenticated before any network call`() = runTest {
        val flow = Sample.flow()

        assertFailsWith<OryClientException.NotAuthenticated> { client().createSettingsFlow() }
        assertFailsWith<OryClientException.NotAuthenticated> { client().getSettingsFlow("settings-1") }
        assertFailsWith<OryClientException.NotAuthenticated> {
            client().submitSettingsFlow(flow, flow.makeValues(), Sample.submitAction())
        }
        assertEquals(0, settingsRepository.calls)
    }

    @Test
    fun `settings flows are fetched with the stored token`() = runTest {
        storage.store("ory_st_1")
        settingsRepository.flowResult = Result.success(Sample.flow())
        settingsRepository.getFlowResult = Result.success(Sample.flow())

        client().createSettingsFlow()
        assertEquals("ory_st_1", settingsRepository.lastToken)

        client().getSettingsFlow("settings-42")
        assertEquals("settings-42", settingsRepository.lastRequestedId)
    }

    @Test
    fun `a saved settings change returns the identity and verification hand-off`() = runTest {
        storage.store("ory_st_1")
        val identity = OryIdentity(id = "identity-1", schemaId = "default", traitsJson = "{}")
        val handle = OryVerificationHandle(flowId = "verify-9", address = "new@example.com")
        settingsRepository.submitResult =
            Result.success(SettingsSubmissionOutcome.Completed(identity, verification = handle))
        val flow = Sample.flow(action = "https://example.com/self-service/settings?flow=settings-1")

        val result = client().submitSettingsFlow(flow, flow.makeValues(), Sample.submitAction("profile", OryNodeGroup.Profile))

        assertIs<OryFlowResult.Success<OrySettingsResult>>(result)
        assertEquals(OrySettingsResult(identity, OryNodeGroup.Profile, verification = handle), result.value)
        assertEquals("ory_st_1", settingsRepository.lastToken)
        assertEquals("profile", settingsRepository.lastSubmitFields?.get("method"))
    }

    @Test
    fun `a saved settings change names the section the user changed`() = runTest {
        // Given a settings flow where the user also typed a new password.
        storage.store("ory_st_1")
        val identity = OryIdentity(id = "identity-1", schemaId = "default", traitsJson = "{}")
        settingsRepository.submitResult = Result.success(SettingsSubmissionOutcome.Completed(identity))
        val flow = Sample.flow()
        val values = flow.makeValues().with(OryFieldName.Password, "new-password")
        val actions = listOf(
            Sample.submitAction("password", OryNodeGroup.Password),
            Sample.submitAction("profile", OryNodeGroup.Profile),
            OryInputField(OryFieldName.TotpUnlink, OryInputField.Kind.Submit, value = "true", group = OryNodeGroup.Totp),
        )

        actions.forEach { action ->
            // When one section is saved.
            val result = client().submitSettingsFlow(flow, values, action)

            // Then the result names that section, not the one with the typed value.
            assertIs<OryFlowResult.Success<OrySettingsResult>>(result)
            assertEquals(action.group, result.value.changedMethod)
        }
    }

    @Test
    fun `a pending settings submit passes the re-rendered flow through`() = runTest {
        storage.store("ory_st_1")
        val rerendered = Sample.flow(action = "https://example.com/settings/again")
        settingsRepository.submitResult = Result.success(SettingsSubmissionOutcome.Pending(rerendered))
        val flow = Sample.flow()

        val result = client().submitSettingsFlow(flow, flow.makeValues(), Sample.submitAction())

        assertIs<OryFlowResult.Pending>(result)
        assertEquals(rerendered, result.flow)
    }

    @Test
    fun `a settings change needing re-authentication keeps the stored token`() = runTest {
        storage.store("ory_st_1")
        settingsRepository.submitResult = Result.failure(OryClientException.ReauthenticationRequired())
        val flow = Sample.flow()

        assertFailsWith<OryClientException.ReauthenticationRequired> {
            client().submitSettingsFlow(flow, flow.makeValues(), Sample.submitAction())
        }
        assertEquals("ory_st_1", storage.sessionToken())
    }

    @Test
    fun `currentSession without a stored token throws NotAuthenticated before any network call`() = runTest {
        assertFailsWith<OryClientException.NotAuthenticated> { client().currentSession() }
        assertEquals(0, sessionRepository.whoamiCalls)
    }

    @Test
    fun `currentSession forwards the stored token`() = runTest {
        storage.store("token-1")
        sessionRepository.sessionResult = Result.success(Sample.session())

        val session = client().currentSession()

        assertEquals("session-1", session.id)
        assertEquals("token-1", sessionRepository.lastToken)
    }

    @Test
    fun `a rejected session clears the stored token`() = runTest {
        storage.store("stale")
        sessionRepository.sessionResult = Result.failure(OryClientException.SessionExpired())

        assertFailsWith<OryClientException.SessionExpired> { client().currentSession() }

        assertNull(storage.sessionToken())
    }

    @Test
    fun `SecondFactorRequired keeps the stored token for step-up`() = runTest {
        storage.store("aal1-token")
        sessionRepository.sessionResult = Result.failure(OryClientException.SecondFactorRequired())

        assertFailsWith<OryClientException.SecondFactorRequired> { client().currentSession() }

        assertEquals("aal1-token", storage.sessionToken())
    }

    @Test
    fun `logout without a stored token does nothing`() = runTest {
        client().logout()

        assertEquals(0, sessionRepository.revokeCalls)
    }

    @Test
    fun `logout revokes server-side and clears the token`() = runTest {
        storage.store("token-1")

        client().logout()

        assertEquals(1, sessionRepository.revokeCalls)
        assertNull(storage.sessionToken())
    }

    @Test
    fun `logout swallows an already-expired session`() = runTest {
        storage.store("token-1")
        sessionRepository.revokeResult = Result.failure(OryClientException.SessionExpired())

        client().logout()

        assertNull(storage.sessionToken())
    }

    @Test
    fun `logout clears locally even when the revoke fails, then rethrows`() = runTest {
        storage.store("token-1")
        sessionRepository.revokeResult =
            Result.failure(OryClientException.Server(500, null, emptyList()))

        assertFailsWith<OryClientException.Server> { client().logout() }

        assertNull(storage.sessionToken())
    }

    @Test
    fun `logout cancelled during the revoke clears the token, then rethrows`() = runTest {
        // Given a revoke in flight, and a storage that suspends to clear, as the Keystore storage does
        storage.store("token-1")
        val suspendingStorage = object : OrySessionStorage by storage {
            override suspend fun clear() {
                yield()
                storage.clear()
            }
        }
        val client = client(sessionStorage = suspendingStorage)
        val revoking = CompletableDeferred<Unit>()
        sessionRepository.duringRevokeSession = {
            revoking.complete(Unit)
            awaitCancellation()
        }
        var failure: Throwable? = null
        val job = launch {
            try {
                client.logout()
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        revoking.await()

        // When
        job.cancelAndJoin()

        // Then
        assertIs<CancellationException>(failure)
        assertNull(storage.sessionToken())
        assertEquals(OryAuthenticationState.SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `logout cancelled while it reads the token clears the token, then rethrows`() = runTest {
        // Given a storage that suspends to read, as the Keystore storage does
        storage.store("token-1")
        val reading = CompletableDeferred<Unit>()
        val suspendingStorage = object : OrySessionStorage by storage {
            override suspend fun sessionToken(): String? {
                reading.complete(Unit)
                yield()
                return storage.sessionToken()
            }
        }
        val client = client(sessionStorage = suspendingStorage)
        sessionRepository.duringRevokeSession = { awaitCancellation() }
        var failure: Throwable? = null
        val job = launch {
            try {
                client.logout()
            } catch (e: Throwable) {
                failure = e
                throw e
            }
        }
        reading.await()

        // When
        job.cancelAndJoin()

        // Then
        assertIs<CancellationException>(failure)
        assertNull(storage.sessionToken())
        assertEquals(OryAuthenticationState.SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `logout clears a token it cannot read, then rethrows`() = runTest {
        // Given a stored token that cannot be read
        storage.store("token-1")
        val readFailure = IOException("unreadable")
        val unreadable = object : OrySessionStorage by storage {
            override suspend fun sessionToken(): String? = throw readFailure
        }
        val client = client(sessionStorage = unreadable)

        // When
        val error = assertFailsWith<OryClientException.Storage> { client.logout() }

        // Then the token is gone, and the app learns that nothing was revoked
        assertSame(readFailure, error.cause)
        assertNull(storage.sessionToken())
        assertEquals(0, sessionRepository.revokeCalls)
        assertEquals(OryAuthenticationState.SignedOut, client.currentAuthenticationState())
    }

    @Test
    fun `logout reports a clear that failed after a failed read`() = runTest {
        val clearFailure = IOException("not cleared")
        val broken = object : OrySessionStorage by storage {
            override suspend fun sessionToken(): String? = throw IOException("unreadable")
            override suspend fun clear() = throw clearFailure
        }

        val error = assertFailsWith<OryClientException.Storage> { client(sessionStorage = broken).logout() }

        assertSame(clearFailure, error.cause)
    }

    @Test
    fun `storage failures surface as Storage errors`() = runTest {
        val broken = ThrowingSessionStorage()

        assertFailsWith<OryClientException.Storage> { client(sessionStorage = broken).currentSession() }
        assertFailsWith<OryClientException.Storage> { client(sessionStorage = broken).logout() }
    }

    private fun identity(id: String = "identity-1"): OryIdentity =
        OryIdentity(id = id, schemaId = "default", traitsJson = "{}")
}
