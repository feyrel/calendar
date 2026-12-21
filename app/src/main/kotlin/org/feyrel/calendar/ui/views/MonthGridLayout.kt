package org.feyrel.calendar.ui.views

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Pure adaptive month-grid layout calculator returning the exact number of week rows
 * (4, 5, or 6) needed for [month] given [weekStartDay].
 */
data class MonthGridLayout(
    val month: YearMonth,
    val weekStartDay: DayOfWeek,
    val gridStart: LocalDate,
    val gridEnd: LocalDate,
    val weekCount: Int,
    val orderedWeekdays: List<DayOfWeek>,
    val weeks: List<List<LocalDate>>,
) {
    companion object {
        fun compute(month: YearMonth, weekStartDay: DayOfWeek): MonthGridLayout {
            val firstOfMonth = month.atDay(1)
            val lastOfMonth = month.atEndOfMonth()
            val leadingOffset = ((firstOfMonth.dayOfWeek.value - weekStartDay.value) + 7) % 7
            val gridStart = firstOfMonth.minusDays(leadingOffset.toLong())
            val trailingOffset = (6 - (((lastOfMonth.dayOfWeek.value - weekStartDay.value) + 7) % 7))
            val gridEnd = lastOfMonth.plusDays(trailingOffset.toLong())
            val totalDays = (ChronoUnit.DAYS.between(gridStart, gridEnd) + 1).toInt()
            val weekCount = totalDays / 7
            require(weekCount in 4..6) { "Unexpected weekCount $weekCount for $month" }
            val orderedWeekdays = List(7) { offset -> weekStartDay.plus(offset.toLong()) }
            val weeks = List(weekCount) { w ->
                List(7) { d -> gridStart.plusDays((w * 7 + d).toLong()) }
            }
            return MonthGridLayout(
                month = month,
                weekStartDay = weekStartDay,
                gridStart = gridStart,
                gridEnd = gridEnd,
                weekCount = weekCount,
                orderedWeekdays = orderedWeekdays,
                weeks = weeks,
            )
        }
    }
}
