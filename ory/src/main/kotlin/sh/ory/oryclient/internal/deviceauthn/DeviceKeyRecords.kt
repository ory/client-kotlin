package sh.ory.oryclient.internal.deviceauthn

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import sh.ory.oryclient.internal.NoBackupFile
import sh.ory.oryclient.internal.ProjectScope
import sh.ory.oryclient.internal.network.OryJson

/**
 * What the client remembers about this device's key: Ory's id for it, its Keystore alias, the
 * identity it belongs to, and for a PIN key its sealed `pin_secret`. None of it is secret on its
 * own; the private key and the sealing key stay in the Keystore.
 */
@Serializable
internal data class DeviceKeyRecord(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("client_key_id") val clientKeyId: String,
    @SerialName("key_alias") val keyAlias: String,
    @SerialName("user_verification") val userVerification: String,
    @SerialName("identity_id") val identityId: String,
    @SerialName("pin_secret") val pinSecret: ProtectedPinSecret? = null,
) {
    companion object {
        const val SCHEMA_VERSION = 1

        /** The record in [json], or `null` when this version cannot read it. */
        fun decode(json: String): DeviceKeyRecord? {
            val record = try {
                OryJson.decodeFromString(serializer(), json)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            return record?.takeIf { it.schemaVersion == SCHEMA_VERSION }
        }
    }
}

internal interface DeviceKeyRecords {
    /** Device operations on records that share a scope run one at a time. */
    val scope: String

    /** The record, or `null` when there is none or it cannot be read. */
    suspend fun read(): DeviceKeyRecord?

    suspend fun write(record: DeviceKeyRecord)

    suspend fun clear()
}

/** Keeps the record of a project's device key in a file that is never backed up. */
internal class FileDeviceKeyRecords(
    context: Context,
    projectUrl: String,
) : DeviceKeyRecords {

    override val scope: String = "sh.ory.oryclient.device.${ProjectScope.of(projectUrl)}"

    private val file = NoBackupFile(context, scope, preferencesKey = "device_key")

    override suspend fun read(): DeviceKeyRecord? = withContext(Dispatchers.IO) {
        file.read()?.let(DeviceKeyRecord::decode)
    }

    override suspend fun write(record: DeviceKeyRecord): Unit = withContext(Dispatchers.IO) {
        file.write(OryJson.encodeToString(DeviceKeyRecord.serializer(), record))
    }

    override suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        file.clear()
    }
}
