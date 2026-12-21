package org.feyrel.calendar.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "calendars")
data class CalendarRow(
    @PrimaryKey val id: String,
    val name: String,
    val colorArgb: Long,
    val visible: Boolean,
    val isDefault: Boolean,
    val createdAtUtc: Long,
    val updatedAtUtc: Long,
    val deleted: Boolean,
    val deletedAtUtc: Long?,
    val vectorClockJson: String,
    val dirty: Boolean,
    val defaultDurationMinutes: Int = 60,
)

@Entity(
    tableName = "events",
    indices = [
        Index(value = ["calendarId"]),
        Index(value = ["startDateIso"]),
        Index(value = ["deleted", "startEpochMillis"]),
        Index(value = ["dirty"]),
    ],
)
data class EventRow(
    @PrimaryKey val id: String,
    val calendarId: String,
    val title: String,
    val description: String,
    val location: String,
    val allDay: Boolean,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val startDateIso: String,
    val endDateIso: String,
    val startLocalTimeIso: String?,
    val durationMinutes: Int,
    val zoneId: String,
    val recurrenceRuleJson: String?,
    val remindersJson: String,
    val exceptionsJson: String,
    val createdAtUtc: Long,
    val updatedAtUtc: Long,
    val deleted: Boolean,
    val deletedAtUtc: Long?,
    val vectorClockJson: String,
    val dirty: Boolean,
)

@Entity(tableName = "sync_conflicts")
data class SyncConflictRow(
    @PrimaryKey val id: String,
    val entityType: String,
    val entityId: String,
    val localPayloadJson: String,
    val remotePayloadJson: String,
    val summary: String,
    val detectedAtUtc: Long,
    val resolved: Boolean,
)

@Entity(tableName = "sync_state")
data class SyncStateRow(
    @PrimaryKey val id: Int = 1,
    val enabled: Boolean = false,
    val providerType: String = "WEBDAV",
    val serverUrl: String = "",
    val username: String = "",
    val remotePath: String = "feyrel-calendar",
    val vaultId: String = "",
    val allowInsecureHttpDebug: Boolean = false,
    val lastSyncedAtUtc: Long? = null,
    val lastStatus: String = "Not configured",
    val lastError: String? = null,
    val maxEpoch: Long = 0L,
    val lastIndexEtag: String? = null,
    val deviceHeadsJson: String = "{}",
    val localBatchSeq: Long = 0L,
    val dropboxAppKey: String? = null,
    val localFolderUri: String? = null,
)
