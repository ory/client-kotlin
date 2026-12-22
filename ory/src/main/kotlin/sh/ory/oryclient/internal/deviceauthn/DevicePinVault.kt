package sh.ory.oryclient.internal.deviceauthn

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/**
 * A `pin_secret` sealed at rest: AES-256-CTR under an Argon2id key derived from the PIN, then
 * AES-256-GCM under the Keystore key [sealingKeyAlias]. Nothing in it is secret on its own.
 */
@Serializable
internal class ProtectedPinSecret(
    @SerialName("version") val version: Int,
    @Serializable(with = Base64Bytes::class) @SerialName("salt") val salt: ByteArray,
    @Serializable(with = Base64Bytes::class) @SerialName("ctr_iv") val ctrIv: ByteArray,
    @SerialName("argon2_iterations") val argon2Iterations: Int,
    @SerialName("argon2_memory_kib") val argon2MemoryKiB: Int,
    @SerialName("argon2_parallelism") val argon2Parallelism: Int,
    @SerialName("sealing_key_alias") val sealingKeyAlias: String,
    @Serializable(with = Base64Bytes::class) @SerialName("gcm_iv") val gcmIv: ByteArray,
    @Serializable(with = Base64Bytes::class) @SerialName("sealed") val sealed: ByteArray,
) {
    companion object {
        const val VERSION = 1
    }
}

/**
 * The sealed PIN material cannot be used whatever the PIN: its sealing key is gone or invalidated,
 * the blob does not authenticate under it, or its format is unknown. The PIN must be enrolled again.
 */
internal class PinSecretUnusable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Keeps a `pin_secret` at rest under the user's PIN without a local wrong-PIN oracle: the inner
 * AES-CTR layer is unauthenticated, so a wrong PIN unlocks well-formed wrong bytes, and only Ory,
 * which counts failed `pin_proof`s, can tell.
 *
 * Every call takes ownership of the PIN and secret buffers it is given and zeroes them.
 */
