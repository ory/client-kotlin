@file:OptIn(ExperimentalStdlibApi::class)

package sh.ory.oryclient.internal.deviceauthn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PinProofTest {

    @Test
    fun `the proof matches Ory's frozen vector`() {
        // Given the inputs of kratos/kratos/internal/deviceauthn/deviceauthnprotocol/testdata/pin_vectors.json
        val pinSecret = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f".hexToByteArray()
        val nonce = "a1b2c3d4e5f600112233445566778899".hexToByteArray()

        // When the device computes the proof
        val proof = PinProof.compute(pinSecret, "cki_deviceauthn_test_vector_v1", nonce)

        // Then it is the frozen pin_proof
        assertEquals("356480766db6e46a5faa133dea899e087add24ebed414923e1a154c582b438f0", proof.toHexString())
    }

    @Test
    fun `the proof depends on every input`() {
        val secret = ByteArray(32) { 3 }
        val nonce = "nonce".toByteArray()
        val base = PinProof.compute(secret, "key", nonce).toHexString()

        assertNotEquals(base, PinProof.compute(secret, "other", nonce).toHexString())
        assertNotEquals(base, PinProof.compute(secret, "key", "other".toByteArray()).toHexString())
        assertNotEquals(base, PinProof.compute(ByteArray(32) { 4 }, "key", nonce).toHexString())
    }
}
