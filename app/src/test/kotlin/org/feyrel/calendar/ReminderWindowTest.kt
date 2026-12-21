package org.feyrel.calendar

import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceException
import org.feyrel.calendar.model.RecurrenceExceptionType
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.reminders.upcomingReminders
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class ReminderWindowTest {
    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val event = CalendarEvent(
        id = "test", calendarId = "cal", title = "Event", allDay = true,
        startEpochMillis = 0, endEpochMillis = 0, startDateIso = "2026-02-15", endDateIso = "2026-02-15",
        reminders = listOf(ReminderSpec(0)),
    )

    @Test
    fun farFutureOneOffAndLongLeadTimesAreScheduled() {
        assertEquals(Instant.parse("2026-02-15T00:00:00Z"), upcomingReminders(event, now, zone).single().trigger)
        val series = event.copy(recurrenceRule = RecurrenceRule(RecurrenceFrequency.YEARLY),
            reminders = listOf(ReminderSpec(40 * 1440)))
        assertEquals(Instant.parse("2026-01-06T00:00:00Z"), upcomingReminders(series, now, zone).single().trigger)
    }

    @Test
    fun refreshExtendsTheWindowAndIncludesExceptionOnlyReminders() {
        val series = event.copy(recurrenceRule = RecurrenceRule(RecurrenceFrequency.YEARLY),
            reminders = emptyList(), exceptions = listOf(RecurrenceException(
                eventId = event.id, originalDateIso = event.startDateIso, type = RecurrenceExceptionType.MODIFIED,
                overrideReminders = listOf(ReminderSpec(0)),
            )))
        assertEquals(0, upcomingReminders(series, now, zone).size)
        assertEquals(1, upcomingReminders(series, now.plus(Duration.ofDays(20)), zone).size)
    }

    @Test
    fun distantRecurringAlarmSurvivesACancelledOccurrence() {
        val series = event.copy(
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.YEARLY, interval = 6),
            exceptions = listOf(RecurrenceException(event.id, "2032-02-15", RecurrenceExceptionType.CANCELLED)),
        )
        val next = org.feyrel.calendar.reminders.findNextReminder(
            listOf(series), Instant.parse("2026-02-16T00:00:00Z"), emptySet(), zone,
        )
        assertEquals(Instant.parse("2038-02-15T00:00:00Z"), next?.trigger)
    }
}
