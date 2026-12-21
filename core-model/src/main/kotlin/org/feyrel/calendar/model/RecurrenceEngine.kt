package org.feyrel.calendar.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Deterministic recurrence and multi-day event expansion engine.
 *
 * Timed recurring events are expanded in the event's IANA [ZoneId] using the wall-clock
 * [CalendarEvent.startLocalTimeIso] so recurring meetings stay at the same local clock time
 * across DST spring-forward and fall-back transitions.
 *
 * All-day events are anchored strictly to [LocalDate] so time-zone changes never shift dates.
 */
object RecurrenceEngine {

    fun expandEvents(
        events: List<CalendarEvent>,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        displayZone: ZoneId,
    ): List<EventOccurrence> {
        val out = mutableListOf<EventOccurrence>()
        for (event in events) {
            if (event.deleted) continue
            out += expandSingleEvent(event, rangeStart, rangeEnd, displayZone)
        }
        return out.sortedWith(
            compareBy<EventOccurrence> { it.startDate }
                .thenByDescending { it.allDay }
                .thenBy { it.startZoned.toInstant() }
                .thenBy { it.title.lowercase() }
        )
    }

    fun expandSingleEvent(
        event: CalendarEvent,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        displayZone: ZoneId,
    ): List<EventOccurrence> {
        if (event.deleted || rangeEnd.isBefore(rangeStart)) return emptyList()

        val eventZone = runCatching { ZoneId.of(event.zoneId) }.getOrDefault(displayZone)
        val rule = event.recurrenceRule

        if (rule == null) {
            val occ = buildOccurrence(event, LocalDate.parse(event.startDateIso), eventZone, displayZone, isRecurring = false, exception = null)
            return if (overlapsRange(occ.startDate, occ.endDateInclusive, rangeStart, rangeEnd)) {
                listOf(occ)
            } else {
                emptyList()
            }
        }

        val exceptionMap = event.exceptions.associateBy { it.originalDateIso }
        val seriesStart = LocalDate.parse(event.startDateIso)
        val untilDate = rule.untilDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val spanDays = ChronoUnit.DAYS.between(seriesStart, LocalDate.parse(event.endDateIso)).coerceAtLeast(0L)

        // A date in the event's zone can appear up to two dates away in the display zone.
        val zoneMargin = if (!event.allDay && eventZone != displayZone) 2L else 0L
        val first = maxOf(seriesStart, rangeStart.minusDays(spanDays + zoneMargin))
        val last = minOf(rangeEnd.plusDays(zoneMargin), untilDate ?: LocalDate.MAX)
        val occurrences = mutableListOf<EventOccurrence>()

        fun addOccurrence(date: LocalDate) {
            val exception = exceptionMap[date.toString()]
            if (exception?.type == RecurrenceExceptionType.CANCELLED) return
            val occurrence = buildOccurrence(event, date, eventZone, displayZone, true, exception)
            if (overlapsRange(occurrence.startDate, occurrence.endDateInclusive, rangeStart, rangeEnd)) {
                occurrences += occurrence
            }
        }

        forEachSeriesDate(seriesStart, rule, first, last, ::addOccurrence)
        // Moved or extended overrides can enter this window from either side. Check their
        // original slot against the rule (including COUNT and UNTIL) without replaying the gap.
        for (exception in exceptionMap.values) {
            if (exception.type != RecurrenceExceptionType.MODIFIED) continue
            val original = runCatching { LocalDate.parse(exception.originalDateIso) }.getOrNull() ?: continue
            if (original in first..last || original < seriesStart || (untilDate != null && original > untilDate)) continue
            forEachSeriesDate(seriesStart, rule, original, original, ::addOccurrence)
        }
        if (exceptionMap.isNotEmpty()) occurrences.sortBy { it.occurrenceDateIso }
        return occurrences
    }

    private fun forEachSeriesDate(
        start: LocalDate,
        rule: RecurrenceRule,
        first: LocalDate,
        last: LocalDate,
        emit: (LocalDate) -> Unit,
    ) {
        if (first > last) return
        val interval = rule.interval.toLong()
        val limit = rule.count?.toLong() ?: Long.MAX_VALUE
        if (rule.frequency == RecurrenceFrequency.WEEKLY) {
            val monday = start.with(DayOfWeek.MONDAY)
            val weekdays = rule.dayOfWeeks().ifEmpty { setOf(start.dayOfWeek) }.sorted()
            val omitted = weekdays.count { it < start.dayOfWeek }
            val firstWeek = ChronoUnit.WEEKS.between(monday, first) / interval
            val lastWeek = ChronoUnit.WEEKS.between(monday, last) / interval
            for (week in firstWeek..lastWeek) {
                val base = monday.plusWeeks(week * interval)
                for ((offset, weekday) in weekdays.withIndex()) {
                    val ordinal = week * weekdays.size + offset - omitted
                    if (ordinal >= limit) return
                    val candidate = base.with(weekday)
                    if (candidate in first..last) emit(candidate)
                }
            }
            return
        }

        // Count periods from a common calendar boundary so short months and leap years
        // still clamp the original day of month, including for a range starting mid-period.
        val unit = when (rule.frequency) {
            RecurrenceFrequency.DAILY -> ChronoUnit.DAYS
            RecurrenceFrequency.MONTHLY -> ChronoUnit.MONTHS
            RecurrenceFrequency.YEARLY -> ChronoUnit.YEARS
            RecurrenceFrequency.WEEKLY -> error("Weekly series handled above")
        }
        fun period(date: LocalDate): Long = when (unit) {
            ChronoUnit.MONTHS -> 12L * (date.year - start.year).toLong() + date.monthValue - start.monthValue
            ChronoUnit.YEARS -> date.year.toLong() - start.year
            else -> ChronoUnit.DAYS.between(start, date)
        } / interval
        for (index in period(first)..minOf(period(last), limit - 1)) {
            val candidate = start.plus(index * interval, unit)
            if (candidate in first..last) emit(candidate)
        }
    }

