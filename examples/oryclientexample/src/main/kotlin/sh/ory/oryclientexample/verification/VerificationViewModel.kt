package sh.ory.oryclientexample.verification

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
import sh.ory.oryclient.OryVerificationFlow
import sh.ory.oryclientexample.ui.refusingCaptcha
import sh.ory.oryclientexample.ui.userMessage

sealed interface VerificationUiState {
    data object Loading : VerificationUiState
    data class Form(val flow: OryFlow) : VerificationUiState
    data object Verified : VerificationUiState
    data class Failed(val message: String) : VerificationUiState
}

/**
 * Drives one native verification flow. When [existingFlowId] is set — for
 * example the flow a registration surfaced — it is fetched; otherwise a fresh
 * one is created. Verification is multi-step: entering the address sends a code,
 * entering the code verifies it. Each step re-renders the form; completion moves
 * to [VerificationUiState.Verified].
 */
class VerificationViewModel(
    private val client: OryVerificationFlow,
    private val existingFlowId: String? = null,
) : ViewModel() {

    private val _state = MutableStateFlow<VerificationUiState>(VerificationUiState.Loading)
    val state: StateFlow<VerificationUiState> = _state.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _submitError = MutableStateFlow<String?>(null)
    val submitError: StateFlow<String?> = _submitError.asStateFlow()

    /** The user's entries for the current flow; observed by Compose. */
    var formValues: OryFormValues by mutableStateOf(OryFormValues())
        private set

    init {
        start()
    }

    /** Loads the verification flow; also the "Try again" action. */
    fun start() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        _state.value = VerificationUiState.Loading
        _submitError.value = null
        try {
            val flow = existingFlowId?.let { client.getVerificationFlow(it) } ?: client.createVerificationFlow()
            _state.value = VerificationUiState.Form(flow.refusingCaptcha().also(::seedValues))
        } catch (e: OryClientException.FlowExpired) {
            // The flow another screen handed over expired before it was shown.
            continueAfter(e)
        } catch (e: OryClientException) {
            _state.value = VerificationUiState.Failed(e.userMessage())
        }
    }

    fun setValue(field: OryInputField, value: String) {
        formValues = formValues.with(field, value)
    }

    fun submit(action: OryInputField) {
        val current = _state.value
        if (current !is VerificationUiState.Form || _isSubmitting.value) return

        viewModelScope.launch {
            _isSubmitting.value = true
            _submitError.value = null
            try {
                when (val result = client.submitVerificationFlow(current.flow, formValues, action)) {
                    is OryFlowResult.Success -> _state.value = VerificationUiState.Verified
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
     * The user took too long. The client returns the flow to continue with: the
     * replacement the server prepared, or a new one. The entries the user typed stay.
     */
    private suspend fun continueAfter(expired: OryClientException.FlowExpired) {
        try {
            val flow = client.continueExpiredVerificationFlow(expired.replacementFlowId).refusingCaptcha()
            apply(flow)
            // The server's replacement says what happened; a new flow does not.
            if (flow.id != expired.replacementFlowId) _submitError.value = expired.userMessage()
        } catch (e: OryClientException.CaptchaRequired) {
            // No submit of this form can succeed, so the form goes away.
            _state.value = VerificationUiState.Failed(e.userMessage())
        } catch (e: OryClientException) {
            if (_state.value is VerificationUiState.Form) {
                _submitError.value = e.userMessage()
            } else {
                _state.value = VerificationUiState.Failed(e.userMessage())
            }
        }
    }

    private fun apply(flow: OryFlow) {
        _submitError.value = null
        formValues = flow.makeValues(keeping = formValues)
        _state.value = VerificationUiState.Form(flow)
    }

    private fun seedValues(flow: OryFlow) {
        formValues = flow.makeValues()
    }
}
