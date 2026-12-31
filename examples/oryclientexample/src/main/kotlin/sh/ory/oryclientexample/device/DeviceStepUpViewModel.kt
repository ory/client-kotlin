package sh.ory.oryclientexample.device

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryClientApi
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.ui.userMessage

/**
 * Offers this device's key on the second-factor screen. `authenticateWithDevice` signs an AAL2 login
 * flow with the key, after the biometric prompt for a key with biometrics or with the proof of the
 * PIN for a PIN key, and returns the upgraded session.
 */
class DeviceStepUpViewModel(
    private val client: OryClientApi,
    private val onVerified: (OrySession) -> Unit,
) : ViewModel() {

    private val _isEnrolled = MutableStateFlow(false)

    /** Whether this device holds a key, so the screen offers it. */
    val isEnrolled: StateFlow<Boolean> = _isEnrolled.asStateFlow()

    private val _usesPin = MutableStateFlow(false)

    /** Whether this device's key needs its PIN, so the screen asks for it. */
    val usesPin: StateFlow<Boolean> = _usesPin.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    init {
        viewModelScope.launch {
            val enrollment = try {
                client.deviceEnrollment()
            } catch (_: OryClientException) {
                null
            }
            _isEnrolled.value = enrollment is OryDeviceEnrollmentState.Enrolled
            _usesPin.value = enrollment == OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification.Pin)
        }
    }

    /** Verifies with this device's key: [pin] for a PIN key, the biometric prompt on [activity] for a biometric one. */
    fun verify(activity: FragmentActivity, pin: String? = null) {
        if (_isBusy.value) return
        _isBusy.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            try {
                onVerified(client.authenticateWithDevice(activity, pin).session)
            } catch (_: OryClientException.DeviceAuthentication.Cancelled) {
                // The user closed the prompt; the button stays for another try.
            } catch (e: OryClientException.DeviceAuthentication) {
                _errorMessage.value = e.userMessage()
                // This device's key cannot verify this account, so the screen stops offering it and
                // the user verifies another way.
                if (e.isUnusableKey()) _isEnrolled.value = false
            } catch (e: OryClientException) {
                _errorMessage.value = e.userMessage()
            } finally {
                _isBusy.value = false
            }
        }
    }
}

private fun OryClientException.DeviceAuthentication.isUnusableKey(): Boolean =
    this is OryClientException.DeviceAuthentication.KeyNotRegistered ||
        this is OryClientException.DeviceAuthentication.ReenrollmentRequired ||
        this is OryClientException.DeviceAuthentication.EnrolledForAnotherAccount ||
        this is OryClientException.DeviceAuthentication.BiometricsChanged ||
        this is OryClientException.DeviceAuthentication.NotEnrolled
