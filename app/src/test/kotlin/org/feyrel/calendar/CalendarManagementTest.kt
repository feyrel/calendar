package org.feyrel.calendar

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.local.CalendarRow
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.ui.sheets.CalendarsSheetContent
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class CalendarManagementTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun calendarsSheet_editsDefaultCalendarNameAndColor_preservingIdAndDefaultStatus() {
        val cals = mutableStateOf(
            listOf(
                CalendarAccount(id = "cal-default", name = "Personal", colorArgb = 0xFF7AA2F7, visible = true, isDefault = true),
                CalendarAccount(id = "cal-work", name = "Work", colorArgb = 0xFF9ECE6A, visible = true, isDefault = false),
            )
        )
        var lastUpdated: CalendarAccount? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CalendarsSheetContent(
                    calendars = cals.value,
                    onToggleVisible = { cal ->
                        cals.value = cals.value.map { if (it.id == cal.id) it.copy(visible = !it.visible) else it }
                    },
                    onCreateCalendar = { _, _, _ -> },
                    onUpdateCalendar = { updated ->
                        lastUpdated = updated
                        cals.value = cals.value.map { if (it.id == updated.id) updated else it }
                    },
                    onDeleteCalendar = {},
                )
            }
        }

        // Open editor for default calendar
        composeRule.onNodeWithContentDescription("Edit Personal calendar").performClick()

        // Duplicate name rejected
        composeRule.onNodeWithContentDescription("Edit calendar name input").performTextReplacement("Work")
        composeRule.onNodeWithContentDescription("Save calendar changes").performClick()
        composeRule.onNodeWithText("A calendar named \"Work\" already exists").assertIsDisplayed()

        // Valid rename + color + default duration change preserves ID, visibility, and default flag
        composeRule.onNodeWithContentDescription("Edit calendar name input").performTextReplacement("Main")
        composeRule.onNodeWithContentDescription("Calendar color Purple").performClick()
        composeRule.onNodeWithContentDescription("Default duration 30m").performClick()
        composeRule.onNodeWithContentDescription("Save calendar changes").performClick()

        assertEquals("cal-default", lastUpdated?.id)
        assertEquals("Main", lastUpdated?.name)
        assertEquals(0xFFBB9AF7L, lastUpdated?.colorArgb)
        assertEquals(30, lastUpdated?.defaultDurationMinutes)
        assertTrue(lastUpdated?.isDefault == true)
        assertTrue(lastUpdated?.visible == true)
    }

    @Test
    fun calendarsSheet_hidesCreationFormInitially_andOpensCenteredPaletteOnDemand() {
        val cals = listOf(
            CalendarAccount(id = "cal-default", name = "General", colorArgb = 0xFF7AA2F7, visible = true, isDefault = true),
        )
        var createdName: String? = null
        var createdColor: Long? = null
        var createdDuration: Int? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CalendarsSheetContent(
                    calendars = cals,
                    onToggleVisible = {},
                    onCreateCalendar = { n, c, d -> createdName = n; createdColor = c; createdDuration = d },
                    onUpdateCalendar = {},
                    onDeleteCalendar = {},
                )
            }
        }

        // Creation form is hidden initially; compact "Add calendar" action is shown
        composeRule.onNodeWithContentDescription("New calendar name input").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Add calendar").assertIsDisplayed().performClick()

        // Creation form opens on demand with named centered palette and duration selector
        composeRule.onNodeWithContentDescription("New calendar name input").assertIsDisplayed()
            .performTextReplacement("Study")
        composeRule.onNodeWithContentDescription("Calendar color Teal").performClick()
        composeRule.onNodeWithContentDescription("Default duration 45m").performClick()
        composeRule.onNodeWithContentDescription("Create calendar confirm").performClick()

        assertEquals("Study", createdName)
        assertEquals(0xFF73DACAL, createdColor)
        assertEquals(45, createdDuration)
    }

    @Test
    fun calendarsSheet_supportsCustomDefaultDuration() {
        val cals = mutableStateOf(
            listOf(
                CalendarAccount(id = "cal-default", name = "Personal", colorArgb = 0xFF7AA2F7, visible = true, isDefault = true),
            )
        )
        var lastUpdated: CalendarAccount? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CalendarsSheetContent(
                    calendars = cals.value,
                    onToggleVisible = {},
                    onCreateCalendar = { _, _, _ -> },
                    onUpdateCalendar = { updated ->
                        lastUpdated = updated
                        cals.value = cals.value.map { if (it.id == updated.id) updated else it }
                    },
                    onDeleteCalendar = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Edit Personal calendar").performClick()
        composeRule.onNodeWithContentDescription("Custom default duration").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Custom default duration minutes input")
            .performScrollTo()
            .performTextReplacement("25")
        composeRule.onNodeWithText("Apply").performScrollTo().performClick()
        composeRule.onNodeWithText("Custom (25m)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save calendar changes").performScrollTo().performClick()

        assertEquals(25, lastUpdated?.defaultDurationMinutes)
        composeRule.onNodeWithText("Default · 25m events").assertIsDisplayed()
    }

    @Test
    fun newGeneralCalendarSuggestsGreyAndOffersCustomColor() {
        var createdColor: Long? = null
        var createdDuration: Int? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                CalendarsSheetContent(
                    calendars = emptyList(),
                    onToggleVisible = {},
                    onCreateCalendar = { _, color, duration -> createdColor = color; createdDuration = duration },
                    onUpdateCalendar = {},
                    onDeleteCalendar = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Add calendar").performClick()
        composeRule.onNodeWithContentDescription("New calendar name input").performTextReplacement("General")
        composeRule.onNodeWithContentDescription("Calendar color Grey, selected").assertIsSelected()
        composeRule.onNodeWithContentDescription("Custom calendar color")
            .assertIsDisplayed()
            .also { node ->
                assertEquals(null, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text))
            }
        composeRule.onNodeWithContentDescription("Create calendar confirm").performClick()
        assertEquals(0xFF9CA3AFL, createdColor)
        assertEquals(60, createdDuration)
    }

    @Test
    fun migration3To4_addsDefaultDurationColumnWithDefault60() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE calendars (
                                id TEXT NOT NULL PRIMARY KEY,
                                name TEXT NOT NULL,
                                colorArgb INTEGER NOT NULL,
                                visible INTEGER NOT NULL,
                                isDefault INTEGER NOT NULL,
                                createdAtUtc INTEGER NOT NULL,
                                updatedAtUtc INTEGER NOT NULL,
                                deleted INTEGER NOT NULL,
                                deletedAtUtc INTEGER,
                                vectorClockJson TEXT NOT NULL,
                                dirty INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.use {
            val db = it.writableDatabase
            db.execSQL(
                "INSERT INTO calendars VALUES ('c1', 'Personal', 1, 1, 1, 100, 100, 0, NULL, '{}', 0)"
            )
            CalendarDatabase.ADD_CALENDAR_DEFAULT_DURATION.migrate(db)
            db.query("SELECT defaultDurationMinutes FROM calendars WHERE id = 'c1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(60, cursor.getInt(0))
            }
        }
    }

    @Test
    fun freshInstall_seedsGreyGeneral_andRespectsUserRenames() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("feyrel_calendar_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = CalendarRepository(db.calendarDao(), AppSettingsStore(context), ReminderScheduler(context))
            val seeded = repo.ensureDefaultCalendar()
            assertEquals("General", seeded.name)
            assertEquals(0xFF9CA3AFL, seeded.colorArgb)
            assertTrue(seeded.isDefault)

            // A user rename keeps the same default calendar.
            repo.saveCalendar(seeded.copy(name = "Life"))
            val afterRename = repo.ensureDefaultCalendar()
            assertEquals("Life", afterRename.name)
            assertEquals(1, repo.activeCalendars.first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun upgradeMigration_convertsUntouchedStockDefault_butPreservesCustomizedPersonal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("feyrel_calendar_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val db = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java).allowMainThreadQueries().build()
        try {
            // Untouched grey Personal seed (createdAt == updatedAt)
            db.calendarDao().upsertCalendar(
                CalendarRow(
                    id = CalendarRepository.DEFAULT_CALENDAR_ID,
                    name = "Personal",
                    colorArgb = 0xFF9CA3AFL,
                    visible = true,
                    isDefault = true,
                    createdAtUtc = 1000L,
                    updatedAtUtc = 1000L,
                    deleted = false,
                    deletedAtUtc = null,
                    vectorClockJson = "{}",
                    dirty = false,
                )
            )
            val repo = CalendarRepository(db.calendarDao(), AppSettingsStore(context), ReminderScheduler(context))
            val migrated = repo.ensureDefaultCalendar()
            assertEquals(CalendarRepository.DEFAULT_CALENDAR_ID, migrated.id)
            assertEquals("General", migrated.name)
            assertEquals(0xFF9CA3AFL, migrated.colorArgb)
            assertEquals(migrated, repo.ensureDefaultCalendar())
        } finally {
            db.close()
        }

        // Untouched legacy blue Personal seed (createdAt == updatedAt)
        context.getSharedPreferences("feyrel_calendar_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val dbLegacy = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java).allowMainThreadQueries().build()
        try {
            dbLegacy.calendarDao().upsertCalendar(
                CalendarRow(
                    id = CalendarRepository.LEGACY_DEFAULT_CALENDAR_ID,
                    name = "Personal",
                    colorArgb = 0xFF7AA2F7L,
                    visible = true,
                    isDefault = true,
                    createdAtUtc = 1000L,
                    updatedAtUtc = 1000L,
                    deleted = false,
                    deletedAtUtc = null,
                    vectorClockJson = "{}",
                    dirty = false,
                )
            )
            val repoLegacy = CalendarRepository(dbLegacy.calendarDao(), AppSettingsStore(context), ReminderScheduler(context))
            val migratedLegacy = repoLegacy.ensureDefaultCalendar()
            assertEquals(CalendarRepository.LEGACY_DEFAULT_CALENDAR_ID, migratedLegacy.id)
            assertEquals("General", migratedLegacy.name)
            assertEquals(0xFF9CA3AFL, migratedLegacy.colorArgb)
        } finally {
            dbLegacy.close()
        }

        // Now verify a user-customized Personal (updatedAt > createdAt) is NOT overwritten
        context.getSharedPreferences("feyrel_calendar_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val db2 = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java).allowMainThreadQueries().build()
        try {
            db2.calendarDao().upsertCalendar(
                CalendarRow(
                    id = CalendarRepository.LEGACY_DEFAULT_CALENDAR_ID,
                    name = "Personal",
                    colorArgb = 0xFF7AA2F7L,
                    visible = true,
                    isDefault = true,
                    createdAtUtc = 1000L,
                    updatedAtUtc = 2500L,
                    deleted = false,
                    deletedAtUtc = null,
                    vectorClockJson = "{}",
                    dirty = false,
                )
            )
            val repo2 = CalendarRepository(db2.calendarDao(), AppSettingsStore(context), ReminderScheduler(context))
            val kept = repo2.ensureDefaultCalendar()
            assertEquals("Personal", kept.name)
            assertEquals(0xFF7AA2F7L, kept.colorArgb)
        } finally {
            db2.close()
        }
    }
}
