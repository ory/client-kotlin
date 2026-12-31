package sh.ory.oryclient.internal.deviceauthn

/**
 * The string with the decimal digits of every script, such as `٣` or `３`, as `0`
 * to `9`. Every other character stays as it is, also other numbers, such as `²`
 * or `四`.
 */
internal fun String.withAsciiDigits(): String = buildString(length) {
    this@withAsciiDigits.codePoints().forEach { character ->
        appendCodePoint(if (Character.isDigit(character)) '0'.code + Character.digit(character, 10) else character)
    }
}
