package sh.ory.oryclient.internal.repositories

import okhttp3.HttpUrl
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.internal.dto.LoginFlow
import sh.ory.oryclient.internal.mappers.ContinuationMapper
import sh.ory.oryclient.internal.mappers.FlowContinuation
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.mappers.SessionMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface LoginRepository {
    suspend fun createLoginFlow(
        refresh: Boolean = false,
        aal: OryAuthenticatorAssuranceLevel? = null,
        sessionToken: String? = null,
    ): OryFlow

    suspend fun getLoginFlow(id: String): OryFlow

    suspend fun submitLogin(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): LoginSubmissionOutcome
}

internal sealed interface LoginSubmissionOutcome {
    data class Success(
        val session: OrySession,
        val token: String?,
        val continuation: FlowContinuation = FlowContinuation(),
    ) : LoginSubmissionOutcome
    data class Pending(val flow: OryFlow) : LoginSubmissionOutcome
}

internal class LiveLoginRepository(
    private val gateway: FrontendGateway,
) : LoginRepository {

    override suspend fun createLoginFlow(
        refresh: Boolean,
        aal: OryAuthenticatorAssuranceLevel?,
        sessionToken: String?,
    ): OryFlow {
        val response = gateway.send(FrontendRequests.createLoginFlow(refresh, aal, sessionToken))
        return FlowMapper.login(gateway.decoded(response))
    }

    override suspend fun getLoginFlow(id: String): OryFlow {
        val response = gateway.send(FrontendRequests.getLoginFlow(id))
        return FlowMapper.login(gateway.decoded(response))
    }

    override suspend fun submitLogin(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): LoginSubmissionOutcome {
        val response = gateway.send(FrontendRequests.submitLogin(url, fields, sessionToken))
        return when {
            response.isSuccessful -> {
                val dto = response.success()
                LoginSubmissionOutcome.Success(
                    session = SessionMapper.map(dto.session),
                    token = dto.sessionToken,
                    continuation = ContinuationMapper.map(dto.continueWith),
                )
            }

            // Ory answers an invalid submission with 400 + the flow to
            // re-render: a control path, not an error.
            response.status == 400 -> {
                val flow = FlowMapper.login(gateway.decodedFlow(response, LoginFlow.serializer()))
                LoginSubmissionOutcome.Pending(gateway.rejectingCaptcha(flow))
            }

            else -> throw gateway.error(response)
        }
    }
}
