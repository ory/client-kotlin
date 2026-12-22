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
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class LiveSettingsRepositoryTest {

    private val client = FakeHttpClient()
    private val settings = LiveSettingsRepository(FrontendGateway(client))
    private val actionUrl = "https://example.com/self-service/settings?flow=settings-1".toHttpUrl()
    private val token = RequestAuthorization.SessionToken("ory_st_1")

    @Test
    fun `createSettingsFlow GETs the native settings endpoint with the session token`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow"))

        val flow = settings.createSettingsFlow(sessionToken = "ory_st_1")

        assertEquals("settings-1", flow.id)
        assertEquals(OryFlowKind.SETTINGS, flow.kind)
        assertEquals(listOf("traits.email", "password"), flow.nodes.map { it.id })
        assertEquals(listOf("profile", "password"), flow.actions.map { it.value })
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/settings/api"), request.target)
        assertEquals(token, request.authorization)
    }

    @Test
    fun `getSettingsFlow GETs the flows endpoint with the id and the session token`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow"))

        settings.getSettingsFlow(id = "settings-1", sessionToken = "ory_st_1")

        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(
            RequestTarget.Path("/self-service/settings/flows", query = mapOf("id" to "settings-1")),
            request.target,
        )
        assertEquals(token, request.authorization)
    }

    @Test
    fun `a success state completes with the updated identity`() = runTest {
        client.enqueue(200, Fixtures.load("settings-success"))

        val outcome = settings.submitSettings(actionUrl, mapOf("method" to "password"), sessionToken = "ory_st_1")

        assertIs<SettingsSubmissionOutcome.Completed>(outcome)
        assertEquals("identity-1", outcome.identity.id)
        assertNull(outcome.verification)
        val request = client.lastRequest!!
        assertEquals(HttpMethod.POST, request.method)
        assertEquals(RequestTarget.Url(actionUrl), request.target)
        assertEquals(token, request.authorization)
    }

    @Test
    fun `a saved address change surfaces the verification hand-off, skipping unknown actions`() = runTest {
        client.enqueue(200, Fixtures.load("settings-success-verification"))

        val outcome = settings.submitSettings(actionUrl, mapOf("method" to "profile"), sessionToken = "ory_st_1")

        assertIs<SettingsSubmissionOutcome.Completed>(outcome)
        assertEquals(OryVerificationHandle(flowId = "verify-9", address = "new@example.com"), outcome.verification)
        assertEquals("""{"email":"new@example.com"}""", outcome.identity.traitsJson)
    }

    @Test
    fun `a deferred address change completes with the verification hand-off and the current traits`() = runTest {
        client.enqueue(200, Fixtures.load("settings-pending-verification"))

        val outcome = settings.submitSettings(actionUrl, mapOf("method" to "profile"), sessionToken = "ory_st_1")

        assertIs<SettingsSubmissionOutcome.Completed>(outcome)
        assertEquals(OryVerificationHandle(flowId = "verify-9", address = "new@example.com"), outcome.verification)
        assertEquals("""{"email":"user@example.com"}""", outcome.identity.traitsJson)
    }

    @Test
    fun `a reused flow that shows backup codes again is pending, not a saved change`() = runTest {
        // Given a flow that saved an earlier change, so it keeps the success state, answering a regenerate
        val reused = Fixtures.load("settings-flow-lookup-secrets").replace("\"state\": \"show_form\"", "\"state\": \"success\"")
        check("\"state\": \"success\"" in reused)
        client.enqueue(200, reused)

        val outcome = settings.submitSettings(actionUrl, mapOf("method" to "lookup_secret"), sessionToken = "ory_st_1")

        // Then the codes come back to render instead of being reported as saved
        assertIs<SettingsSubmissionOutcome.Pending>(outcome)
        assertTrue(outcome.flow.lookupSecrets.isNotEmpty())
    }

    @Test
    fun `a 2xx without the success state re-renders the flow`() = runTest {
        client.enqueue(200, Fixtures.load("settings-flow"))

        val outcome = settings.submitSettings(actionUrl, emptyMap(), sessionToken = "ory_st_1")

        assertIs<SettingsSubmissionOutcome.Pending>(outcome)
        assertEquals("settings-1", outcome.flow.id)
    }

    @Test
    fun `a 400 submit re-renders the flow with validation feedback`() = runTest {
        client.enqueue(400, Fixtures.load("settings-flow"))

        val outcome = settings.submitSettings(actionUrl, mapOf("password" to "x"), sessionToken = "ory_st_1")

        assertIs<SettingsSubmissionOutcome.Pending>(outcome)
    }

    @Test
    fun `a stale privileged session throws ReauthenticationRequired`() = runTest {
        client.enqueue(403, Fixtures.load("error-session-refresh-required"))

        assertFailsWith<OryClientException.ReauthenticationRequired> {
            settings.submitSettings(actionUrl, mapOf("method" to "password"), sessionToken = "ory_st_1")
        }
    }

    @Test
    fun `a settings flow that needs the second factor throws SecondFactorRequired`() = runTest {
        // Given a recovery session at AAL1 and a project that requires the highest level for settings
        client.enqueue(403, Fixtures.load("error-session-aal2-required"))

        assertFailsWith<OryClientException.SecondFactorRequired> {
            settings.getSettingsFlow(id = "settings-1", sessionToken = "ory_st_1")
        }
    }

    @Test
    fun `a settings change that needs the second factor throws SecondFactorRequired`() = runTest {
        client.enqueue(403, Fixtures.load("error-session-aal2-required"))

        assertFailsWith<OryClientException.SecondFactorRequired> {
            settings.submitSettings(actionUrl, mapOf("method" to "password"), sessionToken = "ory_st_1")
        }
    }

    @Test
    fun `a rejected session token throws SessionExpired`() = runTest {
        client.enqueue(401, Fixtures.load("error-generic"))

        assertFailsWith<OryClientException.SessionExpired> {
            settings.createSettingsFlow(sessionToken = "ory_st_1")
        }
    }
}
