package sh.ory.oryclient.internal.deviceauthn

import java.util.Base64
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import sh.ory.oryclient.support.Fixtures

/**
 * Decodes the records on users' devices. Never edit the `stored-device-key-*` fixtures: a failure
 * here means that those users would have to enroll their device again.
 */
class StoredDeviceKeyRecordTest {

    @Test
    fun `a stored PIN record decodes`() {
        // Given a record an earlier version stored
        val json = Fixtures.load("stored-device-key-v1-pin")

        // When this version reads it
        val record = assertNotNull(DeviceKeyRecord.decode(json))

        // Then every field has its value
        assertEquals(1, record.schemaVersion)
        assertEquals("fb81df1c9fe83bf12600b85f65ca7e7b78e62a98c85de7bea1b8d5d557182a1a", record.clientKeyId)
        assertEquals("$SCOPE.key.0c3d7c1e-52c5-4a0e-9c55-6c1f1f2f7a10", record.keyAlias)
        assertEquals("pin", record.userVerification)
        assertEquals("7f1d2c3b-4a59-4687-9786-a5b4c3d2e1f0", record.identityId)
        val pinSecret = assertNotNull(record.pinSecret)
        assertEquals(1, pinSecret.version)
        assertContentEquals(base64("SUXgUprSIDtj0gPtuOWk3w=="), pinSecret.salt)
        assertContentEquals(base64("4olVX9dSNp0wjgtrabqBlA=="), pinSecret.ctrIv)
        assertEquals(2, pinSecret.argon2Iterations)
        assertEquals(65_536, pinSecret.argon2MemoryKiB)
        assertEquals(1, pinSecret.argon2Parallelism)
        assertEquals("$SCOPE.pin.1a796688-7f89-457c-9846-8b7df175f46d", pinSecret.sealingKeyAlias)
        assertContentEquals(base64("uzMtjXofJ+YCLIS5"), pinSecret.gcmIv)
        assertContentEquals(base64("rp60SRFhpGIh6IJzQz0lG8OL1SDhGNa0c7mDJzeD1K+Q7FnigiHVdgJwVd8tYOiy"), pinSecret.sealed)
    }

    @Test
    fun `the PIN secret of a stored record unlocks`() {
        // Given a stored record and the key that sealed its secret
        val record = assertNotNull(DeviceKeyRecord.decode(Fixtures.load("stored-device-key-v1-pin")))
        val protected = assertNotNull(record.pinSecret)
        val vault = DevicePinVault(FixtureSealingKeys, sealingKeyAliasPrefix = "$SCOPE.pin.")

        // When the user enters the PIN
        val secret = vault.unlock(protected, "2580".toByteArray())

        // Then the secret sealed with the record comes back
        assertContentEquals(ByteArray(32) { it.toByte() }, secret)
    }

    @Test
    fun `a stored biometric record decodes`() {
        val record = DeviceKeyRecord.decode(Fixtures.load("stored-device-key-v1-biometric"))

        assertEquals(
            DeviceKeyRecord(
                schemaVersion = 1,
                clientKeyId = "fdf0f7f98ffaf8af9db14520907405906d36c3e85a7c1aebe0365785114a1993",
                keyAlias = "$SCOPE.key.9a4be6d2-0f3e-4b57-8f0b-2d1c7e5a6b43",
                userVerification = "platform",
                identityId = "7f1d2c3b-4a59-4687-9786-a5b4c3d2e1f0",
                pinSecret = null,
            ),
            record,
        )
    }

    @Test
    fun `a record of an unknown schema version reads as none`() {
        // Given a record a later version stored in a format this version does not know
        val unknownVersion = DeviceKeyRecord.SCHEMA_VERSION + 1
        val json = Fixtures.load("stored-device-key-v1-biometric")
            .replace("\"schema_version\": 1", "\"schema_version\": $unknownVersion")

        // When this version reads it
        // Then it is not misread, and the device counts as not enrolled
        assertNull(DeviceKeyRecord.decode(json))
    }

    private fun base64(value: String): ByteArray = Base64.getDecoder().decode(value)

    /** Holds the software key that sealed the PIN secret in the fixture. */
    private object FixtureSealingKeys : PinSealingKeys {
        override fun create(alias: String): SecretKey = error("The fixture is never sealed again.")

        override fun get(alias: String): SecretKey = SecretKeySpec(ByteArray(32) { 1 }, "AES")

        override fun delete(alias: String) = Unit
    }

    private companion object {
        const val SCOPE = "sh.ory.oryclient.device.ffcb92a7387d48dc67c4e48b396ec04fe477bb7fa877edbcd8a0486177337541"
    }
}
