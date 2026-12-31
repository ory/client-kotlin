package sh.ory.oryclient

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OryPinPolicyTest {

    @Test
    fun `the default policy accepts a PIN of 4 to 32 characters`() {
        val pins = listOf("2580", "1357", "0112", "7531", "135791", "1235", "a1b2", "12".repeat(16))

        for (pin in pins) {
            assertNull(OryPinPolicy.Default.violation(pin), "PIN $pin")
        }
    }

    @Test
    fun `the default policy rejects a PIN shorter than 4 characters`() {
        for (pin in listOf("", "1", "258")) {
            assertEquals(OryPinPolicy.Violation.TooShort(4), OryPinPolicy.Default.violation(pin), "PIN \"$pin\"")
        }
    }

    @Test
    fun `the default policy rejects a PIN longer than 32 characters`() {
        // Given a PIN of 33 characters
        val pin = "12".repeat(16) + "3"

        // When the default policy checks it
        val violation = OryPinPolicy.Default.violation(pin)

        // Then it is too long
        assertEquals(OryPinPolicy.Violation.TooLong(32), violation)
    }

    @Test
    fun `the default policy rejects a PIN that repeats one character`() {
        for (pin in listOf("0000", "1111", "9999", "777777", "aaaa")) {
            assertEquals(OryPinPolicy.Violation.RepeatedCharacter, OryPinPolicy.Default.violation(pin), "PIN $pin")
        }
    }

    @Test
    fun `the default policy rejects a run of consecutive digits`() {
        for (pin in listOf("1234", "0123", "4321", "6789", "9876", "123456", "543210")) {
            assertEquals(OryPinPolicy.Violation.SequentialDigits, OryPinPolicy.Default.violation(pin), "PIN $pin")
        }
    }

    @Test
    fun `the default policy counts characters, not UTF-16 units`() {
        // Given a PIN of four characters outside the Basic Multilingual Plane, eight UTF-16 units
        val pin = "🔑🔒🔑🔒"

        // Then it is long enough and not one repeated character
        assertNull(OryPinPolicy.Default.violation(pin))
        assertEquals(OryPinPolicy.Violation.TooShort(4), OryPinPolicy.Default.violation("🔑🔒🔑"))
    }

    @Test
    fun `the digits of every script follow the same rules`() {
        assertEquals(OryPinPolicy.Violation.SequentialDigits, OryPinPolicy.Default.violation("١٢٣٤"))
        assertEquals(OryPinPolicy.Violation.SequentialDigits, OryPinPolicy.Default.violation("９８７６"))
        assertEquals(OryPinPolicy.Violation.RepeatedCharacter, OryPinPolicy.Default.violation("1١۱१"))
        assertNull(OryPinPolicy.Default.violation("٢٥٨٠"))
    }

    @Test
    fun `a custom policy gets every decimal digit as 0 to 9, and all other characters as typed`() {
        // Given a policy that knows only ASCII digits
        val digitsOnly = OryPinPolicy { pin ->
            if (pin.all { it in '0'..'9' }) null else OryPinPolicy.Violation.Custom("Use digits only.")
        }

        // Then
        assertNull(digitsOnly.violation("٢٥٨٠"))
        assertEquals(OryPinPolicy.Violation.Custom("Use digits only."), digitsOnly.violation("二五八〇"))
    }

    @Test
    fun `a custom policy replaces the default rules`() {
        // Given a policy that only asks for digits
        val digitsOnly = OryPinPolicy { pin ->
            if (pin.all(Char::isDigit)) null else OryPinPolicy.Violation.Custom("Use digits only.")
        }

        // Then the default rules no longer apply
        assertNull(digitsOnly.violation("1111"))
        assertEquals(OryPinPolicy.Violation.Custom("Use digits only."), digitsOnly.violation("abcd"))
    }

    @Test
    fun `a policy violation describes the broken rule`() {
        assertEquals(
            "Use a PIN with at least 4 characters.",
            OryClientException.PinPolicyViolation(OryPinPolicy.Violation.TooShort(4)).message,
        )
        assertEquals(
            "Use digits only.",
            OryClientException.PinPolicyViolation(OryPinPolicy.Violation.Custom("Use digits only.")).message,
        )
    }
}
