package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A verification flow. [state] drives completion rather than the HTTP status:
 * `choose_method` and `sent_email` are intermediate, `passed_challenge` means
 * the address was verified. Kept as a raw string so an unknown state decodes.
 */
@Serializable
internal data class VerificationFlow(
    val id: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val active: String? = null,
    val state: String? = null,
    val ui: UiContainer,
)
