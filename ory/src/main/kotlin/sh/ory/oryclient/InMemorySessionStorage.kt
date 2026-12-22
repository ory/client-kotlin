package sh.ory.oryclient

import java.util.concurrent.atomic.AtomicReference

/**
 * Non-persistent [OrySessionStorage] for tests and previews. The session is
 * gone when the process dies.
 */
public class InMemorySessionStorage(
    initialToken: String? = null,
) : OrySessionStorage {

    private val token = AtomicReference(initialToken)

    override suspend fun sessionToken(): String? = token.get()

    override suspend fun store(sessionToken: String) {
        token.set(sessionToken)
    }

    override suspend fun clear() {
        token.set(null)
    }
}
