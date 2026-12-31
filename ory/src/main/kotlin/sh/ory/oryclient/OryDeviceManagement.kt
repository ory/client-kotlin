package sh.ory.oryclient

import androidx.fragment.app.FragmentActivity
import java.time.Instant
import java.util.Objects

/**
 * Listing the devices enrolled with the signed-in identity, removing or
 * forgetting a device key, and resetting the PIN of this device's key.
 *
 * Removing, forgetting and resetting run as device operations: while another
 * device operation of this client's project runs, they throw
 * [OryClientException.DeviceAuthentication.OperationInProgress] and change
 * nothing. Listing can run during one; it then leaves this device's key alone.
 */
public interface OryDeviceManagement {
    /**
     * Lists every device enrolled with the signed-in identity, for a "your
     * devices" screen. Each entry says how it confirms its user, when it was
     * enrolled, whether too many wrong PINs locked it, and whether it is this
     * device.
     *
     * Offer [removeDevice] next to the list: an identity holds at most 30 device
     * keys, and reinstalling an app leaves its earlier key registered, so entries
     * pile up that only the user can remove.
     *
     * It works on a device that holds no key, or cannot hold one, too: the
     * entries then all belong to other devices.
     *
     * When the list does not contain the key this device holds for the
     * signed-in account, for example because the user removed this device on
     * another one, the key can never sign again and the client removes it and its
     * record from this device. Read [OryDeviceEnrollment.deviceEnrollment] after
     * this call, not before, so the screen offers enrollment instead of a key that
     * is gone. A key of another account, a failed list, a list without device
     * authentication, and a device operation that runs at the same time leave the
     * key alone.
     *
     * ```kotlin
     * ory.enrolledDevices().forEach { device ->
     *     val suffix = if (device.isCurrentDevice) " (this device)" else ""
     *     println("${device.name}$suffix, enrolled ${device.enrolledAt}")
     * }
     * ```
     *
     * @return The enrolled devices, in the order Ory lists them. Empty when the
     *   identity has none.
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException.SecondFactorRequired when the project asks for a
     *   second factor before it shows the account's settings.
     * @throws OryClientException on other network or server failures.
     */
    public suspend fun enrolledDevices(): List<OryEnrolledDevice> =
        throw NotImplementedError("enrolledDevices")

    /**
     * Removes [device]'s key from the identity, for example the key of a lost
     * phone. That device can no longer sign in or confirm a step-up with it.
     *
     * Removing a key is a settings change, and the project decides what it
     * takes. The client sends the removal with the current session; when Ory
     * asks for a second factor and this device holds a key, the client steps up
     * with that key first and sends the removal again. For a key with biometrics
     * the step-up shows the biometric prompt on [activity]. A PIN key needs its
     * PIN to step up, so the client does not: it throws
     * [OryClientException.SecondFactorRequired]; call
     * [OryDeviceStepUp.authenticateWithDevice] with the PIN, then remove again.
     *
     * Removing the entry whose [OryEnrolledDevice.isCurrentDevice] is `true`
     * also deletes this device's key, as [removeDevice] without a device does.
     * Ask the user first: the device can no longer verify with its key and has
     * to enroll again.
     *
     * ```kotlin
     * ory.removeDevice(lostPhone, activity = requireActivity())
     * ```
     *
     * @param device An entry of [enrolledDevices].
     * @param activity The screen that hosts the biometric prompt, needed only
     *   when the step-up uses a key with biometrics.
     * @throws OryClientException.NotAuthenticated when no session token is stored,
     *   or when a logout or another sign-in replaced the session during the
     *   step-up.
     * @throws OryClientException.SecondFactorRequired when the project asks for a
     *   second factor and this device holds no key to give it, or only a PIN key.
     * @throws OryClientException.ReauthenticationRequired when the session is
     *   older than the project's privileged window; sign in again first.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Cancelled when the user
     *   dismissed the biometric prompt of the step-up, or [activity] stopped
     *   before the user answered it.
     * @throws OryClientException on other step-up, network or server failures.
     * @throws IllegalArgumentException when the step-up uses a key with
     *   biometrics and [activity] is `null`.
     */
    public suspend fun removeDevice(device: OryEnrolledDevice, activity: FragmentActivity? = null): Unit =
        throw NotImplementedError("removeDevice(device)")

