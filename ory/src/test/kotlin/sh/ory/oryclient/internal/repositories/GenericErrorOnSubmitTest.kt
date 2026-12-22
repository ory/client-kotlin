package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryErrorId
import sh.ory.oryclient.support.FakeHttpClient

/**
 * Ory answers some submissions with a 400 that carries a generic error instead of the flow,
 * for example `session_already_available` when an AAL2 flow is submitted after the session
 * already reached AAL2.
 */
class GenericErrorOnSubmitTest {

    private val client = FakeHttpClient()
    private val gateway = FrontendGateway(client)
    private val url = "https://example.com/self-service/login?flow=flow-1".toHttpUrl()
    private val alreadySignedIn =
        """{"error": {"id": "session_already_available", "message": "A valid session was detected."}}"""

    private suspend fun assertThrowsTheServerError(submit: suspend () -> Unit) {
        client.enqueue(400, alreadySignedIn)

        val error = assertFailsWith<OryClientException.Server> { submit() }

        assertEquals(400, error.status)
        assertEquals(OryErrorId.SessionAlreadyAvailable, error.errorId)
        assertEquals("A valid session was detected.", error.messages.single().text)
    }

    @Test
    fun `a login submit throws the generic error as a server error`() = runTest {
        assertThrowsTheServerError { LiveLoginRepository(gateway).submitLogin(url, emptyMap(), sessionToken = "ory_st_1") }
    }

    @Test
    fun `a registration submit throws the generic error as a server error`() = runTest {
        assertThrowsTheServerError { LiveRegistrationRepository(gateway).submitRegistration(url, emptyMap(), sessionToken = null) }
    }

    @Test
    fun `a settings submit throws the generic error as a server error`() = runTest {
        assertThrowsTheServerError { LiveSettingsRepository(gateway).submitSettings(url, emptyMap(), sessionToken = "ory_st_1") }
    }

    @Test
    fun `a verification submit throws the generic error as a server error`() = runTest {
        assertThrowsTheServerError { LiveVerificationRepository(gateway).submitVerification(url, emptyMap()) }
    }

    @Test
    fun `a recovery submit throws the generic error as a server error`() = runTest {
        assertThrowsTheServerError { LiveRecoveryRepository(gateway).submitRecovery(url, emptyMap()) }
    }
}
