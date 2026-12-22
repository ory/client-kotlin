package sh.ory.oryclientexample.device

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceLogin
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.ui.userMessage

/**
 * Drives passwordless sign-in with this device's key, as the first factor. One call,
 * `loginWithDevice`, signs Ory's challenge and stores the new session; the view model maps failures
 * to text. A biometric key shows the system prompt on the activity; a PIN key takes the PIN, and
 * only Ory can tell whether it is right.
 *
 * The activity hosts the prompt and is passed per call, never kept. The client ends the prompt
 * with `Cancelled` when the activity stops, for example on rotation, so a call never outlives
 * its screen.
 */
class DeviceLoginViewModel(
    private val client: OryDeviceLogin,
    private val onSignedIn: (OrySession) -> Unit,
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)

    /** `true` while a sign-in runs; deriving a key from a PIN takes about a second. */
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun signIn(activity: FragmentActivity) = signIn { client.loginWithDevice(activity) }

    fun signInWithPin(pin: String) = signIn { client.loginWithDevice(pin = pin) }

    private fun signIn(login: suspend () -> OryAuthenticatedSession) {
        if (_isBusy.value) return
        _isBusy.value = true
        _errorMessage.value = null
        viewModelScope.launch {
            try {
                onSignedIn(login().session)
            } catch (_: OryClientException.DeviceAuthentication.Cancelled) {
                // The user closed the prompt; the button stays for another try.
            } catch (_: OryClientException.DeviceAuthentication.NotEnrolled) {
                _errorMessage.value =
                    "Sign-in with this device is not set up. Sign in with your password, then set it up under This device."
            } catch (e: OryClientException) {
                _errorMessage.value = e.userMessage()
            } finally {
                _isBusy.value = false
            }
        }
    }
}
