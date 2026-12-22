package sh.ory.oryclient

import android.content.Context
import java.util.Objects
import sh.ory.oryclient.internal.localization.OryLocalizer

/**
 * A user-facing message from Ory (validation feedback, info, success), with
 * the stable Ory message [id] for programmatic handling.
 *
 * @property id The Ory message id, the stable way to recognize a message. Compare it
 *   with the [OryUiMessageId] constants, for example
 *   [OryUiMessageId.InvalidCredentials].
 * @property text The English message text as sent by Ory. Show users [localizedText]
 *   instead.
 * @property kind Whether the message is information, an error, or a success.
 * @property context The values interpolated into [text], keyed by name, such
 *   as `min_length` or a duplicate identifier. Empty when Ory sends none. Use
 *   them to build your own text for a message [id].
 *
 * `toString` leaves out [text] and [context] of the messages that carry a
 * credential, such as the authenticator app secret and the backup codes, so they
 * do not reach logs.
 */
public class OryUiMessage(
    public val id: OryUiMessageId,
    public val text: String,
    public val kind: Kind,
    public val context: Map<String, OryJsonValue> = emptyMap(),
) {
    /**
     * The message in the app's language, ready to show to users.
     *
     * The library translates every message Ory can send into the 83 languages Ory
     * Elements ships, and fills in the values from [context]: dates and numbers for
     * the locale, lists joined for the language, and field names such as "password"
     * translated. When it has no translation for [id], for example for a message
     * added by a newer Ory version, it returns [text].
     *
     * ```kotlin
     * Text(message.localizedText(LocalContext.current))
     * ```
     *
     * @param context A context whose resources follow the app's language, such as
     *   the current activity or Compose's `LocalContext.current`.
     * @return The message in the language of [context]'s resources.
     */
    public fun localizedText(context: Context): String = OryLocalizer(context).message(this) ?: text

    override fun equals(other: Any?): Boolean =
        other is OryUiMessage &&
            id == other.id &&
            text == other.text &&
            kind == other.kind &&
            context == other.context

    override fun hashCode(): Int = Objects.hash(id, text, kind, context)

    override fun toString(): String =
        if (id in credentialMessageIds) {
            "OryUiMessage(id=$id, kind=$kind)"
        } else {
            "OryUiMessage(id=$id, text=$text, kind=$kind, context=$context)"
        }

    private companion object {
        /** The TOTP secret, one backup code, and the list of backup codes carry the credential in text and context. */
        val credentialMessageIds = setOf(OryUiMessageId(1_050_006), OryUiMessageId(1_050_009), OryUiMessageId(1_050_015))
    }

    /**
     * The type of an [OryUiMessage].
     *
     * An open set: a type added by a newer Ory version keeps its wire [value].
     * A `when` over kinds needs an `else` branch.
     *
     * @property value The message type as sent by Ory, for example `error`.
     */
    @JvmInline
    public value class Kind(public val value: String) {

        override fun toString(): String = value

        public companion object {
            /** Neutral information, such as "a code was sent". */
            public val Info: Kind = Kind("info")

            /** A validation or processing error. */
            public val Error: Kind = Kind("error")

            /** Confirmation that an action succeeded. */
            public val Success: Kind = Kind("success")
        }
    }
}
