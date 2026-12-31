package sh.ory.oryclientexample.recovery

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
import sh.ory.oryclient.OryRecoveryFlow
import sh.ory.oryclient.OrySettingsHandle
import sh.ory.oryclientexample.ui.refusingCaptcha
import sh.ory.oryclientexample.ui.userMessage

sealed interface RecoveryUiState {
    data object Loading : RecoveryUiState
    data class Form(val flow: OryFlow) : RecoveryUiState
    data class SetNewPassword(val settings: OrySettingsHandle) : RecoveryUiState
    data object Recovered : RecoveryUiState
    data class Failed(val message: String) : RecoveryUiState
}

/**
 * Drives the account-recovery flow (recover access with a code). Recovery is
 * multi-step like verification, and each step re-renders the form. The project
 * decides the steps: enter an address, choose one of the account's masked
 * addresses, enter it in full, then enter the code; or only the email address
 * and the code. Ory leaves out the steps it does not need, so nothing here
 * depends on their order.
 *
 * On success `OryClient` has already stored the privileged session token. When
 * the result carries a settings handle the user sets a new password on that
 * flow; only a saved password ([passwordChanged]) completes recovery. [finish]
 * then asks the app to re-read the stored session.
 */
class RecoveryViewModel(
    private val client: OryRecoveryFlow,
    private val onRecovered: () -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow<RecoveryUiState>(RecoveryUiState.Loading)
    val state: StateFlow<RecoveryUiState> = _state.asStateFlow()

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

    fun start() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        _state.value = RecoveryUiState.Loading
        _submitError.value = null
        _state.value = try {
            RecoveryUiState.Form(client.createRecoveryFlow().refusingCaptcha().also(::seedValues))
        } catch (e: OryClientException) {
            RecoveryUiState.Failed(e.userMessage())
        }
    }

    fun setValue(field: OryInputField, value: String) {
        formValues = formValues.with(field, value)
    }

    fun submit(action: OryInputField) {
        val current = _state.value
        if (current !is RecoveryUiState.Form || _isSubmitting.value) return

        viewModelScope.launch {
            _isSubmitting.value = true
            _submitError.value = null
            try {
                when (val result = client.submitRecoveryFlow(current.flow, formValues, action)) {
                    is OryFlowResult.Success -> _state.value = result.value.settings
                        ?.let(RecoveryUiState::SetNewPassword)
                        ?: RecoveryUiState.Recovered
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

    /** The new password was saved on the settings flow recovery returned. */
    fun passwordChanged() {
        if (_state.value is RecoveryUiState.SetNewPassword) _state.value = RecoveryUiState.Recovered
    }

    /** Continue into the app once recovered; the session is already stored. */
    fun finish() {
        if (_state.value is RecoveryUiState.Recovered) onRecovered()
    }

    /**
     * The user took too long. The client returns the flow to continue with: the
     * replacement the server prepared, or a new one. The entries the user typed stay.
     */
    private suspend fun continueAfter(expired: OryClientException.FlowExpired) {
        try {
            val flow = client.continueExpiredRecoveryFlow(expired.replacementFlowId).refusingCaptcha()
            apply(flow)
            // The server's replacement says what happened; a new flow does not.
            if (flow.id != expired.replacementFlowId) _submitError.value = expired.userMessage()
        } catch (e: OryClientException.CaptchaRequired) {
            // No submit of this form can succeed, so the form goes away.
            _state.value = RecoveryUiState.Failed(e.userMessage())
        } catch (e: OryClientException) {
            _submitError.value = e.userMessage()
        }
    }

    private fun apply(flow: OryFlow) {
        _submitError.value = null
        formValues = flow.makeValues(keeping = formValues)
        _state.value = RecoveryUiState.Form(flow)
    }

    private fun seedValues(flow: OryFlow) {
        formValues = flow.makeValues()
    }
}
