package sh.ory.oryclient.internal.mappers

import kotlinx.serialization.json.JsonObject
import sh.ory.oryclient.OryErrorId
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.internal.dto.ErrorDetailsBody
import sh.ory.oryclient.internal.dto.FlowErrorBody
import sh.ory.oryclient.internal.dto.GenericErrorBody
import sh.ory.oryclient.internal.network.OryJson

internal data class OryErrorEnvelope(
    val id: OryErrorId?,
    val messages: List<OryUiMessage>,
    val useFlowId: String?,
    val continuation: FlowContinuation = FlowContinuation(),
) {
    companion object {
        val EMPTY = OryErrorEnvelope(id = null, messages = emptyList(), useFlowId = null)
    }
}

internal object ErrorMapper {

    /**
     * Whether [body] is Ory's generic error (`{"error": {...}}`) rather than a flow. A
     * flow submit answers a 400 with either.
     */
    fun isGenericError(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val element = runCatching { OryJson.parseToJsonElement(body) }.getOrNull()
        return (element as? JsonObject)?.get("error") is JsonObject
    }

    /** The `error.reason` of a generic error body, or `null`. */
    fun reason(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return runCatching { OryJson.decodeFromString(GenericErrorBody.serializer(), body) }.getOrNull()?.error?.reason
    }

    fun envelope(body: String?): OryErrorEnvelope {
        if (body.isNullOrBlank()) return OryErrorEnvelope.EMPTY

        val flow = runCatching { OryJson.decodeFromString(FlowErrorBody.serializer(), body) }.getOrNull()
        if (flow != null) {
            return OryErrorEnvelope(
                id = null,
                messages = flow.ui.messages.map(MessageMapper::map),
                useFlowId = null,
            )
        }

        val generic = runCatching { OryJson.decodeFromString(GenericErrorBody.serializer(), body) }.getOrNull()
        if (generic != null) {
            // A generic body has no numeric message id; the string id lives in
            // the envelope's id.
            val message = generic.error?.message?.let {
                OryUiMessage(id = OryUiMessageId(0), text = it, kind = OryUiMessage.Kind.Error)
            }
            return OryErrorEnvelope(
                id = generic.error?.id?.let(::OryErrorId),
                messages = listOfNotNull(message),
                useFlowId = generic.useFlowId,
                continuation = continuation(body),
            )
        }

        return OryErrorEnvelope.EMPTY
    }

    private fun continuation(body: String): FlowContinuation =
        runCatching { OryJson.decodeFromString(ErrorDetailsBody.serializer(), body) }.getOrNull()
            ?.error?.details?.continueWith
            ?.let(ContinuationMapper::map)
            ?: FlowContinuation()
}
