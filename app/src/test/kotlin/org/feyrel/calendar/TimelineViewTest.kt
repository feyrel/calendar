package org.feyrel.calendar

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimelineMode
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.theme.buildUnifiedColorScheme
import org.feyrel.calendar.ui.views.TimeGridCalendarView
import org.feyrel.calendar.ui.views.TimelineLayout
import org.feyrel.calendar.ui.views.TimelineSlot
import org.feyrel.calendar.ui.views.freeTimelineSlot
import org.feyrel.calendar.ui.views.timelineBlockStyle
import org.feyrel.calendar.ui.views.WeekCalendarView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TimelineViewTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun weekTitle_highlightsOnlyWeekendDayNumbers_andDayTitleUsesPlainText() {
        val saturday = LocalDate.of(2026, 12, 12)
        val accent = buildUnifiedColorScheme(isDark = true).primary
        val showWeek = mutableStateOf(false)
        val weekStart = mutableStateOf(DayOfWeek.SUNDAY)
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                TimeGridCalendarView(
                    dayCount = if (showWeek.value) 7 else 1,
                    today = saturday,
                    selectedDate = saturday,
                    weekStartDay = weekStart.value,
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onCreateAtSlot = { _, _ -> },
                    onSelectOccurrence = {},
                )
            }
        }

        fun highlightedNumbers(title: String): List<String> {
            val label = composeRule.onNodeWithText(title).fetchSemanticsNode().config[SemanticsProperties.Text].single()
            return label.spanStyles.map { span ->
                assertEquals(accent, span.item.color)
                label.text.substring(span.start, span.end)
            }
        }

        assertEquals(emptyList<String>(), highlightedNumbers("Saturday, 12 December 2026"))
        composeRule.runOnIdle { showWeek.value = true }
        assertEquals(listOf("6", "12"), highlightedNumbers("6 Dec – 12 Dec 2026"))
        composeRule.runOnIdle { weekStart.value = DayOfWeek.MONDAY }
        assertEquals(listOf("13"), highlightedNumbers("7 Dec – 13 Dec 2026"))
    }

    @Test
    fun timelineLayout_placesOverlappingEventsInDistinctColumns_andSplitsAcrossMidnight() {
        val zone = ZoneId.of("UTC")
        val day1 = LocalDate.of(2026, 12, 7)
        val day2 = LocalDate.of(2026, 12, 8)

        fun timed(id: String, title: String, startH: Int, durMin: Int, d: LocalDate = day1): CalendarEvent {
            val s = ZonedDateTime.of(d.year, d.monthValue, d.dayOfMonth, startH, 0, 0, 0, zone)
            val e = s.plusMinutes(durMin.toLong())
            return CalendarEvent(
                id = id,
                calendarId = "c1",
                title = title,
                allDay = false,
                startEpochMillis = s.toInstant().toEpochMilli(),
                endEpochMillis = e.toInstant().toEpochMilli(),
                startDateIso = s.toLocalDate().toString(),
                endDateIso = e.toLocalDate().toString(),
                startLocalTimeIso = "%02d:00".format(startH),
                durationMinutes = durMin,
                zoneId = "UTC",
            )
        }

        val overlapA = timed("a", "Design Review", 9, 90)
        val overlapB = timed("b", "1:1 Sync", 9, 60)
        val midnight = timed("m", "Night Deploy", 23, 120) // 23:00 day1 -> 01:00 day2
        val allDay = CalendarEvent(
            id = "ad",
            calendarId = "c1",
            title = "Release Day",
            allDay = true,
            startEpochMillis = day1.atStartOfDay(zone).toInstant().toEpochMilli(),
            endEpochMillis = day2.atStartOfDay(zone).toInstant().toEpochMilli(),
            startDateIso = day1.toString(),
            endDateIso = day1.toString(),
            zoneId = "UTC",
        )

        val occs = RecurrenceEngine.expandEvents(listOf(overlapA, overlapB, midnight, allDay), day1, day2, zone)
        val (allDays, timedMap) = TimelineLayout.splitAllDayAndTimed(occs, listOf(day1, day2), zone)

        assertEquals(1, allDays[day1]?.size)
        val day1Blocks = timedMap[day1].orEmpty()
        assertEquals(3, day1Blocks.size)
        val aBlock = day1Blocks.first { it.occurrence.event.id == "a" }
        val bBlock = day1Blocks.first { it.occurrence.event.id == "b" }
        assertEquals(2, aBlock.totalColumns)
        assertEquals(2, bBlock.totalColumns)
        assertEquals(1, kotlin.math.abs(aBlock.column - bBlock.column))

        // Midnight event clipped to 23:00..24:00 on day1 and 00:00..01:00 on day2
        val mDay1 = day1Blocks.first { it.occurrence.event.id == "m" }
        assertEquals(23 * 60, mDay1.startMinute)
        assertEquals(24 * 60, mDay1.endMinute)
        val mDay2 = timedMap[day2]!!.single()
        assertEquals(0, mDay2.startMinute)
        assertEquals(60, mDay2.endMinute)
    }

    @Test
    fun weeklyTimeGrid_previewsFreeSlotAndCreatesOnlyOnSecondTap() {
        val zone = ZoneId.of("UTC")
        val mon = LocalDate.of(2026, 12, 7)
        val start = ZonedDateTime.of(2026, 12, 7, 9, 0, 0, 0, zone)
        val evt = CalendarEvent(
            id = "e1",
            calendarId = "c1",
            title = "Architecture Sync",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = mon.toString(),
            endDateIso = mon.toString(),
            startLocalTimeIso = "09:00",
            durationMinutes = 60,
            zoneId = "UTC",
        )
        var tappedDate: LocalDate? = null
        var tappedSlot: TimelineSlot? = null
        var clickedTitle: String? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                TimeGridCalendarView(
                    dayCount = 7,
                    today = mon,
                    selectedDate = mon,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = listOf(evt),
                    calendarsById = mapOf("c1" to CalendarAccount("c1", "Work", 0xFF7AA2F7)),
                    onSelectDate = {},
                    onCreateAtSlot = { d, slot -> tappedDate = d; tappedSlot = slot },
                    onSelectOccurrence = { clickedTitle = it.title },
                    now = start.plusHours(1).toInstant(),
                    nowTime = LocalTime.of(10, 30),
                    zone = zone,
                )
            }
        }

        composeRule.onNodeWithText("Architecture Sync")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Past event"))
            .performClick()
        assertEquals("Architecture Sync", clickedTitle)

        val column = composeRule.onNodeWithContentDescription(
            "Timeline column 8 Dec, 0 timed events. Tap a free time slot to preview it.",
        )
        column.performTouchInput { click(Offset(centerX, 100f)) }
        composeRule.onNode(hasContentDescription("Selected time slot", substring = true) and hasClickAction())
            .assertIsDisplayed()
        assertEquals(null, tappedSlot)

        column.performTouchInput { click(Offset(centerX, 100f)) }
        assertEquals(LocalDate.of(2026, 12, 8), tappedDate)
        assertEquals(0, tappedSlot?.startTime?.minute)
        assertEquals(60, tappedSlot?.durationMinutes)

        val onMonday = TimelineLayout.splitAllDayAndTimed(
            RecurrenceEngine.expandEvents(listOf(evt.copy(
                startEpochMillis = start.withHour(12).withMinute(30).toInstant().toEpochMilli(),
                endEpochMillis = start.withHour(14).withMinute(15).toInstant().toEpochMilli(),
                startLocalTimeIso = "12:30",
                durationMinutes = 105,
            )), mon, mon, zone),
            listOf(mon),
            zone,
        ).second.getValue(mon)
        assertEquals(TimelineSlot(mon, 14 * 60 + 15, 15 * 60), freeTimelineSlot(mon, 14 * 60 + 30, onMonday))
        assertEquals(TimelineSlot(mon, 12 * 60, 12 * 60 + 30), freeTimelineSlot(mon, 12 * 60 + 20, onMonday))
        assertEquals(null, freeTimelineSlot(mon, 14 * 60, onMonday))
    }

    @Test
    fun dayAndWeekPageByTheirCalendarIntervals() {
        val monday = LocalDate.of(2026, 12, 7)
        val selected = mutableStateOf(monday)
        val dayCount = mutableStateOf(1)
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                TimeGridCalendarView(
                    dayCount = dayCount.value,
                    today = monday,
                    selectedDate = selected.value,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = { selected.value = it },
                    onCreateAtSlot = { _, _ -> },
                    onSelectOccurrence = {},
                )
            }
        }

        composeRule.onNodeWithText("Monday, 7 December 2026").assertIsDisplayed()
        composeRule.onNodeWithText("Mon").assertDoesNotExist()
        composeRule.onNodeWithTag("time_grid_pager").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Tuesday, 8 December 2026").assertIsDisplayed()
        composeRule.onNodeWithTag("time_grid_pager").performTouchInput { swipeRight() }
        composeRule.onNodeWithText("Monday, 7 December 2026").assertIsDisplayed()

        composeRule.runOnIdle { dayCount.value = 3 }
        composeRule.onNodeWithText("7 Dec – 9 Dec 2026").assertIsDisplayed()
        composeRule.onNodeWithTag("time_grid_pager").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("14 Dec – 16 Dec 2026").assertIsDisplayed()
        assertEquals(monday.plusWeeks(1), selected.value)
    }

    @Test
    fun timelinePinchReachesQuarterHoursAndFitsTheWholeDay() {
        val today = LocalDate.of(2026, 12, 7)
        composeRule.setContent {
            TimeGridCalendarView(
                dayCount = 1,
                today = today,
                selectedDate = today,
                weekStartDay = DayOfWeek.MONDAY,
                events = emptyList(),
                calendarsById = emptyMap(),
                onSelectDate = {},
                onCreateAtSlot = { _, _ -> },
                onSelectOccurrence = {},
            )
        }

        // The viewport is composed after the background event projection finishes.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("timeline_viewport").fetchSemanticsNodes().size == 1
        }
        val viewport = composeRule.onNodeWithTag("timeline_viewport")
        viewport.performTouchInput {
            val near = height * 0.06f
            val far = height * 0.40f
            pinch(
                start0 = center - Offset(0f, near),
                end0 = center - Offset(0f, far),
                start1 = center + Offset(0f, near),
                end1 = center + Offset(0f, far),
            )
        }
        composeRule.onNodeWithText("12:15").assertExists()
        composeRule.onNodeWithText("12:05").assertDoesNotExist()

        viewport.performTouchInput {
            val near = height * 0.025f
            val far = height * 0.40f
            pinch(
                start0 = center - Offset(0f, far),
                end0 = center - Offset(0f, near),
                start1 = center + Offset(0f, far),
                end1 = center + Offset(0f, near),
            )
        }
        composeRule.onNodeWithText("00:00").assertIsDisplayed()
        composeRule.onNodeWithText("18:00").assertIsDisplayed()
        composeRule.onNodeWithText("12:15").assertDoesNotExist()
    }

    @Test
    fun threeDayTimelineMode_switchesBetweenSevenAndThreeDays_andPersistsPreference() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        assertEquals(TimelineMode.SEVEN_DAY, store.settings.value.timelineMode)

        val modeState = mutableStateOf(TimelineMode.SEVEN_DAY)
        val anchor = LocalDate.of(2026, 12, 7) // Monday

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                WeekCalendarView(
                    timelineMode = modeState.value,
                    today = anchor,
                    selectedDate = anchor,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onSelectTimelineMode = {
                        modeState.value = it
                        store.setTimelineMode(it)
                    },
                    onCreateAtSlot = { _, _ -> },
                    onSelectOccurrence = {},
                )
            }
        }

        // In 7-day mode, Dec 13 (Sunday) is visible
        composeRule.onNodeWithText("7 Dec – 13 Dec 2026").assertIsDisplayed()

        // Switch via bottom-reachable 3D selector
        composeRule.onNodeWithContentDescription("3-day timeline").performClick()
        composeRule.onNodeWithText("7 Dec – 9 Dec 2026").assertIsDisplayed()

        // Preference persisted across AppSettingsStore reload
        val reloaded = AppSettingsStore(context)
        assertEquals(TimelineMode.THREE_DAY, reloaded.settings.value.timelineMode)
    }

    @Test
    fun timelineBlockStyle_scalesTitleAndHidesTimeAsHeightShrinks() {
        // Tall 1h block in Day view: full size title, 2 lines, time visible, top-aligned
        val tallDay = timelineBlockStyle(heightDp = 56f, dayCount = 1, fontScale = 1f)
        assertTrue(tallDay.showTitle)
        assertTrue(tallDay.showTime)
        assertEquals(12f, tallDay.titleFontSizeSp, 0.01f)
        assertEquals(2, tallDay.titleMaxLines)
        assertFalse(tallDay.centerVertically)
        assertEquals(2f, tallDay.verticalPaddingDp, 0.01f)

        // 30-min block at default zoom (28dp): time hidden, full title size, centered
        val halfHourDay = timelineBlockStyle(heightDp = 28f, dayCount = 1, fontScale = 1f)
        assertTrue(halfHourDay.showTitle)
        assertFalse(halfHourDay.showTime)
        assertEquals(12f, halfHourDay.titleFontSizeSp, 0.01f)
        assertEquals(1, halfHourDay.titleMaxLines)
        assertTrue(halfHourDay.centerVertically)

        // 15-min block at default zoom (14dp): padding collapses, Day title shrinks smoothly to fit
        val quarterHourDay = timelineBlockStyle(heightDp = 14f, dayCount = 1, fontScale = 1f)
        assertTrue(quarterHourDay.showTitle)
        assertFalse(quarterHourDay.showTime)
        assertEquals(0f, quarterHourDay.verticalPaddingDp, 0.01f)
        assertTrue(quarterHourDay.titleFontSizeSp in 10f..11.5f)
        assertTrue(quarterHourDay.titleLineHeightSp <= 14f - quarterHourDay.borderWidthDp * 2f + 0.01f)

        // 15-min block in Week view (14dp): full 10sp title fits once padding collapses
        val quarterHourWeek = timelineBlockStyle(heightDp = 14f, dayCount = 7, fontScale = 1f)
        assertTrue(quarterHourWeek.showTitle)
        assertFalse(quarterHourWeek.showTime)
        assertEquals(10f, quarterHourWeek.titleFontSizeSp, 0.01f)

        // 10-min block at default zoom (9.3dp): shrunk title stays visible
        val tenMinDay = timelineBlockStyle(heightDp = 9.3f, dayCount = 1, fontScale = 1f)
        assertTrue(tenMinDay.showTitle)
        assertFalse(tenMinDay.showTime)
        assertTrue(tenMinDay.titleFontSizeSp in 6.5f..8f)

        // Ultra-short sliver (< 8.5dp): hide text rather than clipping illegible fragments
        val sliver = timelineBlockStyle(heightDp = 6f, dayCount = 7, fontScale = 1f)
        assertFalse(sliver.showTitle)
        assertFalse(sliver.showTime)

        // High accessibility fontScale: rendered line height still stays within available height
        val scaledCompact = timelineBlockStyle(heightDp = 14f, dayCount = 1, fontScale = 1.3f)
        assertTrue(scaledCompact.showTitle)
        val renderedLineDp = scaledCompact.titleLineHeightSp * 1.3f
        assertTrue(renderedLineDp <= 14f - scaledCompact.borderWidthDp * 2f + 0.01f)
    }

    @Test
    fun shortAndZoomedOutEvents_keepTitlesVisibleAndHideTimeWhenTight() {
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 7)

        fun timed(id: String, title: String, startH: Int, startM: Int, durMin: Int): CalendarEvent {
            val s = ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, startH, startM, 0, 0, zone)
            val e = s.plusMinutes(durMin.toLong())
            return CalendarEvent(
                id = id,
                calendarId = "c1",
                title = title,
                allDay = false,
                startEpochMillis = s.toInstant().toEpochMilli(),
                endEpochMillis = e.toInstant().toEpochMilli(),
                startDateIso = day.toString(),
                endDateIso = day.toString(),
                startLocalTimeIso = "%02d:%02d".format(startH, startM),
                durationMinutes = durMin,
                zoneId = "UTC",
            )
        }

        val events = listOf(
            timed("e15", "Quick Standup", 9, 0, 15),
            timed("e30", "Design Check", 10, 0, 30),
            timed("e45", "Deep Work", 11, 0, 45),
        )

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                TimeGridCalendarView(
                    dayCount = 1,
                    today = day,
                    selectedDate = day,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = events,
                    calendarsById = mapOf("c1" to CalendarAccount("c1", "Work", 0xFF7AA2F7)),
                    onSelectDate = {},
                    onCreateAtSlot = { _, _ -> },
                    onSelectOccurrence = {},
                    now = day.atStartOfDay(zone).toInstant(),
                    nowTime = LocalTime.of(8, 0),
                    zone = zone,
                )
            }
        }

        // At default zoom (56dp/hr): 15-min and 30-min titles are visible without time text; 45-min shows both
        composeRule.waitUntil {
            composeRule.onAllNodesWithText("Quick Standup").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Quick Standup").assertIsDisplayed()
        composeRule.onNodeWithText("09:00–09:15").assertDoesNotExist()
        composeRule.onNodeWithText("Design Check").assertIsDisplayed()
        composeRule.onNodeWithText("10:00–10:30").assertDoesNotExist()
        composeRule.onNodeWithText("Deep Work").assertIsDisplayed()
        composeRule.onNodeWithText("11:00–11:45").assertIsDisplayed()

        // Pinch out all the way to fit the full day
        composeRule.onNodeWithTag("timeline_viewport").performTouchInput {
            val near = height * 0.025f
            val far = height * 0.40f
            pinch(
                start0 = center - Offset(0f, far),
                end0 = center - Offset(0f, near),
                start1 = center + Offset(0f, far),
                end1 = center + Offset(0f, near),
            )
        }

        // At full-day fit (~32dp/hr): 45-min hides time text while 45-min & 30-min titles stay visible
        composeRule.onNodeWithText("Deep Work").assertIsDisplayed()
        composeRule.onNodeWithText("11:00–11:45").assertDoesNotExist()
        composeRule.onNodeWithText("Design Check").assertIsDisplayed()
        // Even if ultra-short 15-min event hides visual text at extreme zoom-out, its accessible node stays present
        composeRule.onNode(hasContentDescription("Quick Standup", substring = true)).assertExists()
    }
}
