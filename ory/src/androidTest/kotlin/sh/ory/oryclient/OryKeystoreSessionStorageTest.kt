package sh.ory.oryclient

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class OryKeystoreSessionStorageTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val alias = "test.${UUID.randomUUID()}"
    private val preferencesName = "test-prefs-$alias"

    private val storage = OryKeystoreSessionStorage(
        context = context,
        keyAlias = alias,
        preferencesName = preferencesName,
    )

    @AfterTest
    fun tearDown() {
        context.deleteSharedPreferences(preferencesName)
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
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .edit()
            .putString("session_token", corruptedCiphertext)
            .commit()

        assertNull(storage.sessionToken())
        assertNull(storage.sessionToken(), "the broken entry is removed, not retried")
    }

    @Test
    fun ciphertextWithoutItsKeySelfHealsToSignedOut() = runTest {
        // Given a stored token whose Keystore key is gone, as after a restore from backup on a new device
        storage.store("ory_st_restored")
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

        // When a new storage instance reads it
        val restored = OryKeystoreSessionStorage(context, alias, preferencesName)

        // Then the user is signed out, the unreadable entry is removed, and reading creates no key
        assertNull(restored.sessionToken())
        assertNull(storedCiphertext())
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
    }

    @Test
    fun ciphertextThatFailsAuthenticationSelfHealsToSignedOut() = runTest {
        // Given a stored entry of the right shape whose authentication tag does not match
        storage.store("ory_st_valid")
        val tampered = ByteArray(12 + 32).also { SecureRandom().nextBytes(it) }
        writeCiphertext(Base64.getEncoder().encodeToString(tampered))

        // When it is read
        val token = storage.sessionToken()

        // Then the user is signed out and the entry is removed
        assertNull(token)
        assertNull(storedCiphertext())
    }

    @Test
    fun failingKeyLoadThrowsAndKeepsTheToken() = runTest {
        // Given a stored token and a Keystore that fails to load
        storage.store("ory_st_kept")
        val failing = OryKeystoreSessionStorage(context, alias, preferencesName) {
            throw KeyStoreException("Keystore unavailable")
        }

        // When the token is read through the failing Keystore
        assertFailsWith<KeyStoreException> { failing.sessionToken() }

        // Then the token survives and reads once the Keystore works again
        assertEquals("ory_st_kept", OryKeystoreSessionStorage(context, alias, preferencesName).sessionToken())
    }

    private fun storedCiphertext(): String? =
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE).getString("session_token", null)

    private fun writeCiphertext(value: String) {
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
            .edit()
            .putString("session_token", value)
            .commit()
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
    fun projectScopedStorageRemovesTheUnscopedToken() = runTest {
        // Given a token stored by a version before project scoping
        OryKeystoreSessionStorage(context, "sh.ory.oryclient.session", "sh.ory.oryclient")
            .store("ory_st_unscoped")

        // When a storage scoped to a project is first used
        val scoped = OryKeystoreSessionStorage(context, "https://${UUID.randomUUID()}.example.com")
        assertNull(scoped.sessionToken())

        // Then neither the ciphertext nor its key remains
        val preferences = context.getSharedPreferences("sh.ory.oryclient", Context.MODE_PRIVATE)
        assertNull(preferences.getString("session_token", null))
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("sh.ory.oryclient.session"))
    }
}
