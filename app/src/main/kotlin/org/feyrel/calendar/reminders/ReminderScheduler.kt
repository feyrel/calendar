package org.feyrel.calendar.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.WorkManager
import org.feyrel.calendar.R
import org.feyrel.calendar.activeLocale
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.ui.formatReminderDateTime
import org.feyrel.calendar.wrapContextForLocale
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReminderScheduler(
    private val context: Context,
    private val notifier: (title: String, timeSummary: String, notificationId: Int) -> Boolean = { title, summary, id ->
        ReminderNotifier.notify(context, title, summary, id)
    },
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun scheduleNext(
        events: List<CalendarEvent>,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        deliverMissedOngoing: Boolean = false,
    ) {
        val delivered = loadAndPruneDelivered(now)
        val savedTrigger = readNextTriggerMillis()
        val shouldRecoverMissed = savedTrigger != null && if (deliverMissedOngoing) {
            savedTrigger <= now.toEpochMilli()
        } else {
            savedTrigger < now.toEpochMilli() - RECENT_GRACE_MILLIS
        }
        var maxSkippedTrigger: Instant? = null
        if (shouldRecoverMissed) {
            val windowStart = Instant.ofEpochMilli(
                maxOf(savedTrigger!! - RECENT_GRACE_MILLIS, now.toEpochMilli() - MISSED_LOOKBACK_MILLIS),
            )
            val windowEnd = now.plusMillis(EARLY_SLOP_MILLIS)
            val missed = remindersInWindow(events, windowStart, windowEnd, zone)
                .filter { it.key !in delivered && it.occurrence.endZoned.toInstant().isAfter(now) }
            if (missed.isNotEmpty()) {
                var deliveredAny = false
                for (reminder in missed) {
                    if (postReminder(reminder)) {
                        delivered[reminder.key] = reminder.trigger.toEpochMilli()
                        deliveredAny = true
                    } else if (maxSkippedTrigger == null || reminder.trigger > maxSkippedTrigger) {
                        maxSkippedTrigger = reminder.trigger
                    }
                }
                if (deliveredAny) {
                    saveDelivered(delivered)
                }
            }
        }

        val baseSearchFrom = now.minusMillis(RECENT_GRACE_MILLIS)
        val searchFrom = maxSkippedTrigger?.plusMillis(1)?.let { maxOf(baseSearchFrom, it) } ?: baseSearchFrom
        val next = findNextReminder(events, searchFrom, delivered.keys, zone)
        if (next == null) {
            cancelAlarm()
            clearNextTriggerMillis()
            return
        }

        val triggerAtMillis = maxOf(next.trigger.toEpochMilli(), now.toEpochMilli())
        armAlarm(triggerAtMillis = triggerAtMillis, scheduledTriggerMillis = next.trigger.toEpochMilli())
        saveNextTriggerMillis(next.trigger.toEpochMilli())
    }

    fun dispatchDueAndScheduleNext(
        events: List<CalendarEvent>,
        scheduledTriggerMillis: Long?,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val delivered = loadAndPruneDelivered(now)
        val anchorMillis = scheduledTriggerMillis?.coerceAtMost(now.toEpochMilli()) ?: now.toEpochMilli()
        val windowStartMillis = maxOf(
            anchorMillis - RECENT_GRACE_MILLIS,
            now.toEpochMilli() - MISSED_LOOKBACK_MILLIS,
        )
        val windowStart = Instant.ofEpochMilli(windowStartMillis)
        val windowEnd = now.plusMillis(EARLY_SLOP_MILLIS)

        val due = remindersInWindow(events, windowStart, windowEnd, zone)
            .filter { it.key !in delivered }

        var dispatched = 0
        var maxSkippedTrigger: Instant? = null
        for (reminder in due) {
            if (postReminder(reminder)) {
                delivered[reminder.key] = reminder.trigger.toEpochMilli()
                dispatched++
            } else if (maxSkippedTrigger == null || reminder.trigger > maxSkippedTrigger) {
                maxSkippedTrigger = reminder.trigger
            }
        }
        if (dispatched > 0) {
            saveDelivered(delivered)
        }

        val nextSearchFrom = maxSkippedTrigger?.plusMillis(1)?.let { maxOf(now, it) } ?: now
        val next = findNextReminder(events, nextSearchFrom, delivered.keys, zone)
        if (next == null) {
            cancelAlarm()
            clearNextTriggerMillis()
        } else {
            val triggerAtMillis = maxOf(next.trigger.toEpochMilli(), now.toEpochMilli())
            armAlarm(triggerAtMillis = triggerAtMillis, scheduledTriggerMillis = next.trigger.toEpochMilli())
            saveNextTriggerMillis(next.trigger.toEpochMilli())
        }
        return dispatched
    }

    /** Cancel reminder work left behind by older WorkManager-based versions. */
    fun cancelLegacyWorkManagerReminders() {
        if (prefs.getBoolean(KEY_LEGACY_WM_CANCELLED, false)) return
        val cancelled = runCatching {
            val wm = WorkManager.getInstance(appContext)
            wm.cancelAllWorkByTag(LEGACY_TAG_ALL_REMINDERS)
            wm.cancelUniqueWork(LEGACY_REFRESH_WORK_NAME)
        }.isSuccess
        if (cancelled) {
            prefs.edit().putBoolean(KEY_LEGACY_WM_CANCELLED, true).commit()
        }
    }

    private fun postReminder(reminder: ScheduledReminder): Boolean {
        val occ = reminder.occurrence
        val use24Hour = AppSettingsStore.readUse24HourTime(appContext)
        val localized = wrapContextForLocale(appContext)
        val summary = if (occ.allDay) {
            localized.getString(R.string.notification_all_day_on, occ.startDate.toString())
        } else {
            formatReminderDateTime(occ.startZoned, use24Hour, activeLocale(localized))
        }
        return notifier(occ.title, summary, reminder.notificationId)
    }

    private fun armAlarm(triggerAtMillis: Long, scheduledTriggerMillis: Long) {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildAlarmPendingIntent(scheduledTriggerMillis)
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                return
            } catch (_: SecurityException) {
                // Fall back to an inexact idle-allowed alarm if exact permission was revoked concurrently.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }

    private fun cancelAlarm() {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val existing = PendingIntent.getBroadcast(
            appContext,
            ALARM_REQUEST_CODE,
            alarmIntent(scheduledTriggerMillis = null),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    private fun buildAlarmPendingIntent(scheduledTriggerMillis: Long): PendingIntent =
        PendingIntent.getBroadcast(
            appContext,
            ALARM_REQUEST_CODE,
            alarmIntent(scheduledTriggerMillis),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun alarmIntent(scheduledTriggerMillis: Long?): Intent =
        Intent(appContext, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_TRIGGER_REMINDER
            if (scheduledTriggerMillis != null) {
                putExtra(ReminderReceiver.EXTRA_SCHEDULED_TRIGGER_MILLIS, scheduledTriggerMillis)
            }
        }

    private fun loadAndPruneDelivered(now: Instant): MutableMap<String, Long> {
        val cutoff = now.toEpochMilli() - DELIVERED_RETENTION_MILLIS
        val raw = prefs.getStringSet(KEY_DELIVERED, emptySet()).orEmpty()
        val kept = mutableMapOf<String, Long>()
        var pruned = false
        for (entry in raw) {
            val sep = entry.lastIndexOf('\t')
            if (sep <= 0) {
                pruned = true
                continue
            }
            val key = entry.substring(0, sep)
            val ts = entry.substring(sep + 1).toLongOrNull()
            if (ts == null || ts < cutoff) {
                pruned = true
            } else {
                kept[key] = ts
            }
        }
        if (pruned) {
            saveDelivered(kept)
        }
        return kept
    }

    private fun saveDelivered(delivered: Map<String, Long>) {
        val encoded = delivered.entries.mapTo(HashSet(delivered.size)) { (k, ts) -> "$k\t$ts" }
        prefs.edit().putStringSet(KEY_DELIVERED, encoded).commit()
    }

    private fun readNextTriggerMillis(): Long? =
        if (prefs.contains(KEY_NEXT_TRIGGER_MILLIS)) prefs.getLong(KEY_NEXT_TRIGGER_MILLIS, 0L) else null

    private fun saveNextTriggerMillis(triggerMillis: Long) {
        prefs.edit().putLong(KEY_NEXT_TRIGGER_MILLIS, triggerMillis).commit()
    }

    private fun clearNextTriggerMillis() {
        prefs.edit().remove(KEY_NEXT_TRIGGER_MILLIS).commit()
    }

    companion object {
        private const val PREFS_NAME = "feyrel_calendar_reminders_state"
        private const val KEY_DELIVERED = "delivered_keys"
        private const val KEY_NEXT_TRIGGER_MILLIS = "next_trigger_millis"
        private const val KEY_LEGACY_WM_CANCELLED = "legacy_wm_reminders_cancelled"
        private const val ALARM_REQUEST_CODE = 41001
        private const val RECENT_GRACE_MILLIS = 60_000L
        private const val EARLY_SLOP_MILLIS = 5_000L
        private const val MISSED_LOOKBACK_MILLIS = 24L * 60 * 60 * 1000
        private const val DELIVERED_RETENTION_MILLIS = 48L * 60 * 60 * 1000

        internal const val LEGACY_TAG_ALL_REMINDERS = "feyrel_calendar_all_reminders"
        internal const val LEGACY_REFRESH_WORK_NAME = "calendar-reminder-refresh"
    }
}

internal data class ScheduledReminder(
    val occurrence: EventOccurrence,
    val minutesBefore: Int,
    val trigger: Instant,
) {
    val key: String
        get() = "${occurrence.event.id}|${occurrence.occurrenceDateIso}|$minutesBefore|${trigger.toEpochMilli()}"

    val notificationId: Int
        get() = "rem_${occurrence.event.id}_${occurrence.occurrenceDateIso}_$minutesBefore".hashCode()
}

private val RECURRING_SEARCH_WINDOWS_DAYS = longArrayOf(30L, 370L, 1850L)

internal fun remindersInWindow(
    events: List<CalendarEvent>,
    from: Instant,
    to: Instant,
    zone: ZoneId,
): List<ScheduledReminder> {
    if (to < from) return emptyList()
    return buildList {
        for (event in events) {
            if (event.deleted) continue
            addAll(remindersForEventInWindow(event, from, to, zone))
        }
    }.sortedWith(
        compareBy<ScheduledReminder> { it.trigger }
            .thenBy { it.occurrence.event.id }
            .thenBy { it.minutesBefore },
    )
}

internal fun findNextReminder(
    events: List<CalendarEvent>,
    from: Instant,
    deliveredKeys: Set<String>,
    zone: ZoneId,
): ScheduledReminder? {
    var best: ScheduledReminder? = null
    for (event in events) {
        if (event.deleted) continue
        val candidate = findNextReminderForEvent(event, from, deliveredKeys, best?.trigger, zone)
        if (candidate != null && (best == null || candidate.trigger < best.trigger)) {
            best = candidate
        }
    }
    return best
}

private fun findNextReminderForEvent(
    event: CalendarEvent,
    from: Instant,
    deliveredKeys: Set<String>,
    upperBound: Instant?,
    zone: ZoneId,
): ScheduledReminder? {
    val offsets = reminderOffsets(event)
    if (offsets.isEmpty()) return null

    if (event.recurrenceRule == null) {
        val date = if (event.allDay) {
            runCatching { LocalDate.parse(event.startDateIso) }.getOrNull() ?: return null
        } else {
            Instant.ofEpochMilli(event.startEpochMillis).atZone(zone).toLocalDate()
        }
        val occurrences = runCatching { RecurrenceEngine.expandSingleEvent(event, date, date, zone) }.getOrDefault(emptyList())
        var best: ScheduledReminder? = null
        for (occurrence in occurrences) {
            for (spec in occurrence.reminders) {
                val trigger = occurrence.startZoned.toInstant().minusSeconds(spec.minutesBefore * 60L)
                if (trigger < from) continue
                if (upperBound != null && trigger >= upperBound) continue
                val reminder = ScheduledReminder(occurrence, spec.minutesBefore, trigger)
                if (reminder.key in deliveredKeys) continue
                if (best == null || reminder.trigger < best.trigger) {
                    best = reminder
                }
            }
        }
        return best
    }

    if (event.reminders.isEmpty()) {
        // Only exception overrides carry reminders; check those dates directly instead of expanding 5 years.
        var best: ScheduledReminder? = null
        for (exc in event.exceptions) {
            if (exc.overrideReminders.isNullOrEmpty()) continue
            val excDate = runCatching { LocalDate.parse(exc.overrideStartDateIso ?: exc.originalDateIso) }.getOrNull()
                ?: continue
            val occurrences = runCatching {
                RecurrenceEngine.expandSingleEvent(event, excDate.minusDays(1), excDate.plusDays(1), zone)
            }.getOrDefault(emptyList())
            for (occurrence in occurrences) {
                for (spec in occurrence.reminders) {
                    val trigger = occurrence.startZoned.toInstant().minusSeconds(spec.minutesBefore * 60L)
                    if (trigger < from) continue
                    if (upperBound != null && trigger >= upperBound) continue
                    val reminder = ScheduledReminder(occurrence, spec.minutesBefore, trigger)
                    if (reminder.key in deliveredKeys) continue
                    if (best == null || reminder.trigger < best.trigger) {
                        best = reminder
                    }
                }
            }
        }
        return best
    }

    var searchStart = from
    for (horizonDays in RECURRING_SEARCH_WINDOWS_DAYS) {
        val rawEnd = from.plus(Duration.ofDays(horizonDays))
        val windowEnd = if (upperBound != null && upperBound < rawEnd) upperBound else rawEnd
        if (windowEnd < searchStart) return null
        val candidates = remindersForEventInWindow(event, searchStart, windowEnd, zone)
            .filter { it.key !in deliveredKeys && (upperBound == null || it.trigger < upperBound) }
        val earliest = candidates.minByOrNull { it.trigger }
        if (earliest != null) return earliest
        if (upperBound != null && windowEnd == upperBound) return null
        searchStart = windowEnd
    }
    // Seek straight to a distant series. Cover one full interval per possible
    // cancellation, plus a partial period and a complete period for weekly BYDAY.
    val rule = requireNotNull(event.recurrenceRule)
    val periodDays = rule.interval.toLong() * when (rule.frequency) {
        RecurrenceFrequency.DAILY -> 1
        RecurrenceFrequency.WEEKLY -> 7
        RecurrenceFrequency.MONTHLY -> 31
        RecurrenceFrequency.YEARLY -> 366
    }
    val first = LocalDate.parse(event.startDateIso).atStartOfDay(zone).toInstant()
        .minusSeconds(offsets.max() * 60L).minus(Duration.ofDays(2))
    val anchor = maxOf(first, searchStart)
    val bound = minOf(upperBound ?: Instant.ofEpochMilli(Long.MAX_VALUE), Instant.ofEpochMilli(Long.MAX_VALUE))
    if (anchor > bound) return null
    val availableDays = Duration.between(anchor, bound).toDays()
    val periods = event.exceptions.size.toLong() + 2
    val end = if (periodDays > availableDays / periods) bound
        else minOf(bound, anchor.plus(Duration.ofDays(periodDays * periods + 4)))
    val regular = remindersForEventInWindow(event, anchor, end, zone)
        .filterNot { it.key in deliveredKeys }.minByOrNull { it.trigger }
    // A moved exception may precede the series or follow the final regular occurrence.
    var best = regular
    for (exception in event.exceptions) {
        val date = exception.overrideStartDateIso?.let { LocalDate.parse(it) } ?: continue
        val midnight = date.atStartOfDay(zone).toInstant()
        val left = maxOf(searchStart, midnight.minusSeconds(offsets.max() * 60L).minus(Duration.ofDays(2)))
        val right = minOf(best?.trigger ?: bound, midnight.plus(Duration.ofDays(3)))
        if (right < left || (left >= anchor && right <= end)) continue
        val moved = remindersForEventInWindow(event, left, right, zone)
            .filterNot { it.key in deliveredKeys }.minByOrNull { it.trigger }
        if (moved != null) best = moved
    }
    return best
}

private fun remindersForEventInWindow(
    event: CalendarEvent,
    from: Instant,
    to: Instant,
    zone: ZoneId,
): List<ScheduledReminder> {
    if (event.deleted || to < from) return emptyList()
    val offsets = reminderOffsets(event)
    if (offsets.isEmpty()) return emptyList()
    val minLeadSeconds = offsets.min() * 60L
    val maxLeadSeconds = offsets.max() * 60L
    val first: LocalDate
    val last: LocalDate
    if (event.recurrenceRule != null) {
        first = from.plusSeconds(minLeadSeconds).atZone(zone).toLocalDate().minusDays(1)
        last = to.plusSeconds(maxLeadSeconds).atZone(zone).toLocalDate().plusDays(1)
    } else if (event.allDay) {
        first = runCatching { LocalDate.parse(event.startDateIso) }.getOrNull() ?: return emptyList()
        last = first
    } else {
        first = Instant.ofEpochMilli(event.startEpochMillis).atZone(zone).toLocalDate()
        last = first
    }
    val occurrences = runCatching { RecurrenceEngine.expandSingleEvent(event, first, last, zone) }
        .getOrDefault(emptyList())
    return buildList {
        for (occurrence in occurrences) {
            val seenOffsets = HashSet<Int>(occurrence.reminders.size)
            for (spec in occurrence.reminders) {
                if (!seenOffsets.add(spec.minutesBefore)) continue
                val trigger = occurrence.startZoned.toInstant().minusSeconds(spec.minutesBefore * 60L)
                if (trigger < from || trigger > to) continue
                add(ScheduledReminder(occurrence, spec.minutesBefore, trigger))
            }
        }
    }
}

private fun reminderOffsets(event: CalendarEvent): List<Int> =
    (event.reminders + event.exceptions.flatMap { it.overrideReminders.orEmpty() })
        .map { it.minutesBefore }
        .distinct()

internal fun upcomingReminders(event: CalendarEvent, now: Instant, zone: ZoneId): List<ScheduledReminder> {
    if (event.deleted) return emptyList()
    val horizon = now.plus(Duration.ofDays(30))
    return if (event.recurrenceRule != null) {
        remindersForEventInWindow(event, now, horizon, zone)
    } else {
        remindersForEventInWindow(event, now, Instant.MAX, zone)
    }
}
