package sh.ory.oryclient.internal.mappers

import kotlinx.serialization.SerializationException
import sh.ory.oryclient.OryDeviceAuthenticationMethod
import sh.ory.oryclient.internal.dto.DeviceAuthnOptions
import sh.ory.oryclient.internal.network.OryJson

/** Reads the "Android" entry of the list the hidden `deviceauthn_options` node holds as plain JSON. */
internal object DeviceAuthnOptionsMapper {

    const val NODE_NAME: String = "deviceauthn_options"
    private const val ANDROID = "Android"

    /**
     * The device keys the server lets sign in without a password, or `null` when the server sends
     * no list. An empty set is a list that admits no device key.
     */
    fun firstFactorMethods(options: String?): Set<OryDeviceAuthenticationMethod>? {
        if (options.isNullOrBlank()) return null
        val decoded = try {
            OryJson.decodeFromString(DeviceAuthnOptions.serializer(), options)
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val lists = decoded.firstFactorUserVerification ?: return null
        return lists[ANDROID].orEmpty().mapNotNull { verification ->
            when (verification) {
                "pin" -> OryDeviceAuthenticationMethod.Pin
                "platform" -> OryDeviceAuthenticationMethod.Biometric
                else -> null
            }
        }.toSet()
    }
}
