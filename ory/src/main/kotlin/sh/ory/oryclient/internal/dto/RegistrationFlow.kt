package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class RegistrationFlow(
    val id: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val active: String? = null,
    val state: String? = null,
    val ui: UiContainer,
)
