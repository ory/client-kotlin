package sh.ory.oryclient

import android.content.Context
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import sh.ory.oryclient.internal.deviceauthn.BiometricPromptText

/**
 * Configuration for [OryClient].
 *
 * The constructors take what every client needs. Optional settings go in the
 * trailing [Options] block:
 *
 * ```kotlin
 * val configuration = OryClientConfiguration(context, "https://<slug>.projects.oryapis.com") {
 *     okHttpClient = appOkHttpClient
 * }
 * ```
 *
 * The configuration is immutable once created.
 *
 * @property projectUrl Base URL of the Ory project, for example
 *   `https://<slug>.projects.oryapis.com`. For a self-hosted server, it must have
 *   the same origin (scheme, host and port) as `serve.public.base_url`, or the
 *   client refuses to submit flows. It must use `https`. `http` works only for a
 *   server on the same machine: `localhost`, `127.0.0.1`, `[::1]`, and `10.0.2.2`,
 *   the emulator's address of the computer it runs on.
 * @property sessionStorage Where the session token is persisted.
 * @property okHttpClient The base [OkHttpClient] set in [Options.okHttpClient],
 *   or `null` when the client creates its own.
 * @property pinPolicy The rule a PIN must follow before the client enrolls a
 *   device key with it or sets it as the new PIN with
 *   [OryDeviceManagement.resetDevicePIN], set in [Options.pinPolicy].
 * @property sendsInstallationId Whether requests carry the installation ID
 *   header, set in [Options.sendsInstallationId].
 */
