package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowState
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class LiveRecoveryRepositoryTest {

    private val client = FakeHttpClient()
    private val recovery = LiveRecoveryRepository(FrontendGateway(client))
    private val actionUrl = "https://example.com/self-service/recovery?flow=recovery-1".toHttpUrl()

    @Test
    fun `a submission the flow can no longer take continues in the replacement flow the server names`() = runTest {
        // Given a submission rejected with a new recovery flow, for example a repeated submit
        client.enqueue(400, Fixtures.load("error-recovery-retry"))
        client.enqueue(200, Fixtures.load("recovery-flow"))

        // When it is submitted
        val outcome = recovery.submitRecovery(actionUrl, emptyMap())

        // Then the replacement flow is fetched and returned to render
        assertIs<RecoverySubmissionOutcome.Pending>(outcome)
        assertEquals(OryFlowKind.RECOVERY, outcome.flow.kind)
        assertEquals(
            RequestTarget.Path("/self-service/recovery/flows", query = mapOf("id" to "recovery-2")),
            client.lastRequest!!.target,
        )
    }

    @Test
    fun `a replacement of a flow with a choice of address starts at the address`() = runTest {
        // Given too many codes in a flow where the user can choose the recovery address
        client.enqueue(400, Fixtures.load("error-recovery-retry"))
        client.enqueue(200, Fixtures.load("recovery-v2-awaiting-address"))

        // When it is submitted
        val outcome = recovery.submitRecovery(actionUrl, emptyMap())

        // Then
        assertIs<RecoverySubmissionOutcome.Pending>(outcome)
        assertEquals(OryFlowState.RecoveryAwaitingAddress, outcome.flow.state)
    }

    @Test
    fun `a completed flow submitted again without a new session stays pending with the server's message`() = runTest {
        // Given the answer to "Resend code" on a flow the user already completed
        client.enqueue(200, Fixtures.load("recovery-v2-completed-resubmitted"))

        // When it is submitted
        val outcome = recovery.submitRecovery(actionUrl, emptyMap())

        // Then the server's error is shown instead of a recovery without a session
        assertIs<RecoverySubmissionOutcome.Pending>(outcome)
        assertEquals(listOf(OryUiMessageId.RecoveryCodeInvalidOrAlreadyUsed), outcome.flow.messages.map { it.id })
    }

    @Test
    fun `createRecoveryFlow GETs the native recovery endpoint and maps the flow`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-flow"))

        val flow = recovery.createRecoveryFlow()

        assertEquals("recovery-1", flow.id)
        assertEquals(OryFlowKind.RECOVERY, flow.kind)
        assertEquals(listOf("email"), flow.nodes.map { it.id })
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path("/self-service/recovery/api"), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
    }

    @Test
    fun `submitRecovery POSTs the fields to the flow action unauthenticated`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-sent-email"))

        recovery.submitRecovery(actionUrl, mapOf("email" to "user@example.com", "method" to "code"))

        val request = client.lastRequest!!
        assertEquals(HttpMethod.POST, request.method)
        assertEquals(RequestTarget.Url(actionUrl), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
    }

    @Test
    fun `an intermediate state re-renders the flow with the code field`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-sent-email"))

        val outcome = recovery.submitRecovery(actionUrl, mapOf("email" to "user@example.com"))

        assertIs<RecoverySubmissionOutcome.Pending>(outcome)
        assertEquals(listOf(OryFieldName.Code.wireName), outcome.flow.nodes.map { it.id })
        assertEquals(1, outcome.flow.messages.size)
    }

    @Test
    fun `a 400 submit re-renders the flow, not an error`() = runTest {
        client.enqueue(400, Fixtures.load("recovery-sent-email"))

        val outcome = recovery.submitRecovery(actionUrl, mapOf("code" to "000000"))

        assertIs<RecoverySubmissionOutcome.Pending>(outcome)
        assertEquals("recovery-1", outcome.flow.id)
    }

    @Test
    fun `passed_challenge completes with the session token and settings flow, skipping unknown actions`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-passed"))

        val outcome = recovery.submitRecovery(actionUrl, mapOf("code" to "123456"))

        assertIs<RecoverySubmissionOutcome.Completed>(outcome)
        assertEquals("ory_st_recovered", outcome.token)
        assertEquals("settings-1", outcome.settingsFlowId)
    }

    @Test
    fun `passed_challenge without a settings step completes with only the token`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-passed-without-settings"))

        val outcome = recovery.submitRecovery(actionUrl, mapOf("code" to "123456"))

        assertIs<RecoverySubmissionOutcome.Completed>(outcome)
        assertEquals("ory_st_recovered", outcome.token)
        assertNull(outcome.settingsFlowId)
    }

    @Test
    fun `other submit statuses throw the gateway-classified error`() = runTest {
        client.enqueue(410, Fixtures.load("error-flow-expired"))

        assertFailsWith<OryClientException.FlowExpired> {
            recovery.submitRecovery(actionUrl, emptyMap())
        }
    }

    @Test
    fun `a legacy browser_location_change_required answer surfaces as a server error`() = runTest {
        client.enqueue(
            422,
            """{"error":{"id":"browser_location_change_required","code":422,"message":"browser location change required"},"redirect_browser_to":"https://example.com/settings?flow=settings-1"}""",
        )

        val error = assertFailsWith<OryClientException.Server> {
            recovery.submitRecovery(actionUrl, mapOf("code" to "123456"))
        }
        assertEquals(422, error.status)
    }
}
