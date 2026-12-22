package sh.ory.oryclient.internal.deviceauthn

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * The AES-256 keys that seal PIN material for AES-GCM in the Android Keystore. Every seal gets a
 * key of its own, so a blob is useless off this device and after its key is deleted.
 */
internal interface PinSealingKeys {
    /** Creates a key under [alias] whose cipher picks a random GCM IV on encryption. */
    fun create(alias: String): SecretKey

    /** The key under [alias], or `null` when there is none. */
    fun get(alias: String): SecretKey?

    fun delete(alias: String)
}

internal class AndroidKeystorePinSealingKeys : PinSealingKeys {

    private val keyStore: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    override fun create(alias: String): SecretKey =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            createPreferringStrongBox(alias)
        } else {
            generate(alias, strongBox = false)
        }

    override fun get(alias: String): SecretKey? = keyStore.getKey(alias, null) as? SecretKey

    override fun delete(alias: String) {
        keyStore.deleteEntry(alias)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun createPreferringStrongBox(alias: String): SecretKey = try {
        generate(alias, strongBox = true)
    } catch (_: ProviderException) {
        // Like the signing keys: some devices report a missing StrongBox as a generic ProviderException.
        generate(alias, strongBox = false)
    }

    private fun generate(alias: String, strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(strongBox)
                // Before Android 15 this flag blocks the key without a secure lock screen or after a weak biometric unlock.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) setUnlockedDeviceRequired(true)
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val KEY_SIZE_BITS = 256
    }
}
