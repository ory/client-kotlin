package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class LiveRepositoriesTest {

    private val client = FakeHttpClient()
    private val login = LiveLoginRepository(FrontendGateway(client))
    private val session = LiveSessionRepository(FrontendGateway(client))

    @Test
    fun `createLoginFlow GETs the native login endpoint and maps the flow`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow"))

        val flow = login.createLoginFlow()

        assertEquals("login-1", flow.id)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/login/api"), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
    }

    @Test
    fun `a second-factor refresh login flow sends its options and the session token`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow"))

        login.createLoginFlow(refresh = true, aal = OryAuthenticatorAssuranceLevel.AAL2, sessionToken = "ory_st_1")

        val request = client.lastRequest!!
        assertEquals(
            RequestTarget.Path("/self-service/login/api", query = mapOf("refresh" to "true", "aal" to "aal2")),
            request.target,
        )
        assertEquals(RequestAuthorization.SessionToken("ory_st_1"), request.authorization)
    }

    @Test
    fun `a 2xx submit is a success carrying session and token`() = runTest {
        client.enqueue(200, Fixtures.load("successful-login"))

        val outcome = login.submitLogin(
            url = "https://example.com/self-service/login?flow=login-1".toHttpUrl(),
            fields = mapOf("method" to "password"),
            sessionToken = null,
        )

        assertIs<LoginSubmissionOutcome.Success>(outcome)
        assertEquals("ory_st_test", outcome.token)
        assertEquals(OryAuthenticatorAssuranceLevel.AAL2, outcome.session.authenticatorAssuranceLevel)
        assertEquals(HttpMethod.POST, client.lastRequest!!.method)
    }

    @Test
    fun `an exception for a broken login response does not quote the response`() = runTest {
        // Given login responses with a session token that the client cannot decode
        val token = "private-session-token"
        val bodies = listOf(
            """{"session_token": "$token", "session": """,
            """{"session_token": "$token" "session": {}}""",
            """{"session_token": "$token"}""",
            """{"session_token": {"value": "$token"}, "session": {}}""",
            """{"session_token": "$token", "session": "$token"}""",
            token,
        )

        for (body in bodies) {
            client.enqueue(200, body)

            // When the submit throws
            val exception = assertFailsWith<OryClientException.UnexpectedResponse>(body) {
                login.submitLogin("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)
            }

            // Then a crash report, which prints the exception with its causes, has no part of the token
            assertFalse("private-" in exception.stackTraceToString(), exception.stackTraceToString())
        }
    }

    @Test
    fun `a login success carries the verification and second-factor enrollment the server names`() = runTest {
        // Given a sign-in whose login hooks ask for verification and second-factor enrollment
        client.enqueue(200, Fixtures.load("successful-login-next-steps"))

        val outcome = login.submitLogin("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)

        // Then both hand-offs reach the outcome, and a session without its identity still maps
        assertIs<LoginSubmissionOutcome.Success>(outcome)
        assertEquals("verification-1", outcome.continuation.verification?.flowId)
        assertEquals("settings-1", outcome.continuation.settings?.flowId)
        assertNull(outcome.session.identity)
    }

    @Test
    fun `a login success whose continue_with is null signs in without next steps`() = runTest {
        // Given what Kratos sends when a sign-in names no next step
        val body = Fixtures.load("successful-login").trimEnd().removeSuffix("}") + ", \"continue_with\": null}"
        client.enqueue(200, body)

        val outcome = login.submitLogin("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)

        assertIs<LoginSubmissionOutcome.Success>(outcome)
        assertEquals("ory_st_test", outcome.token)
        assertNull(outcome.continuation.verification)
    }

    @Test
    fun `an unknown continue_with entry does not break a successful submit`() = runTest {
        client.enqueue(200, Fixtures.load("successful-login-unknown-continue-with"))

        val outcome = login.submitLogin(
            url = "https://example.com/x".toHttpUrl(),
            fields = emptyMap(),
            sessionToken = null,
        )

        assertIs<LoginSubmissionOutcome.Success>(outcome)
        assertEquals("ory_st_unknown_continue_with", outcome.token)
    }

    @Test
    fun `a 400 submit is pending with the re-rendered flow, not an error`() = runTest {
        client.enqueue(400, Fixtures.load("login-flow"))

        val outcome = login.submitLogin(
            url = "https://example.com/x".toHttpUrl(),
            fields = emptyMap(),
            sessionToken = null,
        )

        assertIs<LoginSubmissionOutcome.Pending>(outcome)
        assertEquals("login-1", outcome.flow.id)
    }

    @Test
    fun `other submit statuses throw the gateway-classified error`() = runTest {
        client.enqueue(410, Fixtures.load("error-flow-expired"))

        val error = assertFailsWith<OryClientException.FlowExpired> {
            login.submitLogin("https://example.com/x".toHttpUrl(), emptyMap(), sessionToken = null)
        }
        assertEquals("a7f0b3d4-1f6b-4e2c-9d5a-8c1e2b3f4a5d", error.replacementFlowId)
    }

    @Test
    fun `whoami sends the session token as authorization and maps the session`() = runTest {
        client.enqueue(200, Fixtures.load("session"))

        val current = session.currentSession("token-1")

        assertEquals("session-1", current.id)
        assertEquals(
            RequestAuthorization.SessionToken("token-1"),
            client.lastRequest!!.authorization,
        )
    }

    @Test
    fun `revoke DELETEs the native logout endpoint with the token in the body`() = runTest {
        client.enqueue(204, "")

        session.revokeSession("token-1")

        val request = client.lastRequest!!
        assertEquals(HttpMethod.DELETE, request.method)
        assertEquals(RequestTarget.Path("/self-service/logout/api"), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
        assertEquals("""{"session_token":"token-1"}""", request.body.toString())
    }

    @Test
    fun `revoking a token the server does not know reports the session as gone`() = runTest {
        // Given the body native logout returns for a token the server does not know
        client.enqueue(
            403,
            """{"error":{"code":403,"status":"Forbidden","reason":"The provided Ory Session Token could not be found, is invalid, or otherwise malformed.","message":"The requested action was forbidden"}}""",
        )

        assertFailsWith<OryClientException.SessionExpired> { session.revokeSession("unknown") }
    }

    @Test
    fun `a JSON 403 on logout from a proxy is a server error`() = runTest {
        // Given an Ory Oathkeeper denial: an Ory error body, but not native logout's answer
        client.enqueue(
            403,
            """{"error":{"code":403,"status":"Forbidden","message":"Access credentials are not sufficient to access this resource"}}""",
        )

        // Then the app learns the session may not be revoked
        val error = assertFailsWith<OryClientException.Server> { session.revokeSession("token-1") }
        assertEquals(403, error.status)
    }

    @Test
    fun `a 403 on logout that is not Ory's answer is a server error`() = runTest {
        // Given a proxy in front of Ory that rejects the request
        client.enqueue(403, "<html>Forbidden</html>")

        // Then the app learns the session may not be revoked
        val error = assertFailsWith<OryClientException.Server> { session.revokeSession("token-1") }
        assertEquals(403, error.status)
    }

    @Test
    fun `a rejected whoami surfaces the classified error`() = runTest {
        client.enqueue(401, "")

        assertFailsWith<OryClientException.SessionExpired> { session.currentSession("stale") }
        assertNull(client.responses.firstOrNull())
    }
}