internal class DevicePinVault(
    private val sealingKeys: PinSealingKeys,
    private val sealingKeyAliasPrefix: String,
    private val random: SecureRandom = SecureRandom(),
) {

    /**
     * Seals [pinSecret] under [pin] with a fresh salt, CTR IV and sealing key.
     *
     * @throws IllegalArgumentException when [pin] is empty.
     */
    fun seal(pinSecret: ByteArray, pin: ByteArray): ProtectedPinSecret {
        try {
            require(pin.isNotEmpty()) { "The PIN must not be empty." }
            val salt = randomBytes(SALT_SIZE)
            val ctrIv = randomBytes(CTR_IV_SIZE)
            val inner = withPinKey(pin, salt, ITERATIONS, MEMORY_KIB, PARALLELISM) { aesCtr(it, ctrIv, pinSecret) }
            try {
                val alias = sealingKeyAliasPrefix + UUID.randomUUID()
                val key = sealingKeys.create(alias)
                val cipher = Cipher.getInstance(GCM)
                val sealed = try {
                    cipher.init(Cipher.ENCRYPT_MODE, key)
                    cipher.doFinal(inner)
                } catch (e: Exception) {
                    runCatching { sealingKeys.delete(alias) }
                    throw e
                }
                return ProtectedPinSecret(
                    version = ProtectedPinSecret.VERSION,
                    salt = salt,
                    ctrIv = ctrIv,
                    argon2Iterations = ITERATIONS,
                    argon2MemoryKiB = MEMORY_KIB,
                    argon2Parallelism = PARALLELISM,
                    sealingKeyAlias = alias,
                    gcmIv = cipher.iv,
                    sealed = sealed,
                )
            } finally {
                inner.fill(0)
            }
        } finally {
            pin.fill(0)
            pinSecret.fill(0)
        }
    }

    /**
     * The secret [protected] holds if [pin] is right, or as many wrong bytes if it is not. The
     * caller zeroes the result.
     *
     * @throws IllegalArgumentException when [pin] is empty.
     * @throws PinSecretUnusable when the material cannot be unsealed with any PIN.
     */
    fun unlock(protected: ProtectedPinSecret, pin: ByteArray): ByteArray {
        try {
            require(pin.isNotEmpty()) { "The PIN must not be empty." }
            if (protected.version != ProtectedPinSecret.VERSION ||
                protected.salt.size != SALT_SIZE ||
                protected.ctrIv.size != CTR_IV_SIZE ||
                protected.gcmIv.size != GCM_IV_SIZE ||
                protected.argon2Iterations !in ACCEPTED_ITERATIONS ||
                protected.argon2MemoryKiB !in ACCEPTED_MEMORY_KIB ||
                protected.argon2Parallelism !in ACCEPTED_PARALLELISM
            ) {
                throw PinSecretUnusable("The sealed PIN secret has an unknown format.")
            }
            val inner = unwrap(protected)
            try {
                return withPinKey(
                    pin,
                    protected.salt,
                    protected.argon2Iterations,
                    protected.argon2MemoryKiB,
                    protected.argon2Parallelism,
                ) { aesCtr(it, protected.ctrIv, inner) }
            } finally {
                inner.fill(0)
            }
        } finally {
            pin.fill(0)
        }
    }

    fun deleteSealingKey(protected: ProtectedPinSecret) {
        sealingKeys.delete(protected.sealingKeyAlias)
    }

    private fun unwrap(protected: ProtectedPinSecret): ByteArray {
        val key = sealingKeys.get(protected.sealingKeyAlias)
            ?: throw PinSecretUnusable("The PIN sealing key is gone.")
        return try {
            Cipher.getInstance(GCM).run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, protected.gcmIv))
                doFinal(protected.sealed)
            }
        } catch (e: AEADBadTagException) {
            throw PinSecretUnusable("The sealed PIN secret does not authenticate.", e)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw PinSecretUnusable("The PIN sealing key was invalidated.", e)
        }
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    internal companion object {
        const val SALT_SIZE = 16
        const val CTR_IV_SIZE = 16
        const val ITERATIONS = 2
        const val MEMORY_KIB = 64 * 1024
        const val PARALLELISM = 1

        // Bounds on stored Argon2id parameters, so damaged material cannot make Bouncy Castle throw or run out of memory.
        private val ACCEPTED_ITERATIONS = 1..10
        private val ACCEPTED_MEMORY_KIB = 8 * 1024..256 * 1024
        private val ACCEPTED_PARALLELISM = 1..4
        private const val GCM_IV_SIZE = 12
        private const val KEY_SIZE = 32
        private const val GCM = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        /** Argon2id v1.3 of [pin]; the derived key is zeroed once [block] returns. */
        fun <T> withPinKey(
            pin: ByteArray,
            salt: ByteArray,
            iterations: Int,
            memoryKiB: Int,
            parallelism: Int,
            block: (ByteArray) -> T,
        ): T {
            val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withIterations(iterations)
                .withMemoryAsKB(memoryKiB)
                .withParallelism(parallelism)
                .withSalt(salt)
                .build()
            val key = ByteArray(KEY_SIZE)
            try {
                Argon2BytesGenerator().apply { init(parameters) }.generateBytes(pin, key)
                return block(key)
            } finally {
                key.fill(0)
            }
        }

        /** Unauthenticated AES-CTR, its own inverse. */
        fun aesCtr(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
            Cipher.getInstance("AES/CTR/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                doFinal(data)
            }
    }
}

private object Base64Bytes : KSerializer<ByteArray> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("sh.ory.oryclient.Base64Bytes", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ByteArray) {
        encoder.encodeString(Base64.getEncoder().encodeToString(value))
    }

    override fun deserialize(decoder: Decoder): ByteArray = Base64.getDecoder().decode(decoder.decodeString())
}
