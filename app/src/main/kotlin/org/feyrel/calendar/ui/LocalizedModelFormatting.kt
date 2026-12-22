package org.feyrel.calendar.ui

import android.content.Context
import org.feyrel.calendar.R
import org.feyrel.calendar.activeLocale
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

fun CalendarAccount.localizedDisplayName(context: Context): String =
    if (isDefault && name == CalendarRepository.DEFAULT_CALENDAR_NAME) {
        context.getString(R.string.default_calendar_name)
    } else {
        name
    }

fun DayOfWeek.localizedShortLabel(locale: Locale): String =
    getDisplayName(TextStyle.SHORT_STANDALONE, locale).capitalizeFirst(locale)

fun RecurrenceFrequency.localizedLabel(context: Context): String = when (this) {
    RecurrenceFrequency.DAILY -> context.getString(R.string.freq_daily)
    RecurrenceFrequency.WEEKLY -> context.getString(R.string.freq_weekly)
    RecurrenceFrequency.MONTHLY -> context.getString(R.string.freq_monthly)
    RecurrenceFrequency.YEARLY -> context.getString(R.string.freq_yearly)
}

fun RecurrenceRule.localizedSummary(context: Context): String {
    val locale = activeLocale(context)
    val res = context.resources
    val freqText = when (frequency) {
        RecurrenceFrequency.DAILY -> if (interval == 1) {
            context.getString(R.string.freq_daily)
        } else {
            res.getQuantityString(R.plurals.recurrence_every_days, interval, interval)
        }
        RecurrenceFrequency.WEEKLY -> {
            val base = if (interval == 1) {
                context.getString(R.string.freq_weekly)
            } else {
                res.getQuantityString(R.plurals.recurrence_every_weeks, interval, interval)
            }
            val days = dayOfWeeks().sortedBy { it.value }
            if (days.isNotEmpty()) {
                val joined = days.joinToString(", ") { it.localizedShortLabel(locale) }
                context.getString(R.string.recurrence_on_days_suffix, base, joined)
            } else {
                base
            }
        }
        RecurrenceFrequency.MONTHLY -> if (interval == 1) {
            context.getString(R.string.freq_monthly)
        } else {
            res.getQuantityString(R.plurals.recurrence_every_months, interval, interval)
        }
        RecurrenceFrequency.YEARLY -> if (interval == 1) {
            context.getString(R.string.freq_yearly)
        } else {
            res.getQuantityString(R.plurals.recurrence_every_years, interval, interval)
        }
    }
    return buildString {
        append(freqText)
        count?.let {
            val times = res.getQuantityString(R.plurals.recurrence_count_times, it, it)
            append(' ')
            append(context.getString(R.string.recurrence_count_suffix, times))
        }
        untilDateIso?.let {
            append(' ')
            append(context.getString(R.string.recurrence_until_suffix, it))
        }
    }
}

fun ReminderSpec.localizedLabel(context: Context, compact: Boolean = false): String {
    val res = context.resources
    if (compact) {
        return when {
            minutesBefore == 0 -> context.getString(R.string.reminder_at_start)
            minutesBefore % 1440 == 0 -> context.getString(R.string.reminder_short_days, minutesBefore / 1440)
            minutesBefore % 60 == 0 -> context.getString(R.string.reminder_short_hours, minutesBefore / 60)
            else -> context.getString(R.string.reminder_short_minutes, minutesBefore)
        }
    }
    return when {
        minutesBefore == 0 -> context.getString(R.string.reminder_at_event)
        minutesBefore % 1440 == 0 -> {
            val d = minutesBefore / 1440
            res.getQuantityString(R.plurals.reminder_before_days, d, d)
        }
        minutesBefore % 60 == 0 -> {
            val h = minutesBefore / 60
            res.getQuantityString(R.plurals.reminder_before_hours, h, h)
        }
        else -> res.getQuantityString(R.plurals.reminder_before_minutes, minutesBefore, minutesBefore)
    }
}

fun List<ReminderSpec>.localizedSummary(context: Context): String =
    sortedBy { it.minutesBefore }.joinToString(", ") { it.localizedLabel(context, compact = false) }
