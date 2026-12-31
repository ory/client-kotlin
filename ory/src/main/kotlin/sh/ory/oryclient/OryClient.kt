package sh.ory.oryclient

import androidx.fragment.app.FragmentActivity
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import sh.ory.oryclient.internal.DeviceAuthnComponents
import sh.ory.oryclient.internal.OryClientComponents
import sh.ory.oryclient.internal.SessionTokenStore
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyIds
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyInvalidated
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecord
import sh.ory.oryclient.internal.deviceauthn.DeviceOperations
import sh.ory.oryclient.internal.deviceauthn.PinProof
import sh.ory.oryclient.internal.deviceauthn.PinSecretUnusable
import sh.ory.oryclient.internal.deviceauthn.PinTransportKey
import sh.ory.oryclient.internal.deviceauthn.ProtectedPinSecret
import sh.ory.oryclient.internal.deviceauthn.withAsciiDigits
import sh.ory.oryclient.internal.mappers.EnrolledDeviceMapper
import sh.ory.oryclient.internal.repositories.DeviceChallenge
import sh.ory.oryclient.internal.repositories.DeviceKeyListing
import sh.ory.oryclient.internal.repositories.DeviceLogin
import sh.ory.oryclient.internal.repositories.LoginSubmissionOutcome
import sh.ory.oryclient.internal.repositories.RecoverySubmissionOutcome
import sh.ory.oryclient.internal.repositories.RegistrationSubmissionOutcome
import sh.ory.oryclient.internal.repositories.SealedPinSecret
import sh.ory.oryclient.internal.repositories.SettingsSubmissionOutcome
import sh.ory.oryclient.internal.repositories.VerificationSubmissionOutcome

/**
 * Entry point for integrating Ory into an Android app.
 *
 * Create one instance per Ory project and share it across the app:
 *
 * ```kotlin
 * val ory = OryClient(OryClientConfiguration(context, "https://<slug>.projects.oryapis.com"))
 * ```
 */
