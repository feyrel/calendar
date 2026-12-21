package org.feyrel.calendar.sync

import kotlinx.serialization.Serializable
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.SyncConflict

@Serializable
data class BatchRef(
    val batchId: String,
    val deviceId: String,
    val seq: Long,
)

@Serializable
data class SyncIndex(
    val formatVersion: Int = CURRENT_VERSION,
    val epoch: Long = 0L,
    val snapshotId: String? = null,
    val deviceHeads: Map<String, Long> = emptyMap(),
    val activeBatches: List<BatchRef> = emptyList(),
    val updatedAtUtc: Long = 0L,
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

@Serializable
data class SyncBatch(
    val formatVersion: Int = CURRENT_VERSION,
    val batchId: String,
    val deviceId: String,
    val seq: Long,
    val createdAtUtc: Long,
    val calendars: List<CalendarAccount> = emptyList(),
    val events: List<CalendarEvent> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

@Serializable
data class SyncSnapshot(
    val formatVersion: Int = CURRENT_VERSION,
    val snapshotId: String,
    val epoch: Long,
    val createdAtUtc: Long,
    val calendars: List<CalendarAccount> = emptyList(),
    val events: List<CalendarEvent> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

data class SyncLocalState(
    val vaultId: String = "",
    val maxEpoch: Long = 0L,
    val lastIndexEtag: String? = null,
    val deviceHeads: Map<String, Long> = emptyMap(),
    val localBatchSeq: Long = 0L,
)

data class SyncOutcome(
    val pushedCalendars: Int,
    val pushedEvents: Int,
    val pulledCalendars: Int,
    val pulledEvents: Int,
    val conflictsDetected: Int,
    val epoch: Long,
    val compactedSnapshot: Boolean,
    val newState: SyncLocalState,
)

/**
 * Persistence boundary for [EncryptedSyncEngine].
 * Implemented by Room in :app and by an in-memory fake in :core-sync tests.
 */
interface LocalSyncStore {
    suspend fun getAllCalendars(): List<CalendarAccount>
    suspend fun getAllEvents(): List<CalendarEvent>
    suspend fun getCalendarsByIds(ids: List<String>): List<CalendarAccount>
    suspend fun getDirtyCalendars(): List<CalendarAccount>
    suspend fun getEventsByIds(ids: List<String>): List<CalendarEvent>
    suspend fun getDirtyEvents(): List<CalendarEvent>
    suspend fun applyRemoteCalendar(calendar: CalendarAccount)
    suspend fun applyRemoteEvent(event: CalendarEvent)
    suspend fun applyMergedCalendar(calendar: CalendarAccount) {
        applyRemoteCalendar(calendar)
    }
    suspend fun applyMergedEvent(event: CalendarEvent) {
        applyRemoteEvent(event)
    }
    suspend fun hasUnresolvedConflicts(): Boolean = false
    suspend fun markSyncedClean(calendars: List<CalendarAccount>, events: List<CalendarEvent>)
    suspend fun recordConflict(conflict: SyncConflict)
    suspend fun runInTransaction(block: suspend () -> Unit) {
        block()
    }
}
