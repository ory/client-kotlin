package sh.ory.oryclient.internal.deviceauthn

import java.security.MessageDigest

internal object DeviceKeyIds {
    /** Ory's `client_key_id`: the lowercase-hex SHA-256 of the key's SubjectPublicKeyInfo DER. */
    fun of(publicKey: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(publicKey).joinToString("") { "%02x".format(it) }
}
