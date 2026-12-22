package sh.ory.oryclient

/**
 * A JSON value Ory returned without a fixed shape, such as the values in
 * [OryUiMessage.context].
 *
 * Read it with a `when` over the subtypes. JSON has exactly these kinds of
 * values, so the `when` can be exhaustive:
 *
 * ```kotlin
 * val hint = when (val minimum = message.context["min_length"]) {
 *     is OryJsonValue.IntValue -> "At least ${minimum.value} characters"
 *     else -> message.text
 * }
 * ```
 *
 * A number without a fraction or exponent that fits in a [Long] is an
 * [IntValue]; any other number is a [DoubleValue]. A JSON string stays a
 * [StringValue] even when it looks like a number, such as `"0123"`.
 *
 * Values compare by content, so two values decoded from the same JSON are equal.
 */
public sealed interface OryJsonValue {

    /**
     * A JSON string.
     *
     * @property value The string.
     */
    public data class StringValue(val value: String) : OryJsonValue

    /**
     * A JSON number without a fraction or exponent.
     *
     * @property value The number. JSON integers can exceed [Int], so this is a [Long].
     */
    public data class IntValue(val value: Long) : OryJsonValue

    /**
     * A JSON number with a fraction or exponent, or one too large for [Long].
     *
     * @property value The number.
     */
    public data class DoubleValue(val value: Double) : OryJsonValue

    /**
     * A JSON boolean.
     *
     * @property value The boolean.
     */
    public data class BooleanValue(val value: Boolean) : OryJsonValue

    /**
     * A JSON array.
     *
     * @property values The elements, in order.
     */
    public data class ArrayValue(val values: List<OryJsonValue>) : OryJsonValue

    /**
     * A JSON object.
     *
     * @property values The members, keyed by property name, in the order Ory
     *   sent them.
     */
    public data class ObjectValue(val values: Map<String, OryJsonValue>) : OryJsonValue

    /** JSON `null`. */
    public data object Null : OryJsonValue
}
