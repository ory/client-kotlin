package sh.ory.oryclient

import java.util.Objects
import kotlin.math.abs
import sh.ory.oryclient.internal.deviceauthn.withAsciiDigits

/**
 * The rule a PIN must follow before the client enrolls a device key with it or
 * sets it as the new PIN with [OryDeviceManagement.resetDevicePIN].
 *
 * The PIN never leaves the device, so Ory cannot check it. The client checks it
 * instead: enrolling a PIN key and resetting its PIN throw
 * [OryClientException.PinPolicyViolation] for a PIN that breaks the policy,
 * before any request is sent. Signing in and stepping up with an existing PIN
 * are not checked.
 *
 * The [Default] policy rejects a PIN that:
 * - has fewer than [DEFAULT_MINIMUM_LENGTH] (4) characters,
 * - has more than [DEFAULT_MAXIMUM_LENGTH] (32) characters,
 * - repeats one character, such as `0000` or `aaaa`,
 * - is a run of consecutive digits, such as `1234` or `9876`.
 *
 * A PIN is the same PIN on every keyboard: every policy gets the decimal digits
 * of any script as `0` to `9`, so `٢٥٨٠` is checked as `2580`. All other
 * characters stay as typed, also other numbers, such as `²` or `四`.
 *
 * Set your own policy in [OryClientConfiguration.Options.pinPolicy]. It replaces
 * the default entirely, so check [Default] inside it to keep the default rules:
 *
 * ```kotlin
 * val sixDigits = OryPinPolicy { pin ->
 *     OryPinPolicy.Default.violation(pin) ?: when {
 *         pin.length < 6 -> OryPinPolicy.Violation.TooShort(minimumLength = 6)
 *         pin.length > 6 -> OryPinPolicy.Violation.TooLong(maximumLength = 6)
 *         !pin.all(Char::isDigit) -> OryPinPolicy.Violation.Custom(getString(R.string.pin_digits_only))
 *         else -> null
 *     }
 * }
 * val configuration = OryClientConfiguration(context, projectUrl) { pinPolicy = sixDigits }
 * ```
 *
 * Check the PIN with [violation] while the user types, to show the problem
 * before calling the client. [OryDeviceEnrollment.pinPolicy] returns the
 * client's policy.
 *
 * @param check Returns the violation for a PIN that breaks the rule, or `null`
 *   for a valid PIN. It gets the digits of every script as `0` to `9`. Keep it
 *   fast: it can run on every change of a PIN field.
 */
public class OryPinPolicy(private val check: (pin: String) -> Violation?) {

    /**
     * Checks a PIN against the policy.
     *
     * @param pin The PIN as the user typed it, with the digits of any script.
     * @return The violation, or `null` when the PIN follows the policy.
     */
    public fun violation(pin: String): Violation? = check(pin.withAsciiDigits())

    /** Why a PIN does not follow the policy. */
    public sealed class Violation {

        /**
         * The PIN has fewer characters than [minimumLength]. An empty PIN is too
         * short.
         *
         * @property minimumLength The fewest characters the policy accepts.
         */
        public class TooShort(public val minimumLength: Int) : Violation() {
            override fun equals(other: Any?): Boolean = other is TooShort && minimumLength == other.minimumLength

            override fun hashCode(): Int = Objects.hash(TooShort::class, minimumLength)

            override fun toString(): String = "TooShort(minimumLength=$minimumLength)"
        }

        /**
         * The PIN has more characters than [maximumLength].
         *
         * @property maximumLength The most characters the policy accepts.
         */
        public class TooLong(public val maximumLength: Int) : Violation() {
            override fun equals(other: Any?): Boolean = other is TooLong && maximumLength == other.maximumLength

            override fun hashCode(): Int = Objects.hash(TooLong::class, maximumLength)

            override fun toString(): String = "TooLong(maximumLength=$maximumLength)"
        }

        /** Every character of the PIN is the same, such as `1111`. */
        public data object RepeatedCharacter : Violation()

        /**
         * The PIN is a run of consecutive digits, ascending or descending, such as
         * `1234` or `9876`.
         */
        public data object SequentialDigits : Violation()

        /**
         * A rule of your own policy. Pass text that is already localized, so you
         * can show [message] as given.
         *
         * @property message The text that tells the user what to change.
         */
        public class Custom(public val message: String) : Violation() {
            override fun equals(other: Any?): Boolean = other is Custom && message == other.message

            override fun hashCode(): Int = Objects.hash(Custom::class, message)

            override fun toString(): String = "Custom(message=$message)"
        }
    }

    public companion object {
        /** The fewest characters the [Default] policy accepts. */
        public const val DEFAULT_MINIMUM_LENGTH: Int = 4

        /** The most characters the [Default] policy accepts. */
        public const val DEFAULT_MAXIMUM_LENGTH: Int = 32

        /**
         * The default policy: 4 to 32 characters, not all the same character, and
         * not a run of consecutive digits.
         *
         * Characters, not digits: letters and symbols count too, so a passcode
         * typed on the full keyboard works as well as a numeric PIN. A character
         * is a Unicode code point.
         */
        public val Default: OryPinPolicy = OryPinPolicy { pin ->
            val characters = pin.codePoints().toArray()
            when {
                characters.size < DEFAULT_MINIMUM_LENGTH -> Violation.TooShort(DEFAULT_MINIMUM_LENGTH)
                characters.size > DEFAULT_MAXIMUM_LENGTH -> Violation.TooLong(DEFAULT_MAXIMUM_LENGTH)
                characters.distinct().size == 1 -> Violation.RepeatedCharacter
                isSequentialDigits(characters) -> Violation.SequentialDigits
                else -> null
            }
        }

        private fun isSequentialDigits(characters: IntArray): Boolean {
            if (characters.size < 2 || characters.any { it !in '0'.code..'9'.code }) return false
            val step = characters[1] - characters[0]
            if (abs(step) != 1) return false
            return (1 until characters.size).all { characters[it] - characters[it - 1] == step }
        }
    }
}
