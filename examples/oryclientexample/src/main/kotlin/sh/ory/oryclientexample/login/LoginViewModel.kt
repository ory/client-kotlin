package sh.ory.oryclientexample.login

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
import sh.ory.oryclient.OryLoginFlow
import sh.ory.oryclient.OryLoginFlowOptions
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.ui.refusingCaptcha
import sh.ory.oryclientexample.ui.userMessage

sealed interface LoginUiState {
    data object Loading : LoginUiState
    data class Form(val flow: OryFlow) : LoginUiState {
        /**
         * After a wrong identifier or password the server returns the flow with the
         * message `InvalidCredentials`. The screen then points the user at recovery.
         */
        val emphasizesForgotPassword: Boolean
            get() = flow.messages.any { it.id == OryUiMessageId.InvalidCredentials }
    }
    data class Failed(val message: String) : LoginUiState
}

/**
 * Drives one native login flow. The screen is fully server-driven: inputs come
 * from [OryFlow.nodes], buttons from [OryFlow.actions], so adding a login
 * method needs no change here.
 *
 * The same screen confirms the signed-in user: [options] with `refresh = true`
 * re-authenticates before a privileged change, and `aal = AAL2` asks for a
 * second factor. `OryClient` sends the stored session token for both.
 */
class LoginViewModel(
    private val client: OryLoginFlow,
    private val onSignedIn: (OrySession) -> Unit,
    private val options: OryLoginFlowOptions = OryLoginFlowOptions(),
) : ViewModel() {

    private val _state = MutableStateFlow<LoginUiState>(LoginUiState.Loading)
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _submitError = MutableStateFlow<String?>(null)
    val submitError: StateFlow<String?> = _submitError.asStateFlow()

    private val _verificationRequired = MutableStateFlow<OryVerificationHandle?>(null)

    /**
     * The verification to open when the project signs in verified addresses only;
     * clear it with [verificationHandled] once the screen navigated to it.
     */
    val verificationRequired: StateFlow<OryVerificationHandle?> = _verificationRequired.asStateFlow()

    /** The user's entries for the current flow; observed by Compose. */
    var formValues: OryFormValues by mutableStateOf(OryFormValues())
        private set

    init {
        start()
    }

    /** Starts a new login flow; also "Try again" and "Use another account". */
    fun start() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        _state.value = LoginUiState.Loading
        _submitError.value = null
        _state.value = try {
            LoginUiState.Form(client.createLoginFlow(options).refusingCaptcha().also(::seedValues))
        } catch (e: OryClientException) {
            LoginUiState.Failed(e.userMessage())
        }
    }

    fun setValue(field: OryInputField, value: String) {
        formValues = formValues.with(field, value)
    }

    fun submit(action: OryInputField) {
        val current = _state.value
        if (current !is LoginUiState.Form || _isSubmitting.value) return

        viewModelScope.launch {
            _isSubmitting.value = true
            _submitError.value = null
            try {
                when (val result = client.submitLoginFlow(current.flow, formValues, action)) {
                    is OryFlowResult.Success -> onSignedIn(result.value.session)
                    is OryFlowResult.Pending -> apply(result.flow)
                }
            } catch (e: OryClientException.AddressVerificationRequired) {
                // The password was right, but the address is not verified yet. The server
                // already sent a code; the screen opens that verification.
                _submitError.value = e.userMessage()
                _verificationRequired.value = e.verification
            } catch (e: OryClientException.FlowExpired) {
                continueAfter(e)
            } catch (e: OryClientException) {
                _submitError.value = e.userMessage()
            } finally {
                _isSubmitting.value = false
            }
        }
    }

    /** Called by the screen once it opened [verificationRequired]. */
    fun verificationHandled() {
        _verificationRequired.value = null
    }

    /**
     * The user took too long. The client returns the flow to continue with: the
     * replacement the server prepared, or a new one. The entries the user typed stay.
     */
    private suspend fun continueAfter(expired: OryClientException.FlowExpired) {
        try {
            val flow = client.continueExpiredLoginFlow(expired.replacementFlowId, options).refusingCaptcha()
            apply(flow)
            // The server's replacement says what happened; a new flow does not.
            if (flow.id != expired.replacementFlowId) _submitError.value = expired.userMessage()
        } catch (e: OryClientException.CaptchaRequired) {
            // No submit of this form can succeed, so the form goes away.
            _state.value = LoginUiState.Failed(e.userMessage())
        } catch (e: OryClientException) {
            _submitError.value = e.userMessage()
        }
    }

    private fun apply(flow: OryFlow) {
        _submitError.value = null
        formValues = flow.makeValues(keeping = formValues)
        _state.value = LoginUiState.Form(flow)
    }

    private fun seedValues(flow: OryFlow) {
        formValues = flow.makeValues()
    }
}
