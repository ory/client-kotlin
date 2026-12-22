package sh.ory.oryclient.internal.deviceauthn

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** The key under the alias was invalidated, for example by a newly enrolled fingerprint. */
internal class DeviceKeyInvalidated(cause: Throwable) : Exception(cause)

/** A new key's attestation certificate chain, leaf first, and its SubjectPublicKeyInfo DER. */
internal class AttestedDeviceKey(
    val certificateChain: List<ByteArray>,
    val publicKey: ByteArray,
)

/**
 * The signing keys device authentication keeps in the Android Keystore. Every key gets an alias of
 * its own, so a failed re-enrollment never replaces a key Ory still knows.
 */
internal interface DeviceKeys {
    val isAvailable: Boolean

    /**
     * Creates an EC P-256 signing key whose attestation carries [challenge]. With
     * [biometric], every signature needs the device's strong biometrics, and a new
     * fingerprint or face invalidates the key.
     */
    fun create(alias: String, challenge: ByteArray, biometric: Boolean): AttestedDeviceKey

    /** The SubjectPublicKeyInfo DER of the key under [alias], or `null` when there is none. */
    fun publicKey(alias: String): ByteArray?

    /**
     * A SHA256withECDSA signature initialized with the key, whose ASN.1 DER output Ory
     * verifies. A biometric key's signature works only after the biometric prompt unlocked it.
     *
     * @throws DeviceKeyInvalidated when the key no longer works, for example after a new
     *   fingerprint was enrolled.
     */
    fun signer(alias: String): Signature

    fun delete(alias: String)
}

internal class AndroidKeystoreDeviceKeys : DeviceKeys {

    private val keyStore: KeyStore? by lazy {
        try {
            KeyStore.getInstance(PROVIDER).apply { load(null) }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    override val isAvailable: Boolean
        get() = keyStore != null

    override fun create(alias: String, challenge: ByteArray, biometric: Boolean): AttestedDeviceKey {
        val store = requireKeyStore()
        val strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        try {
            generate(alias, challenge, biometric, strongBox)
        } catch (e: ProviderException) {
            // Devices without StrongBox reject it at generation; the TEE then holds the key.
            if (!strongBox) throw e
            generate(alias, challenge, biometric, strongBox = false)
        }
        val chain = store.getCertificateChain(alias)
            ?: throw KeyStoreException("The new device key has no attestation certificate chain.")
        return AttestedDeviceKey(
            certificateChain = chain.map { it.encoded },
            publicKey = chain.first().publicKey.encoded,
        )
    }

    override fun publicKey(alias: String): ByteArray? =
        requireKeyStore().getCertificate(alias)?.publicKey?.encoded

    override fun signer(alias: String): Signature {
        val key = requireKeyStore().getKey(alias, null) as? PrivateKey
            ?: throw KeyStoreException("No device key is stored under the alias.")
        return try {
            Signature.getInstance(SIGNATURE_ALGORITHM).apply { initSign(key) }
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw DeviceKeyInvalidated(e)
        }
    }

    override fun delete(alias: String) {
        requireKeyStore().deleteEntry(alias)
    }

    private fun generate(alias: String, challenge: ByteArray, biometric: Boolean, strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setAttestationChallenge(challenge)
            .apply {
                if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true)
                if (biometric) requireStrongBiometricsPerUse()
            }
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
            initialize(spec)
            generateKeyPair()
        }
    }

    // Every use needs strong biometrics; no device credential fallback, which a CryptoObject cannot
    // use before Android 11. Without a timeout, Android before 11 asks for biometrics per use too.
    private fun KeyGenParameterSpec.Builder.requireStrongBiometricsPerUse() {
        setUserAuthenticationRequired(true)
        setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        }
    }

    private fun requireKeyStore(): KeyStore =
        keyStore ?: throw KeyStoreException("The Android Keystore is not available.")

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val CURVE = "secp256r1"
        const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
    }
}
