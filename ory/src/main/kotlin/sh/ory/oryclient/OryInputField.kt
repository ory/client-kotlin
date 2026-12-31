package sh.ory.oryclient

import java.util.Objects

/**
 * A form input field described by the server-driven flow UI.
 *
 * `toString` leaves out [value], which can be a prefilled address or one-time code.
 * This is a guard against logging it by mistake; the property still returns it.
 */
public class OryInputField(
    public val name: OryFieldName,
    public val kind: Kind,
    /**
     * The label to show with the field or on the button, or `null` when the server
     * sends none.
     *
     * Show its [OryUiMessage.localizedText], which is in the app's language, or match
     * its [OryUiMessage.id] and fill in its [OryUiMessage.context] to show your own
     * wording:
     *
     * ```kotlin
     * OutlinedTextField(
     *     value = value,
     *     onValueChange = onValueChange,
     *     label = { Text(field.label?.localizedText(LocalContext.current) ?: field.name.wireName) },
     * )
     * ```
     */
    public val label: OryUiMessage? = null,
    public val value: String? = null,
    public val isRequired: Boolean = false,
    public val isDisabled: Boolean = false,
    public val autocomplete: Autocomplete? = null,
    public val options: List<Option> = emptyList(),
    /**
     * The authentication method the field belongs to, such as
     * [OryNodeGroup.Password] or [OryNodeGroup.Code]. For an action it tells which
     * method the button submits, so a screen can offer one method at a time. See
     * [OryFlow.availableMethods].
     */
    public val group: OryNodeGroup = OryNodeGroup.Default,
    /**
     * How many characters the field takes, or `null` when Ory does not say.
     *
     * For a one-time code this is the length of the code, so a screen can draw one
     * box per character. For any other field it is the most characters the user may
     * enter.
     */
    public val maxLength: Int? = null,
    /**
     * Which characters the field expects, or `null` when Ory does not say.
     *
     * Ory sends it with a one-time code. Show a number keyboard for
     * [InputMode.Numeric] and for `null`, and a keyboard with letters for every
     * other value, because letters cannot be typed on a number keyboard:
     *
     * ```kotlin
     * KeyboardOptions(
     *     keyboardType = when (field.inputMode) {
     *         null, OryInputField.InputMode.Numeric -> KeyboardType.Number
     *         else -> KeyboardType.Ascii
     *     },
     * )
     * ```
     */
    public val inputMode: InputMode? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is OryInputField &&
            name == other.name &&
            kind == other.kind &&
            label == other.label &&
            value == other.value &&
            isRequired == other.isRequired &&
            isDisabled == other.isDisabled &&
            autocomplete == other.autocomplete &&
            options == other.options &&
            group == other.group &&
            maxLength == other.maxLength &&
            inputMode == other.inputMode

    override fun hashCode(): Int =
        Objects.hash(name, kind, label, value, isRequired, isDisabled, autocomplete, options, group, maxLength, inputMode)

    override fun toString(): String =
        "OryInputField(name=$name, kind=$kind, label=$label, " +
            "isRequired=$isRequired, isDisabled=$isDisabled, autocomplete=$autocomplete, " +
            "options=$options, group=$group, maxLength=$maxLength, inputMode=$inputMode)"

    /**
     * The HTML input type of a field, which decides how to render it.
     *
     * An open set: a type added by a newer Ory version keeps its wire [value];
     * render an unknown kind as a plain text field. A `when` over kinds needs
     * an `else` branch.
     *
     * @property value The input type as sent by Ory, for example `email`.
     */
    @JvmInline
    public value class Kind(public val value: String) {

        /** `true` for buttons the user presses to submit the flow. */
        public val isSubmit: Boolean
            get() = this == Submit || this == Button

        override fun toString(): String = value

        public companion object {
            /** A single-line text field. */
            public val Text: Kind = Kind("text")

            /** An email address field. */
            public val Email: Kind = Kind("email")

            /** A password field; mask its input. */
            public val Password: Kind = Kind("password")

            /** A numeric field. */
            public val Number: Kind = Kind("number")

            /** A phone number field. */
            public val Telephone: Kind = Kind("tel")

            /** A boolean checkbox; its value is `true` or `false`. */
            public val Checkbox: Kind = Kind("checkbox")

            /** A hidden value sent with the submission; do not render it. */
            public val Hidden: Kind = Kind("hidden")

            /** A submit button. */
            public val Submit: Kind = Kind("submit")

            /** A button that submits a specific value, such as "resend code". */
            public val Button: Kind = Kind("button")

            /** A date field. */
            public val Date: Kind = Kind("date")

            /** A local date and time field. */
            public val DatetimeLocal: Kind = Kind("datetime-local")

            /** A URL field. */
            public val Url: Kind = Kind("url")
        }
    }

    /**
     * The field's `autocomplete` attribute, for mapping to a platform autofill
     * hint.
     *
     * An open set: a value added by a newer Ory version keeps its wire [value].
     * A `when` over values needs an `else` branch.
     *
     * @property value The attribute as sent by Ory, for example `current-password`.
     */
    @JvmInline
    public value class Autocomplete(public val value: String) {

        override fun toString(): String = value

        public companion object {
            /** An email address. */
            public val Email: Autocomplete = Autocomplete("email")

            /** A phone number. */
            public val Telephone: Autocomplete = Autocomplete("tel")

            /** A URL. */
            public val Url: Autocomplete = Autocomplete("url")

            /** The user's existing password, for sign-in. */
            public val CurrentPassword: Autocomplete = Autocomplete("current-password")

            /** A new password, for registration or a password change. */
            public val NewPassword: Autocomplete = Autocomplete("new-password")

            /** A one-time code, which the system can fill from a message. */
            public val OneTimeCode: Autocomplete = Autocomplete("one-time-code")

            /** A username or other account identifier. */
            public val Username: Autocomplete = Autocomplete("username")

            /**
             * The account username, marked by the server for passkey autofill.
             * Fill it like [Username].
             */
            public val UsernameWebauthn: Autocomplete = Autocomplete("username webauthn")
        }
    }

    /**
     * The field's `inputmode` attribute: the characters it expects, which decide
     * the keyboard to show.
     *
     * An open set: a value added by a newer Ory version keeps its wire [value].
     * A `when` over values needs an `else` branch.
     *
     * @property value The attribute as sent by Ory, for example `numeric`.
     */
    @JvmInline
    public value class InputMode(public val value: String) {

        override fun toString(): String = value

        public companion object {
            /** Only digits. Show a number keyboard. */
            public val Numeric: InputMode = InputMode("numeric")

            /** Letters and digits. Show a keyboard with letters, for example `KeyboardType.Ascii`. */
            public val Text: InputMode = InputMode("text")
        }
    }

    /**
     * An allowed value when the field is enum-constrained. Render the options as a
     * picker.
     *
     * @property value The value to submit when the user picks this option.
     */
    public class Option(public val value: String) {
        override fun equals(other: Any?): Boolean = other is Option && value == other.value

        override fun hashCode(): Int = value.hashCode()

        override fun toString(): String = "Option(value=$value)"
    }

    // Kratos resets these after a failed submit, so a kept value would undo that.
    internal val isEnteredOnEveryStep: Boolean
        get() = kind == Kind.Password ||
            autocomplete == Autocomplete.OneTimeCode ||
            name == OryFieldName.Code ||
            name == OryFieldName.TotpCode ||
            name == OryFieldName.LookupSecret

    internal val isEmailLike: Boolean
        get() = kind == Kind.Email ||
            name == OryFieldName.Identifier ||
            name == OryFieldName.RecoveryAddress ||
            name == OryFieldName.RecoveryConfirmAddress
}
