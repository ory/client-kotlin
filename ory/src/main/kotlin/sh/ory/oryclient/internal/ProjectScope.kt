package sh.ory.oryclient.internal

import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Derives a storage-name suffix for a project, so clients configured for different
 * projects in one app never read or overwrite each other's state.
 *
 * The path is part of the scope because self-hosted deployments can serve several
 * projects from one host under different paths. The result is hashed because
 * SharedPreferences names become file names and cannot contain a path separator.
 */
internal object ProjectScope {

    fun of(projectUrl: String): String {
        val url = requireNotNull(projectUrl.toHttpUrlOrNull()) {
            "projectUrl must be a valid http(s) URL, got: \"$projectUrl\"."
        }
        val normalized = "${url.scheme}://${url.host}:${url.port}${url.encodedPath.trimEnd('/')}"
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
