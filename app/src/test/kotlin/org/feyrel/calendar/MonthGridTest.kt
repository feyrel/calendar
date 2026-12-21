package org.feyrel.calendar

import android.os.Looper
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.flowOf
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.views.CompactAgendaRow
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.feyrel.calendar.ui.views.MonthGridSize
import org.feyrel.calendar.ui.views.MonthGridLayout
import org.feyrel.calendar.ui.views.NEIGHBOR_WARMUP_DELAY_MS
import org.feyrel.calendar.ui.views.buildContinuousAgendaSections
import org.feyrel.calendar.ui.views.computeContinuousAgendaWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class MonthGridTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun agendaCard_showsTimeLocationAndShortRemindersOnOneLine() {
        val today = LocalDate.of(2026, 12, 2)
        val zone = ZoneId.of("UTC")
        val start = today.atTime(10, 0).atZone(zone)
        val event = CalendarEvent(
            id = "call",
            calendarId = "personal",
            title = "Call",
            location = "Discord, travel planning and project discussion room",
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
            startDateIso = today.toString(),
            endDateIso = today.toString(),
            zoneId = zone.id,
            reminders = listOf(ReminderSpec(60), ReminderSpec(5)),
        )
        val occurrence = RecurrenceEngine.expandEvents(listOf(event), today, today, zone).single()
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CompactAgendaRow(occurrence, calendar = null, onClick = {})
            }
        }

        val time = composeRule.onNodeWithText("10:00–11:00").assertIsDisplayed()
        val location = composeRule.onNodeWithText(event.location).assertIsDisplayed()
        val reminders = composeRule.onNodeWithText("5m, 1h").assertIsDisplayed()
        assertEquals(time.getUnclippedBoundsInRoot().top, location.getUnclippedBoundsInRoot().top)
        assertEquals(time.getUnclippedBoundsInRoot().top, reminders.getUnclippedBoundsInRoot().top)
    }

    @Test
    fun adaptiveWeekCount_handlesFourFiveAndSixWeekMonths_forMondayAndSundayStarts() {
        // Feb 2027 starts Monday, 28 days -> exactly 4 weeks with Monday start, 5 weeks with Sunday start
        val feb2027Mon = MonthGridLayout.compute(YearMonth.of(2027, 2), DayOfWeek.MONDAY)
        assertEquals(4, feb2027Mon.weekCount)
        assertEquals(LocalDate.of(2027, 2, 1), feb2027Mon.gridStart)
        assertEquals(LocalDate.of(2027, 2, 28), feb2027Mon.gridEnd)

        val feb2027Sun = MonthGridLayout.compute(YearMonth.of(2027, 2), DayOfWeek.SUNDAY)
        assertEquals(5, feb2027Sun.weekCount)
        assertEquals(LocalDate.of(2027, 1, 31), feb2027Sun.gridStart)

        // Dec 2026 starts Tuesday, 31 days -> 5 weeks with Monday or Sunday start
        val dec2026Mon = MonthGridLayout.compute(YearMonth.of(2026, 12), DayOfWeek.MONDAY)
        assertEquals(5, dec2026Mon.weekCount)
        assertEquals(LocalDate.of(2026, 11, 30), dec2026Mon.gridStart)
        assertEquals(LocalDate.of(2027, 1, 3), dec2026Mon.gridEnd)

        // Aug 2026 starts Saturday, 31 days -> 6 weeks with Monday start, 6 weeks with Sunday start
        val aug2026Mon = MonthGridLayout.compute(YearMonth.of(2026, 8), DayOfWeek.MONDAY)
        assertEquals(6, aug2026Mon.weekCount)
        assertEquals(LocalDate.of(2026, 7, 27), aug2026Mon.gridStart)
        assertEquals(LocalDate.of(2026, 9, 6), aug2026Mon.gridEnd)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-xxhdpi", fontScale = 1.4f)
    fun monthCalendarView_rendersCompactHeaderAndAdaptiveGrid_onNarrowScreenWithLargeFont() {
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = LocalDate.of(2027, 2, 10),
                    selectedDate = LocalDate.of(2027, 2, 10),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
        composeRule.onNodeWithText("February 2027").assertIsDisplayed()
        composeRule.onNodeWithText("Mon").assertIsDisplayed()
        composeRule.onNodeWithText("28").assertIsDisplayed()
    }

    @Test
    fun monthCells_distinguishTodaySelectedBoth_andShowBoundedOverflowIndicators() {
        val zone = ZoneId.systemDefault()
        val cal1 = CalendarAccount("c1", "Work", 0xFF7AA2F7, visible = true)
        val cal2 = CalendarAccount("c2", "Health", 0xFF9ECE6A, visible = true)
        val day = LocalDate.of(2026, 12, 10)
        val today = LocalDate.of(2026, 12, 2)

        fun timed(id: String, calId: String, hour: Int): CalendarEvent {
            val s = ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, hour, 0, 0, 0, zone)
            return CalendarEvent(
                id = id,
                calendarId = calId,
                title = "Event $id",
                allDay = false,
                startEpochMillis = s.toInstant().toEpochMilli(),
                endEpochMillis = s.plusHours(1).toInstant().toEpochMilli(),
                startDateIso = day.toString(),
                endDateIso = day.toString(),
                startLocalTimeIso = "%02d:00".format(hour),
                durationMinutes = 60,
                zoneId = zone.id,
            )
        }

        val multiDay = CalendarEvent(
            id = "multi",
            calendarId = "c2",
            title = "Summit",
            allDay = true,
            startEpochMillis = day.atStartOfDay(zone).toInstant().toEpochMilli(),
            endEpochMillis = day.plusDays(3).atStartOfDay(zone).toInstant().toEpochMilli(),
            startDateIso = day.toString(),
            endDateIso = day.plusDays(2).toString(),
            zoneId = zone.id,
        )
        val recurring = timed("rec", "c1", 15).copy(
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, count = 2)
        )
        val eventsState = mutableStateOf(
            listOf(
                timed("e1", "c1", 9),
                timed("e2", "c1", 10),
                timed("e3", "c2", 11),
                multiDay,
                recurring,
            )
        )
        val selectedState = mutableStateOf(day)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = today,
                    selectedDate = selectedState.value,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = eventsState.value,
                    calendarsById = mapOf(cal1.id to cal1, cal2.id to cal2),
                    onSelectDate = { selectedState.value = it },
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }

        // 5 events on Dec 10 -> 3 indicators + "+2" overflow badge
        composeRule.onNodeWithText("+2").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, Selected, 5 events").assertIsDisplayed()
        // Dec 2 is Today (unselected)
        composeRule.onNodeWithContentDescription("Wednesday, 2 Dec, Today, no events").assertIsDisplayed()
        // Multi-day + recurring spill onto Dec 11 (2 events)
        composeRule.onNodeWithContentDescription("Friday, 11 Dec, 2 events").assertIsDisplayed()

        // Selecting Today produces distinct Today + Selected semantics
        selectedState.value = today
        composeRule.onNodeWithContentDescription("Wednesday, 2 Dec, Today, Selected, no events").assertIsDisplayed()

        // Deleting events updates indicators immediately
        eventsState.value = emptyList()
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, no events").assertIsDisplayed()
    }

    @Test
    fun continuousMonthAgenda_anchorsSelectedDate_skipsEmptyFutureDays_andBoundsInfiniteRecurrence() {
        val zone = ZoneId.of("UTC")
        val selected = LocalDate.of(2026, 12, 2)
        val futureDay = LocalDate.of(2026, 12, 8)
        val start = ZonedDateTime.of(2026, 12, 8, 10, 0, 0, 0, zone)

        val infiniteDaily = CalendarEvent(
            id = "inf-daily",
            calendarId = "c1",
            title = "Standup",
            allDay = false,
            startEpochMillis = start.toInstant().toEpochMilli(),
            endEpochMillis = start.plusMinutes(30).toInstant().toEpochMilli(),
            startDateIso = futureDay.toString(),
            endDateIso = futureDay.toString(),
            startLocalTimeIso = "10:00",
            durationMinutes = 30,
            zoneId = "UTC",
            recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY),
        )

        val sections = buildContinuousAgendaSections(
            events = listOf(infiniteDaily),
            startDate = selected,
            endDate = selected.plusDays(10), // bounded 10-day window (2..12 Dec)
            zone = zone,
        )

        // Selected empty date (Dec 2) is shown first; Dec 3..7 skipped; Dec 8..12 shown (5 days)
        assertEquals(6, sections.size)
        assertEquals(selected, sections.first().date)
        assertEquals(0, sections.first().occurrences.size)
        assertEquals(futureDay, sections[1].date)
        assertEquals(LocalDate.of(2026, 12, 12), sections.last().date)

        // UI renders empty selected day message AND upcoming event directly underneath
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = selected,
                    selectedDate = selected,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = listOf(infiniteDaily),
                    now = selected.atStartOfDay(zone).toInstant(),
                    calendarsById = mapOf("c1" to CalendarAccount("c1", "General", 0xFF7AA2F7)),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
        composeRule.onNodeWithText("No events scheduled").assertIsDisplayed()
        composeRule.onAllNodesWithText("Standup")[0].assertIsDisplayed()
    }

    @Test
    fun monthAgenda_filtersEndedOccurrencesAndUpdatesWhenAnEventEnds() {
        val today = LocalDate.of(2026, 12, 2)
        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)
        val zone = ZoneId.systemDefault()
        val callEnd = today.atTime(11, 0).atZone(zone).toInstant()
        val now = mutableStateOf(callEnd.minusSeconds(1))

        fun timed(title: String, hour: Int): CalendarEvent {
            val start = today.atTime(hour, 0).atZone(zone)
            return CalendarEvent(
                id = title, calendarId = "test", title = title, allDay = false,
                startDateIso = today.toString(), endDateIso = today.toString(), zoneId = zone.id,
                startEpochMillis = start.toInstant().toEpochMilli(),
                endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
                startLocalTimeIso = start.toLocalTime().toString(), durationMinutes = 60,
            )
        }

        val workshop = dailyAgendaEvent(yesterday).copy(
            id = "workshop", title = "Two-day workshop", endDateIso = today.toString(), recurrenceRule = null,
        )
        val events = listOf(
            workshop,
            workshop.copy(id = "past", title = "Past all-day event", endDateIso = yesterday.toString()),
            timed("Earlier appointment", 9),
            timed("Daily call", 10).copy(
                recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, untilDateIso = tomorrow.toString()),
            ),
            timed("Upcoming appointment", 15),
        )
        val loadedStarts = CopyOnWriteArrayList<LocalDate>()
        val loader = { supplied: List<CalendarEvent>, start: LocalDate, end: LocalDate, displayZone: ZoneId ->
            loadedStarts += start
            buildContinuousAgendaSections(supplied, start, end, displayZone)
        }
        composeRule.setContent {
            MonthCalendarView(
                today = today, selectedDate = yesterday, weekStartDay = DayOfWeek.MONDAY,
                now = now.value, events = events, calendarsById = emptyMap(),
                gridSize = MonthGridSize.WEEK_STRIP, agendaLoader = loader,
                showPastEvents = false,
                onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
            )
        }

        composeRule.waitUntil { composeRule.onAllNodesWithText("Upcoming appointment").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Tuesday, 1 Dec").assertIsDisplayed()
        composeRule.onNodeWithText("Past all-day event").assertDoesNotExist()
        composeRule.onNodeWithText("Earlier appointment").assertDoesNotExist()
        composeRule.onAllNodesWithText("Two-day workshop").assertCountEquals(1)
        composeRule.onAllNodesWithText("Daily call").assertCountEquals(2)

        composeRule.runOnIdle { now.value = callEnd }
        composeRule.onNodeWithText("Thursday, 3 Dec").assertIsDisplayed()
        composeRule.onAllNodesWithText("Daily call").assertCountEquals(1)
        composeRule.onNodeWithText("Two-day workshop").assertIsDisplayed()
        composeRule.onNodeWithText("Upcoming appointment").assertIsDisplayed()
        assertEquals(listOf(today), loadedStarts.toList())
    }

    @Test
    fun monthAgenda_showsPastEventsWithPastStateWhenEnabled() {
        val today = LocalDate.of(2026, 12, 2)
        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)
        val zone = ZoneId.systemDefault()
        val callEnd = today.atTime(11, 0).atZone(zone).toInstant()
        val now = mutableStateOf(callEnd.minusSeconds(1))

        fun timed(title: String, hour: Int): CalendarEvent {
            val start = today.atTime(hour, 0).atZone(zone)
            return CalendarEvent(
                id = title, calendarId = "test", title = title, allDay = false,
                startDateIso = today.toString(), endDateIso = today.toString(), zoneId = zone.id,
                startEpochMillis = start.toInstant().toEpochMilli(),
                endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
                startLocalTimeIso = start.toLocalTime().toString(), durationMinutes = 60,
            )
        }

        val workshop = dailyAgendaEvent(yesterday).copy(
            id = "workshop", title = "Two-day workshop", endDateIso = today.toString(), recurrenceRule = null,
        )
        val events = listOf(
            workshop,
            workshop.copy(id = "past", title = "Past all-day event", endDateIso = yesterday.toString()),
            timed("Earlier appointment", 9),
            timed("Daily call", 10).copy(
                recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY, untilDateIso = tomorrow.toString()),
            ),
            timed("Upcoming appointment", 15),
        )
        val loadedStarts = CopyOnWriteArrayList<LocalDate>()
        val loader = { supplied: List<CalendarEvent>, start: LocalDate, end: LocalDate, displayZone: ZoneId ->
            loadedStarts += start
            buildContinuousAgendaSections(supplied, start, end, displayZone)
        }
        composeRule.setContent {
            MonthCalendarView(
                today = today, selectedDate = yesterday, weekStartDay = DayOfWeek.MONDAY,
                now = now.value, events = events, calendarsById = emptyMap(),
                gridSize = MonthGridSize.WEEK_STRIP, agendaLoader = loader,
                onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
            )
        }

        composeRule.waitUntil { composeRule.onAllNodesWithText("Upcoming appointment").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Tuesday, 1 Dec").assertIsDisplayed()
        composeRule.onNodeWithText("Past all-day event").assertIsDisplayed()
        composeRule.onNodeWithText("Earlier appointment").assertIsDisplayed()
        composeRule.onAllNodesWithText("Two-day workshop").assertCountEquals(2)
        composeRule.onAllNodesWithText("Daily call").assertCountEquals(2)
        composeRule.onAllNodesWithText("Past event").assertCountEquals(0) // stateDescription is merged on row

        composeRule.runOnIdle { now.value = callEnd }
        composeRule.onAllNodesWithText("Daily call").assertCountEquals(2)
        assertEquals(listOf(yesterday), loadedStarts.toList())
    }

    @Test
    fun monthGrid_collapsesAndExpandsWithTheHandleAndSwipes() {
        val selected = LocalDate.of(2026, 12, 10) // Thursday of week Mon 7..Sun 13
        val selectedState = mutableStateOf(selected)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = LocalDate.of(2026, 12, 2),
                    selectedDate = selectedState.value,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = { selectedState.value = it },
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Collapse month grid to week strip").performClick()
        composeRule.onNodeWithText("25").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Expand month grid").performClick()
        composeRule.onNodeWithText("25").assertIsDisplayed()

        // Upward swipe on the empty agenda collapses into the selected week's strip
        composeRule.onNodeWithTag("month_agenda_list").performTouchInput { swipeUp() }

        // Collapsed: selected date (Dec 10) stays visible & selected; Dec 25 is hidden
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, Selected, no events").assertIsDisplayed()
        composeRule.onNodeWithText("25").assertDoesNotExist()

        // Accessible custom action on month heading can also expand/collapse
        val headerNode = composeRule.onNodeWithText("December 2026").fetchSemanticsNode()
        val actions = headerNode.config[SemanticsActions.CustomActions]
        assertEquals("Expand month grid", actions.first().label)

        // Downward pull at top of agenda expands back to full month grid
        composeRule.onNodeWithTag("month_agenda_list").performTouchInput { swipeDown() }
        composeRule.onNodeWithText("25").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Collapse month grid to week strip").performClick()
        composeRule.onNodeWithTag("month_grid").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 250f)
        }
        composeRule.onNodeWithText("25").assertIsDisplayed()

        composeRule.onNodeWithTag("month_grid").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("January 2027").assertIsDisplayed()
        assertEquals(selected, selectedState.value)
        composeRule.onNodeWithText("Thursday, 10 Dec").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Sunday, 10 Jan, no events").performClick()
        composeRule.runOnIdle { assertEquals(LocalDate.of(2027, 1, 10), selectedState.value) }

        val grid = composeRule.onNodeWithTag("month_grid")
        val agenda = composeRule.onNodeWithTag("month_agenda_list")
        val normalGridBounds = grid.getUnclippedBoundsInRoot()
        val normalAgendaBounds = agenda.getUnclippedBoundsInRoot()
        grid.performTouchInput {
            down(center)
            moveBy(Offset(0f, 260f), delayMillis = 80)
        }
        assertEquals(normalGridBounds, grid.getUnclippedBoundsInRoot())
        assertEquals(normalAgendaBounds, agenda.getUnclippedBoundsInRoot())
        grid.performTouchInput { up() }
        assertEquals(normalGridBounds, grid.getUnclippedBoundsInRoot())
        assertEquals(normalAgendaBounds, agenda.getUnclippedBoundsInRoot())
        val fullGridActions = composeRule.onNodeWithText("January 2027").fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Collapse month grid to week strip"), fullGridActions)

        grid.performTouchInput { swipeUp() }
        composeRule.onNodeWithContentDescription("Expand month grid").assertIsDisplayed()
        assertTrue(agenda.getUnclippedBoundsInRoot().top < normalAgendaBounds.top)
    }

    @Suppress("DEPRECATION")
    @Test
    fun monthGrid_displaysLegacyOversizedStateAtNormalHeight() {
        val selected = LocalDate.of(2026, 12, 10)
        val gridSize = mutableStateOf(MonthGridSize.LARGE_MONTH)
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                gridSize = gridSize.value,
            )
        }

        val grid = composeRule.onNodeWithTag("month_grid")
        composeRule.onNodeWithContentDescription("Collapse month grid to week strip").assertIsDisplayed()
        val restoredBounds = grid.getUnclippedBoundsInRoot()
        composeRule.runOnIdle { gridSize.value = MonthGridSize.MONTH }
        assertEquals(restoredBounds, grid.getUnclippedBoundsInRoot())
    }

    @Test
    fun monthSwipeFillsTheGridEvenlyAndKeepsTheAgendaStationary() {
        val selected = LocalDate.of(2027, 2, 10)
        val weekStart = mutableStateOf(DayOfWeek.MONDAY)
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = weekStart.value,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
            )
        }

        val grid = composeRule.onNodeWithTag("month_grid")
        val agenda = composeRule.onNodeWithTag("month_agenda_list")
        val handle = composeRule.onNodeWithContentDescription("Collapse month grid to week strip")
        val gridBounds = grid.getUnclippedBoundsInRoot()
        val agendaBounds = agenda.getUnclippedBoundsInRoot()
        val handleBounds = handle.getUnclippedBoundsInRoot()
        val headingTop = composeRule.onNodeWithText("February 2027").getUnclippedBoundsInRoot().top
        val weekdayTop = composeRule.onNodeWithText("Mon").getUnclippedBoundsInRoot().top
        val dateLabel = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.ENGLISH)
        val weekdayLabel = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

        fun assertMonthLayout(heading: String, firstDate: LocalDate, weekCount: Int) {
            assertEquals(headingTop, composeRule.onNodeWithText(heading).getUnclippedBoundsInRoot().top)
            val weekday = composeRule.onNodeWithText(firstDate.format(weekdayLabel))
            assertEquals(weekdayTop, weekday.getUnclippedBoundsInRoot().top)
            assertEquals(gridBounds, grid.getUnclippedBoundsInRoot())
            assertEquals(handleBounds, handle.getUnclippedBoundsInRoot())
            assertEquals(agendaBounds, agenda.getUnclippedBoundsInRoot())

            val rows = List(weekCount) { index ->
                val date = firstDate.plusWeeks(index.toLong())
                composeRule.onNodeWithContentDescription("${date.format(dateLabel)}, no events")
                    .getUnclippedBoundsInRoot()
            }
            assertEquals(gridBounds.top, rows.first().top)
            rows.zipWithNext().forEach { (row, next) -> assertEquals(row.bottom, next.top) }
            assertEquals(gridBounds.bottom, rows.last().bottom)
            val heights = with(composeRule.density) { rows.map { (it.bottom - it.top).roundToPx() } }
            assertTrue("$heading row heights in pixels: $heights", heights.max() - heights.min() <= 1)
        }

        assertMonthLayout("February 2027", LocalDate.of(2027, 2, 1), 4)
        grid.performTouchInput {
            down(Offset(width * 0.9f, centerY))
            advanceEventTime(120)
            moveBy(Offset(-width * 0.75f, 0f))
        }
        assertEquals(agendaBounds, agenda.getUnclippedBoundsInRoot())
        composeRule.onNodeWithText("February 2027").assertIsDisplayed()

        grid.performTouchInput { up() }
        assertMonthLayout("March 2027", LocalDate.of(2027, 3, 1), 5)
        grid.performTouchInput { swipeLeft() }
        assertMonthLayout("April 2027", LocalDate.of(2027, 3, 29), 5)
        grid.performTouchInput { swipeLeft() }
        assertMonthLayout("May 2027", LocalDate.of(2027, 4, 26), 6)
        composeRule.onNodeWithContentDescription("Monday, 31 May, no events").assertIsDisplayed()

        repeat(3) { grid.performTouchInput { swipeRight() } }
        assertMonthLayout("February 2027", LocalDate.of(2027, 2, 1), 4)

        composeRule.runOnIdle { weekStart.value = DayOfWeek.SUNDAY }
        assertMonthLayout("February 2027", LocalDate.of(2027, 1, 31), 5)
    }

    private fun monthGridStart(year: Int, month: Int): LocalDate =
        MonthGridLayout.compute(YearMonth.of(year, month), DayOfWeek.MONDAY).gridStart

    @Test
    fun launchBuildsOnlyTheVisibleMonthThenWarmsItsSwipeDestinations() {
        val selected = LocalDate.of(2027, 2, 10)
        val loadedGridStarts = mutableSetOf<LocalDate>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                rangeSource = { start, _, _, includeFollowing ->
                    if (!includeFollowing) loadedGridStarts += start
                    flowOf(emptyList())
                },
            )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        composeRule.runOnIdle { assertEquals(setOf(monthGridStart(2027, 2)), loadedGridStarts) }

        composeRule.mainClock.advanceTimeBy(NEIGHBOR_WARMUP_DELAY_MS - 100)
        composeRule.runOnIdle { assertEquals(setOf(monthGridStart(2027, 2)), loadedGridStarts) }
        composeRule.mainClock.advanceTimeBy(200)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(
                setOf(monthGridStart(2027, 1), monthGridStart(2027, 2), monthGridStart(2027, 3)),
                loadedGridStarts,
            )
        }
    }

    @Test
    fun swipeBeforeTheNeighborsAreWarmBuildsItsDestinationDuringTheGesture() {
        val selected = LocalDate.of(2027, 2, 10)
        val loadedGridStarts = mutableSetOf<LocalDate>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                rangeSource = { start, _, _, includeFollowing ->
                    if (!includeFollowing) loadedGridStarts += start
                    flowOf(emptyList())
                },
            )
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val grid = composeRule.onNodeWithTag("month_grid")
        grid.performTouchInput {
            down(Offset(width * 0.9f, centerY))
            advanceEventTime(120)
            moveBy(Offset(-width * 0.75f, 0f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertTrue(monthGridStart(2027, 3) in loadedGridStarts)
            assertFalse(monthGridStart(2027, 1) in loadedGridStarts)
            assertFalse(monthGridStart(2027, 4) in loadedGridStarts)
        }
    }

    @Test
    fun monthSwipePreparesTheNextNeighborAfterTheGestureSettles() {
        val selected = LocalDate.of(2027, 2, 10)
        val loadedGridStarts = mutableSetOf<LocalDate>()
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                rangeSource = { start, _, _, includeFollowing ->
                    if (!includeFollowing) loadedGridStarts += start
                    flowOf(emptyList())
                },
            )
        }

        composeRule.mainClock.advanceTimeBy(NEIGHBOR_WARMUP_DELAY_MS)
        composeRule.runOnIdle { assertTrue(monthGridStart(2027, 3) in loadedGridStarts) }
        val grid = composeRule.onNodeWithTag("month_grid")
        grid.performTouchInput {
            down(Offset(width * 0.9f, centerY))
            advanceEventTime(120)
            moveBy(Offset(-width * 0.75f, 0f))
        }
        composeRule.runOnIdle { assertFalse(monthGridStart(2027, 4) in loadedGridStarts) }

        grid.performTouchInput { up() }
        composeRule.onNodeWithText("March 2027").assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(monthGridStart(2027, 4) in loadedGridStarts) }
    }

    @Test
    fun monthGrid_resizesAgendaSmoothlyDuringCollapseAndExpansion() {
        val selected = LocalDate.of(2026, 12, 10)
        val collapsed = mutableStateOf(false)
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                events = emptyList(), calendarsById = emptyMap(),
                onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                gridSize = if (collapsed.value) MonthGridSize.WEEK_STRIP else MonthGridSize.MONTH,
            )
        }
        val agenda = composeRule.onNodeWithTag("month_agenda_list")
        fun agendaTop() = agenda.getUnclippedBoundsInRoot().top
        val expandedTop = agendaTop()

        composeRule.mainClock.autoAdvance = false
        fun sampleFrames(): List<Dp> = List(16) {
            composeRule.mainClock.advanceTimeByFrame()
            agendaTop()
        }

        composeRule.runOnIdle { collapsed.value = true }
        val collapsing = sampleFrames()
        val collapsedTop = collapsing.last()
        assertTrue(collapsedTop < expandedTop)
        assertTrue("Collapse positions: $collapsing", collapsing.any { it > collapsedTop && it < expandedTop })

        composeRule.runOnIdle { collapsed.value = false }
        val expanding = sampleFrames()
        assertEquals(expandedTop, expanding.last())
        assertTrue("Expansion positions: $expanding", expanding.any { it > collapsedTop && it < expandedTop })
    }

    @Test
    fun shortFlicksSettleQuicklyAndCanReverseAnInProgressResize() {
        val selected = LocalDate.of(2026, 12, 10)
        composeRule.setContent {
            MonthCalendarView(
                today = selected, selectedDate = selected, weekStartDay = DayOfWeek.MONDAY,
                calendarsById = emptyMap(), onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
            )
        }
        val grid = composeRule.onNodeWithTag("month_grid")
        val agenda = composeRule.onNodeWithTag("month_agenda_list")
        val distance = with(composeRule.density) { 30.dp.toPx() }
        fun agendaTop() = agenda.getUnclippedBoundsInRoot().top
        val expandedTop = agendaTop()
        composeRule.mainClock.autoAdvance = false

        grid.performTouchInput {
            down(center)
            moveBy(Offset(0f, -distance), delayMillis = 48)
            advanceEventTime(16)
            up()
        }
        composeRule.mainClock.advanceTimeBy(160)
        val collapsedTop = agendaTop()
        assertTrue(collapsedTop < expandedTop)
        composeRule.onNodeWithText("25").assertDoesNotExist()

        grid.performTouchInput { swipeDown(startY = centerY, endY = centerY + distance, durationMillis = 64) }
        composeRule.mainClock.advanceTimeBy(48)
        val expandingTop = agendaTop()
        assertTrue(expandingTop > collapsedTop && expandingTop < expandedTop)
        grid.performTouchInput { swipeUp(startY = centerY, endY = centerY - distance, durationMillis = 64) }
        composeRule.mainClock.advanceTimeBy(160)
        assertEquals(collapsedTop, agendaTop())
        composeRule.onNodeWithText("25").assertDoesNotExist()

        agenda.performTouchInput { swipeDown(startY = centerY, endY = centerY + distance, durationMillis = 64) }
        composeRule.mainClock.advanceTimeBy(160)
        assertEquals(expandedTop, agendaTop())
        agenda.performTouchInput { swipeUp(startY = centerY, endY = centerY - distance, durationMillis = 64) }
        composeRule.mainClock.advanceTimeBy(160)
        assertEquals(collapsedTop, agendaTop())
    }

    @Test
    fun monthGrid_populatedAgendaScrollsWithoutFightingCalendar_andExpandsAtTop() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.of(2026, 12, 2)
        val cal = CalendarAccount("c1", "General", 0xFF7AA2F7, visible = true)
        val listState = LazyListState()
        val events = (0 until 20).map { i ->
            val d = today.plusDays((i / 2).toLong())
            val s = ZonedDateTime.of(d.year, d.monthValue, d.dayOfMonth, 9 + (i % 2) * 3, 0, 0, 0, zone)
            CalendarEvent(
                id = "ev_$i",
                calendarId = "c1",
                title = "Task $i",
                allDay = false,
                startEpochMillis = s.toInstant().toEpochMilli(),
                endEpochMillis = s.plusHours(1).toInstant().toEpochMilli(),
                startDateIso = d.toString(),
                endDateIso = d.toString(),
                startLocalTimeIso = "%02d:00".format(9 + (i % 2) * 3),
                durationMinutes = 60,
                zoneId = zone.id,
            )
        }

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = events,
                    now = today.atStartOfDay(zone).toInstant(),
                    calendarsById = mapOf(cal.id to cal),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                    agendaListState = listState,
                )
            }
        }

        val agenda = composeRule.onNodeWithTag("month_agenda_list")
        val expandedTop = agenda.getUnclippedBoundsInRoot().top
        val shortDrag = with(composeRule.density) { 25.dp.toPx() }
        agenda.performTouchInput {
            down(center)
            advanceEventTime(32)
            moveBy(Offset(0f, -shortDrag))
        }
        assertTrue(agenda.getUnclippedBoundsInRoot().top < expandedTop)
        composeRule.runOnIdle { assertFalse(listState.canScrollBackward) }
        agenda.performTouchInput {
            advanceEventTime(120)
            up()
        }
        assertEquals(expandedTop, agenda.getUnclippedBoundsInRoot().top)

        // The grid reaches its lower stop, then the rest of the same swipe scrolls events.
        val extraTravel = with(composeRule.density) { 96.dp.toPx() }
        agenda.performTouchInput { swipeUp(startY = height * 0.9f, endY = -extraTravel, durationMillis = 600) }
        composeRule.onNodeWithText("25").assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(listState.canScrollBackward) }

        // A downward swipe returns to the top before handing the pull back to the grid.
        repeat(4) {
            if (agenda.getUnclippedBoundsInRoot().top != expandedTop) agenda.performTouchInput { swipeDown() }
        }
        assertEquals(expandedTop, agenda.getUnclippedBoundsInRoot().top)
        composeRule.runOnIdle { assertFalse(listState.canScrollBackward) }
    }

    @Test
    fun dateIndicators_keepIdenticalCellGeometryAnd48dpTouchTargets_acrossAllFourStates() {
        val today = LocalDate.of(2026, 12, 2)
        val selectedState = mutableStateOf(LocalDate.of(2026, 12, 10))

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = today,
                    selectedDate = selectedState.value,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = { selectedState.value = it },
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }

        val normalCell = composeRule.onNodeWithContentDescription("Thursday, 3 Dec, no events")
        val todayCell = composeRule.onNodeWithContentDescription("Wednesday, 2 Dec, Today, no events")
        val selectedCell = composeRule.onNodeWithContentDescription("Thursday, 10 Dec, Selected, no events")

        normalCell.assertHeightIsAtLeast(48.dp)
        todayCell.assertHeightIsAtLeast(48.dp)
        selectedCell.assertHeightIsAtLeast(48.dp)

        val normalBounds = normalCell.getUnclippedBoundsInRoot()
        val todayBoundsBefore = todayCell.getUnclippedBoundsInRoot()
        assertEquals(normalBounds.top, todayBoundsBefore.top)
        assertEquals(normalBounds.bottom, todayBoundsBefore.bottom)

        // Transition Today -> Today+Selected: cell bounds must remain identical (zero jump)
        selectedState.value = today
        val todaySelectedBounds = composeRule
            .onNodeWithContentDescription("Wednesday, 2 Dec, Today, Selected, no events")
            .getUnclippedBoundsInRoot()
        assertEquals(todayBoundsBefore.top, todaySelectedBounds.top)
        assertEquals(todayBoundsBefore.bottom, todaySelectedBounds.bottom)
    }

    @Test
    fun agenda_emptyState_removesRedundantMessagesAndShowMoreButton_andAlignsTodayRight() {
        val today = LocalDate.of(2026, 12, 2)
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }

        // Single concise empty message; redundant 60-day copy and manual pagination button are removed
        composeRule.onNodeWithText("No events scheduled").assertIsDisplayed()
        composeRule.onNodeWithText("No upcoming events in the next 60 days").assertDoesNotExist()
        composeRule.onNodeWithText("Show more dates").assertDoesNotExist()

        // Date header on left, Today aligned to the right edge
        val dateBounds = composeRule.onNodeWithText("Wednesday, 2 Dec").getUnclippedBoundsInRoot()
        val todayBounds = composeRule.onNodeWithText("Today").getUnclippedBoundsInRoot()
        assertTrue(todayBounds.left > dateBounds.right)
    }

    @Test
    fun agenda_autoLookahead_findsSparseDistantEvent_andBoundsHorizonWithoutLooping() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 2)
        val distantDay = today.plusDays(800) // Requires the sparse lookahead beyond ordinary pagination.
        val distantStart = ZonedDateTime.of(distantDay.year, distantDay.monthValue, distantDay.dayOfMonth, 14, 0, 0, 0, zone)
        val sparseEvent = CalendarEvent(
            id = "sparse-1",
            calendarId = "c1",
            title = "Annual Conference",
            allDay = false,
            startEpochMillis = distantStart.toInstant().toEpochMilli(),
            endEpochMillis = distantStart.plusHours(2).toInstant().toEpochMilli(),
            startDateIso = distantDay.toString(),
            endDateIso = distantDay.toString(),
            startLocalTimeIso = "14:00",
            durationMinutes = 120,
            zoneId = "UTC",
        )

        val window = computeContinuousAgendaWindow(
            events = listOf(sparseEvent),
            startDate = today,
            requestedWindowDays = 60,
            zone = zone,
        )
        assertEquals(2, window.sections.size)
        assertEquals(today, window.sections[0].date)
        assertTrue(window.sections[0].occurrences.isEmpty())
        assertEquals(distantDay, window.sections[1].date)
        assertEquals("Annual Conference", window.sections[1].occurrences.single().title)
        assertFalse(window.hasMorePossible)

        // Event beyond the 5-year lookahead horizon does not loop infinitely and stays truthful
        val ultraFarDay = today.plusYears(8)
        val ultraFarEvent = sparseEvent.copy(
            id = "far-1",
            startDateIso = ultraFarDay.toString(),
            endDateIso = ultraFarDay.toString(),
            startEpochMillis = ultraFarDay.atStartOfDay(zone).toInstant().toEpochMilli(),
            endEpochMillis = ultraFarDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            allDay = true,
        )
        val farWindow = computeContinuousAgendaWindow(
            events = listOf(ultraFarEvent),
            startDate = today,
            requestedWindowDays = 60,
            zone = zone,
        )
        assertEquals(1, farWindow.sections.size)
        assertTrue(farWindow.hasEventsBeyondHorizon)

        val endedEvent = sparseEvent.copy(
            id = "ended", title = "Earlier meeting", startDateIso = today.toString(), endDateIso = today.toString(),
            startEpochMillis = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
            endEpochMillis = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
        )
        // An ended occurrence does not stop the search for the first upcoming event.
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = listOf(endedEvent, sparseEvent),
                    now = today.atTime(11, 0).atZone(zone).toInstant(),
                    calendarsById = mapOf("c1" to CalendarAccount("c1", "General", 0xFF7AA2F7)),
                    showPastEvents = false,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
        composeRule.onNodeWithText("No events scheduled").assertIsDisplayed()
        composeRule.onNodeWithText("Earlier meeting").assertDoesNotExist()
        composeRule.onNodeWithText("Annual Conference").assertIsDisplayed()
        composeRule.onNodeWithText("Show more dates").assertDoesNotExist()
    }

    @Test
    fun agendaPage_appendsOnlyNewDatesAndStopsAtTheHorizon() {
        val today = LocalDate.of(2026, 12, 2)
        val zone = ZoneId.of("UTC")
        val twoDayEvent = dailyAgendaEvent(today).copy(endDateIso = today.plusDays(1).toString())
        val queried = mutableListOf<Pair<LocalDate, LocalDate>>()
        val loader = { events: List<CalendarEvent>, start: LocalDate, end: LocalDate, displayZone: ZoneId ->
            queried += start to end
            buildContinuousAgendaSections(events, start, end, displayZone)
        }
        val first = computeContinuousAgendaWindow(
            listOf(twoDayEvent), today, 60, zone, maxScrollHorizonDays = 65, loader = loader,
        )
        val next = computeContinuousAgendaWindow(
            listOf(twoDayEvent), today, 90, zone, maxScrollHorizonDays = 65, loader = loader, previous = first,
        )

        assertEquals(listOf(today to today.plusDays(60), today.plusDays(61) to today.plusDays(65)), queried)
        assertSame(first.sections.last(), next.sections[first.sections.lastIndex])
        val firstNewDay = next.sections[first.sections.size]
        assertEquals(today.plusDays(61), firstNewDay.date)
        assertEquals(
            listOf(today.plusDays(60).toString(), today.plusDays(61).toString()),
            firstNewDay.occurrences.map { it.occurrenceDateIso },
        )
        assertFalse(next.hasMorePossible)
    }

    @Test
    fun scrollingHomeAgenda_loadsNextPageAndKeepsTheVisibleRow() {
        val today = LocalDate.of(2026, 12, 2)
        val event = dailyAgendaEvent(today)
        val nextPageStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val queried = CopyOnWriteArrayList<Pair<LocalDate, LocalDate>>()
        lateinit var list: LazyListState
        composeRule.setContent {
            list = rememberLazyListState()
            MonthCalendarView(
                today = today, selectedDate = today, weekStartDay = DayOfWeek.MONDAY,
                events = listOf(event), calendarsById = emptyMap(),
                onSelectDate = {}, onLongPressDate = {}, onSelectOccurrence = {},
                agendaListState = list, gridSize = MonthGridSize.WEEK_STRIP,
                agendaLoader = { events, start, end, zone ->
                    queried += start to end
                    if (start.isAfter(today)) {
                        nextPageStarted.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    buildContinuousAgendaSections(events, start, end, zone)
                },
            )
        }

        try {
            composeRule.waitUntil { list.layoutInfo.totalItemsCount == 122 }
            assertEquals(listOf(today to today.plusDays(60)), queried.toList())
            composeRule.onNodeWithTag("month_agenda_list").performScrollToIndex(120)
            assertTrue(nextPageStarted.await(5, TimeUnit.SECONDS))
            val position = composeRule.runOnIdle {
                assertEquals(122, list.layoutInfo.totalItemsCount)
                list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
            }
            release.countDown()
            composeRule.waitUntil { list.layoutInfo.totalItemsCount == 302 }
            composeRule.runOnIdle {
                assertEquals(position, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
            }
            assertEquals(
                listOf(today to today.plusDays(60), today.plusDays(61) to today.plusDays(150)),
                queried.toList(),
            )
        } finally {
            release.countDown()
        }
    }

    private fun dailyAgendaEvent(today: LocalDate) = CalendarEvent(
        id = "daily", calendarId = "test", title = "Standup", allDay = true,
        startEpochMillis = 0, endEpochMillis = 0, startDateIso = today.toString(), endDateIso = today.toString(),
        recurrenceRule = RecurrenceRule(RecurrenceFrequency.DAILY),
    )

    @Test
    fun slowAgendaLoad_leavesDateTapsResponsive_andDiscardsObsoleteResults() {
        val today = LocalDate.of(2026, 12, 2)
        val tomorrow = today.plusDays(1)
        val selected = mutableStateOf(today)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val loadedOnMain = AtomicBoolean(true)
        val event = CalendarEvent(
            id = "test", calendarId = "test", title = "Tomorrow's appointment", allDay = true,
            startDateIso = tomorrow.toString(), endDateIso = tomorrow.toString(),
            startEpochMillis = 0, endEpochMillis = 0,
        )
        composeRule.setContent {
            MonthCalendarView(
                today = today, selectedDate = selected.value, weekStartDay = DayOfWeek.MONDAY,
                events = listOf(event), calendarsById = emptyMap(),
                onSelectDate = { selected.value = it }, onLongPressDate = {}, onSelectOccurrence = {},
                agendaLoader = { events, start, end, zone ->
                    if (start == today) {
                        loadedOnMain.set(Looper.myLooper() == Looper.getMainLooper())
                        started.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    buildContinuousAgendaSections(events, start, end, zone)
                },
            )
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse(loadedOnMain.get())
            composeRule.onNodeWithContentDescription("Thursday, 3 Dec", substring = true).performClick()
            composeRule.runOnIdle { assertEquals(tomorrow, selected.value) }
        } finally {
            release.countDown()
        }
        composeRule.waitUntil {
            composeRule.onAllNodesWithText("Tomorrow's appointment").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Wednesday, 2 Dec").assertDoesNotExist()
    }

    @Test
    fun agenda_showsNonintrusiveRetryOnFailure_andRecovers() {
        val today = LocalDate.of(2026, 12, 2)
        val shouldFail = mutableStateOf(true)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    selectedDate = today,
                    today = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    gridSize = MonthGridSize.WEEK_STRIP,
                    onSelectDate = {},
                    onLongPressDate = {},
                    events = listOf(
                        CalendarEvent(
                            id = "e1",
                            calendarId = "c1",
                            title = "Dentist",
                            allDay = true,
                            startEpochMillis = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                            endEpochMillis = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                            startDateIso = today.toString(),
                            endDateIso = today.toString(),
                            zoneId = ZoneId.systemDefault().id,
                        )
                    ),
                    calendarsById = mapOf("c1" to CalendarAccount("c1", "General", 0xFF7AA2F7)),
                    onSelectOccurrence = {},
                    agendaLoader = { evs, start, end, zone ->
                        if (shouldFail.value) error("Simulated projection error")
                        buildContinuousAgendaSections(evs, start, end, zone)
                    },
                )
            }
        }

        composeRule.waitUntil { composeRule.onAllNodesWithText("Could not load upcoming events").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Could not load upcoming events").assertIsDisplayed()
        shouldFail.value = false
        composeRule.onNodeWithText("Retry").performClick()
        composeRule.waitUntil { composeRule.onAllNodesWithText("Dentist").fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNodeWithText("Dentist").assertIsDisplayed()
    }
}
