package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
internal data class Session(
    val id: String,
    val active: Boolean? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("authenticated_at") val authenticatedAt: String? = null,
    @SerialName("authenticator_assurance_level") val authenticatorAssuranceLevel: String? = null,
    val identity: Identity? = null,
)

@Serializable
internal data class Identity(
    val id: String,
    @SerialName("schema_id") val schemaId: String = "",
    val traits: JsonElement? = null,
)

@Serializable
internal data class SuccessfulNativeLogin(
    val session: Session,
    @SerialName("session_token") val sessionToken: String? = null,
    @SerialName("continue_with") val continueWith: List<ContinueWith>? = null,
)

@Serializable
internal data class PerformNativeLogoutBody(
    @SerialName("session_token") val sessionToken: String,
)
