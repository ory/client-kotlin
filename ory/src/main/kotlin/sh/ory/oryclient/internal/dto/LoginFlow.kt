package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class LoginFlow(
    val id: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val active: String? = null,
    val state: String? = null,
    val refresh: Boolean? = null,
    @SerialName("requested_aal") val requestedAal: String? = null,
    val ui: UiContainer,
)
