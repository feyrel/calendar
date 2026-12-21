package org.feyrel.calendar

import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.ui.views.hasEnded
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class EventAppearanceTest {
    private val zone = ZoneId.of("Europe/Vienna")
    private val date = LocalDate.of(2026, 12, 3)
    private val start = date.atTime(14, 0).atZone(zone).toInstant()
    private val end = start.plusSeconds(60 * 60L)
    private val event = CalendarEvent(
        id = "event",
        calendarId = "calendar",
        title = "Event",
        startEpochMillis = start.toEpochMilli(),
        endEpochMillis = end.toEpochMilli(),
        startDateIso = date.toString(),
        endDateIso = date.toString(),
        startLocalTimeIso = "14:00",
        zoneId = zone.id,
    )

    @Test
    fun timedOccurrencesGrayAtTheirOwnEndTime() {
        val series = event.copy(recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, count = 2))
        val occurrences = RecurrenceEngine.expandEvents(listOf(series), date, date.plusDays(1), zone)
        assertFalse(occurrences.first().hasEnded(end.minusSeconds(1), date))
        assertTrue(occurrences.first().hasEnded(end, date))
        assertFalse(occurrences.last().hasEnded(end, date))
        assertFalse(event.hasEnded(end.minusSeconds(1), date))
        assertTrue(event.hasEnded(end, date))
    }

    @Test
    fun allDayEventStaysActiveThroughItsFinalCalendarDate() {
        val finalDate = date.plusDays(1)
        val allDay = event.copy(allDay = true, endDateIso = finalDate.toString())
        val occurrence = RecurrenceEngine.expandEvents(listOf(allDay), date, finalDate, zone).single()
        val lastMinute = finalDate.atTime(23, 59).atZone(zone).toInstant()
        val nextMidnight = finalDate.plusDays(1).atStartOfDay(zone).toInstant()
        assertFalse(occurrence.hasEnded(lastMinute, finalDate))
        assertFalse(allDay.hasEnded(lastMinute, finalDate))
        assertTrue(occurrence.hasEnded(nextMidnight, finalDate.plusDays(1)))
        assertTrue(allDay.hasEnded(nextMidnight, finalDate.plusDays(1)))
    }
}
