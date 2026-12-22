package sh.ory.oryclient

import java.time.Instant
import java.util.Objects

/**
 * One backup code (lookup secret), read from a settings flow with
 * [OryFlow.lookupSecrets].
 *
 * Backup codes are a second factor for when the authenticator app is out of
 * reach. Each code works once. A used code has no [code] any more, only when it
 * was used:
 *
 * ```kotlin
 * for (secret in flow.lookupSecrets) {
 *     Text(secret.code ?: "used", textDecoration = if (secret.isUsed) LineThrough else None)
 * }
 * ```
 *
 * `toString` leaves out [code], so it does not reach logs.
 *
 * @property code The code to type at a second-factor sign-in, or `null` once it
 *   was used.
 * @property usedAt When the code was used, or `null` while it is unused or when
 *   the server does not say.
 */
public class OryLookupSecret private constructor(
    public val code: String?,
    public val usedAt: Instant?,
) {
    /** Creates an unused code. Provided for tests and previews. */
    public constructor(code: String) : this(code, null)

    /** Creates a used code. Provided for tests and previews. */
    public constructor(usedAt: Instant?) : this(null, usedAt)

    /** Whether the code was used and no longer signs in. */
    public val isUsed: Boolean
        get() = code == null

    override fun equals(other: Any?): Boolean =
        other is OryLookupSecret && code == other.code && usedAt == other.usedAt

    override fun hashCode(): Int = Objects.hash(code, usedAt)

    override fun toString(): String = "OryLookupSecret(isUsed=$isUsed)"
}
