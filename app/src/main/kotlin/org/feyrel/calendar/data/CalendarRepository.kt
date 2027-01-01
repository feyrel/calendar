package org.feyrel.calendar.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.feyrel.calendar.crypto.EncryptedBackupCodec
import org.feyrel.calendar.crypto.KeyDerivation
import org.feyrel.calendar.crypto.Namespaces
import org.feyrel.calendar.data.local.CalendarDao
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.data.local.CalendarRow
import org.feyrel.calendar.data.local.EventRow
import org.feyrel.calendar.data.local.SyncConflictRow
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.model.BackupCodec
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.IcsCodec
import org.feyrel.calendar.model.LocalBackupBundle
import org.feyrel.calendar.model.RecurrenceException
import org.feyrel.calendar.model.RecurrenceExceptionType
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.model.SyncConflict
import org.feyrel.calendar.model.VectorClock
import org.feyrel.calendar.reminders.ReminderScheduler
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

class CalendarRepository(
    private val dao: CalendarDao,
    private val settingsStore: AppSettingsStore,
    private val reminderScheduler: ReminderScheduler,
    private val database: CalendarDatabase? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val reminderMutex = Mutex()

    val activeCalendars: Flow<List<CalendarAccount>> =
        dao.observeActiveCalendars().map { rows -> rows.map { it.toDomain() } }

    val activeEvents: Flow<List<CalendarEvent>> =
        dao.observeActiveEvents().map { rows -> rows.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    val activeEventCountsByCalendar: Flow<Map<String, Int>> =
        dao.observeActiveEventCountsByCalendar().map { rows -> rows.associate { it.calendarId to it.count } }

    fun eventsInRange(
        first: LocalDate, last: LocalDate, zone: ZoneId, includeFollowing: Boolean,
    ): Flow<List<CalendarEvent>> = dao.observeEventsInRange(
        first.toString(), last.toString(), first.atStartOfDay(zone).toInstant().toEpochMilli(),
        last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), includeFollowing,
    ).map { rows -> rows.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    fun recentLocations(limit: Int): Flow<List<String>> = dao.observeRecentLocations(limit)

    val unresolvedConflicts: Flow<List<SyncConflict>> =
        dao.observeUnresolvedConflicts().map { rows -> rows.map { it.toDomain() } }

    val syncState: Flow<SyncStateRow?> = dao.observeSyncState()

    fun searchEvents(query: String): Flow<List<CalendarEvent>> =
        dao.searchEvents(escapeSqlLike(query.trim())).map { rows -> rows.map { it.toDomain() } }.flowOn(Dispatchers.Default)

    private fun escapeSqlLike(input: String): String =
        input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private suspend fun <T> inTransaction(block: suspend () -> T): T =
        database?.withTransaction { block() } ?: block()

    suspend fun ensureDefaultCalendar(): CalendarAccount =
        inTransaction { loadOrCreateDefaultCalendar() }

    private suspend fun loadOrCreateDefaultCalendar(): CalendarAccount {
        val all = dao.getAllCalendarsIncludingDeleted().filter { !it.deleted }
        val existingDefault = all.firstOrNull { it.isDefault } ?: all.firstOrNull()
        if (existingDefault != null) {
            val domain = existingDefault.toDomain()
            val isStockDefaultId = domain.id == DEFAULT_CALENDAR_ID || domain.id == LEGACY_DEFAULT_CALENDAR_ID
            val isStockName = domain.name == DEFAULT_CALENDAR_NAME || domain.name == LEGACY_DEFAULT_CALENDAR_NAME
            val isStockColor = domain.colorArgb == DEFAULT_CALENDAR_COLOR || domain.colorArgb == OLD_DEFAULT_CALENDAR_COLOR
            val untouched = domain.isDefault && isStockDefaultId && isStockName && isStockColor &&
                domain.createdAtUtc == domain.updatedAtUtc
            val needsMigration = untouched &&
                (domain.name != DEFAULT_CALENDAR_NAME || domain.colorArgb != DEFAULT_CALENDAR_COLOR)
            val nameAvailable = all.none { it.id != domain.id && it.name.equals(DEFAULT_CALENDAR_NAME, ignoreCase = true) }
            return if (needsMigration && nameAvailable) {
                saveCalendarInTx(domain.copy(name = DEFAULT_CALENDAR_NAME, colorArgb = DEFAULT_CALENDAR_COLOR))
            } else {
                domain
            }
        }

        val now = System.currentTimeMillis()
        val cal = CalendarAccount(
            id = DEFAULT_CALENDAR_ID,
            name = DEFAULT_CALENDAR_NAME,
            colorArgb = DEFAULT_CALENDAR_COLOR,
            visible = true,
            isDefault = true,
            createdAtUtc = now,
            updatedAtUtc = now,
            vectorClock = VectorClock.increment(emptyMap(), settingsStore.deviceId),
        )
        dao.upsertCalendar(cal.toRow(dirty = true))
        return cal
    }

    companion object {
        const val DEFAULT_CALENDAR_ID = "cal-default-general"
        const val LEGACY_DEFAULT_CALENDAR_ID = "cal-default-personal"
        const val DEFAULT_CALENDAR_NAME = "General"
        const val LEGACY_DEFAULT_CALENDAR_NAME = "Personal"
        const val DEFAULT_CALENDAR_COLOR = 0xFF9CA3AF
        private const val OLD_DEFAULT_CALENDAR_COLOR = 0xFF7AA2F7
        private const val REMINDER_CANDIDATE_LOOKBACK_MILLIS = 72L * 60 * 60 * 1000
    }

    suspend fun saveCalendar(calendar: CalendarAccount): CalendarAccount = inTransaction {
        saveCalendarInTx(calendar)
    }

    private suspend fun saveCalendarInTx(calendar: CalendarAccount): CalendarAccount {
        val now = System.currentTimeMillis()
        val existing = dao.getCalendarById(calendar.id)?.toDomain()
        val nextClock = VectorClock.increment(existing?.vectorClock ?: calendar.vectorClock, settingsStore.deviceId)
        val updated = calendar.copy(
            createdAtUtc = existing?.createdAtUtc ?: now,
            updatedAtUtc = now,
            vectorClock = nextClock,
        )
        dao.upsertCalendar(updated.toRow(dirty = true))
        return updated
    }

    private suspend fun reassignActiveEventsToDefaultInTx(calendarId: String): Boolean {
        val rows = dao.getActiveEventsForCalendar(calendarId)
        if (rows.isEmpty()) return false
        val defaultCal = loadOrCreateDefaultCalendar()
        if (defaultCal.id == calendarId) return false
        val now = System.currentTimeMillis()
        val deviceId = settingsStore.deviceId
        val updatedRows = rows.map { row ->
            val domain = row.toDomain()
            domain.copy(
                calendarId = defaultCal.id,
                updatedAtUtc = now,
                deleted = false,
                deletedAtUtc = null,
                vectorClock = VectorClock.increment(domain.vectorClock, deviceId),
            ).toRow(dirty = true)
        }
        dao.upsertEvents(updatedRows)
        return true
    }

    suspend fun deleteCalendar(calendarId: String) {
        val reassignedAny = inTransaction {
            val existing = dao.getCalendarById(calendarId)?.toDomain() ?: return@inTransaction false
            if (existing.isDefault) return@inTransaction false
            val now = System.currentTimeMillis()
            val tomb = existing.copy(
                deleted = true,
                deletedAtUtc = now,
                updatedAtUtc = now,
                vectorClock = VectorClock.increment(existing.vectorClock, settingsStore.deviceId),
            )
            dao.upsertCalendar(tomb.toRow(dirty = true))
            reassignActiveEventsToDefaultInTx(calendarId)
        }
        if (reassignedAny) {
            rescheduleAllReminders()
        }
    }

    suspend fun saveEvent(event: CalendarEvent): CalendarEvent = saveEventInternal(event, rescheduleReminders = true)

    private suspend fun saveEventInternal(event: CalendarEvent, rescheduleReminders: Boolean): CalendarEvent {
        val updated = inTransaction {
            val now = System.currentTimeMillis()
            val existing = dao.getEventById(event.id)?.toDomain()
            val nextClock = VectorClock.increment(existing?.vectorClock ?: event.vectorClock, settingsStore.deviceId)
            val next = event.copy(
                createdAtUtc = existing?.createdAtUtc ?: if (event.createdAtUtc > 0) event.createdAtUtc else now,
                updatedAtUtc = now,
                deleted = false,
                deletedAtUtc = null,
                vectorClock = nextClock,
            )
            dao.upsertEvent(next.toRow(dirty = true))
            next
        }
        if (rescheduleReminders) {
            rescheduleAllReminders()
        }
        return updated
    }

    suspend fun deleteEventSeries(eventId: String) {
        val deletedAny = inTransaction {
            val existing = dao.getEventById(eventId)?.toDomain() ?: return@inTransaction false
            val now = System.currentTimeMillis()
            val tomb = existing.copy(
                deleted = true,
                deletedAtUtc = now,
                updatedAtUtc = now,
                vectorClock = VectorClock.increment(existing.vectorClock, settingsStore.deviceId),
            )
            dao.upsertEvent(tomb.toRow(dirty = true))
            true
        }
        if (deletedAny) {
            rescheduleAllReminders()
        }
    }

    suspend fun cancelSingleOccurrence(eventId: String, occurrenceDateIso: String) {
        val updated = inTransaction {
            val existing = dao.getEventById(eventId)?.toDomain() ?: return@inTransaction false
            val now = System.currentTimeMillis()
            val filtered = existing.exceptions.filterNot { it.originalDateIso == occurrenceDateIso }
            val next = existing.copy(
                exceptions = filtered + RecurrenceException(
                    eventId = eventId,
                    originalDateIso = occurrenceDateIso,
                    type = RecurrenceExceptionType.CANCELLED,
                    updatedAtUtc = now,
                ),
                updatedAtUtc = now,
                deleted = false,
                deletedAtUtc = null,
                vectorClock = VectorClock.increment(existing.vectorClock, settingsStore.deviceId),
            )
            dao.upsertEvent(next.toRow(dirty = true))
            true
        }
        if (updated) {
            rescheduleAllReminders()
        }
    }

    suspend fun modifySingleOccurrence(
        eventId: String,
        occurrenceDateIso: String,
        overrideTitle: String,
        overrideDescription: String,
        overrideLocation: String,
        overrideAllDay: Boolean,
        overrideStartEpochMillis: Long,
        overrideEndEpochMillis: Long,
        overrideStartDateIso: String,
        overrideEndDateIso: String,
        overrideReminders: List<ReminderSpec>,
    ) {
        val updated = inTransaction {
            val existing = dao.getEventById(eventId)?.toDomain() ?: return@inTransaction false
            val now = System.currentTimeMillis()
            val filtered = existing.exceptions.filterNot { it.originalDateIso == occurrenceDateIso }
            val next = existing.copy(
                exceptions = filtered + RecurrenceException(
                    eventId = eventId,
                    originalDateIso = occurrenceDateIso,
                    type = RecurrenceExceptionType.MODIFIED,
                    overrideTitle = overrideTitle,
                    overrideDescription = overrideDescription,
                    overrideLocation = overrideLocation,
                    overrideAllDay = overrideAllDay,
                    overrideStartEpochMillis = overrideStartEpochMillis,
                    overrideEndEpochMillis = overrideEndEpochMillis,
                    overrideStartDateIso = overrideStartDateIso,
                    overrideEndDateIso = overrideEndDateIso,
                    overrideReminders = overrideReminders,
                    updatedAtUtc = now,
                ),
                updatedAtUtc = now,
                deleted = false,
                deletedAtUtc = null,
                vectorClock = VectorClock.increment(existing.vectorClock, settingsStore.deviceId),
            )
            dao.upsertEvent(next.toRow(dirty = true))
            true
        }
        if (updated) {
            rescheduleAllReminders()
        }
    }

    suspend fun getAllCalendarsIncludingDeleted(): List<CalendarAccount> =
        dao.getAllCalendarsIncludingDeleted().map { it.toDomain() }

    suspend fun getAllEventsIncludingDeleted(): List<CalendarEvent> =
        dao.getAllEventsIncludingDeleted().map { it.toDomain() }

    suspend fun getCalendarsByIds(ids: List<String>): List<CalendarAccount> =
        ids.distinct().chunked(900).flatMap { chunk -> dao.getCalendarsByIds(chunk).map { it.toDomain() } }

    suspend fun getDirtyCalendars(): List<CalendarAccount> =
        dao.getDirtyCalendars().map { it.toDomain() }

    suspend fun getEventsByIds(ids: List<String>): List<CalendarEvent> =
        ids.distinct().chunked(900).flatMap { chunk -> dao.getEventsByIds(chunk).map { it.toDomain() } }

    suspend fun getDirtyEvents(): List<CalendarEvent> =
        dao.getDirtyEvents().map { it.toDomain() }

    suspend fun markSyncedClean(calendars: List<CalendarAccount>, events: List<CalendarEvent>) {
        suspend fun acknowledge() {
            for (calendar in calendars) dao.markCalendarClean(calendar.id, json.encodeToString(calendar.vectorClock))
            for (event in events) dao.markEventClean(event.id, json.encodeToString(event.vectorClock))
        }
        database?.withTransaction { acknowledge() } ?: acknowledge()
    }

    suspend fun applyRemoteCalendar(calendar: CalendarAccount, rescheduleReminders: Boolean = true) {
        val reassigned = inTransaction {
            dao.upsertCalendar(calendar.toRow(dirty = false))
            if (calendar.deleted) reassignActiveEventsToDefaultInTx(calendar.id) else false
        }
        if (reassigned && rescheduleReminders) {
            rescheduleAllReminders()
        }
    }

    suspend fun applyRemoteEvent(event: CalendarEvent, rescheduleReminders: Boolean = true) {
        dao.upsertEvent(event.toRow(dirty = false))
        if (rescheduleReminders) {
            rescheduleAllReminders()
        }
    }

    suspend fun applyMergedCalendar(calendar: CalendarAccount, rescheduleReminders: Boolean = true) {
        val reassigned = inTransaction {
            dao.upsertCalendar(calendar.toRow(dirty = true))
            if (calendar.deleted) reassignActiveEventsToDefaultInTx(calendar.id) else false
        }
        if (reassigned && rescheduleReminders) {
            rescheduleAllReminders()
        }
    }

    suspend fun applyMergedEvent(event: CalendarEvent, rescheduleReminders: Boolean = true) {
        dao.upsertEvent(event.toRow(dirty = true))
        if (rescheduleReminders) {
            rescheduleAllReminders()
        }
    }

    suspend fun hasUnresolvedConflicts(): Boolean = dao.getUnresolvedConflicts().isNotEmpty()

    suspend fun recordConflict(conflict: SyncConflict) {
        dao.upsertConflict(conflict.toRow())
    }

    suspend fun resolveConflictKeepLocal(conflictId: String) = withContext(Dispatchers.Default) {
        val shouldReschedule = inTransaction {
            val conflict = dao.getUnresolvedConflictById(conflictId) ?: return@inTransaction false
            var reschedule = false
            if (conflict.entityType == "EVENT") {
                val snapshotLocal = json.decodeFromString<CalendarEvent>(conflict.localPayloadJson)
                val remote = json.decodeFromString<CalendarEvent>(conflict.remotePayloadJson)
                val live = dao.getEventById(snapshotLocal.id)?.toDomain() ?: snapshotLocal
                val mergedClock = VectorClock.increment(
                    VectorClock.merge(VectorClock.merge(snapshotLocal.vectorClock, live.vectorClock), remote.vectorClock),
                    settingsStore.deviceId,
                )
                dao.upsertEvent(live.copy(updatedAtUtc = System.currentTimeMillis(), vectorClock = mergedClock).toRow(dirty = true))
                reschedule = true
            } else if (conflict.entityType == "CALENDAR") {
                val snapshotLocal = json.decodeFromString<CalendarAccount>(conflict.localPayloadJson)
                val remote = json.decodeFromString<CalendarAccount>(conflict.remotePayloadJson)
                val live = dao.getCalendarById(snapshotLocal.id)?.toDomain() ?: snapshotLocal
                val mergedClock = VectorClock.increment(
                    VectorClock.merge(VectorClock.merge(snapshotLocal.vectorClock, live.vectorClock), remote.vectorClock),
                    settingsStore.deviceId,
                )
                dao.upsertCalendar(live.copy(updatedAtUtc = System.currentTimeMillis(), vectorClock = mergedClock).toRow(dirty = true))
            }
            dao.markConflictResolved(conflictId)
            reschedule
        }
        if (shouldReschedule) {
            rescheduleAllReminders()
        }
    }

    suspend fun resolveConflictKeepRemote(conflictId: String) = withContext(Dispatchers.Default) {
        val shouldReschedule = inTransaction {
            val conflict = dao.getUnresolvedConflictById(conflictId) ?: return@inTransaction false
            var reschedule = false
            if (conflict.entityType == "EVENT") {
                val local = json.decodeFromString<CalendarEvent>(conflict.localPayloadJson)
                val remote = json.decodeFromString<CalendarEvent>(conflict.remotePayloadJson)
                val liveClock = dao.getEventById(local.id)?.toDomain()?.vectorClock ?: emptyMap()
                val mergedClock = VectorClock.increment(
                    VectorClock.merge(VectorClock.merge(local.vectorClock, liveClock), remote.vectorClock),
                    settingsStore.deviceId,
                )
                val winning = remote.copy(updatedAtUtc = System.currentTimeMillis(), vectorClock = mergedClock)
                dao.upsertEvent(winning.toRow(dirty = true))
                reschedule = true
            } else if (conflict.entityType == "CALENDAR") {
                val local = json.decodeFromString<CalendarAccount>(conflict.localPayloadJson)
                val remote = json.decodeFromString<CalendarAccount>(conflict.remotePayloadJson)
                val liveClock = dao.getCalendarById(local.id)?.toDomain()?.vectorClock ?: emptyMap()
                val mergedClock = VectorClock.increment(
                    VectorClock.merge(VectorClock.merge(local.vectorClock, liveClock), remote.vectorClock),
                    settingsStore.deviceId,
                )
                val winning = remote.copy(updatedAtUtc = System.currentTimeMillis(), vectorClock = mergedClock)
                dao.upsertCalendar(winning.toRow(dirty = true))
                if (winning.deleted) {
                    reschedule = reassignActiveEventsToDefaultInTx(winning.id)
                }
            }
            dao.markConflictResolved(conflictId)
            reschedule
        }
        if (shouldReschedule) {
            rescheduleAllReminders()
        }
    }

    suspend fun resolveConflictKeepBoth(conflictId: String) = withContext(Dispatchers.Default) {
        val shouldReschedule = inTransaction {
            val conflict = dao.getUnresolvedConflictById(conflictId) ?: return@inTransaction false
            if (conflict.entityType != "EVENT") return@inTransaction false
            val snapshotLocal = json.decodeFromString<CalendarEvent>(conflict.localPayloadJson)
            val remote = json.decodeFromString<CalendarEvent>(conflict.remotePayloadJson)
            val live = dao.getEventById(snapshotLocal.id)?.toDomain() ?: snapshotLocal
            val mergedClock = VectorClock.increment(
                VectorClock.merge(VectorClock.merge(snapshotLocal.vectorClock, live.vectorClock), remote.vectorClock),
                settingsStore.deviceId,
            )
            // Keep local under original ID with merged clock
            dao.upsertEvent(live.copy(updatedAtUtc = System.currentTimeMillis(), vectorClock = mergedClock).toRow(dirty = true))
            // Save remote as a separate copy if it wasn't a deletion
            if (!remote.deleted) {
                val copyId = UUID.randomUUID().toString()
                val copyEvent = remote.copy(
                    id = copyId,
                    title = "${remote.title} (Remote copy)",
                    deleted = false,
                    deletedAtUtc = null,
                    exceptions = remote.exceptions.map { it.copy(eventId = copyId) },
                    vectorClock = VectorClock.increment(emptyMap(), settingsStore.deviceId),
                    updatedAtUtc = System.currentTimeMillis(),
                )
                dao.upsertEvent(copyEvent.toRow(dirty = true))
            }
            dao.markConflictResolved(conflictId)
            true
        }
        if (shouldReschedule) {
            rescheduleAllReminders()
        }
    }

    suspend fun getSyncState(): SyncStateRow = dao.getSyncState() ?: SyncStateRow()

    suspend fun saveSyncState(state: SyncStateRow) {
        dao.upsertSyncState(state)
    }

    suspend fun beginSyncWithVault(state: SyncStateRow) {
        suspend fun initialize() {
            dao.markAllCalendarsDirty()
            dao.markAllEventsDirty()
            dao.upsertSyncState(state)
        }
        database?.withTransaction { initialize() } ?: initialize()
    }

    suspend fun exportAllToIcs(): String = withContext(Dispatchers.Default) {
        val calendars = dao.getAllCalendarsIncludingDeleted().map { it.toDomain() }.filter { !it.deleted }
        val events = dao.getAllEventsIncludingDeleted().map { it.toDomain() }.filter { !it.deleted }
        IcsCodec.exportToIcs(events, calendarName = "Feyrel Calendar", calendars = calendars)
    }

    suspend fun exportCalendarToIcs(calendarId: String): String = withContext(Dispatchers.Default) {
        val calendar = dao.getCalendarById(calendarId)?.toDomain()?.takeUnless { it.deleted }
            ?: error("Calendar not found")
        val events = dao.getActiveEventsForCalendar(calendarId).map { it.toDomain() }
        IcsCodec.exportToIcs(events, calendarName = calendar.name, calendars = listOf(calendar))
    }

    private suspend fun upsertEventsBatchInTx(events: List<CalendarEvent>) {
        if (events.isEmpty()) return
        val existingById = getEventsByIds(events.map { it.id }).associateBy { it.id }
        val now = System.currentTimeMillis()
        val deviceId = settingsStore.deviceId
        val rows = events.map { event ->
            val existing = existingById[event.id]
            val nextClock = VectorClock.increment(existing?.vectorClock ?: event.vectorClock, deviceId)
            event.copy(
                createdAtUtc = existing?.createdAtUtc ?: if (event.createdAtUtc > 0) event.createdAtUtc else now,
                updatedAtUtc = now,
                deleted = false,
                deletedAtUtc = null,
                vectorClock = nextClock,
            ).toRow(dirty = true)
        }
        dao.upsertEvents(rows)
    }

    private suspend fun upsertCalendarsBatchInTx(calendars: List<CalendarAccount>) {
        if (calendars.isEmpty()) return
        val existingById = getCalendarsByIds(calendars.map { it.id }).associateBy { it.id }
        val now = System.currentTimeMillis()
        val deviceId = settingsStore.deviceId
        val rows = calendars.map { cal ->
            val existing = existingById[cal.id]
            val nextClock = VectorClock.increment(existing?.vectorClock ?: cal.vectorClock, deviceId)
            cal.copy(
                createdAtUtc = existing?.createdAtUtc ?: now,
                updatedAtUtc = now,
                vectorClock = nextClock,
            ).toRow(dirty = true)
        }
        dao.upsertCalendars(rows)
    }

    suspend fun importFromIcs(icsContent: String, targetCalendarId: String? = null): IcsCodec.ImportResult {
        val fallbackCalId = targetCalendarId ?: ensureDefaultCalendar().id
        val result = withContext(Dispatchers.Default) {
            IcsCodec.importFromIcs(icsContent, fallbackCalId, ZoneId.systemDefault())
        }
        // File imports never overwrite an edit or resurrect a deletion, even across calendars.
        val imported = inTransaction {
            val existing = getEventsByIds(result.events.map { it.id }).mapTo(mutableSetOf()) { it.id }
            val fresh = result.events.filter { existing.add(it.id) }
            val finalEvents = if (fresh.isNotEmpty() && targetCalendarId == null && result.calendars.isNotEmpty()) {
                val allLocalCals = dao.getAllCalendarsIncludingDeleted().map { it.toDomain() }
                val knownLocalIds = allLocalCals.mapTo(mutableSetOf()) { it.id }
                val activeById = allLocalCals.filter { !it.deleted }.associateBy { it.id }.toMutableMap()
                val activeByName = allLocalCals
                    .filter { !it.deleted }
                    .associateBy { it.name.trim().lowercase(Locale.ROOT) }
                    .toMutableMap()
                val defaultCal = loadOrCreateDefaultCalendar()
                val referencedIds = fresh.mapTo(mutableSetOf()) { it.calendarId }
                val resolvedByImportedId = mutableMapOf<String, String>()
                val calendarsToCreate = mutableListOf<CalendarAccount>()

                for (meta in result.calendars) {
                    if (meta.id !in referencedIds) continue
                    val normalizedName = meta.name.trim().lowercase(Locale.ROOT)
                    val resolvedId = when {
                        meta.isDefault || meta.id == DEFAULT_CALENDAR_ID || meta.id == LEGACY_DEFAULT_CALENDAR_ID ->
                            defaultCal.id
                        meta.id in activeById ->
                            meta.id
                        normalizedName in activeByName ->
                            activeByName.getValue(normalizedName).id
                        else -> {
                            val newId = if (meta.id.startsWith("ics-cal:") || meta.id in knownLocalIds) {
                                UUID.randomUUID().toString()
                            } else {
                                meta.id
                            }
                            val created = CalendarAccount(
                                id = newId,
                                name = meta.name.trim(),
                                colorArgb = meta.colorArgb ?: DEFAULT_CALENDAR_COLOR,
                                visible = true,
                                isDefault = false,
                            )
                            calendarsToCreate += created
                            knownLocalIds += newId
                            activeById[newId] = created
                            activeByName[normalizedName] = created
                            newId
                        }
                    }
                    resolvedByImportedId[meta.id] = resolvedId
                }

                upsertCalendarsBatchInTx(calendarsToCreate)
                fresh.map { event ->
                    val targetId = resolvedByImportedId[event.calendarId] ?: fallbackCalId
                    if (targetId == event.calendarId) event else event.copy(calendarId = targetId)
                }
            } else if (targetCalendarId != null) {
                fresh.map { event ->
                    if (event.calendarId == targetCalendarId) event else event.copy(calendarId = targetCalendarId)
                }
            } else {
                fresh
            }
            upsertEventsBatchInTx(finalEvents)
            result.copy(
                events = finalEvents,
                warnings = result.warnings + List(result.events.size - finalEvents.size) { "Skipped existing event UID" },
            )
        }
        if (imported.events.isNotEmpty()) rescheduleAllReminders()
        return imported
    }

    suspend fun exportLocalBackupJson(): String = withContext(Dispatchers.Default) {
        val bundle = LocalBackupBundle(
            exportedAtUtc = System.currentTimeMillis(),
            calendars = dao.getAllCalendarsIncludingDeleted().map { it.toDomain() }.filter { !it.deleted },
            events = dao.getAllEventsIncludingDeleted().map { it.toDomain() }.filter { !it.deleted },
        )
        BackupCodec.encode(bundle)
    }

    suspend fun exportEncryptedBackup(
        passphrase: CharArray,
        profile: KeyDerivation.Argon2Profile = KeyDerivation.DEFAULT_PROFILE,
    ): String = withContext(Dispatchers.Default) {
        val plaintext = exportLocalBackupJson()
        EncryptedBackupCodec.encrypt(
            plaintextUtf8 = plaintext,
            passphrase = passphrase,
            namespace = Namespaces.CALENDAR,
            profile = profile,
        )
    }

    suspend fun restoreEncryptedBackup(encryptedContent: String, passphrase: CharArray): Pair<Int, Int> {
        // Decrypt, authenticate, and validate schema completely BEFORE touching Room!
        val decryptedJson = withContext(Dispatchers.Default) {
            EncryptedBackupCodec.decrypt(
                encryptedJson = encryptedContent,
                passphrase = passphrase,
                expectedNamespace = Namespaces.CALENDAR,
            )
        }
        return restoreLocalBackupJson(decryptedJson)
    }

    suspend fun restoreLocalBackupJson(jsonContent: String): Pair<Int, Int> = withContext(Dispatchers.Default) {
        // Validate completely before modifying the database
        val bundle = BackupCodec.decode(jsonContent)
        require(bundle.calendars.distinctBy { it.id }.size == bundle.calendars.size) { "Duplicate calendar ID" }
        require(bundle.events.distinctBy { it.id }.size == bundle.events.size) { "Duplicate event ID" }
        require(bundle.calendars.none { it.deleted } && bundle.events.none { it.deleted }) {
            "Backup contains deleted entries"
        }
        bundle.calendars.forEach { cal ->
            require(cal.id.isNotBlank() && cal.name.isNotBlank()) { "Backup contains invalid calendar entry" }
        }
        bundle.events.forEach { evt ->
            require(evt.id.isNotBlank() && evt.calendarId.isNotBlank()) { "Backup contains invalid event entry" }
            require(runCatching { LocalDate.parse(evt.startDateIso) }.isSuccess) { "Backup contains invalid startDateIso" }
            require(runCatching { LocalDate.parse(evt.endDateIso) }.isSuccess) { "Backup contains invalid endDateIso" }
            evt.recurrenceRule?.untilDateIso?.let { until ->
                require(runCatching { LocalDate.parse(until) }.isSuccess) { "Backup contains invalid recurrence untilDateIso" }
            }
            evt.exceptions.forEach { exc ->
                require(runCatching { LocalDate.parse(exc.originalDateIso) }.isSuccess) { "Backup contains invalid exception originalDateIso" }
                exc.overrideStartDateIso?.let { d ->
                    require(runCatching { LocalDate.parse(d) }.isSuccess) { "Backup contains invalid exception overrideStartDateIso" }
                }
                exc.overrideEndDateIso?.let { d ->
                    require(runCatching { LocalDate.parse(d) }.isSuccess) { "Backup contains invalid exception overrideEndDateIso" }
                }
            }
        }

        inTransaction {
            val active = dao.getAllCalendarsIncludingDeleted().filterNot { it.deleted }
            val validIds = active.mapTo(mutableSetOf()) { it.id }
            bundle.calendars.mapTo(validIds) { it.id }
            require(bundle.events.all { it.calendarId in validIds }) { "Backup references a missing calendar" }
            val existingDefaultId = active.firstOrNull { it.isDefault }?.id
            var defaultAssigned = existingDefaultId != null
            val normalizedCalendars = bundle.calendars.map { cal ->
                when {
                    cal.id == existingDefaultId -> cal.copy(isDefault = true)
                    cal.isDefault && !defaultAssigned -> {
                        defaultAssigned = true
                        cal
                    }
                    cal.isDefault -> cal.copy(isDefault = false)
                    else -> cal
                }
            }
            upsertCalendarsBatchInTx(normalizedCalendars)
            upsertEventsBatchInTx(bundle.events)
        }
        rescheduleAllReminders()
        bundle.calendars.size to bundle.events.size
    }

    suspend fun rescheduleAllReminders(deliverMissedOngoing: Boolean = false) = withContext(Dispatchers.IO) {
        reminderMutex.withLock {
            val nowMs = System.currentTimeMillis()
            val minEndMillis = nowMs - REMINDER_CANDIDATE_LOOKBACK_MILLIS
            val minDateIso = LocalDate.now(ZoneId.systemDefault()).minusDays(3).toString()
            val candidates = dao.getReminderCandidatesSince(minEndMillis, minDateIso).map { it.toDomain() }
            reminderScheduler.scheduleNext(
                events = candidates,
                deliverMissedOngoing = deliverMissedOngoing,
            )
        }
    }

    suspend fun onReminderAlarmFired(scheduledTriggerMillis: Long?): Int = withContext(Dispatchers.IO) {
        reminderMutex.withLock {
            val nowMs = System.currentTimeMillis()
            val minEndMillis = nowMs - REMINDER_CANDIDATE_LOOKBACK_MILLIS
            val minDateIso = LocalDate.now(ZoneId.systemDefault()).minusDays(3).toString()
            val candidates = dao.getReminderCandidatesSince(minEndMillis, minDateIso).map { it.toDomain() }
            reminderScheduler.dispatchDueAndScheduleNext(
                events = candidates,
                scheduledTriggerMillis = scheduledTriggerMillis,
            )
        }
    }

    private fun CalendarRow.toDomain(): CalendarAccount = CalendarAccount(
        id = id,
        name = name,
        colorArgb = colorArgb,
        visible = visible,
        isDefault = isDefault,
        createdAtUtc = createdAtUtc,
        updatedAtUtc = updatedAtUtc,
        deleted = deleted,
        deletedAtUtc = deletedAtUtc,
        vectorClock = decodeVectorClock(vectorClockJson),
        defaultDurationMinutes = defaultDurationMinutes.coerceIn(1, 1440),
    )

    private fun decodeVectorClock(raw: String): Map<String, Long> =
        if (raw == "{}") emptyMap()
        else runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())

    private fun CalendarAccount.toRow(dirty: Boolean): CalendarRow = CalendarRow(
        id = id,
        name = name,
        colorArgb = colorArgb,
        visible = visible,
        isDefault = isDefault,
        createdAtUtc = createdAtUtc,
        updatedAtUtc = updatedAtUtc,
        deleted = deleted,
        deletedAtUtc = deletedAtUtc,
        vectorClockJson = json.encodeToString(vectorClock),
        dirty = dirty,
        defaultDurationMinutes = defaultDurationMinutes.coerceIn(1, 1440),
    )

    private fun EventRow.toDomain(): CalendarEvent = CalendarEvent(
        id = id,
        calendarId = calendarId,
        title = title,
        description = description,
        location = location,
        allDay = allDay,
        startEpochMillis = startEpochMillis,
        endEpochMillis = endEpochMillis,
        startDateIso = startDateIso,
        endDateIso = endDateIso,
        startLocalTimeIso = startLocalTimeIso,
        durationMinutes = durationMinutes,
        zoneId = zoneId,
        recurrenceRule = recurrenceRuleJson?.let { runCatching { json.decodeFromString<RecurrenceRule>(it) }.getOrNull() },
        reminders = if (remindersJson == "[]") emptyList() else runCatching { json.decodeFromString<List<ReminderSpec>>(remindersJson) }.getOrDefault(emptyList()),
        exceptions = if (exceptionsJson == "[]") emptyList() else runCatching { json.decodeFromString<List<RecurrenceException>>(exceptionsJson) }.getOrDefault(emptyList()),
        createdAtUtc = createdAtUtc,
        updatedAtUtc = updatedAtUtc,
        deleted = deleted,
        deletedAtUtc = deletedAtUtc,
        vectorClock = decodeVectorClock(vectorClockJson),
    )

    private fun CalendarEvent.toRow(dirty: Boolean): EventRow = EventRow(
        id = id,
        calendarId = calendarId,
        title = title,
        description = description,
        location = location,
        allDay = allDay,
        startEpochMillis = startEpochMillis,
        endEpochMillis = endEpochMillis,
        startDateIso = startDateIso,
        endDateIso = endDateIso,
        startLocalTimeIso = startLocalTimeIso,
        durationMinutes = durationMinutes,
        zoneId = zoneId,
        recurrenceRuleJson = recurrenceRule?.let { json.encodeToString(it) },
        remindersJson = json.encodeToString(reminders),
        exceptionsJson = json.encodeToString(exceptions),
        createdAtUtc = createdAtUtc,
        updatedAtUtc = updatedAtUtc,
        deleted = deleted,
        deletedAtUtc = deletedAtUtc,
        vectorClockJson = json.encodeToString(vectorClock),
        dirty = dirty,
    )

    private fun SyncConflictRow.toDomain(): SyncConflict = SyncConflict(
        id = id,
        entityType = entityType,
        entityId = entityId,
        localPayloadJson = localPayloadJson,
        remotePayloadJson = remotePayloadJson,
        summary = summary,
        detectedAtUtc = detectedAtUtc,
        resolved = resolved,
    )

    private fun SyncConflict.toRow(): SyncConflictRow = SyncConflictRow(
        id = id,
        entityType = entityType,
        entityId = entityId,
        localPayloadJson = localPayloadJson,
        remotePayloadJson = remotePayloadJson,
        summary = summary,
        detectedAtUtc = detectedAtUtc,
        resolved = resolved,
    )
}
