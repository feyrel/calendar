package org.feyrel.calendar.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/**
 * RFC 5545 ICS (iCalendar) export and import codec with strict input bounds.
 */
object IcsCodec {

    const val MAX_IMPORT_BYTES = 10 * 1024 * 1024 // 10 MiB
    private const val MAX_LINE_OCTETS = 75

    private val DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT)
    private val LOCAL_DT_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)
    private val UTC_DT_FMT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT)
    private val DURATION_RE = Regex(
        """^([+-])?P(?:(\d+)W|(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?)$"""
    )

    fun exportToIcs(
        events: List<CalendarEvent>,
        calendarName: String = "Feyrel Calendar",
        nowEpochMillis: Long = System.currentTimeMillis(),
        calendars: List<CalendarAccount> = emptyList(),
    ): String {
        val sb = StringBuilder()
        appendFoldedLine(sb, "BEGIN:VCALENDAR")
        appendFoldedLine(sb, "VERSION:2.0")
        appendFoldedLine(sb, "PRODID:-//Feyrel Calendar//0.1.0//EN")
        appendFoldedLine(sb, "CALSCALE:GREGORIAN")
        appendFoldedLine(sb, "X-WR-CALNAME:${escapeText(calendarName)}")

        val dtStamp = Instant.ofEpochMilli(nowEpochMillis).atZone(ZoneOffset.UTC).format(UTC_DT_FMT)
        val calendarsById = calendars.filter { !it.deleted }.associateBy { it.id }

        for (event in events) {
            if (event.deleted) continue
            val zone = runCatching { ZoneId.of(event.zoneId) }.getOrDefault(ZoneOffset.UTC)
            val isUtcZone = zone == ZoneOffset.UTC || event.zoneId == "UTC" || event.zoneId == "Z"

            appendFoldedLine(sb, "BEGIN:VEVENT")
            appendFoldedLine(sb, "UID:${escapeText(event.id)}")
            appendFoldedLine(sb, "DTSTAMP:$dtStamp")
            appendFoldedLine(sb, "SUMMARY:${escapeText(event.title)}")
            calendarsById[event.calendarId]?.let { cal ->
                appendFoldedLine(sb, "X-FEYREL-CALENDAR-ID:${escapeText(cal.id)}")
                appendFoldedLine(sb, "X-FEYREL-CALENDAR-NAME:${escapeText(cal.name)}")
                appendFoldedLine(
                    sb,
                    "X-FEYREL-CALENDAR-COLOR:${String.format(Locale.ROOT, "#%08X", cal.colorArgb and 0xFFFFFFFFL)}",
                )
                if (cal.isDefault) {
                    appendFoldedLine(sb, "X-FEYREL-CALENDAR-DEFAULT:TRUE")
                }
            }
            if (event.description.isNotBlank()) {
                appendFoldedLine(sb, "DESCRIPTION:${escapeText(event.description)}")
            }
            if (event.location.isNotBlank()) {
                appendFoldedLine(sb, "LOCATION:${escapeText(event.location)}")
            }

            if (event.allDay) {
                val startDate = LocalDate.parse(event.startDateIso)
                // RFC 5545 DTEND for VALUE=DATE is exclusive
                val endExclusive = LocalDate.parse(event.endDateIso).plusDays(1)
                appendFoldedLine(sb, "DTSTART;VALUE=DATE:${startDate.format(DATE_FMT)}")
                appendFoldedLine(sb, "DTEND;VALUE=DATE:${endExclusive.format(DATE_FMT)}")
            } else {
                val startZdt = Instant.ofEpochMilli(event.startEpochMillis).atZone(zone)
                val endZdt = Instant.ofEpochMilli(event.endEpochMillis).atZone(zone)
                if (isUtcZone) {
                    appendFoldedLine(sb, "DTSTART:${startZdt.format(UTC_DT_FMT)}")
                    appendFoldedLine(sb, "DTEND:${endZdt.format(UTC_DT_FMT)}")
                } else {
                    appendFoldedLine(sb, "DTSTART;TZID=${zone.id}:${startZdt.format(LOCAL_DT_FMT)}")
                    appendFoldedLine(sb, "DTEND;TZID=${zone.id}:${endZdt.format(LOCAL_DT_FMT)}")
                }
            }

            event.recurrenceRule?.let { rule ->
                appendFoldedLine(sb, "RRULE:${rule.toRRuleString(allDay = event.allDay, zone = zone)}")
            }

            val seriesStartTime = event.startLocalTimeIso
                ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                ?: Instant.ofEpochMilli(event.startEpochMillis).atZone(zone).toLocalTime()

            val cancelledDates = event.exceptions.filter { it.type == RecurrenceExceptionType.CANCELLED }
            if (cancelledDates.isNotEmpty()) {
                if (event.allDay) {
                    val vals = cancelledDates.joinToString(",") { LocalDate.parse(it.originalDateIso).format(DATE_FMT) }
                    appendFoldedLine(sb, "EXDATE;VALUE=DATE:$vals")
                } else if (isUtcZone) {
                    val vals = cancelledDates.joinToString(",") { ex ->
                        LocalDate.parse(ex.originalDateIso).atTime(seriesStartTime).atZone(ZoneOffset.UTC).format(UTC_DT_FMT)
                    }
                    appendFoldedLine(sb, "EXDATE:$vals")
                } else {
                    val vals = cancelledDates.joinToString(",") { ex ->
                        LocalDate.parse(ex.originalDateIso).atTime(seriesStartTime).format(LOCAL_DT_FMT)
                    }
                    appendFoldedLine(sb, "EXDATE;TZID=${zone.id}:$vals")
                }
            }

            appendAlarms(sb, event.reminders)
            appendFoldedLine(sb, "END:VEVENT")

            // Export MODIFIED recurrence exceptions as companion VEVENTs with RECURRENCE-ID (RFC 5545 §3.8.4.4)
            val modifiedExceptions = event.exceptions.filter { it.type == RecurrenceExceptionType.MODIFIED }
            for (ex in modifiedExceptions) {
                val origDate = runCatching { LocalDate.parse(ex.originalDateIso) }.getOrNull() ?: continue
                appendFoldedLine(sb, "BEGIN:VEVENT")
                appendFoldedLine(sb, "UID:${escapeText(event.id)}")
                appendFoldedLine(sb, "DTSTAMP:$dtStamp")
                if (event.allDay) {
                    appendFoldedLine(sb, "RECURRENCE-ID;VALUE=DATE:${origDate.format(DATE_FMT)}")
                } else if (isUtcZone) {
                    appendFoldedLine(sb, "RECURRENCE-ID:${origDate.atTime(seriesStartTime).atZone(ZoneOffset.UTC).format(UTC_DT_FMT)}")
                } else {
                    appendFoldedLine(sb, "RECURRENCE-ID;TZID=${zone.id}:${origDate.atTime(seriesStartTime).format(LOCAL_DT_FMT)}")
                }
                appendFoldedLine(sb, "SUMMARY:${escapeText(ex.overrideTitle ?: event.title)}")
                val desc = ex.overrideDescription ?: event.description
                if (desc.isNotBlank()) appendFoldedLine(sb, "DESCRIPTION:${escapeText(desc)}")
                val loc = ex.overrideLocation ?: event.location
                if (loc.isNotBlank()) appendFoldedLine(sb, "LOCATION:${escapeText(loc)}")

                val exAllDay = ex.overrideAllDay ?: event.allDay
                if (exAllDay) {
                    val exStart = ex.overrideStartDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: origDate
                    val exEnd = ex.overrideEndDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: exStart
                    appendFoldedLine(sb, "DTSTART;VALUE=DATE:${exStart.format(DATE_FMT)}")
                    appendFoldedLine(sb, "DTEND;VALUE=DATE:${exEnd.plusDays(1).format(DATE_FMT)}")
                } else {
                    val exStartZdt = ex.overrideStartEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zone) }
                        ?: origDate.atTime(seriesStartTime).atZone(zone)
                    val exEndZdt = ex.overrideEndEpochMillis?.let { Instant.ofEpochMilli(it).atZone(zone) }
                        ?: exStartZdt.plusMinutes(event.durationMinutes.coerceAtLeast(1).toLong())
                    if (isUtcZone) {
                        appendFoldedLine(sb, "DTSTART:${exStartZdt.format(UTC_DT_FMT)}")
                        appendFoldedLine(sb, "DTEND:${exEndZdt.format(UTC_DT_FMT)}")
                    } else {
                        appendFoldedLine(sb, "DTSTART;TZID=${zone.id}:${exStartZdt.format(LOCAL_DT_FMT)}")
                        appendFoldedLine(sb, "DTEND;TZID=${zone.id}:${exEndZdt.format(LOCAL_DT_FMT)}")
                    }
                }
                appendAlarms(sb, ex.overrideReminders ?: event.reminders)
                appendFoldedLine(sb, "END:VEVENT")
            }
        }

        appendFoldedLine(sb, "END:VCALENDAR")
        return sb.toString()
    }

    private fun appendAlarms(sb: StringBuilder, reminders: List<ReminderSpec>) {
        for (rem in reminders) {
            appendFoldedLine(sb, "BEGIN:VALARM")
            appendFoldedLine(sb, "ACTION:DISPLAY")
            appendFoldedLine(sb, "DESCRIPTION:Reminder")
            appendFoldedLine(sb, "TRIGGER:-PT${rem.minutesBefore}M")
            appendFoldedLine(sb, "END:VALARM")
        }
    }

    data class ImportedCalendarMeta(
        val id: String,
        val name: String,
        val colorArgb: Long? = null,
        val isDefault: Boolean = false,
    )

    data class ImportResult(
        val events: List<CalendarEvent>,
        val warnings: List<String>,
        val calendars: List<ImportedCalendarMeta> = emptyList(),
    )

    private data class RawExDate(val value: String, val tzid: String?, val isDateOnly: Boolean)

    private data class ParsedVEvent(
        val event: CalendarEvent,
        val recurrenceIdRaw: String?,
        val recurrenceIdParams: Map<String, String>,
    )

    private fun supportedRule(raw: String): Boolean {
        val rule = RecurrenceRule.fromRRuleString(raw) ?: return false
        val seen = mutableSetOf<String>()
        return raw.uppercase().split(';').all { part ->
            val key = part.substringBefore('=')
            val value = part.substringAfter('=', "")
            seen.add(key) && when (key) {
                "FREQ" -> true
                "COUNT", "INTERVAL" -> (value.toIntOrNull() ?: 0) > 0
                "UNTIL" -> rule.untilDateIso != null
                "WKST" -> value == "MO" || rule.interval == 1
                "BYDAY" -> rule.frequency == RecurrenceFrequency.WEEKLY &&
                    value.split(',').all { it in setOf("MO", "TU", "WE", "TH", "FR", "SA", "SU") }
                else -> false
            }
        }
    }

    fun importFromIcs(
        icsContent: String,
        targetCalendarId: String,
        defaultZone: ZoneId,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): ImportResult {
        if (icsContent.length * 3L > MAX_IMPORT_BYTES) {
            val byteLen = icsContent.toByteArray(Charsets.UTF_8).size
            require(byteLen <= MAX_IMPORT_BYTES) {
                "ICS file exceeds maximum size limit (${MAX_IMPORT_BYTES / (1024 * 1024)} MiB)"
            }
        }

        val unfolded = unfoldLines(icsContent)
        val parsedVEvents = mutableListOf<ParsedVEvent>()
        val warnings = mutableListOf<String>()

        // Reject the whole UID group so detached overrides cannot become standalone events.
        val skippedIds = mutableSetOf<String>()
        val cancellations = mutableMapOf<String, MutableList<RawExDate>>()
        var cancelFile = false
        var cancelled = false
        var unsupported = false
        var inEvent = false
        var inAlarm = false
        var uid: String? = null
        var summary: String? = null
        var description = ""
        var location = ""
        var dtStartRaw: String? = null
        var dtStartParams: Map<String, String> = emptyMap()
        var dtEndRaw: String? = null
        var dtEndParams: Map<String, String> = emptyMap()
        var durationRaw: String? = null
        var recurrenceIdRaw: String? = null
        var recurrenceIdParams: Map<String, String> = emptyMap()
        var rruleRaw: String? = null
        val rawExDates = mutableListOf<RawExDate>()
        val reminders = mutableListOf<ReminderSpec>()
        var calIdRaw: String? = null
        var calNameRaw: String? = null
        var calColorArgb: Long? = null
        var calIsDefault = false
        val importedCalendars = linkedMapOf<String, ImportedCalendarMeta>()

        fun resetEvent() {
            cancelled = false
            unsupported = false
            uid = null
            summary = null
            description = ""
            location = ""
            dtStartRaw = null
            dtStartParams = emptyMap()
            dtEndRaw = null
            dtEndParams = emptyMap()
            durationRaw = null
            recurrenceIdRaw = null
            recurrenceIdParams = emptyMap()
            rruleRaw = null
            rawExDates.clear()
            reminders.clear()
            calIdRaw = null
            calNameRaw = null
            calColorArgb = null
            calIsDefault = false
        }

        for ((lineIdx, line) in unfolded.withIndex()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            when {
                !inEvent && trimmed.equals("BEGIN:VCALENDAR", ignoreCase = true) -> cancelFile = false
                !inEvent && trimmed.equals("METHOD:CANCEL", ignoreCase = true) -> cancelFile = true
                trimmed.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    inEvent = true
                    inAlarm = false
                    resetEvent()
                }
                trimmed.equals("END:VEVENT", ignoreCase = true) -> {
                    if (inEvent) {
                        if (cancelFile || cancelled) {
                            val id = uid
                            val date = recurrenceIdRaw
                            if (!cancelFile && id != null && date != null) {
                                cancellations.getOrPut(id) { mutableListOf() }.add(
                                    RawExDate(date, recurrenceIdParams["TZID"], recurrenceIdParams["VALUE"].equals("DATE", true))
                                )
                            } else {
                                id?.let { skippedIds.add(it) }
                                warnings += "Skipped cancelled event ending at line ${lineIdx + 1}"
                            }
                            inEvent = false
                            inAlarm = false
                            continue
                        }
                        if (unsupported) {
                            uid?.let { skippedIds.add(it) }
                            warnings += "Skipped unsupported recurrence ending at line ${lineIdx + 1}"
                            inEvent = false
                            inAlarm = false
                            continue
                        }
                        val resolvedCalId = when {
                            calIdRaw != null && calNameRaw != null -> {
                                val id = calIdRaw!!
                                importedCalendars.putIfAbsent(
                                    id,
                                    ImportedCalendarMeta(
                                        id = id,
                                        name = calNameRaw!!,
                                        colorArgb = calColorArgb,
                                        isDefault = calIsDefault,
                                    ),
                                )
                                id
                            }
                            calNameRaw != null -> {
                                val name = calNameRaw!!
                                val syntheticId = "ics-cal:${name.lowercase(Locale.ROOT)}"
                                importedCalendars.putIfAbsent(
                                    syntheticId,
                                    ImportedCalendarMeta(
                                        id = syntheticId,
                                        name = name,
                                        colorArgb = calColorArgb,
                                        isDefault = calIsDefault,
                                    ),
                                )
                                syntheticId
                            }
                            else -> targetCalendarId
                        }
                        val parsed = buildImportedEvent(
                            uid = uid,
                            summary = summary,
                            description = description,
                            location = location,
                            dtStartRaw = dtStartRaw,
                            dtStartParams = dtStartParams,
                            dtEndRaw = dtEndRaw,
                            dtEndParams = dtEndParams,
                            durationRaw = durationRaw,
                            rruleRaw = rruleRaw,
                            rawExDates = rawExDates.toList(),
                            reminders = reminders.distinct(),
                            targetCalendarId = resolvedCalId,
                            defaultZone = defaultZone,
                            nowEpochMillis = nowEpochMillis,
                        )
                        if (parsed != null) {
                            parsedVEvents += ParsedVEvent(parsed, recurrenceIdRaw, recurrenceIdParams)
                        } else {
                            warnings += "Skipped malformed VEVENT ending at line ${lineIdx + 1}"
                        }
                    }
                    inEvent = false
                    inAlarm = false
                }
                inEvent && trimmed.equals("BEGIN:VALARM", ignoreCase = true) -> inAlarm = true
                inEvent && trimmed.equals("END:VALARM", ignoreCase = true) -> inAlarm = false
                inEvent -> {
                    val prop = parseContentLine(trimmed) ?: continue
                    val propName = prop.name
                    val params = prop.params
                    val value = prop.value

                    if (inAlarm) {
                        if (propName == "TRIGGER") {
                            parseTriggerMinutes(value)?.let { reminders += ReminderSpec(it) }
                        }
                    } else {
                        when (propName) {
                            "STATUS" -> cancelled = value.trim().equals("CANCELLED", true)
                            "UID" -> uid = unescapeText(value).trim().ifEmpty { null }
                            "SUMMARY" -> summary = unescapeText(value)
                            "DESCRIPTION" -> description = unescapeText(value)
                            "LOCATION" -> location = unescapeText(value)
                            "DTSTART" -> {
                                dtStartRaw = value.trim()
                                dtStartParams = params
                            }
                            "DTEND" -> {
                                dtEndRaw = value.trim()
                                dtEndParams = params
                            }
                            "DURATION" -> durationRaw = value.trim()
                            "RECURRENCE-ID" -> {
                                recurrenceIdRaw = value.trim()
                                recurrenceIdParams = params
                            }
                            "RDATE", "EXRULE" -> unsupported = true
                            "RRULE" -> {
                                if (rruleRaw != null || !supportedRule(value.trim())) unsupported = true
                                rruleRaw = value.trim()
                            }
                            "EXDATE" -> {
                                val isDateOnly = params["VALUE"].equals("DATE", ignoreCase = true)
                                val tzid = params["TZID"]
                                value.split(',').forEach { token ->
                                    val clean = token.trim()
                                    if (clean.isNotEmpty()) {
                                        rawExDates += RawExDate(clean, tzid, isDateOnly)
                                    }
                                }
                            }
                            "X-FEYREL-CALENDAR-ID" -> calIdRaw = unescapeText(value).trim().ifEmpty { null }
                            "X-FEYREL-CALENDAR-NAME" -> calNameRaw = unescapeText(value).trim().ifEmpty { null }
                            "X-FEYREL-CALENDAR-COLOR" -> calColorArgb = parseColorArgb(value)
                            "X-FEYREL-CALENDAR-DEFAULT" -> calIsDefault = value.trim().equals("TRUE", ignoreCase = true)
                        }
                    }
                }
            }
        }

        // Merge RECURRENCE-ID override VEVENTs into their recurring master VEVENTs by UID
        val mastersByUid = linkedMapOf<String, CalendarEvent>()
        val overrides = mutableListOf<ParsedVEvent>()
        val standaloneEvents = mutableListOf<CalendarEvent>()

        for (item in parsedVEvents) {
            if (item.event.id in skippedIds) continue
            if (item.recurrenceIdRaw == null) {
                mastersByUid[item.event.id] = item.event
            } else {
                overrides += item
            }
        }

        for (override in overrides) {
            val master = mastersByUid[override.event.id]
            if (master != null) {
                val masterZone = runCatching { ZoneId.of(master.zoneId) }.getOrDefault(defaultZone)
                val origDateIso = resolveDateInZone(
                    raw = override.recurrenceIdRaw!!,
                    tzid = override.recurrenceIdParams["TZID"],
                    isDateOnly = override.recurrenceIdParams["VALUE"].equals("DATE", ignoreCase = true) || master.allDay,
                    targetZone = masterZone,
                )
                if (origDateIso != null) {
                    val ov = override.event
                    val exception = RecurrenceException(
                        eventId = master.id,
                        originalDateIso = origDateIso,
                        type = RecurrenceExceptionType.MODIFIED,
                        overrideTitle = ov.title,
                        overrideDescription = ov.description,
                        overrideLocation = ov.location,
                        overrideStartEpochMillis = ov.startEpochMillis,
                        overrideEndEpochMillis = ov.endEpochMillis,
                        overrideAllDay = ov.allDay,
                        overrideStartDateIso = ov.startDateIso,
                        overrideEndDateIso = ov.endDateIso,
                        overrideReminders = ov.reminders,
                        updatedAtUtc = nowEpochMillis,
                    )
                    val filtered = master.exceptions.filterNot { it.originalDateIso == origDateIso }
                    mastersByUid[master.id] = master.copy(exceptions = filtered + exception)
                }
            } else {
                // Orphaned RECURRENCE-ID override with no master: import as a distinct standalone event.
                standaloneEvents += override.event.copy(id = "${override.event.id}#${override.recurrenceIdRaw}")
            }
        }

        for ((id, dates) in cancellations) {
            val master = mastersByUid[id]
            if (master?.recurrenceRule == null) {
                warnings += "Skipped cancellation without recurring master"
                continue
            }
            val zone = runCatching { ZoneId.of(master.zoneId) }.getOrDefault(defaultZone)
            val excluded = dates.mapNotNull {
                resolveDateInZone(it.value, it.tzid, it.isDateOnly || master.allDay, zone)
            }.toSet()
            mastersByUid[id] = master.copy(
                exceptions = master.exceptions.filterNot { it.originalDateIso in excluded } + excluded.map {
                    RecurrenceException(id, it, RecurrenceExceptionType.CANCELLED, updatedAtUtc = nowEpochMillis)
                }
            )
        }

        val finalEvents = mastersByUid.values.toList() + standaloneEvents
        val referencedCalIds = finalEvents.mapTo(mutableSetOf()) { it.calendarId }
        val referencedCalendars = importedCalendars.values.filter { it.id in referencedCalIds }
        return ImportResult(events = finalEvents, warnings = warnings, calendars = referencedCalendars)
    }

    private fun parseColorArgb(raw: String): Long? {
        val hex = raw.trim().removePrefix("#")
        return when (hex.length) {
            6 -> hex.toLongOrNull(16)?.let { 0xFF000000L or it }
            8 -> hex.toLongOrNull(16)?.and(0xFFFFFFFFL)
            else -> null
        }
    }

    private data class ContentLine(val name: String, val params: Map<String, String>, val value: String)

    private fun parseContentLine(line: String): ContentLine? {
        var inQuotes = false
        var colonIdx = -1
        for (i in line.indices) {
            when (line[i]) {
                '"' -> inQuotes = !inQuotes
                ':' -> if (!inQuotes) {
                    colonIdx = i
                    break
                }
            }
        }
        if (colonIdx <= 0) return null
        val left = line.substring(0, colonIdx)
        val value = line.substring(colonIdx + 1)

        // Split left side on ';' outside double quotes
        val segments = mutableListOf<String>()
        val cur = StringBuilder()
        var segQuotes = false
        for (ch in left) {
            when (ch) {
                '"' -> {
                    segQuotes = !segQuotes
                    cur.append(ch)
                }
                ';' -> if (!segQuotes) {
                    segments += cur.toString()
                    cur.setLength(0)
                } else {
                    cur.append(ch)
                }
                else -> cur.append(ch)
            }
        }
        segments += cur.toString()

        val propName = segments.first().trim().uppercase(Locale.ROOT)
        if (propName.isEmpty()) return null
        val params = mutableMapOf<String, String>()
        for (seg in segments.drop(1)) {
            val eq = seg.indexOf('=')
            if (eq > 0) {
                val key = seg.substring(0, eq).trim().uppercase(Locale.ROOT)
                val rawVal = seg.substring(eq + 1).trim()
                val unquoted = if (rawVal.length >= 2 && rawVal.startsWith('"') && rawVal.endsWith('"')) {
                    rawVal.substring(1, rawVal.length - 1)
                } else rawVal
                params[key] = unquoted
            }
        }
        return ContentLine(propName, params, value)
    }

    private fun buildImportedEvent(
        uid: String?,
        summary: String?,
        description: String,
        location: String,
        dtStartRaw: String?,
        dtStartParams: Map<String, String>,
        dtEndRaw: String?,
        dtEndParams: Map<String, String>,
        durationRaw: String?,
        rruleRaw: String?,
        rawExDates: List<RawExDate>,
        reminders: List<ReminderSpec>,
        targetCalendarId: String,
        defaultZone: ZoneId,
        nowEpochMillis: Long,
    ): CalendarEvent? {
        if (dtStartRaw.isNullOrBlank()) return null
        val title = summary?.trim().takeIf { !it.isNullOrEmpty() } ?: "(Untitled)"
        val eventId = uid ?: UUID.randomUUID().toString()
        val isDateOnly = dtStartParams["VALUE"].equals("DATE", ignoreCase = true) ||
            (dtStartRaw.length == 8 && dtStartRaw.all { it.isDigit() })

        if (isDateOnly) {
            val startDate = parseDateOnly(dtStartRaw) ?: return null
            val endDateInclusive = when {
                !dtEndRaw.isNullOrBlank() -> {
                    val parsedEnd = parseDateOnly(dtEndRaw)
                    if (parsedEnd != null && parsedEnd.isAfter(startDate)) parsedEnd.minusDays(1) else startDate
                }
                !durationRaw.isNullOrBlank() -> {
                    val durMins = parsePositiveDurationMinutes(durationRaw)
                    val days = if (durMins != null && durMins >= 1440L) (durMins / 1440L).coerceAtMost(3660L) else 1L
                    startDate.plusDays(days - 1L)
                }
                else -> startDate
            }
            val rule = rruleRaw?.let { RecurrenceRule.fromRRuleString(it, defaultZone) }
            val exceptions = rawExDates.mapNotNull { ex ->
                resolveDateInZone(ex.value, ex.tzid, isDateOnly = true, targetZone = defaultZone)
            }.distinct().map { d ->
                RecurrenceException(
                    eventId = eventId,
                    originalDateIso = d,
                    type = RecurrenceExceptionType.CANCELLED,
                    updatedAtUtc = nowEpochMillis,
                )
            }
            val startMillis = startDate.atStartOfDay(defaultZone).toInstant().toEpochMilli()
            val endMillis = endDateInclusive.plusDays(1).atStartOfDay(defaultZone).toInstant().toEpochMilli()
            return CalendarEvent(
                id = eventId,
                calendarId = targetCalendarId,
                title = title,
                description = description,
                location = location,
                allDay = true,
                startEpochMillis = startMillis,
                endEpochMillis = endMillis,
                startDateIso = startDate.toString(),
                endDateIso = endDateInclusive.toString(),
                startLocalTimeIso = null,
                durationMinutes = ((ChronoUnit.DAYS.between(startDate, endDateInclusive) + 1) * 1440).toInt(),
                zoneId = defaultZone.id,
                recurrenceRule = rule,
                reminders = reminders,
                exceptions = exceptions,
                createdAtUtc = nowEpochMillis,
                updatedAtUtc = nowEpochMillis,
            )
        }

        val startZdt = parseDateTime(dtStartRaw, dtStartParams["TZID"], defaultZone) ?: return null
        val endZdt = dtEndRaw?.let { parseDateTime(it, dtEndParams["TZID"] ?: dtStartParams["TZID"], startZdt.zone) }
            ?.takeIf { !it.isBefore(startZdt) }
            ?: durationRaw?.let { parsePositiveDurationMinutes(it) }?.let { mins ->
                startZdt.plusMinutes(mins.coerceAtLeast(1L))
            }
            ?: startZdt.plusHours(1)
        val durationMinutes = ChronoUnit.MINUTES.between(startZdt, endZdt).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val rule = rruleRaw?.let { RecurrenceRule.fromRRuleString(it, startZdt.zone) }
        val exceptions = rawExDates.mapNotNull { ex ->
            resolveDateInZone(ex.value, ex.tzid, ex.isDateOnly, targetZone = startZdt.zone)
        }.distinct().map { d ->
            RecurrenceException(
                eventId = eventId,
                originalDateIso = d,
                type = RecurrenceExceptionType.CANCELLED,
                updatedAtUtc = nowEpochMillis,
            )
        }

        return CalendarEvent(
            id = eventId,
            calendarId = targetCalendarId,
            title = title,
            description = description,
            location = location,
            allDay = false,
            startEpochMillis = startZdt.toInstant().toEpochMilli(),
            endEpochMillis = endZdt.toInstant().toEpochMilli(),
            startDateIso = startZdt.toLocalDate().toString(),
            endDateIso = endZdt.toLocalDate().toString(),
            startLocalTimeIso = String.format(Locale.ROOT, "%02d:%02d", startZdt.hour, startZdt.minute),
            durationMinutes = durationMinutes,
            zoneId = startZdt.zone.id,
            recurrenceRule = rule,
            reminders = reminders,
            exceptions = exceptions,
            createdAtUtc = nowEpochMillis,
            updatedAtUtc = nowEpochMillis,
        )
    }

    private fun resolveDateInZone(raw: String, tzid: String?, isDateOnly: Boolean, targetZone: ZoneId): String? {
        if (!isDateOnly && raw.length > 8) {
            parseDateTime(raw, tzid, targetZone)?.let { zdt ->
                return zdt.withZoneSameInstant(targetZone).toLocalDate().toString()
            }
        }
        return parseDateOnly(raw)?.toString()
    }

    private fun parseDateOnly(raw: String): LocalDate? {
        val digits = raw.take(8)
        if (digits.length != 8 || !digits.all { it.isDigit() }) return null
        return runCatching { LocalDate.parse(digits, DATE_FMT) }.getOrNull()
    }

    private fun parseDateTime(raw: String, tzid: String?, defaultZone: ZoneId): ZonedDateTime? {
        return runCatching {
            when {
                raw.endsWith("Z", ignoreCase = true) -> {
                    val ldt = LocalDateTime.parse(raw.dropLast(1), LOCAL_DT_FMT)
                    ldt.atZone(ZoneOffset.UTC)
                }
                !tzid.isNullOrBlank() -> {
                    val zone = runCatching { ZoneId.of(tzid) }.getOrDefault(defaultZone)
                    val ldt = LocalDateTime.parse(raw, LOCAL_DT_FMT)
                    ldt.atZone(zone)
                }
                else -> {
                    val ldt = LocalDateTime.parse(raw, LOCAL_DT_FMT)
                    ldt.atZone(defaultZone)
                }
            }
        }.getOrNull()
    }

    private fun parseDurationTotalMinutes(raw: String): Pair<Boolean, Long>? {
        val t = raw.trim().uppercase(Locale.ROOT)
        val match = DURATION_RE.matchEntire(t) ?: return null
        val sign = match.groupValues[1]
        val weeksStr = match.groupValues[2]
        val daysStr = match.groupValues[3]
        val hoursStr = match.groupValues[4]
        val minsStr = match.groupValues[5]
        val secsStr = match.groupValues[6]
        if (weeksStr.isEmpty() && daysStr.isEmpty() && hoursStr.isEmpty() && minsStr.isEmpty() && secsStr.isEmpty()) {
            return null
        }
        val weeks = weeksStr.toLongOrNull() ?: 0L
        val days = daysStr.toLongOrNull() ?: 0L
        val hours = hoursStr.toLongOrNull() ?: 0L
        val mins = minsStr.toLongOrNull() ?: 0L
        val secs = secsStr.toLongOrNull() ?: 0L
        val total = weeks.coerceAtMost(520L) * 7L * 1440L +
            days.coerceAtMost(3660L) * 1440L +
            hours.coerceAtMost(87840L) * 60L +
            mins.coerceAtMost(5_270_400L) +
            (secs / 60L).coerceAtMost(5_270_400L)
        val isNegative = sign == "-"
        return isNegative to total
    }

    private fun parsePositiveDurationMinutes(duration: String): Long? {
        val (isNegative, total) = parseDurationTotalMinutes(duration) ?: return null
        if (isNegative || total <= 0L) return null
        return total
    }

    private fun parseTriggerMinutes(trigger: String): Int? {
        val (isNegative, total) = parseDurationTotalMinutes(trigger) ?: return null
        // Only accept at-event (0) or before-event (negative) triggers for reminders.
        if (!isNegative && total > 0L) return null
        return total.coerceIn(0L, 525_600L).toInt()
    }

    private fun appendFoldedLine(sb: StringBuilder, line: String) {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_LINE_OCTETS) {
            sb.append(line).append("\r\n")
            return
        }
        var currentBytes = 0
        var firstLine = true
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val charCount = Character.charCount(cp)
            val cpBytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            val limit = if (firstLine) MAX_LINE_OCTETS else MAX_LINE_OCTETS - 1
            if (currentBytes + cpBytes > limit && currentBytes > 0) {
                sb.append("\r\n ")
                currentBytes = 0
                firstLine = false
            }
            sb.appendCodePoint(cp)
            currentBytes += cpBytes
            i += charCount
        }
        sb.append("\r\n")
    }

    private fun unfoldLines(content: String): List<String> {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        val rawLines = normalized.split('\n')
        val result = mutableListOf<String>()
        for (line in rawLines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + line.substring(1)
            } else {
                result += line
            }
        }
        return result
    }

    private fun escapeText(input: String): String =
        input.replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\\", "\\\\")
            .replace("\n", "\\n")
            .replace(",", "\\,")
            .replace(";", "\\;")

    private fun unescapeText(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '\\' && i + 1 < input.length) {
                when (input[i + 1]) {
                    'n', 'N' -> sb.append('\n')
                    ',' -> sb.append(',')
                    ';' -> sb.append(';')
                    '\\' -> sb.append('\\')
                    else -> sb.append(input[i + 1])
                }
                i += 2
            } else {
                sb.append(input[i])
                i++
            }
        }
        return sb.toString()
    }
}
