package org.feyrel.calendar

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.SyncSchedule
import org.feyrel.calendar.data.prefs.SyncScheduleMode
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.sync.AppSyncManager
import org.feyrel.calendar.sync.KeystoreSecretStore
import org.feyrel.calendar.sync.SyncProviderKind
import org.feyrel.calendar.sync.nextDailySyncDelayMillis
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncScheduleTest {

    private lateinit var context: Context
    private lateinit var db: CalendarDatabase
    private lateinit var settings: AppSettingsStore
    private lateinit var repo: CalendarRepository
    private lateinit var workManager: WorkManager

    private val fixedZone = ZoneId.of("Europe/Vienna")
    private val fixedInstant = ZonedDateTime.of(2027, 1, 10, 10, 0, 0, 0, fixedZone).toInstant()
    private val fixedClock = Clock.fixed(fixedInstant, fixedZone)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        workManager = WorkManager.getInstance(context)
        workManager.cancelAllWork().result.get()
        db = Room.inMemoryDatabaseBuilder(context, CalendarDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settings = AppSettingsStore(context)
        repo = CalendarRepository(db.calendarDao(), settings, ReminderScheduler(context), db)
    }

    @After
    fun tearDown() {
        workManager.cancelAllWork().result.get()
        db.close()
    }

    @Test
    fun settingsStore_persistsAndClampsSyncSchedule() {
        assertEquals(SyncSchedule.Default, settings.settings.value.syncSchedule)

        settings.setSyncSchedule(
            SyncSchedule(
                mode = SyncScheduleMode.INTERVAL,
                intervalMinutes = 0,
                dailyHour = 25,
                dailyMinute = -5,
            ),
        )
        val clamped = settings.settings.value.syncSchedule
        assertEquals(SyncScheduleMode.INTERVAL, clamped.mode)
        assertEquals(1, clamped.intervalMinutes)
        assertEquals(23, clamped.dailyHour)
        assertEquals(0, clamped.dailyMinute)

        settings.setSyncSchedule(
            SyncSchedule(
                mode = SyncScheduleMode.DAILY,
                intervalMinutes = 2000,
                dailyHour = 7,
                dailyMinute = 30,
            ),
        )
        val reloaded = AppSettingsStore(context).settings.value.syncSchedule
        assertEquals(SyncScheduleMode.DAILY, reloaded.mode)
        assertEquals(1440, reloaded.intervalMinutes)
        assertEquals(7, reloaded.dailyHour)
        assertEquals(30, reloaded.dailyMinute)

        settings.setSyncSchedule(reloaded.copy(mode = SyncScheduleMode.MANUAL))
        assertEquals(SyncScheduleMode.MANUAL, AppSettingsStore(context).settings.value.syncSchedule.mode)
    }

    @Test
    fun nextDailySyncDelayMillis_handlesSameDayNextDayBoundaryAndEarlyWorkerGuard() {
        val morning = ZonedDateTime.of(2027, 1, 10, 10, 0, 0, 0, fixedZone)
        assertEquals(
            Duration.ofHours(12).toMillis(),
            nextDailySyncDelayMillis(morning, hour = 22, minute = 0),
        )
        assertEquals(
            Duration.ofHours(22).toMillis(),
            nextDailySyncDelayMillis(morning, hour = 8, minute = 0),
        )
        // Exact boundary rolls to next day.
        assertEquals(
            Duration.ofHours(24).toMillis(),
            nextDailySyncDelayMillis(morning, hour = 10, minute = 0),
        )
        // Early worker execution (e.g. 5m before target) skips today to avoid double sync.
        assertEquals(
            Duration.ofHours(24).plusMinutes(5).toMillis(),
            nextDailySyncDelayMillis(morning, hour = 10, minute = 5, minAdvance = Duration.ofMinutes(15)),
        )
        // DST spring-forward (2027-03-28 in Europe/Vienna is a 23-hour day).
        val beforeSpringDst = ZonedDateTime.of(2027, 3, 27, 22, 0, 0, 0, fixedZone)
        assertEquals(
            Duration.ofHours(23).toMillis(),
            nextDailySyncDelayMillis(beforeSpringDst, hour = 22, minute = 0),
        )
    }

    @Test
    fun appSyncManager_schedulesAndCancelsWorkAccordingToSyncSchedule() = runBlocking {
        val mgr = AppSyncManager(
            context = context,
            repository = repo,
            settingsStore = settings,
            secretStore = KeystoreSecretStore(context),
            database = db,
            clock = fixedClock,
            zoneProvider = { fixedZone },
        )

        // When disconnected, nothing is scheduled.
        settings.setSyncSchedule(SyncSchedule(mode = SyncScheduleMode.INTERVAL, intervalMinutes = 30))
        mgr.rescheduleSyncIfEnabled()
        assertTrue(activeWorkInfos(AppSyncManager.PERIODIC_SYNC_WORK).isEmpty())
        assertTrue(activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK).isEmpty())

        // Enable sync.
        repo.saveSyncState(
            SyncStateRow(id = 1, enabled = true, providerType = SyncProviderKind.WEBDAV.name),
        )

        // INTERVAL >= 15m uses PeriodicWork.
        settings.setSyncSchedule(SyncSchedule(mode = SyncScheduleMode.INTERVAL, intervalMinutes = 60))
        mgr.rescheduleSyncIfEnabled()
        val periodic = activeWorkInfos(AppSyncManager.PERIODIC_SYNC_WORK)
        assertEquals(1, periodic.size)
        assertEquals(TimeUnit.MINUTES.toMillis(60), periodic.single().periodicityInfo?.repeatIntervalMillis)
        assertTrue(activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK).isEmpty())
        // Worker success does not chain extra one-time work for periodic >= 15m.
        mgr.scheduleNextAfterWorkerSuccess()
        assertTrue(activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK).isEmpty())

        // INTERVAL < 15m (e.g. 1 min) uses chained OneTimeWork and cancels PeriodicWork.
        settings.setSyncSchedule(SyncSchedule(mode = SyncScheduleMode.INTERVAL, intervalMinutes = 1))
        mgr.rescheduleSyncIfEnabled()
        assertTrue(activeWorkInfos(AppSyncManager.PERIODIC_SYNC_WORK).isEmpty())
        val shortOneTime = activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK)
        assertEquals(1, shortOneTime.size)
        assertEquals(TimeUnit.MINUTES.toMillis(1), shortOneTime.single().initialDelayMillis)
        mgr.scheduleNextAfterWorkerSuccess()
        assertTrue(activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK).isNotEmpty())

        // DAILY uses OneTimeWork scheduled for the next target clock time.
        settings.setSyncSchedule(
            SyncSchedule(mode = SyncScheduleMode.DAILY, dailyHour = 22, dailyMinute = 0),
        )
        mgr.rescheduleSyncIfEnabled()
        assertTrue(activeWorkInfos(AppSyncManager.PERIODIC_SYNC_WORK).isEmpty())
        val dailyOneTime = activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK)
        assertEquals(1, dailyOneTime.size)
        assertEquals(Duration.ofHours(12).toMillis(), dailyOneTime.single().initialDelayMillis)

        // MANUAL cancels everything.
        settings.setSyncSchedule(SyncSchedule(mode = SyncScheduleMode.MANUAL))
        mgr.rescheduleSyncIfEnabled()
        assertTrue(activeWorkInfos(AppSyncManager.PERIODIC_SYNC_WORK).isEmpty())
        assertTrue(activeWorkInfos(AppSyncManager.SCHEDULED_SYNC_WORK).isEmpty())
    }

    private fun activeWorkInfos(uniqueName: String): List<WorkInfo> =
        workManager.getWorkInfosForUniqueWork(uniqueName).get()
            .filter { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
}
