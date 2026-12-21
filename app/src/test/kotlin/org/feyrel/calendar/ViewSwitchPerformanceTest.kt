package org.feyrel.calendar

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimelineMode
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.ui.CalendarViewMode
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.views.ActiveViewSlot
import org.feyrel.calendar.ui.views.EventProjectionCache
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.feyrel.calendar.ui.views.WeekCalendarView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ViewSwitchPerformanceTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun inactiveDestinationWarmsOnceAndSurvivesRepeatedSwitches() {
        val active = mutableStateOf(false)
        var mounts = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ActiveViewSlot(active = active.value, warmAfterMillis = 500) {
                remember { ++mounts }
                Box(Modifier.fillMaxSize())
            }
        }
        composeRule.mainClock.advanceTimeBy(100)
        assertEquals(0, mounts)
        composeRule.mainClock.advanceTimeBy(600)
        assertEquals(1, mounts)
        repeat(4) {
            active.value = !active.value
            composeRule.mainClock.advanceTimeBy(50)
            assertEquals(1, mounts)
        }
        composeRule.mainClock.autoAdvance = true
    }

    private fun syntheticDataset(count: Int = 200): Pair<Map<String, CalendarAccount>, List<CalendarEvent>> {
        val zone = ZoneId.of("Europe/Berlin")
        val cals = listOf(
            CalendarAccount("c1", "General", 0xFF7AA2F7, isDefault = true),
            CalendarAccount("c2", "Work", 0xFF9ECE6A),
            CalendarAccount("c3", "Study", 0xFFBB9AF7),
        )
        val anchor = LocalDate.of(2026, 12, 2)
        val events = mutableListOf<CalendarEvent>()
        for (i in 0 until count) {
            val calId = cals[i % cals.size].id
            val day = anchor.plusDays(((i % 60) - 10).toLong())
            when {
                i < 40 -> {
                    val hour = 8 + (i % 10)
                    val s = ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, hour, 0, 0, 0, zone)
                    events += CalendarEvent(
                        id = "rec-$i",
                        calendarId = calId,
                        title = "Recurring #$i",
                        allDay = false,
                        startEpochMillis = s.toInstant().toEpochMilli(),
                        endEpochMillis = s.plusMinutes(45).toInstant().toEpochMilli(),
                        startDateIso = day.toString(),
                        endDateIso = day.toString(),
                        startLocalTimeIso = "%02d:00".format(hour),
                        durationMinutes = 45,
                        zoneId = zone.id,
                        recurrenceRule = if (i % 2 == 0) {
                            RecurrenceRule(RecurrenceFrequency.WEEKLY, byDays = setOf("MO", "WE", "FR"))
                        } else {
                            RecurrenceRule(RecurrenceFrequency.DAILY, interval = 3)
                        },
                    )
                }
                i < 60 -> {
                    events += CalendarEvent(
                        id = "all-$i",
                        calendarId = calId,
                        title = "Multi-day #$i",
                        allDay = true,
                        startEpochMillis = day.atStartOfDay(zone).toInstant().toEpochMilli(),
                        endEpochMillis = day.plusDays(3).atStartOfDay(zone).toInstant().toEpochMilli(),
                        startDateIso = day.toString(),
                        endDateIso = day.plusDays(2).toString(),
                        zoneId = zone.id,
                    )
                }
                else -> {
                    val hour = 9 + (i % 9)
                    val s = ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, hour, (i % 2) * 30, 0, 0, zone)
                    events += CalendarEvent(
                        id = "evt-$i",
                        calendarId = calId,
                        title = "Timed Event #$i",
                        allDay = false,
                        startEpochMillis = s.toInstant().toEpochMilli(),
                        endEpochMillis = s.plusHours(1).toInstant().toEpochMilli(),
                        startDateIso = day.toString(),
                        endDateIso = day.toString(),
                        startLocalTimeIso = "%02d:%02d".format(hour, (i % 2) * 30),
                        durationMinutes = 60,
                        zoneId = zone.id,
                    )
                }
            }
        }
        return cals.associateBy { it.id } to events
    }

    private fun countSemanticsNodes(): Int {
        var count = 0
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            count++
            node.children.forEach(::walk)
        }
        walk(composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return count
    }

    private fun benchmarkSwitches(label: String, calendars: Map<String, CalendarAccount>, events: List<CalendarEvent>) {
        val mode = mutableStateOf(CalendarViewMode.MONTH)
        val selected = mutableStateOf(LocalDate.of(2026, 12, 2))
        val today = LocalDate.of(2026, 12, 2)
        val now = today.atStartOfDay(ZoneId.of("Europe/Berlin")).toInstant()

        composeRule.setContent {
            val monthScroll = androidx.compose.foundation.lazy.rememberLazyListState()
            val weekScroll = androidx.compose.foundation.rememberScrollState(initial = 0)
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ActiveViewSlot(active = mode.value == CalendarViewMode.MONTH) {
                        MonthCalendarView(
                            today = today,
                            now = now,
                            selectedDate = selected.value,
                            weekStartDay = DayOfWeek.MONDAY,
                            events = events,
                            calendarsById = calendars,
                            onSelectDate = { selected.value = it },
                            onLongPressDate = {},
                            onSelectOccurrence = {},
                            agendaListState = monthScroll,
                        )
                    }
                    ActiveViewSlot(active = mode.value == CalendarViewMode.WEEK) {
                        WeekCalendarView(
                            timelineMode = TimelineMode.SEVEN_DAY,
                            today = today,
                            now = now,
                            selectedDate = selected.value,
                            weekStartDay = DayOfWeek.MONDAY,
                            events = events,
                            calendarsById = calendars,
                            onSelectDate = { selected.value = it },
                            onSelectTimelineMode = {},
                            onCreateAtSlot = { _, _ -> },
                            onSelectOccurrence = {},
                            scrollState = weekScroll,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Warm-up switch
        mode.value = CalendarViewMode.WEEK
        composeRule.waitForIdle()
        val weekNodes = countSemanticsNodes()
        mode.value = CalendarViewMode.MONTH
        composeRule.waitForIdle()
        val monthNodes = countSemanticsNodes()

        val toWeekMs = mutableListOf<Double>()
        val toMonthMs = mutableListOf<Double>()

        repeat(8) {
            val wNs = measureNanoTime {
                mode.value = CalendarViewMode.WEEK
                composeRule.waitForIdle()
            }
            toWeekMs += wNs / 1_000_000.0

            val mNs = measureNanoTime {
                mode.value = CalendarViewMode.MONTH
                composeRule.waitForIdle()
            }
            toMonthMs += mNs / 1_000_000.0
        }

        fun stats(xs: List<Double>): String {
            val s = xs.sorted()
            val mean = s.average()
            val med = s[s.size / 2]
            val p95 = s[(s.size * 0.95).toInt().coerceAtMost(s.lastIndex)]
            return "mean=%.1fms median=%.1fms p95=%.1fms max=%.1fms".format(mean, med, p95, s.last())
        }

        println("PERF_BENCH[$label] monthNodes=$monthNodes weekNodes=$weekNodes | M->W: ${stats(toWeekMs)} | W->M: ${stats(toMonthMs)}")
        assertTrue(toWeekMs.isNotEmpty())
    }

    @Test
    fun benchmark_emptyCalendar_monthWeekSwitching() {
        benchmarkSwitches("EMPTY", emptyMap(), emptyList())
    }

    @Test
    fun benchmark_populated200Events_monthWeekSwitching() {
        val (cals, evts) = syntheticDataset(200)
        benchmarkSwitches("POPULATED_200", cals, evts)
    }

    @Test
    fun projectionCache_invalidatesImmediatelyOnEventEdit() {
        EventProjectionCache.clear()
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 2)
        val s = ZonedDateTime.of(2026, 12, 2, 10, 0, 0, 0, zone)
        val original = CalendarEvent(
            id = "e-cache",
            calendarId = "c1",
            title = "Before Edit",
            allDay = false,
            startEpochMillis = s.toInstant().toEpochMilli(),
            endEpochMillis = s.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = day.toString(),
            endDateIso = day.toString(),
            startLocalTimeIso = "10:00",
            durationMinutes = 60,
            zoneId = "UTC",
        )
        val first = EventProjectionCache.getOrComputeDayIndex(listOf(original), day, day.plusDays(6), zone)
        assertEquals("Before Edit", first.byDay[day]?.single()?.title)

        val edited = original.copy(title = "After Edit", updatedAtUtc = 999L)
        val second = EventProjectionCache.getOrComputeDayIndex(listOf(edited), day, day.plusDays(6), zone)
        assertEquals("After Edit", second.byDay[day]?.single()?.title)
    }
}
