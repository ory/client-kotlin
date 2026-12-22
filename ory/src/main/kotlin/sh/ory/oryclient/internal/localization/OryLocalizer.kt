package sh.ory.oryclient.internal.localization

import android.content.Context
import android.icu.text.DateFormat
import android.icu.text.ListFormatter
import android.icu.text.MessageFormat
import android.icu.text.MessagePattern
import android.icu.text.NumberFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.TimeZone
import android.icu.util.ULocale
import java.text.FieldPosition
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Date
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import sh.ory.oryclient.OryJsonValue
import sh.ory.oryclient.OryUiMessage
import sh.ory.oryclient.OryUiMessageId
import sh.ory.oryclient.R

/**
 * Formats the library's texts and Ory's messages from its string resources, which hold ICU
 * MessageFormat patterns. Formatting uses the locale of the resources Android resolved, so dates,
 * numbers and plurals match the language of the text even when the app's resource filters left
 * out the device language. Dates show in [timeZone], or in the device's time zone when it is `null`.
 */
internal class OryLocalizer(context: Context, private val timeZone: TimeZone? = null) {

    private val resources = context.resources

    private val locale: ULocale = ULocale.forLanguageTag(resources.getString(R.string.ory_localization))

    fun text(id: Int, arguments: Map<String, Any> = emptyMap()): String = format(resources.getString(id), arguments)

    /** [message] in the app's language, or `null` without a resource for its id or a context value its text needs. */
    fun message(message: OryUiMessage): String? {
        val id = messageResources[message.id.value] ?: return null
        val pattern = resources.getString(id)
        val values = values(message.context, dateArguments(pattern))
        if (!values.keys.containsAll(argumentNames(pattern))) return null
        return format(pattern, values)
    }

    private fun format(pattern: String, arguments: Map<String, Any>): String {
        val messageFormat = MessageFormat(pattern, locale)
        if (timeZone != null) {
            for (name in dateArguments(pattern)) {
                (messageFormat.getFormatByArgumentName(name) as? DateFormat)?.timeZone = timeZone
            }
        }
        return messageFormat.format(arguments, StringBuffer(), FieldPosition(0)).toString()
    }

    private fun values(context: Map<String, OryJsonValue>, dates: Set<String>): Map<String, Any> {
        val result = mutableMapOf<String, Any>()
        for ((key, value) in context) {
            when {
                value is OryJsonValue.ArrayValue -> {
                    val list = ListFormatter.getInstance(locale).format(value.values.mapNotNull(::listItem))
                    result[key] = list
                    result["${key}_list"] = list
                    result["${key}_count"] = value.values.size
                }
                key.endsWith("_unix") && value is OryJsonValue.IntValue -> addTimestamp(value.value.toDouble(), key, result)
                key.endsWith("_unix") && value is OryJsonValue.DoubleValue -> addTimestamp(value.value, key, result)
                // Kratos sends an empty property for errors about the whole form, which the
                // catalog texts cannot phrase, so the message falls back to the server text.
                key == "property" && value is OryJsonValue.StringValue && value.value.isEmpty() -> Unit
                key == "property" && value is OryJsonValue.StringValue ->
                    result[key] = propertyResources[value.value]?.let(::text) ?: value.value
                value is OryJsonValue.StringValue && key in dates -> parseDate(value.value)?.let { result[key] = it }
                value is OryJsonValue.StringValue -> result[key] = value.value
                value is OryJsonValue.IntValue && key in dates ->
                    if (abs(value.value.toDouble()) <= LATEST_TIMESTAMP) result[key] = Date(value.value * 1000)
                value is OryJsonValue.IntValue -> result[key] = value.value
                value is OryJsonValue.DoubleValue -> result[key] = value.value
                value is OryJsonValue.BooleanValue -> result[key] = value.value.toString()
            }
        }
        return result
    }

    private fun addTimestamp(seconds: Double, key: String, result: MutableMap<String, Any>) {
        if (seconds.isNaN() || abs(seconds) > LATEST_TIMESTAMP) return
        val remaining = seconds - System.currentTimeMillis() / 1000.0
        result[key] = Date((seconds * 1000).toLong())
        result["${key}_until_minutes"] = ceil(remaining / 60).toLong()
        result["${key}_until_relative"] = relativeTime(ceil(max(0.0, remaining)).toLong())
    }

    /** The wait as relative time, for example "in 5 minutes": the largest unit that counts at least two, rounded up. */
    private fun relativeTime(seconds: Long): String {
        val formatter = RelativeDateTimeFormatter.getInstance(locale)
        val units = listOf(
            86_400L to RelativeDateTimeFormatter.RelativeUnit.DAYS,
            3_600L to RelativeDateTimeFormatter.RelativeUnit.HOURS,
            60L to RelativeDateTimeFormatter.RelativeUnit.MINUTES,
        )
        for ((size, unit) in units) {
            if (seconds >= 2 * size) {
                val count = (seconds + size - 1) / size
                return formatter.format(count.toDouble(), RelativeDateTimeFormatter.Direction.NEXT, unit)
            }
        }
        if (seconds == 0L) {
            return formatter.format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)
        }
        return formatter.format(seconds.toDouble(), RelativeDateTimeFormatter.Direction.NEXT, RelativeDateTimeFormatter.RelativeUnit.SECONDS)
    }

    private fun listItem(value: OryJsonValue): String? = when (value) {
        is OryJsonValue.StringValue -> value.value
        is OryJsonValue.IntValue -> NumberFormat.getInstance(locale).format(value.value)
        is OryJsonValue.DoubleValue -> NumberFormat.getInstance(locale).format(value.value)
        is OryJsonValue.ObjectValue -> nestedMessage(value.values)
        else -> null
    }

    private fun nestedMessage(fields: Map<String, OryJsonValue>): String? {
        val text = (fields["text"] as? OryJsonValue.StringValue)?.value ?: return null
        val id = (fields["id"] as? OryJsonValue.IntValue)?.value ?: return text
        val context = (fields["context"] as? OryJsonValue.ObjectValue)?.values.orEmpty()
        return message(OryUiMessage(OryUiMessageId(id), text, OryUiMessage.Kind.Info, context)) ?: text
    }

    private fun parseDate(text: String): Date? {
        val instant = try {
            OffsetDateTime.parse(text).toInstant()
        } catch (_: DateTimeParseException) {
            return null
        }
        return if (abs(instant.epochSecond.toDouble()) <= LATEST_TIMESTAMP) Date.from(instant) else null
    }

    private companion object {
        /** 9999-12-31T23:59:59Z. A date or `*_unix` value beyond it is left out, so the message falls back to its text. */
        const val LATEST_TIMESTAMP = 253_402_300_799.0

        val dateArgument = Regex("""\{\s*(\w+)\s*,\s*date\b""")

        fun dateArguments(pattern: String): Set<String> =
            dateArgument.findAll(pattern).map { it.groupValues[1] }.toSet()

        fun argumentNames(pattern: String): Set<String> {
            val parsed = MessagePattern(pattern)
            return (0 until parsed.countParts())
                .map(parsed::getPart)
                .filter { it.type == MessagePattern.Part.Type.ARG_NAME }
                .map(parsed::getSubstring)
                .toSet()
        }
    }
}
