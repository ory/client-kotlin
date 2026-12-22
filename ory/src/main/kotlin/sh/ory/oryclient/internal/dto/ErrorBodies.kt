package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A 4xx body that carries a flow UI with messages (validation-style errors). */
@Serializable
internal data class FlowErrorBody(
    val ui: Ui,
) {
    @Serializable
    data class Ui(
        val messages: List<UiText> = emptyList(),
    )
}

/** The generic Ory error envelope (`{"error": {...}, "use_flow_id": ...}`). */
@Serializable
internal data class GenericErrorBody(
    val error: Error? = null,
    @SerialName("use_flow_id") val useFlowId: String? = null,
) {
    @Serializable
    data class Error(
        val id: String? = null,
        val message: String? = null,
        val reason: String? = null,
    )
}

/**
 * The `error.details.continue_with` of a generic error body, such as the verification flow
 * of `session_verified_address_required`. Decoded apart from [GenericErrorBody], so an entry
 * the client cannot read never hides the error id.
 */
@Serializable
internal data class ErrorDetailsBody(
    val error: Error? = null,
) {
    @Serializable
    data class Error(
        val details: Details? = null,
    )

    @Serializable
    data class Details(
        @SerialName("continue_with") val continueWith: List<ContinueWith>? = null,
    )
}
