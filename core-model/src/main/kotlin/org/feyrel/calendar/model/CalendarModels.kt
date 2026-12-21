package org.feyrel.calendar.model

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ClockRelation {
    EQUAL,
    BEFORE,
    AFTER,
    CONCURRENT,
}

object VectorClock {
    fun increment(clock: Map<String, Long>, deviceId: String): Map<String, Long> {
        val next = clock.toMutableMap()
        next[deviceId] = (next[deviceId] ?: 0L) + 1L
        return next
    }

    fun merge(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
        val keys = a.keys + b.keys
        return keys.associateWith { k -> maxOf(a[k] ?: 0L, b[k] ?: 0L) }
    }

    fun compare(a: Map<String, Long>, b: Map<String, Long>): ClockRelation {
        val keys = a.keys + b.keys
        var aLess = false
        var aGreater = false
        for (k in keys) {
            val av = a[k] ?: 0L
            val bv = b[k] ?: 0L
            if (av < bv) aLess = true
            if (av > bv) aGreater = true
        }
        return when {
            !aLess && !aGreater -> ClockRelation.EQUAL
            aLess && !aGreater -> ClockRelation.BEFORE
            !aLess && aGreater -> ClockRelation.AFTER
            else -> ClockRelation.CONCURRENT
        }
    }
}

@Serializable
data class CalendarAccount(
    val id: String,
    val name: String,
    val colorArgb: Long,
    val visible: Boolean = true,
    val isDefault: Boolean = false,
    val createdAtUtc: Long = 0L,
    val updatedAtUtc: Long = 0L,
    val deleted: Boolean = false,
    val deletedAtUtc: Long? = null,
    val vectorClock: Map<String, Long> = emptyMap(),
    val defaultDurationMinutes: Int = DEFAULT_DURATION_MINUTES,
) {
    companion object {
        const val DEFAULT_DURATION_MINUTES = 60
    }
}

@Serializable
enum class RecurrenceFrequency {
    DAILY,
    WEEKLY,
    MONTHLY,
    YEARLY,
}

@Serializable
data class RecurrenceRule(
    val frequency: RecurrenceFrequency,
    val interval: Int = 1,
    val byDays: Set<String> = emptySet(), // ISO DayOfWeek names or RFC 5545 MO..SU normalized to MO..SU
    val count: Int? = null,
    val untilDateIso: String? = null, // YYYY-MM-DD inclusive
) {
    init {
        require(interval >= 1) { "Recurrence interval must be >= 1" }
        require(count == null || count >= 1) { "Recurrence count must be >= 1" }
    }

    fun dayOfWeeks(): Set<DayOfWeek> = byDays.mapNotNull { codeToDayOfWeek(it) }.toSet()

    fun toRRuleString(allDay: Boolean = false, zone: ZoneId = ZoneOffset.UTC): String {
        val parts = mutableListOf("FREQ=${frequency.name}")
        if (interval > 1) parts += "INTERVAL=$interval"
        if (byDays.isNotEmpty()) {
            val ordered = DAY_ORDER.filter { it in normalizedByDays() }
            if (ordered.isNotEmpty()) parts += "BYDAY=${ordered.joinToString(",")}"
        }
        count?.let { parts += "COUNT=$it" }
        untilDateIso?.let { iso ->
            val d = LocalDate.parse(iso)
            if (allDay) {
                parts += String.format(Locale.ROOT, "UNTIL=%04d%02d%02d", d.year, d.monthValue, d.dayOfMonth)
            } else {
                val endUtc = d.atTime(LocalTime.of(23, 59, 59)).atZone(zone).withZoneSameInstant(ZoneOffset.UTC)
                parts += String.format(
                    Locale.ROOT,
                    "UNTIL=%04d%02d%02dT%02d%02d%02dZ",
                    endUtc.year,
                    endUtc.monthValue,
                    endUtc.dayOfMonth,
                    endUtc.hour,
                    endUtc.minute,
                    endUtc.second,
                )
            }
        }
        return parts.joinToString(";")
    }

    fun normalizedByDays(): Set<String> = byDays.mapNotNull { normalizeDayCode(it) }.toSet()

    companion object {
        private val DAY_ORDER = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

        fun dayOfWeekToCode(day: DayOfWeek): String = when (day) {
            DayOfWeek.MONDAY -> "MO"
            DayOfWeek.TUESDAY -> "TU"
            DayOfWeek.WEDNESDAY -> "WE"
            DayOfWeek.THURSDAY -> "TH"
            DayOfWeek.FRIDAY -> "FR"
            DayOfWeek.SATURDAY -> "SA"
            DayOfWeek.SUNDAY -> "SU"
        }

        fun codeToDayOfWeek(code: String): DayOfWeek? = when (code.trim().uppercase()) {
            "MO", "MON", "MONDAY" -> DayOfWeek.MONDAY
            "TU", "TUE", "TUESDAY" -> DayOfWeek.TUESDAY
            "WE", "WED", "WEDNESDAY" -> DayOfWeek.WEDNESDAY
            "TH", "THU", "THURSDAY" -> DayOfWeek.THURSDAY
            "FR", "FRI", "FRIDAY" -> DayOfWeek.FRIDAY
            "SA", "SAT", "SATURDAY" -> DayOfWeek.SATURDAY
            "SU", "SUN", "SUNDAY" -> DayOfWeek.SUNDAY
            else -> null
        }

        fun normalizeDayCode(code: String): String? = codeToDayOfWeek(code)?.let { dayOfWeekToCode(it) }

        fun fromDayOfWeeks(
            frequency: RecurrenceFrequency,
            interval: Int = 1,
            days: Set<DayOfWeek> = emptySet(),
            count: Int? = null,
            untilDateIso: String? = null,
        ): RecurrenceRule = RecurrenceRule(
            frequency = frequency,
            interval = interval,
            byDays = days.map { dayOfWeekToCode(it) }.toSet(),
            count = count,
            untilDateIso = untilDateIso,
        )

        fun fromRRuleString(rrule: String, eventZone: ZoneId = ZoneOffset.UTC): RecurrenceRule? {
            val cleaned = rrule.trim().removePrefix("RRULE:")
            if (cleaned.isEmpty()) return null
            val map = mutableMapOf<String, String>()
            for (part in cleaned.split(';')) {
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                map[part.substring(0, idx).uppercase(Locale.ROOT)] = part.substring(idx + 1).trim()
            }
            val freq = when (map["FREQ"]?.uppercase(Locale.ROOT)) {
                "DAILY" -> RecurrenceFrequency.DAILY
                "WEEKLY" -> RecurrenceFrequency.WEEKLY
                "MONTHLY" -> RecurrenceFrequency.MONTHLY
                "YEARLY" -> RecurrenceFrequency.YEARLY
                else -> return null
            }
            val interval = map["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val byDays = if (freq == RecurrenceFrequency.WEEKLY) {
                map["BYDAY"]
                    ?.split(',')
                    ?.mapNotNull { token ->
                        val stripped = token.trim().replace(Regex("^[+-]?\\d+"), "")
                        normalizeDayCode(stripped)
                    }
                    ?.toSet()
                    ?: emptySet()
            } else {
                emptySet()
            }
            val count = map["COUNT"]?.toIntOrNull()?.takeIf { it >= 1 }
            val untilRaw = map["UNTIL"]
            val untilIso = untilRaw?.let { parseIcsUntilDate(it, eventZone) }
            return RecurrenceRule(
                frequency = freq,
                interval = interval,
                byDays = byDays,
                count = count,
                untilDateIso = untilIso,
            )
        }

        private val ICS_LOCAL_DT_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)

        private fun parseIcsUntilDate(raw: String, eventZone: ZoneId): String? {
            val trimmed = raw.trim()
            if (trimmed.endsWith("Z", ignoreCase = true) && trimmed.length >= 16) {
                val parsed = runCatching {
                    LocalDateTime.parse(trimmed.dropLast(1), ICS_LOCAL_DT_FMT)
                        .atZone(ZoneOffset.UTC)
                        .withZoneSameInstant(eventZone)
                        .toLocalDate()
                        .toString()
                }.getOrNull()
                if (parsed != null) return parsed
            }
            val digits = trimmed.take(8)
            if (digits.length != 8 || !digits.all { it.isDigit() }) return null
            val y = digits.substring(0, 4).toInt()
            val m = digits.substring(4, 6).toInt()
            val d = digits.substring(6, 8).toInt()
            return runCatching { LocalDate.of(y, m, d).toString() }.getOrNull()
        }
    }
}

