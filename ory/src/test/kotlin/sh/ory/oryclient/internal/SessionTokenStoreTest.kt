package sh.ory.oryclient.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.InMemorySessionStorage
import sh.ory.oryclient.OryAuthenticationState
import sh.ory.oryclient.OryAuthenticationState.SignedIn
import sh.ory.oryclient.OryAuthenticationState.SignedOut
import sh.ory.oryclient.OryPendingStep
import sh.ory.oryclient.OrySessionStorage
import sh.ory.oryclient.OrySettingsHandle

@OptIn(ExperimentalCoroutinesApi::class)
class SessionTokenStoreTest {

    private val storage = InMemorySessionStorage()
    private val tokens = SessionTokenStore(storage)

    @Test
    fun `replace stores the new token while the old one is still stored`() = runTest {
        storage.store("aal1-token")

        assertTrue(tokens.replaceWithCompleteSession("aal1-token", "aal2-token"))

        assertEquals("aal2-token", storage.sessionToken())
    }

    @Test
    fun `replace stores nothing after another sign-in`() = runTest {
        storage.store("other-token")

        assertFalse(tokens.replaceWithCompleteSession("aal1-token", "aal2-token"))

        assertEquals("other-token", storage.sessionToken())
    }

    @Test
    fun `replace stores nothing after a logout`() = runTest {
        assertFalse(tokens.replaceWithCompleteSession("aal1-token", "aal2-token"))

        assertNull(storage.sessionToken())
    }

    @Test
    fun `the state is unknown until the stored token was read`() = runTest {
        storage.store("ory_st_1")

        assertNull(tokens.states.value)
        assertEquals(SignedIn(), tokens.loadedState())
    }

    @Test
    fun `the first state follows the stored token`() = runTest {
        assertEquals(SignedOut, tokens.loadedState())

        storage.store("ory_st_1")
        assertEquals(SignedIn(), SessionTokenStore(storage).loadedState())

        storage.store(" ")
        assertEquals(SignedOut, SessionTokenStore(storage).loadedState())
    }

    @Test
    fun `a storage read that fails counts as signed out until a later read succeeds`() = runTest {
        // Given a storage that is not available yet
        val flaky = FlakyStorage(storage)
        storage.store("ory_st_1")
        flaky.failing = true
        val tokens = SessionTokenStore(flaky)

        // Then the first state is signed out
        assertEquals(SignedOut, tokens.loadedState())

        // When the storage becomes available and the token is read
        flaky.failing = false
        tokens.token()

        // Then the state follows the stored token
        assertEquals(SignedIn(), tokens.states.value)
    }

    @Test
    fun `storing and clearing the token send signed in, then signed out`() = runTest {
        tokens.loadedState()
        val sent = collecting()

        tokens.store("ory_st_1")
        tokens.clear()

        assertEquals(listOf(SignedOut, SignedIn(), SignedOut), sent)
    }

    @Test
    fun `a token stored over another one sends nothing`() = runTest {
        tokens.store("ory_st_1")
        val sent = collecting()

        tokens.store("ory_st_2")
        assertTrue(tokens.replaceWithCompleteSession("ory_st_2", "ory_st_3"))

        assertEquals(listOf<OryAuthenticationState>(SignedIn()), sent)
    }

    @Test
    fun `a failed write leaves the state unchanged`() = runTest {
        val flaky = FlakyStorage(storage)
        val tokens = SessionTokenStore(flaky)
        tokens.loadedState()
        flaky.failing = true

        assertFailsWith<IllegalStateException> { tokens.store("ory_st_1") }

        assertEquals(SignedOut, tokens.states.value)

        flaky.failing = false
        tokens.store("ory_st_1")
        flaky.failing = true
        assertFailsWith<IllegalStateException> { tokens.clear() }

        assertEquals(SignedIn(), tokens.states.value)
    }

    @Test
    fun `clearing a token that was already replaced keeps the state`() = runTest {
        tokens.store("ory_st_new")

        tokens.clearIfStillStoring("ory_st_old")

        assertEquals(SignedIn(), tokens.states.value)
        assertEquals("ory_st_new", storage.sessionToken())
    }

    @Test
    fun `a pending step is recorded only for the token it was learned with`() = runTest {
        tokens.store("ory_st_1")

        tokens.setPendingStep(OryPendingStep.SecondFactor, ifStillStoring = "ory_st_other")
        assertEquals(SignedIn(), tokens.states.value)

        tokens.setPendingStep(OryPendingStep.SecondFactor, ifStillStoring = "ory_st_1")
        assertEquals(SignedIn(OryPendingStep.SecondFactor), tokens.states.value)
    }

    @Test
    fun `an enrollment without a handle keeps the handle already known`() = runTest {
        val settings = OrySettingsHandle("settings-1")
        tokens.store("ory_st_1", OryPendingStep.SecondFactorEnrollment(settings))

        tokens.setPendingStep(OryPendingStep.SecondFactorEnrollment(settings = null), ifStillStoring = "ory_st_1")

        assertEquals(SignedIn(OryPendingStep.SecondFactorEnrollment(settings)), tokens.states.value)
    }

    @Test
    fun `a read keeps the pending step of the stored token`() = runTest {
        tokens.store("ory_st_1", OryPendingStep.SecondFactor)

        tokens.token()

        assertEquals(SignedIn(OryPendingStep.SecondFactor), tokens.states.value)
    }

    @Test
    fun `a read that finds another token drops the pending step of the old one`() = runTest {
        // Given a second factor pending for the stored token
        tokens.store("ory_st_1", OryPendingStep.SecondFactor)

        // When another client sharing the storage signs in with a complete session
        storage.store("ory_st_2")
        tokens.token()

        // Then the step of the old token no longer applies
        assertEquals(SignedIn(), tokens.states.value)
    }

    @Test
    fun `a replacement with a complete session clears the pending step`() = runTest {
        tokens.store("aal1-token", OryPendingStep.SecondFactor)

        tokens.replaceWithCompleteSession("aal1-token", "aal2-token")

        assertEquals(SignedIn(), tokens.states.value)
    }

    @Test
    fun `the PIN lock survives a sign-out`() = runTest {
        tokens.store("ory_st_1")
        tokens.setDevicePinLocked(true)
        assertEquals(SignedIn(isDevicePinLocked = true), tokens.states.value)

        tokens.clear()
        assertEquals(SignedOut, tokens.states.value)

        tokens.store("ory_st_2")
        assertEquals(SignedIn(isDevicePinLocked = true), tokens.states.value)
    }

    /** Collects every state the store sends from now on, starting with the current one. */
    private fun kotlinx.coroutines.test.TestScope.collecting(): List<OryAuthenticationState> {
        val sent = mutableListOf<OryAuthenticationState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { tokens.states.filterNotNull().toList(sent) }
        return sent
    }

    private class FlakyStorage(private val storage: OrySessionStorage) : OrySessionStorage {
        var failing = false

        override suspend fun sessionToken(): String? = check(!failing) { "unavailable" }.let { storage.sessionToken() }

        override suspend fun store(sessionToken: String) {
            check(!failing) { "unavailable" }
            storage.store(sessionToken)
        }

        override suspend fun clear() {
            check(!failing) { "unavailable" }
            storage.clear()
        }
    }
}
