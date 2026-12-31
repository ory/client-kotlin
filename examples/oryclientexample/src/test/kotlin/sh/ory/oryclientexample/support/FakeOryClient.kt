package sh.ory.oryclientexample.support

import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import sh.ory.oryclient.OryAuthenticatedSession
import sh.ory.oryclient.OryAuthenticationState
import sh.ory.oryclient.OryAuthenticatorAssuranceLevel
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OryDeviceEnrollmentState
import sh.ory.oryclient.OryDeviceProtection
import sh.ory.oryclient.OryDeviceUserVerification
import sh.ory.oryclient.OryEnrolledDevice
import sh.ory.oryclient.OryClientApi
import sh.ory.oryclient.OryClientException
import sh.ory.oryclient.OryFieldName
import sh.ory.oryclient.OryFlow
import sh.ory.oryclient.OryFlowKind
import sh.ory.oryclient.OryFlowResult
import sh.ory.oryclient.OryLoginFlowOptions
import sh.ory.oryclient.OryLoginResult
import sh.ory.oryclient.OryRegistrationFlowOptions
import sh.ory.oryclient.OryVerificationFlowOptions
import sh.ory.oryclient.OryRecoveryFlowOptions
import sh.ory.oryclient.OrySettingsFlowOptions
import sh.ory.oryclient.OryFormValues
import sh.ory.oryclient.OryIdentity
import sh.ory.oryclient.OryInputField
import sh.ory.oryclient.OryNode
import sh.ory.oryclient.OryNodeContent
import sh.ory.oryclient.OryNodeGroup
import sh.ory.oryclient.OryRecoveryResult
import sh.ory.oryclient.OryRegistrationResult
import sh.ory.oryclient.OrySession
import sh.ory.oryclient.OrySettingsResult
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.OryVerificationHandle
import sh.ory.oryclient.OryVerificationResult

class FakeOryClient : OryClientApi {

    var createLoginFlowResult: Result<OryFlow> = Result.success(loginFlow())
    var getLoginFlowResult: Result<OryFlow> = Result.success(loginFlow())
    var submitLoginResult: Result<OryFlowResult<OryLoginResult>> =
        Result.failure(IllegalStateException("unstubbed"))
    var createRegistrationFlowResult: Result<OryFlow> = Result.success(registrationFlow())
    var getRegistrationFlowResult: Result<OryFlow> = Result.success(registrationFlow())
    var submitRegistrationResult: Result<OryFlowResult<OryRegistrationResult>> =
        Result.failure(IllegalStateException("unstubbed"))
    var createVerificationFlowResult: Result<OryFlow> = Result.success(verificationFlow())
    var getVerificationFlowResult: Result<OryFlow> = Result.success(verificationFlow())
    var submitVerificationResult: Result<OryFlowResult<OryVerificationResult>> =
        Result.failure(IllegalStateException("unstubbed"))
    var createRecoveryFlowResult: Result<OryFlow> = Result.success(recoveryFlow())
    var getRecoveryFlowResult: Result<OryFlow> = Result.success(recoveryFlow())
    var submitRecoveryResult: Result<OryFlowResult<OryRecoveryResult>> =
        Result.failure(IllegalStateException("unstubbed"))
    var createSettingsFlowResult: Result<OryFlow> = Result.success(settingsFlow())
    var getSettingsFlowResult: Result<OryFlow> = Result.success(settingsFlow())
    var submitSettingsResult: Result<OryFlowResult<OrySettingsResult>> =
        Result.failure(IllegalStateException("unstubbed"))
    var lastSettingsFlowId: String? = null
    /** Sends only what a test sets; unlike the real client, no call changes it. */
    val authenticationStateValue = MutableStateFlow<OryAuthenticationState>(OryAuthenticationState.SignedOut)
    var currentSessionResult: Result<OrySession> = Result.failure(OryClientException.NotAuthenticated())
    var logoutResult: Result<Unit> = Result.success(Unit)

    var submitCount = 0
    var lastLoginFlowOptions: OryLoginFlowOptions? = null
    var lastSubmittedValues: OryFormValues? = null
    var lastSubmittedAction: OryInputField? = null
    var lastVerificationFlowId: String? = null
    var lastLoginFlowId: String? = null
    var lastRegistrationFlowId: String? = null
    var lastRecoveryFlowId: String? = null
    var logoutCount = 0
    var currentSessionCount = 0