public class OryClient internal constructor(
    public val configuration: OryClientConfiguration,
    private val components: OryClientComponents,
) : OryClientApi {

    public constructor(configuration: OryClientConfiguration) :
        this(configuration, OryClientComponents.live(configuration))

    private val login get() = components.loginRepository
    private val registration get() = components.registrationRepository
    private val verification get() = components.verificationRepository
    private val recovery get() = components.recoveryRepository
    private val settings get() = components.settingsRepository
    private val session get() = components.sessionRepository
    private val tokens = SessionTokenStore(components.storage)

    override suspend fun createLoginFlow(options: OryLoginFlowOptions): OryFlow {
        val refresh = options.refresh
        val aal = options.aal
        val sessionToken = if (loginBelongsToSession(refresh, aal)) requireSessionToken() else null
        return login.createLoginFlow(refresh, aal, sessionToken)
    }

    override suspend fun getLoginFlow(id: String): OryFlow = login.getLoginFlow(id)

    override suspend fun submitLoginFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryLoginResult> {
        val body = flow.makeBody(values, pressing = action)
        val sessionToken = if (flow.belongsToSession) requireSessionToken() else null
        return when (val outcome = login.submitLogin(body.url, body.fields, sessionToken)) {
            is LoginSubmissionOutcome.Success -> {
                outcome.token?.let { storeSignedIn(outcome.session, it, enrollment = outcome.continuation.settings) }
                OryFlowResult.Success(
                    OryLoginResult(
                        session = outcome.session,
                        verification = outcome.continuation.verification,
                        secondFactorEnrollment = outcome.continuation.settings,
                    ),
                )
            }

            is LoginSubmissionOutcome.Pending -> OryFlowResult.Pending(outcome.flow)
        }
    }

    override suspend fun createRegistrationFlow(options: OryRegistrationFlowOptions): OryFlow = registration.createRegistrationFlow()

    override suspend fun getRegistrationFlow(id: String): OryFlow = registration.getRegistrationFlow(id)

    override suspend fun submitRegistrationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRegistrationResult> {
        val body = flow.makeBody(values, pressing = action)
        return when (val outcome = registration.submitRegistration(body.url, body.fields, sessionToken = null)) {
            is RegistrationSubmissionOutcome.Success -> {
                outcome.token?.let { storeToken(it) }
                OryFlowResult.Success(
                    OryRegistrationResult(
                        identity = outcome.identity,
                        session = outcome.session?.let { OryAuthenticatedSession(it) },
                        verification = outcome.verification,
                    ),
                )
            }

            is RegistrationSubmissionOutcome.Pending -> OryFlowResult.Pending(outcome.flow)
        }
    }

    override suspend fun createVerificationFlow(options: OryVerificationFlowOptions): OryFlow = verification.createVerificationFlow()

    override suspend fun getVerificationFlow(id: String): OryFlow = verification.getVerificationFlow(id)

    override suspend fun submitVerificationFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryVerificationResult> {
        val body = flow.makeBody(values, pressing = action)
        return when (val outcome = verification.submitVerification(body.url, body.fields)) {
            is VerificationSubmissionOutcome.Completed -> OryFlowResult.Success(OryVerificationResult())
            is VerificationSubmissionOutcome.Pending -> OryFlowResult.Pending(outcome.flow)
        }
    }

    override suspend fun createRecoveryFlow(options: OryRecoveryFlowOptions): OryFlow = recovery.createRecoveryFlow()

    override suspend fun getRecoveryFlow(id: String): OryFlow = recovery.getRecoveryFlow(id)

    override suspend fun submitRecoveryFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OryRecoveryResult> {
        val body = flow.makeBody(values, pressing = action)
        return when (val outcome = recovery.submitRecovery(body.url, body.fields)) {
            is RecoverySubmissionOutcome.Completed -> {
                storeToken(outcome.token)
                OryFlowResult.Success(OryRecoveryResult(settings = outcome.settingsFlowId?.let(::OrySettingsHandle)))
            }

            is RecoverySubmissionOutcome.Pending -> OryFlowResult.Pending(outcome.flow)
        }
    }

    override suspend fun createSettingsFlow(options: OrySettingsFlowOptions): OryFlow {
        val token = requireSessionToken()
        return observingPendingStep(token) { settings.createSettingsFlow(token) }
    }

    override suspend fun getSettingsFlow(id: String): OryFlow {
        val token = requireSessionToken()
        return observingPendingStep(token) { settings.getSettingsFlow(id, token) }
    }

    override suspend fun submitSettingsFlow(
        flow: OryFlow,
        values: OryFormValues,
        action: OryInputField,
    ): OryFlowResult<OrySettingsResult> {
        val token = requireSessionToken()
        val body = flow.makeBody(values, pressing = action)
        return when (val outcome = observingPendingStep(token) { settings.submitSettings(body.url, body.fields, token) }) {
            is SettingsSubmissionOutcome.Completed ->
                OryFlowResult.Success(
                    OrySettingsResult(
                        identity = outcome.identity,
                        changedMethod = action.group,
                        verification = outcome.verification,
                    ),
                )

            is SettingsSubmissionOutcome.Pending -> OryFlowResult.Pending(outcome.flow)
        }
    }

    override val authenticationState: Flow<OryAuthenticationState> =
        tokens.states.onStart { tokens.loadedState() }.filterNotNull()

    override suspend fun currentAuthenticationState(): OryAuthenticationState = tokens.loadedState()

    override suspend fun currentSession(): OrySession {
        val token = requireSessionToken()
        return try {
            observingPendingStep(token) { session.currentSession(token) }
                .also { tokens.setPendingStep(null, ifStillStoring = token) }
        } catch (e: OryClientException.SessionExpired) {
            // SecondFactorRequired deliberately keeps the token: step-up needs it.
            clearRejected(token)
            throw e
        }
    }

    /**
     * Drops a token the server rejected, so the app lands on NotAuthenticated next time, unless a
     * sign-in stored a new one meanwhile. A clearing failure must not mask the rejection.
     */
    private suspend fun clearRejected(token: String) {
        try {
            tokens.clearIfStillStoring(token)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
    }

    override suspend fun logout() {
        // Apps often end the calling scope right after the user signs out, so storage access
        // finishes for a cancelled caller too.
        val token = try {
            withContext(NonCancellable) { storageOp { tokens.token() } }
        } catch (e: Exception) {
            clearToken()
            throw e
        }
        if (token.isNullOrBlank()) return

        var revokeError: Exception? = null
        try {
            session.revokeSession(token)
        } catch (_: OryClientException.SessionExpired) {
            // The server already considers the session gone.
        } catch (e: Exception) {
            revokeError = e
        }

        // The local token is cleared even when the revoke failed or was
        // cancelled; the failure or the cancellation is still surfaced afterwards.
        clearToken()
        revokeError?.let { throw it }
    }

    private suspend fun clearToken() = withContext(NonCancellable) { storageOp { tokens.clear() } }

    override val pinPolicy: OryPinPolicy
        get() = configuration.pinPolicy

    override val isDeviceAuthenticationAvailable: Boolean
        get() = components.deviceAuthn?.keys?.isAvailable == true

    override val availableDeviceAuthenticationMethods: Set<OryDeviceAuthenticationMethod>
        get() {
            val device = components.deviceAuthn?.takeIf { it.keys.isAvailable } ?: return emptySet()
            return if (device.prompter.isAvailable) {
                setOf(OryDeviceAuthenticationMethod.Pin, OryDeviceAuthenticationMethod.Biometric)
            } else {
                setOf(OryDeviceAuthenticationMethod.Pin)
            }
        }

    override suspend fun deviceEnrollment(): OryDeviceEnrollmentState {
        val device = components.deviceAuthn ?: return OryDeviceEnrollmentState.NotEnrolled
        val record = usableRecord(device) ?: return OryDeviceEnrollmentState.NotEnrolled
        return OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification(record.userVerification))
    }

    override suspend fun deviceEnrollment(session: OrySession): OryDeviceEnrollmentState {
        val device = components.deviceAuthn ?: return OryDeviceEnrollmentState.NotEnrolled
        val record = usableRecord(device) ?: return OryDeviceEnrollmentState.NotEnrolled
        val identityId = session.identity?.id
        if (identityId != null && identityId != record.identityId) {
            return OryDeviceEnrollmentState.EnrolledForAnotherAccount
        }
        return OryDeviceEnrollmentState.Enrolled(OryDeviceUserVerification(record.userVerification))
    }

    override suspend fun enrollDevice(
        name: String,
        protection: OryDeviceProtection,
        activity: FragmentActivity?,
    ): OryAuthenticatedSession {
        val pin = (protection as? OryDeviceProtection.Pin)?.pin
        pin?.let(::requirePinFollowsPolicy)
        val biometric = protection == OryDeviceProtection.Biometrics
        require(!biometric || activity != null) { BIOMETRIC_ACTIVITY_REQUIRED }
        val device = requireDeviceAuthentication()
        if (biometric && !device.prompter.isAvailable) throw OryClientException.DeviceAuthentication.BiometricsUnavailable()
        val userVerification = when {
            pin != null -> OryDeviceUserVerification.Pin
            biometric -> OryDeviceUserVerification.Platform
            else -> OryDeviceUserVerification.None
        }
        return DeviceOperations.perform(device.records.scope) {
            val sessionToken = requireSessionToken()
            val record = enroll(device, name, userVerification, pin, sessionToken)
            try {
                authenticate(device, record, sessionToken, promptHost(record, activity), pin)
            } catch (e: OryClientException) {
                throw OryClientException.DeviceAuthentication.StepUpAfterEnrollmentFailed(e)
            }
        }
    }

    override suspend fun authenticateWithDevice(activity: FragmentActivity?, pin: String?): OryAuthenticatedSession {
        val device = requireDeviceAuthentication()
        return DeviceOperations.perform(device.records.scope) {
            val sessionToken = requireSessionToken()
            val record = enrolledRecord(device) ?: throw OryClientException.DeviceAuthentication.NotEnrolled()
            authenticate(device, record, sessionToken, promptHost(record, activity), pin)
        }
    }

    override suspend fun loginWithDevice(activity: FragmentActivity?, pin: String?): OryAuthenticatedSession {
        val device = requireDeviceAuthentication()
        return DeviceOperations.perform(device.records.scope) {
            val record = enrolledRecord(device) ?: throw OryClientException.DeviceAuthentication.NotEnrolled()
            val protectedSecret = record.pinSecret
            // A key that signs without asking the user is possession only, which cannot sign in alone.
            if (protectedSecret == null && record.userVerification != OryDeviceUserVerification.Platform.value) {
                throw OryClientException.DeviceAuthentication.NotEnrolled()
            }
            val host = promptHost(record, activity)
            val enteredPin = protectedSecret?.let { requirePin(pin) }
            val challenge = components.deviceAuthnRepository.firstFactorChallenge()
            requireFirstFactor(record, challenge)
            val pinSecret = protectedSecret?.let { unlockPinSecret(device, record, it, checkNotNull(enteredPin)) }
            val login = try {
                val signature = sign(device, record, challenge.nonce, host)
                val proof = pinSecret?.let { PinProof.compute(it, record.clientKeyId, challenge.nonce) }
                submitDeviceLogin(challenge.actionUrl, record, signature, proof, sessionToken = null)
            } finally {
                pinSecret?.fill(0)
            }
            if (pinSecret != null) tokens.setDevicePinLocked(false)
            login.token?.let { storeSignedIn(login.session, it, enrollment = null) }
            OryAuthenticatedSession(login.session)
        }
    }

    override suspend fun enrolledDevices(): List<OryEnrolledDevice> {
        val sessionToken = requireSessionToken()
        val device = components.deviceAuthn
        // Read before the list, so a key enrolled while it loads is never taken for a removed one.
        val recordBeforeListing = device?.let { readRecord(it).getOrNull() }
        val listing = observingPendingStep(sessionToken) { components.deviceAuthnRepository.listDeviceKeys(sessionToken) }
        if (device != null && recordBeforeListing != null) forgetIfMissing(device, recordBeforeListing, listing)
        // Read again, so a key enrolled while the list loads is marked as this device. Without a
        // record the identity's devices still list; none is marked.
        val record = if (device == null) Result.success(null) else readRecord(device)
        val devices = listing.keys.map { EnrolledDeviceMapper.map(it, record.getOrNull()?.clientKeyId) }
        if (record.isSuccess) tokens.setDevicePinLocked(devices.any { it.isCurrentDevice && it.isLocked })
        return devices
    }

    /** [usableRecord], or the failure when the storage or the Keystore cannot be read now. */
    private suspend fun readRecord(device: DeviceAuthnComponents): Result<DeviceKeyRecord?> = try {
        Result.success(usableRecord(device))
    } catch (e: OryClientException.Storage) {
        Result.failure(e)
    } catch (e: OryClientException.DeviceAuthentication.Failed) {
        Result.failure(e)
    }

    /**
     * Forgets [record] when the account it belongs to no longer lists its key, for example because it
     * was removed on another device, so it can never sign again. Best effort: while another device
     * operation runs, or when the record changed or cannot be read, the key stays until the next list.
     */
    private suspend fun forgetIfMissing(device: DeviceAuthnComponents, record: DeviceKeyRecord, listing: DeviceKeyListing) {
        if (!listing.provesRemovalOf(record)) return
        try {
            DeviceOperations.perform(device.records.scope) {
                val stored = storageOp { device.records.read() }
                if (stored != null && stored.keyAlias == record.keyAlias && stored.clientKeyId == record.clientKeyId) forget(device, stored)
            }
        } catch (_: OryClientException.DeviceAuthentication.OperationInProgress) {
        } catch (_: OryClientException.Storage) {
        }
    }

    /** Whether this is the complete list of the account [record] belongs to, without its key. */
    private fun DeviceKeyListing.provesRemovalOf(record: DeviceKeyRecord): Boolean =
        identityId == record.identityId && keyIds != null && record.clientKeyId !in keyIds

    override suspend fun removeDevice(device: OryEnrolledDevice, activity: FragmentActivity?) {
        val local = components.deviceAuthn?.takeIf { it.keys.isAvailable }
        if (local == null) {
            components.deviceAuthnRepository.removeDeviceKey(device.clientKeyId, requireSessionToken())
            return
        }
        DeviceOperations.perform(local.records.scope) {
            removeKey(local, device.clientKeyId, enrolledRecord(local), activity)
        }
    }

    override suspend fun removeDevice(activity: FragmentActivity?) {
        val device = requireDeviceAuthentication()
        DeviceOperations.perform(device.records.scope) {
            val record = enrolledRecord(device) ?: throw OryClientException.DeviceAuthentication.NotEnrolled()
            removeKey(device, record.clientKeyId, record, activity)
        }
    }

    override suspend fun forgetDevice() {
        val device = components.deviceAuthn ?: return
        DeviceOperations.perform(device.records.scope) {
            storageOp { device.records.read() }?.let { forget(device, it) }
        }
    }

    override suspend fun resetDevicePIN(newPin: String) {
        requirePinFollowsPolicy(newPin)
        val device = requireDeviceAuthentication()
        DeviceOperations.perform(device.records.scope) {
            val sessionToken = requireSessionToken()
            val record = enrolledRecord(device) ?: throw OryClientException.DeviceAuthentication.NotEnrolled()
            val previousSecret = record.pinSecret ?: throw OryClientException.DeviceAuthentication.NotEnrolled()
            // The rotation proves the key by its signature alone; the project's settings policy decides
            // whether this session may change settings, so a locked key can be reset after a password sign-in.
            val transportKey = PinTransportKey.generate()
            val challenge = components.deviceAuthnRepository.enrollmentChallenge(sessionToken)
            if (challenge.identityId != null && challenge.identityId != record.identityId) {
                throw OryClientException.DeviceAuthentication.EnrolledForAnotherAccount()
            }
            val signature = sign(device, record, transportKey.rotationChallenge(challenge.nonce), promptHost = null)
            val sealed = components.deviceAuthnRepository.submitPinRotation(
                challenge.actionUrl,
                record.clientKeyId,
                signature,
                transportKey.publicKey,
                sessionToken,
            )
            // Ory now holds only the new secret, so storing it must not stop for a cancelled caller.
            withContext(NonCancellable) {
                val pinSecret = withContext(Dispatchers.Default) {
                    deviceKeyOperation {
                        val secret = transportKey.open(sealed.enc, sealed.ciphertext, record.clientKeyId)
                        device.pinVault.seal(secret, newPin.withAsciiDigits().toByteArray(Charsets.UTF_8))
                    }
                }
                try {
                    storageOp { device.records.write(record.copy(pinSecret = pinSecret)) }
                } catch (e: Exception) {
                    val stored = runCatching { device.records.read() }.getOrNull()
                    val kept = stored?.pinSecret?.sealingKeyAlias == pinSecret.sealingKeyAlias
                    deleteSealingKeyQuietly(device, if (kept) previousSecret else pinSecret)
                    throw e
                }
                tokens.setDevicePinLocked(false)
                deleteSealingKeyQuietly(device, previousSecret)
            }
        }
    }

    /**
     * Creates a key, registers it with the session's identity and records it; returns the new record.
     * With a [pin], the key is registered as a PIN key and its `pin_secret` is recorded sealed under it.
     */
    private suspend fun enroll(
        device: DeviceAuthnComponents,
        name: String,
        userVerification: OryDeviceUserVerification,
        pin: String?,
        sessionToken: String,
    ): DeviceKeyRecord {
        val transportKey = pin?.let { PinTransportKey.generate() }
        val challenge = components.deviceAuthnRepository.enrollmentChallenge(sessionToken)
        val previous = enrolledRecord(device)
        if (previous != null && challenge.identityId != null && previous.identityId != challenge.identityId) {
            throw OryClientException.DeviceAuthentication.EnrolledForAnotherAccount()
        }

        val alias = "${device.records.scope}.key.${UUID.randomUUID()}"
        val biometric = userVerification == OryDeviceUserVerification.Platform
        val attested = transportKey?.enrollmentChallenge(challenge.nonce) ?: challenge.nonce
        val key = deviceKeyOperation { device.keys.create(alias, attested, biometric) }
        val clientKeyId = DeviceKeyIds.of(key.publicKey)
        var pinSecret: ProtectedPinSecret? = null
        var recording = false
        val record = try {
            if (pin == null || transportKey == null) {
                val keyIds = components.deviceAuthnRepository.submitEnrollment(
                    challenge.actionUrl,
                    name,
                    key.certificateChain,
                    userVerification.value,
                    sessionToken,
                )
                requireListed(clientKeyId, keyIds)
            } else {
                val enrollment = components.deviceAuthnRepository.submitPinEnrollment(
                    challenge.actionUrl,
                    name,
                    key.certificateChain,
                    transportKey.publicKey,
                    sessionToken,
                )
                requireListed(clientKeyId, enrollment.keyIds)
                // Assigned inside the block, so a cancellation as it returns still leaves the sealing key to clean up.
                withContext(Dispatchers.Default) {
                    pinSecret = sealPinSecret(device, transportKey, enrollment.sealed, clientKeyId, pin)
                }
            }
            val record = DeviceKeyRecord(
                schemaVersion = DeviceKeyRecord.SCHEMA_VERSION,
                clientKeyId = clientKeyId,
                keyAlias = alias,
                userVerification = userVerification.value,
                identityId = challenge.identityId ?: previous?.identityId.orEmpty(),
                pinSecret = pinSecret,
            )
            // From here the record may name the new key, even when the write fails or is cancelled
            // midway, so the new key and the previous one both stay.
            recording = true
            storageOp { device.records.write(record) }
            tokens.setDevicePinLocked(false)
            record
        } catch (e: Throwable) {
            if (!recording) {
                deleteQuietly(device, alias)
                pinSecret?.let { deleteSealingKeyQuietly(device, it) }
            }
            throw e
        }
        previous?.let { deleteKeysQuietly(device, it) }
        return record
    }

    private fun requireListed(clientKeyId: String, keyIds: Set<String>) {
        if (clientKeyId !in keyIds) {
            throw OryClientException.UnexpectedResponse(IllegalStateException("Ory did not list the enrolled device key."))
        }
    }

    /** Opens the `pin_secret` Ory sealed to [transportKey] and seals it under [pin] for this device. */
    private fun sealPinSecret(
        device: DeviceAuthnComponents,
        transportKey: PinTransportKey,
        sealed: SealedPinSecret,
        clientKeyId: String,
        pin: String,
    ): ProtectedPinSecret = deviceKeyOperation {
        val secret = transportKey.open(sealed.enc, sealed.ciphertext, clientKeyId)
        device.pinVault.seal(secret, pin.withAsciiDigits().toByteArray(Charsets.UTF_8))
    }

    /**
     * The `pin_secret` [protectedSecret] holds for [pin], which the caller zeroes. Material no PIN can
     * unlock any more removes the key and its record, as the user has to enroll again.
     */
    private suspend fun unlockPinSecret(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        protectedSecret: ProtectedPinSecret,
        pin: String,
    ): ByteArray {
        var secret: ByteArray? = null
        try {
            // Assigned inside the block, so a cancellation as it returns still zeroes the secret.
            withContext(Dispatchers.Default) {
                secret = deviceKeyOperation { device.pinVault.unlock(protectedSecret, pin.withAsciiDigits().toByteArray(Charsets.UTF_8)) }
            }
        } catch (_: PinSecretUnusable) {
            forget(device, record)
            throw OryClientException.DeviceAuthentication.NotEnrolled()
        } catch (e: Throwable) {
            secret?.fill(0)
            throw e
        }
        return checkNotNull(secret)
    }

    /**
     * Ory rejects a key the project does not accept as a first factor like a wrong signature, so
     * the flow's list is checked before the user is asked for anything. Without a list Ory decides.
     */
    private fun requireFirstFactor(record: DeviceKeyRecord, challenge: DeviceChallenge) {
        val allowed = challenge.firstFactorMethods ?: return
        val method = if (record.pinSecret != null) OryDeviceAuthenticationMethod.Pin else OryDeviceAuthenticationMethod.Biometric
        if (method !in allowed) throw OryClientException.DeviceAuthentication.FirstFactorNotAllowed()
    }

    private fun requirePinFollowsPolicy(pin: String) {
        configuration.pinPolicy.violation(pin)?.let { throw OryClientException.PinPolicyViolation(it) }
        require(pin.isNotEmpty()) { "The PIN must not be empty." }
    }

    private fun requirePin(pin: String?): String =
        pin?.takeIf { it.isNotEmpty() } ?: throw OryClientException.DeviceAuthentication.PinRequired()

    /**
     * Submits a device login. A key is known to be good on this path, so Ory's verifier rejection of a
     * login with a [pinProof], which it also sends for a locked key, means the PIN was wrong.
     */
    private suspend fun submitDeviceLogin(
        actionUrl: HttpUrl,
        record: DeviceKeyRecord,
        signature: ByteArray,
        pinProof: ByteArray?,
        sessionToken: String?,
    ): DeviceLogin = try {
        components.deviceAuthnRepository.submitDeviceLogin(actionUrl, record.clientKeyId, signature, pinProof, sessionToken)
    } catch (e: OryClientException.Server) {
        val rejected = e.status == 400 && e.messages.any { it.id == DEVICE_VERIFIER_WRONG_MESSAGE_ID }
        throw if (pinProof != null && rejected) OryClientException.DeviceAuthentication.InvalidPin() else e
    }

    /** Returns the session at AAL2, stepping up with [record]'s key when the session is below it. */
    private suspend fun authenticate(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        sessionToken: String,
        promptHost: FragmentActivity?,
        pin: String?,
    ): OryAuthenticatedSession {
        val current = try {
            session.currentSession(sessionToken)
        } catch (_: OryClientException.SecondFactorRequired) {
            null
        }
        if (current != null) {
            val identityId = current.identity?.id
            if (identityId != null && identityId != record.identityId) {
                throw OryClientException.DeviceAuthentication.EnrolledForAnotherAccount()
            }
            if (current.authenticatorAssuranceLevel >= OryAuthenticatorAssuranceLevel.AAL2) {
                tokens.setPendingStep(null, ifStillStoring = sessionToken)
                return OryAuthenticatedSession(current)
            }
        }
        return OryAuthenticatedSession(stepUp(device, record, sessionToken, promptHost, pin).session)
    }

    /**
     * Removes [clientKeyId] from the identity, and from this device when it is [record]'s key.
     *
     * The project decides what a removal takes, so the client steps up only when Ory asks for a second
     * factor. A session without one can then still remove a key that no longer counts as one, such as
     * a locked key. A PIN key needs its PIN to step up, so Ory's answer stands for it.
     */
    private suspend fun removeKey(
        device: DeviceAuthnComponents,
        clientKeyId: String,
        record: DeviceKeyRecord?,
        activity: FragmentActivity?,
    ) {
        val sessionToken = requireSessionToken()
        try {
            components.deviceAuthnRepository.removeDeviceKey(clientKeyId, sessionToken)
        } catch (e: OryClientException.SecondFactorRequired) {
            if (record == null || record.pinSecret != null) throw e
            val upgraded = stepUp(device, record, sessionToken, promptHost(record, activity), pin = null)
            components.deviceAuthnRepository.removeDeviceKey(clientKeyId, upgraded.token ?: sessionToken)
        }
        if (record != null && record.clientKeyId == clientKeyId) forget(device, record)
    }

    /**
     * Signs an AAL2 login flow with [record]'s key, with the proof of [pin] for a PIN key, and stores
     * the upgraded token in place of [sessionToken].
     */
    private suspend fun stepUp(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        sessionToken: String,
        promptHost: FragmentActivity?,
        pin: String?,
    ): DeviceLogin {
        val pinSecret = record.pinSecret?.let { unlockPinSecret(device, record, it, requirePin(pin)) }
        try {
            val challenge = components.deviceAuthnRepository.stepUpChallenge(sessionToken)
            val signature = sign(device, record, challenge.nonce, promptHost)
            val proof = pinSecret?.let { PinProof.compute(it, record.clientKeyId, challenge.nonce) }
            val login = try {
                submitDeviceLogin(challenge.actionUrl, record, signature, proof, sessionToken)
            } catch (e: OryClientException.Server) {
                throw stepUpRejection(device, record, sessionToken, e)
            }
            if (!storageOp { tokens.replaceWithCompleteSession(sessionToken, login.token ?: sessionToken) }) {
                throw OryClientException.NotAuthenticated()
            }
            return login
        } finally {
            pinSecret?.fill(0)
        }
    }

    /**
     * What Ory's rejection of a step-up with [record]'s key means; a key that can never sign again is
     * removed. Relaxed attestation that expired or was turned off (4000045) and a key from before user
     * verification (4000046) name a key Ory found in the signed-in account. First-factor sign-in
     * hides these reasons; step-up names them.
     */
    private suspend fun stepUpRejection(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        sessionToken: String,
        error: OryClientException.Server,
    ): OryClientException {
        if (error.status != 400) return error
        val ids = error.messages.map { it.id }.toSet()
        return when {
            KEY_NOT_REGISTERED_MESSAGE_ID in ids -> missingKeyRejection(device, record, sessionToken, error)
            RELAXED_ATTESTATION_EXPIRED_MESSAGE_ID in ids || REENROLLMENT_REQUIRED_MESSAGE_ID in ids -> {
                forget(device, record)
                OryClientException.DeviceAuthentication.ReenrollmentRequired()
            }
            else -> error
        }
    }

    /**
     * Ory says the signed-in account has no such key (4000042). That account can be another one than
     * the key's, because Ory does not name the account of a session that still needs its second
     * factor. So only the device list of the key's own account removes the key; without a complete
     * list it stays.
     */
    private suspend fun missingKeyRejection(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        sessionToken: String,
        error: OryClientException.Server,
    ): OryClientException {
        val listing = try {
            components.deviceAuthnRepository.listDeviceKeys(sessionToken)
        } catch (_: OryClientException) {
            return OryClientException.DeviceAuthentication.KeyNotRegistered()
        }
        if (listing.identityId != record.identityId) return OryClientException.DeviceAuthentication.EnrolledForAnotherAccount()
        if (listing.keyIds?.contains(record.clientKeyId) == true) return error
        if (listing.provesRemovalOf(record)) forget(device, record)
        return OryClientException.DeviceAuthentication.KeyNotRegistered()
    }

    private suspend fun forget(device: DeviceAuthnComponents, record: DeviceKeyRecord) {
        deleteKeysQuietly(device, record)
        storageOp { device.records.clear() }
        tokens.setDevicePinLocked(false)
    }

    /**
     * Signs [data] with the recorded key, behind the biometric prompt on [promptHost] when it is set.
     * A key that biometric changes invalidated is removed with its record.
     */
    private suspend fun sign(
        device: DeviceAuthnComponents,
        record: DeviceKeyRecord,
        data: ByteArray,
        promptHost: FragmentActivity?,
    ): ByteArray {
        val signer = try {
            deviceKeyOperation { device.keys.signer(record.keyAlias) }
        } catch (_: DeviceKeyInvalidated) {
            forget(device, record)
            throw OryClientException.DeviceAuthentication.BiometricsChanged()
        }
        val unlocked = if (promptHost == null) {
            signer
        } else {
            device.prompter.authenticate(promptHost, signer, configuration.biometricPrompt)
        }
        return deviceKeyOperation {
            unlocked.update(data)
            unlocked.sign()
        }
    }

    private fun promptHost(record: DeviceKeyRecord, activity: FragmentActivity?): FragmentActivity? {
        if (record.userVerification != OryDeviceUserVerification.Platform.value) return null
        return requireNotNull(activity) { BIOMETRIC_ACTIVITY_REQUIRED }
    }

    private fun requireDeviceAuthentication(): DeviceAuthnComponents =
        components.deviceAuthn?.takeIf { it.keys.isAvailable }
            ?: throw OryClientException.DeviceAuthentication.Unavailable()

    /**
     * The stored record whose Keystore key exists, or `null`. It never removes a record, because
     * outside a device operation an enrollment may be replacing it.
     */
    private suspend fun usableRecord(device: DeviceAuthnComponents): DeviceKeyRecord? {
        val record = storageOp { device.records.read() } ?: return null
        return record.takeIf { deviceKeyOperation { device.keys.publicKey(it.keyAlias) } != null }
    }

    /** Like [usableRecord], and removes a record whose Keystore key is gone; for device operations only. */
    private suspend fun enrolledRecord(device: DeviceAuthnComponents): DeviceKeyRecord? {
        val record = storageOp { device.records.read() } ?: return null
        val keyExists = deviceKeyOperation { device.keys.publicKey(record.keyAlias) } != null
        if (!keyExists) {
            record.pinSecret?.let { deleteSealingKeyQuietly(device, it) }
            storageOp { device.records.clear() }
            tokens.setDevicePinLocked(false)
        }
        return record.takeIf { keyExists }
    }

    private fun <T> deviceKeyOperation(block: () -> T): T = try {
        block()
    } catch (e: GeneralSecurityException) {
        throw OryClientException.DeviceAuthentication.Failed(e)
    } catch (e: ProviderException) {
        throw OryClientException.DeviceAuthentication.Failed(e)
    }

    private fun deleteQuietly(device: DeviceAuthnComponents, alias: String) {
        try {
            device.keys.delete(alias)
        } catch (_: GeneralSecurityException) {
        } catch (_: ProviderException) {
        }
    }

    private fun deleteSealingKeyQuietly(device: DeviceAuthnComponents, protectedSecret: ProtectedPinSecret) {
        try {
            device.pinVault.deleteSealingKey(protectedSecret)
        } catch (_: GeneralSecurityException) {
        } catch (_: ProviderException) {
        }
    }

    /** Deletes [record]'s signing key and, for a PIN key, the key that seals its `pin_secret`. */
    private fun deleteKeysQuietly(device: DeviceAuthnComponents, record: DeviceKeyRecord) {
        deleteQuietly(device, record.keyAlias)
        record.pinSecret?.let { deleteSealingKeyQuietly(device, it) }
    }

    private suspend fun requireSessionToken(): String =
        storageOp { tokens.token() }
            ?.takeUnless { it.isBlank() }
            ?: throw OryClientException.NotAuthenticated()

    /** Stores [token] for a session that still needs [pendingStep], as far as the response that carried it says. */
    private suspend fun storeToken(token: String, pendingStep: OryPendingStep? = null) {
        storageOp { tokens.store(token, pendingStep) }
    }

    /**
     * Stores the token of a sign-in, with the step its session still needs.
     *
     * Ory leaves out the identity of a sign-in session that does not meet the project's assurance
     * level, and names the settings flow for an enrollment only with
     * `use_continue_with_transitions`. Without that hint the token is stored with the more common
     * [OryPendingStep.SecondFactor], and one session check then tells a step-up from an enrollment.
     *
     * The token is stored before that check, and outside the caller's cancellation, because Ory
     * already created the session. The check's answer applies only while the token is still stored,
     * so a sign-out or another sign-in that finishes meanwhile is never undone.
     */
    private suspend fun storeSignedIn(session: OrySession, token: String, enrollment: OrySettingsHandle?) {
        val pendingStep = when {
            session.identity != null -> null
            enrollment != null -> OryPendingStep.SecondFactorEnrollment(enrollment)
            else -> OryPendingStep.SecondFactor
        }
        withContext(NonCancellable) { storeToken(token, pendingStep) }
        if (pendingStep == OryPendingStep.SecondFactor) checkPendingStep(token)
    }

    /** Asks the server which step the session of [token] needs. A check that fails without naming it keeps the stored step. */
    private suspend fun checkPendingStep(token: String) {
        try {
            observingPendingStep(token) { session.currentSession(token) }
            tokens.setPendingStep(null, ifStillStoring = token)
        } catch (_: OryClientException.SessionExpired) {
            clearRejected(token)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
        }
    }

    /** Runs a call made with [token] and records the pending step its error reveals. */
    private suspend fun <T> observingPendingStep(token: String, call: suspend () -> T): T = try {
        call()
    } catch (e: OryClientException) {
        pendingStep(e)?.let { tokens.setPendingStep(it, ifStillStoring = token) }
        throw e
    }

    private fun pendingStep(error: Exception): OryPendingStep? = when (error) {
        is OryClientException.SecondFactorRequired -> OryPendingStep.SecondFactor
        is OryClientException.SecondFactorEnrollmentRequired -> OryPendingStep.SecondFactorEnrollment(settings = null)
        else -> null
    }

    private suspend fun <T> storageOp(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: OryClientException) {
        throw e
    } catch (e: Exception) {
        throw OryClientException.Storage(e)
    }

    private companion object {
        private const val BIOMETRIC_ACTIVITY_REQUIRED = "A device key with biometrics needs a FragmentActivity to show the prompt."

        /** Ory's `ErrorValidationDeviceAuthnVerifierWrong`, for a wrong signature, PIN proof or a locked key. */
        private val DEVICE_VERIFIER_WRONG_MESSAGE_ID = OryUiMessageId(4_000_044)
        private val KEY_NOT_REGISTERED_MESSAGE_ID = OryUiMessageId(4_000_042)
        private val RELAXED_ATTESTATION_EXPIRED_MESSAGE_ID = OryUiMessageId(4_000_045)
        private val REENROLLMENT_REQUIRED_MESSAGE_ID = OryUiMessageId(4_000_046)
    }
}
