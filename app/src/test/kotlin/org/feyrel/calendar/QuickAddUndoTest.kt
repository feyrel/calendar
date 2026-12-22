package org.feyrel.calendar

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDao
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.parser.ParseContext
import org.feyrel.calendar.parser.PlaintextEventParser
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.ui.CalendarStatusMessage
import org.feyrel.calendar.ui.CalendarViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickAddUndoTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    private lateinit var db: CalendarDatabase
    private lateinit var dao: CalendarDao
    private lateinit var repo: CalendarRepository
    private lateinit var vm: CalendarViewModel
    private val berlin = ZoneId.of("Europe/Berlin")
    private val clock = Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), berlin)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        db = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.calendarDao()
        val settings = AppSettingsStore(context)
        repo = CalendarRepository(dao, settings, ReminderScheduler(context), db)
        vm = CalendarViewModel(repo, settings, clock = clock, zoneId = berlin)
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        db.close()
    }

    /** Lets the view model's main-thread work run until [condition] holds. */
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(condition())
    }

    private fun quickSave(): CalendarStatusMessage {
        val parsed = PlaintextEventParser().parse("Call tmr 10:00", ParseContext(clock = clock, zoneId = berlin))
        var closed = false
        vm.saveQuickParsed(parsed) { closed = true }
        await { closed }
        return requireNotNull(vm.statusMessage.value)
    }

    @Test
    fun undoRemainsAvailableInTheCalendarSnackbar() {
        composeRule.setContent { CalendarAppRoot(vm) }
        quickSave()
        val saved = runBlocking { dao.getAllEventsIncludingDeleted() }.single()

        composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()

        await { runBlocking { dao.getEventById(saved.id)?.deleted == true } }
    }

    @Test
    fun undoDeletesTheEventQuickAddJustSaved() {
        val message = quickSave()

        val saved = runBlocking { dao.getAllEventsIncludingDeleted() }.single()
        assertFalse(saved.deleted)
        assertEquals("Saved \"Call\"", message.text)

        requireNotNull(message.undo)()
        await { vm.statusMessage.value?.text == "Removed \"Call\"" }
        assertTrue(runBlocking { requireNotNull(dao.getEventById(saved.id)) }.deleted)
        assertEquals(0, runBlocking { repoEvents().count { !it.deleted } })

        assertNull(vm.statusMessage.value?.undo)
    }

    @Test
    fun clearingAnOlderSnackbarKeepsTheNewerUndo() {
        val older = quickSave()
        val newer = quickSave()
        assertEquals(2, runBlocking { repoEvents().count { !it.deleted } })

        vm.clearStatusMessage(older)
        assertSame(newer, vm.statusMessage.value)

        requireNotNull(newer.undo)()
        await { vm.statusMessage.value?.text == "Removed \"Call\"" }
        assertEquals(1, runBlocking { repoEvents().count { !it.deleted } })
    }

    @Test
    fun anUnrelatedStatusHasNoUndoAction() {
        quickSave()

        vm.postStatusMessage("Sync complete")

        assertEquals("Sync complete", vm.statusMessage.value?.text)
        assertNull(vm.statusMessage.value?.undo)
    }

    @Test
    fun recentPlacesAreOfferedNewestUsedFirst() = runBlocking {
        val calendar = repo.ensureDefaultCalendar()
        fun event(id: String, location: String) = CalendarEvent(
            id = id, calendarId = calendar.id, title = id, location = location, allDay = true,
            startDateIso = "2026-12-08", endDateIso = "2026-12-08", startEpochMillis = 0L, endEpochMillis = 0L,
        )
        repo.saveEvent(event("a", "Home"))
        repo.saveEvent(event("b", "Gym"))
        repo.saveEvent(event("c", "Home"))
        repo.saveEvent(event("d", ""))

        // Give the rows distinct "last used" times: Gym newest, then Home.
        val rows = dao.getAllEventsIncludingDeleted().associateBy { it.id }
        dao.upsertEvent(rows.getValue("a").copy(updatedAtUtc = 100L))
        dao.upsertEvent(rows.getValue("c").copy(updatedAtUtc = 300L))
        dao.upsertEvent(rows.getValue("b").copy(updatedAtUtc = 400L))
        assertEquals(listOf("Gym", "Home"), repo.recentLocations(4).first())
        assertEquals(listOf("Gym"), repo.recentLocations(1).first())

        // A deleted event no longer vouches for its place.
        dao.upsertEvent(rows.getValue("b").copy(deleted = true, updatedAtUtc = 900L))
        assertEquals(listOf("Home"), repo.recentLocations(4).first())
    }

    @Test
    fun hidingAllCalendarsShowsNoEvents() = runBlocking {
        val calendar = repo.ensureDefaultCalendar()
        repo.saveEvent(
            CalendarEvent(
                id = "evt-hidden-all",
                calendarId = calendar.id,
                title = "Visible only when calendar shown",
                allDay = true,
                startDateIso = "2026-12-08",
                endDateIso = "2026-12-08",
                startEpochMillis = 0L,
                endEpochMillis = 0L,
            )
        )
        val range = LocalDate.of(2026, 12, 1)..LocalDate.of(2026, 12, 31)
        assertEquals(1, repo.eventsInRange(range.start, range.endInclusive, berlin, includeFollowing = true).first().size)

        repo.saveCalendar(calendar.copy(visible = false))
        assertEquals(0, repo.eventsInRange(range.start, range.endInclusive, berlin, includeFollowing = true).first().size)
    }

    @Test
    fun quickOverrideRollsEndDateAcrossMidnight() {
        val shortCal = org.feyrel.calendar.model.CalendarAccount(id = "c1", name = "Short", colorArgb = 0xFF0000FF, defaultDurationMinutes = 15)
        val longCal = org.feyrel.calendar.model.CalendarAccount(id = "c2", name = "Long", colorArgb = 0xFFFF0000, defaultDurationMinutes = 120)
        val parsed = vm.parseQuickInput("Night shift 23:30", LocalDate.of(2026, 12, 8))
        val overridden = org.feyrel.calendar.ui.sheets.applyQuickManualOverrides(
            parsed = parsed,
            manualCalendarId = longCal.id,
            calendars = listOf(shortCal, longCal),
            manualReminderMinutes = null,
        )
        assertEquals(LocalDate.of(2026, 12, 9), overridden.endDateInclusive)
        assertEquals(java.time.LocalTime.of(1, 30), overridden.endTime)
    }

    @Test
    fun saveEvent_preservesExplicitSelectDateInsteadOfJumpingToSeriesStart() = runBlocking {
        val calendar = repo.ensureDefaultCalendar()
        val seriesStart = LocalDate.of(2026, 11, 1)
        val editedOccurrenceDate = LocalDate.of(2026, 12, 2)
        vm.selectDate(editedOccurrenceDate)

        val recurring = CalendarEvent(
            id = "evt-recurring-1",
            calendarId = calendar.id,
            title = "Daily standup",
            allDay = true,
            startDateIso = seriesStart.toString(),
            endDateIso = seriesStart.toString(),
            startEpochMillis = seriesStart.atStartOfDay(berlin).toInstant().toEpochMilli(),
            endEpochMillis = seriesStart.plusDays(1).atStartOfDay(berlin).toInstant().toEpochMilli(),
            recurrenceRule = org.feyrel.calendar.model.RecurrenceRule(
                frequency = org.feyrel.calendar.model.RecurrenceFrequency.DAILY,
            ),
        )

        var done = false
        vm.saveEvent(recurring, selectDate = editedOccurrenceDate) { done = true }
        await { done }

        assertEquals(editedOccurrenceDate, vm.selectedDate.value)
    }

    private suspend fun repoEvents() = dao.getAllEventsIncludingDeleted()
}
