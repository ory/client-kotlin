package sh.ory.oryclient.support

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.OrySession
import androidx.fragment.app.FragmentActivity
import sh.ory.oryclient.internal.deviceauthn.AttestedDeviceKey
import sh.ory.oryclient.internal.deviceauthn.BiometricPromptText
import sh.ory.oryclient.internal.deviceauthn.BiometricPrompter
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyInvalidated
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecord
import sh.ory.oryclient.internal.deviceauthn.DeviceKeyRecords
import sh.ory.oryclient.internal.deviceauthn.DeviceKeys
import sh.ory.oryclient.internal.deviceauthn.PinSealingKeys
import sh.ory.oryclient.internal.deviceauthn.PinTransportKey
import sh.ory.oryclient.internal.repositories.DeviceAuthnRepository
import sh.ory.oryclient.internal.repositories.DeviceChallenge
import sh.ory.oryclient.internal.repositories.DeviceKeyListing
import sh.ory.oryclient.internal.repositories.DeviceLogin
import sh.ory.oryclient.internal.repositories.ListedDeviceKey
import sh.ory.oryclient.internal.repositories.PinEnrollment
import sh.ory.oryclient.internal.repositories.SealedPinSecret

/** Software EC keys in place of the Android Keystore, which a JVM test cannot reach. */
internal class FakeDeviceKeys(override var isAvailable: Boolean = true) : DeviceKeys {
    private val pairs = mutableMapOf<String, KeyPair>()

    val challenges = mutableMapOf<String, ByteArray>()
    val biometric = mutableSetOf<String>()
    val deleted = mutableListOf<String>()
    var createError: Exception? = null
    var signError: Exception? = null

    /** Aliases whose key a new fingerprint invalidated. */
    val invalidated = mutableSetOf<String>()

    val aliases: Set<String> get() = pairs.keys

    override fun create(alias: String, challenge: ByteArray, biometric: Boolean): AttestedDeviceKey {
        createError?.let { throw it }
        val pair = newPair()
        pairs[alias] = pair
        challenges[alias] = challenge
        if (biometric) this.biometric += alias
        return AttestedDeviceKey(certificateChain = listOf(LEAF, ROOT), publicKey = pair.public.encoded)
    }

    /** Runs before each [publicKey] read, to change the device while a check is under way. */
    var beforePublicKey: ((String) -> Unit)? = null

    override fun publicKey(alias: String): ByteArray? {
        beforePublicKey?.invoke(alias)
        return pairs[alias]?.public?.encoded
    }

    override fun signer(alias: String): Signature {
        signError?.let { throw it }
        if (alias in invalidated) throw DeviceKeyInvalidated(IllegalStateException("Key permanently invalidated."))
        val pair = pairs[alias] ?: throw KeyStoreException("No key under $alias.")
        return Signature.getInstance("SHA256withECDSA").apply { initSign(pair.private) }
    }

    override fun delete(alias: String) {
        pairs.remove(alias)
        deleted += alias
    }

    /** Adds a key an earlier enrollment created; returns its `client_key_id`. */
    fun preload(alias: String): String {
        val pair = newPair()
        pairs[alias] = pair
        return keyIdOf(pair.public.encoded)
    }

    fun keyId(alias: String): String = keyIdOf(requireNotNull(publicKey(alias)))

    fun verifies(alias: String, data: ByteArray, signature: ByteArray): Boolean =
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(requireNotNull(pairs[alias]).public)
            update(data)
            verify(signature)
        }

    private fun newPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    companion object {
        val LEAF = byteArrayOf(1, 2, 3)
        val ROOT = byteArrayOf(4, 5, 6)

        /** Ory's `client_key_id`: the lowercase-hex SHA-256 of the SubjectPublicKeyInfo DER. */
        fun keyIdOf(publicKey: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(publicKey).joinToString("") { "%02x".format(it) }
    }
}

/** Software AES keys in place of the Keystore sealing keys. */
internal class FakePinSealingKeys : PinSealingKeys {
    private val keys = mutableMapOf<String, SecretKey>()

    val deleted = mutableListOf<String>()

    /** Creates keys the AES cipher rejects, so sealing fails after the key exists. */
    var createUnusableKeys = false

    /** Runs as a key is created, to change the device while a seal is under way. */
    var onCreate: (() -> Unit)? = null

    /** Thrown when a key is read, as when the Keystore cannot hand it out right now. */
    var getError: Exception? = null

    val aliases: Set<String> get() = keys.keys

    override fun create(alias: String): SecretKey {
        onCreate?.invoke()
        val size = if (createUnusableKeys) 5 else 32
        return SecretKeySpec(ByteArray(size).also(SecureRandom()::nextBytes), "AES").also { keys[alias] = it }
    }

