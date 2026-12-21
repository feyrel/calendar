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

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRIGGER_REMINDER) return
        val scheduledTriggerMillis = if (intent.hasExtra(EXTRA_SCHEDULED_TRIGGER_MILLIS)) {
            intent.getLongExtra(EXTRA_SCHEDULED_TRIGGER_MILLIS, -1L).takeIf { it >= 0L }
        } else {
            null
        }
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MS) {
                    val app = context.applicationContext as? CalendarApplication
                    app?.repository?.onReminderAlarmFired(scheduledTriggerMillis)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Prevent receiver crash from killing the process; alarms recover on next trigger/launch.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TRIGGER_REMINDER = "org.feyrel.calendar.action.TRIGGER_REMINDER"
        const val EXTRA_SCHEDULED_TRIGGER_MILLIS = "scheduled_trigger_millis"
        private const val RECEIVER_TIMEOUT_MS = 8_000L
    }
}
