package sh.ory.oryclient

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class ExpiredFlowTest {

    private val replacement = flow("replacement-1")
    private val newFlow = flow("new-1")

    /** The call under test for every flow kind. */
    private val continueExpired: Map<String, suspend FakeFlows.(String?) -> OryFlow> = mapOf(
        "login" to { continueExpiredLoginFlow(it) },
        "registration" to { continueExpiredRegistrationFlow(it) },
        "verification" to { continueExpiredVerificationFlow(it) },
        "recovery" to { continueExpiredRecoveryFlow(it) },
        "settings" to { continueExpiredSettingsFlow(it) },
    )

    @Test
    fun `the replacement the server named is returned without creating a flow`() = runTest {
        continueExpired.forEach { (kind, call) ->
            // Given the server prepared a replacement
            val client = FakeFlows(get = Result.success(replacement), create = Result.success(newFlow))

            // When the app continues the expired flow
            val flow = client.call("replacement-1")

            // Then it gets that replacement
            assertEquals("replacement-1", flow.id, kind)
            assertEquals(listOf("get $kind replacement-1"), client.calls)
        }
    }

    @Test
    fun `without a replacement a new flow is created`() = runTest {
        continueExpired.forEach { (kind, call) ->
            // Given the server named no replacement
            val client = FakeFlows(get = Result.success(replacement), create = Result.success(newFlow))

            // When the app continues the expired flow
            val flow = client.call(null)

            // Then it gets a new flow
            assertEquals("new-1", flow.id, kind)
            assertEquals(listOf("create $kind"), client.calls)
        }
    }

    @Test
    fun `a replacement that is gone is replaced by a new flow`() = runTest {
        val unusable = listOf(
            OryClientException.FlowExpired(replacementFlowId = null),
            OryClientException.Server(status = 404, errorId = null, messages = emptyList()),
        )
        unusable.forEach { error ->
            continueExpired.forEach { (kind, call) ->
                // Given the replacement cannot be used any more
                val client = FakeFlows(get = Result.failure(error), create = Result.success(newFlow))

                // When the app continues the expired flow
                val flow = client.call("replacement-1")

                // Then it gets a new flow
                assertEquals("new-1", flow.id, kind)
                assertEquals(listOf("get $kind replacement-1", "create $kind"), client.calls)
            }
        }
    }

    @Test
    fun `a failure that a new flow would hit too is thrown without a second request`() = runTest {
        val failures = listOf(
            OryClientException.Network(IOException("offline")),
            OryClientException.RateLimited(retryAfterSeconds = 30),
            OryClientException.NotAuthenticated(),
            OryClientException.SecondFactorRequired(),
            OryClientException.Server(status = 302, errorId = null, messages = emptyList()),
            OryClientException.Server(status = 503, errorId = null, messages = emptyList()),
        )
        failures.forEach { error ->
            continueExpired.forEach { (kind, call) ->
                // Given the replacement cannot be fetched right now
                val client = FakeFlows(get = Result.failure(error), create = Result.success(newFlow))

                // When the app continues the expired flow
                val thrown = assertFailsWith<OryClientException>(kind) { client.call("replacement-1") }

                // Then the failure is thrown
                assertEquals(error, thrown)
                assertEquals(listOf("get $kind replacement-1"), client.calls)
            }
        }
    }

    @Test
    fun `a new flow that cannot be created throws`() = runTest {
        continueExpired.forEach { (kind, call) ->
            val error = OryClientException.RateLimited(retryAfterSeconds = null)
            val client = FakeFlows(
                get = Result.failure(OryClientException.FlowExpired(replacementFlowId = null)),
                create = Result.failure(error),
            )

            assertEquals(error, assertFailsWith<OryClientException>(kind) { client.call("replacement-1") })
        }
    }

    @Test
    fun `a login replacement that is not the re-authentication the app asked for is not used`() = runTest {
        // Given a replacement that would sign the user in instead of re-authenticating them
        val client = FakeFlows(get = Result.success(replacement), create = Result.success(newFlow))
        val options = OryLoginFlowOptions {
            refresh = true
            aal = OryAuthenticatorAssuranceLevel.AAL2
        }

        // When the app continues an expired re-authentication
        val flow = client.continueExpiredLoginFlow("replacement-1", options)

        // Then a new flow starts with the original options
        assertEquals("new-1", flow.id)
        assertEquals(options, client.loginOptions)
    }

    @Test
    fun `a login replacement that still re-authenticates is used`() = runTest {
        val client = FakeFlows(
            get = Result.success(flow("replacement-1", isRefresh = true)),
            create = Result.success(newFlow),
        )

        val flow = client.continueExpiredLoginFlow("replacement-1", OryLoginFlowOptions { refresh = true })

        assertEquals("replacement-1", flow.id)
        assertEquals(listOf("get login replacement-1"), client.calls)
    }

    private fun flow(id: String, isRefresh: Boolean = false): OryFlow = OryFlow(
        id = id,
        kind = OryFlowKind.LOGIN,
        expiresAt = null,
        messages = emptyList(),
        nodes = emptyList(),
        actions = emptyList(),
        isRefresh = isRefresh,
    )
}

/** An app's fake that answers every get and every create call with the same result. */
private class FakeFlows(
    private val get: Result<OryFlow>,
    private val create: Result<OryFlow>,
) : OryLoginFlow, OryRegistrationFlow, OryVerificationFlow, OryRecoveryFlow, OrySettingsFlow {

    val calls = mutableListOf<String>()
    var loginOptions: OryLoginFlowOptions? = null

    override suspend fun createLoginFlow(options: OryLoginFlowOptions): OryFlow {
        loginOptions = options
        return created("login")
    }

    override suspend fun createRegistrationFlow(options: OryRegistrationFlowOptions): OryFlow = created("registration")

    override suspend fun createVerificationFlow(options: OryVerificationFlowOptions): OryFlow = created("verification")

    override suspend fun createRecoveryFlow(options: OryRecoveryFlowOptions): OryFlow = created("recovery")

    override suspend fun createSettingsFlow(options: OrySettingsFlowOptions): OryFlow = created("settings")

    override suspend fun getLoginFlow(id: String): OryFlow = fetched("login", id)

    override suspend fun getRegistrationFlow(id: String): OryFlow = fetched("registration", id)

    override suspend fun getVerificationFlow(id: String): OryFlow = fetched("verification", id)

    override suspend fun getRecoveryFlow(id: String): OryFlow = fetched("recovery", id)

    override suspend fun getSettingsFlow(id: String): OryFlow = fetched("settings", id)

    override suspend fun submitLoginFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryLoginResult> = OryFlowResult.Pending(flow)

    override suspend fun submitRegistrationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRegistrationResult> = OryFlowResult.Pending(flow)

    override suspend fun submitVerificationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryVerificationResult> = OryFlowResult.Pending(flow)

    override suspend fun submitRecoveryFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRecoveryResult> = OryFlowResult.Pending(flow)

    override suspend fun submitSettingsFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OrySettingsResult> = OryFlowResult.Pending(flow)

    private fun created(kind: String): OryFlow {
        calls += "create $kind"
        return create.getOrThrow()
    }

    private fun fetched(kind: String, id: String): OryFlow {
        calls += "get $kind $id"
        return get.getOrThrow()
    }
}
