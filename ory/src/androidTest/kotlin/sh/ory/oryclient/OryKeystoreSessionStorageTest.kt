package sh.ory.oryclient

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import sh.ory.oryclient.internal.ProjectScope

class OryKeystoreSessionStorageTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alias = "test.${UUID.randomUUID()}"
    private val fileName = "test-file-$alias"
    private val file = context.noBackupFilesDir.resolve(fileName)

    private val storage = OryKeystoreSessionStorage(
        context = context,
        keyAlias = alias,
        fileName = fileName,
    )

    @AfterTest
    fun tearDown() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    @Test
    fun emptyStoreYieldsNull() = runTest {
        assertNull(storage.sessionToken())
    }

    @Test
    fun storedTokenRoundTrips() = runTest {
        storage.store("ory_st_roundtrip")

        assertEquals("ory_st_roundtrip", storage.sessionToken())
    }

    @Test
    fun storingAgainReplacesTheToken() = runTest {
        storage.store("first")
        storage.store("second")

        assertEquals("second", storage.sessionToken())
    }

    @Test
    fun clearRemovesTheToken() = runTest {
        storage.store("ory_st_gone")
        storage.clear()

        assertNull(storage.sessionToken())
    }

    @Test
    fun unreadableCiphertextSelfHealsToSignedOut() = runTest {
        storage.store("ory_st_valid")
        // A well-formed Base64 value that is not a real ciphertext, so
        // decryption fails with an AEAD tag mismatch and must self-heal to
        // signed-out. Encoded at runtime so no secret-shaped literal sits in
        // the source.
        val corruptedCiphertext = Base64.getEncoder().encodeToString("not a real ciphertext".toByteArray())
        file.writeText(corruptedCiphertext)

        assertNull(storage.sessionToken())
        assertNull(storage.sessionToken(), "the broken entry is removed, not retried")
    }

    @Test
    fun ciphertextWithoutItsKeySelfHealsToSignedOut() = runTest {
        // Given a stored token whose Keystore key is gone, as after a restore from backup on a new device
        storage.store("ory_st_restored")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

        // When a new storage instance reads it
        val restored = OryKeystoreSessionStorage(context, alias, fileName)

        // Then the user is signed out, the unreadable entry is removed, and reading creates no key
        assertNull(restored.sessionToken())
        assertFalse(file.exists())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
    }

    @Test
    fun ciphertextThatFailsAuthenticationSelfHealsToSignedOut() = runTest {
        // Given a stored entry of the right shape whose authentication tag does not match
        storage.store("ory_st_valid")
        val tampered = ByteArray(12 + 32).also { SecureRandom().nextBytes(it) }
        file.writeText(Base64.getEncoder().encodeToString(tampered))

        // When it is read
        val token = storage.sessionToken()

        // Then the user is signed out and the entry is removed
        assertNull(token)
        assertFalse(file.exists())
    }

    @Test
    fun failingKeyLoadThrowsAndKeepsTheToken() = runTest {
        // Given a stored token and a Keystore that fails to load
        storage.store("ory_st_kept")
        val failing = OryKeystoreSessionStorage(context, alias, fileName) {
            throw KeyStoreException("Keystore unavailable")
        }

        // When the token is read through the failing Keystore
        assertFailsWith<KeyStoreException> { failing.sessionToken() }

        // Then the token survives and reads once the Keystore works again
        assertEquals("ory_st_kept", OryKeystoreSessionStorage(context, alias, fileName).sessionToken())
    }

    @Test
    fun storagesForDifferentProjectsKeepSeparateTokens() = runTest {
        // Given two projects on one host, as a self-hosted deployment may serve them
        val host = "https://${UUID.randomUUID()}.example.com"
        val alpha = OryKeystoreSessionStorage(context, "$host/alpha")
        val beta = OryKeystoreSessionStorage(context, "$host/beta")
        try {
            // When only the first project signs in
            alpha.store("ory_st_alpha")

            // Then the second project sees no session
            assertNull(beta.sessionToken())

            // When the second project signs in and its user signs out
            beta.store("ory_st_beta")
            beta.clear()

            // Then the first project's token is untouched
            assertEquals("ory_st_alpha", alpha.sessionToken())
        } finally {
            alpha.clear()
            beta.clear()
        }
    }

    @Test
    fun aTokenFromVersion010StaysSignedIn() = runTest {
        // Given a token as version 0.1.0 stored it for a project
        val url = "https://${UUID.randomUUID()}.example.com"
        val name = "sh.ory.oryclient.${ProjectScope.of(url)}"
        val keyAlias = "sh.ory.oryclient.session.${ProjectScope.of(url)}"
        val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        preferences.edit().putString("session_token", encryptLikeVersion010("ory_st_old", keyAlias)).commit()

        try {
            // Then the user is still signed in, now and after a restart
            assertEquals("ory_st_old", OryKeystoreSessionStorage(context, url).sessionToken())
            assertEquals("ory_st_old", OryKeystoreSessionStorage(context, url).sessionToken())

            // And only the file holds the token
            assertTrue(context.noBackupFilesDir.resolve(name).exists())
            assertFalse(context.getSharedPreferences(name, Context.MODE_PRIVATE).contains("session_token"))
        } finally {
            context.deleteSharedPreferences(name)
            context.noBackupFilesDir.resolve(name).delete()
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(keyAlias)
        }
    }

    private fun encryptLikeVersion010(token: String, keyAlias: String): String {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, generator.generateKey())
        val ciphertext = cipher.doFinal(token.toByteArray())
        return Base64.getEncoder().encodeToString(cipher.iv + ciphertext)
    }
}
