package sh.ory.oryclient.internal.deviceauthn

import java.io.ByteArrayInputStream
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidKeystoreDeviceKeysTest {

    private val keys = AndroidKeystoreDeviceKeys()
    private val alias = "test.device.${UUID.randomUUID()}"

    @AfterTest
    fun tearDown() {
        keys.delete(alias)
    }

    @Test
    fun aNewKeyComesWithAnAttestationChainLeafFirst() {
        val key = keys.create(alias, challenge = ByteArray(32) { it.toByte() }, biometric = false)

        val chain = key.certificateChain.map(::certificate)
        assertTrue(chain.size >= 2, "Ory needs the leaf and at least one issuer")
        assertContentEquals(chain.first().publicKey.encoded, key.publicKey)
        assertNotNull(chain.first().getExtensionValue(KEY_DESCRIPTION_OID), "the leaf carries the key description")
        assertContentEquals(key.publicKey, keys.publicKey(alias))
    }

    @Test
    fun theKeySignsWhatItsPublicKeyVerifies() {
        val key = keys.create(alias, challenge = ByteArray(32), biometric = false)
        val nonce = "nonce".toByteArray()

        val signature = keys.signer(alias).run {
            update(nonce)
            sign()
        }

        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(certificate(key.certificateChain.first()).publicKey)
            update(nonce)
        }
        assertTrue(verifier.verify(signature))
    }

    @Test
    fun aDeletedKeyIsGone() {
        keys.create(alias, challenge = ByteArray(32), biometric = false)

        keys.delete(alias)

        assertNull(keys.publicKey(alias))
    }

    private fun certificate(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate

    private companion object {
        const val KEY_DESCRIPTION_OID = "1.3.6.1.4.1.11129.2.1.17"
    }
}
