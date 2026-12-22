package sh.ory.oryclient

import java.time.Instant
import java.util.Objects

/**
 * An Ory session as reported by the server. Never persisted by the SDK — only
 * the session token is stored, and every [OryClient.currentSession] call is a
 * fresh server check.
 */
public class OrySession(
    public val id: String,
    public val isActive: Boolean,
    public val expiresAt: Instant?,
    public val authenticatedAt: Instant?,
    public val authenticatorAssuranceLevel: OryAuthenticatorAssuranceLevel,
    public val identity: OryIdentity?,
) {
    override fun equals(other: Any?): Boolean =
        other is OrySession &&
            id == other.id &&
            isActive == other.isActive &&
            expiresAt == other.expiresAt &&
            authenticatedAt == other.authenticatedAt &&
            authenticatorAssuranceLevel == other.authenticatorAssuranceLevel &&
            identity == other.identity

    override fun hashCode(): Int =
        Objects.hash(id, isActive, expiresAt, authenticatedAt, authenticatorAssuranceLevel, identity)

    override fun toString(): String =
        "OrySession(id=$id, isActive=$isActive, expiresAt=$expiresAt, " +
            "authenticatedAt=$authenticatedAt, " +
            "authenticatorAssuranceLevel=$authenticatorAssuranceLevel, identity=$identity)"
}

/**
 * Authenticator assurance level. Declaration order defines comparison rank,
 * so `session.authenticatorAssuranceLevel < AAL2` reads naturally; [UNKNOWN]
 * (a level this SDK version does not know) ranks below every known level.
 *
 * Unlike the other server values, this is a closed enum: Ory's `aal0` (no
 * authentication) plus the NIST SP 800-63B levels `aal1` to `aal3` are unlikely
 * to grow, and an unknown level ranking lowest makes step-up checks fail closed.
 */
public enum class OryAuthenticatorAssuranceLevel {
    UNKNOWN,
    AAL0,
    AAL1,
    AAL2,
    AAL3,
    ;

    internal val wireValue: String
        get() = name.lowercase()

    internal companion object {
        fun parse(wire: String?): OryAuthenticatorAssuranceLevel = when (wire) {
            "aal0" -> AAL0
            "aal1" -> AAL1
            "aal2" -> AAL2
            "aal3" -> AAL3
            else -> UNKNOWN
        }
    }
}

/** The result of a successful authentication: the session that is now active. */
public class OryAuthenticatedSession(
    public val session: OrySession,
) {
    override fun equals(other: Any?): Boolean =
        other is OryAuthenticatedSession &&
            session == other.session

    override fun hashCode(): Int = Objects.hash(session)

    override fun toString(): String = "OryAuthenticatedSession(session=$session)"
}

/**
 * The identity behind a session. [traitsJson] is the raw JSON of the
 * customer-defined identity schema traits; decode it with the JSON library of
 * your choice into your own type.
 */
public class OryIdentity(
    public val id: String,
    public val schemaId: String,
    public val traitsJson: String = "{}",
) {
    override fun equals(other: Any?): Boolean =
        other is OryIdentity &&
            id == other.id &&
            schemaId == other.schemaId &&
            traitsJson == other.traitsJson

    override fun hashCode(): Int = Objects.hash(id, schemaId, traitsJson)

    override fun toString(): String = "OryIdentity(id=$id, schemaId=$schemaId)"
}
