package org.feyrel.calendar

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimelineMode
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.ui.CalendarViewMode
import org.feyrel.calendar.ui.components.CompactBottomBar
import org.feyrel.calendar.ui.components.DualCollapsibleFabOverlay
import org.feyrel.calendar.ui.components.FabMenuState
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.feyrel.calendar.ui.views.MonthGridSize
import org.feyrel.calendar.ui.views.WeekCalendarView
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Renders key calendar screens with Robolectric native graphics and saves PNG screenshots
 * under `app/build/screenshots/` for visual inspection (never injects fixtures into user DBs).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
class VisualSnapshotTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 2)
    private val now = today.atStartOfDay(zone).toInstant()

    private val calendars = mapOf(
        "c_work" to CalendarAccount("c_work", "Work", 0xFF7AA2F7, isDefault = true),
        "c_health" to CalendarAccount("c_health", "Health", 0xFF9ECE6A),
        "c_study" to CalendarAccount("c_study", "Study", 0xFFE0AF68),
    )

    private fun sampleFixtureEvents(): List<CalendarEvent> {
        fun timed(id: String, calId: String, title: String, day: LocalDate, h: Int, m: Int, durMin: Int): CalendarEvent {
            val s = ZonedDateTime.of(day.year, day.monthValue, day.dayOfMonth, h, m, 0, 0, zone)
            return CalendarEvent(
                id = id,
                calendarId = calId,
                title = title,
                allDay = false,
                startEpochMillis = s.toInstant().toEpochMilli(),
                endEpochMillis = s.plusMinutes(durMin.toLong()).toInstant().toEpochMilli(),
                startDateIso = day.toString(),
                endDateIso = day.toString(),
                startLocalTimeIso = "%02d:%02d".format(h, m),
                durationMinutes = durMin,
                zoneId = zone.id,
            )
        }

        val dec4 = LocalDate.of(2026, 12, 4)
        return listOf(
            timed("e1", "c_work", "Project meeting", LocalDate.of(2026, 12, 2), 17, 0, 60),
            timed("e2", "c_health", "Dentist", LocalDate.of(2026, 12, 3), 15, 0, 30),
            CalendarEvent(
                id = "e3",
                calendarId = "c_study",
                title = "Assignment deadline",
                allDay = true,
                startEpochMillis = dec4.atStartOfDay(zone).toInstant().toEpochMilli(),
                endEpochMillis = dec4.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                startDateIso = dec4.toString(),
                endDateIso = dec4.toString(),
                zoneId = zone.id,
            ),
            timed("e4", "c_work", "Design review", LocalDate.of(2026, 12, 8), 10, 0, 60),
            timed("e5", "c_health", "Gym", LocalDate.of(2026, 12, 8), 18, 0, 60),
            timed("e6", "c_study", "Lab report", LocalDate.of(2026, 12, 15), 13, 0, 90),
        )
    }

    private fun renderAndSave(filename: String, content: @Composable () -> Unit) {
        composeRule.setContent(content)
        composeRule.waitForIdle()
        val decorView = composeRule.activity.window.decorView
        val width = decorView.width.coerceAtLeast(1)
        val height = decorView.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        composeRule.runOnUiThread {
            val canvas = Canvas(bitmap)
            decorView.draw(canvas)
        }
        val outDir = File("build/screenshots").apply { mkdirs() }
        val file = File(outDir, filename)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
        assertTrue("Screenshot $filename should be non-empty", file.exists() && file.length() > 1024L)
    }

    @Composable
    private fun ScreenShell(
        mode: CalendarViewMode,
        theme: ThemePreference = ThemePreference.DARK,
        accentArgb: Long? = null,
        bgArgb: Long? = null,
        fabMenuState: FabMenuState = FabMenuState.COLLAPSED,
        body: @Composable () -> Unit,
    ) {
        FeyrelCalendarTheme(preference = theme, accentColorArgb = accentArgb, backgroundColorArgb = bgArgb) {
            Scaffold(
                bottomBar = {
                    CompactBottomBar(
                        currentMode = mode,
                        onSelectMode = {},
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                ) {
                    body()
                    DualCollapsibleFabOverlay(
                        menuState = fabMenuState,
                        conflictCount = 0,
                        onChangeMenuState = {},
                        onOpenQuickAdd = {},
                        onOpenTraditionalForm = {},
                        onOpenSearch = {},
                        onOpenCalendars = {},
                        onOpenSync = {},
                        onOpenSettings = {},
                    )
                }
            }
        }
    }

    @Test
    fun capture_monthPopulated_dark_todaySelected() {
        renderAndSave("01_month_populated_dark.png") {
            ScreenShell(mode = CalendarViewMode.MONTH) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_monthEmpty_dark() {
        renderAndSave("02_month_empty_dark.png") {
            ScreenShell(mode = CalendarViewMode.MONTH) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_monthDateStates_dark() {
        renderAndSave("03_month_date_states_dark.png") {
            ScreenShell(mode = CalendarViewMode.MONTH) {
                MonthCalendarView(
                    today = today,
                    selectedDate = LocalDate.of(2026, 12, 8),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_monthPopulated_lightTheme() {
        renderAndSave("04_month_populated_light.png") {
            ScreenShell(mode = CalendarViewMode.MONTH, theme = ThemePreference.LIGHT) {
                MonthCalendarView(
                    today = today,
                    selectedDate = LocalDate.of(2026, 12, 8),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_monthCollapsed_weekStrip() {
        renderAndSave("05_month_collapsed_dark.png") {
            ScreenShell(mode = CalendarViewMode.MONTH) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                    gridSize = MonthGridSize.WEEK_STRIP,
                )
            }
        }
    }

    @Test
    fun capture_secondaryFabMenu_open() {
        renderAndSave("06_secondary_fab_menu_dark.png") {
            ScreenShell(mode = CalendarViewMode.MONTH, fabMenuState = FabMenuState.SECONDARY_TOOLS) {
                MonthCalendarView(
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_weekView_dark() {
        renderAndSave("07_week_view_dark.png") {
            ScreenShell(mode = CalendarViewMode.WEEK) {
                WeekCalendarView(
                    timelineMode = TimelineMode.SEVEN_DAY,
                    today = today,
                    selectedDate = today,
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    calendarsById = calendars,
                    onSelectDate = {},
                    onSelectTimelineMode = {},
                    onCreateAtSlot = { _, _ -> },
                    onSelectOccurrence = {},
                )
            }
        }
    }

    @Test
    fun capture_monthCustomTheme_pureBlackTeal() {
        renderAndSave("08_month_custom_theme.png") {
            ScreenShell(
                mode = CalendarViewMode.MONTH,
                theme = ThemePreference.DARK,
                accentArgb = 0xFF2DD4BF,
                bgArgb = 0xFF000000,
            ) {
                MonthCalendarView(
                    today = today,
                    selectedDate = LocalDate.of(2026, 12, 8),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = sampleFixtureEvents(),
                    now = now,
                    calendarsById = calendars,
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
    }
}
