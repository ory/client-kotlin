package sh.ory.oryclient.internal.deviceauthn

import androidx.biometric.BiometricPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import sh.ory.oryclient.OryClientException

class BiometricPromptErrorTest {

    @Test
    fun `a prompt the user or the system closed is cancelled`() {
        listOf(
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED,
        ).forEach { code ->
            assertIs<OryClientException.DeviceAuthentication.Cancelled>(biometricPromptError(code, "closed"))
        }
    }

    @Test
    fun `biometrics that cannot be used now are unavailable`() {
        listOf(
            BiometricPrompt.ERROR_LOCKOUT,
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
            BiometricPrompt.ERROR_NO_BIOMETRICS,
            BiometricPrompt.ERROR_HW_NOT_PRESENT,
            BiometricPrompt.ERROR_HW_UNAVAILABLE,
        ).forEach { code ->
            assertIs<OryClientException.DeviceAuthentication.BiometricsUnavailable>(biometricPromptError(code, "unavailable"))
        }
    }

    @Test
    fun `any other error fails with the system's message`() {
        val error = biometricPromptError(BiometricPrompt.ERROR_VENDOR, "The sensor is dirty.")

        assertEquals("The sensor is dirty.", assertIs<OryClientException.DeviceAuthentication.Failed>(error).cause?.message)
    }
}
