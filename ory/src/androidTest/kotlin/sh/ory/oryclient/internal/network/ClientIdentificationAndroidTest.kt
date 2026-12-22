package sh.ory.oryclient.internal.network

import android.os.Build
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientIdentificationAndroidTest {

    @Test
    fun namesTheAndroidReleaseOfTheDevice() {
        // When
        val value = ClientIdentification.headerValue()

        // Then
        assertEquals("ory-client-kotlin/$CLIENT_VERSION (Android ${Build.VERSION.RELEASE})", value)
    }
}
