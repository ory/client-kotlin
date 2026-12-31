package sh.ory.oryclient.internal.dto

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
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

@Serializable
internal data class UiText(
    val id: Long,
    val text: String,
    // Kept as a raw string so unknown message types decode.
    val type: String = "",
    val context: JsonElement? = null,
)

@Serializable
internal data class UiNodeMeta(
    val label: UiText? = null,
)

@Serializable
internal data class UiNode(
    val type: String,
    val group: String,
    val attributes: UiNodeAttributes,
    val messages: List<UiText> = emptyList(),
    val meta: UiNodeMeta = UiNodeMeta(),
)

@Serializable
internal data class UiContainer(
    val action: String,
    val method: String = "POST",
    val nodes: List<UiNode> = emptyList(),
    val messages: List<UiText> = emptyList(),
)

/**
 * `oneOf` discriminated on `node_type`. An unrecognized discriminator decodes
 * to [UiNodeAttributes.Unknown] instead of failing the whole response, so a
 * new node type added by the backend never breaks shipped builds — the mapper
 * skips it and the rest of the flow stays renderable.
 */
@Serializable(with = UiNodeAttributesSerializer::class)
internal sealed interface UiNodeAttributes {

    @Serializable
    data class Input(
        val name: String,
        // The wire input kind ("text", "password", ...); raw so unknown kinds decode.
        val type: String = "",
        val value: JsonElement? = null,
        val label: UiText? = null,
        val disabled: Boolean = false,
        val required: Boolean = false,
        val autocomplete: String? = null,
        val inputmode: String? = null,
        val maxlength: Int? = null,
        val options: List<Option> = emptyList(),
    ) : UiNodeAttributes {

        @Serializable
        data class Option(
            val value: JsonElement? = null,
        )
    }

    @Serializable
    data class Text(
        val id: String,
        val text: UiText,
    ) : UiNodeAttributes

    @Serializable
    data class Image(
        val id: String,
        val src: String,
    ) : UiNodeAttributes

    @Serializable
    data class Anchor(
        val id: String,
        val href: String,
        val title: UiText,
    ) : UiNodeAttributes

    data class Unknown(val raw: JsonObject) : UiNodeAttributes
}

internal object UiNodeAttributesSerializer :
    JsonContentPolymorphicSerializer<UiNodeAttributes>(UiNodeAttributes::class) {

    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<UiNodeAttributes> =
        when (element.jsonObject["node_type"]?.jsonPrimitive?.contentOrNull) {
            "input" -> UiNodeAttributes.Input.serializer()
            "text" -> UiNodeAttributes.Text.serializer()
            "img" -> UiNodeAttributes.Image.serializer()
            "a" -> UiNodeAttributes.Anchor.serializer()
            else -> UnknownUiNodeAttributesSerializer
        }
}

private object UnknownUiNodeAttributesSerializer : KSerializer<UiNodeAttributes.Unknown> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): UiNodeAttributes.Unknown {
        val element = (decoder as JsonDecoder).decodeJsonElement()
        return UiNodeAttributes.Unknown(element as? JsonObject ?: JsonObject(emptyMap()))
    }

    override fun serialize(encoder: Encoder, value: UiNodeAttributes.Unknown) {
        (encoder as JsonEncoder).encodeJsonElement(value.raw)
    }
}