    override suspend fun createLoginFlow(options: OryLoginFlowOptions): OryFlow {
        lastLoginFlowOptions = options
        return createLoginFlowResult.getOrThrow()
    }

    override suspend fun getLoginFlow(id: String): OryFlow {
        lastLoginFlowId = id
        return getLoginFlowResult.getOrThrow()
    }

    override suspend fun submitLoginFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryLoginResult> {
        submitCount += 1
        lastSubmittedValues = values
        lastSubmittedAction = action
        return submitLoginResult.getOrThrow()
    }

    override suspend fun createRegistrationFlow(options: OryRegistrationFlowOptions): OryFlow = createRegistrationFlowResult.getOrThrow()

    override suspend fun getRegistrationFlow(id: String): OryFlow {
        lastRegistrationFlowId = id
        return getRegistrationFlowResult.getOrThrow()
    }

    override suspend fun submitRegistrationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRegistrationResult> {
        submitCount += 1
        lastSubmittedValues = values
        lastSubmittedAction = action
        return submitRegistrationResult.getOrThrow()
    }

    override suspend fun createVerificationFlow(options: OryVerificationFlowOptions): OryFlow = createVerificationFlowResult.getOrThrow()

    override suspend fun getVerificationFlow(id: String): OryFlow {
        lastVerificationFlowId = id
        return getVerificationFlowResult.getOrThrow()
    }

    override suspend fun submitVerificationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryVerificationResult> {
        submitCount += 1
        lastSubmittedValues = values
        lastSubmittedAction = action
        return submitVerificationResult.getOrThrow()
    }

    override suspend fun createRecoveryFlow(options: OryRecoveryFlowOptions): OryFlow = createRecoveryFlowResult.getOrThrow()

    override suspend fun getRecoveryFlow(id: String): OryFlow {
        lastRecoveryFlowId = id
        return getRecoveryFlowResult.getOrThrow()
    }

    override suspend fun submitRecoveryFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRecoveryResult> {
        submitCount += 1
        lastSubmittedValues = values
        lastSubmittedAction = action
        return submitRecoveryResult.getOrThrow()
    }

    override suspend fun createSettingsFlow(options: OrySettingsFlowOptions): OryFlow = createSettingsFlowResult.getOrThrow()

    override suspend fun getSettingsFlow(id: String): OryFlow {
        lastSettingsFlowId = id
        return getSettingsFlowResult.getOrThrow()
    }

    override suspend fun submitSettingsFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OrySettingsResult> {
        submitCount += 1
        lastSubmittedValues = values
        lastSubmittedAction = action
        return submitSettingsResult.getOrThrow()
    }

    override val authenticationState: StateFlow<OryAuthenticationState> = authenticationStateValue

    override suspend fun currentAuthenticationState(): OryAuthenticationState = authenticationStateValue.value

    override suspend fun currentSession(): OrySession {
        currentSessionCount += 1
        return currentSessionResult.getOrThrow()
    }

    override suspend fun logout() {
        logoutCount += 1
        logoutResult.getOrThrow()
    }

