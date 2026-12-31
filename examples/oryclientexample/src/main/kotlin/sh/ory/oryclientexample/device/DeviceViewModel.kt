package sh.ory.oryclientexample.device

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryClientApi
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceProtection
import sh.ory.oryclient.OryEnrolledDevice
import sh.ory.oryclient.OrySession
import sh.ory.oryclientexample.ui.userMessage

/** What the "This device" screen shows. */
data class DeviceUiState(
    /** `null` until this device's enrollment is read, and when reading it failed. */
    val enrollment: OryDeviceEnrollmentState? = null,
    /** Why this device's enrollment could not be read; [DeviceViewModel.reload] tries again. */
    val loadError: String? = null,
    /** The account's devices, for "Your devices". */
    val devices: List<OryEnrolledDevice> = emptyList(),
    /** Why the account's devices could not be listed. */
    val devicesError: String? = null,
    val assuranceLevel: OryAuthenticatorAssuranceLevel,
    val isBusy: Boolean = false,
    val status: DeviceStatus = DeviceStatus.Idle,
)

/** The outcome of the last action on the "This device" screen. */
sealed interface DeviceStatus {
    data object Idle : DeviceStatus

    data class Done(val message: String) : DeviceStatus

    data class Failed(val message: String) : DeviceStatus
}

/**
 * Drives the "This device" screen: sets this device up as a second factor, with a PIN, with
 * biometrics or with neither, and verifies with it. Each step is one `OryClient` call; the Keystore
 * key, its attestation, the PIN's secret and Ory's challenges stay inside the client.
 *
 * Like [DeviceLoginViewModel], the calls that can show the biometric prompt take the activity per
 * call. A PIN key shows no prompt; it takes the PIN instead.
 */