    override fun get(alias: String): SecretKey? {
        getError?.let { throw it }
        return keys[alias]
    }

    override fun delete(alias: String) {
        keys.remove(alias)
        deleted += alias
    }
}

internal class InMemoryDeviceKeyRecords(
    override val scope: String = "test-${UUID.randomUUID()}",
) : DeviceKeyRecords {
    var record: DeviceKeyRecord? = null

    /** Thrown after the write, as when the call was cancelled once the record was saved. */
    var failAfterWrite: Exception? = null

    /** Thrown before the write, as when the disk is full. */
    var failWrite: Exception? = null

    /** Thrown by every read, as when the file cannot be opened. */
    var failRead: Exception? = null

    override suspend fun read(): DeviceKeyRecord? {
        failRead?.let { throw it }
        return record
    }

    override suspend fun write(record: DeviceKeyRecord) {
        failWrite?.let { throw it }
        this.record = record
        failAfterWrite?.let { throw it }
    }

    override suspend fun clear() {
        record = null
    }
}

internal class FakeDeviceAuthnRepository : DeviceAuthnRepository {
    var enrollmentChallengeResult: Result<DeviceChallenge> =
        Result.success(challenge(nonce = "nonce", identityId = "identity-1"))
    var stepUpChallengeResult: Result<DeviceChallenge> = Result.success(challenge(nonce = "step-up-nonce"))

    /** The key ids the server lists after the enrollment. */
    var enrolledKeyIds: () -> Set<String> = { emptySet() }
    var submitEnrollmentError: Exception? = null
    var submitLoginResult: Result<DeviceLogin> =
        Result.success(DeviceLogin(Sample.session(aal = sh.ory.oryclient.OryAuthenticatorAssuranceLevel.AAL2), "aal2-token"))

    /** Runs while the enrollment or login submit is in flight. */
    var duringSubmit: (suspend () -> Unit)? = null

    var firstFactorChallengeResult: Result<DeviceChallenge> = Result.success(challenge(nonce = "first-factor-nonce"))

    /**
     * Seals [pinSecret] to the PIN enrollment's transport key for the `client_key_id` this returns,
     * as Ory does; `null` answers without a sealed secret.
     */
    var pinKeyId: (() -> String)? = null
    val pinSecret = ByteArray(32) { (it + 1).toByte() }
    var lastTransportPublicKey: ByteArray? = null
    var pinEnrollments = 0

    var lastEnrollment: Pair<String, List<ByteArray>>? = null
    var lastUserVerification: String? = null
    var lastLogin: Triple<String, ByteArray, String?>? = null
    var lastPinProof: ByteArray? = null
    var logins = 0
    var stepUpChallenges = 0
    var firstFactorChallenges = 0

    /** The secret a rotation issues, sealed to its transport key for the key id it names. */
    val rotatedPinSecret = ByteArray(32) { (it + 101).toByte() }

    /** Thrown by the next rotations instead of issuing a secret. */
    var rotationError: Exception? = null
    var rotationIssuesSecret = true
    var rotations = 0

    /** The key id, signature, transport public key and session token of the last rotation. */
    var lastRotation: Rotation? = null

    class Rotation(val clientKeyId: String, val signature: ByteArray, val transportPublicKey: ByteArray, val sessionToken: String)

    var listedKeys: Result<List<ListedDeviceKey>> = Result.success(emptyList())
    var listedIdentityId = "identity-1"

    /** Whether the listing's settings flow renders the device-authn form, so its key ids are complete. */
    var listsKeyIds = true

    /** Runs while the listing is in flight. */
    var duringListing: (suspend () -> Unit)? = null
    var listings = 0

    /** Failures the next removals throw, in order; a removal without one succeeds. */
    val removalFailures = ArrayDeque<Exception>()

    /** Every removal attempt: the key id and the session token it was sent with. */
    val removals = mutableListOf<Pair<String, String>>()

    override suspend fun enrollmentChallenge(sessionToken: String): DeviceChallenge =
        enrollmentChallengeResult.getOrThrow()

    override suspend fun submitEnrollment(
        actionUrl: okhttp3.HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        userVerification: String,
        sessionToken: String,
    ): Set<String> {
        lastEnrollment = deviceName to certificateChain
        lastUserVerification = userVerification
        duringSubmit?.invoke()
        submitEnrollmentError?.let { throw it }
        return enrolledKeyIds()
    }

