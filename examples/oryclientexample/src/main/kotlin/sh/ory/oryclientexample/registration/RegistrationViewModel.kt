package sh.ory.oryclientexample.registration

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryFormValues
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryRegistrationFlow
import sh.ory.oryclient.OryRegistrationResult
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.ui.refusingCaptcha
import sh.ory.oryclientexample.ui.userMessage

sealed interface RegistrationUiState {
    data object Loading : RegistrationUiState
    data class Form(val flow: OryFlow) : RegistrationUiState
    data class Failed(val message: String) : RegistrationUiState
}

/** Where the journey goes after a registration that did not sign the user in. */
sealed interface RegistrationNext {
    /**
     * The project asks the user to verify the address. [signedIn] is `true` when
     * registration also signed the user in, so the app opens after verification.
     */
    data class Verify(val handle: OryVerificationHandle, val signedIn: Boolean = false) : RegistrationNext

    /** The account exists, but the user still has to sign in. */
    data object SignIn : RegistrationNext
}

/**
 * Drives one native registration flow. Like login, the screen is fully
 * server-driven: inputs come from [OryFlow.nodes], buttons from
 * [OryFlow.actions]. The success branch depends on the project's settings: a
 * session (sign-in after registration) goes to [onSignedIn]; a verification
 * hand-off or a plain new account is published as [next] for the screen to
 * navigate to. The view model outlives a configuration change, so it never holds
 * the navigation back stack itself.
 */
class RegistrationViewModel(
    private val client: OryRegistrationFlow,
    private val onSignedIn: (OrySession) -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow<RegistrationUiState>(RegistrationUiState.Loading)
    val state: StateFlow<RegistrationUiState> = _state.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _submitError = MutableStateFlow<String?>(null)
    val submitError: StateFlow<String?> = _submitError.asStateFlow()

    private val _next = MutableStateFlow<RegistrationNext?>(null)

    /** The step to navigate to after a registration; clear it with [nextHandled]. */
    val next: StateFlow<RegistrationNext?> = _next.asStateFlow()

    /** The user's entries for the current flow; observed by Compose. */
    var formValues: OryFormValues by mutableStateOf(OryFormValues())
        private set

    init {
        start()
    }

    /** Loads a fresh registration flow; also the "Try again" action. */
    fun start() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        _state.value = RegistrationUiState.Loading
        _submitError.value = null
        _state.value = try {
            RegistrationUiState.Form(client.createRegistrationFlow().refusingCaptcha().also(::seedValues))
        } catch (e: OryClientException) {
            RegistrationUiState.Failed(e.userMessage())
        }
    }

    fun setValue(field: OryInputField, value: String) {
        formValues = formValues.with(field, value)
    }

    fun submit(action: OryInputField) {
        val current = _state.value
        if (current !is RegistrationUiState.Form || _isSubmitting.value) return

        viewModelScope.launch {
            _isSubmitting.value = true
            _submitError.value = null
            try {
                when (val result = client.submitRegistrationFlow(current.flow, formValues, action)) {
                    is OryFlowResult.Success -> route(result.value)
                    is OryFlowResult.Pending -> apply(result.flow)
                }
            } catch (e: OryClientException.FlowExpired) {
                continueAfter(e)
            } catch (e: OryClientException) {
                _submitError.value = e.userMessage()
            } finally {
                _isSubmitting.value = false
            }
        }
    }

    /**
     * Routes a successful registration. A verification always comes first, also
     * when the user is already signed in: a project that requires a verified
     * address would reject the next sign-in otherwise. Then a session opens the
     * app; without one the user still has to sign in.
     */
    private fun route(result: OryRegistrationResult) {
        val session = result.session
        val verification = result.verification
        when {
            verification != null -> _next.value = RegistrationNext.Verify(verification, signedIn = session != null)
            session != null -> onSignedIn(session.session)
            else -> _next.value = RegistrationNext.SignIn
        }
    }

    /** Called by the screen once it navigated to [next]. */
    fun nextHandled() {
        _next.value = null
    }

    /**
     * The user took too long. The client returns the flow to continue with: the
     * replacement the server prepared, or a new one. The entries the user typed stay.
     */
    private suspend fun continueAfter(expired: OryClientException.FlowExpired) {
        try {
            val flow = client.continueExpiredRegistrationFlow(expired.replacementFlowId).refusingCaptcha()
            apply(flow)
            // The server's replacement says what happened; a new flow does not.
            if (flow.id != expired.replacementFlowId) _submitError.value = expired.userMessage()
        } catch (e: OryClientException.CaptchaRequired) {
            // No submit of this form can succeed, so the form goes away.
            _state.value = RegistrationUiState.Failed(e.userMessage())
        } catch (e: OryClientException) {
            _submitError.value = e.userMessage()
        }
    }

    private fun apply(flow: OryFlow) {
        _submitError.value = null
        formValues = flow.makeValues(keeping = formValues)
        _state.value = RegistrationUiState.Form(flow)
    }

    private fun seedValues(flow: OryFlow) {
        formValues = flow.makeValues()
    }
}