@Serializable
data class ReminderSpec(
    val minutesBefore: Int,
) {
    init {
        require(minutesBefore >= 0) { "Reminder minutesBefore must be >= 0" }
    }
}

@Serializable
enum class RecurrenceExceptionType {
    CANCELLED,
    MODIFIED,
}

@Serializable
data class RecurrenceException(
    val eventId: String,
    val originalDateIso: String, // YYYY-MM-DD in event zone
    val type: RecurrenceExceptionType,
    val overrideTitle: String? = null,
    val overrideDescription: String? = null,
    val overrideLocation: String? = null,
    val overrideStartEpochMillis: Long? = null,
    val overrideEndEpochMillis: Long? = null,
    val overrideAllDay: Boolean? = null,
    val overrideStartDateIso: String? = null,
    val overrideEndDateIso: String? = null,
    val overrideReminders: List<ReminderSpec>? = null,
    val updatedAtUtc: Long = 0L,
)

@Serializable
data class CalendarEvent(
    val id: String,
    val calendarId: String,
    val title: String,
    val description: String = "",
    val location: String = "",
    val allDay: Boolean = false,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val startDateIso: String, // YYYY-MM-DD (in event zone or pure date if all-day)
    val endDateIso: String,   // YYYY-MM-DD inclusive
    val startLocalTimeIso: String? = null, // HH:mm for DST-safe recurring expansion
    val durationMinutes: Int = 60,
    val zoneId: String = "UTC",
    val recurrenceRule: RecurrenceRule? = null,
    val reminders: List<ReminderSpec> = emptyList(),
    val exceptions: List<RecurrenceException> = emptyList(),
    val createdAtUtc: Long = 0L,
    val updatedAtUtc: Long = 0L,
    val deleted: Boolean = false,
    val deletedAtUtc: Long? = null,
    val vectorClock: Map<String, Long> = emptyMap(),
)

data class EventOccurrence(
    val event: CalendarEvent,
    val occurrenceDateIso: String,
    val isRecurringInstance: Boolean,
    val isExceptionOverride: Boolean,
    val title: String,
    val description: String,
    val location: String,
    val allDay: Boolean,
    val startZoned: ZonedDateTime,
    val endZoned: ZonedDateTime,
    val startDate: LocalDate,
    val endDateInclusive: LocalDate,
    val reminders: List<ReminderSpec>,
) {
    fun spansDate(date: LocalDate): Boolean = !date.isBefore(startDate) && !date.isAfter(endDateInclusive)
}

@Serializable
data class SyncConflict(
    val id: String,
    val entityType: String, // "EVENT" or "CALENDAR"
    val entityId: String,
    val localPayloadJson: String,
    val remotePayloadJson: String,
    val summary: String,
    val detectedAtUtc: Long,
    val resolved: Boolean = false,
)
