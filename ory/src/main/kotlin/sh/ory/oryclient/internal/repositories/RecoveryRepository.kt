package sh.ory.oryclient.internal.repositories

import okhttp3.HttpUrl
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.internal.dto.RecoveryFlow
import sh.ory.oryclient.internal.mappers.ContinuationMapper
import sh.ory.oryclient.internal.mappers.ErrorMapper
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface RecoveryRepository {
    suspend fun createRecoveryFlow(): OryFlow

    suspend fun getRecoveryFlow(id: String): OryFlow

    suspend fun submitRecovery(
        url: HttpUrl,
        fields: Map<String, String>,
    ): RecoverySubmissionOutcome
}

internal sealed interface RecoverySubmissionOutcome {
    /**
     * The user proved access. [token] is the privileged session the server
     * issued; [settingsFlowId] is the settings flow for choosing a new password,
     * absent when the project skips that step.
     */
    data class Completed(val token: String, val settingsFlowId: String?) : RecoverySubmissionOutcome

    data class Pending(val flow: OryFlow) : RecoverySubmissionOutcome
}

internal class LiveRecoveryRepository(
    private val gateway: FrontendGateway,
) : RecoveryRepository {

    override suspend fun createRecoveryFlow(): OryFlow {
        val response = gateway.send(FrontendRequests.createRecoveryFlow())
        return FlowMapper.recovery(gateway.decoded(response))
    }

    override suspend fun getRecoveryFlow(id: String): OryFlow {
        val response = gateway.send(FrontendRequests.getRecoveryFlow(id))
        return FlowMapper.recovery(gateway.decoded(response))
    }

    override suspend fun submitRecovery(
        url: HttpUrl,
        fields: Map<String, String>,
    ): RecoverySubmissionOutcome {
        val response = gateway.send(FrontendRequests.submitRecovery(url, fields))
        // A submission the flow can no longer take, such as a repeated one or one over the code
        // submission limit, names a new recovery flow that carries the reason.
        if (!response.isSuccessful && response.status != 410) {
            ErrorMapper.envelope(response.body).continuation.recoveryFlowId?.let {
                return RecoverySubmissionOutcome.Pending(getRecoveryFlow(it))
            }
        }
        return when {
            response.isSuccessful || response.status == 400 -> {
                val dto = gateway.decodedFlow(response, RecoveryFlow.serializer())
                val continuation = ContinuationMapper.map(dto.continueWith)
                val token = continuation.sessionToken
                // A completed flow that is submitted again can keep its state and report an error in
                // its messages; only the submission that completes it carries a session token.
                if (dto.state == PASSED_CHALLENGE && token != null) {
                    RecoverySubmissionOutcome.Completed(
                        token = token,
                        settingsFlowId = continuation.settings?.flowId,
                    )
                } else {
                    val flow = FlowMapper.recovery(dto)
                    RecoverySubmissionOutcome.Pending(if (response.status == 400) gateway.rejectingCaptcha(flow) else flow)
                }
            }

            else -> throw gateway.error(response)
        }
    }

    private companion object {
        const val PASSED_CHALLENGE = "passed_challenge"
    }
}
