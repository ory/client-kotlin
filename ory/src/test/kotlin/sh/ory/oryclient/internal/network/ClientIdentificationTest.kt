package sh.ory.oryclient.internal.network

import okhttp3.Request
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientIdentificationTest {

    @Test
    fun `the client version is the version line of the build script`() {
        // Given the line the release workflow reads
        val declared = File("build.gradle.kts").readLines()
            .firstNotNullOf { Regex("""^version = "(.*)"$""").matchEntire(it)?.groupValues?.get(1) }

        // Then
        assertEquals(declared, CLIENT_VERSION)
    }

    @Test
    fun `the header value names the Kotlin client, its version and the Android release`() {
        // When
        val value = ClientIdentification.headerValue(androidRelease = "16")

        // Then
        assertEquals("ory-client-kotlin/$CLIENT_VERSION (Android 16)", value)
    }

    @Test
    fun `characters that OkHttp rejects in a header are left out of the Android release`() {
        // Given a release string as a custom ROM can report it
        val release = "16\u00a0Ünïcode\u0007\t"

        // When
        val value = ClientIdentification.headerValue(androidRelease = release)

        // Then
        assertEquals("ory-client-kotlin/$CLIENT_VERSION (Android 16ncode)", value)
        Request.Builder().url("https://example.com").header(ClientIdentification.HEADER, value).build()
    }
}
