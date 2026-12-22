package sh.ory.oryclient.internal.deviceauthn

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters

/**
 * A one-time X25519 key pair to which Ory HPKE-seals a new `pin_secret`. Create one per PIN
 * enrollment or rotation: [open] works once and then drops the private key.
 */
internal class PinTransportKey(privateKey: X25519PrivateKeyParameters) {

    private val publicKeyParameters = privateKey.generatePublicKey()

    private var keyPair: AsymmetricCipherKeyPair? = AsymmetricCipherKeyPair(publicKeyParameters, privateKey)

    /** The raw 32-byte public key Ory expects as `transport_public_key`. */
    val publicKey: ByteArray
        get() = publicKeyParameters.encoded

    /** The attestation challenge of a PIN enrollment: SHA-256(nonce ‖ [publicKey]). */
    fun enrollmentChallenge(nonce: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(nonce + publicKey)

    /** What the device key signs to rotate its PIN secret: nonce ‖ [publicKey], not hashed. */
    fun rotationChallenge(nonce: ByteArray): ByteArray = nonce + publicKey

    /**
     * Opens the `pin_secret` Ory sealed to this key, with the `client_key_id` as AAD.
     *
     * @throws GeneralSecurityException when the ciphertext does not open under this key and id.
     * @throws IllegalStateException when this key opened a secret before.
     */
    fun open(enc: ByteArray, ciphertext: ByteArray, clientKeyId: String): ByteArray {
        val recipient = checkNotNull(keyPair) { "A transport key opens one secret only." }
        keyPair = null
        return openBase(enc, ciphertext, recipient, INFO, clientKeyId.toByteArray(Charsets.US_ASCII))
    }

    companion object {
        private val INFO = "ory/deviceauthn/pin-secret/v1".toByteArray(Charsets.US_ASCII)

        fun generate(random: SecureRandom = SecureRandom()): PinTransportKey =
            PinTransportKey(X25519PrivateKeyParameters(random))

        /** RFC 9180 base-mode single-shot open in the suite `deviceauthnprotocol/hpke.go` pins. */
        fun openBase(
            enc: ByteArray,
            ciphertext: ByteArray,
            recipient: AsymmetricCipherKeyPair,
            info: ByteArray,
            aad: ByteArray,
        ): ByteArray = try {
            suite().setupBaseR(enc, recipient, info).open(aad, ciphertext)
        } catch (e: InvalidCipherTextException) {
            throw GeneralSecurityException("The sealed PIN secret could not be opened.", e)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("The sealed PIN secret is malformed.", e)
        } catch (e: IllegalStateException) {
            throw GeneralSecurityException("The sealed PIN secret is malformed.", e)
        }

        fun suite(): HPKE =
            HPKE(HPKE.mode_base, HPKE.kem_X25519_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
    }
}
