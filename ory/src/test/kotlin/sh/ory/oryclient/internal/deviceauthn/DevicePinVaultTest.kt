@file:OptIn(ExperimentalStdlibApi::class)

package sh.ory.oryclient.internal.deviceauthn

import java.security.GeneralSecurityException
import java.security.UnrecoverableKeyException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import sh.ory.oryclient.internal.network.OryJson
import sh.ory.oryclient.support.FakePinSealingKeys

class DevicePinVaultTest {

    private val sealingKeys = FakePinSealingKeys()
    private val vault = DevicePinVault(sealingKeys, sealingKeyAliasPrefix = "scope.pin.")

    @Test
    fun `the right PIN unlocks the sealed secret`() {
        // Given a secret sealed under a PIN
        val secret = secret()
        val protected = vault.seal(secret.copyOf(), pin("1234"))

        // When the same PIN unlocks it
        val unlocked = vault.unlock(protected, pin("1234"))

        // Then the secret comes back
        assertContentEquals(secret, unlocked)
    }

    @Test
    fun `a wrong PIN unlocks other bytes of the same size without failing`() {
        // Given a secret sealed under a PIN
        val secret = secret()
        val protected = vault.seal(secret.copyOf(), pin("1234"))

        // When another PIN unlocks it
        val unlocked = vault.unlock(protected, pin("9999"))

        // Then the result looks like a secret but is not the secret
        assertEquals(secret.size, unlocked.size)
        assertFalse(secret.contentEquals(unlocked))
    }

