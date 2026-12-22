package sh.ory.oryclient.internal

import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow

/**
 * The flow that continues an expired one: the replacement the server named, or a new flow when it
 * named none, the replacement is gone, or [keepsOptions] rejects it.
 *
 * A failure that a new flow would hit as well, such as no connection, a rate limit or a server
 * outage, is thrown without a second request.
 */
internal suspend fun successorOfExpiredFlow(
    replacementFlowId: String?,
    get: suspend (String) -> OryFlow,
    create: suspend () -> OryFlow,
    keepsOptions: (OryFlow) -> Boolean = { true },
): OryFlow {
    val replacement = replacementFlowId?.let { id ->
        try {
            get(id)
        } catch (_: OryClientException.FlowExpired) {
            null
        } catch (e: OryClientException.Server) {
            if (e.status !in 400..499) throw e
            null
        }
    }
    return replacement?.takeIf(keepsOptions) ?: create()
}
