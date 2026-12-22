package sh.ory.oryclient

/**
 * User-entered values for a flow's form, keyed by field.
 *
 * Seed one from a flow with [OryFlow.makeValues] and pass it to the submit call.
 * The values are immutable: [with] returns a copy with one field changed and
 * leaves the receiver unchanged. Keep the current values in your UI state, for
 * example a Compose `mutableStateOf`, and replace them on every edit:
 *
 * ```kotlin
 * var values by mutableStateOf(flow.makeValues())
 * values = values.with(OryFieldName.Identifier, "user@example.com")
 * ory.submitLoginFlow(flow, values, action)
 * ```
 *
 * Two instances are equal when they hold the same values, in any order.
 */
public class OryFormValues private constructor(
    private val entries: Map<String, String>,
) {
    /** Creates empty values. A field without a value submits an empty string. */
    public constructor() : this(emptyMap())

    internal constructor(seededFrom: OryFlow) : this(
        buildMap {
            for (node in seededFrom.nodes) {
                val field = node.inputField ?: continue
                put(field.name.wireName, field.value ?: "")
            }
        },
    )

    /**
     * Returns the value of [field], or an empty string when it has none.
     *
     * @param field A field of the flow these values belong to.
     */
    public operator fun get(field: OryInputField): String = get(field.name)

    /**
     * Returns the value of the field named [name], or an empty string when it has
     * none.
     *
     * @param name The field's name.
     */
    public operator fun get(name: OryFieldName): String = entries[name.wireName] ?: ""

    /**
     * Returns a copy in which [field] has [value]. The receiver is unchanged.
     *
     * @param field The field to set.
     * @param value The value the user entered.
     * @return New values with the change applied.
     */
    public fun with(field: OryInputField, value: String): OryFormValues = with(field.name, value)

    /**
     * Returns a copy in which the field named [name] has [value]. The receiver is
     * unchanged.
     *
     * @param name The name of the field to set.
     * @param value The value the user entered.
     * @return New values with the change applied.
     */
    public fun with(name: OryFieldName, value: String): OryFormValues =
        OryFormValues(entries + (name.wireName to value))

    internal fun wireValues(): Map<String, String> = entries

    override fun equals(other: Any?): Boolean = other is OryFormValues && entries == other.entries

    override fun hashCode(): Int = entries.hashCode()

    override fun toString(): String = "OryFormValues(fields=${entries.keys})"
}
