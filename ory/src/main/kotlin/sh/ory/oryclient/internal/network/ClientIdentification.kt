package sh.ory.oryclient.internal.network

import android.os.Build

/**
 * Identifies this library to Ory in the [HEADER] header, so Ory can see which
 * client versions still call the API. The value holds no user or device
 * identifier; the install has its own header, [InstallationIdStore.HEADER].
 */
internal object ClientIdentification {
    const val HEADER: String = "Ory-Client"

    /**
     * For example `ory-client-kotlin/0.1.0 (Android 16)`. [CLIENT_VERSION] is
     * generated from the `version` line of the library's build script.
     */
    fun headerValue(androidRelease: String = Build.VERSION.RELEASE): String =
        // OkHttp rejects a header value with characters outside printable ASCII, and a device
        // that is not CTS-certified can report any string as its release.
        "ory-client-kotlin/$CLIENT_VERSION (Android ${androidRelease.filter { it in ' '..'~' }.trim()})"
}
