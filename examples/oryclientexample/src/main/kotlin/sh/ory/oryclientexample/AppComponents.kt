package sh.ory.oryclientexample

import android.content.Context
import sh.ory.oryclient.OryClient
import sh.ory.oryclient.OryClientConfiguration

/**
 * Composition root for the example app. Holds the single [OryClient] the
 * whole app shares.
 */
object AppComponents {

    // Set your project URL with the `oryProjectUrl` Gradle property, for example in
    // ~/.gradle/gradle.properties: oryProjectUrl=https://<slug>.projects.oryapis.com
    private const val PROJECT_URL = BuildConfig.ORY_PROJECT_URL

    @Volatile
    private var client: OryClient? = null

    fun oryClient(context: Context): OryClient =
        client ?: synchronized(this) {
            client ?: OryClient(
                OryClientConfiguration(context.applicationContext, PROJECT_URL),
            ).also { client = it }
        }
}
