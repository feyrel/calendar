package org.feyrel.calendar.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.feyrel.calendar.CalendarApplication

/**
 * Legacy periodic worker retained so existing installations automatically migrate queued
 * WorkManager reminders to AlarmManager on their next tick even before opening the app.
 */
class ReminderRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? CalendarApplication ?: return Result.success()
        app.reminderScheduler.cancelLegacyWorkManagerReminders()
        app.repository.rescheduleAllReminders()
        return Result.success()
    }
}
