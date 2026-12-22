package sh.ory.oryclient.internal.repositories

import okhttp3.HttpUrl
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryIdentity
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.dto.RegistrationFlow
import sh.ory.oryclient.internal.mappers.ContinuationMapper
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.mappers.IdentityMapper
import sh.ory.oryclient.internal.mappers.SessionMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface RegistrationRepository {
    suspend fun createRegistrationFlow(): OryFlow

    suspend fun getRegistrationFlow(id: String): OryFlow

    suspend fun submitRegistration(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): RegistrationSubmissionOutcome
}

internal sealed interface RegistrationSubmissionOutcome {
    /**
     * The identity was created. [session]/[token] are present only when the
     * project signs the user in after registration; [verification] is present
     * when the project requires verification instead.
     */
    data class Success(
        val identity: OryIdentity,
        val session: OrySession?,
        val token: String?,
        val verification: OryVerificationHandle?,
    ) : RegistrationSubmissionOutcome

    data class Pending(val flow: OryFlow) : RegistrationSubmissionOutcome
}

internal class LiveRegistrationRepository(
    private val gateway: FrontendGateway,
) : RegistrationRepository {

    override suspend fun createRegistrationFlow(): OryFlow {
        val response = gateway.send(FrontendRequests.createRegistrationFlow())
        return FlowMapper.registration(gateway.decoded(response))
    }

    override suspend fun getRegistrationFlow(id: String): OryFlow {
        val response = gateway.send(FrontendRequests.getRegistrationFlow(id))
        return FlowMapper.registration(gateway.decoded(response))
    }

    override suspend fun submitRegistration(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String?,
    ): RegistrationSubmissionOutcome {
        val response = gateway.send(FrontendRequests.submitRegistration(url, fields, sessionToken))
        return when {
            response.isSuccessful -> {
                val dto = response.success()
                val identity = dto.identity ?: dto.session?.identity
                    ?: throw OryClientException.UnexpectedResponse(
                        IllegalStateException("The registration response did not include the created identity."),
                    )
                RegistrationSubmissionOutcome.Success(
                    identity = IdentityMapper.map(identity),
                    session = dto.session?.let(SessionMapper::map),
                    token = dto.sessionToken,
                    verification = ContinuationMapper.map(dto.continueWith).verification,
                )
            }

            // Ory answers an invalid submission with 400 + the flow to
            // re-render: a control path, not an error.
            response.status == 400 -> {
                val flow = FlowMapper.registration(gateway.decodedFlow(response, RegistrationFlow.serializer()))
                RegistrationSubmissionOutcome.Pending(gateway.rejectingCaptcha(flow))
            }

            else -> throw gateway.error(response)
        }
    }
}