    override suspend fun submitPinEnrollment(
        actionUrl: okhttp3.HttpUrl,
        deviceName: String,
        certificateChain: List<ByteArray>,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): PinEnrollment {
        pinEnrollments += 1
        lastEnrollment = deviceName to certificateChain
        lastUserVerification = "pin"
        lastTransportPublicKey = transportPublicKey
        duringSubmit?.invoke()
        submitEnrollmentError?.let { throw it }
        val keyId = pinKeyId?.invoke() ?: throw sh.ory.oryclient.OryClientException.DeviceAuthentication.NotEnabled()
        return PinEnrollment(keyIds = enrolledKeyIds(), sealed = seal(pinSecret, transportPublicKey, keyId))
    }

    private fun seal(secret: ByteArray, transportPublicKey: ByteArray, keyId: String): SealedPinSecret {
        val suite = PinTransportKey.suite()
        val sender = suite.setupBaseS(suite.deserializePublicKey(transportPublicKey), PIN_SECRET_INFO)
        return SealedPinSecret(sender.encapsulation, sender.seal(keyId.toByteArray(), secret))
    }

    override suspend fun submitPinRotation(
        actionUrl: okhttp3.HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        transportPublicKey: ByteArray,
        sessionToken: String,
    ): SealedPinSecret {
        rotations += 1
        lastRotation = Rotation(clientKeyId, signature, transportPublicKey, sessionToken)
        duringSubmit?.invoke()
        rotationError?.let { throw it }
        if (!rotationIssuesSecret) throw sh.ory.oryclient.OryClientException.DeviceAuthentication.NotEnabled()
        return seal(rotatedPinSecret, transportPublicKey, clientKeyId)
    }

    override suspend fun stepUpChallenge(sessionToken: String): DeviceChallenge {
        stepUpChallenges += 1
        return stepUpChallengeResult.getOrThrow()
    }

    override suspend fun firstFactorChallenge(): DeviceChallenge {
        firstFactorChallenges += 1
        return firstFactorChallengeResult.getOrThrow()
    }

    override suspend fun submitDeviceLogin(
        actionUrl: okhttp3.HttpUrl,
        clientKeyId: String,
        signature: ByteArray,
        pinProof: ByteArray?,
        sessionToken: String?,
    ): DeviceLogin {
        logins += 1
        lastLogin = Triple(clientKeyId, signature, sessionToken)
        lastPinProof = pinProof
        duringSubmit?.invoke()
        return submitLoginResult.getOrThrow()
    }

    override suspend fun listDeviceKeys(sessionToken: String): DeviceKeyListing {
        listings += 1
        duringListing?.invoke()
        val keys = listedKeys.getOrThrow()
        return DeviceKeyListing(
            keys = keys,
            identityId = listedIdentityId,
            keyIds = if (listsKeyIds) keys.map(ListedDeviceKey::clientKeyId).toSet() else null,
        )
    }

    override suspend fun removeDeviceKey(clientKeyId: String, sessionToken: String) {
        removals += clientKeyId to sessionToken
        duringSubmit?.invoke()
        removalFailures.removeFirstOrNull()?.let { throw it }
    }

    companion object {
        private val PIN_SECRET_INFO = "ory/deviceauthn/pin-secret/v1".toByteArray()

        fun challenge(
            nonce: String,
            identityId: String? = null,
            firstFactorMethods: Set<OryDeviceAuthenticationMethod>? = null,
        ): DeviceChallenge = DeviceChallenge(
            actionUrl = "https://example.projects.oryapis.com/self-service/settings?flow=flow-1".toHttpUrl(),
            nonce = nonce.toByteArray(),
            identityId = identityId,
            firstFactorMethods = firstFactorMethods,
        )
    }
}

internal fun sessionOf(identityId: String, aal: sh.ory.oryclient.OryAuthenticatorAssuranceLevel): OrySession =
    OrySession(
        id = "session-1",
        isActive = true,
        expiresAt = null,
        authenticatedAt = null,
        authenticatorAssuranceLevel = aal,
        identity = sh.ory.oryclient.OryIdentity(id = identityId, schemaId = "default", traitsJson = "{}"),
    )

/** Passes or fails the biometric prompt without UI; the JVM keys need no unlocking. */
internal class FakeBiometricPrompter(override var isAvailable: Boolean = true) : BiometricPrompter {
    var error: Throwable? = null
    var prompts = 0
    var lastText: BiometricPromptText? = null

    override suspend fun authenticate(
        activity: FragmentActivity,
        signature: Signature,
        text: BiometricPromptText,
    ): Signature {
        prompts += 1
        lastText = text
        error?.let { throw it }
        return signature
    }
}

/**
 * A FragmentActivity for calls that need one, made without its constructor, which needs the
 * Android runtime. The fake prompter never touches it.
 */
internal fun testActivity(): FragmentActivity {
    val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
    val unsafe = unsafeField.get(null)
    val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
    return allocate.invoke(unsafe, FragmentActivity::class.java) as FragmentActivity
}
