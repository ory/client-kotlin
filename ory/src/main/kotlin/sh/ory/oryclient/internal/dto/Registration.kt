package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class SuccessfulNativeRegistration(
    val identity: Identity? = null,
    val session: Session? = null,
    @SerialName("session_token") val sessionToken: String? = null,
    @SerialName("continue_with") val continueWith: List<ContinueWith>? = null,
)