    /**
     * Removes this device's key from the identity and deletes it from this
     * device, so the device can no longer verify with it. To use device keys
     * again, the user enrolls this device again.
     *
     * Like [removeDevice] with a device, it steps up with this device's key when
     * the project asks for a second factor, which shows the biometric prompt on
     * [activity] for a key with biometrics. A PIN key does not step up here.
     *
     * ```kotlin
     * ory.removeDevice(activity = requireActivity())
     * ```
     *
     * @param activity The screen that hosts the biometric prompt, needed only
     *   when the step-up uses a key with biometrics.
     * @throws OryClientException.DeviceAuthentication.Unavailable when
     *   [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
     * @throws OryClientException.DeviceAuthentication.NotEnrolled when this device
     *   holds no key.
     * @throws OryClientException.SecondFactorRequired when the project asks for a
     *   second factor and this device's key has a PIN. Call
     *   [OryDeviceStepUp.authenticateWithDevice] with the PIN, then remove again.
     * @throws OryClientException.NotAuthenticated when no session token is stored,
     *   or when a logout or another sign-in replaced the session during the
     *   step-up.
     * @throws OryClientException.ReauthenticationRequired when the session is
     *   older than the project's privileged window; sign in again first.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Cancelled when the user
     *   dismissed the biometric prompt of the step-up, or [activity] stopped
     *   before the user answered it.
     * @throws OryClientException on other step-up, network or server failures.
     * @throws IllegalArgumentException when the step-up uses a key with
     *   biometrics and [activity] is `null`.
     */
    public suspend fun removeDevice(activity: FragmentActivity? = null): Unit =
        throw NotImplementedError("removeDevice")

    /**
     * Forgets this device's key on this device only, without calling Ory. The
     * identity keeps the key registered; remove it with [removeDevice] when it
     * should go too.
     *
     * Use it when another account signs in on this device: a device holds a key
     * for one account at a time, so for the new account
     * [OryDeviceEnrollment.deviceEnrollment] reports
     * [OryDeviceEnrollmentState.EnrolledForAnotherAccount] and enrolling throws
     * [OryClientException.DeviceAuthentication.EnrolledForAnotherAccount]. Ask
     * the user before you call it, because the previous account can then no
     * longer verify with this device. Afterwards this device reads as
     * [OryDeviceEnrollmentState.NotEnrolled] and can enroll again.
     *
     * A device that holds no key is left as it is.
     *
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.Storage when the key record cannot be removed.
     */
    public suspend fun forgetDevice(): Unit = throw NotImplementedError("forgetDevice")

    /**
     * Sets a new PIN for this device's PIN key without the old one: the way
     * back for a user who forgot the PIN, or whose key too many wrong PINs
     * locked ([OryEnrolledDevice.isLocked],
     * [OryClientException.DeviceAuthentication.InvalidPin]).
     *
     * The device proves it holds the key with a signature, without a prompt,
     * and Ory issues a new secret, which the client keeps under [newPin]. The
     * old PIN no longer works. The key itself stays, so
     * [OryDeviceLogin.loginWithDevice] and
     * [OryDeviceStepUp.authenticateWithDevice] work with [newPin]. A locked key
     * is unlocked.
     *
     * The call needs a session, for example from a password sign-in, and the
     * project decides whether that session may change settings. By default it
     * requires the highest assurance level the identity can reach:
     * - A locked key no longer counts as a second factor, so a fresh password
     *   session is enough. This is the forgotten-PIN path.
     * - A working key does count. When it is the identity's only second factor,
     *   a password session throws [OryClientException.SecondFactorRequired].
     *   Step up first, with [OryDeviceStepUp.authenticateWithDevice] and the
     *   current PIN or with another second factor, and call again.
     *
     * Deriving a key from the PIN takes about a second, so show progress. Once
     * Ory has issued the new secret, the client finishes storing it even when the
     * calling coroutine is cancelled.
     *
     * ```kotlin
     * try {
     *     ory.resetDevicePIN(newPin = chosenPin)
     *     // The user signs in with the new PIN from now on.
     * } catch (e: OryClientException.SecondFactorRequired) {
     *     // The key still works: ask for the current PIN and step up, or offer another factor.
     * } catch (e: OryClientException.DeviceAuthentication.NotEnrolled) {
     *     // This device has no PIN key to reset.
     * }
     * ```
     *
     * @param newPin The new PIN. It must follow [OryDeviceEnrollment.pinPolicy].
     * @throws OryClientException.PinPolicyViolation when [newPin] breaks
     *   [OryDeviceEnrollment.pinPolicy], before any request is sent.
     * @throws OryClientException.DeviceAuthentication.Unavailable when
     *   [OryDeviceCapabilities.isDeviceAuthenticationAvailable] is `false`.
     * @throws OryClientException.NotAuthenticated when no session token is stored.
     * @throws OryClientException.DeviceAuthentication.NotEnrolled when this device
     *   holds no key, or a key without a PIN.
     * @throws OryClientException.DeviceAuthentication.EnrolledForAnotherAccount
     *   when this device's key belongs to another identity than the session's.
     * @throws OryClientException.SecondFactorRequired when the project requires a
     *   higher assurance level than the session has. The old PIN stays.
     * @throws OryClientException.ReauthenticationRequired when the session is
     *   older than the project's privileged window; sign in again first. The old
     *   PIN stays.
     * @throws OryClientException.DeviceAuthentication.NotEnabled when the project
     *   does not issue PIN secrets.
     * @throws OryClientException.DeviceAuthentication.OperationInProgress when
     *   another device operation of this client's project runs.
     * @throws OryClientException.DeviceAuthentication.Failed when the Android
     *   Keystore cannot sign, or cannot keep the new secret.
     * @throws OryClientException on other network or server failures.
     * @throws IllegalArgumentException when [newPin] is empty and a policy of
     *   your own accepts it. The default policy throws
     *   [OryClientException.PinPolicyViolation] instead. Nothing changes.
     */
    public suspend fun resetDevicePIN(newPin: String): Unit = throw NotImplementedError("resetDevicePIN")
}

