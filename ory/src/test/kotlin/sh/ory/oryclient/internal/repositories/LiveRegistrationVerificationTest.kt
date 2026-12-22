package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class LiveRegistrationVerificationTest {

    private val client = FakeHttpClient()
    private val registration = LiveRegistrationRepository(FrontendGateway(client))
    private val verification = LiveVerificationRepository(FrontendGateway(client))

    // MARK: - Registration

    @Test
    fun `createRegistrationFlow GETs the native registration endpoint and maps the flow`() = runTest {
        client.enqueue(200, Fixtures.load("registration-flow"))

        val flow = registration.createRegistrationFlow()

        assertEquals("registration-1", flow.id)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/registration/api"), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
    }

    @Test
    fun `a registration requiring verification surfaces the continue_with handle and no token`() = runTest {
        client.enqueue(200, Fixtures.load("successful-registration-verification"))

        val outcome = registration.submitRegistration(
            url = "https://example.com/self-service/registration?flow=registration-1".toHttpUrl(),
            fields = mapOf("method" to "password"),
            sessionToken = null,
        )

        assertIs<RegistrationSubmissionOutcome.Success>(outcome)
        assertEquals("identity-1", outcome.identity.id)
        assertNull(outcome.session)
        assertNull(outcome.token)
        assertEquals("verify-1", outcome.verification?.flowId)
        assertEquals("user@example.com", outcome.verification?.address)
    }

    @Test
    fun `a registration that signs in carries the session and token, no verification`() = runTest {
        client.enqueue(200, Fixtures.load("successful-registration-session"))

        val outcome = registration.submitRegistration(
            url = "https://example.com/x".toHttpUrl(),
            fields = emptyMap(),
            sessionToken = null,
        )

        assertIs<RegistrationSubmissionOutcome.Success>(outcome)
        assertEquals("session-2", outcome.session?.id)
        assertEquals("ory_st_reg", outcome.token)
        assertNull(outcome.verification)
    }

    @Test
    fun `a registration success without the identity takes it from the session`() = runTest {
        // Given a success body that leaves out the top-level identity
        client.enqueue(200, """{"session": ${Fixtures.load("session")}, "session_token": "ory_st_reg"}""")

        val outcome = registration.submitRegistration("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)

        assertIs<RegistrationSubmissionOutcome.Success>(outcome)
        assertEquals("identity-1", outcome.identity.id)
        assertEquals("ory_st_reg", outcome.token)
    }

    @Test
    fun `a registration success without any identity is an unexpected response`() = runTest {
        client.enqueue(200, """{"session_token": "ory_st_reg"}""")

        assertFailsWith<OryClientException.UnexpectedResponse> {
            registration.submitRegistration("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)
        }
    }

    @Test
    fun `a 400 registration submit is pending with the re-rendered flow`() = runTest {
        client.enqueue(400, Fixtures.load("registration-flow"))

        val outcome = registration.submitRegistration(
            url = "https://example.com/x".toHttpUrl(),
            fields = emptyMap(),
            sessionToken = null,
        )

        assertIs<RegistrationSubmissionOutcome.Pending>(outcome)
        assertEquals("registration-1", outcome.flow.id)
    }

    // Two-step (`profile_first`) registration: Kratos drives the extra screen
    // over the native API by answering an intermediate submit with 400 + the
    // next flow (see selfservice/strategy/profile/registration.go). The client
    // treats any 400 as a re-render, so the same generic path that serves the
    // single-screen `unified` style also carries the two-step style with no
    // registration-specific branching.
    @Test
    fun `a profile_first registration advances through the 400 credential screen to success`() = runTest {
        client.enqueue(400, Fixtures.load("registration-flow-credential-selection"))

        val afterProfile = registration.submitRegistration(
            url = "https://example.com/self-service/registration?flow=registration-1".toHttpUrl(),
            fields = mapOf("traits.email" to "user@example.com", "method" to "profile"),
            sessionToken = null,
        )

        assertIs<RegistrationSubmissionOutcome.Pending>(afterProfile)
        assertTrue(
            afterProfile.flow.actions.any { it.name.wireName == "method" && it.value == "password" },
            "the re-rendered credential screen offers the password method",
        )

        client.enqueue(200, Fixtures.load("successful-registration-session"))

        val afterCredential = registration.submitRegistration(
            url = "https://example.com/self-service/registration?flow=registration-1".toHttpUrl(),
            fields = mapOf("traits.email" to "user@example.com", "password" to "secret", "method" to "password"),
            sessionToken = null,
        )

        assertIs<RegistrationSubmissionOutcome.Success>(afterCredential)
        assertEquals("ory_st_reg", afterCredential.token)
    }

    @Test
    fun `other registration submit statuses throw the gateway-classified error`() = runTest {
        client.enqueue(410, Fixtures.load("error-flow-expired"))

        assertFailsWith<OryClientException.FlowExpired> {
            registration.submitRegistration("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)
        }
    }

    // MARK: - Verification

    @Test
    fun `createVerificationFlow GETs the native verification endpoint and maps the flow`() = runTest {
        client.enqueue(200, Fixtures.load("verification-flow"))

        val flow = verification.createVerificationFlow()

        assertEquals("verify-1", flow.id)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/verification/api"), request.target)
    }

    @Test
    fun `getVerificationFlow GETs the flows endpoint with the id query`() = runTest {
        client.enqueue(200, Fixtures.load("verification-flow"))

        verification.getVerificationFlow("verify-1")

        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(
            RequestTarget.Path("/self-service/verification/flows", query = mapOf("id" to "verify-1")),
            request.target,
        )
    }

    @Test
    fun `a passed_challenge state completes verification`() = runTest {
        client.enqueue(200, Fixtures.load("verification-passed"))

        val outcome = verification.submitVerification(
            url = "https://example.com/self-service/verification?flow=verify-1".toHttpUrl(),
            fields = mapOf("code" to "123456"),
        )

        assertIs<VerificationSubmissionOutcome.Completed>(outcome)
    }

    @Test
    fun `an intermediate state re-renders the verification flow`() = runTest {
        client.enqueue(200, Fixtures.load("verification-flow"))

        val outcome = verification.submitVerification(
            url = "https://example.com/x".toHttpUrl(),
            fields = mapOf("email" to "user@example.com"),
        )

        assertIs<VerificationSubmissionOutcome.Pending>(outcome)
        assertEquals("verify-1", outcome.flow.id)
    }

    @Test
    fun `a 400 verification submit re-renders the flow, not an error`() = runTest {
        client.enqueue(400, Fixtures.load("verification-flow"))

        val outcome = verification.submitVerification(
            url = "https://example.com/x".toHttpUrl(),
            fields = emptyMap(),
        )

        assertIs<VerificationSubmissionOutcome.Pending>(outcome)
        assertEquals("verify-1", outcome.flow.id)
    }

    @Test
    fun `other verification submit statuses throw the gateway-classified error`() = runTest {
        client.enqueue(410, Fixtures.load("error-flow-expired"))

        assertFailsWith<OryClientException.FlowExpired> {
            verification.submitVerification("https://example.com/x".toHttpUrl(), emptyMap())
        }
    }
}
