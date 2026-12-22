package sh.ory.oryclient.internal.repositories

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.internal.network.HttpMethod
import sh.ory.oryclient.internal.network.RequestAuthorization
import sh.ory.oryclient.internal.network.RequestTarget
import sh.ory.oryclient.support.FakeHttpClient
import sh.ory.oryclient.support.Fixtures

class GetFlowByIdTest {

    private val client = FakeHttpClient()
    private val gateway = FrontendGateway(client)

    private fun assertFetched(path: String, id: String) {
        val request = client.lastRequest!!
        assertEquals(HttpMethod.GET, request.method)
        assertEquals(RequestTarget.Path(path, query = mapOf("id" to id)), request.target)
        assertEquals(RequestAuthorization.None, request.authorization)
    }

    @Test
    fun `a login flow is fetched by id from the flows endpoint`() = runTest {
        client.enqueue(200, Fixtures.load("login-flow"))

        val flow = LiveLoginRepository(gateway).getLoginFlow("login-1")

        assertEquals("login-1", flow.id)
        assertEquals(OryFlowKind.LOGIN, flow.kind)
        assertFetched("/self-service/login/flows", "login-1")
    }

    @Test
    fun `a registration flow is fetched by id from the flows endpoint`() = runTest {
        client.enqueue(200, Fixtures.load("registration-flow"))

        val flow = LiveRegistrationRepository(gateway).getRegistrationFlow("registration-1")

        assertEquals("registration-1", flow.id)
        assertEquals(OryFlowKind.REGISTRATION, flow.kind)
        assertFetched("/self-service/registration/flows", "registration-1")
    }

    @Test
    fun `a recovery flow is fetched by id from the flows endpoint`() = runTest {
        client.enqueue(200, Fixtures.load("recovery-flow"))

        val flow = LiveRecoveryRepository(gateway).getRecoveryFlow("recovery-1")

        assertEquals("recovery-1", flow.id)
        assertEquals(OryFlowKind.RECOVERY, flow.kind)
        assertFetched("/self-service/recovery/flows", "recovery-1")
    }

    @Test
    fun `a flow that expired as well reports its own replacement`() = runTest {
        client.enqueue(410, Fixtures.load("error-flow-expired"))

        val error = assertFailsWith<OryClientException.FlowExpired> { LiveLoginRepository(gateway).getLoginFlow("login-1") }

        assertEquals("a7f0b3d4-1f6b-4e2c-9d5a-8c1e2b3f4a5d", error.replacementFlowId)
    }
}
