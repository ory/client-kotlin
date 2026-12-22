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
 *   `https://<slug>.projects.oryapis.com`.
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
     * @throws IllegalArgumentException if [projectUrl] is not a valid http(s) URL,
     *   or a biometric prompt text set in [Options] is blank.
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
    }

    /**
     * Optional settings of an [OryClientConfiguration]. Every setting has a
     * default, so set only the ones you need. The values are read once, when the
     * configuration is created.
     */
    public class Options internal constructor() {
        /**
         * A base [OkHttpClient] to share the app's connection pool and
         * interceptors, or `null` (the default) for a client of its own.
         *
         * The library derives its own client from it: cookies are always disabled
         * (Ory API flows reject requests that carry cookies), and the session token
         * is attached after all interceptors of this client, so they never see it.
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
}
