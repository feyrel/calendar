package org.feyrel.calendar.sync

import androidx.room.withTransaction
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.CalendarDatabase
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.SyncConflict

class RoomLocalSyncStore(
    private val repository: CalendarRepository,
    private val database: CalendarDatabase? = null,
    private val deferReminderReschedule: Boolean = false,
) : LocalSyncStore {
    private var inTransaction = false
    private var pendingReminderReschedule = false

    override suspend fun getAllCalendars(): List<CalendarAccount> = repository.getAllCalendarsIncludingDeleted()
    override suspend fun getAllEvents(): List<CalendarEvent> = repository.getAllEventsIncludingDeleted()
    override suspend fun getCalendarsByIds(ids: List<String>): List<CalendarAccount> = repository.getCalendarsByIds(ids)
    override suspend fun getDirtyCalendars(): List<CalendarAccount> = repository.getDirtyCalendars()
    override suspend fun getEventsByIds(ids: List<String>): List<CalendarEvent> = repository.getEventsByIds(ids)
    override suspend fun getDirtyEvents(): List<CalendarEvent> = repository.getDirtyEvents()
    override suspend fun applyRemoteCalendar(calendar: CalendarAccount) {
        if (inTransaction || deferReminderReschedule) {
            repository.applyRemoteCalendar(calendar, rescheduleReminders = false)
            if (calendar.deleted) pendingReminderReschedule = true
        } else {
            repository.applyRemoteCalendar(calendar, rescheduleReminders = true)
        }
    }
    override suspend fun applyRemoteEvent(event: CalendarEvent) {
        if (inTransaction || deferReminderReschedule) {
            repository.applyRemoteEvent(event, rescheduleReminders = false)
            pendingReminderReschedule = true
        } else {
            repository.applyRemoteEvent(event, rescheduleReminders = true)
        }
    }
    override suspend fun applyMergedCalendar(calendar: CalendarAccount) {
        if (inTransaction || deferReminderReschedule) {
            repository.applyMergedCalendar(calendar, rescheduleReminders = false)
            if (calendar.deleted) pendingReminderReschedule = true
        } else {
            repository.applyMergedCalendar(calendar, rescheduleReminders = true)
        }
    }
    override suspend fun applyMergedEvent(event: CalendarEvent) {
        if (inTransaction || deferReminderReschedule) {
            repository.applyMergedEvent(event, rescheduleReminders = false)
            pendingReminderReschedule = true
        } else {
            repository.applyMergedEvent(event, rescheduleReminders = true)
        }
    }
    override suspend fun hasUnresolvedConflicts(): Boolean = repository.hasUnresolvedConflicts()
    override suspend fun markSyncedClean(calendars: List<CalendarAccount>, events: List<CalendarEvent>) =
        repository.markSyncedClean(calendars, events)
    override suspend fun recordConflict(conflict: SyncConflict) = repository.recordConflict(conflict)

    suspend fun flushPendingReminders() {
        if (pendingReminderReschedule) {
            pendingReminderReschedule = false
            repository.rescheduleAllReminders()
        }
    }

    override suspend fun runInTransaction(block: suspend () -> Unit) {
        val db = database
        val wasInTransaction = inTransaction
        inTransaction = true
        var committed = false
        try {
            if (db != null) {
                db.withTransaction { block() }
            } else {
                block()
            }
            committed = true
        } finally {
            inTransaction = wasInTransaction
            if (!wasInTransaction && !deferReminderReschedule) {
                val shouldReschedule = pendingReminderReschedule
                pendingReminderReschedule = false
                if (committed && shouldReschedule) {
                    repository.rescheduleAllReminders()
                }
            }
        }
    }
}
