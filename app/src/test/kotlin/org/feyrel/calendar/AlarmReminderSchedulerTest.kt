package org.feyrel.calendar

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.reminders.ReminderScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmReminderSchedulerTest {

    private lateinit var context: Context
    private lateinit var alarmManager: AlarmManager
    private lateinit var shadowAlarmManager: ShadowAlarmManager
    private val zone = ZoneOffset.UTC

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("feyrel_calendar_reminders_state", Context.MODE_PRIVATE).edit().clear().commit()
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        shadowAlarmManager = Shadows.shadowOf(alarmManager)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    private fun timedEvent(
        id: String,
        title: String,
        start: Instant,
        durationMinutes: Int = 60,
        reminders: List<Int> = listOf(10),
        rule: RecurrenceRule? = null,
    ): CalendarEvent {
        val startZdt = start.atZone(zone)
        val endZdt = startZdt.plusMinutes(durationMinutes.toLong())
        return CalendarEvent(
            id = id,
            calendarId = "cal-1",
            title = title,
            allDay = false,
            startEpochMillis = start.toEpochMilli(),
            endEpochMillis = endZdt.toInstant().toEpochMilli(),
            startDateIso = startZdt.toLocalDate().toString(),
            endDateIso = endZdt.toLocalDate().toString(),
            startLocalTimeIso = "%02d:%02d".format(startZdt.hour, startZdt.minute),
            durationMinutes = durationMinutes,
            zoneId = zone.id,
            recurrenceRule = rule,
            reminders = reminders.map(::ReminderSpec),
        )
    }

    @Test
    fun schedulesEarliestTriggerAcrossEventsAndChainsAfterDispatch() {
        val posted = mutableListOf<String>()
        val scheduler = ReminderScheduler(context) { title, _, _ ->
            posted += title
            true
        }
        val now = Instant.parse("2026-12-07T14:00:00Z")
        val firstStart = Instant.parse("2026-12-07T14:30:00Z") // trigger 14:20
        val sameStart = Instant.parse("2026-12-07T14:30:00Z")  // trigger 14:20
        val laterStart = Instant.parse("2026-12-07T16:00:00Z") // trigger 15:50
        val events = listOf(
            timedEvent("evt-late", "Later", laterStart, reminders = listOf(10)),
            timedEvent("evt-a", "First A", firstStart, reminders = listOf(10)),
            timedEvent("evt-b", "First B", sameStart, reminders = listOf(10)),
        )

        scheduler.scheduleNext(events, now = now, zone = zone)

        val armed = shadowAlarmManager.nextScheduledAlarm
        assertNotNull(armed)
        assertEquals(Instant.parse("2026-12-07T14:20:00Z").toEpochMilli(), armed!!.triggerAtTime)
        assertTrue(armed.allowWhileIdle)

        val dispatched = scheduler.dispatchDueAndScheduleNext(
            events = events,
            scheduledTriggerMillis = Instant.parse("2026-12-07T14:20:00Z").toEpochMilli(),
            now = Instant.parse("2026-12-07T14:20:01Z"),
            zone = zone,
        )
        assertEquals(2, dispatched)
        assertEquals(listOf("First A", "First B"), posted)

        // Repeated dispatch for the same window does not duplicate notifications.
        val duplicateDispatch = scheduler.dispatchDueAndScheduleNext(
            events = events,
            scheduledTriggerMillis = Instant.parse("2026-12-07T14:20:00Z").toEpochMilli(),
            now = Instant.parse("2026-12-07T14:20:05Z"),
            zone = zone,
        )
        assertEquals(0, duplicateDispatch)
        assertEquals(listOf("First A", "First B"), posted)

        // Next alarm is chained to the 15:50 trigger.
        val chained = shadowAlarmManager.nextScheduledAlarm
        assertNotNull(chained)
        assertEquals(Instant.parse("2026-12-07T15:50:00Z").toEpochMilli(), chained!!.triggerAtTime)
    }

    @Test
    fun cancelsAlarmWhenNoUpcomingRemindersRemain() {
        val scheduler = ReminderScheduler(context) { _, _, _ -> true }
        val now = Instant.parse("2026-12-07T14:00:00Z")
        val event = timedEvent("evt-1", "Soon", Instant.parse("2026-12-07T15:00:00Z"), reminders = listOf(15))

        scheduler.scheduleNext(listOf(event), now = now, zone = zone)
        assertNotNull(shadowAlarmManager.nextScheduledAlarm)

        scheduler.scheduleNext(emptyList(), now = now, zone = zone)
        assertNull(shadowAlarmManager.nextScheduledAlarm)
    }

    @Test
    fun schedulesDistantYearlyRecurringReminderBeyondThirtyDays() {
        val scheduler = ReminderScheduler(context) { _, _, _ -> true }
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val birthday = timedEvent(
            id = "evt-yearly",
            title = "Birthday",
            start = ZonedDateTime.of(2025, 8, 15, 9, 0, 0, 0, zone).toInstant(),
            reminders = listOf(0),
            rule = RecurrenceRule(RecurrenceFrequency.YEARLY),
        )

        scheduler.scheduleNext(listOf(birthday), now = now, zone = zone)

        val armed = shadowAlarmManager.nextScheduledAlarm
        assertNotNull(armed)
        assertEquals(ZonedDateTime.of(2026, 8, 15, 9, 0, 0, 0, zone).toInstant().toEpochMilli(), armed!!.triggerAtTime)
    }

    @Test
    fun deliversMissedOngoingReminderOnRecoveryWithoutFiringEndedEvents() {
        val posted = mutableListOf<String>()
        val scheduler = ReminderScheduler(context) { title, _, _ ->
            posted += title
            true
        }
        val ongoing = timedEvent(
            id = "evt-ongoing",
            title = "Ongoing Meeting",
            start = Instant.parse("2026-12-07T14:30:00Z"),
            durationMinutes = 60,
            reminders = listOf(15), // trigger 14:15, ends 15:30
        )
        val ended = timedEvent(
            id = "evt-ended",
            title = "Ended Call",
            start = Instant.parse("2026-12-07T14:15:00Z"),
            durationMinutes = 10,
            reminders = listOf(0), // trigger 14:15, ends 14:25
        )

        scheduler.scheduleNext(listOf(ongoing, ended), now = Instant.parse("2026-12-07T14:00:00Z"), zone = zone)
        scheduler.scheduleNext(
            events = listOf(ongoing, ended),
            now = Instant.parse("2026-12-07T14:40:00Z"),
            zone = zone,
            deliverMissedOngoing = true,
        )

        assertEquals(listOf("Ongoing Meeting"), posted)
    }

    @Test
    fun fallsBackToInexactAllowWhileIdleWhenExactAlarmsDisallowed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val scheduler = ReminderScheduler(context) { _, _, _ -> true }
        val now = Instant.parse("2026-12-07T14:00:00Z")
        val event = timedEvent("evt-1", "Call", Instant.parse("2026-12-07T15:00:00Z"), reminders = listOf(10))

        scheduler.scheduleNext(listOf(event), now = now, zone = zone)

        val armed = shadowAlarmManager.nextScheduledAlarm
        assertNotNull(armed)
        assertEquals(Instant.parse("2026-12-07T14:50:00Z").toEpochMilli(), armed!!.triggerAtTime)
        assertTrue(armed.allowWhileIdle)
    }

    @Test
    fun deniedNotificationDoesNotMarkReminderDeliveredOrSpinAlarm() {
        var allowNotify = false
        val posted = mutableListOf<String>()
        val scheduler = ReminderScheduler(context) { title, _, _ ->
            if (allowNotify) {
                posted += title
                true
            } else {
                false
            }
        }
        val first = timedEvent("evt-1", "First", Instant.parse("2026-12-07T14:30:00Z"), reminders = listOf(10))
        val second = timedEvent("evt-2", "Second", Instant.parse("2026-12-07T15:30:00Z"), reminders = listOf(10))
        val trigger = Instant.parse("2026-12-07T14:20:00Z")

        val skippedCount = scheduler.dispatchDueAndScheduleNext(
            events = listOf(first, second),
            scheduledTriggerMillis = trigger.toEpochMilli(),
            now = trigger,
            zone = zone,
        )
        assertEquals(0, skippedCount)
        assertTrue(posted.isEmpty())
        // Should arm the later reminder rather than spinning on the skipped trigger.
        assertEquals(Instant.parse("2026-12-07T15:20:00Z").toEpochMilli(), shadowAlarmManager.nextScheduledAlarm!!.triggerAtTime)

        // Once permission is granted shortly after, the reminder was not falsely marked delivered.
        allowNotify = true
        val dispatched = scheduler.dispatchDueAndScheduleNext(
            events = listOf(first, second),
            scheduledTriggerMillis = trigger.toEpochMilli(),
            now = trigger.plusSeconds(30),
            zone = zone,
        )
        assertEquals(1, dispatched)
        assertEquals(listOf("First"), posted)
    }
}
