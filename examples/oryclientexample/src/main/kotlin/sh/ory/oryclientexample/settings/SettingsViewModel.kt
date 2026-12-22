package sh.ory.oryclientexample.settings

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
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OrySettingsFlow
import sh.ory.oryclient.OrySettingsResult
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclientexample.ui.userMessage

sealed interface SettingsUiState {
    data object Loading : SettingsUiState
    data class Form(val flow: OryFlow) : SettingsUiState
    data class Verification(val handle: OryVerificationHandle) : SettingsUiState
    data object Saved : SettingsUiState
    data class Failed(val message: String) : SettingsUiState
}

/** A login the user completes before the settings flow loads or a change is retried. */
enum class SettingsConfirmation {
    /** Prove the credential again: the change needs a more recent sign-in. */
    Reauthentication,

    /** Complete the second factor: the project requires the highest level the account has. */
    SecondFactor,
}

/**
 * Drives the account-settings flow for the signed-in user (change password,
 * update profile). It needs a stored session; `OryClient` reads the token.
 *
 * When [existingFlowId] is set — the flow recovery surfaced — it is fetched
 * instead of created. Only a saved password change calls [onPasswordChanged],
 * so saving another section cannot complete recovery.
 *
 * When the server asks for a more recent sign-in or for the second factor,
 * [confirmation] asks the screen for that login, and [confirmed] retries the
 * load or the change. A recovered account with a second factor needs it before
 * its settings flow loads.
 */
class SettingsViewModel(
    private val client: OrySettingsFlow,
    private val existingFlowId: String? = null,
    private val onPasswordChanged: (() -> Unit)? = null,
) : ViewModel() {

    private val _state = MutableStateFlow<SettingsUiState>(SettingsUiState.Loading)
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val _isSubmitting = MutableStateFlow(false)
    val isSubmitting: StateFlow<Boolean> = _isSubmitting.asStateFlow()

    private val _submitError = MutableStateFlow<String?>(null)
    val submitError: StateFlow<String?> = _submitError.asStateFlow()

    /** The user's entries for the current flow; observed by Compose. */
    var formValues: OryFormValues by mutableStateOf(OryFormValues())
        private set

    private val _confirmation = MutableStateFlow<SettingsConfirmation?>(null)

    /** The login the screen shows before retrying, or `null`. */
    val confirmation: StateFlow<SettingsConfirmation?> = _confirmation.asStateFlow()

    /** Counts confirmations, so each one gets a fresh login flow. */
    var confirmationAttempt: Int = 0
        private set

    private var unverifiedChange: OrySettingsResult? = null
    private var retryAfterConfirmation: (() -> Unit)? = null

    init {
        start()
    }

    fun start() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        _state.value = SettingsUiState.Loading
        _submitError.value = null
        try {
            val flow = existingFlowId?.let { client.getSettingsFlow(it) } ?: client.createSettingsFlow()
            _state.value = SettingsUiState.Form(flow.also(::seedValues))
        } catch (e: OryClientException.FlowExpired) {
            // The flow another screen handed over expired before it was shown.
            continueAfter(e)
        } catch (_: OryClientException.SecondFactorRequired) {
            confirm(SettingsConfirmation.SecondFactor, retry = ::start)
        } catch (e: OryClientException) {
            _state.value = SettingsUiState.Failed(e.userMessage())
        }
    }

    fun setValue(field: OryInputField, value: String) {
        formValues = formValues.with(field, value)
    }

    fun submit(action: OryInputField) {
        val current = _state.value
        if (current !is SettingsUiState.Form || _isSubmitting.value) return

        viewModelScope.launch {
            _isSubmitting.value = true
            _submitError.value = null
            try {
                when (val result = client.submitSettingsFlow(current.flow, formValues, action)) {
                    is OryFlowResult.Success -> {
                        val verification = result.value.verification
                        if (verification != null) {
                            unverifiedChange = result.value
                            _state.value = SettingsUiState.Verification(verification)
                        } else {
                            didSave(result.value)
                        }
                    }

                    is OryFlowResult.Pending -> apply(result.flow)
                }
            } catch (e: OryClientException.FlowExpired) {
                continueAfter(e)
            } catch (_: OryClientException.ReauthenticationRequired) {
                confirm(SettingsConfirmation.Reauthentication) { submit(action) }
            } catch (_: OryClientException.SecondFactorRequired) {
                confirm(SettingsConfirmation.SecondFactor) { submit(action) }
            } catch (e: OryClientException) {
                _submitError.value = e.userMessage()
            } finally {
                _isSubmitting.value = false
            }
        }
    }

    /** The login of [attempt] succeeded; retry what needed it. */
    fun confirmed(attempt: Int) {
        // A dismissed attempt's sign-in can still finish; it must not retry a later attempt's change.
        if (attempt != confirmationAttempt) return
        val retry = retryAfterConfirmation ?: return
        retryAfterConfirmation = null
        _confirmation.value = null
        retry()
    }

    fun cancelConfirmation() {
        val confirmation = _confirmation.value ?: return
        retryAfterConfirmation = null
        _confirmation.value = null
        val message = when (confirmation) {
            SettingsConfirmation.Reauthentication -> "This change needs you to confirm your password."
            SettingsConfirmation.SecondFactor -> "Your account settings need your second factor."
        }
        if (_state.value is SettingsUiState.Form) {
            _submitError.value = message
        } else {
            _state.value = SettingsUiState.Failed(message)
        }
    }

    private fun confirm(confirmation: SettingsConfirmation, retry: () -> Unit) {
        retryAfterConfirmation = retry
        confirmationAttempt += 1
        _confirmation.value = confirmation
    }

    /** The changed address was verified; the settings change is complete. */
    fun verificationFinished() {
        if (_state.value !is SettingsUiState.Verification) return
        unverifiedChange?.let(::didSave)
        unverifiedChange = null
    }

    private fun didSave(result: OrySettingsResult) {
        _state.value = SettingsUiState.Saved
        if (result.changedMethod == OryNodeGroup.Password) onPasswordChanged?.invoke()
    }

    /**
     * The user took too long. The client returns the flow to continue with: the
     * replacement the server prepared, or a new one. The entries the user typed stay.
     */
    private suspend fun continueAfter(expired: OryClientException.FlowExpired) {
        try {
            val flow = client.continueExpiredSettingsFlow(expired.replacementFlowId)
            apply(flow)
            // The server's replacement says what happened; a new flow does not.
            if (flow.id != expired.replacementFlowId) _submitError.value = expired.userMessage()
        } catch (_: OryClientException.SecondFactorRequired) {
            confirm(SettingsConfirmation.SecondFactor) { viewModelScope.launch { continueAfter(expired) } }
        } catch (e: OryClientException) {
            if (_state.value is SettingsUiState.Form) {
                _submitError.value = e.userMessage()
            } else {
                _state.value = SettingsUiState.Failed(e.userMessage())
            }
        }
    }

    private fun apply(flow: OryFlow) {
        _submitError.value = null
        formValues = flow.makeValues(keeping = formValues)
        _state.value = SettingsUiState.Form(flow)
    }

    private fun seedValues(flow: OryFlow) {
        formValues = flow.makeValues()
    }
}
