package sh.ory.oryclient

import android.content.Context
import java.util.UUID
import sh.ory.oryclient.internal.network.InstallationIdStore

/**
 * The random ID of this app install, which [OryClient] sends to Ory in the
 * `Ory-Client-Installation-Id` header so Ory can tell whether a request comes
 * from a new install.
 *
 * The ID is a random UUID created the first time a client sends a request or
 * you read it. It is the same for every [OryClient] in the app and does not
 * change on sign-in or sign-out. It is kept in a file in
 * `Context.noBackupFilesDir`, which Auto Backup never copies, so:
 *
 * - Clearing the app's data or reinstalling the app creates a new ID.
 * - Another device, including one set up from a backup of this device, gets its
 *   own ID.
 *
 * The ID carries no information about the user or the hardware. Any client can
 * send any value in the header, so treat it as a hint, not as proof of a
 * device. To prove a device, enroll a device key.
 *
 * Declare the ID as "Device or other IDs" for app functionality in your app's
 * Data safety form on Google Play. To stop sending it, set
 * [OryClientConfiguration.Options.sendsInstallationId] to `false`.
 *
 * ```kotlin
 * val installationId = OryInstallationId.current(context)
 * ```
 */
public object OryInstallationId {

    /**
     * Returns this install's ID, creating it on first use. The header carries
     * the same value as [UUID.toString].
     *
     * @param context Any context; only its application context is used.
     * @return The ID, or `null` when it can neither be read nor stored; a later
     *   call tries again.
     */
    public suspend fun current(context: Context): UUID? = InstallationIdStore.shared(context).id()
}
