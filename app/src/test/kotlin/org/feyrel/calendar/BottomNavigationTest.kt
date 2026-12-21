package org.feyrel.calendar

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeLeft
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.ui.CalendarViewMode
import org.feyrel.calendar.ui.components.CompactBottomBar
import org.feyrel.calendar.ui.components.DualCollapsibleFabOverlay
import org.feyrel.calendar.ui.components.FabMenuState
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.feyrel.calendar.ui.views.YearCalendarView
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class BottomNavigationTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun bottomNavigation_showsOnlyTheFourCalendarViews() {
        val mode = mutableStateOf(CalendarViewMode.WEEK)
        val selections = mutableListOf<CalendarViewMode>()

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CompactBottomBar(
                    currentMode = mode.value,
                    onSelectMode = {
                        selections += it
                        mode.value = it
                    },
                )
            }
        }

        composeRule.onNodeWithText("Today").assertDoesNotExist()
        composeRule.onNodeWithText("Agenda").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Week view").assertIsSelected().performClick()
        assertEquals(listOf(CalendarViewMode.WEEK), selections)
        listOf(CalendarViewMode.YEAR, CalendarViewMode.MONTH, CalendarViewMode.DAY).forEach {
            composeRule.onNodeWithContentDescription("${it.label} view").assertIsNotSelected().performClick()
            composeRule.onNodeWithContentDescription("${it.label} view").assertIsSelected()
        }
        assertEquals(listOf(CalendarViewMode.WEEK, CalendarViewMode.YEAR, CalendarViewMode.MONTH, CalendarViewMode.DAY), selections)
        composeRule.onNodeWithContentDescription("Month view").performClick().performClick()
        composeRule.onNodeWithContentDescription("Year view").performClick().performClick()
        composeRule.onNodeWithContentDescription("Day view").performClick().performClick()
        assertEquals(listOf(
            CalendarViewMode.WEEK, CalendarViewMode.YEAR, CalendarViewMode.MONTH, CalendarViewMode.DAY,
            CalendarViewMode.MONTH, CalendarViewMode.MONTH, CalendarViewMode.YEAR, CalendarViewMode.YEAR,
            CalendarViewMode.DAY, CalendarViewMode.DAY,
        ), selections)
    }

    @Test
    fun primaryFab_singleTapOpensQuickAdd_longPressOpensMenu_andToolsOmitsToday() {
        val menu = mutableStateOf(FabMenuState.COLLAPSED)
        var quickAddCount = 0
        var formCount = 0

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                DualCollapsibleFabOverlay(
                    menuState = menu.value,
                    conflictCount = 0,
                    onChangeMenuState = { menu.value = it },
                    onOpenQuickAdd = { quickAddCount++ },
                    onOpenTraditionalForm = { formCount++ },
                    onOpenSearch = {},
                    onOpenCalendars = {},
                    onOpenSync = {},
                    onOpenSettings = {},
                )
            }
        }

        // Normal tap on + opens Quick Add directly (no intermediate menu) and keeps >=48dp target
        val primaryFab = composeRule.onNodeWithContentDescription("Quick add event. Long press for creation options")
        primaryFab.assertWidthIsAtLeast(48.dp)
        primaryFab.assertHeightIsAtLeast(48.dp)
        val primaryCustomActions = primaryFab.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("Creation options", primaryCustomActions.first().label)

        val secondaryFab = composeRule.onNodeWithContentDescription("More tools: search, calendars, sync, settings")
        secondaryFab.assertWidthIsAtLeast(48.dp)
        secondaryFab.assertHeightIsAtLeast(48.dp)

        primaryFab.performClick()
        assertEquals(1, quickAddCount)
        assertEquals(FabMenuState.COLLAPSED, menu.value)

        // Long-press on + opens creation menu with concise labels
        composeRule.onNodeWithContentDescription("Quick add event. Long press for creation options")
            .performTouchInput { longClick() }
        composeRule.onNodeWithText("Quick add").assertIsDisplayed()
        composeRule.onNodeWithText("New event").assertIsDisplayed()

        // Secondary vertical three-dot button replaces creation menu with tools
        composeRule.onNodeWithContentDescription("More tools: search, calendars, sync, settings").performClick()
        composeRule.onNodeWithText("Week strip").assertDoesNotExist()
        composeRule.onNodeWithText("Full month").assertDoesNotExist()
        composeRule.onNodeWithText("Today").assertDoesNotExist()
        composeRule.onNodeWithText("Search").assertIsDisplayed()
        composeRule.onNodeWithText("New event").assertDoesNotExist()
        assertEquals(1, quickAddCount)

        // Re-open creation menu and tap New event
        composeRule.onNodeWithContentDescription("Quick add event. Long press for creation options")
            .performTouchInput { longClick() }
        composeRule.onNodeWithText("New event").performClick()
        assertEquals(1, formCount)
    }

    @Test
    fun yearSwipeKeepsMonthsSelectableAndCanReturnToCurrentYear() {
        val today = LocalDate.of(2026, 12, 2)
        val todayJump = mutableStateOf(0)
        var openedMonth: YearMonth? = null

        composeRule.setContent {
            YearCalendarView(
                today = today,
                selectedDate = today,
                weekStartDay = DayOfWeek.MONDAY,
                todayJumpTick = todayJump.value,
                onOpenMonth = { openedMonth = it },
            )
        }

        composeRule.onNodeWithText("2026").assertIsDisplayed()
        composeRule.onNodeWithTag("year_pager").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("2027").assertIsDisplayed()
        fun openDecember(year: Int, label: String) {
            val pager = composeRule.onNodeWithTag("year_pager")
            repeat(2) { pager.performTouchInput { swipeUp() } }
            composeRule.onNodeWithContentDescription(label).performScrollTo()
                .assertIsDisplayed().performClick()
            assertEquals(YearMonth.of(year, 12), openedMonth)
        }
        openDecember(2027, "December 2027")

        composeRule.runOnIdle { todayJump.value++ }
        composeRule.onNodeWithText("2026").assertIsDisplayed()
        openDecember(2026, "December 2026, current month")
    }

    @Test
    fun dateCell_firstTapSelects_secondTapOnSelectedDateOpensQuickAdd_inMonthAndCollapsedWeekStrip() {
        val selected = mutableStateOf(LocalDate.of(2026, 12, 2))
        val quickAddDates = mutableListOf<LocalDate>()

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = LocalDate.of(2026, 12, 2),
                    selectedDate = selected.value,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = { selected.value = it },
                    onLongPressDate = { quickAddDates += it },
                    onSelectOccurrence = {},
                )
            }
        }

        // First tap on unselected Dec 10 selects it without opening Quick Add
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, no events").performClick()
        assertEquals(LocalDate.of(2026, 12, 10), selected.value)
        assertEquals(0, quickAddDates.size)

        // Second ordinary tap on already-selected Dec 10 opens Quick Add for Dec 10
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, Selected, no events").performClick()
        assertEquals(listOf(LocalDate.of(2026, 12, 10)), quickAddDates)

        // Collapse to week strip via upward agenda scroll and tap already-selected Dec 10 again -> opens Quick Add
        composeRule.onNodeWithTag("month_agenda_list").performTouchInput { swipeUp() }
        composeRule.onNodeWithContentDescription("Thursday, 10 Dec, Selected, no events").performClick()
        assertEquals(2, quickAddDates.size)
    }
}
