package org.feyrel.calendar

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.sync.EncryptedSyncEngine
import org.feyrel.calendar.sync.InMemoryStorageProvider
import org.feyrel.calendar.sync.RoomLocalSyncStore
import org.feyrel.calendar.sync.SyncLocalState
import org.feyrel.calendar.crypto.CryptoException
import org.feyrel.calendar.crypto.KeyDerivation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryAndSyncIntegrationTest {

    private lateinit var db: CalendarDatabase
    private lateinit var repo: CalendarRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val settings = AppSettingsStore(context)
        if (!androidx.work.WorkManager.isInitialized()) {
            androidx.work.WorkManager.initialize(
                context,
                androidx.work.Configuration.Builder().build(),
            )
        }
        repo = CalendarRepository(db.calendarDao(), settings, ReminderScheduler(context), db)
    }

    @Test
    fun pageQueryIncludesOverlapsSeriesAndOptionalNextEvent() = runBlocking {
        val calendar = repo.ensureDefaultCalendar()
        val day = LocalDate.of(2026, 12, 4)
        val zone = ZoneId.of("Europe/Vienna")
        suspend fun event(id: String, start: LocalDate, end: LocalDate, recurring: Boolean = false) {
            repo.saveEvent(CalendarEvent(
                id = id, calendarId = calendar.id, title = id, allDay = true,
                startDateIso = start.toString(), endDateIso = end.toString(),
                startEpochMillis = start.atStartOfDay(zone).toInstant().toEpochMilli(),
                endEpochMillis = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                recurrenceRule = if (recurring) RecurrenceRule(RecurrenceFrequency.YEARLY) else null,
            ))
        }
        event("series", day.minusYears(20), day.minusYears(20), true)
        event("past", day.minusDays(2), day.minusDays(1))
        event("ongoing", day.minusDays(2), day)
        event("later", day.plusYears(6), day.plusYears(6))
        val page = repo.eventsInRange(day, day, zone, false).first()
        assertEquals(setOf("ongoing", "series"), page.map { it.id }.toSet())
        val agenda = repo.eventsInRange(day, day, zone, true).first()
        assertEquals(setOf("ongoing", "series", "later"), agenda.map { it.id }.toSet())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun roomPersistence_recurrenceException_icsAndJsonBackup_andEncryptedSyncRoundTrip() = runBlocking {
        val cal = repo.ensureDefaultCalendar()
        val berlin = ZoneId.of("Europe/Berlin")
        val start = ZonedDateTime.of(2026, 12, 7, 18, 0, 0, 0, berlin)

        val saved = repo.saveEvent(
            CalendarEvent(
                id = "evt-room-1",
                calendarId = cal.id,
                title = "Gym Session",
                allDay = false,
                startEpochMillis = start.toInstant().toEpochMilli(),
                endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
                startDateIso = "2026-12-07",
                endDateIso = "2026-12-07",
                startLocalTimeIso = "18:00",
                durationMinutes = 60,
                zoneId = "Europe/Berlin",
                recurrenceRule = RecurrenceRule(RecurrenceFrequency.WEEKLY, byDays = setOf("MO", "WE", "FR")),
                reminders = listOf(ReminderSpec(30)),
            )
        )

        // Cancel single Wednesday occurrence; verify Monday and Friday stay intact
        repo.cancelSingleOccurrence(saved.id, "2026-12-09")
        val active = repo.activeEvents.first()
        val occs = RecurrenceEngine.expandEvents(active, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 11), berlin)
        assertEquals(2, occs.size)
        assertEquals(listOf("2026-12-07", "2026-12-11"), occs.map { it.occurrenceDateIso })

        // Local search works
        val hits = repo.searchEvents("Gym").first()
        assertEquals(1, hits.size)

        // Export ICS & JSON backup
        val ics = repo.exportAllToIcs()
        assertTrue(ics.contains("SUMMARY:Gym Session"))
        val backupJson = repo.exportLocalBackupJson()
        assertTrue(backupJson.contains("\"Gym Session\""))

        // Sync Room store to InMemory encrypted provider and verify clean dirty state
        val provider = InMemoryStorageProvider()
        val engine = EncryptedSyncEngine()
        val init = engine.initializeOrJoinVault(provider, "room-sync-pass".toCharArray(), KeyDerivation.TEST_PROFILE)
        val outcome = engine.sync(provider, init.vault, RoomLocalSyncStore(repo), "dev-room", SyncLocalState())
        assertEquals(1, outcome.pushedEvents)
        assertEquals(0, repo.getDirtyEvents().size)

        // An acknowledgement arriving after another local edit must leave that edit pending.
        val uploaded = repo.saveEvent(saved.copy(title = "Uploaded edit"))
        val newer = repo.saveEvent(uploaded.copy(title = "Edited during upload"))
        val uploadedCalendar = repo.saveCalendar(cal.copy(name = "Uploaded calendar"))
        val newerCalendar = repo.saveCalendar(uploadedCalendar.copy(name = "Renamed during upload"))
        repo.markSyncedClean(listOf(uploadedCalendar), listOf(uploaded))
        assertEquals(listOf(newer), repo.getDirtyEvents())
        assertEquals(listOf(newerCalendar), repo.getDirtyCalendars())
        repo.markSyncedClean(listOf(newerCalendar), listOf(newer))
        assertTrue(repo.getDirtyEvents().isEmpty())
        assertTrue(repo.getDirtyCalendars().isEmpty())
    }

    @Test
    fun encryptedBackup_roundTripsAtomically_andFailureLeavesExistingDbIntact() = runBlocking {
        val cal = repo.ensureDefaultCalendar()
        val berlin = ZoneId.of("Europe/Berlin")
        val start = ZonedDateTime.of(2026, 12, 12, 14, 0, 0, 0, berlin)
        repo.saveEvent(
            CalendarEvent(
                id = "evt-secret-1",
                calendarId = cal.id,
                title = "Confidential Therapy",
                allDay = false,
                startEpochMillis = start.toInstant().toEpochMilli(),
                endEpochMillis = start.plusHours(1).toInstant().toEpochMilli(),
                startDateIso = "2026-12-12",
                endDateIso = "2026-12-12",
                startLocalTimeIso = "14:00",
                durationMinutes = 60,
                zoneId = "Europe/Berlin",
            )
        )

        val pass = "backup-passphrase-2026".toCharArray()
        val encrypted = repo.exportEncryptedBackup(pass, KeyDerivation.TEST_PROFILE)
        assertFalse(encrypted.contains("Confidential Therapy"))

        // Wrong passphrase fails BEFORE mutating existing DB
        try {
            repo.restoreEncryptedBackup(encrypted, "wrong-pass".toCharArray())
            fail("Expected WrongPassphrase")
        } catch (_: CryptoException.WrongPassphrase) {
            assertEquals(1, repo.activeEvents.first().size)
        }

        // Delete event locally, then restore from encrypted backup
        repo.deleteEventSeries("evt-secret-1")
        assertEquals(0, repo.activeEvents.first().size)

        val (cals, evts) = repo.restoreEncryptedBackup(encrypted, pass)
        assertEquals(1, cals)
        assertEquals(1, evts)
        assertEquals("Confidential Therapy", repo.activeEvents.first().single().title)
    }

    @Test
    fun searchEvents_escapesSqlLikeWildcards() = runBlocking {
        val cal = repo.ensureDefaultCalendar()
        val zone = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 15)
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        repo.saveEvent(
            CalendarEvent(
                id = "evt-percent",
                calendarId = cal.id,
                title = "100% Focus",
                allDay = true,
                startEpochMillis = start,
                endEpochMillis = end,
                startDateIso = day.toString(),
                endDateIso = day.toString(),
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-underscore",
                calendarId = cal.id,
                title = "sync_check",
                allDay = true,
                startEpochMillis = start,
                endEpochMillis = end,
                startDateIso = day.toString(),
                endDateIso = day.toString(),
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-other",
                calendarId = cal.id,
                title = "syncXcheck",
                allDay = true,
                startEpochMillis = start,
                endEpochMillis = end,
                startDateIso = day.toString(),
                endDateIso = day.toString(),
            )
        )

        assertEquals(listOf("evt-percent"), repo.searchEvents("%").first().map { it.id })
        assertEquals(listOf("evt-underscore"), repo.searchEvents("sync_check").first().map { it.id })
    }

    @Test
    fun reimportPreservesLocalEditsAndDeletions() = runBlocking {
        val file = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nUID:test\nDTSTART;VALUE=DATE:20270104\nSUMMARY:Meeting\nEND:VEVENT\nEND:VCALENDAR"
        val event = repo.importFromIcs(file).events.single()
        repo.saveEvent(event.copy(title = "Edited"))
        val duplicate = repo.importFromIcs(file)
        assertTrue(duplicate.events.isEmpty())
        assertEquals(1, duplicate.warnings.size)
        assertEquals("Edited", repo.getEventsByIds(listOf(event.id)).single().title)
        repo.deleteEventSeries(event.id)
        assertTrue(repo.importFromIcs(file).events.isEmpty())
        assertTrue(repo.getEventsByIds(listOf(event.id)).single().deleted)
    }

    @Test
    fun invalidBackupLeavesEventsInTheirOriginalCalendar() = runBlocking {
        val cal = repo.ensureDefaultCalendar()
        val event = repo.saveEvent(CalendarEvent(
            id = "existing", title = "Keep", calendarId = cal.id, allDay = true,
            startDateIso = "2027-01-04", endDateIso = "2027-01-04", startEpochMillis = 0, endEpochMillis = 1,
        ))
        val bundle = org.feyrel.calendar.model.LocalBackupBundle(
            exportedAtUtc = 1, calendars = emptyList(), events = listOf(event.copy(calendarId = "missing")),
        )
        for (invalid in listOf(bundle, bundle.copy(events = listOf(event, event)))) {
            val json = org.feyrel.calendar.model.BackupCodec.encode(invalid)
            assertTrue(runCatching { repo.restoreLocalBackupJson(json) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(cal.id, repo.getEventsByIds(listOf(event.id)).single().calendarId)
        }
    }

    @Test
    fun exportCalendarToIcs_exportsOnlySelectedCalendarEventsAndName() = runBlocking {
        val personal = repo.ensureDefaultCalendar()
        val work = repo.saveCalendar(
            org.feyrel.calendar.model.CalendarAccount(
                id = "cal-work",
                name = "Work",
                colorArgb = 0xFF22C55E,
                visible = true,
                isDefault = false,
            )
        )

        repo.saveEvent(
            CalendarEvent(
                id = "evt-personal",
                calendarId = personal.id,
                title = "Family Dinner",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-05",
                endDateIso = "2027-01-05",
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-work-active",
                calendarId = work.id,
                title = "Sprint Planning",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-06",
                endDateIso = "2027-01-06",
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-work-deleted",
                calendarId = work.id,
                title = "Cancelled Sync",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-07",
                endDateIso = "2027-01-07",
            )
        )
        repo.deleteEventSeries("evt-work-deleted")

        val workIcs = repo.exportCalendarToIcs(work.id)
        assertTrue(workIcs.contains("X-WR-CALNAME:Work"))
        assertTrue(workIcs.contains("SUMMARY:Sprint Planning"))
        assertFalse(workIcs.contains("SUMMARY:Family Dinner"))
        assertFalse(workIcs.contains("SUMMARY:Cancelled Sync"))

        val allIcs = repo.exportAllToIcs()
        assertTrue(allIcs.contains("X-WR-CALNAME:Feyrel Calendar"))
        assertTrue(allIcs.contains("SUMMARY:Family Dinner"))
        assertTrue(allIcs.contains("SUMMARY:Sprint Planning"))
        assertFalse(allIcs.contains("SUMMARY:Cancelled Sync"))
    }

    @Test
    fun icsExportAllAndImportRestoresCalendarsAndAssignments() = runBlocking {
        val general = repo.ensureDefaultCalendar()
        val work = repo.saveCalendar(
            org.feyrel.calendar.model.CalendarAccount(
                id = "cal-work-export",
                name = "Work",
                colorArgb = 0xFF3B82F6,
                visible = true,
                isDefault = false,
            )
        )
        val study = repo.saveCalendar(
            org.feyrel.calendar.model.CalendarAccount(
                id = "cal-study-export",
                name = "Study",
                colorArgb = 0xFF10B981,
                visible = true,
                isDefault = false,
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-general",
                calendarId = general.id,
                title = "Groceries",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-05",
                endDateIso = "2027-01-05",
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-work",
                calendarId = work.id,
                title = "hello",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-06",
                endDateIso = "2027-01-06",
            )
        )
        repo.saveEvent(
            CalendarEvent(
                id = "evt-study",
                calendarId = study.id,
                title = "bye",
                allDay = true,
                startEpochMillis = 0L,
                endEpochMillis = 1L,
                startDateIso = "2027-01-07",
                endDateIso = "2027-01-07",
            )
        )

        val exportedIcs = repo.exportAllToIcs()

        // Import into a brand-new database (simulating another device / Dual App)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val freshDb = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val freshRepo = CalendarRepository(
                freshDb.calendarDao(),
                AppSettingsStore(context),
                ReminderScheduler(context),
                freshDb,
            )
            val freshDefault = freshRepo.ensureDefaultCalendar()

            val imported = freshRepo.importFromIcs(exportedIcs)
            assertEquals(3, imported.events.size)
            assertTrue(imported.warnings.isEmpty())

            val calendars = freshRepo.activeCalendars.first()
            assertEquals(3, calendars.size)
            val importedWork = calendars.single { it.name == "Work" }
            val importedStudy = calendars.single { it.name == "Study" }
            assertEquals(0xFF3B82F6L, importedWork.colorArgb)
            assertEquals(0xFF10B981L, importedStudy.colorArgb)
            assertFalse(importedWork.isDefault)
            assertFalse(importedStudy.isDefault)

            val eventsById = freshRepo.activeEvents.first().associateBy { it.id }
            assertEquals(freshDefault.id, eventsById.getValue("evt-general").calendarId)
            assertEquals(importedWork.id, eventsById.getValue("evt-work").calendarId)
            assertEquals(importedStudy.id, eventsById.getValue("evt-study").calendarId)
        } finally {
            freshDb.close()
        }
    }

    @Test
    fun icsImportMatchesExistingCalendarByNameWithoutDuplicates() = runBlocking {
        val existingWork = repo.saveCalendar(
            org.feyrel.calendar.model.CalendarAccount(
                id = "local-work-id",
                name = "Work",
                colorArgb = 0xFFEF4444,
                visible = true,
                isDefault = false,
            )
        )
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "BEGIN:VEVENT",
            "UID:evt-remote-work",
            "DTSTART;VALUE=DATE:20270201",
            "SUMMARY:Quarterly Sync",
            "X-FEYREL-CALENDAR-ID:remote-work-id",
            "X-FEYREL-CALENDAR-NAME:work",
            "X-FEYREL-CALENDAR-COLOR:#FF3B82F6",
            "END:VEVENT",
            "END:VCALENDAR",
        ).joinToString("\r\n")

        val imported = repo.importFromIcs(ics)
        assertEquals(1, imported.events.size)
        assertEquals(existingWork.id, imported.events.single().calendarId)
        assertEquals(1, repo.activeCalendars.first().count { it.name.equals("Work", ignoreCase = true) })
    }
}
