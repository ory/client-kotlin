package sh.ory.oryclient

/**
 * Persists the Ory session token — and nothing else. Implementations must be
 * safe to call from any coroutine context.
 *
 * A minor release may add a method without a default body, and your
 * implementation must then add it. The changelog lists it under "Breaking
 * changes".
 */
public interface OrySessionStorage {
    public suspend fun sessionToken(): String?
    public suspend fun store(sessionToken: String)
    public suspend fun clear()
}