    @Test
    fun `every seal uses a new salt, IVs and sealing key`() {
        // Given the same secret and PIN sealed twice
        val first = vault.seal(secret(), pin("1234"))
        val second = vault.seal(secret(), pin("1234"))

        // Then nothing that keys or seeds a cipher repeats
        assertFalse(first.salt.contentEquals(second.salt))
        assertFalse(first.ctrIv.contentEquals(second.ctrIv))
        assertFalse(first.gcmIv.contentEquals(second.gcmIv))
        assertFalse(first.sealed.contentEquals(second.sealed))
        assertTrue(first.sealingKeyAlias != second.sealingKeyAlias)
        assertTrue(first.sealingKeyAlias.startsWith("scope.pin."))
        assertEquals(setOf(first.sealingKeyAlias, second.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a seal records format version 1 and its Argon2id parameters`() {
        val protected = vault.seal(secret(), pin("1234"))

        assertEquals(1, protected.version)
        assertEquals(16, protected.salt.size)
        assertEquals(16, protected.ctrIv.size)
        assertEquals(12, protected.gcmIv.size)
        assertEquals(2, protected.argon2Iterations)
        assertEquals(65_536, protected.argon2MemoryKiB)
        assertEquals(1, protected.argon2Parallelism)
        assertEquals(32 + 16, protected.sealed.size)
    }

    @Test
    fun `the sealed secret survives a JSON round trip`() {
        // Given sealed material
        val secret = secret()
        val protected = vault.seal(secret.copyOf(), pin("1234"))

        // When it is stored as JSON and read back
        val json = OryJson.encodeToString(ProtectedPinSecret.serializer(), protected)
        val restored = OryJson.decodeFromString(ProtectedPinSecret.serializer(), json)

        // Then it has the format's keys and still unlocks
        assertEquals(
            setOf(
                "version", "salt", "ctr_iv", "argon2_iterations", "argon2_memory_kib",
                "argon2_parallelism", "sealing_key_alias", "gcm_iv", "sealed",
            ),
            OryJson.parseToJsonElement(json).jsonObject.keys,
        )
        assertContentEquals(secret, vault.unlock(restored, pin("1234")))
    }

    @Test
    fun `material without its sealing key is unusable`() {
        // Given sealed material whose sealing key is gone
        val protected = vault.seal(secret(), pin("1234"))
        vault.deleteSealingKey(protected)

        // When the right PIN unlocks it
        // Then it fails as unusable, not as a wrong PIN
        assertFailsWith<PinSecretUnusable> { vault.unlock(protected, pin("1234")) }
        assertEquals(listOf(protected.sealingKeyAlias), sealingKeys.deleted)
    }

    @Test
    fun `a Keystore error that a later attempt can get past is not unusable material`() {
        // Given sealed material whose sealing key the Keystore cannot hand out right now
        val protected = vault.seal(secret(), pin("1234"))
        val busy = UnrecoverableKeyException("Keystore busy")
        sealingKeys.getError = busy

        // When the right PIN unlocks it
        // Then the Keystore error passes through, so the client keeps the key
        assertSame(busy, assertFailsWith<UnrecoverableKeyException> { vault.unlock(protected, pin("1234")) })
        assertTrue(sealingKeys.deleted.isEmpty())
    }

    @Test
    fun `material that does not authenticate under its sealing key is unusable`() {
        val protected = vault.seal(secret(), pin("1234"))
        val tampered = protected.copy(sealed = protected.sealed.copyOf().also { it[0] = (it[0] + 1).toByte() })

        assertFailsWith<PinSecretUnusable> { vault.unlock(tampered, pin("1234")) }
    }

    @Test
    fun `material of an unknown format version is unusable`() {
        val protected = vault.seal(secret(), pin("1234"))

        assertFailsWith<PinSecretUnusable> { vault.unlock(protected.copy(version = 2), pin("1234")) }
    }

    @Test
    fun `material with a damaged header is unusable`() {
        // Given sealed material whose unauthenticated header fields are damaged
        val protected = vault.seal(secret(), pin("1234"))
        val damaged = listOf(
            protected.copy(salt = ByteArray(8)),
            protected.copy(ctrIv = ByteArray(8)),
            protected.copy(gcmIv = ByteArray(16)),
            protected.copy(argon2Iterations = 0),
            protected.copy(argon2MemoryKiB = Int.MAX_VALUE),
            protected.copy(argon2Parallelism = 0),
        )

        // When the right PIN unlocks each of them
        // Then each fails as unusable, so the client offers enrollment again
        damaged.forEach { assertFailsWith<PinSecretUnusable> { vault.unlock(it, pin("1234")) } }
    }

    @Test
    fun `an empty PIN is rejected`() {
        val protected = vault.seal(secret(), pin("1234"))

        assertFailsWith<IllegalArgumentException> { vault.seal(secret(), ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { vault.unlock(protected, ByteArray(0)) }
        assertEquals(setOf(protected.sealingKeyAlias), sealingKeys.aliases)
    }

    @Test
    fun `a seal that fails after creating its sealing key deletes the key`() {
        // Given sealing keys the cipher rejects
        sealingKeys.createUnusableKeys = true

        // When a secret is sealed
        assertFailsWith<GeneralSecurityException> { vault.seal(secret(), pin("1234")) }

        // Then no sealing key is left behind
        assertTrue(sealingKeys.aliases.isEmpty())
        assertEquals(1, sealingKeys.deleted.size)
    }

    @Test
    fun `sealing zeroes the PIN and the secret it was given`() {
        val pin = pin("1234")
        val secret = secret()

        vault.seal(secret, pin)

        assertTrue(pin.all { it == 0.toByte() })
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test
    fun `unlocking zeroes the PIN, also when the material is unusable`() {
        val protected = vault.seal(secret(), pin("1234"))
        val pin = pin("1234")
        val unusablePin = pin("1234")

        vault.unlock(protected, pin)
        vault.deleteSealingKey(protected)
        assertFailsWith<PinSecretUnusable> { vault.unlock(protected, unusablePin) }

        assertTrue(pin.all { it == 0.toByte() })
        assertTrue(unusablePin.all { it == 0.toByte() })
    }

    @Test
    fun `the derived PIN key is zeroed once used`() {
        var derived = ByteArray(0)

        DevicePinVault.withPinKey(pin("1234"), ByteArray(16), 1, 8, 1) { derived = it }

        assertEquals(32, derived.size)
        assertTrue(derived.all { it == 0.toByte() })
    }

    @Test
    fun `the PIN key derivation matches the reference Argon2id`() {
        // Given the reference vector the iOS client pins, from the P-H-C argon2 CLI:
        // echo -n "1234" | argon2 "0123456789abcdef" -id -t 2 -k 65536 -p 1 -l 32 -r
        val salt = "0123456789abcdef".toByteArray()

        // When the vault derives the key with its parameters
        val key = DevicePinVault.withPinKey(
            pin("1234"),
            salt,
            DevicePinVault.ITERATIONS,
            DevicePinVault.MEMORY_KIB,
            DevicePinVault.PARALLELISM,
        ) { it.toHexString() }

        // Then it is the reference output
        assertEquals("01c7b57b78e5acc679dae4ae9fcd60132c831c8b50d52af22b779d68c10df0e1", key)
    }

    @Test
    fun `the CTR layer matches the NIST SP 800-38A AES-256-CTR vector`() {
        // Given F.5.5 CTR-AES256.Encrypt, whose four blocks also check the counter increment
        val key = "603deb1015ca71be2b73aef0857d77811f352c073b6108d72d9810a30914dff4".hexToByteArray()
        val iv = "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff".hexToByteArray()
        val plaintext = (
            "6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51" +
                "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710"
            ).hexToByteArray()

        // When it is encrypted and decrypted
        val ciphertext = DevicePinVault.aesCtr(key, iv, plaintext)

        // Then the ciphertext is the vector's, and decryption is the same operation
        assertEquals(
            "601ec313775789a5b7a7f504bbf3d228f443e3ca4d62b59aca84e990cacaf5c5" +
                "2b0930daa23de94ce87017ba2d84988ddfc9c58db67aada613c2dd08457941a6",
            ciphertext.toHexString(),
        )
        assertContentEquals(plaintext, DevicePinVault.aesCtr(key, iv, ciphertext))
    }

    private fun secret(): ByteArray = ByteArray(32) { (it * 7 + 1).toByte() }

    private fun pin(value: String): ByteArray = value.toByteArray()

    private fun ProtectedPinSecret.copy(
        version: Int = this.version,
        salt: ByteArray = this.salt,
        ctrIv: ByteArray = this.ctrIv,
        argon2Iterations: Int = this.argon2Iterations,
        argon2MemoryKiB: Int = this.argon2MemoryKiB,
        argon2Parallelism: Int = this.argon2Parallelism,
        gcmIv: ByteArray = this.gcmIv,
        sealed: ByteArray = this.sealed,
    ) = ProtectedPinSecret(
        version = version,
        salt = salt,
        ctrIv = ctrIv,
        argon2Iterations = argon2Iterations,
        argon2MemoryKiB = argon2MemoryKiB,
        argon2Parallelism = argon2Parallelism,
        sealingKeyAlias = sealingKeyAlias,
        gcmIv = gcmIv,
        sealed = sealed,
    )
}
