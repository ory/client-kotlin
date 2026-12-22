package sh.ory.oryclient.internal.deviceauthn

import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidKeystorePinSealingKeysTest {

    private val sealingKeys = AndroidKeystorePinSealingKeys()
    private val prefix = "test.pin.${UUID.randomUUID()}."
    private val vault = DevicePinVault(sealingKeys, sealingKeyAliasPrefix = prefix)
    private val sealedAliases = mutableListOf<String>()

    @AfterTest
    fun tearDown() {
        sealedAliases.forEach(sealingKeys::delete)
    }

    @Test
    fun theRightPinUnlocksWhatTheKeystoreSealed() {
        // Given a secret sealed under a Keystore sealing key
        val secret = ByteArray(32) { it.toByte() }
        val protected = vault.seal(secret.copyOf(), "1234".toByteArray()).also { sealedAliases += it.sealingKeyAlias }

        // When the same PIN unlocks it
        val unlocked = vault.unlock(protected, "1234".toByteArray())

        // Then the secret comes back, and the key lives in the Keystore under the vault's prefix
        assertContentEquals(secret, unlocked)
        assertNotNull(sealingKeys.get(protected.sealingKeyAlias))
        assertTrue(protected.sealingKeyAlias.startsWith(prefix))
    }

    @Test
    fun deletingTheSealingKeyMakesTheMaterialUnusable() {
        // Given sealed material whose Keystore key was deleted
        val protected = vault.seal(ByteArray(32) { 1 }, "1234".toByteArray()).also { sealedAliases += it.sealingKeyAlias }
        vault.deleteSealingKey(protected)

        // When the right PIN unlocks it
        // Then it fails as unusable
        assertNull(sealingKeys.get(protected.sealingKeyAlias))
        assertFailsWith<PinSecretUnusable> { vault.unlock(protected, "1234".toByteArray()) }
    }
}