class DeviceViewModel(
    private val client: OryClientApi,
    private val session: OrySession,
    private val deviceName: String,
    private val onSessionChanged: (OrySession) -> Unit,
) : ViewModel() {

    /** Whether this device can hold a key at all; constant for the app's lifetime. */
    val isAvailable: Boolean = client.isDeviceAuthenticationAvailable

    /** Whether the device has strong biometrics enrolled, so a key can require them. */
    val canUseBiometrics: Boolean =
        OryDeviceAuthenticationMethod.Biometric in client.availableDeviceAuthenticationMethods

    /** Whether a key can require a PIN, which every device that holds keys can. */
    val canUsePin: Boolean = OryDeviceAuthenticationMethod.Pin in client.availableDeviceAuthenticationMethods

    /**
     * What is wrong with [pin] under the client's PIN policy, or `null` when it may be set. The PIN
     * dialog calls it as the user types; `enrollDevice` checks the same policy again.
     */
    fun pinProblem(pin: String): String? = client.pinPolicy.violation(pin)?.userMessage()

    private val _state = MutableStateFlow(DeviceUiState(assuranceLevel = session.authenticatorAssuranceLevel))
    val state: StateFlow<DeviceUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            loadDevicesAndEnrollment()
        }
    }

    /**
     * Enrolls this device. The same call steps the session up to AAL2 with the new key, which shows
     * the biometric prompt on [activity] for a key with biometrics, and proves the PIN for
     * [OryDeviceProtection.Pin]. Deriving a key from the PIN takes about a second, so the screen shows
     * progress while [DeviceUiState.isBusy]. When only the step-up fails, the device stays set up and
     * the user can verify with it later, unless the step-up removed a key that cannot be used.
     */
    fun enroll(activity: FragmentActivity, protection: OryDeviceProtection) = perform {
        val enrolled = try {
            client.enrollDevice(deviceName, protection, activity)
        } catch (e: OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed) {
            loadDevicesAndEnrollment()
            if (_state.value.enrollment == OryDeviceEnrollmentState.NotEnrolled) throw e.cause
            if (e.cause is OryClientException.DeviceAuthentication.Cancelled) return@perform e.userMessage()
            throw e
        }
        applySession(enrolled.session)
        // Ory may list the account's devices only once the session has the new second factor.
        loadDevicesAndEnrollment()
        "This device is set up and verified."
    }

    fun reload() {
        _state.update { it.copy(loadError = null) }
        viewModelScope.launch { loadDevicesAndEnrollment() }
    }

    /** Verifies with this device's key: [pin] for a PIN key, the biometric prompt on [activity] for a biometric one. */
    fun verify(activity: FragmentActivity, pin: String? = null) = perform {
        applySession(client.authenticateWithDevice(activity, pin).session)
        loadDevicesAndEnrollment()
        "Verified with this device."
    }

    /**
     * Sets a new PIN for this device's PIN key without the old one, for a user who forgot it or whose key
     * too many wrong PINs locked. Ory decides whether this session may do it: a locked key can be reset
     * after a password sign-in, while a working key asks for a second factor first, so the user verifies
     * with the current PIN and tries again. The device list loads again to show the key unlocked.
     */
    fun resetPin(newPin: String) = perform {
        client.resetDevicePIN(newPin)
        loadDevicesAndEnrollment()
        "Your PIN is changed. Use the new PIN from now on."
    }

    /**
     * Removes [device]'s key from the account; for this device's entry the client also deletes the key
     * here. When Ory asks for a second factor first, the client verifies with this device's key, which
     * shows the biometric prompt on [activity] for a key with biometrics. A PIN key needs its PIN for
     * that, so the user verifies with this device first.
     */
    fun remove(activity: FragmentActivity, device: OryEnrolledDevice) = perform {
        client.removeDevice(device, activity)
        loadDevicesAndEnrollment()
        refreshSession()
        "${device.name} can no longer sign in or verify with its key."
    }

    /**
     * Forgets this device's key here only; the account keeps it. It lets the signed-in account set up a
     * device that holds another account's key.
     */
    fun forget() = perform {
        client.forgetDevice()
        loadDevicesAndEnrollment()
        "This device's key is forgotten here. You can set the device up again."
    }

    /** A removal can step the session up with this device's key, which changes its assurance level. */
    private suspend fun refreshSession() {
        val current = try {
            client.currentSession()
        } catch (_: OryClientException) {
            return
        }
        _state.update { it.copy(assuranceLevel = current.authenticatorAssuranceLevel) }
        onSessionChanged(current)
    }

    /**
     * The list comes first: when the account no longer has this device's key, for example because it
     * was removed on another device, listing removes it here, so the enrollment read after it offers
     * setup instead of a key that can never sign again.
     */
    private suspend fun loadDevicesAndEnrollment() {
        loadDevices()
        loadEnrollment()
    }

    private suspend fun loadDevices() {
        try {
            val devices = client.enrolledDevices()
            _state.update { it.copy(devices = devices, devicesError = null) }
        } catch (e: OryClientException) {
            _state.update { it.copy(devices = emptyList(), devicesError = e.userMessage()) }
        }
    }

    private fun applySession(upgraded: OrySession) {
        _state.update { it.copy(assuranceLevel = upgraded.authenticatorAssuranceLevel) }
        onSessionChanged(upgraded)
    }

    /**
     * One local read: whether this device holds a key, with what protection, and for whom. A failed
     * read, such as a storage error, says nothing about the key, so the state stays unknown.
     */
    private suspend fun loadEnrollment() {
        try {
            val enrollment = client.deviceEnrollment(session)
            _state.update { it.copy(enrollment = enrollment, loadError = null) }
        } catch (e: OryClientException) {
            _state.update { it.copy(enrollment = null, loadError = e.userMessage()) }
        }
    }

    private fun perform(action: suspend () -> String) {
        if (_state.value.isBusy) return
        _state.update { it.copy(isBusy = true, status = DeviceStatus.Idle) }
        viewModelScope.launch {
            val status = try {
                DeviceStatus.Done(action())
            } catch (_: OryClientException.DeviceAuthentication.Cancelled) {
                DeviceStatus.Idle
            } catch (_: OryClientException.ReauthenticationRequired) {
                // Setting up, resetting and removing keys are settings changes, which Ory allows only shortly
                // after a sign-in. A real app would confirm the password here, as the settings screen does.
                DeviceStatus.Failed("For your security, sign out and sign in again, then try again.")
            } catch (e: OryClientException) {
                // A failed step-up can remove this device's key.
                loadEnrollment()
                DeviceStatus.Failed(e.userMessage())
            }
            _state.update { it.copy(isBusy = false, status = status) }
        }
    }
}
