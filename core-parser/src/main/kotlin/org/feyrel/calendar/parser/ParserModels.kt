package org.feyrel.calendar.parser

import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

data class CalendarTarget(
    val id: String,
    val name: String,
    val colorArgb: Long = 0xFF7AA2F7,
    val defaultDurationMinutes: Int? = null,
)

data class ParseContext(
    val clock: Clock = Clock.systemDefaultZone(),
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val locale: Locale = Locale.ENGLISH,
    val preselectedDate: LocalDate? = null,
    val availableCalendars: List<CalendarTarget> = emptyList(),
    val defaultCalendarId: String? = null,
    val defaultDurationMinutes: Int = 60,
    val preselectedStartTime: LocalTime? = null,
    val preselectedDurationMinutes: Int? = null,
    val use24HourClock: Boolean = false,
)

enum class SpanKind {
    DATE,
    TIME,
    DURATION,
    RECURRENCE,
    REMINDER,
    CALENDAR,
    LOCATION,
    NOTE,
    ERROR,
    AMBIGUOUS,
}

data class TokenSpan(
    val start: Int,
    val endExclusive: Int,
    val kind: SpanKind,
)

enum class DiagnosticSeverity {
    ERROR,
    AMBIGUITY,
    INFO,
}

data class ParseDiagnostic(
    val severity: DiagnosticSeverity,
    val message: String,
    val start: Int? = null,
    val endExclusive: Int? = null,
)

data class ParseResult(
    val rawInput: String,
    val title: String,
    val startDate: LocalDate?,
    val endDateInclusive: LocalDate?,
    val dateFromPreselection: Boolean,
    val allDay: Boolean,
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    val durationMinutes: Int?,
    val usedDefaultDuration: Boolean,
    val recurrenceRule: RecurrenceRule?,
    val calendarId: String?,
    val calendarName: String?,
    val location: String = "",
    val note: String = "",
    val reminders: List<ReminderSpec>,
    val spans: List<TokenSpan>,
    val diagnostics: List<ParseDiagnostic>,
    val zoneId: ZoneId,
    val relativeStartInstant: Instant? = null,
    val additionalDates: List<LocalDate> = emptyList(),
) {
    val allDates: List<LocalDate>
        get() = if (startDate == null) emptyList() else listOf(startDate) + additionalDates

    val hasErrors: Boolean
        get() = diagnostics.any { it.severity == DiagnosticSeverity.ERROR }

    val hasAmbiguities: Boolean
        get() = diagnostics.any { it.severity == DiagnosticSeverity.AMBIGUITY }

    val canSave: Boolean
        get() = rawInput.isNotBlank() &&
            title.isNotBlank() &&
            startDate != null &&
            !hasErrors &&
            !hasAmbiguities

    fun toCalendarEvent(
        fallbackCalendarId: String,
        eventId: String = UUID.randomUUID().toString(),
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): CalendarEvent {
        require(canSave) { "Cannot build CalendarEvent from incomplete or invalid ParseResult" }
        val sDate = requireNotNull(startDate)
        val eDate = endDateInclusive ?: sDate
        val calId = calendarId ?: fallbackCalendarId

        return if (allDay || startTime == null) {
            val startZdt = sDate.atStartOfDay(zoneId)
            val endZdt = eDate.plusDays(1).atStartOfDay(zoneId)
            CalendarEvent(
                id = eventId,
                calendarId = calId,
                title = title,
                description = note,
                location = location,
                allDay = true,
                startEpochMillis = startZdt.toInstant().toEpochMilli(),
                endEpochMillis = endZdt.toInstant().toEpochMilli(),
                startDateIso = sDate.toString(),
                endDateIso = eDate.toString(),
                startLocalTimeIso = null,
                durationMinutes = ((java.time.temporal.ChronoUnit.DAYS.between(sDate, eDate) + 1) * 1440).toInt(),
                zoneId = zoneId.id,
                recurrenceRule = recurrenceRule,
                reminders = reminders,
                createdAtUtc = nowEpochMillis,
                updatedAtUtc = nowEpochMillis,
            )
        } else {
            val startZdt = relativeStartInstant?.atZone(zoneId) ?: sDate.atTime(startTime).atZone(zoneId)
            val durMins = (durationMinutes ?: 60).coerceAtLeast(1)
            val endZdt = startZdt.plusMinutes(durMins.toLong())
            CalendarEvent(
                id = eventId,
                calendarId = calId,
                title = title,
                description = note,
                location = location,
                allDay = false,
                startEpochMillis = startZdt.toInstant().toEpochMilli(),
                endEpochMillis = endZdt.toInstant().toEpochMilli(),
                startDateIso = sDate.toString(),
                endDateIso = endZdt.toLocalDate().toString(),
                startLocalTimeIso = String.format(Locale.ROOT, "%02d:%02d", startTime.hour, startTime.minute),
                durationMinutes = durMins,
                zoneId = zoneId.id,
                recurrenceRule = recurrenceRule,
                reminders = reminders,
                createdAtUtc = nowEpochMillis,
                updatedAtUtc = nowEpochMillis,
            )
        }
    }

    fun toCalendarEvents(
        fallbackCalendarId: String,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): List<CalendarEvent> {
        require(canSave) { "Cannot build CalendarEvents from incomplete or invalid ParseResult" }
        if (additionalDates.isEmpty()) {
            return listOf(toCalendarEvent(fallbackCalendarId, nowEpochMillis = nowEpochMillis))
        }
        return allDates.map { date ->
            copy(
                startDate = date,
                endDateInclusive = date,
                additionalDates = emptyList(),
            ).toCalendarEvent(
                fallbackCalendarId = fallbackCalendarId,
                eventId = UUID.randomUUID().toString(),
                nowEpochMillis = nowEpochMillis,
            )
        }
    }
}

data class SyntaxHelpItem(
    val example: String,
    val meaning: String,
)
