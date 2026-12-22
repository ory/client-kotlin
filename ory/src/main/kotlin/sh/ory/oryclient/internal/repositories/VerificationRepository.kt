package sh.ory.oryclient.internal.repositories

import okhttp3.HttpUrl
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.internal.dto.VerificationFlow
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface VerificationRepository {
    suspend fun createVerificationFlow(): OryFlow

    suspend fun getVerificationFlow(id: String): OryFlow

    suspend fun submitVerification(
        url: HttpUrl,
        fields: Map<String, String>,
    ): VerificationSubmissionOutcome
}

/**
 * Verification is state-driven: the server returns the flow at each step, and
 * completion is signaled by its state (`passed_challenge`) rather than an HTTP
 * status.
 */
internal sealed interface VerificationSubmissionOutcome {
    data object Completed : VerificationSubmissionOutcome
    data class Pending(val flow: OryFlow) : VerificationSubmissionOutcome
}

internal class LiveVerificationRepository(
    private val gateway: FrontendGateway,
) : VerificationRepository {

    override suspend fun createVerificationFlow(): OryFlow {
        val response = gateway.send(FrontendRequests.createVerificationFlow())
        return FlowMapper.verification(gateway.decoded(response))
    }

    override suspend fun getVerificationFlow(id: String): OryFlow {
        val response = gateway.send(FrontendRequests.getVerificationFlow(id))
        return FlowMapper.verification(gateway.decoded(response))
    }

    override suspend fun submitVerification(
        url: HttpUrl,
        fields: Map<String, String>,
    ): VerificationSubmissionOutcome {
        val response = gateway.send(FrontendRequests.submitVerification(url, fields))
        return when {
            // Both a 2xx and a 400 carry the flow; completion is read from its state.
            response.isSuccessful || response.status == 400 -> {
                val dto = gateway.decodedFlow(response, VerificationFlow.serializer())
                if (dto.state == PASSED_CHALLENGE) {
                    VerificationSubmissionOutcome.Completed
                } else {
                    val flow = FlowMapper.verification(dto)
                    VerificationSubmissionOutcome.Pending(if (response.status == 400) gateway.rejectingCaptcha(flow) else flow)
                }
            }

            else -> throw gateway.error(response)
        }
    }

    private companion object {
        const val PASSED_CHALLENGE = "passed_challenge"
    }
}
