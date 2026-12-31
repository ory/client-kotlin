package sh.ory.oryclient

import java.util.Objects

/**
 * The result of a completed verification.
 *
 * Verification confirms an address (email or phone); it returns no session or
 * identity, so this is a marker that the flow reached its verified state.
 */
public class OryVerificationResult {
    override fun equals(other: Any?): Boolean = other is OryVerificationResult

    override fun hashCode(): Int = OryVerificationResult::class.hashCode()

    override fun toString(): String = "OryVerificationResult()"
}

/**
 * A pending verification the user should be sent to, surfaced by registration
 * when the project requires verification before sign-in.
 *
 * Render it by fetching the flow with [OryClient.getVerificationFlow], then
 * submit as usual.
 *
 * `toString` leaves out [address], as a guard against logging it by mistake. The
 * property still returns it.
 */
public class OryVerificationHandle(
    /** The id of the verification flow already created for the new identity. */
    public val flowId: String,
    /** The address (email or phone) being verified. */
    public val address: String,
) {
    override fun equals(other: Any?): Boolean =
        other is OryVerificationHandle &&
            flowId == other.flowId &&
            address == other.address

    override fun hashCode(): Int = Objects.hash(flowId, address)

    override fun toString(): String = "OryVerificationHandle(flowId=$flowId)"
}