public class OryClientConfiguration(
    public val projectUrl: String,
    public val sessionStorage: OrySessionStorage,
    configure: Options.() -> Unit = {},
) {
    /**
     * Uses [OryKeystoreSessionStorage], the secure default, scoped to [projectUrl]
     * so clients for different Ory projects in one app keep separate sessions.
     *
     * @param context Any context; only its application context is kept.
     * @param projectUrl Base URL of the Ory project.
     * @param configure Sets optional settings; see [Options].
     * @throws IllegalArgumentException if [projectUrl] is not a valid URL or uses
     *   `http` for a server that is not on the same machine, or a biometric prompt
     *   text set in [Options] is blank.
     */
    public constructor(
        context: Context,
        projectUrl: String,
        configure: Options.() -> Unit = {},
    ) : this(
        projectUrl,
        OryKeystoreSessionStorage(context, projectUrl),
        {
            this.context = context
            configure()
        },
    )

    public val okHttpClient: OkHttpClient?

    public val pinPolicy: OryPinPolicy

    public val sendsInstallationId: Boolean

    internal val applicationContext: Context?

    internal val biometricPrompt: BiometricPromptText

    init {
        val options = Options().apply(configure)
        okHttpClient = options.okHttpClient
        pinPolicy = options.pinPolicy
        sendsInstallationId = options.sendsInstallationId
        applicationContext = options.context?.applicationContext
        require(options.biometricPromptTitle?.isNotBlank() ?: true) { "biometricPromptTitle must not be blank." }
        require(options.biometricPromptCancelLabel?.isNotBlank() ?: true) { "biometricPromptCancelLabel must not be blank." }
        biometricPrompt = BiometricPromptText(
            title = options.biometricPromptTitle,
            subtitle = options.biometricPromptSubtitle,
            cancelLabel = options.biometricPromptCancelLabel,
        )
    }

    internal val baseUrl: HttpUrl = requireNotNull(projectUrl.toHttpUrlOrNull()) {
        "projectUrl must be a valid http(s) URL, got: \"$projectUrl\"."
    }.also {
        require(it.isHttps || it.host in LOCAL_HOSTS) {
            "projectUrl must use https, got: \"$projectUrl\". " +
                "http is allowed only for localhost, 127.0.0.1, [::1] and 10.0.2.2."
        }
    }

    /**
     * Optional settings of an [OryClientConfiguration]. Every setting has a
     * default, so set only the ones you need. The values are read once, when the
     * configuration is created.
     */
    public class Options internal constructor() {
        /**
         * A base [OkHttpClient] to set timeouts, a proxy or certificate pins, or to
         * share the app's connection pool and interceptors. `null` (the default)
         * gives the library a client of its own, which allows 10 seconds to connect,
         * 10 seconds to write and 60 seconds without new data from the server.
         *
         * ```kotlin
         * val configuration = OryClientConfiguration(context, projectUrl) {
         *     okHttpClient = OkHttpClient.Builder()
         *         .readTimeout(45, TimeUnit.SECONDS)
         *         .certificatePinner(
         *             CertificatePinner.Builder()
         *                 .add("auth.example.com", "sha256/<current pin>", "sha256/<backup pin>")
         *                 .build(),
         *         )
         *         .build()
         * }
         * ```
         *
         * The library derives its own client from it and does not change yours. The
         * derived client keeps the timeouts, the proxy, the pins and the interceptors.
         * It never uses cookies (Ory API flows reject requests that carry them) or an
         * HTTP cache.
         *
         * **Timeouts.** Your client keeps its own, and OkHttp's default read timeout
         * is only 10 seconds. Set one above 30 seconds: on Ory Network a submit waits
         * for your project's web hooks until 30 seconds after the request started.
         * With a shorter timeout the call throws [OryClientException.Network],
         * although Ory may still create the account or the session. The same goes for
         * `callTimeout`, which limits the whole call and which OkHttp does not set.
         *
         * **Logging.** Interceptors and event listeners of this client can read
         * passwords, codes and, in Ory's answers, the session token. Do not ship one
         * that logs them. Event listeners also see the header that sends the token;
         * interceptors do not.
         *
         * **Pinning.** Pin certificates only when a security policy asks for it and you
         * control the certificates, usually on a self-hosted server: when no pin matches
         * any more, nobody can sign in until they update the app. On Ory Network, also
         * with a custom domain, Ory renews the certificates and can change the
         * certificate authority. Always add the pin of a backup key. Use the whole host,
         * because `*.` covers only one level of subdomains. Without a matching pin the
         * call throws [OryClientException.Network].
         */
        public var okHttpClient: OkHttpClient? = null

        /**
         * A context for device authentication, which keeps its keys in the
         * Android Keystore and their records in the app's private storage. Only
         * its application context is kept.
         *
         * The constructor that takes a context sets it. Without one,
         * [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
         */
        public var context: Context? = null

        /**
         * The title of the biometric prompt a device key with biometrics shows
         * before it signs, or `null` (the default) for the library's "Confirm it's
         * you" in the app's language. Must not be blank.
         */
        public var biometricPromptTitle: String? = null

        /** A line under [biometricPromptTitle], or `null` (the default) for none. */
        public var biometricPromptSubtitle: String? = null

        /**
         * The label of the button that dismisses the biometric prompt, or `null`
         * (the default) for the library's "Cancel" in the app's language. Must not
         * be blank.
         */
        public var biometricPromptCancelLabel: String? = null

        /**
         * The rule a PIN must follow before the client enrolls a device key with
         * it or sets it as the new PIN with [OryDeviceManagement.resetDevicePIN].
         * Defaults to [OryPinPolicy.Default].
         *
         * Your policy replaces the default entirely; see [OryPinPolicy].
         */
        public var pinPolicy: OryPinPolicy = OryPinPolicy.Default

        /**
         * Whether every request carries the `Ory-Client-Installation-Id`
         * header with [OryInstallationId.current], so Ory can tell requests from
         * a new install apart. Defaults to `true`.
         *
         * Set it to `false` when your app must not send a device identifier, for
         * example before the user consents to it. The client then neither creates
         * nor sends the ID; calling [OryInstallationId.current] still creates it.
         * The header also needs [context]: a configuration without one sends no
         * installation ID.
         */
        public var sendsInstallationId: Boolean = true
    }

    private companion object {
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")
    }
}
