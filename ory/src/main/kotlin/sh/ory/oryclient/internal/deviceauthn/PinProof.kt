package sh.ory.oryclient.internal.deviceauthn

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object PinProof {

    private val DOMAIN = "ory/deviceauthn/pin-proof/v1".toByteArray(Charsets.US_ASCII)

    /** Ory's `pin_proof`: HMAC-SHA256(pin_secret, domain ‖ client_key_id ‖ nonce), as `deviceauthnprotocol/pin.go`. */
    fun compute(pinSecret: ByteArray, clientKeyId: String, nonce: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(pinSecret, "HmacSHA256"))
            update(DOMAIN)
            update(clientKeyId.toByteArray(Charsets.US_ASCII))
            doFinal(nonce)
        }
}
