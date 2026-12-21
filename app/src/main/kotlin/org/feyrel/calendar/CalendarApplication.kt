package org.feyrel.calendar

import android.app.Application
import androidx.work.Configuration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.reminders.ReminderNotifier
import org.feyrel.calendar.reminders.ReminderScheduler
import org.feyrel.calendar.sync.AppSyncManager
import org.feyrel.calendar.sync.KeystoreSecretStore

class CalendarApplication : Application(), Configuration.Provider {

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    lateinit var database: CalendarDatabase
        private set
    lateinit var settingsStore: AppSettingsStore
        private set
    lateinit var reminderScheduler: ReminderScheduler
        private set
    lateinit var repository: CalendarRepository
        private set
    val secretStore: KeystoreSecretStore by lazy { KeystoreSecretStore(this) }
    val syncManager: AppSyncManager by lazy {
        AppSyncManager(this, repository, settingsStore, secretStore, database)
    }

    override fun onCreate() {
        super.onCreate()
        database = CalendarDatabase.getInstance(this)
        settingsStore = AppSettingsStore(this)
        AppIconManager.restoreLegacyLimeChoice(this, settingsStore.settings.value.appIcon)
        reminderScheduler = ReminderScheduler(this)
        repository = CalendarRepository(database.calendarDao(), settingsStore, reminderScheduler, database)
        appScope.launch {
            ReminderNotifier.ensureChannel(this@CalendarApplication)
            repository.ensureDefaultCalendar()
            reminderScheduler.cancelLegacyWorkManagerReminders()
        }
    }
}
