package org.feyrel.calendar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.TimeFormatPreference
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.ui.formatGutterTime
import org.feyrel.calendar.ui.formatReminderDateTime
import org.feyrel.calendar.ui.formatSyncTimestamp
import org.feyrel.calendar.ui.formatTime
import org.feyrel.calendar.ui.formatTimeRange
import org.feyrel.calendar.ui.parseEditorTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TimeFormatTest {

    @Test
    fun settingsStorePersistsTimeFormatPreference() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)

        assertEquals(TimeFormatPreference.HOUR_24, store.settings.value.timeFormat)
        assertTrue(AppSettingsStore.readUse24HourTime(context))

        store.setTimeFormat(TimeFormatPreference.HOUR_12)
        assertEquals(TimeFormatPreference.HOUR_12, store.settings.value.timeFormat)
        assertFalse(AppSettingsStore.readUse24HourTime(context))

        val reloaded = AppSettingsStore(context)
        assertEquals(TimeFormatPreference.HOUR_12, reloaded.settings.value.timeFormat)

        reloaded.setTimeFormat(TimeFormatPreference.HOUR_24)
        assertTrue(AppSettingsStore.readUse24HourTime(context))
    }

    @Test
    fun timeFormatHelpersRender12And24HourConsistently() {
        val midnight = LocalTime.of(0, 0)
        val morning = LocalTime.of(9, 5)
        val noon = LocalTime.of(12, 0)
        val afternoon = LocalTime.of(14, 30)

        assertEquals("00:00", formatTime(midnight, use24Hour = true))
        assertEquals("12:00 AM", formatTime(midnight, use24Hour = false))
        assertEquals("09:05", formatTime(morning, use24Hour = true))
        assertEquals("9:05 AM", formatTime(morning, use24Hour = false))
        assertEquals("12:00", formatTime(noon, use24Hour = true))
        assertEquals("12:00 PM", formatTime(noon, use24Hour = false))
        assertEquals("14:30", formatTime(afternoon, use24Hour = true))
        assertEquals("2:30 PM", formatTime(afternoon, use24Hour = false))

        assertEquals("09:05–14:30", formatTimeRange(morning, afternoon, use24Hour = true))
        assertEquals("9:05 AM–2:30 PM", formatTimeRange(morning, afternoon, use24Hour = false))

        assertEquals("00:00", formatGutterTime(midnight, use24Hour = true))
        assertEquals("12 AM", formatGutterTime(midnight, use24Hour = false))
        assertEquals("14:30", formatGutterTime(afternoon, use24Hour = true))
        assertEquals("2:30 PM", formatGutterTime(afternoon, use24Hour = false))

        val zdt = ZonedDateTime.of(LocalDate.of(2026, 12, 7), LocalTime.of(14, 30, 5), ZoneId.of("UTC"))
        assertEquals("Mon 7 Dec, 14:30", formatReminderDateTime(zdt, use24Hour = true))
        assertEquals("Mon 7 Dec, 2:30 PM", formatReminderDateTime(zdt, use24Hour = false))
        assertEquals("2026-12-07 14:30:05", formatSyncTimestamp(zdt, use24Hour = true))
        assertEquals("2026-12-07 2:30:05 PM", formatSyncTimestamp(zdt, use24Hour = false))
    }

    @Test
    fun parseEditorTimeAcceptsBoth12And24HourInputs() {
        assertEquals(LocalTime.of(9, 0), parseEditorTime("09:00"))
        assertEquals(LocalTime.of(9, 0), parseEditorTime("9:00"))
        assertEquals(LocalTime.of(14, 30), parseEditorTime("14:30"))
        assertEquals(LocalTime.of(0, 0), parseEditorTime("12:00 AM"))
        assertEquals(LocalTime.of(12, 0), parseEditorTime("12:00 PM"))
        assertEquals(LocalTime.of(9, 15), parseEditorTime("9:15 am"))
        assertEquals(LocalTime.of(21, 0), parseEditorTime("9pm"))
        assertEquals(LocalTime.of(14, 30), parseEditorTime("2:30PM"))
        assertEquals(LocalTime.of(9, 15), parseEditorTime("9:15 a.m."))
        assertEquals(LocalTime.of(21, 0), parseEditorTime("9:00 p.m."))
        assertEquals(LocalTime.of(14, 30), parseEditorTime("2:30\u202Fa.m.".replace("a.m.", "p.m.")))
        assertNull(parseEditorTime("25:00"))
        assertNull(parseEditorTime("13:00 PM"))
        assertNull(parseEditorTime("not a time"))
    }

    @Test
    fun reminderSchedulerUsesSelectedTimeFormatInSummary() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        val zone = ZoneId.of("UTC")
        val start = ZonedDateTime.of(2026, 12, 7, 15, 30, 0, 0, zone)
        val event = CalendarEvent(
            id = "evt-tf",
            calendarId = "cal-1",
            title = "Dentist",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = "2026-12-07",
            endDateIso = "2026-12-07",
            startLocalTimeIso = "15:30",
            durationMinutes = 60,
            zoneId = zone.id,
            reminders = listOf(ReminderSpec(15)),
        )

        store.setTimeFormat(TimeFormatPreference.HOUR_12)
        val posted12 = mutableListOf<String>()
        val scheduler12 = ReminderScheduler(context) { _, summary, _ ->
            posted12 += summary
            true
        }
        val triggerInstant = start.minusMinutes(15).toInstant()
        scheduler12.dispatchDueAndScheduleNext(
            events = listOf(event),
            scheduledTriggerMillis = triggerInstant.toEpochMilli(),
            now = triggerInstant,
            zone = zone,
        )
        assertEquals(listOf("Mon 7 Dec, 3:30 PM"), posted12)
    }
}
