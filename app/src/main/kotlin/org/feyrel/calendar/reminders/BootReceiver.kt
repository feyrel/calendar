package org.feyrel.calendar.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.feyrel.calendar.CalendarApplication

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in RESCHEDULE_ACTIONS) return
        val deliverMissedOngoing = action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val app = context.applicationContext as? CalendarApplication
                    app?.reminderScheduler?.cancelLegacyWorkManagerReminders()
                    app?.repository?.rescheduleAllReminders(deliverMissedOngoing = deliverMissedOngoing)
                    if (action != ACTION_EXACT_ALARM_STATE_CHANGED) {
                        app?.syncManager?.rescheduleDailySyncIfEnabled()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Prevent receiver crash from killing the process.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val RECEIVER_TIMEOUT_MS = 8_000L
        private const val ACTION_EXACT_ALARM_STATE_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

        private val RESCHEDULE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_EXACT_ALARM_STATE_CHANGED,
        )
    }
}
