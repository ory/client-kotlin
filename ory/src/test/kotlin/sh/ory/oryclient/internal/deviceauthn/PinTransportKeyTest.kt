@file:OptIn(ExperimentalStdlibApi::class)

package sh.ory.oryclient.internal.deviceauthn

import java.security.GeneralSecurityException
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters

class PinTransportKeyTest {

    // Re-declared so a drift in the client's constant breaks the round trip.
    private val info = "ory/deviceauthn/pin-secret/v1".toByteArray()

    private val clientKeyId = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"

    @Test
    fun `the suite opens the RFC 9180 A_1_1 base mode test vector`() {
        // Given the recipient key and the first encryption of RFC 9180, Appendix A.1.1.1
        val recipient = PinTransportKey.suite().deserializePrivateKey(
            "4612c550263fc8ad58375df3f557aac531d26850903e55a9f23f21d8534e8ac8".hexToByteArray(),
            "3948cfe0ad1ddb695d780e59077195da6c56506b027329794ab02bca80815c4d".hexToByteArray(),
        )

        // When it is opened in base mode
        val plaintext = PinTransportKey.openBase(
            enc = "37fda3567bdbd628e88668c3c8d7e97d1d1253b6d4ea6d44c150f741f1bf4431".hexToByteArray(),
            ciphertext = (
                "f938558b5d72f1a23810b4be2ab4f84331acc02fc97babc53a52ae8218a355a9" +
                    "6d8770ac83d07bea87e13c512a"
                ).hexToByteArray(),
            recipient = recipient,
            info = "4f6465206f6e2061204772656369616e2055726e".hexToByteArray(),
            aad = "436f756e742d30".hexToByteArray(),
        )

        // Then the vector's plaintext comes out
        assertEquals("Beauty is truth, truth beauty", plaintext.decodeToString())
    }

    @Test
    fun `a secret sealed to the transport key with the client key id opens`() {
        // Given a 32-byte secret sealed the way Ory seals it
        val transport = PinTransportKey.generate()
        val secret = ByteArray(32) { it.toByte() }
        val (enc, ciphertext) = seal(transport.publicKey, aad = clientKeyId, secret)

        // When the device opens it
        val opened = transport.open(enc, ciphertext, clientKeyId)

        // Then it is the secret
        assertContentEquals(secret, opened)
        assertEquals(32 + 16, ciphertext.size)
    }

    @Test
    fun `a secret sealed for another client key id does not open`() {
        // Given a secret sealed with a different AAD
        val transport = PinTransportKey.generate()
        val (enc, ciphertext) = seal(transport.publicKey, aad = "0".repeat(64), ByteArray(32))

        // When the device opens it with its own id
        // Then it fails
        assertFailsWith<GeneralSecurityException> { transport.open(enc, ciphertext, clientKeyId) }
    }

    @Test
    fun `a changed, truncated or misaddressed secret does not open`() {
        // Given a secret sealed to a transport key, which opens one secret per instance
        val privateKey = X25519PrivateKeyParameters(ByteArray(32) { 9 })
        val (enc, ciphertext) = seal(PinTransportKey(privateKey).publicKey, aad = clientKeyId, ByteArray(32))
        val tampered = ciphertext.copyOf().also { it[0] = (it[0] + 1).toByte() }
        val truncated = ciphertext.copyOf(ciphertext.size - 1)

        // When it is opened after a change in transit, or by another transport key
        // Then each fails as a security error
        assertFailsWith<GeneralSecurityException> { PinTransportKey(privateKey).open(enc, tampered, clientKeyId) }
        assertFailsWith<GeneralSecurityException> { PinTransportKey(privateKey).open(enc, truncated, clientKeyId) }
        assertFailsWith<GeneralSecurityException> { PinTransportKey.generate().open(enc, ciphertext, clientKeyId) }
        // And the untouched secret still opens for its own key
        assertContentEquals(ByteArray(32), PinTransportKey(privateKey).open(enc, ciphertext, clientKeyId))
    }

    @Test
    fun `a malformed encapsulated key fails as a security error`() {
        val transport = PinTransportKey.generate()

        assertFailsWith<GeneralSecurityException> { transport.open(ByteArray(5), ByteArray(48), clientKeyId) }
    }

    @Test
    fun `a transport key opens one secret only`() {
        // Given a transport key that opened its secret
        val transport = PinTransportKey.generate()
        val (enc, ciphertext) = seal(transport.publicKey, aad = clientKeyId, ByteArray(32))
        transport.open(enc, ciphertext, clientKeyId)

        // When it is used again
        // Then it refuses
        assertFailsWith<IllegalStateException> { transport.open(enc, ciphertext, clientKeyId) }
    }

    @Test
    fun `every transport key is new and its public key is the raw 32 bytes`() {
        val first = PinTransportKey.generate()
        val second = PinTransportKey.generate()

        assertEquals(32, first.publicKey.size)
        assertFalse(first.publicKey.contentEquals(second.publicKey))
    }

    @Test
    fun `the enrollment challenge is the SHA-256 of the nonce and the transport public key`() {
        // Given a transport key from a known private key and a nonce
        val transport = PinTransportKey(X25519PrivateKeyParameters(ByteArray(32) { 7 }))
        val nonce = ByteArray(32) { (it * 3).toByte() }

        // When the enrollment challenge is built
        val challenge = transport.enrollmentChallenge(nonce)

        // Then it hashes nonce ‖ transport_public_key
        assertContentEquals(MessageDigest.getInstance("SHA-256").digest(nonce + transport.publicKey), challenge)
    }

    @Test
    fun `the rotation challenge is the nonce and the transport public key, not hashed`() {
        val transport = PinTransportKey(X25519PrivateKeyParameters(ByteArray(32) { 7 }))
        val nonce = ByteArray(32) { (it * 3).toByte() }

        val challenge = transport.rotationChallenge(nonce)

        assertContentEquals(nonce + transport.publicKey, challenge)
        assertFalse(challenge.contentEquals(transport.enrollmentChallenge(nonce)))
    }

    private fun seal(publicKey: ByteArray, aad: String, secret: ByteArray): Pair<ByteArray, ByteArray> {
        val suite = PinTransportKey.suite()
        val sender = suite.setupBaseS(suite.deserializePublicKey(publicKey), info)
        return sender.encapsulation to sender.seal(aad.toByteArray(), secret)
    }
}
