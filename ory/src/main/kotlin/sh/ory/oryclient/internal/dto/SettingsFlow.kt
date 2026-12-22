package sh.ory.oryclient.internal.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A settings flow for the signed-in [identity]. [state] is `show_form` while
 * editing and `success` once a submitted change was saved. Kept as a raw
 * string so an unknown state decodes.
 */
@Serializable
internal data class SettingsFlow(
    val id: String,
    @SerialName("expires_at") val expiresAt: String? = null,
    val active: String? = null,
    val state: String? = null,
    val identity: Identity,
    val ui: UiContainer,
    @SerialName("continue_with") val continueWith: List<ContinueWith>? = null,
)
