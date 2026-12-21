package org.feyrel.calendar.ui.views

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val DayOfWeek.isWeekend: Boolean
    get() = this == DayOfWeek.SATURDAY || this == DayOfWeek.SUNDAY

/** Appends a date label whose first numeric field is the day of the month. */
internal fun AnnotatedString.Builder.appendDateWithWeekendHighlight(
    date: LocalDate,
    formatter: DateTimeFormatter,
    weekendColor: Color,
) {
    val label = date.format(formatter)
    val offset = length
    append(label)
    if (date.dayOfWeek.isWeekend) {
        val start = offset + label.indexOfFirst(Char::isDigit)
        addStyle(SpanStyle(color = weekendColor), start, start + date.dayOfMonth.toString().length)
    }
}
