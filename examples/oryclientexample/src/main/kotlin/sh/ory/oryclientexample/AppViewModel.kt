package sh.ory.oryclientexample

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryAuthenticationState
import sh.ory.oryclient.OryClientApi
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryPendingStep
import sh.ory.oryclient.OrySession

/** Top-level auth state the whole app routes on. */
sealed interface AppUiState {
    data object Loading : AppUiState
    data object SignedOut : AppUiState

    /** The session is valid but the project wants a second factor before it is usable. */
    data object NeedsSecondFactor : AppUiState
    data class SignedIn(val session: OrySession) : AppUiState
}

/**
 * Owns the app's session lifecycle. It follows the client's authentication state for as long as
 * it lives, and routes between the sign-in journey and the signed-in screens.
 */
class AppViewModel(
    private val client: OryClientApi,
) : ViewModel() {

    private val _state = MutableStateFlow<AppUiState>(AppUiState.Loading)
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private var hasRoutedLaunch = false

    init {
        viewModelScope.launch {
            client.authenticationState.collect(::handle)
        }
    }

    /**
     * Routes on one authentication state.
     *
     * `SignedOut` always returns to the sign-in journey, wherever the token was cleared: a sign-out,
     * or a `currentSession()` call that found the session revoked.
     *
     * `SignedIn` only decides the first screen on launch. While a journey runs, the token is stored
     * before the journey ends (recovery stores it before the new password is set), so the journey
     * itself reports when it is done through [onSignedIn] or [evaluateSession].
     */
    private suspend fun handle(authenticationState: OryAuthenticationState) {
        val isLaunch = !hasRoutedLaunch
        hasRoutedLaunch = true
        when (authenticationState) {
            OryAuthenticationState.SignedOut -> _state.value = AppUiState.SignedOut
            is OryAuthenticationState.SignedIn -> if (isLaunch) evaluate()
        }
    }

    /**
     * Called by a journey that stored a token without handing over a session the app shows:
     * recovery, or a verification after a registration that signed in. Asks the server what the
     * session is worth, including any second-factor requirement.
     */
    fun evaluateSession() {
        viewModelScope.launch { evaluate() }
    }

    /**
     * Called by a sign-in journey once it produces a session. The sign-in already told the client
     * whether the project wants a second factor, so the app routes on the client's state without
     * asking the server again.
     */
    fun onSignedIn(session: OrySession) {
        viewModelScope.launch {
            val signedIn = client.currentAuthenticationState() as? OryAuthenticationState.SignedIn ?: return@launch
            _state.value = when (signedIn.pendingStep) {
                OryPendingStep.SecondFactor -> AppUiState.NeedsSecondFactor
                // This example has no enrollment screen; the user adds a second factor in settings.
                else -> AppUiState.SignedIn(session)
            }
        }
    }

    /** Called once the second-factor login upgrades the session to AAL2. */
    fun onSecondFactorCompleted(session: OrySession) {
        _state.value = AppUiState.SignedIn(session)
    }

    /**
     * Re-checks the current session with the server without flashing the loading state, so the
     * signed-in screen can show an inline spinner. A session that is gone sends the user to
     * sign-in; a network or server failure says nothing about the session, so the user stays in.
     */
    fun refresh() {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                routeWhileSignedIn(AppUiState.SignedIn(client.currentSession()))
            } catch (_: OryClientException.SecondFactorRequired) {
                routeWhileSignedIn(AppUiState.NeedsSecondFactor)
            } catch (_: OryClientException.SessionExpired) {
                // The client clears the rejected token, which signs out through the authentication
                // state. Route here too, so a token the storage failed to delete cannot keep the user in.
                _state.value = AppUiState.SignedOut
            } catch (_: OryClientException) {
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /**
     * Revokes the session. `logout()` clears the local token even when the server call fails, so
     * the authentication state returns the app to the sign-in journey and the example ignores that
     * error. When the token itself could not be cleared, the app still leaves the signed-in screens.
     */
    fun signOut() {
        viewModelScope.launch {
            try {
                client.logout()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: OryClientException.Storage) {
                _state.value = AppUiState.SignedOut
            } catch (_: OryClientException) {
            }
        }
    }

    /**
     * `SecondFactorRequired` means the token is valid but the project wants a second factor, so
     * the app routes to step-up instead of to sign-in.
     */
    private suspend fun evaluate() {
        _state.value = AppUiState.Loading
        try {
            routeWhileSignedIn(AppUiState.SignedIn(client.currentSession()))
        } catch (_: OryClientException.SecondFactorRequired) {
            routeWhileSignedIn(AppUiState.NeedsSecondFactor)
        } catch (_: OryClientException) {
            _state.value = AppUiState.SignedOut
        }
    }

    /** Routes into a signed-in screen, or to sign-in when a sign-out cleared the token while the server answered. */
    private suspend fun routeWhileSignedIn(state: AppUiState) {
        val signedIn = client.currentAuthenticationState() is OryAuthenticationState.SignedIn
        _state.value = if (signedIn) state else AppUiState.SignedOut
    }
}
