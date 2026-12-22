package sh.ory.oryclient.internal.dto

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * An entry in a response's `continue_with` list, discriminated on `action`. Only
 * the hand-offs the client acts on are modeled — every other (or unknown) action
 * decodes to [ContinueWith.Other] and is ignored, so a new action added by the
 * backend never breaks decoding of the entries the client does care about.
 */
@Serializable(with = ContinueWithSerializer::class)
internal sealed interface ContinueWith {

    @Serializable
    data class Verification(val flow: Flow) : ContinueWith {

        @Serializable
        data class Flow(
            val id: String,
            @SerialName("verifiable_address") val verifiableAddress: String = "",
        )
    }

    @Serializable
    data class SettingsUi(val flow: Flow) : ContinueWith {

        @Serializable
        data class Flow(val id: String)
    }

    @Serializable
    data class RecoveryUi(val flow: Flow) : ContinueWith {

        @Serializable
        data class Flow(val id: String)
    }

    /** The `pin_secret` of a new PIN key, HPKE-sealed to the enrollment's transport key, both standard base64. */
    @Serializable
    data class PinEntryUi(val data: Data? = null) : ContinueWith {

        @Serializable
        data class Data(
            val enc: String? = null,
            val ciphertext: String? = null,
        )
    }

    @Serializable
    data class SetOrySessionToken(
        @SerialName("ory_session_token") val orySessionToken: String,
    ) : ContinueWith

    data object Other : ContinueWith
}

internal object ContinueWithSerializer :
    JsonContentPolymorphicSerializer<ContinueWith>(ContinueWith::class) {

    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<ContinueWith> =
        when (element.jsonObject["action"]?.jsonPrimitive?.contentOrNull) {
            "show_verification_ui" -> ContinueWith.Verification.serializer()
            "show_settings_ui" -> ContinueWith.SettingsUi.serializer()
            "show_recovery_ui" -> ContinueWith.RecoveryUi.serializer()
            "set_ory_session_token" -> ContinueWith.SetOrySessionToken.serializer()
            "show_pin_entry_ui" -> ContinueWith.PinEntryUi.serializer()
            else -> OtherContinueWithSerializer
        }
}

private object OtherContinueWithSerializer : KSerializer<ContinueWith.Other> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): ContinueWith.Other {
        (decoder as JsonDecoder).decodeJsonElement()
        return ContinueWith.Other
    }

    override fun serialize(encoder: Encoder, value: ContinueWith.Other) {
        (encoder as JsonEncoder).encodeJsonElement(JsonObject(emptyMap()))
    }
}
