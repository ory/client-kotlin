package sh.ory.oryclientexample

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import sh.ory.oryclientexample.support.FakeOryClient

class JourneyStartTest {

    private val signedIn = AppUiState.SignedIn(FakeOryClient.session())

    @Test
    fun `a new journey starts from its first screen`() {
        assertEquals(Screen.Welcome, journeyStart(AppUiState.SignedOut, listOf(Screen.Home, Screen.Settings)))
        assertEquals(Screen.Home, journeyStart(signedIn, listOf(Screen.Welcome, Screen.Login)))
    }

    @Test
    fun `screens of the current journey stay`() {
        assertNull(journeyStart(signedIn, listOf(Screen.Home, Screen.Settings)))
        assertNull(journeyStart(AppUiState.Loading, listOf(Screen.Welcome, Screen.Registration)))
    }

    @Test
    fun `a verification of a registration that signed in stays when the app reopens signed in`() {
        // Given the stack restored after process death, with the stored token resolving to a session
        val restored = listOf(Screen.Welcome, Screen.Registration, Screen.Verification("verify-1", "a@b.c", signedIn = true))

        assertNull(journeyStart(signedIn, restored))
    }

    @Test
    fun `a verification before sign-in does not keep a signed-in user out of the app`() {
        val stack = listOf(Screen.Welcome, Screen.Login, Screen.Verification("verify-1", "a@b.c", signedIn = false))

        assertEquals(Screen.Home, journeyStart(signedIn, stack))
    }
}
