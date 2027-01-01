package org.feyrel.calendar.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RecurrenceAndIcsTest {

    @Test
    fun `daily windows seek from any age and respect the original count`() {
        val zone = ZoneId.of("UTC")
        val week = LocalDate.of(2026, 12, 1)
        for (start in listOf(week.minusDays(1), week.minusYears(10), week.minusYears(36))) {
            val event = CalendarEvent(
                id = "daily", calendarId = "test", title = "Series", allDay = true,
                startEpochMillis = 0, endEpochMillis = 0,
                startDateIso = start.toString(), endDateIso = start.toString(),
                recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY),
            )
            val last = week.plusDays(6)
            assertEquals(7, RecurrenceEngine.expandSingleEvent(event, week, last, zone).size)
            val count = java.time.temporal.ChronoUnit.DAYS.between(start, week).toInt() + 2
            val finite = event.copy(recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, count = count))
            assertEquals(2, RecurrenceEngine.expandSingleEvent(finite, week, last, zone).size)
        }
    }

    @Test
    fun `a narrow range includes recurring dates that cross time zones`() {
        val eventZone = ZoneId.of("Pacific/Kiritimati")
        val displayZone = ZoneId.of("Pacific/Honolulu")
        val start = LocalDate.of(2026, 12, 3).atTime(9, 0).atZone(eventZone)
        val displayDate = start.withZoneSameInstant(displayZone).toLocalDate()
        val event = CalendarEvent(
            id = "time-zone", calendarId = "cal", title = "Call",
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = start.toLocalDate().toString(), endDateIso = start.toLocalDate().toString(),
            startLocalTimeIso = "09:00", zoneId = eventZone.id,
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, count = 2),
        )

        val first = RecurrenceEngine.expandSingleEvent(event, displayDate, displayDate, displayZone).single()
        val nextDate = displayDate.plusDays(1)
        val next = RecurrenceEngine.expandSingleEvent(event, nextDate, nextDate, displayZone).single()
        assertEquals(start.toLocalDate().toString(), first.occurrenceDateIso)
        assertEquals(start.toLocalDate().plusDays(1).toString(), next.occurrenceDateIso)
    }

    @Test
    fun `an occurrence moved into an earlier window appears only in its new window`() {
        val zone = ZoneId.of("UTC")
        val seriesStart = LocalDate.of(2026, 12, 3)
        val originalDate = seriesStart.plusWeeks(3)
        val movedDate = seriesStart.plusDays(1)
        val event = CalendarEvent(
            id = "moved", calendarId = "cal", title = "Meeting", allDay = true,
            startEpochMillis = 0, endEpochMillis = 0,
            startDateIso = seriesStart.toString(), endDateIso = seriesStart.toString(),
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.WEEKLY),
            exceptions = listOf(
                RecurrenceException(
                    eventId = "moved", originalDateIso = originalDate.toString(),
                    type = RecurrenceExceptionType.MODIFIED, overrideStartDateIso = movedDate.toString(),
                ),
            ),
        )

        val occurrence = RecurrenceEngine.expandSingleEvent(event, movedDate, movedDate, zone).single()
        assertEquals(originalDate.toString(), occurrence.occurrenceDateIso)
        assertTrue(RecurrenceEngine.expandSingleEvent(event, originalDate, originalDate, zone).isEmpty())
    }

    @Test
    fun `weekly recurrence across spring-forward DST keeps wall-clock time`() {
        // Europe/Berlin springs forward on 2026-03-29 (CET +01:00 -> CEST +02:00)
        val berlin = ZoneId.of("Europe/Berlin")
        val start = ZonedDateTime.of(2026, 3, 23, 9, 0, 0, 0, berlin) // Monday before DST
        val end = start.plusHours(1)

        val event = CalendarEvent(
            id = "evt-dst-1",
            calendarId = "cal-1",
            title = "Weekly Standup",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = end.toInstant().toEpochMilli(),
            startDateIso = "2026-03-23",
            endDateIso = "2026-03-23",
            startLocalTimeIso = "09:00",
            durationMinutes = 60,
            zoneId = "Europe/Berlin",
            recurrenceRule = RecurrenceRule.fromDayOfWeeks(
                frequency = RecurrenceFrequency.WEEKLY,
                interval = 1,
                days = setOf(DayOfWeek.MONDAY),
            ),
        )

        val occs = RecurrenceEngine.expandSingleEvent(
            event = event,
            rangeStart = LocalDate.of(2026, 3, 20),
            rangeEnd = LocalDate.of(2026, 4, 10),
            displayZone = berlin,
        )

        assertEquals(3, occs.size)
        // Before DST: 2026-03-23 09:00+01:00
        assertEquals(LocalDate.of(2026, 3, 23), occs[0].startDate)
        assertEquals(LocalTime.of(9, 0), occs[0].startZoned.toLocalTime())
        assertEquals("+01:00", occs[0].startZoned.offset.id)
        // After DST: 2026-03-30 09:00+02:00 (stays 09:00 local time, NOT shifted to 10:00!)
        assertEquals(LocalDate.of(2026, 3, 30), occs[1].startDate)
        assertEquals(LocalTime.of(9, 0), occs[1].startZoned.toLocalTime())
        assertEquals("+02:00", occs[1].startZoned.offset.id)
        // 2026-04-06 09:00+02:00
        assertEquals(LocalDate.of(2026, 4, 6), occs[2].startDate)
        assertEquals(LocalTime.of(9, 0), occs[2].startZoned.toLocalTime())
    }

    @Test
    fun `weekly recurrence across fall-back DST keeps wall-clock time`() {
        // America/New_York falls back on 2026-11-01 (EDT -04:00 -> EST -05:00)
        val ny = ZoneId.of("America/New_York")
        val start = ZonedDateTime.of(2026, 10, 26, 14, 30, 0, 0, ny)
        val event = CalendarEvent(
            id = "evt-dst-2",
            calendarId = "cal-1",
            title = "Sync Call",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusMinutes(45).toInstant().toEpochMilli(),
            startDateIso = "2026-10-26",
            endDateIso = "2026-10-26",
            startLocalTimeIso = "14:30",
            durationMinutes = 45,
            zoneId = "America/New_York",
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.WEEKLY, interval = 1, byDays = setOf("MO")),
        )

        val occs = RecurrenceEngine.expandSingleEvent(
            event = event,
            rangeStart = LocalDate.of(2026, 10, 25),
            rangeEnd = LocalDate.of(2026, 11, 5),
            displayZone = ny,
        )

        assertEquals(2, occs.size)
        assertEquals(LocalTime.of(14, 30), occs[0].startZoned.toLocalTime())
        assertEquals("-04:00", occs[0].startZoned.offset.id)
        assertEquals(LocalTime.of(14, 30), occs[1].startZoned.toLocalTime())
        assertEquals("-05:00", occs[1].startZoned.offset.id)
    }

    @Test
    fun `recurrence exceptions support cancelled and modified occurrences`() {
        val utc = ZoneId.of("UTC")
        val start = ZonedDateTime.of(2026, 6, 1, 18, 0, 0, 0, utc) // Monday
        val modifiedStart = ZonedDateTime.of(2026, 6, 5, 19, 30, 0, 0, utc)
        val event = CalendarEvent(
            id = "evt-gym",
            calendarId = "cal-1",
            title = "Gym",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = "2026-06-01",
            endDateIso = "2026-06-01",
            startLocalTimeIso = "18:00",
            durationMinutes = 60,
            zoneId = "UTC",
            recurrenceRule = RecurrenceRule(
                frequency = RecurrenceFrequency.WEEKLY,
                byDays = setOf("MO", "WE", "FR"),
            ),
            exceptions = listOf(
                RecurrenceException(
                    eventId = "evt-gym",
                    originalDateIso = "2026-06-03",
                    type = RecurrenceExceptionType.CANCELLED,
                ),
                RecurrenceException(
                    eventId = "evt-gym",
                    originalDateIso = "2026-06-05",
                    type = RecurrenceExceptionType.MODIFIED,
                    overrideTitle = "Gym (Leg Day)",
                    overrideStartEpochMillis = modifiedStart.toInstant().toEpochMilli(),
                    overrideEndEpochMillis = modifiedStart.plusMinutes(90).toInstant().toEpochMilli(),
                ),
            ),
        )

        val occs = RecurrenceEngine.expandSingleEvent(
            event = event,
            rangeStart = LocalDate.of(2026, 6, 1),
            rangeEnd = LocalDate.of(2026, 6, 7),
            displayZone = utc,
        )

        assertEquals(2, occs.size) // Mon + modified Fri; Wed cancelled
        assertEquals("2026-06-01", occs[0].occurrenceDateIso)
        assertEquals("Gym", occs[0].title)
        assertFalse(occs[0].isExceptionOverride)

        assertEquals("2026-06-05", occs[1].occurrenceDateIso)
        assertEquals("Gym (Leg Day)", occs[1].title)
        assertEquals(LocalTime.of(19, 30), occs[1].startZoned.toLocalTime())
        assertTrue(occs[1].isExceptionOverride)
    }

    @Test
    fun `all day multi day event does not shift across time zones`() {
        val utc = ZoneId.of("UTC")
        val la = ZoneId.of("America/Los_Angeles")
        val tokyo = ZoneId.of("Asia/Tokyo")

        val event = CalendarEvent(
            id = "evt-conf",
            calendarId = "cal-1",
            title = "FOSS Conference",
            allDay = true,
            startEpochMillis = LocalDate.of(2026, 7, 10).atStartOfDay(utc).toInstant().toEpochMilli(),
            endEpochMillis = LocalDate.of(2026, 7, 13).atStartOfDay(utc).toInstant().toEpochMilli(),
            startDateIso = "2026-07-10",
            endDateIso = "2026-07-12",
            zoneId = "UTC",
        )

        val occLa = RecurrenceEngine.expandSingleEvent(event, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31), la).single()
        val occTokyo = RecurrenceEngine.expandSingleEvent(event, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 7, 31), tokyo).single()

        assertEquals(LocalDate.of(2026, 7, 10), occLa.startDate)
        assertEquals(LocalDate.of(2026, 7, 12), occLa.endDateInclusive)
        assertEquals(LocalDate.of(2026, 7, 10), occTokyo.startDate)
        assertEquals(LocalDate.of(2026, 7, 12), occTokyo.endDateInclusive)
    }

    @Test
    fun `ics export and import round trip preserves recurring event, exceptions and reminders`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val start = ZonedDateTime.of(2026, 12, 15, 9, 0, 0, 0, berlin)
        val event = CalendarEvent(
            id = "uid-exam-1",
            calendarId = "cal-personal",
            title = "Algorithms Exam, Room 2; Hall A",
            description = "Bring ID\nNo calculators",
            location = "Building B",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(2).toInstant().toEpochMilli(),
            startDateIso = "2026-12-15",
            endDateIso = "2026-12-15",
            startLocalTimeIso = "09:00",
            durationMinutes = 120,
            zoneId = "Europe/Berlin",
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.WEEKLY, interval = 1, byDays = setOf("TU", "TH"), count = 4),
            reminders = listOf(ReminderSpec(30), ReminderSpec(1440)),
            exceptions = listOf(
                RecurrenceException("uid-exam-1", "2026-12-17", RecurrenceExceptionType.CANCELLED)
            ),
        )

        val ics = IcsCodec.exportToIcs(listOf(event), calendarName = "Study")
        assertTrue(ics.contains("BEGIN:VCALENDAR"))
        assertTrue(ics.contains("RRULE:FREQ=WEEKLY;BYDAY=TU,TH;COUNT=4"))
        assertTrue(ics.contains("TRIGGER:-PT30M"))

        val imported = IcsCodec.importFromIcs(ics, targetCalendarId = "cal-import", defaultZone = berlin)
        assertEquals(1, imported.events.size)
        val restored = imported.events.single()
        assertEquals("uid-exam-1", restored.id)
        assertEquals(event.title, restored.title)
        assertEquals(event.description, restored.description)
        assertEquals(event.location, restored.location)
        assertEquals(120, restored.durationMinutes)
        assertEquals("Europe/Berlin", restored.zoneId)
        assertEquals(event.recurrenceRule, restored.recurrenceRule)
        assertEquals(setOf(30, 1440), restored.reminders.map { it.minutesBefore }.toSet())
        assertEquals(1, restored.exceptions.size)
        assertEquals("2026-12-17", restored.exceptions.single().originalDateIso)
    }

    @Test
    fun `backup codec round trips calendars and events`() {
        val cal = CalendarAccount(id = "c1", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true)
        val evt = CalendarEvent(
            id = "e1",
            calendarId = "c1",
            title = "Dentist",
            allDay = false,
            startEpochMillis = 1_700_000_000_000L,
            endEpochMillis = 1_700_003_600_000L,
            startDateIso = "2023-11-14",
            endDateIso = "2023-11-14",
            startLocalTimeIso = "22:13",
            durationMinutes = 60,
            zoneId = "UTC",
        )
        val encoded = BackupCodec.encode(LocalBackupBundle(exportedAtUtc = 12345L, calendars = listOf(cal), events = listOf(evt)))
        val decoded = BackupCodec.decode(encoded)
        assertEquals(1, decoded.calendars.size)
        assertEquals(1, decoded.events.size)
        assertEquals("Dentist", decoded.events.single().title)
    }

    @Test
    fun `vector clock comparison detects before after equal and concurrent`() {
        val a = mapOf("d1" to 2L, "d2" to 1L)
        val b = mapOf("d1" to 2L, "d2" to 2L)
        val c = mapOf("d1" to 3L, "d2" to 0L)
        assertEquals(ClockRelation.EQUAL, VectorClock.compare(a, a))
        assertEquals(ClockRelation.BEFORE, VectorClock.compare(a, b))
        assertEquals(ClockRelation.AFTER, VectorClock.compare(b, a))
        assertEquals(ClockRelation.CONCURRENT, VectorClock.compare(b, c))
        assertEquals(mapOf("d1" to 3L, "d2" to 2L), VectorClock.merge(b, c))
    }

    @Test
    fun `ics round trips modified recurrence exceptions via RECURRENCE-ID without destroying series`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val start = ZonedDateTime.of(2026, 6, 1, 9, 0, 0, 0, berlin)
        val modStart = ZonedDateTime.of(2026, 6, 3, 11, 0, 0, 0, berlin)
        val event = CalendarEvent(
            id = "uid-series-mod",
            calendarId = "cal-1",
            title = "Standup",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusMinutes(30).toInstant().toEpochMilli(),
            startDateIso = "2026-06-01",
            endDateIso = "2026-06-01",
            startLocalTimeIso = "09:00",
            durationMinutes = 30,
            zoneId = berlin.id,
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, count = 5),
            exceptions = listOf(
                RecurrenceException("uid-series-mod", "2026-06-02", RecurrenceExceptionType.CANCELLED),
                RecurrenceException(
                    eventId = "uid-series-mod",
                    originalDateIso = "2026-06-03",
                    type = RecurrenceExceptionType.MODIFIED,
                    overrideTitle = "Late Standup",
                    overrideStartEpochMillis = modStart.toInstant().toEpochMilli(),
                    overrideEndEpochMillis = modStart.plusMinutes(45).toInstant().toEpochMilli(),
                    overrideStartDateIso = "2026-06-03",
                    overrideEndDateIso = "2026-06-03",
                ),
            ),
        )

        val ics = IcsCodec.exportToIcs(listOf(event))
        assertTrue(ics.contains("RECURRENCE-ID;TZID=Europe/Berlin:20260603T090000"))

        val imported = IcsCodec.importFromIcs(ics, "cal-import", berlin)
        assertEquals(1, imported.events.size)
        val restored = imported.events.single()
        assertNotNull(restored.recurrenceRule)
        assertEquals(2, restored.exceptions.size)
        val modified = restored.exceptions.single { it.type == RecurrenceExceptionType.MODIFIED }
        assertEquals("2026-06-03", modified.originalDateIso)
        assertEquals("Late Standup", modified.overrideTitle)
    }

    @Test
    fun `ics handles non-UTC EXDATE and UNTIL, quoted params, CR escaping, week triggers, and DURATION`() {
        val la = ZoneId.of("America/Los_Angeles")
        val rawIcs = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:la-evening-1",
            "SUMMARY;ALTREP=\"https://example.com/e\":Evening Sync",
            "DTSTART;TZID=\"America/Los_Angeles\":20260608T200000",
            "DURATION:PT1H30M",
            "RRULE:FREQ=DAILY;UNTIL=20260611T065959Z",
            "EXDATE:20260611T030000Z",
            "BEGIN:VALARM",
            "ACTION:DISPLAY",
            "TRIGGER:-P1W",
            "END:VALARM",
            "BEGIN:VALARM",
            "ACTION:DISPLAY",
            "TRIGGER:PT15M",
            "END:VALARM",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n")

        val imported = IcsCodec.importFromIcs(rawIcs, "cal-1", ZoneId.of("UTC"))
        val evt = imported.events.single()
        assertEquals("Evening Sync", evt.title)
        assertEquals("America/Los_Angeles", evt.zoneId)
        assertEquals(90, evt.durationMinutes)
        // 2026-06-11T06:59:59Z is 2026-06-10 23:59:59 PDT
        assertEquals("2026-06-10", evt.recurrenceRule?.untilDateIso)
        // 2026-06-11T03:00:00Z is 2026-06-10 20:00 PDT
        assertEquals("2026-06-10", evt.exceptions.single().originalDateIso)
        // -P1W = 10080 mins; positive PT15M is ignored
        assertEquals(listOf(ReminderSpec(10080)), evt.reminders)

        // All-day UNTIL export must use DATE format YYYYMMDD, and CR in description must not inject properties
        val allDayEvt = CalendarEvent(
            id = "all-day-until",
            calendarId = "cal-1",
            title = "Holiday",
            description = "Line 1\rSUMMARY:INJECTED",
            allDay = true,
            startEpochMillis = 0L,
            endEpochMillis = 0L,
            startDateIso = "2026-06-01",
            endDateIso = "2026-06-01",
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, untilDateIso = "2026-06-05"),
        )
        val exported = IcsCodec.exportToIcs(listOf(allDayEvt))
        assertTrue(exported.contains("RRULE:FREQ=DAILY;UNTIL=20260605\r\n"))
        assertFalse(exported.contains("\rSUMMARY:INJECTED"))
    }

    @Test
    fun unsupportedScheduleIsSkippedWithItsOverrides() {
        for (rule in listOf("FREQ=MONTHLY;BYDAY=1MO", "FREQ=YEARLY;BYMONTH=2", "FREQ=HOURLY")) {
            val file = listOf(
                "BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:a", "DTSTART;VALUE=DATE:20270104",
                "RRULE:$rule", "END:VEVENT", "BEGIN:VEVENT", "UID:a",
                "RECURRENCE-ID;VALUE=DATE:20270104", "DTSTART;VALUE=DATE:20270105", "END:VEVENT", "END:VCALENDAR",
            )
            val result = IcsCodec.importFromIcs(file.joinToString("\r\n"), "cal", ZoneId.of("UTC"))
            assertTrue(result.events.isEmpty())
            assertEquals(1, result.warnings.size)
        }
    }

    @Test
    fun cancelledEventsStayOutOfTheCalendar() {
        val file = listOf(
            "BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:a", "DTSTART;VALUE=DATE:20270104",
            "STATUS:CANCELLED", "END:VEVENT", "BEGIN:VEVENT", "UID:b", "STATUS:CANCELLED",
            "RECURRENCE-ID;VALUE=DATE:20270105", "END:VEVENT", "BEGIN:VEVENT", "UID:b",
            "DTSTART;VALUE=DATE:20270104", "RRULE:FREQ=DAILY;COUNT=2", "END:VEVENT", "END:VCALENDAR",
        )
        val zone = ZoneId.of("UTC")
        val result = IcsCodec.importFromIcs(file.joinToString("\r\n"), "cal", zone)
        assertEquals("b", result.events.single().id)
        val day = LocalDate.of(2027, 1, 4)
        assertEquals(day, RecurrenceEngine.expandEvents(result.events, day, day.plusDays(2), zone).single().startDate)
    }

    @Test
    fun `ics export and import round trip preserves calendar metadata per event`() {
        val utc = ZoneId.of("UTC")
        val general = CalendarAccount(
            id = "cal-default-general",
            name = "General",
            colorArgb = 0xFF9CA3AF,
            isDefault = true,
        )
        val work = CalendarAccount(
            id = "cal-work",
            name = "Work, Ops; Q4",
            colorArgb = 0xFF3B82F6,
            isDefault = false,
        )
        val generalEvt = CalendarEvent(
            id = "evt-gen",
            calendarId = general.id,
            title = "Dentist",
            allDay = true,
            startEpochMillis = 0L,
            endEpochMillis = 1L,
            startDateIso = "2027-01-04",
            endDateIso = "2027-01-04",
        )
        val workEvt = CalendarEvent(
            id = "evt-work",
            calendarId = work.id,
            title = "Release Review",
            allDay = true,
            startEpochMillis = 0L,
            endEpochMillis = 1L,
            startDateIso = "2027-01-05",
            endDateIso = "2027-01-05",
        )

        val ics = IcsCodec.exportToIcs(
            events = listOf(generalEvt, workEvt),
            calendarName = "Feyrel Calendar",
            calendars = listOf(general, work),
        )
        assertTrue(ics.contains("X-FEYREL-CALENDAR-ID:cal-work"))
        assertTrue(ics.contains("X-FEYREL-CALENDAR-COLOR:#FF3B82F6"))
        assertTrue(ics.contains("X-FEYREL-CALENDAR-DEFAULT:TRUE"))

        val imported = IcsCodec.importFromIcs(ics, targetCalendarId = "fallback", defaultZone = utc)
        assertEquals(2, imported.events.size)
        assertEquals(2, imported.calendars.size)
        val byId = imported.events.associateBy { it.id }
        assertEquals(general.id, byId.getValue("evt-gen").calendarId)
        assertEquals(work.id, byId.getValue("evt-work").calendarId)

        val workMeta = imported.calendars.single { it.id == work.id }
        assertEquals("Work, Ops; Q4", workMeta.name)
        assertEquals(0xFF3B82F6L, workMeta.colorArgb)
        assertFalse(workMeta.isDefault)
        assertTrue(imported.calendars.single { it.id == general.id }.isDefault)
    }
}
