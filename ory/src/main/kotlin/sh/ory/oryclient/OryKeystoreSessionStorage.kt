package sh.ory.oryclient

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.ory.oryclient.internal.NoBackupFile
import sh.ory.oryclient.internal.ProjectScope

/**
 * The default [OrySessionStorage]: the token is encrypted with an AES-GCM key
 * that lives in the Android Keystore (hardware-backed where available) and
 * never leaves it; the ciphertext sits in a file in [Context.getNoBackupFilesDir],
 * which Auto Backup and a transfer to a new device leave out.
 *
 * A ciphertext whose key is gone, that is malformed, or that fails
 * authentication means "no session": it is removed and `null` is returned.
 * Any other Keystore failure, such as a Keystore that is temporarily
 * unavailable, throws and keeps the token, so it does not sign the user out.
 *
 * ```kotlin
 * val storage = OryKeystoreSessionStorage(context, projectUrl)          // scoped to the project
 * val custom = OryKeystoreSessionStorage(context, "acme.key", "acme")   // names you manage
 * ```
 *
 * Version 0.1.0 kept the ciphertext in SharedPreferences. A storage with the same
 * names moves it to the file on first use, so users stay signed in.
 */
public class OryKeystoreSessionStorage internal constructor(
    context: Context,
    private val keyAlias: String,
    fileName: String,
    private val loadKeyStore: () -> KeyStore,
) : OrySessionStorage {

    /**
     * Creates a storage under a Keystore key alias and a file name you choose.
     *
     * Use this only when you manage the storage layout yourself. Keeping both names
     * unique per Ory project is then your responsibility: two clients given the same
     * names share one token. Prefer the `projectUrl` constructor.
     *
     * @param context Any context; only its application context is kept.
     * @param keyAlias The Android Keystore alias of the AES key that encrypts the token.
     * @param fileName The name of the file in [Context.getNoBackupFilesDir] that holds
     *   the ciphertext. Must not contain a path separator. Pass the `preferencesName`
     *   you used with version 0.1.0 to keep its token.
     */
    public constructor(context: Context, keyAlias: String, fileName: String) :
        this(context, keyAlias, fileName, ::androidKeyStore)

    /**
     * Creates a storage scoped to an Ory project.
     *
     * This is the storage [OryClientConfiguration] uses by default. The Keystore
     * key alias and the file name are derived from [projectUrl] — its
     * scheme, host, port, and path — so two clients for different projects,
     * including self-hosted deployments that share a host, never read or overwrite
     * each other's token. Pass the same URL the client is configured with.
     *
     * @param context Any context; only its application context is kept.
     * @param projectUrl The base URL of the Ory project the token belongs to.
     * @throws IllegalArgumentException if [projectUrl] is not a valid http(s) URL.
     */
    public constructor(context: Context, projectUrl: String) : this(
        context,
        KEY_ALIAS_PREFIX + ProjectScope.of(projectUrl),
        FILE_NAME_PREFIX + ProjectScope.of(projectUrl),
        ::androidKeyStore,
    )

    private val file = NoBackupFile(context, fileName, preferencesKey = "session_token")

    override suspend fun sessionToken(): String? = withContext(Dispatchers.IO) {
        val encoded = file.read()
            ?: return@withContext null
        val sealed = decodeSealedToken(encoded)
            ?: return@withContext discardCorruptedToken()
        val key = loadKeyStore().getKey(keyAlias, null) as? SecretKey
            ?: return@withContext discardCorruptedToken()
        try {
            decrypt(sealed, key)
        } catch (_: AEADBadTagException) {
            discardCorruptedToken()
        }
    }

    private fun discardCorruptedToken(): String? {
        file.clear()
        return null
    }

    override suspend fun store(sessionToken: String): Unit = withContext(Dispatchers.IO) {
        file.write(encrypt(sessionToken))
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        file.clear()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = loadKeyStore()
        (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(cipher.iv + ciphertext)
    }

    private fun decodeSealedToken(encoded: String): ByteArray? {
        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return bytes.takeIf { it.size > GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BITS / 8 }
    }

    private fun decrypt(bytes: ByteArray, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, bytes, 0, GCM_IV_LENGTH_BYTES),
        )
        val plaintext = cipher.doFinal(bytes, GCM_IV_LENGTH_BYTES, bytes.size - GCM_IV_LENGTH_BYTES)
        return String(plaintext, Charsets.UTF_8)
    }

    private companion object {
        private fun androidKeyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val KEY_ALIAS_PREFIX = "sh.ory.oryclient.session."
        private const val FILE_NAME_PREFIX = "sh.ory.oryclient."
    }
}