/**
 * A device enrolled with the signed-in identity, from
 * [OryDeviceManagement.enrolledDevices]. Show it in a "your devices" list, and
 * pass it to [OryDeviceManagement.removeDevice] to remove its key.
 *
 * The constructor is for tests and previews; the client builds the entries from
 * Ory's response.
 *
 * @property clientKeyId Ory's stable id of the device's key, unique within the
 *   identity.
 * @property name The name given when the device enrolled, for example the
 *   device name in its settings. Whoever enrolled it chose it, so show it as
 *   untrusted text.
 * @property enrolledAt When the device enrolled, or `null` when Ory did not say.
 * @property platform The platform the device enrolled on.
 * @property userVerification What the key asks of its user before it signs.
 * @property isLocked Whether too many wrong PINs locked the key, for example on
 *   a device that enrolled with a PIN. A locked key cannot sign in until its PIN
 *   is reset on that device with [OryDeviceManagement.resetDevicePIN], and stops
 *   counting as a second factor.
 * @property isCurrentDevice Whether the entry is the device the app runs on.
 *   Show it as this device, and warn before removing it.
 */
public class OryEnrolledDevice(
    public val clientKeyId: String,
    public val name: String,
    public val enrolledAt: Instant?,
    public val platform: Platform,
    public val userVerification: OryDeviceUserVerification,
    public val isLocked: Boolean,
    public val isCurrentDevice: Boolean,
) {
    /**
     * The platform a device enrolled on, as Ory names it. Ory can add platforms,
     * so compare with the constants and keep an `else` branch in a `when`.
     *
     * @property value The name Ory sends, for example `Android`.
     */
    @JvmInline
    public value class Platform(public val value: String) {
        override fun toString(): String = value

        public companion object {
            /** An Android device. */
            public val Android: Platform = Platform("Android")

            /** An iPhone or iPad. */
            public val IOS: Platform = Platform("iOS")
        }
    }

    override fun equals(other: Any?): Boolean =
        other is OryEnrolledDevice &&
            clientKeyId == other.clientKeyId &&
            name == other.name &&
            enrolledAt == other.enrolledAt &&
            platform == other.platform &&
            userVerification == other.userVerification &&
            isLocked == other.isLocked &&
            isCurrentDevice == other.isCurrentDevice

    override fun hashCode(): Int =
        Objects.hash(clientKeyId, name, enrolledAt, platform, userVerification, isLocked, isCurrentDevice)

    override fun toString(): String =
        "OryEnrolledDevice(clientKeyId=$clientKeyId, name=$name, enrolledAt=$enrolledAt, " +
            "platform=$platform, userVerification=$userVerification, isLocked=$isLocked, " +
            "isCurrentDevice=$isCurrentDevice)"
}
