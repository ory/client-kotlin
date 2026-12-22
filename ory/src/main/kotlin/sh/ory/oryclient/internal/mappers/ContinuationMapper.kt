package sh.ory.oryclient.internal.mappers

import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.internal.dto.ContinueWith

/** The next steps a native flow response names in its `continue_with` items. */
internal data class FlowContinuation(
    val sessionToken: String? = null,
    val verification: OryVerificationHandle? = null,
    val settings: OrySettingsHandle? = null,
    val recoveryFlowId: String? = null,
)

internal object ContinuationMapper {

    /**
     * Reads the first item of each kind and skips the actions this version does not act on. Kratos
     * sends `null` instead of an empty list.
     */
    fun map(items: List<ContinueWith>?): FlowContinuation =
        items.orEmpty().fold(FlowContinuation()) { continuation, item ->
            when (item) {
                is ContinueWith.SetOrySessionToken ->
                    continuation.copy(sessionToken = continuation.sessionToken ?: item.orySessionToken)
                is ContinueWith.Verification -> continuation.copy(
                    verification = continuation.verification
                        ?: OryVerificationHandle(flowId = item.flow.id, address = item.flow.verifiableAddress),
                )
                is ContinueWith.SettingsUi ->
                    continuation.copy(settings = continuation.settings ?: OrySettingsHandle(item.flow.id))
                is ContinueWith.RecoveryUi ->
                    continuation.copy(recoveryFlowId = continuation.recoveryFlowId ?: item.flow.id)
                is ContinueWith.PinEntryUi, ContinueWith.Other -> continuation
            }
        }
}
