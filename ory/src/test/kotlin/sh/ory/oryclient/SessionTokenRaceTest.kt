package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.internal.SessionTokenStore
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.repositories.LoginSubmissionOutcome
import sh.ory.oryclient.support.FakeDeviceAuthnRepository
import sh.ory.oryclient.support.FakeLoginRepository
import sh.ory.oryclient.support.FakeRecoveryRepository
import sh.ory.oryclient.support.FakeRegistrationRepository
import sh.ory.oryclient.support.FakeSessionRepository
import sh.ory.oryclient.support.FakeSettingsRepository
import sh.ory.oryclient.support.FakeVerificationRepository
import sh.ory.oryclient.support.Sample
import sh.ory.oryclient.support.sessionOf

class SessionTokenRaceTest {

    private val loginRepository = FakeLoginRepository()
    private val sessionRepository = FakeSessionRepository()
    private val storage = InMemorySessionStorage("ory_st_old")

    private val client = OryClient(
        configuration = OryClientConfiguration(projectUrl = "https://example.projects.oryapis.com", sessionStorage = storage),
        components = OryClientComponents(
            loginRepository = loginRepository,
            registrationRepository = FakeRegistrationRepository(),
            verificationRepository = FakeVerificationRepository(),
            recoveryRepository = FakeRecoveryRepository(),
            settingsRepository = FakeSettingsRepository(),
            sessionRepository = sessionRepository,
            storage = storage,
            deviceAuthnRepository = FakeDeviceAuthnRepository(),
        ),
    )

    @Test
    fun `currentSession keeps a token stored by a sign-in that finished while whoami was in flight`() = runTest {
        // Given whoami rejects the old token while a sign-in stores a new one
        sessionRepository.sessionResult = Result.failure(OryClientException.SessionExpired())
        loginRepository.submitResult = Result.success(
            LoginSubmissionOutcome.Success(sessionOf("identity-1", OryAuthenticatorAssuranceLevel.AAL1), token = "ory_st_new"),
        )
        sessionRepository.duringCurrentSession = {
            val flow = Sample.flow()
            client.submitLoginFlow(flow, flow.makeValues(), Sample.submitAction())
        }

        // When
        assertFailsWith<OryClientException.SessionExpired> { client.currentSession() }

        // Then the new sign-in survives
        assertEquals("ory_st_new", storage.sessionToken())
    }

    @Test
    fun `currentSession still clears the token it sent when nothing replaced it`() = runTest {
        sessionRepository.sessionResult = Result.failure(OryClientException.SessionExpired())

        assertFailsWith<OryClientException.SessionExpired> { client.currentSession() }

        assertNull(storage.sessionToken())
    }

    @Test
    fun `clients that share a session storage change the token one at a time`() = runTest {
        // Given two clients' token stores over one storage, whose next read pauses mid-check
        val storage = PausingSessionStorage("ory_st_old")
        val first = SessionTokenStore(storage)
        val second = SessionTokenStore(storage)

        // When one client clears the old token while the other stores a new one
        val clearing = async { first.clearIfStillStoring("ory_st_old") }
        storage.reading.await()
        val storing = async { second.store("ory_st_new") }
        storage.release.complete(Unit)
        clearing.await()
        storing.await()

        // Then the new token survives
        assertEquals("ory_st_new", storage.sessionToken())
    }

    private class PausingSessionStorage(private var token: String?) : OrySessionStorage {
        val reading = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        private var pauseNextRead = true

        override suspend fun sessionToken(): String? {
            val value = token
            if (pauseNextRead) {
                pauseNextRead = false
                reading.complete(Unit)
                release.await()
            }
            return value
        }

        override suspend fun store(sessionToken: String) {
            token = sessionToken
        }

        override suspend fun clear() {
            token = null
        }
    }
}
