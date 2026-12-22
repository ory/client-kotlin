package sh.ory.oryclient

import java.util.Objects

/**
 * What a user needs to link an authenticator app, read from a settings flow with
 * [OryFlow.totpSetup].
 *
 * Show [qrCodePng] for the user to scan with another device, and [secret] for
 * entering it by hand, for example in an authenticator app on the same phone.
 * Then submit the six-digit code the app shows as [OryFieldName.TotpCode],
 * pressing the [OryNodeGroup.Totp] action:
 *
 * ```kotlin
 * val setup = flow.totpSetup ?: return
 * val qr = BitmapFactory.decodeByteArray(setup.qrCodePng, 0, setup.qrCodePng.size)
 * // After the user typed the code:
 * val values = flow.makeValues().with(OryFieldName.TotpCode, code)
 * val link = flow.actions(OryNodeGroup.Totp).first { it.name == OryFieldName.Method }
 * val result = ory.submitSettingsFlow(flow, values, link)
 * ```
 *
 * Linking is a privileged change. On an older session it throws
 * [OryClientException.ReauthenticationRequired]; re-authenticate with
 * `OryLoginFlowOptions { refresh = true }` and retry.
 *
 * `toString` leaves out the secret, so it does not reach logs.
 *
 * @property qrCodePng The QR code that encodes the authenticator app's setup
 *   URL, as PNG data.
 * @property secret The shared secret in base32.
 */
public class OryTotpSetup(
    public val qrCodePng: ByteArray,
    public val secret: String,
) {
    override fun equals(other: Any?): Boolean =
        other is OryTotpSetup && qrCodePng.contentEquals(other.qrCodePng) && secret == other.secret

    override fun hashCode(): Int = Objects.hash(qrCodePng.contentHashCode(), secret)

    override fun toString(): String = "OryTotpSetup(qrCodePng=${qrCodePng.size} bytes)"
}
