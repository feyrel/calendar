package org.feyrel.calendar.ui

import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private val TIME_24_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

private class LocaleTimeFormatters(locale: Locale) {
    val time12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", locale)
    val gutter12: DateTimeFormatter = DateTimeFormatter.ofPattern("h a", locale)
    val reminder24: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", locale)
    val reminder12: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", locale)
    val sync24: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", locale)
    val sync12: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd h:mm:ss a", locale)
    val parse12Locale: DateTimeFormatter = DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern("h[:mm] a")
        .toFormatter(locale)
}

private val FORMATTERS_BY_LOCALE = ConcurrentHashMap<Locale, LocaleTimeFormatters>()

private fun formattersFor(locale: Locale): LocaleTimeFormatters =
    FORMATTERS_BY_LOCALE.computeIfAbsent(locale) { LocaleTimeFormatters(it) }

private val EDITOR_TIME_24_RE = Regex("""^(\d{1,2}):(\d{2})$""")
private val EDITOR_TIME_12_RE = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(a\.?\s*m\.?|p\.?\s*m\.?)$""", RegexOption.IGNORE_CASE)

fun String.capitalizeFirst(locale: Locale): String =
    replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }

fun formatTime(time: LocalTime, use24Hour: Boolean, locale: Locale = Locale.ENGLISH): String =
    time.format(if (use24Hour) TIME_24_FMT else formattersFor(locale).time12)

fun formatTime(zoned: ZonedDateTime, use24Hour: Boolean, locale: Locale = Locale.ENGLISH): String =
    formatTime(zoned.toLocalTime(), use24Hour, locale)

fun formatTimeRange(
    start: LocalTime,
    end: LocalTime,
    use24Hour: Boolean,
    separator: String = "–",
    locale: Locale = Locale.ENGLISH,
): String = "${formatTime(start, use24Hour, locale)}$separator${formatTime(end, use24Hour, locale)}"

fun formatTimeRange(
    start: ZonedDateTime,
    end: ZonedDateTime,
    use24Hour: Boolean,
    separator: String = "–",
    locale: Locale = Locale.ENGLISH,
): String = formatTimeRange(start.toLocalTime(), end.toLocalTime(), use24Hour, separator, locale)

fun formatGutterTime(time: LocalTime, use24Hour: Boolean, locale: Locale = Locale.ENGLISH): String = when {
    use24Hour -> time.format(TIME_24_FMT)
    time.minute == 0 -> time.format(formattersFor(locale).gutter12)
    else -> time.format(formattersFor(locale).time12)
}

fun formatReminderDateTime(zoned: ZonedDateTime, use24Hour: Boolean, locale: Locale = Locale.ENGLISH): String =
    zoned.format(if (use24Hour) formattersFor(locale).reminder24 else formattersFor(locale).reminder12).capitalizeFirst(locale)

fun formatSyncTimestamp(zoned: ZonedDateTime, use24Hour: Boolean, locale: Locale = Locale.ENGLISH): String =
    zoned.format(if (use24Hour) formattersFor(locale).sync24 else formattersFor(locale).sync12)

/**
 * Parses a time string entered in the event editor. Accepts both 24-hour (`9:00`, `14:30`)
 * and 12-hour (`9:00 AM`, `2:30pm`, `9am`, `9:00 a.m.`, or locale-formatted meridiem) notations
 * regardless of display preference.
 */
fun parseEditorTime(raw: String, locale: Locale = Locale.ENGLISH): LocalTime? {
    val trimmed = raw.trim().replace('\u202F', ' ').replace('\u00A0', ' ')
    EDITOR_TIME_24_RE.matchEntire(trimmed)?.let { m ->
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }
    EDITOR_TIME_12_RE.matchEntire(trimmed)?.let { m ->
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
        val isPm = m.groupValues[3].first().lowercaseChar() == 'p'
        if (h !in 1..12 || min !in 0..59) return null
        val hour24 = when {
            !isPm && h == 12 -> 0
            isPm && h == 12 -> 12
            isPm -> h + 12
            else -> h
        }
        return LocalTime.of(hour24, min)
    }
    if (locale != Locale.ENGLISH) {
        runCatching { LocalTime.parse(trimmed, formattersFor(locale).parse12Locale) }.getOrNull()?.let { return it }
    }
    return null
}
