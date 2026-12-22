package sh.ory.oryclient.internal

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import sh.ory.oryclient.OryAuthenticationState
import sh.ory.oryclient.OryPendingStep
import sh.ory.oryclient.OrySessionStorage

/**
 * Runs reads and writes of stored session tokens one at a time, so a decision based on the token
 * a request was sent with cannot clear or overwrite a token that another call stored while the
 * request was in flight.
 *
 * The lock is shared by every client in the process, because two clients can share one stored
 * token: the same storage object, or two storages with the same names. It covers storage access
 * only, never a network call, so a call that runs while another one waits for the server can
 * still store its token.
 *
 * The store also owns this client's [OryAuthenticationState]. Every operation updates it while it
 * holds the lock, after storage succeeded, so collectors see changes in the order the token
 * changed.
 */
internal class SessionTokenStore(private val storage: OrySessionStorage) {

    /** Whether a token is stored and, when it is, the step the client knows that token still needs. */
    private sealed interface TokenState {
        data object Absent : TokenState
        class Present(val token: String, val pendingStep: OryPendingStep?) : TokenState
    }

    private val stateLock = Any()
    private var tokenState: TokenState? = null
    private var isDevicePinLocked = false
    private val _states = MutableStateFlow<OryAuthenticationState?>(null)

    /** The authentication state, `null` until the stored token was read once. */
    val states: StateFlow<OryAuthenticationState?> = _states.asStateFlow()

    suspend fun token(): String? = mutex.withLock {
        val token = storage.sessionToken()
        observeStoredToken(token)
        token
    }

    /** Stores [token] for a new session whose pending step is [pendingStep]. */
    suspend fun store(token: String, pendingStep: OryPendingStep? = null): Unit = mutex.withLock {
        storage.store(token)
        setTokenState(tokenState(token, pendingStep))
    }

    suspend fun clear(): Unit = mutex.withLock {
        storage.clear()
        setTokenState(TokenState.Absent)
    }

    /**
     * Stores [replacement] only while the stored token is still [current], and records that the
     * session has no pending step. Returns `false`, and stores nothing, when a logout or another
     * sign-in changed it in the meantime.
     */
    suspend fun replaceWithCompleteSession(current: String, replacement: String): Boolean = mutex.withLock {
        if (storage.sessionToken() != current) return@withLock false
        if (replacement != current) storage.store(replacement)
        setTokenState(TokenState.Present(replacement, pendingStep = null))
        true
    }

    /** Clears the stored token only while it is still [token]. */
    suspend fun clearIfStillStoring(token: String): Unit = mutex.withLock {
        if (storage.sessionToken() == token) {
            storage.clear()
            setTokenState(TokenState.Absent)
        }
    }

    /**
     * Records what the server said about the session of [token], while it is still the stored
     * token. A storage failure records nothing. An enrollment without a handle keeps the handle
     * already known for it.
     */
    suspend fun setPendingStep(pendingStep: OryPendingStep?, ifStillStoring: String) {
        try {
            mutex.withLock {
                if (storage.sessionToken() == ifStillStoring) updatePendingStep(ifStillStoring, pendingStep)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
    }

    fun setDevicePinLocked(locked: Boolean) {
        synchronized(stateLock) {
            isDevicePinLocked = locked
            publish()
        }
    }

    /**
     * The current state, reading the stored token on first use. A failed read counts as signed
     * out: every call that needs the token fails the same way.
     */
    suspend fun loadedState(): OryAuthenticationState {
        if (_states.value == null) {
            mutex.withLock {
                val token = try {
                    storage.sessionToken()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    null
                }
                synchronized(stateLock) {
                    if (tokenState == null) {
                        tokenState = tokenState(token, pendingStep = null)
                        publish()
                    }
                }
            }
        }
        return checkNotNull(_states.value)
    }

    /** A read keeps the pending step of the token it finds, when that token is already known. */
    private fun observeStoredToken(token: String?) {
        synchronized(stateLock) {
            val known = tokenState as? TokenState.Present
            if (known != null && known.token == token) return
            tokenState = tokenState(token, pendingStep = null)
            publish()
        }
    }

    private fun updatePendingStep(token: String, pendingStep: OryPendingStep?) {
        synchronized(stateLock) {
            val current = (tokenState as? TokenState.Present)?.takeIf { it.token == token }
            val known = (current?.pendingStep as? OryPendingStep.SecondFactorEnrollment)?.settings
            val step = if (pendingStep is OryPendingStep.SecondFactorEnrollment && pendingStep.settings == null && known != null) {
                OryPendingStep.SecondFactorEnrollment(known)
            } else {
                pendingStep
            }
            tokenState = TokenState.Present(token, step)
            publish()
        }
    }

    private fun setTokenState(new: TokenState) {
        synchronized(stateLock) {
            tokenState = new
            publish()
        }
    }

    /** Sends the current state. [MutableStateFlow] skips a value equal to the one it holds. */
    private fun publish() {
        _states.value = when (val token = tokenState) {
            null -> null
            TokenState.Absent -> OryAuthenticationState.SignedOut
            is TokenState.Present -> OryAuthenticationState.SignedIn(token.pendingStep, isDevicePinLocked)
        }
    }

    private fun tokenState(token: String?, pendingStep: OryPendingStep?): TokenState =
        if (token.isNullOrBlank()) TokenState.Absent else TokenState.Present(token, pendingStep)

    private companion object {
        val mutex = Mutex()
    }
}
