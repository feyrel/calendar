package org.feyrel.calendar.parser

import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class PlaintextEventParserTest {

    // Fixed reference: Wednesday, 2026-12-02 10:00 Europe/Berlin
    private val berlin = ZoneId.of("Europe/Berlin")
    private val fixedClock = Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), berlin)
    private val calendars = listOf(
        CalendarTarget("cal-personal", "Personal"),
        CalendarTarget("cal-work", "Work"),
    )
    private val ctx = ParseContext(
        clock = fixedClock,
        zoneId = berlin,
        locale = Locale.ENGLISH,
        availableCalendars = calendars,
        defaultCalendarId = "cal-personal",
    )
    private val parser = PlaintextEventParser()

    @Test
    fun `selected time slot supplies preset times while explicit times and duration can override`() {
        val date = LocalDate.of(2026, 12, 8)
        val slot = ctx.copy(
            preselectedDate = date,
            preselectedStartTime = LocalTime.of(14, 15),
            preselectedDurationMinutes = 45,
        )

        val empty = parser.parse("", slot)
        assertFalse(empty.canSave)
        assertEquals(LocalTime.of(14, 15), empty.startTime)
        assertEquals(LocalTime.of(15, 0), empty.endTime)

        val named = parser.parse("Meeting", slot)
        assertTrue(named.canSave)
        assertFalse(named.allDay)
        assertEquals(date, named.startDate)
        assertEquals(45, named.durationMinutes)
        assertEquals(LocalTime.of(15, 0), named.endTime)
        assertEquals(45, named.toCalendarEvent("work").durationMinutes)

        val shorter = parser.parse("Meeting for 20m", slot)
        assertEquals("Meeting", shorter.title)
        assertEquals(LocalTime.of(14, 35), shorter.endTime)

        val explicit = parser.parse("Meeting at 16", slot)
        assertEquals(LocalTime.of(16, 0), explicit.startTime)
        assertEquals(LocalTime.of(17, 0), explicit.endTime)

        val midnightSlot = slot.copy(
            preselectedStartTime = LocalTime.of(23, 30),
            preselectedDurationMinutes = 30,
        )
        val midnight = parser.parse("Holiday prep", midnightSlot)
        assertEquals(LocalTime.MIDNIGHT, midnight.endTime)
        assertEquals(date.plusDays(1), midnight.endDateInclusive)
        assertEquals(date.plusDays(1), parser.parse("", midnightSlot).endDateInclusive)
    }

    @Test
    fun `parses Dentist tomorrow 15 00`() {
        val r = parser.parse("Dentist tomorrow 15:00", ctx)
        assertTrue(r.canSave)
        assertEquals("Dentist", r.title)
        assertEquals(LocalDate.of(2026, 12, 3), r.startDate)
        assertEquals(LocalTime.of(15, 0), r.startTime)
        assertEquals(LocalTime.of(16, 0), r.endTime)
        assertTrue(r.usedDefaultDuration)
        assertFalse(r.allDay)
    }

    @Test
    fun `parses Exam 15 dot 12 09 00-11 00`() {
        val r = parser.parse("Exam 15.12 09:00-11:00", ctx)
        assertTrue(r.canSave)
        assertEquals("Exam", r.title)
        assertEquals(LocalDate.of(2026, 12, 15), r.startDate)
        assertEquals(LocalTime.of(9, 0), r.startTime)
        assertEquals(LocalTime.of(11, 0), r.endTime)
        assertEquals(120, r.durationMinutes)
        assertFalse(r.usedDefaultDuration)
    }

    @Test
    fun `parses Gym mon wed fri 18 00`() {
        val r = parser.parse("Gym mon wed fri 18:00", ctx)
        assertTrue(r.canSave)
        assertEquals("Gym", r.title)
        assertEquals(RecurrenceFrequency.WEEKLY, r.recurrenceRule?.frequency)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), r.recurrenceRule?.dayOfWeeks())
        // 2026-12-02 is Wednesday, so start date is 2026-12-02
        assertEquals(LocalDate.of(2026, 12, 2), r.startDate)
        assertEquals(LocalTime.of(18, 0), r.startTime)
    }

    @Test
    fun `parses Meeting fri 14 00 !30m`() {
        val r = parser.parse("Meeting fri 14:00 !30m", ctx)
        assertTrue(r.canSave)
        assertEquals("Meeting", r.title)
        assertEquals(LocalDate.of(2026, 12, 4), r.startDate)
        assertEquals(LocalTime.of(14, 0), r.startTime)
        assertEquals(listOf(30), r.reminders.map { it.minutesBefore })
    }

    @Test
    fun `parses calendar tag duration and multiple reminders`() {
        val r = parser.parse("Standup daily 09:30 for 1.5h #work !15m !1h", ctx)
        assertTrue(r.canSave)
        assertEquals("Standup", r.title)
        assertEquals(RecurrenceFrequency.DAILY, r.recurrenceRule?.frequency)
        assertEquals(LocalTime.of(9, 30), r.startTime)
        assertEquals(LocalTime.of(11, 0), r.endTime)
        assertEquals(90, r.durationMinutes)
        assertEquals("cal-work", r.calendarId)
        assertEquals(listOf(15, 60), r.reminders.map { it.minutesBefore })
    }

    @Test
    fun `parses multi day all day event`() {
        val r = parser.parse("FOSS Summit 10.12-12.12", ctx)
        assertTrue(r.canSave)
        assertEquals("FOSS Summit", r.title)
        assertTrue(r.allDay)
        assertEquals(LocalDate.of(2026, 12, 10), r.startDate)
        assertEquals(LocalDate.of(2026, 12, 12), r.endDateInclusive)
    }

    @Test
    fun `rejects invalid time and reversed range`() {
        val badTime = parser.parse("Dentist tomorrow 25:00", ctx)
        assertFalse(badTime.canSave)
        assertTrue(badTime.hasErrors)

        val reversed = parser.parse("Exam 15.12 14:00-13:00", ctx)
        assertFalse(reversed.canSave)
        assertTrue(reversed.hasErrors)
    }

    @Test
    fun `flags ambiguous slash date and bare hour instead of silently guessing`() {
        val slash = parser.parse("Trip 03/04 10:00", ctx)
        assertFalse(slash.canSave)
        assertTrue(slash.hasAmbiguities)

        val bareHour = parser.parse("Dinner tomorrow at 7", ctx)
        assertFalse(bareHour.canSave)
        assertTrue(bareHour.hasAmbiguities)
    }

    @Test
    fun `flags missing date unless preselected date is provided`() {
        val noDate = parser.parse("Dentist 15:00", ctx)
        assertFalse(noDate.canSave)
        assertTrue(noDate.hasAmbiguities)
        assertNull(noDate.startDate)

        val withPreselected = parser.parse(
            "Dentist 15:00",
            ctx.copy(preselectedDate = LocalDate.of(2026, 12, 10)),
        )
        assertTrue(withPreselected.canSave)
        assertTrue(withPreselected.dateFromPreselection)
        assertEquals(LocalDate.of(2026, 12, 10), withPreselected.startDate)
    }

    @Test
    fun `flags unknown calendar tag and missing title`() {
        val unknownCal = parser.parse("Sync tomorrow 10:00 #nope", ctx)
        assertFalse(unknownCal.canSave)
        assertTrue(unknownCal.hasAmbiguities)

        val noTitle = parser.parse("tomorrow 15:00", ctx)
        assertFalse(noTitle.canSave)
        assertTrue(noTitle.hasErrors)
    }

    @Test
    fun `parses recurrence with interval and until date`() {
        val r = parser.parse("Sprint Review every 2 weeks tue thu 10:00 until 2027-02-01", ctx)
        assertTrue(r.canSave)
        assertEquals("Sprint Review", r.title)
        assertEquals(RecurrenceFrequency.WEEKLY, r.recurrenceRule?.frequency)
        assertEquals(2, r.recurrenceRule?.interval)
        assertEquals(setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), r.recurrenceRule?.dayOfWeeks())
        assertEquals("2027-02-01", r.recurrenceRule?.untilDateIso)
    }

    @Test
    fun `explicit date in text overrides preselected date and clears preselection flag`() {
        val r = parser.parse(
            "Dentist tomorrow 15:00",
            ctx.copy(preselectedDate = LocalDate.of(2026, 12, 20)),
        )
        assertTrue(r.canSave)
        assertFalse(r.dateFromPreselection)
        assertEquals(LocalDate.of(2026, 12, 3), r.startDate)
    }

    @Test
    fun `respects injected timezone boundary across UTC midnight`() {
        // 2026-12-02T23:30:00Z is Dec 3 in Asia/Tokyo (+09:00) and Dec 2 in America/Los_Angeles (-08:00)
        val instant = Instant.parse("2026-12-02T23:30:00Z")
        val tokyo = ZoneId.of("Asia/Tokyo")
        val la = ZoneId.of("America/Los_Angeles")

        val tokyoRes = parser.parse("Call today 10:00", ParseContext(Clock.fixed(instant, tokyo), tokyo, Locale.ENGLISH))
        val laRes = parser.parse("Call today 10:00", ParseContext(Clock.fixed(instant, la), la, Locale.ENGLISH))

        assertEquals(LocalDate.of(2026, 12, 3), tokyoRes.startDate)
        assertEquals(LocalDate.of(2026, 12, 2), laRes.startDate)
    }

    @Test
    fun `parses unambiguous 24h bare hours after at`() {
        val at16 = parser.parse("Call tomorrow at 16", ctx)
        assertTrue(at16.canSave)
        assertEquals("Call", at16.title)
        assertEquals(LocalDate.of(2026, 12, 3), at16.startDate)
        assertEquals(LocalTime.of(16, 0), at16.startTime)
        assertEquals(LocalTime.of(17, 0), at16.endTime)
        assertTrue(at16.usedDefaultDuration)

        val atZero = parser.parse("Backup today at 0", ctx)
        assertTrue(atZero.canSave)
        assertEquals(LocalTime.of(0, 0), atZero.startTime)

        val range24 = parser.parse("Workshop fri at 16-18", ctx)
        assertTrue(range24.canSave)
        assertEquals("Workshop", range24.title)
        assertEquals(LocalTime.of(16, 0), range24.startTime)
        assertEquals(LocalTime.of(18, 0), range24.endTime)
        assertEquals(120, range24.durationMinutes)

        val invalid = parser.parse("Call tomorrow at 25", ctx)
        assertFalse(invalid.canSave)
        assertTrue(invalid.hasErrors)
        assertTrue(parser.parse("Call tomorrow at 100@discord", ctx).hasErrors)
    }

    @Test
    fun `parses at-location single word and quoted multi-word without breaking emails`() {
        val single = parser.parse("Raid tomorrow at 16 @discord", ctx)
        assertTrue(single.canSave)
        assertEquals("Raid", single.title)
        assertEquals(LocalTime.of(16, 0), single.startTime)
        assertEquals("discord", single.location)
        assertTrue(single.spans.any { it.kind == SpanKind.LOCATION })
        val event = single.toCalendarEvent(fallbackCalendarId = "cal-personal")
        assertEquals("discord", event.location)

        val quoted = parser.parse("Sync fri 14:00 @\"Conference Room B\"", ctx)
        assertTrue(quoted.canSave)
        assertEquals("Sync", quoted.title)
        assertEquals("Conference Room B", quoted.location)

        val withEmail = parser.parse("Email alice@example.com tomorrow 10:00", ctx)
        assertTrue(withEmail.canSave)
        assertEquals("Email alice@example.com", withEmail.title)
        assertEquals("", withEmail.location)

        val bareAt = parser.parse("Call tomorrow 10:00 @", ctx)
        assertFalse(bareAt.canSave)
        assertTrue(bareAt.hasErrors)

        val duplicateLoc = parser.parse("Call tomorrow 10:00 @discord @zoom", ctx)
        assertFalse(duplicateLoc.canSave)
        assertTrue(duplicateLoc.hasAmbiguities)
    }

    @Test
    fun `relative starts use the clock and for still controls duration`() {
        val relative = parser.parse("Call in 30m", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 15)))
        assertTrue(relative.canSave)
        assertFalse(relative.dateFromPreselection)
        assertEquals("Call", relative.title)
        assertEquals(LocalDate.of(2026, 12, 2), relative.startDate)
        assertEquals(LocalTime.of(10, 30), relative.startTime)
        assertEquals(LocalTime.of(11, 30), relative.endTime)
        assertTrue(relative.usedDefaultDuration)

        val timed = parser.parse("Call tomorrow at 16 for 30m", ctx)
        assertTrue(timed.canSave)
        assertEquals(LocalDate.of(2026, 12, 3), timed.startDate)
        assertEquals(LocalTime.of(16, 0), timed.startTime)
        assertEquals(LocalTime.of(16, 30), timed.endTime)
        assertEquals(30, timed.durationMinutes)
        assertFalse(timed.usedDefaultDuration)

        val both = parser.parse("Call in 30m@discord for 15m", ctx)
        assertTrue(both.canSave)
        assertEquals(LocalTime.of(10, 30), both.startTime)
        assertEquals(LocalTime.of(10, 45), both.endTime)
        assertEquals("discord", both.location)
    }

    @Test
    fun `relative starts roll over midnight and preserve the instant during a DST overlap`() {
        val late = ctx.copy(clock = Clock.fixed(Instant.parse("2026-12-02T22:45:00Z"), berlin))
        val nextDay = parser.parse("Call in 30m", late)
        assertEquals(LocalDate.of(2026, 12, 3), nextDay.startDate)
        assertEquals(LocalTime.of(0, 15), nextDay.startTime)

        val beforeOverlap = Instant.parse("2026-10-25T00:45:30Z")
        val overlap = ctx.copy(clock = Clock.fixed(beforeOverlap, berlin))
        val result = parser.parse("Call in 30m for 15m", overlap)
        assertTrue(result.canSave)
        assertEquals(LocalTime.of(2, 15, 30), result.startTime)
        val event = result.toCalendarEvent(fallbackCalendarId = "cal-personal")
        assertEquals(beforeOverlap.plusSeconds(1800).toEpochMilli(), event.startEpochMillis)
        assertEquals(beforeOverlap.plusSeconds(2700).toEpochMilli(), event.endEpochMillis)
    }

    @Test
    fun `relative starts flag competing dates times and repeat rules`() {
        for (input in listOf(
            "Call in 30m tmr",
            "Call in 30m at 10",
            "Call in 30m in 1h",
            "Call daily in 30m",
        )) {
            val result = parser.parse(input, ctx)
            assertFalse(input, result.canSave)
            assertTrue(input, result.hasAmbiguities)
        }
        assertTrue(parser.parse("Call in 0m", ctx).hasErrors)
        assertTrue(parser.parse("Call in 999999999999h30m", ctx).hasErrors)
    }

    @Test
    fun `tmr means tomorrow in start dates and recurrence ends`() {
        val tomorrow = parser.parse("Call tmr at 16", ctx)
        assertTrue(tomorrow.canSave)
        assertEquals(LocalDate.of(2026, 12, 3), tomorrow.startDate)
        assertEquals("Call", tomorrow.title)

        val until = parser.parse("Standup daily at 10 until tmr", ctx)
        assertTrue(until.canSave)
        assertEquals("2026-12-03", until.recurrenceRule?.untilDateIso)
        assertEquals("Standup", until.title)
    }

    @Test
    fun `compact time accepts adjacent modifiers and uses Quick Add selected date`() {
        val selected = LocalDate.of(2026, 12, 8)
        val input = "meeting at 10@discord!5m#work"
        val result = parser.parse(input, ctx.copy(preselectedDate = selected))
        assertTrue(result.canSave)
        assertTrue(result.dateFromPreselection)
        assertEquals(selected, result.startDate)
        assertEquals("meeting", result.title)
        assertEquals(LocalTime.of(10, 0), result.startTime)
        assertEquals("discord", result.location)
        assertEquals(listOf(5), result.reminders.map { it.minutesBefore })
        assertEquals("cal-work", result.calendarId)
        assertEquals(
            listOf("at 10", "@discord", "!5m", "#work"),
            result.spans.map { input.substring(it.start, it.endExclusive) },
        )

        val range = parser.parse("Call tomorrow 10:00-11:00@discord", ctx)
        assertTrue(range.canSave)
        assertEquals(60, range.durationMinutes)
        assertEquals("discord", range.location)

        val email = parser.parse("Email 10am@example.com tomorrow 09:00", ctx)
        assertTrue(email.canSave)
        assertEquals("Email 10am@example.com", email.title)
    }

    @Test
    fun `adjacent modifiers parse like spaced modifiers with separate highlight spans`() {
        val expected = mapOf(
            "@discord" to SpanKind.LOCATION,
            "!10m" to SpanKind.REMINDER,
            "#work" to SpanKind.CALENDAR,
            "!1h" to SpanKind.REMINDER,
        )
        for (modifiers in listOf(
            "@discord!10m#work!1h",
            "#work@discord!1h!10m",
            "!10m#work!1h@discord",
        )) {
            val input = "Call tomorrow at 16 $modifiers"
            val result = parser.parse(input, ctx)
            assertTrue(result.canSave)
            assertEquals("Call", result.title)
            assertEquals("discord", result.location)
            assertEquals("cal-work", result.calendarId)
            assertEquals(setOf(10, 60), result.reminders.map { it.minutesBefore }.toSet())
            val modifierSpans = result.spans.filter { it.start >= input.indexOf(modifiers) }
            assertEquals(4, modifierSpans.size)
            assertEquals(expected, modifierSpans.associate { input.substring(it.start, it.endExclusive) to it.kind })
        }
    }

    @Test
    fun `keeps symbols literal in quoted locations URLs and ordinary title words`() {
        val quoted = parser.parse("""Email alice@example.com about C# tomorrow 16:00 @"Room #3 !10m @ HQ"!5m#work""", ctx)
        assertTrue(quoted.canSave)
        assertEquals("Email alice@example.com about C#", quoted.title)
        assertEquals("Room #3 !10m @ HQ", quoted.location)
        assertEquals("cal-work", quoted.calendarId)
        assertEquals(listOf(5), quoted.reminders.map { it.minutesBefore })

        val link = parser.parse("Join tomorrow 16:00 @https://example.com/room!name#details !5m", ctx)
        assertTrue(link.canSave)
        assertEquals("https://example.com/room!name#details", link.location)
        assertEquals(listOf(5), link.reminders.map { it.minutesBefore })
    }

    @Test
    fun `flags an incomplete or invalid adjacent modifier at its own span`() {
        for ((modifiers, invalidToken) in listOf(
            "@discord!10x" to "!10x",
            "@discord!1073741824d" to "!1073741824d",
            "@discord!10m#" to "#",
            "#work@" to "@",
            "#work@\"Room #3 !10m" to "@\"Room #3 !10m",
        )) {
            val input = "Call tomorrow 16:00 $modifiers"
            val result = parser.parse(input, ctx)
            assertFalse(result.canSave)
            assertEquals("Call", result.title)
            val error = result.spans.single { it.kind == SpanKind.ERROR }
            assertEquals(invalidToken, input.substring(error.start, error.endExclusive))
        }
    }

    @Test
    fun `an exclamation mark that is not a reminder stays in the title`() {
        val afterTime = parser.parse("Call tomorrow 5pm!", ctx)
        assertTrue(afterTime.canSave)
        assertEquals("Call", afterTime.title)
        assertEquals(LocalTime.of(17, 0), afterTime.startTime)

        // The mark belongs to the claimed location, as in "tomorrow!".
        val afterLocation = parser.parse("Call tomorrow 16:00 @discord!", ctx)
        assertTrue(afterLocation.canSave)
        assertEquals("Call", afterLocation.title)
        assertEquals("discord", afterLocation.location)

        // A standing mark belongs to the word before it, claimed or not.
        assertEquals("Party", parser.parse("Party tomorrow !", ctx).title)
        assertEquals("Party", parser.parse("Party tmr !!", ctx).title)
        assertEquals("Party!", parser.parse("Party ! tomorrow", ctx).title)

        val both = parser.parse("Call tomorrow !5m!", ctx)
        assertTrue(both.canSave)
        assertEquals("Call", both.title)
        assertEquals(listOf(5), both.reminders.map { it.minutesBefore })
    }

    @Test
    fun `sentence punctuation after a keyword is ignored but kept in titles`() {
        val typed = parser.parse("Call tomorrow at 5pm.", ctx)
        assertTrue(typed.canSave)
        assertEquals("Call", typed.title)
        assertEquals(LocalTime.of(17, 0), typed.startTime)

        val listed = parser.parse("Meeting fri, 14:00", ctx)
        assertTrue(listed.canSave)
        assertEquals("Meeting", listed.title)
        assertEquals(LocalDate.of(2026, 12, 4), listed.startDate)

        val excited = parser.parse("Call tomorrow 5pm!", ctx)
        assertTrue(excited.canSave)
        assertEquals("Call", excited.title)
        assertEquals(LocalTime.of(17, 0), excited.startTime)

        val month = parser.parse("Meeting dec. 15 10:00", ctx)
        assertTrue(month.canSave)
        assertEquals(LocalDate.of(2026, 12, 15), month.startDate)

        val quoted = parser.parse("Sync fri 14:00 @\"Room 204\", !10m", ctx)
        assertTrue(quoted.canSave)
        assertEquals("Room 204", quoted.location)
        assertEquals(listOf(10), quoted.reminders.map { it.minutesBefore })

        val tags = parser.parse("Standup daily 09:30 for 15m #work, !5m", ctx)
        assertTrue(tags.canSave)
        assertEquals("cal-work", tags.calendarId)
        assertEquals(listOf(5), tags.reminders.map { it.minutesBefore })

        assertEquals("Happy birthday John!", parser.parse("Happy birthday John! tomorrow", ctx).title)
        assertEquals("What?!", parser.parse("What?! tomorrow", ctx).title)
        assertEquals("Wait...", parser.parse("Wait... tomorrow", ctx).title)
    }

    @Test
    fun `smart punctuation from keyboards is read as plain characters`() {
        val quotes = parser.parse("Sync fri 14:00 @\u201CRoom 204\u201D", ctx)
        assertTrue(quotes.canSave)
        assertEquals("Room 204", quotes.location)
        assertEquals("Sync", quotes.title)

        val dashed = parser.parse("Exam 15.12 09:00\u201311:00", ctx)
        assertTrue(dashed.canSave)
        assertEquals("Exam", dashed.title)
        assertEquals(LocalTime.of(9, 0), dashed.startTime)
        assertEquals(LocalTime.of(11, 0), dashed.endTime)

        val summit = parser.parse("FOSS Summit 10.12\u201312.12", ctx)
        assertTrue(summit.canSave)
        assertEquals(LocalDate.of(2026, 12, 10), summit.startDate)
        assertEquals(LocalDate.of(2026, 12, 12), summit.endDateInclusive)

        val tight = parser.parse("Call\u00A0tomorrow at 16", ctx)
        assertTrue(tight.canSave)
        assertEquals("Call", tight.title)

        // The typed characters survive in the title, the raw input and the span text.
        assertEquals("Team \u2014 sync", parser.parse("Team \u2014 sync tomorrow", ctx).title)
        assertEquals("Exam 15.12 09:00\u201311:00", dashed.rawInput)
        val time = dashed.spans.single { it.kind == SpanKind.TIME }
        assertEquals("09:00\u201311:00", dashed.rawInput.substring(time.start, time.endExclusive))
    }

    @Test
    fun `accepts a space before am and pm and around range dashes`() {
        val afternoon = parser.parse("Dentist tomorrow 3:30 PM", ctx)
        assertTrue(afternoon.canSave)
        assertEquals("Dentist", afternoon.title)
        assertEquals(LocalTime.of(15, 30), afternoon.startTime)

        val evening = parser.parse("Call tomorrow at 7:30 pm.", ctx)
        assertTrue(evening.canSave)
        assertEquals("Call", evening.title)
        assertEquals(LocalTime.of(19, 30), evening.startTime)

        val eleven = parser.parse("Call tomorrow at 11 pm", ctx)
        assertTrue(eleven.canSave)
        assertEquals(LocalTime.of(23, 0), eleven.startTime)

        val spaced = parser.parse("Exam 15.12 09:00 - 11:00", ctx)
        assertTrue(spaced.canSave)
        assertEquals("Exam", spaced.title)
        assertEquals(LocalTime.of(9, 0), spaced.startTime)
        assertEquals(LocalTime.of(11, 0), spaced.endTime)
        assertEquals("09:00 - 11:00", spaced.spans.single { it.kind == SpanKind.TIME }
            .let { spaced.rawInput.substring(it.start, it.endExclusive) })

        val summit = parser.parse("FOSS Summit 10.12 - 12.12", ctx)
        assertTrue(summit.canSave)
        assertEquals("FOSS Summit", summit.title)
        assertEquals(LocalDate.of(2026, 12, 10), summit.startDate)
        assertEquals(LocalDate.of(2026, 12, 12), summit.endDateInclusive)

        val bare = parser.parse("Meeting fri at 10 - 11", ctx)
        assertTrue(bare.canSave)
        assertEquals(LocalTime.of(10, 0), bare.startTime)
        assertEquals(LocalTime.of(11, 0), bare.endTime)

        val mixed = parser.parse("Lunch tomorrow 12 - 1pm", ctx)
        assertTrue(mixed.canSave)
        assertEquals(LocalTime.of(12, 0), mixed.startTime)
        assertEquals(LocalTime.of(13, 0), mixed.endTime)

        val both = parser.parse("Brunch tomorrow 11 am - 2 pm", ctx)
        assertTrue(both.canSave)
        assertEquals("Brunch", both.title)
        assertEquals(LocalTime.of(11, 0), both.startTime)
        assertEquals(LocalTime.of(14, 0), both.endTime)

        val invalid = parser.parse("Call tomorrow 15 pm", ctx)
        assertTrue(invalid.hasErrors)

        // Numbers joined by a hyphen stay ordinary title text.
        val glued = parser.parse("Call 9-5@office tmr", ctx)
        assertEquals("Call 9-5@office", glued.title)
        assertEquals("", glued.location)
        assertEquals("Update 15-12-2026", parser.parse("Update 15-12-2026 tmr", ctx).title)
        assertEquals("Kids 5 - 10", parser.parse("Kids 5 - 10 tmr", ctx).title)
    }

    @Test
    fun `completes partial times in a range`() {
        val expected = mapOf(
            "Meeting tmr 10-11:30" to (LocalTime.of(10, 0) to LocalTime.of(11, 30)),
            "Meeting tmr 10:30-11" to (LocalTime.of(10, 30) to LocalTime.of(11, 0)),
            "Call tmr 2pm-3" to (LocalTime.of(14, 0) to LocalTime.of(15, 0)),
            "Call tmr 10am-11" to (LocalTime.of(10, 0) to LocalTime.of(11, 0)),
            "Lunch tmr 11-1pm" to (LocalTime.of(11, 0) to LocalTime.of(13, 0)),
            "Brunch tmr 9-1pm" to (LocalTime.of(9, 0) to LocalTime.of(13, 0)),
            "Standup tmr 9-10am" to (LocalTime.of(9, 0) to LocalTime.of(10, 0)),
        )
        for ((input, times) in expected) {
            val result = parser.parse(input, ctx)
            assertTrue(input, result.canSave)
            assertEquals(input, times.first, result.startTime)
            assertEquals(input, times.second, result.endTime)
        }

        // A bare range without "at" is still not a time.
        val bare = parser.parse("Focus tmr 13-15", ctx)
        assertTrue(bare.canSave)
        assertEquals("Focus 13-15", bare.title)
        assertTrue(bare.allDay)

        for (input in listOf("Exam 15.12 2pm-1pm", "Call tmr 9pm-1", "Call tmr 15-16pm", "Exam 15.12 14:00-13:00")) {
            val result = parser.parse(input, ctx)
            assertFalse(input, result.canSave)
            assertTrue(input, result.hasErrors)
        }
    }

    @Test
    fun `a decimal-looking number is flagged instead of read as a date`() {
        val run = parser.parse("Run 1.5 km", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertFalse(run.canSave)
        assertTrue(run.hasAmbiguities)
        assertEquals("Run km", run.title)
        assertTrue(run.diagnostics.any { it.message.contains("01.05") })

        val written = parser.parse("Run 01.05", ctx)
        assertTrue(written.canSave)
        assertEquals(LocalDate.of(2027, 5, 1), written.startDate)

        // A number that cannot be a date stays in the title.
        val half = parser.parse("Buy 0.5 l milk tmr", ctx)
        assertTrue(half.canSave)
        assertEquals("Buy 0.5 l milk", half.title)
        assertEquals("Release 2.0", parser.parse("Release 2.0 tmr", ctx).title)
    }

    @Test
    fun `until accepts every date form`() {
        val expected = mapOf(
            "Standup daily at 9:00 until dec 31" to "2026-12-31",
            "Standup daily at 9:00 until 31st Dec" to "2026-12-31",
            "Standup daily at 9:00 until fri" to "2026-12-04",
            "Standup daily at 9:00 until next tue" to "2026-12-08",
            "Standup daily at 9:00 until tmr" to "2026-12-03",
            "Standup daily at 9:00 until 24.12" to "2026-12-24",
            "Standup daily at 9:00 until 2027-02-01" to "2027-02-01",
        )
        for ((input, until) in expected) {
            val result = parser.parse(input, ctx)
            assertTrue(input, result.canSave)
            assertEquals(input, "Standup", result.title)
            assertEquals(input, until, result.recurrenceRule?.untilDateIso)
        }

        val invalid = parser.parse("Standup daily at 9:00 until 2027-13-01", ctx)
        assertFalse(invalid.canSave)
        assertTrue(invalid.hasErrors)
        assertEquals("Standup", invalid.title)

        val ambiguous = parser.parse("Standup daily at 9:00 until 03/04", ctx)
        assertFalse(ambiguous.canSave)
        assertTrue(ambiguous.hasAmbiguities)

        // A word that is no date at all leaves "until" in the title.
        val phrase = parser.parse("Standup daily until further notice", ctx)
        assertTrue(phrase.canSave)
        assertEquals("Standup until further notice", phrase.title)
        assertNull(phrase.recurrenceRule?.untilDateIso)
    }

    @Test
    fun `a recurrence end needs one date on or after the start`() {
        val firstDay = parser.parse("Pill daily 2026-12-08 until 2026-12-08", ctx)
        assertTrue(firstDay.canSave)

        val tooEarly = parser.parse("Pill daily 2026-12-08 until tmr", ctx)
        assertFalse(tooEarly.canSave)
        assertTrue(tooEarly.hasErrors)

        val range = parser.parse("Pill daily until 04.12-06.12", ctx)
        assertFalse(range.canSave)
        assertTrue(range.hasErrors)

        val duplicate = parser.parse("Pill daily until fri until next tue", ctx)
        assertFalse(duplicate.canSave)
        assertTrue(duplicate.hasAmbiguities)
    }

    @Test
    fun `understands this weekday, day offsets, noon and midnight`() {
        val thisFriday = parser.parse("Call this friday at 16", ctx)
        assertTrue(thisFriday.canSave)
        assertEquals("Call", thisFriday.title)
        assertEquals(LocalDate.of(2026, 12, 4), thisFriday.startDate)

        val inDays = parser.parse("Dentist in 3 days", ctx)
        assertTrue(inDays.canSave)
        assertEquals(LocalDate.of(2026, 12, 5), inDays.startDate)
        assertTrue(inDays.allDay)

        val inWeeks = parser.parse("Dentist in 2 weeks 10:00", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 20)))
        assertTrue(inWeeks.canSave)
        assertEquals(LocalDate.of(2026, 12, 16), inWeeks.startDate)
        assertFalse(inWeeks.dateFromPreselection)
        assertEquals(LocalTime.of(10, 0), inWeeks.startTime)

        assertEquals(LocalDate.of(2027, 3, 2), parser.parse("Renew passport in 3 months", ctx).startDate)
        assertEquals(LocalDate.of(2027, 12, 2), parser.parse("Renew passport in 1 year", ctx).startDate)
        assertTrue(parser.parse("Call in 0 days", ctx).hasErrors)

        val noon = parser.parse("Lunch tmr at noon", ctx)
        assertTrue(noon.canSave)
        assertEquals("Lunch", noon.title)
        assertEquals(LocalTime.NOON, noon.startTime)
        assertEquals(LocalTime.NOON, parser.parse("Lunch tmr noon", ctx).startTime)
        assertEquals(LocalTime.NOON, parser.parse("Lunch tmr at midday.", ctx).startTime)

        val midnight = parser.parse("Movie tmr at midnight", ctx)
        assertFalse(midnight.canSave)
        assertTrue(midnight.hasAmbiguities)

        // A relative start still counts from now, not from today.
        assertEquals(LocalTime.of(10, 30), parser.parse("Call in 30m", ctx).startTime)
        assertEquals(LocalDate.of(2026, 12, 2), parser.parse("Call in 2h", ctx).startDate)
    }

    @Test
    fun `a multi-day date range with a time defaults to a daily series`() {
        val singleTime = parser.parse("Conference 10.07-12.07 09:00", ctx)
        assertTrue(singleTime.canSave)
        assertEquals("Conference", singleTime.title)
        assertEquals(LocalDate.of(2027, 7, 10), singleTime.startDate)
        assertEquals(LocalDate.of(2027, 7, 10), singleTime.endDateInclusive)
        assertEquals(LocalTime.of(9, 0), singleTime.startTime)
        assertEquals(LocalTime.of(10, 0), singleTime.endTime)
        assertEquals(RecurrenceFrequency.DAILY, singleTime.recurrenceRule?.frequency)
        assertEquals("2027-07-12", singleTime.recurrenceRule?.untilDateIso)
        assertTrue(singleTime.diagnostics.any { it.severity == DiagnosticSeverity.INFO })

        val timeRange = parser.parse("Conference 10.07-12.07 09:00-17:00", ctx)
        assertTrue(timeRange.canSave)
        assertEquals("Conference", timeRange.title)
        assertEquals(480, timeRange.durationMinutes)
        assertEquals(RecurrenceFrequency.DAILY, timeRange.recurrenceRule?.frequency)
        assertEquals("2027-07-12", timeRange.recurrenceRule?.untilDateIso)

        // A bare hour is ambiguous on its own and blocks the same way.
        assertTrue(parser.parse("Conference 10.07 - 12.07 at 9", ctx).hasAmbiguities)

        val slot = ctx.copy(
            preselectedDate = LocalDate.of(2026, 12, 8),
            preselectedStartTime = LocalTime.of(14, 15),
            preselectedDurationMinutes = 45,
        )
        val withSlot = parser.parse("Conference 10.07-12.07", slot)
        assertTrue(withSlot.canSave)
        assertEquals(RecurrenceFrequency.DAILY, withSlot.recurrenceRule?.frequency)
        assertEquals("2027-07-12", withSlot.recurrenceRule?.untilDateIso)
        assertEquals(LocalTime.of(14, 15), withSlot.startTime)
        assertEquals(45, withSlot.durationMinutes)

        // An all-day range and a single date with a time are unaffected.
        val allDay = parser.parse("Conference 10.07-12.07", ctx)
        assertTrue(allDay.canSave)
        assertNull(allDay.recurrenceRule)
        assertEquals(LocalDate.of(2027, 7, 12), allDay.toCalendarEvent("cal-personal").let { LocalDate.parse(it.endDateIso) })
        val timed = parser.parse("Conference 10.07 09:00-17:00", ctx)
        assertTrue(timed.canSave)
        assertNull(timed.recurrenceRule)
        assertEquals(480, timed.toCalendarEvent("cal-personal").durationMinutes)
    }

    @Test
    fun `a plural weekday and weekends make a weekly recurrence`() {
        val mondays = parser.parse("Gym mondays 18:00", ctx)
        assertTrue(mondays.canSave)
        assertEquals("Gym", mondays.title)
        assertEquals(RecurrenceFrequency.WEEKLY, mondays.recurrenceRule?.frequency)
        assertEquals(setOf(DayOfWeek.MONDAY), mondays.recurrenceRule?.dayOfWeeks())
        assertEquals(LocalDate.of(2026, 12, 7), mondays.startDate)
        assertEquals(LocalTime.of(18, 0), mondays.startTime)

        val weekend = parser.parse("Gym weekends 09:00", ctx)
        assertTrue(weekend.canSave)
        assertEquals("Gym", weekend.title)
        assertEquals(WEEKEND, weekend.recurrenceRule?.dayOfWeeks())
        assertEquals(LocalDate.of(2026, 12, 5), weekend.startDate)
        for (input in listOf("Brunch every weekend 10:00", "Brunch weekend 10:00", "Brunch every sat sun 10:00")) {
            assertEquals(input, WEEKEND, parser.parse(input, ctx).recurrenceRule?.dayOfWeeks())
        }

        // A singular weekday alone, including the "tues" and "thurs" abbreviations, is one date.
        val oneDate = mapOf(
            "monday" to LocalDate.of(2026, 12, 7),
            "tues" to LocalDate.of(2026, 12, 8),
            "thurs" to LocalDate.of(2026, 12, 3),
        )
        for ((day, date) in oneDate) {
            val single = parser.parse("Gym $day 18:00", ctx)
            assertNull(day, single.recurrenceRule)
            assertEquals(day, date, single.startDate)
        }
    }

    @Test
    fun `every other repeats every second one`() {
        val monday = parser.parse("Gym every other monday 18:00", ctx)
        assertTrue(monday.canSave)
        assertEquals("Gym", monday.title)
        assertEquals(RecurrenceFrequency.WEEKLY, monday.recurrenceRule?.frequency)
        assertEquals(2, monday.recurrenceRule?.interval)
        assertEquals(setOf(DayOfWeek.MONDAY), monday.recurrenceRule?.dayOfWeeks())
        assertEquals(LocalDate.of(2026, 12, 7), monday.startDate)

        val day = parser.parse("Pill every other day 09:00", ctx)
        assertTrue(day.canSave)
        assertEquals("Pill", day.title)
        assertEquals(RecurrenceFrequency.DAILY, day.recurrenceRule?.frequency)
        assertEquals(2, day.recurrenceRule?.interval)
        assertEquals(LocalDate.of(2026, 12, 2), day.startDate)

        fun rule(input: String) = parser.parse(input, ctx).recurrenceRule?.let { it.frequency to it.interval }
        assertEquals(RecurrenceFrequency.WEEKLY to 2, rule("Call every other week 09:00"))
        assertEquals(RecurrenceFrequency.MONTHLY to 2, rule("Pay rent every other month"))
        assertEquals(RecurrenceFrequency.YEARLY to 2, rule("Renew every other year"))
        val weekend = parser.parse("Brunch every other weekend 10:00", ctx)
        assertTrue(weekend.canSave)
        assertEquals("Brunch", weekend.title)
        assertEquals(WEEKEND, weekend.recurrenceRule?.dayOfWeeks())
        assertEquals(2, weekend.recurrenceRule?.interval)

        // The series lands on every other Monday.
        val event = monday.toCalendarEvent("cal-personal")
        val dates = RecurrenceEngine.expandEvents(listOf(event), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), berlin).map { it.startDate }
        assertEquals(listOf(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 21)), dates)
    }

    @Test
    fun `a recurrence can end after a number of occurrences`() {
        val short = parser.parse("Pill daily x7", ctx)
        assertTrue(short.canSave)
        assertEquals("Pill", short.title)
        assertEquals(7, short.recurrenceRule?.count)
        assertNull(short.recurrenceRule?.untilDateIso)

        val spelled = parser.parse("Pill daily 7 times", ctx)
        assertTrue(spelled.canSave)
        assertEquals("Pill", spelled.title)
        assertEquals(7, spelled.recurrenceRule?.count)
        assertEquals(8, parser.parse("Gym mon wed x8", ctx).recurrenceRule?.count)

        // The series really stops after seven days.
        val event = short.toCalendarEvent("cal-personal")
        val dates = RecurrenceEngine.expandEvents(listOf(event), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), berlin).map { it.startDate }
        assertEquals((2..8).map { LocalDate.of(2026, 12, it) }, dates)

        val both = parser.parse("Pill daily x7 until tmr", ctx)
        assertFalse(both.canSave)
        assertTrue(both.hasAmbiguities)

        val zero = parser.parse("Pill daily x0", ctx)
        assertFalse(zero.canSave)
        assertTrue(zero.hasErrors)

        // A count needs a recurrence to bind to.
        assertEquals("Pill x7", parser.parse("Pill x7", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8))).title)
    }

    @Test
    fun `a recurring event flags oversized or multiple counts`() {
        for (input in listOf("Pill daily x1000", "Pill daily 10000000000 times")) {
            val result = parser.parse(input, ctx)
            assertFalse(input, result.canSave)
            assertTrue(input, result.hasErrors)
            assertEquals(input, "Pill", result.title)
        }

        val duplicate = parser.parse("Pill daily x7 8 times", ctx)
        assertFalse(duplicate.canSave)
        assertTrue(duplicate.hasAmbiguities)
    }

    @Test
    fun `monthly on a day of the month`() {
        for (input in listOf(
            "Rent monthly on the 15th",
            "Rent monthly on the 15th of the month",
            "Rent every 15th of the month",
            "Rent 15th of each month",
            "Rent every month the 15th",
        )) {
            val result = parser.parse(input, ctx)
            assertTrue(input, result.canSave)
            assertEquals(input, "Rent", result.title)
            assertEquals(input, RecurrenceFrequency.MONTHLY, result.recurrenceRule?.frequency)
            assertEquals(input, LocalDate.of(2026, 12, 15), result.startDate)
        }

        // A day that has passed this month starts next month; a day a month lacks is skipped.
        assertEquals(LocalDate.of(2027, 1, 1), parser.parse("Pay rent every 1st of the month", ctx).startDate)
        val shortMonth = ctx.copy(clock = Clock.fixed(Instant.parse("2027-04-20T09:00:00Z"), berlin))
        assertEquals(LocalDate.of(2027, 5, 31), parser.parse("Pay monthly on the 31st", shortMonth).startDate)

        // It repeats on that day, and not before the series starts.
        val event = parser.parse("Pay rent every 1st of the month", ctx).toCalendarEvent("cal-personal")
        val dates = RecurrenceEngine.expandEvents(listOf(event), LocalDate.of(2026, 11, 1), LocalDate.of(2027, 3, 31), berlin).map { it.startDate }
        assertEquals(listOf(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 2, 1), LocalDate.of(2027, 3, 1)), dates)

        val outOfRange = parser.parse("Rent monthly on the 40th", ctx)
        assertFalse(outOfRange.canSave)
        assertTrue(outOfRange.hasErrors)
        val mixed = parser.parse("Pill daily 1st of the month", ctx)
        assertFalse(mixed.canSave)
        assertTrue(mixed.hasAmbiguities)

        // Without a monthly rule "the 15th" is one date, and a bare number is no day at all.
        val single = parser.parse("Dentist on the 15th", ctx)
        assertTrue(single.canSave)
        assertEquals("Dentist", single.title)
        assertEquals(LocalDate.of(2026, 12, 15), single.startDate)
        assertNull(single.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 15), parser.parse("Dentist 15th 10:00", ctx).startDate)
        assertEquals("Rent 850", parser.parse("Rent monthly 850", ctx).title)
        assertEquals("Review of the 2026 roadmap", parser.parse("Review of the 2026 roadmap tmr", ctx).title)
    }

    @Test
    fun `a monthly day stays distinct from a start date or until date`() {
        val endDate = parser.parse("Rent monthly until the 15th", ctx)
        assertTrue(endDate.canSave)
        assertEquals("Rent", endDate.title)
        assertEquals(LocalDate.of(2026, 12, 2), endDate.startDate)
        assertEquals("2026-12-15", endDate.recurrenceRule?.untilDateIso)

        val matching = parser.parse("Rent monthly on the 15th 2027-01-15", ctx)
        assertTrue(matching.canSave)
        assertEquals(LocalDate.of(2027, 1, 15), matching.startDate)

        val conflicting = parser.parse("Rent monthly on the 15th 2027-01-01", ctx)
        assertFalse(conflicting.canSave)
        assertTrue(conflicting.hasAmbiguities)
    }

    @Test
    fun `dates in the past are pointed out without blocking`() {
        fun notices(input: String) = parser.parse(input, ctx).diagnostics.filter { it.severity == DiagnosticSeverity.INFO }

        // A day that passed this year moves to next year, and says so.
        val rolled = notices("Trip 1.12")
        assertEquals(1, rolled.size)
        assertTrue(rolled.single().message, rolled.single().message.contains("2027"))
        assertTrue(parser.parse("Trip 1.12", ctx).canSave)
        assertEquals(1, notices("FOSS Summit 1.12-3.12").size)
        assertEquals(1, notices("Trip dec 1").size)

        // A time that passed today is called out.
        assertTrue(notices("Gym wed 09:00").any { it.message.startsWith("Starts in the past") })
        assertTrue(notices("Trip 2026-12-01").any { it.message == "This date is in the past" })
        // A rolled-over date lies in the future, so it only gets the roll notice.
        assertEquals(1, notices("Dentist 1.12 09:00").size)

        // Upcoming dates and recurring series are silent.
        assertTrue(notices("Trip 3.12").isEmpty())
        assertTrue(notices("Trip 01.12.2027").isEmpty())
        assertTrue(notices("Pay rent every 1st of the month").isEmpty())
        assertTrue(notices("Call in 30m").isEmpty())
    }

    @Test
    fun `a past yearless leap day rolls forward to another leap day`() {
        val afterLeapDay = ctx.copy(clock = Clock.fixed(Instant.parse("2096-03-01T10:00:00Z"), berlin))
        val result = parser.parse("Trip 29.02", afterLeapDay)

        assertTrue(result.canSave)
        assertEquals(LocalDate.of(2104, 2, 29), result.startDate)
        assertTrue(result.diagnostics.any { it.severity == DiagnosticSeverity.INFO && it.message.contains("29 Feb 2104") })
    }

    @Test
    fun `a numeric hash tag is title text unless a calendar has that name`() {
        val issue = parser.parse("Fix #123 tmr", ctx)
        assertTrue(issue.canSave)
        assertEquals("Fix #123", issue.title)
        assertEquals("cal-personal", issue.calendarId)
        assertEquals("Meeting #1", parser.parse("Meeting #1 tmr 10:00", ctx).title)

        // Any other unknown tag still blocks.
        val unknown = parser.parse("Sync tmr 10:00 #nope", ctx)
        assertFalse(unknown.canSave)
        assertTrue(unknown.hasAmbiguities)

        val numeric = ctx.copy(availableCalendars = calendars + CalendarTarget("cal-123", "123"))
        val named = parser.parse("Fix #123 tmr", numeric)
        assertEquals("Fix", named.title)
        assertEquals("cal-123", named.calendarId)
    }

    @Test
    fun `everything after a double slash is the note`() {
        val input = "Meeting tmr 14:00 // bring laptop @home #work"
        val result = parser.parse(input, ctx)
        assertTrue(result.canSave)
        assertEquals("Meeting", result.title)
        assertEquals("bring laptop @home #work", result.note)
        assertEquals("", result.location)
        assertEquals("cal-personal", result.calendarId)
        assertEquals("bring laptop @home #work", result.toCalendarEvent("cal-personal").description)
        val note = result.spans.single { it.kind == SpanKind.NOTE }
        assertEquals("// bring laptop @home #work", input.substring(note.start, note.endExclusive))

        val quoted = parser.parse("Call tmr 14:00 // prep", ctx)
        assertTrue(quoted.allDay == false)
        assertEquals("prep", quoted.toCalendarEvent("cal-personal").description)

        // A URL is not a note, whether it is a location or part of the title.
        val url = parser.parse("Join tmr 10:00 @https://example.com/room", ctx)
        assertEquals("", url.note)
        assertEquals("https://example.com/room", url.location)
        assertEquals("", parser.parse("Review tmr http://example.com/x", ctx).note)
        assertEquals("", parser.parse("""Call tmr @"Room // 3" """, ctx).note)

        assertEquals("first line\nsecond", parser.parse("Call tmr //   first line\nsecond  ", ctx).note)
        assertEquals("", parser.parse("Call tmr //", ctx).note)
        assertTrue(parser.parse("Call tmr //", ctx).canSave)
    }

    @Test
    fun `a note delimiter inside smart quotes stays in the location`() {
        val input = "Call tmr @“Room // West” // bring ‘notes’ — please"
        val result = parser.parse(input, ctx)

        assertTrue(result.canSave)
        assertEquals("Room // West", result.location)
        assertEquals("bring ‘notes’ — please", result.note)
        val note = result.spans.single { it.kind == SpanKind.NOTE }
        assertEquals("// bring ‘notes’ — please", input.substring(note.start, note.endExclusive))
    }

    @Test
    fun `reminders still parse when a keyboard pulls exclamation marks onto the preceding word`() {
        val gluedAfterDate = parser.parse("Dentist tomorrow!10m", ctx)
        assertTrue(gluedAfterDate.canSave)
        assertEquals("Dentist", gluedAfterDate.title)
        assertEquals(LocalDate.of(2026, 12, 3), gluedAfterDate.startDate)
        assertEquals(listOf(10), gluedAfterDate.reminders.map { it.minutesBefore })
        val gluedDateSpan = gluedAfterDate.spans.single { it.kind == SpanKind.REMINDER }
        assertEquals("!10m", "Dentist tomorrow!10m".substring(gluedDateSpan.start, gluedDateSpan.endExclusive))

        val gluedAfterTitle = parser.parse("Dentist!15m", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertTrue(gluedAfterTitle.canSave)
        assertEquals("Dentist", gluedAfterTitle.title)
        assertEquals(listOf(15), gluedAfterTitle.reminders.map { it.minutesBefore })

        val gluedAfterSpacedRange = parser.parse("Exam tomorrow 09:00 - 11:00!30m", ctx)
        assertTrue(gluedAfterSpacedRange.canSave)
        assertEquals("Exam", gluedAfterSpacedRange.title)
        assertEquals(LocalTime.of(9, 0), gluedAfterSpacedRange.startTime)
        assertEquals(LocalTime.of(11, 0), gluedAfterSpacedRange.endTime)
        assertEquals(listOf(30), gluedAfterSpacedRange.reminders.map { it.minutesBefore })

        val spacedAfterTime = parser.parse("Call 15:00! 10m", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertTrue(spacedAfterTime.canSave)
        assertEquals("Call", spacedAfterTime.title)
        assertEquals(LocalTime.of(15, 0), spacedAfterTime.startTime)
        assertEquals(listOf(10), spacedAfterTime.reminders.map { it.minutesBefore })
        val spacedSpan = spacedAfterTime.spans.single { it.kind == SpanKind.REMINDER }
        assertEquals("! 10m", "Call 15:00! 10m".substring(spacedSpan.start, spacedSpan.endExclusive))

        val spacedAfterDate = parser.parse("Dentist tomorrow! 10m", ctx)
        assertTrue(spacedAfterDate.canSave)
        assertEquals("Dentist", spacedAfterDate.title)
        assertEquals(LocalDate.of(2026, 12, 3), spacedAfterDate.startDate)
        assertEquals(listOf(10), spacedAfterDate.reminders.map { it.minutesBefore })

        val spacedAfterTitle = parser.parse("Dentist! 5m", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertTrue(spacedAfterTitle.canSave)
        assertEquals("Dentist", spacedAfterTitle.title)
        assertEquals(listOf(5), spacedAfterTitle.reminders.map { it.minutesBefore })

        val spacedBareMinutes = parser.parse("Call tomorrow 15:00! 10", ctx)
        assertTrue(spacedBareMinutes.canSave)
        assertEquals("Call", spacedBareMinutes.title)
        assertEquals(listOf(10), spacedBareMinutes.reminders.map { it.minutesBefore })

        val standaloneSpace = parser.parse("Call tomorrow 15:00 ! 10m", ctx)
        assertTrue(standaloneSpace.canSave)
        assertEquals("Call", standaloneSpace.title)
        assertEquals(listOf(10), standaloneSpace.reminders.map { it.minutesBefore })

        val chainedMagnetized = parser.parse("Call tomorrow 15:00! 10! 1h#work", ctx)
        assertTrue(chainedMagnetized.canSave)
        assertEquals("Call", chainedMagnetized.title)
        assertEquals("cal-work", chainedMagnetized.calendarId)
        assertEquals(listOf(10, 60), chainedMagnetized.reminders.map { it.minutesBefore })

        // Ordinary exclamation marks before dates, times, years, or counts stay title punctuation.
        val beforeDate = parser.parse("Party! 10 Dec", ctx)
        assertTrue(beforeDate.canSave)
        assertEquals("Party!", beforeDate.title)
        assertEquals(LocalDate.of(2026, 12, 10), beforeDate.startDate)
        assertTrue(beforeDate.reminders.isEmpty())

        val beforeTime = parser.parse("Party! 10:00", ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8)))
        assertTrue(beforeTime.canSave)
        assertEquals("Party!", beforeTime.title)
        assertEquals(LocalTime.of(10, 0), beforeTime.startTime)
        assertTrue(beforeTime.reminders.isEmpty())

        val beforeYear = parser.parse("Party! 2026 tomorrow", ctx)
        assertTrue(beforeYear.canSave)
        assertEquals("Party! 2026", beforeYear.title)
        assertTrue(beforeYear.reminders.isEmpty())

        val doubleExclamation = parser.parse("What?! 10m tomorrow", ctx)
        assertTrue(doubleExclamation.canSave)
        assertEquals("What?! 10m", doubleExclamation.title)
        assertTrue(doubleExclamation.reminders.isEmpty())
    }

    @Test
    fun `24-hour clock mode accepts bare single-digit hours and ranges without ambiguity`() {
        val ctx24 = ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8), use24HourClock = true)

        val atNine = parser.parse("Call at 9", ctx24)
        assertTrue(atNine.canSave)
        assertFalse(atNine.hasAmbiguities)
        assertEquals("Call", atNine.title)
        assertEquals(LocalTime.of(9, 0), atNine.startTime)
        assertEquals(LocalTime.of(10, 0), atNine.endTime)

        val atSeven = parser.parse("Dinner tomorrow at 7", ctx24)
        assertTrue(atSeven.canSave)
        assertEquals(LocalTime.of(7, 0), atSeven.startTime)

        val range = parser.parse("Workshop fri at 9-11", ctx24)
        assertTrue(range.canSave)
        assertEquals(LocalTime.of(9, 0), range.startTime)
        assertEquals(LocalTime.of(11, 0), range.endTime)

        val rangeAfternoon = parser.parse("Workshop fri at 9 - 17", ctx24)
        assertTrue(rangeAfternoon.canSave)
        assertEquals(LocalTime.of(9, 0), rangeAfternoon.startTime)
        assertEquals(LocalTime.of(17, 0), rangeAfternoon.endTime)

        val explicitPm = parser.parse("Call at 9pm", ctx24)
        assertTrue(explicitPm.canSave)
        assertEquals(LocalTime.of(21, 0), explicitPm.startTime)

        val reversedRange = parser.parse("Meeting fri at 11-9", ctx24)
        assertFalse(reversedRange.canSave)
        assertTrue(reversedRange.hasErrors)

        val invalidHour = parser.parse("Call at 25", ctx24)
        assertFalse(invalidHour.canSave)
        assertTrue(invalidHour.hasErrors)

        // In 12-hour mode, bare single-digit hour after "at" remains ambiguous.
        val ctx12 = ctx.copy(preselectedDate = LocalDate.of(2026, 12, 8), use24HourClock = false)
        val ambiguous = parser.parse("Call at 9", ctx12)
        assertFalse(ambiguous.canSave)
        assertTrue(ambiguous.hasAmbiguities)

        // Past-time INFO notice reflects the active clock format.
        val past24 = parser.parse("Gym wed 09:00", ctx.copy(use24HourClock = true))
            .diagnostics.single { it.severity == DiagnosticSeverity.INFO }.message
        assertTrue(past24, past24.contains("09:00"))

        val past12 = parser.parse("Gym wed 09:00", ctx.copy(use24HourClock = false))
            .diagnostics.single { it.severity == DiagnosticSeverity.INFO }.message
        assertTrue(past12, past12.contains("9:00 AM"))
    }

    @Test
    fun `default duration follows target calendar unless explicitly overridden`() {
        val customTargets = listOf(
            CalendarTarget("cal-personal", "Personal", defaultDurationMinutes = 30),
            CalendarTarget("cal-work", "Work", defaultDurationMinutes = 45),
        )
        val customCtx = ctx.copy(
            availableCalendars = customTargets,
            defaultCalendarId = "cal-personal",
            defaultDurationMinutes = 60,
        )

        // Default calendar applies its own 30m default duration.
        val personal = parser.parse("Coffee tmr 10:00", customCtx)
        assertTrue(personal.canSave)
        assertTrue(personal.usedDefaultDuration)
        assertEquals(30, personal.durationMinutes)
        assertEquals(LocalTime.of(10, 30), personal.endTime)

        // Explicit #work tag uses Work's 45m default duration.
        val work = parser.parse("Standup tmr 10:00 #work", customCtx)
        assertTrue(work.canSave)
        assertTrue(work.usedDefaultDuration)
        assertEquals("cal-work", work.calendarId)
        assertEquals(45, work.durationMinutes)
        assertEquals(LocalTime.of(10, 45), work.endTime)

        // Relative start also uses target calendar's default duration.
        val relativeWork = parser.parse("Sync in 15m #work", customCtx)
        assertTrue(relativeWork.canSave)
        assertTrue(relativeWork.usedDefaultDuration)
        assertEquals(45, relativeWork.durationMinutes)
        assertEquals(LocalTime.of(10, 15), relativeWork.startTime)
        assertEquals(LocalTime.of(11, 0), relativeWork.endTime)

        // Explicit duration or range overrides the calendar's default duration.
        val explicitDuration = parser.parse("Standup tmr 10:00 for 20m #work", customCtx)
        assertFalse(explicitDuration.usedDefaultDuration)
        assertEquals(20, explicitDuration.durationMinutes)
        assertEquals(LocalTime.of(10, 20), explicitDuration.endTime)

        val explicitRange = parser.parse("Workshop tmr 10:00-12:00 #work", customCtx)
        assertFalse(explicitRange.usedDefaultDuration)
        assertEquals(120, explicitRange.durationMinutes)
        assertEquals(LocalTime.of(12, 0), explicitRange.endTime)
    }

    @Test
    fun `parses on day month, ordinal of month, and does not hijack cardinals after on or the`() {
        val onDayMonth = parser.parse("Exam on 15 May", ctx)
        assertTrue(onDayMonth.canSave)
        assertEquals("Exam", onDayMonth.title)
        assertEquals(LocalDate.of(2027, 5, 15), onDayMonth.startDate)

        val fourthOfJuly = parser.parse("Party on the 4th of July", ctx)
        assertTrue(fourthOfJuly.canSave)
        assertEquals("Party", fourthOfJuly.title)
        assertEquals(LocalDate.of(2027, 7, 4), fourthOfJuly.startDate)

        val onTwoTasks = parser.parse("Work on 2 tasks tmr", ctx)
        assertTrue(onTwoTasks.canSave)
        assertEquals("Work on 2 tasks", onTwoTasks.title)
        assertEquals(LocalDate.of(2026, 12, 3), onTwoTasks.startDate)

        val roomNum = parser.parse("Room 204 May 10", ctx)
        assertTrue(roomNum.canSave)
        assertEquals("Room 204", roomNum.title)
        assertEquals(LocalDate.of(2027, 5, 10), roomNum.startDate)
    }

    @Test
    fun `parses decimal durations, compound spaced durations, full reminder units, and mixed ranges`() {
        val decFor = parser.parse("Meeting tomorrow 10:00 for 1.5 hours", ctx)
        assertTrue(decFor.canSave)
        assertEquals(90, decFor.durationMinutes)
        assertEquals(LocalTime.of(11, 30), decFor.endTime)

        val decIn = parser.parse("Call in 1.5 hours", ctx)
        assertTrue(decIn.canSave)
        assertEquals(LocalTime.of(11, 30), decIn.startTime)

        val compound = parser.parse("Call tomorrow 10:00 for 1h 30m", ctx)
        assertTrue(compound.canSave)
        assertEquals("Call", compound.title)
        assertEquals(90, compound.durationMinutes)

        val remHours = parser.parse("Meeting tomorrow 10:00 ! 2 hours", ctx)
        assertTrue(remHours.canSave)
        assertEquals("Meeting", remHours.title)
        assertEquals(listOf(120), remHours.reminders.map { it.minutesBefore })

        val mixedRange = parser.parse("Sync tomorrow 14:00-4pm", ctx)
        assertTrue(mixedRange.canSave)
        assertEquals(LocalTime.of(14, 0), mixedRange.startTime)
        assertEquals(LocalTime.of(16, 0), mixedRange.endTime)

        val midnightCross = parser.parse("Night shift tomorrow 23:00 for 2h", ctx)
        assertTrue(midnightCross.canSave)
        assertEquals(LocalDate.of(2026, 12, 3), midnightCross.startDate)
        assertEquals(LocalDate.of(2026, 12, 4), midnightCross.endDateInclusive)
        assertEquals(LocalTime.of(1, 0), midnightCross.endTime)
    }

    @Test
    fun `rejects reversed dot date ranges and 3-digit years while inheriting end year`() {
        val reversed = parser.parse("Conference 12.07-10.07", ctx)
        assertFalse(reversed.canSave)
        assertTrue(reversed.hasErrors)

        val endYear = parser.parse("Trip 10.07-12.07.2027", ctx)
        assertTrue(endYear.canSave)
        assertEquals(LocalDate.of(2027, 7, 10), endYear.startDate)
        assertEquals(LocalDate.of(2027, 7, 12), endYear.endDateInclusive)

        val typingThreeDigitYear = parser.parse("Dentist 15.12.202", ctx)
        assertFalse(typingThreeDigitYear.canSave)

        val weeklyDays = parser.parse("Standup every week mon wed 10:00", ctx)
        assertTrue(weeklyDays.canSave)
        assertEquals("Standup", weeklyDays.title)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), weeklyDays.recurrenceRule?.dayOfWeeks())

        val rent = parser.parse("Pay rent 1st of every month", ctx)
        assertTrue(rent.canSave)
        assertEquals("Pay rent", rent.title)
        assertEquals(RecurrenceFrequency.MONTHLY, rent.recurrenceRule?.frequency)
    }

    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)


    @Test
    fun explicitRangesKeepBothEndpointsAcrossClockChanges() {
        val zone = ZoneId.of("Europe/Vienna")
        val local = ctx.copy(zoneId = zone, use24HourClock = true)
        for ((day, minutes) in mapOf("29.03.2026" to 60, "30.03.2026" to 120, "25.10.2026" to 180)) {
            val result = parser.parse("Shift $day 01:30-03:30", local)
            val saved = result.toCalendarEvent("test")
            assertEquals(minutes, saved.durationMinutes)
            assertEquals(LocalTime.of(3, 30), result.endTime)
            assertEquals(result.endTime, Instant.ofEpochMilli(saved.endEpochMillis).atZone(zone).toLocalTime())
        }
        assertFalse(parser.parse("Shift 29.03.2026 01:30-02:30", local).canSave)
        assertEquals(LocalTime.of(4, 30), parser.parse("Shift 29.03.2026 01:30 for 2h", local).endTime)
    }

    @Test
    fun `recurrence combined with a date range bounds the series`() {
        val daily = parser.parse("Meeting daily at 17 21.12-24.12", ctx)
        assertTrue(daily.canSave)
        assertEquals("Meeting", daily.title)
        assertEquals(LocalDate.of(2026, 12, 21), daily.startDate)
        assertEquals(LocalDate.of(2026, 12, 21), daily.endDateInclusive)
        assertEquals(LocalTime.of(17, 0), daily.startTime)
        assertEquals(LocalTime.of(18, 0), daily.endTime)
        assertEquals(RecurrenceFrequency.DAILY, daily.recurrenceRule?.frequency)
        assertEquals("2026-12-24", daily.recurrenceRule?.untilDateIso)

        val weekly = parser.parse("Standup every mon wed at 10 01.09-30.09", ctx)
        assertTrue(weekly.canSave)
        assertEquals("Standup", weekly.title)
        assertEquals(RecurrenceFrequency.WEEKLY, weekly.recurrenceRule?.frequency)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), weekly.recurrenceRule?.dayOfWeeks())
        assertEquals(LocalDate.of(2027, 9, 1), weekly.startDate)
        assertEquals("2027-09-30", weekly.recurrenceRule?.untilDateIso)

        val conflict = parser.parse("Meeting daily at 17 21.12-24.12 x4", ctx)
        assertFalse(conflict.canSave)
        assertTrue(conflict.hasAmbiguities)

        // All-day yearly with a 4-day range stays an annual 4-day all-day event.
        val annual = parser.parse("Conference yearly 21.12-24.12", ctx)
        assertTrue(annual.canSave)
        assertTrue(annual.allDay)
        assertEquals(RecurrenceFrequency.YEARLY, annual.recurrenceRule?.frequency)
        assertNull(annual.recurrenceRule?.untilDateIso)
        assertEquals(LocalDate.of(2026, 12, 21), annual.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), annual.endDateInclusive)
    }

    @Test
    fun `parses natural date range syntaxes including prepositions, month ranges, and weekdays`() {
        val fromTo = parser.parse("Workshop from 21.12 to 24.12 10:00", ctx)
        assertTrue(fromTo.canSave)
        assertEquals("Workshop", fromTo.title)
        assertEquals(LocalDate.of(2026, 12, 21), fromTo.startDate)
        assertEquals("2026-12-24", fromTo.recurrenceRule?.untilDateIso)
        assertEquals(RecurrenceFrequency.DAILY, fromTo.recurrenceRule?.frequency)

        val dayMonthRange = parser.parse("Retreat 21-24 Dec", ctx)
        assertTrue(dayMonthRange.canSave)
        assertEquals("Retreat", dayMonthRange.title)
        assertTrue(dayMonthRange.allDay)
        assertEquals(LocalDate.of(2026, 12, 21), dayMonthRange.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), dayMonthRange.endDateInclusive)

        val monthDayRange = parser.parse("Retreat Dec 21-24 2027", ctx)
        assertTrue(monthDayRange.canSave)
        assertEquals(LocalDate.of(2027, 12, 21), monthDayRange.startDate)
        assertEquals(LocalDate.of(2027, 12, 24), monthDayRange.endDateInclusive)

        val spacedDates = parser.parse("Trip 21 Dec - 24 Dec", ctx)
        assertTrue(spacedDates.canSave)
        assertEquals(LocalDate.of(2026, 12, 21), spacedDates.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), spacedDates.endDateInclusive)

        val weekdayRange = parser.parse("Work Mon-Fri 09:00-17:00", ctx)
        assertTrue(weekdayRange.canSave)
        assertEquals("Work", weekdayRange.title)
        assertEquals(LocalDate.of(2026, 12, 7), weekdayRange.startDate)
        assertEquals("2026-12-11", weekdayRange.recurrenceRule?.untilDateIso)
        assertEquals(RecurrenceFrequency.DAILY, weekdayRange.recurrenceRule?.frequency)

        val everyWeekdayRange = parser.parse("Standup every mon-fri 09:30", ctx)
        assertTrue(everyWeekdayRange.canSave)
        assertEquals("Standup", everyWeekdayRange.title)
        assertEquals(RecurrenceFrequency.WEEKLY, everyWeekdayRange.recurrenceRule?.frequency)
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
            everyWeekdayRange.recurrenceRule?.dayOfWeeks(),
        )
    }

    @Test
    fun `parses continuous multi-day timed spans`() {
        val flight = parser.parse("Flight 21.12 22:00 - 22.12 06:00", ctx)
        assertTrue(flight.canSave)
        assertEquals("Flight", flight.title)
        assertFalse(flight.allDay)
        assertNull(flight.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 21), flight.startDate)
        assertEquals(LocalDate.of(2026, 12, 22), flight.endDateInclusive)
        assertEquals(LocalTime.of(22, 0), flight.startTime)
        assertEquals(LocalTime.of(6, 0), flight.endTime)
        assertEquals(480, flight.durationMinutes)
        val event = flight.toCalendarEvent("cal-personal")
        assertEquals("2026-12-21", event.startDateIso)
        assertEquals("2026-12-22", event.endDateIso)
        assertEquals(480, event.durationMinutes)

        val hotel = parser.parse("Hotel from 21.12 14:00 to 24.12 12:00", ctx)
        assertTrue(hotel.canSave)
        assertEquals("Hotel", hotel.title)
        assertNull(hotel.recurrenceRule)
        assertEquals(LocalDate.of(2026, 12, 21), hotel.startDate)
        assertEquals(LocalDate.of(2026, 12, 24), hotel.endDateInclusive)
        assertEquals(70 * 60, hotel.durationMinutes)

        val reversed = parser.parse("Flight 22.12 22:00 - 21.12 06:00", ctx)
        assertFalse(reversed.canSave)
        assertTrue(reversed.hasErrors)
    }

    @Test
    fun `parses comma and conjunction multi-date lists into batch events`() {
        val list = parser.parse("Dentist 21.12, 23.12, 27.12 15:00", ctx)
        assertTrue(list.canSave)
        assertEquals("Dentist", list.title)
        assertNull(list.recurrenceRule)
        assertEquals(
            listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 27)),
            list.allDates,
        )
        val events = list.toCalendarEvents("cal-personal")
        assertEquals(3, events.size)
        assertEquals(listOf("2026-12-21", "2026-12-23", "2026-12-27"), events.map { it.startDateIso })
        assertEquals(3, events.map { it.id }.distinct().size)

        val withAnd = parser.parse("Call 21.12 and 28.12 at 17", ctx)
        assertTrue(withAnd.canSave)
        assertEquals("Call", withAnd.title)
        assertEquals(listOf(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 28)), withAnd.allDates)

        // Unconnected multiple dates remain ambiguous to catch typos.
        val unconnected = parser.parse("Meeting tomorrow friday 15:00", ctx)
        assertFalse(unconnected.canSave)
        assertTrue(unconnected.hasAmbiguities)
    }
}
