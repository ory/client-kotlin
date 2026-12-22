package sh.ory.oryclient.internal.repositories

import okhttp3.HttpUrl
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryIdentity
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.dto.SettingsFlow
import sh.ory.oryclient.internal.mappers.ContinuationMapper
import sh.ory.oryclient.internal.mappers.FlowMapper
import sh.ory.oryclient.internal.mappers.IdentityMapper
import sh.ory.oryclient.internal.network.FrontendRequests

internal interface SettingsRepository {
    suspend fun createSettingsFlow(sessionToken: String): OryFlow

    suspend fun getSettingsFlow(id: String, sessionToken: String): OryFlow

    suspend fun submitSettings(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String,
    ): SettingsSubmissionOutcome
}

internal sealed interface SettingsSubmissionOutcome {
    /**
     * The change was saved. [verification] is present when the project asks the
     * user to verify a changed address next.
     */
    data class Completed(
        val identity: OryIdentity,
        val verification: OryVerificationHandle? = null,
    ) : SettingsSubmissionOutcome

    data class Pending(val flow: OryFlow) : SettingsSubmissionOutcome
}

internal class LiveSettingsRepository(
    private val gateway: FrontendGateway,
) : SettingsRepository {

    override suspend fun createSettingsFlow(sessionToken: String): OryFlow {
        val response = gateway.send(FrontendRequests.createSettingsFlow(sessionToken))
        return FlowMapper.settings(gateway.decoded(response))
    }

    override suspend fun getSettingsFlow(id: String, sessionToken: String): OryFlow {
        val response = gateway.send(FrontendRequests.getSettingsFlow(id, sessionToken))
        return FlowMapper.settings(gateway.decoded(response))
    }

    override suspend fun submitSettings(
        url: HttpUrl,
        fields: Map<String, String>,
        sessionToken: String,
    ): SettingsSubmissionOutcome {
        val response = gateway.send(FrontendRequests.submitSettings(url, fields, sessionToken))
        return when {
            response.isSuccessful -> {
                val dto = response.success()
                val verification = ContinuationMapper.map(dto.continueWith).verification
                // A flow keeps the success state after its first saved change, so only the success
                // message, which the server adds to the submit that saved, marks this one as saved.
                val saved = dto.state == SUCCESS && dto.ui.messages.any { it.id == UPDATE_SUCCESS_MESSAGE }
                if (verification != null || saved) {
                    SettingsSubmissionOutcome.Completed(IdentityMapper.map(dto.identity), verification)
                } else {
                    SettingsSubmissionOutcome.Pending(FlowMapper.settings(dto))
                }
            }

            response.status == 400 ->
                SettingsSubmissionOutcome.Pending(FlowMapper.settings(gateway.decodedFlow(response, SettingsFlow.serializer())))

            // A change that needs a fresher session maps to ReauthenticationRequired here.
            else -> throw gateway.error(response)
        }
    }

    private companion object {
        const val SUCCESS = "success"
        const val UPDATE_SUCCESS_MESSAGE = 1_050_001L
    }
}
