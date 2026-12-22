package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryErrorId
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.network.FrontendRequests
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class FrontendGatewayTest {

    private val client = FakeHttpClient()
    private val gateway = FrontendGateway(client)

    private suspend fun errorFor(
        status: Int,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
    ): OryClientException {
        client.enqueue(status, body, headers)
        val response = client.send(FrontendRequests.createLoginFlow())
        return gateway.error(response)
    }

    private fun genericBody(id: String) = """{"error": {"id": "$id", "message": "m"}}"""

    @Test
    fun `a 401 without an id means the session is gone`() = runTest {
        assertIs<OryClientException.SessionExpired>(errorFor(401))
    }

    @Test
    fun `session_inactive means the session is gone`() = runTest {
        assertIs<OryClientException.SessionExpired>(errorFor(401, genericBody("session_inactive")))
        assertIs<OryClientException.SessionExpired>(errorFor(403, genericBody("session_inactive")))
    }

    @Test
    fun `an unrecognized 401 or 403 is a server error that keeps the session`() = runTest {
        // Given errors that do not say the session is gone, such as a proxy's 403 or a new Kratos id
        val unknownId = errorFor(403, genericBody("something_new"))
        val proxy = errorFor(403, "Forbidden")
        val unknown401 = errorFor(401, genericBody("session_aal_already_fulfilled"))

        // Then they keep their status and id, and nothing signs the user out
        assertIs<OryClientException.Server>(unknownId)
        assertEquals(403, unknownId.status)
        assertEquals(OryErrorId("something_new"), unknownId.errorId)
        assertEquals(OryClientException.Server(403, null, emptyList()), proxy)
        assertIs<OryClientException.Server>(unknown401)
        assertEquals(OryErrorId("session_aal_already_fulfilled"), unknown401.errorId)
    }

    @Test
    fun `a sign-in that needs a verified address carries the verification flow`() = runTest {
        val error = errorFor(403, Fixtures.load("error-verified-address-required"))

        assertIs<OryClientException.AddressVerificationRequired>(error)
        assertEquals(OryVerificationHandle(flowId = "verification-1", address = "user@example.com"), error.verification)
    }

    @Test
    fun `a verified-address error without a verification flow stays a server error`() = runTest {
        val error = errorFor(403, genericBody("session_verified_address_required"))

        assertIs<OryClientException.Server>(error)
        assertEquals(OryErrorId.SessionVerifiedAddressRequired, error.errorId)
    }

    @Test
    fun `aal2 required maps to SecondFactorRequired`() = runTest {
        assertIs<OryClientException.SecondFactorRequired>(
            errorFor(403, genericBody("session_aal2_required")),
        )
    }

    @Test
    fun `aal2 enrollment required maps to SecondFactorEnrollmentRequired`() = runTest {
        assertIs<OryClientException.SecondFactorEnrollmentRequired>(
            errorFor(403, genericBody("session_aal2_enrollment_required")),
        )
    }

    @Test
    fun `refresh required maps to ReauthenticationRequired`() = runTest {
        assertIs<OryClientException.ReauthenticationRequired>(
            errorFor(401, genericBody("session_refresh_required")),
        )
    }

    @Test
    fun `410 maps to FlowExpired with the replacement flow id`() = runTest {
        val error = errorFor(410, Fixtures.load("error-flow-expired"))

        assertIs<OryClientException.FlowExpired>(error)
        assertEquals("a7f0b3d4-1f6b-4e2c-9d5a-8c1e2b3f4a5d", error.replacementFlowId)
    }

    @Test
    fun `429 maps to RateLimited with parsed retry-after seconds`() = runTest {
        val limited = errorFor(429, headers = mapOf("Retry-After" to "30"))
        assertIs<OryClientException.RateLimited>(limited)
        assertEquals(30, limited.retryAfterSeconds)

        val withoutHeader = errorFor(429)
        assertIs<OryClientException.RateLimited>(withoutHeader)
        assertNull(withoutHeader.retryAfterSeconds)
    }

    @Test
    fun `429 retry-after as an http-date maps to a non-negative delay`() = runTest {
        val pastDate = errorFor(429, headers = mapOf("Retry-After" to "Wed, 21 Oct 2015 07:28:00 GMT"))
        assertIs<OryClientException.RateLimited>(pastDate)
        assertEquals(0, pastDate.retryAfterSeconds, "an elapsed HTTP-date floors at zero, never negative")

        val garbage = errorFor(429, headers = mapOf("Retry-After" to "soon"))
        assertIs<OryClientException.RateLimited>(garbage)
        assertNull(garbage.retryAfterSeconds, "an unparseable value degrades to no delay")
    }

    @Test
    fun `anything else keeps status, id, and messages visible`() = runTest {
        val error = errorFor(500, genericBody("some_backend_detail"))

        assertIs<OryClientException.Server>(error)
        assertEquals(500, error.status)
        assertEquals(OryErrorId("some_backend_detail"), error.errorId)
        assertEquals("m", error.messages.single().text)
    }

    @Test
    fun `decoded returns the value for 2xx and throws the mapped error otherwise`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow"))
        val ok = gateway.decoded(client.send(FrontendRequests.createLoginFlow()))
        assertEquals("login-1", ok.id)

        client.enqueue(401, "")
        val response = client.send(FrontendRequests.createLoginFlow())
        try {
            gateway.decoded(response)
            throw AssertionError("expected to throw")
        } catch (e: OryClientException.SessionExpired) {
            // Expected.
        }
    }
}