    var isDeviceAvailable = true
    var deviceMethods: Set<OryDeviceAuthenticationMethod> =
        setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric)
    var deviceEnrollmentResult: Result<OryDeviceEnrollmentState> = Result.success(OryDeviceEnrollmentState.NotEnrolled)
    var enrollDeviceResult: Result<OryAuthenticatedSession> =
        Result.success(OryAuthenticatedSession(session(aal = OryAuthenticatorAssuranceLevel.AAL2)))

    /** Whether the step-up of `enrollDevice` finds that the new key cannot be used and removes it. */
    var enrollStepUpRemovesKey = false
    var authenticateWithDeviceResult: Result<OryAuthenticatedSession> =
        Result.success(OryAuthenticatedSession(session(aal = OryAuthenticatorAssuranceLevel.AAL2)))
    var loginWithDeviceResult: Result<OryAuthenticatedSession> =
        Result.success(OryAuthenticatedSession(session(aal = OryAuthenticatorAssuranceLevel.AAL2)))

    var enrolledDevicesResult: Result<List<OryEnrolledDevice>> = Result.success(emptyList())
    val removedDevices = mutableListOf<OryEnrolledDevice>()
    var removeDeviceResult: Result<Unit> = Result.success(Unit)
    var forgetCount = 0
    var resetDevicePinResult: Result<Unit> = Result.success(Unit)

    /** The new PIN of every PIN reset. */
    val resetPins = mutableListOf<String>()

    var enrolledDevice: Pair<String, OryDeviceProtection>? = null
    var deviceEnrollmentSession: OrySession? = null
    val deviceActivities = mutableListOf<FragmentActivity?>()

    /** The PIN of every step-up and device sign-in, `null` for one without a PIN. */
    val devicePins = mutableListOf<String?>()

    override val isDeviceAuthenticationAvailable: Boolean
        get() = isDeviceAvailable

    override val availableDeviceAuthenticationMethods: Set<OryDeviceAuthenticationMethod>
        get() = deviceMethods

    override suspend fun deviceEnrollment(): OryDeviceEnrollmentState = deviceEnrollmentResult.getOrThrow()

    override suspend fun deviceEnrollment(session: OrySession): OryDeviceEnrollmentState {
        deviceEnrollmentSession = session
        return deviceEnrollmentResult.getOrThrow()
    }

    /**
     * Records [protection] and, once the key would be enrolled, the prompt's activity. A failed
     * step-up ([OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed]) leaves the
     * device enrolled, as the client does.
     */
    override suspend fun enrollDevice(
        name: String,
        protection: OryDeviceProtection,
        activity: FragmentActivity?,
    ): OryAuthenticatedSession {
        enrolledDevice = name to protection
        enrollDeviceResult.exceptionOrNull()?.let { error ->
            if (error !is OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed) throw error
        }
        val verification = when (protection) {
            OryDeviceProtection.Biometrics -> OryDeviceUserVerification.Platform
            is OryDeviceProtection.Pin -> OryDeviceUserVerification.Pin
            else -> OryDeviceUserVerification.None
        }
        deviceEnrollmentResult = Result.success(
            if (enrollStepUpRemovesKey) OryDeviceEnrollmentState.NotEnrolled else OryDeviceEnrollmentState.Enrolled(verification),
        )
        deviceActivities += activity
        return enrollDeviceResult.getOrThrow().also { afterStepUp?.invoke() }
    }

    /** Runs after a successful step-up, for state that changes with the session's level. */
    var afterStepUp: (() -> Unit)? = null

    override suspend fun authenticateWithDevice(activity: FragmentActivity?, pin: String?): OryAuthenticatedSession {
        deviceActivities += activity
        devicePins += pin
        return authenticateWithDeviceResult.getOrThrow().also { afterStepUp?.invoke() }
    }

    override suspend fun loginWithDevice(activity: FragmentActivity?, pin: String?): OryAuthenticatedSession {
        deviceActivities += activity
        devicePins += pin
        return loginWithDeviceResult.getOrThrow()
    }

    /** Runs with every device list, for a list that removes this device's key. */
    var whenListing: (() -> Unit)? = null

    override suspend fun enrolledDevices(): List<OryEnrolledDevice> {
        whenListing?.invoke()
        return enrolledDevicesResult.getOrThrow()
    }

    override suspend fun removeDevice(device: OryEnrolledDevice, activity: FragmentActivity?) {
        deviceActivities += activity
        removeDeviceResult.getOrThrow()
        removedDevices += device
        enrolledDevicesResult = Result.success(enrolledDevicesResult.getOrThrow().filter { it.clientKeyId != device.clientKeyId })
        if (device.isCurrentDevice) deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled)
    }

    override suspend fun removeDevice(activity: FragmentActivity?) {
        val thisDevice = enrolledDevicesResult.getOrThrow().single { it.isCurrentDevice }
        removeDevice(thisDevice, activity)
    }

    override suspend fun resetDevicePIN(newPin: String) {
        resetPins += newPin
        resetDevicePinResult.getOrThrow()
    }

    override suspend fun forgetDevice() {
        forgetCount += 1
        deviceEnrollmentResult = Result.success(OryDeviceEnrollmentState.NotEnrolled)
        enrolledDevicesResult = Result.success(
            enrolledDevicesResult.getOrThrow().map {
                OryEnrolledDevice(it.clientKeyId, it.name, it.enrolledAt, it.platform, it.userVerification, it.isLocked, isCurrentDevice = false)
            },
        )
    }

    companion object {
        fun session(
            id: String = "session-1",
            aal: OryAuthenticatorAssuranceLevel = OryAuthenticatorAssuranceLevel.AAL1,
        ): OrySession = OrySession(
            id = id,
            isActive = true,
            expiresAt = null,
            authenticatedAt = null,
            authenticatorAssuranceLevel = aal,
            identity = null,
        )

        fun submitAction(): OryInputField =
            OryInputField(name = OryFieldName.Method, kind = OryInputField.Kind.Submit, value = "password")

        fun identity(id: String = "identity-1"): OryIdentity =
            OryIdentity(id = id, schemaId = "default", traitsJson = "{}")

        fun verificationHandle(
            flowId: String = "verify-1",
            address: String = "user@example.com",
        ): OryVerificationHandle = OryVerificationHandle(flowId = flowId, address = address)

        fun loginFlow(
            id: String = "login-1",
            isRefresh: Boolean = false,
            messages: List<OryUiMessage> = emptyList(),
        ): OryFlow = OryFlow(
            id = id,
            kind = OryFlowKind.LOGIN,
            messages = messages,
            isRefresh = isRefresh,
            nodes = listOf(
                OryNode(
                    id = "identifier",
                    group = OryNodeGroup.Password,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName.Identifier, kind = OryInputField.Kind.Text),
                    ),
                ),
                OryNode(
                    id = "password",
                    group = OryNodeGroup.Password,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName.Password, kind = OryInputField.Kind.Password),
                    ),
                ),
            ),
            actions = listOf(submitAction()),
        )

        fun registrationFlow(id: String = "registration-1"): OryFlow = OryFlow(
            id = id,
            kind = OryFlowKind.REGISTRATION,
            nodes = listOf(
                OryNode(
                    id = "traits.email",
                    group = OryNodeGroup.Default,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName("traits.email"), kind = OryInputField.Kind.Email),
                    ),
                ),
                OryNode(
                    id = "password",
                    group = OryNodeGroup.Password,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName.Password, kind = OryInputField.Kind.Password),
                    ),
                ),
            ),
            actions = listOf(submitAction()),
        )

        fun verificationFlow(id: String = "verify-1"): OryFlow = OryFlow(
            id = id,
            kind = OryFlowKind.VERIFICATION,
            nodes = listOf(
                OryNode(
                    id = "email",
                    group = OryNodeGroup.Code,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName("email"), kind = OryInputField.Kind.Email),
                    ),
                ),
            ),
            actions = listOf(
                OryInputField(name = OryFieldName.Method, kind = OryInputField.Kind.Submit, value = "code"),
            ),
        )

        fun errorMessage(text: String, id: OryUiMessageId = OryUiMessageId(4_000_001)): OryUiMessage =
            OryUiMessage(id = id, text = text, kind = OryUiMessage.Kind.Error)

        fun codeAction(): OryInputField =
            OryInputField(name = OryFieldName.Method, kind = OryInputField.Kind.Submit, value = "code")

        fun recoveryFlow(
            id: String = "recovery-1",
            field: OryFieldName = OryFieldName("email"),
        ): OryFlow = OryFlow(
            id = id,
            kind = OryFlowKind.RECOVERY,
            nodes = listOf(
                OryNode(
                    id = field.wireName,
                    group = OryNodeGroup.Code,
                    content = OryNodeContent.Input(OryInputField(name = field, kind = OryInputField.Kind.Text)),
                ),
            ),
            actions = listOf(codeAction()),
        )

        fun methodAction(value: String): OryInputField =
            OryInputField(name = OryFieldName.Method, kind = OryInputField.Kind.Submit, value = value)

        fun settingsFlow(id: String = "settings-1"): OryFlow = OryFlow(
            id = id,
            kind = OryFlowKind.SETTINGS,
            nodes = listOf(
                OryNode(
                    id = "traits.email",
                    group = OryNodeGroup.Profile,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName("traits.email"), kind = OryInputField.Kind.Email),
                    ),
                ),
                OryNode(
                    id = "password",
                    group = OryNodeGroup.Password,
                    content = OryNodeContent.Input(
                        OryInputField(name = OryFieldName.Password, kind = OryInputField.Kind.Password),
                    ),
                ),
            ),
            actions = listOf(methodAction("profile"), methodAction("password")),
        )
    }
}