    private fun buildOccurrence(
        event: CalendarEvent,
        occurrenceDate: LocalDate,
        eventZone: ZoneId,
        displayZone: ZoneId,
        isRecurring: Boolean,
        exception: RecurrenceException?,
    ): EventOccurrence {
        val isOverride = exception?.type == RecurrenceExceptionType.MODIFIED
        val effectiveAllDay = exception?.overrideAllDay ?: event.allDay
        val title = exception?.overrideTitle ?: event.title
        val description = exception?.overrideDescription ?: event.description
        val location = exception?.overrideLocation ?: event.location
        val reminders = exception?.overrideReminders ?: event.reminders

        if (effectiveAllDay) {
            val origStart = LocalDate.parse(event.startDateIso)
            val origEnd = LocalDate.parse(event.endDateIso)
            val spanDays = ChronoUnit.DAYS.between(origStart, origEnd).coerceAtLeast(0L)
            val startDate = exception?.overrideStartDateIso?.let { LocalDate.parse(it) } ?: occurrenceDate
            val endDate = exception?.overrideEndDateIso?.let { maxOf(startDate, LocalDate.parse(it)) }
                ?: startDate.plusDays(spanDays)
            val startZoned = startDate.atStartOfDay(displayZone)
            val endZoned = endDate.plusDays(1).atStartOfDay(displayZone)
            return EventOccurrence(
                event = event,
                occurrenceDateIso = occurrenceDate.toString(),
                isRecurringInstance = isRecurring,
                isExceptionOverride = isOverride,
                title = title,
                description = description,
                location = location,
                allDay = true,
                startZoned = startZoned,
                endZoned = endZoned,
                startDate = startDate,
                endDateInclusive = endDate,
                reminders = reminders,
            )
        }

        val startInEventZone: ZonedDateTime
        val endInEventZone: ZonedDateTime

        if (isOverride && exception?.overrideStartEpochMillis != null && exception.overrideEndEpochMillis != null) {
            startInEventZone = Instant.ofEpochMilli(exception.overrideStartEpochMillis).atZone(eventZone)
            endInEventZone = Instant.ofEpochMilli(exception.overrideEndEpochMillis).atZone(eventZone)
        } else if (!isRecurring) {
            startInEventZone = Instant.ofEpochMilli(event.startEpochMillis).atZone(eventZone)
            endInEventZone = Instant.ofEpochMilli(event.endEpochMillis).atZone(eventZone)
        } else {
            val localTime = event.startLocalTimeIso?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                ?: Instant.ofEpochMilli(event.startEpochMillis).atZone(eventZone).toLocalTime()
            // Wall-clock anchoring in event's IANA zone preserves local clock time across DST transitions
            startInEventZone = occurrenceDate.atTime(localTime).atZone(eventZone)
            val durMins = event.durationMinutes.coerceAtLeast(1).toLong()
            endInEventZone = startInEventZone.plusMinutes(durMins)
        }

        val startDisplay = startInEventZone.withZoneSameInstant(displayZone)
        val endDisplay = endInEventZone.withZoneSameInstant(displayZone)
        val startDate = startDisplay.toLocalDate()
        // If an event ends cleanly at 00:00 of the next day (e.g., 23:00-00:00), keep inclusive end date on startDate
        val endDateInclusive = if (endDisplay.toLocalTime() == LocalTime.MIDNIGHT && endDisplay.toLocalDate().isAfter(startDate)) {
            endDisplay.toLocalDate().minusDays(1)
        } else {
            maxOf(startDate, endDisplay.toLocalDate())
        }

        return EventOccurrence(
            event = event,
            occurrenceDateIso = occurrenceDate.toString(),
            isRecurringInstance = isRecurring,
            isExceptionOverride = isOverride,
            title = title,
            description = description,
            location = location,
            allDay = false,
            startZoned = startDisplay,
            endZoned = endDisplay,
            startDate = startDate,
            endDateInclusive = endDateInclusive,
            reminders = reminders,
        )
    }

    private fun overlapsRange(
        start: LocalDate,
        endInclusive: LocalDate,
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
    ): Boolean = !endInclusive.isBefore(rangeStart) && !start.isAfter(rangeEnd)
}
