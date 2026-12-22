package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A recovery flow. [state] drives completion rather than the HTTP status:
 * `choose_method` and `sent_email` are intermediate, `passed_challenge` means
 * the user proved access and [continueWith] carries the session token and the
 * settings hand-off. Kept as a raw string so an unknown state decodes.
 */
@Serializable
internal data class RecoveryFlow(
    val id: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val active: String? = null,
    val state: String? = null,
    val ui: UiContainer,
    @SerialName("continue_with") val continueWith: List<ContinueWith>? = null,
)
