package org.feyrel.calendar.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Legacy worker retained so WorkManager jobs queued by older app versions still deliver
 * cleanly if they run before the app migrates reminders to AlarmManager.
 */
class ReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val title = inputData.getString(KEY_TITLE) ?: return Result.success()
        val timeSummary = inputData.getString(KEY_TIME_SUMMARY) ?: ""
        val notifId = inputData.getInt(KEY_NOTIF_ID, title.hashCode())
        ReminderNotifier.notify(applicationContext, title, timeSummary, notifId)
        return Result.success()
    }

    companion object {
        const val CHANNEL_ID = ReminderNotifier.CHANNEL_ID
        const val KEY_TITLE = "title"
        const val KEY_TIME_SUMMARY = "time_summary"
        const val KEY_NOTIF_ID = "notif_id"

        fun ensureChannel(context: Context) = ReminderNotifier.ensureChannel(context)
    }
}
