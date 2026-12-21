package org.feyrel.calendar.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class CalendarEventCountRow(
    val calendarId: String,
    val count: Int,
)

@Dao
interface CalendarDao {

    @Query("SELECT * FROM calendars WHERE deleted = 0 ORDER BY isDefault DESC, name ASC")
    fun observeActiveCalendars(): Flow<List<CalendarRow>>

    @Query("SELECT * FROM calendars")
    suspend fun getAllCalendarsIncludingDeleted(): List<CalendarRow>

    @Query("SELECT * FROM calendars WHERE id = :id LIMIT 1")
    suspend fun getCalendarById(id: String): CalendarRow?

    @Query("SELECT * FROM calendars WHERE id IN (:ids)")
    suspend fun getCalendarsByIds(ids: List<String>): List<CalendarRow>

    @Query("SELECT * FROM calendars WHERE dirty = 1")
    suspend fun getDirtyCalendars(): List<CalendarRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCalendar(row: CalendarRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCalendars(rows: List<CalendarRow>)

    @Query("UPDATE calendars SET dirty = 0 WHERE id = :id AND vectorClockJson = :clock AND dirty = 1")
    suspend fun markCalendarClean(id: String, clock: String)

    @Query("SELECT * FROM events WHERE deleted = 0 ORDER BY startEpochMillis ASC")
    fun observeActiveEvents(): Flow<List<EventRow>>

    @Query("SELECT calendarId, COUNT(*) AS count FROM events WHERE deleted = 0 GROUP BY calendarId")
    fun observeActiveEventCountsByCalendar(): Flow<List<CalendarEventCountRow>>

    // The agenda also needs one visible event past its lookahead to distinguish an empty
    // calendar from an event beyond the horizon. Grid and timeline pages skip that lookup.
    @Query("""
        WITH visible AS (SELECT id FROM calendars WHERE visible = 1 AND deleted = 0),
        following AS (
            SELECT id FROM events
            WHERE :includeFollowing AND deleted = 0 AND recurrenceRuleJson IS NULL
              AND (calendarId IN (SELECT id FROM visible) OR NOT EXISTS (SELECT 1 FROM calendars WHERE deleted = 0))
              AND ((allDay AND startDateIso > :last) OR (NOT allDay AND startEpochMillis >= :endMillis))
            ORDER BY startEpochMillis LIMIT 1
        )
        SELECT * FROM events WHERE deleted = 0
          AND (calendarId IN (SELECT id FROM visible) OR NOT EXISTS (SELECT 1 FROM calendars WHERE deleted = 0))
          AND (recurrenceRuleJson IS NOT NULL
            OR (allDay AND startDateIso <= :last AND endDateIso >= :first)
            OR (NOT allDay AND startEpochMillis < :endMillis AND endEpochMillis >= :startMillis)
            OR id IN (SELECT id FROM following))
        ORDER BY startEpochMillis
    """)
    fun observeEventsInRange(
        first: String, last: String, startMillis: Long, endMillis: Long, includeFollowing: Boolean,
    ): Flow<List<EventRow>>

    @Query("""
        SELECT * FROM events
        WHERE deleted = 0
          AND (remindersJson != '[]' OR exceptionsJson != '[]')
          AND (recurrenceRuleJson IS NOT NULL
               OR (allDay = 1 AND endDateIso >= :minDateIso)
               OR (allDay = 0 AND endEpochMillis >= :minEndMillis))
    """)
    suspend fun getReminderCandidatesSince(minEndMillis: Long, minDateIso: String): List<EventRow>

    @Query("SELECT * FROM events")
    suspend fun getAllEventsIncludingDeleted(): List<EventRow>

    @Query("SELECT * FROM events WHERE id = :id LIMIT 1")
    suspend fun getEventById(id: String): EventRow?

    @Query("SELECT * FROM events WHERE id IN (:ids)")
    suspend fun getEventsByIds(ids: List<String>): List<EventRow>

    @Query("SELECT * FROM events WHERE deleted = 0 AND calendarId = :calendarId")
    suspend fun getActiveEventsForCalendar(calendarId: String): List<EventRow>

    @Query("SELECT * FROM events WHERE dirty = 1")
    suspend fun getDirtyEvents(): List<EventRow>

    // Each place once, the most recently used first; offered as one-tap locations in Quick Add.
    @Query(
        """
        SELECT location FROM events
        WHERE deleted = 0 AND location != ''
        GROUP BY location
        ORDER BY MAX(updatedAtUtc) DESC
        LIMIT :limit
        """,
    )
    fun observeRecentLocations(limit: Int): Flow<List<String>>

    @Query(
        """
        SELECT * FROM events
        WHERE deleted = 0
          AND (title LIKE '%' || :query || '%' ESCAPE '\'
               OR description LIKE '%' || :query || '%' ESCAPE '\'
               OR location LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY startEpochMillis ASC
        LIMIT 200
        """
    )
    fun searchEvents(query: String): Flow<List<EventRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvent(row: EventRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvents(rows: List<EventRow>)

    @Query("UPDATE events SET dirty = 0 WHERE id = :id AND vectorClockJson = :clock AND dirty = 1")
    suspend fun markEventClean(id: String, clock: String)

    @Query("SELECT * FROM sync_conflicts WHERE resolved = 0 ORDER BY detectedAtUtc DESC")
    fun observeUnresolvedConflicts(): Flow<List<SyncConflictRow>>

    @Query("SELECT * FROM sync_conflicts WHERE resolved = 0")
    suspend fun getUnresolvedConflicts(): List<SyncConflictRow>

    @Query("SELECT * FROM sync_conflicts WHERE id = :id AND resolved = 0 LIMIT 1")
    suspend fun getUnresolvedConflictById(id: String): SyncConflictRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConflict(row: SyncConflictRow)

    @Query("UPDATE sync_conflicts SET resolved = 1 WHERE id = :id")
    suspend fun markConflictResolved(id: String)

    @Query("SELECT * FROM sync_state WHERE id = 1 LIMIT 1")
    fun observeSyncState(): Flow<SyncStateRow?>

    @Query("SELECT * FROM sync_state WHERE id = 1 LIMIT 1")
    suspend fun getSyncState(): SyncStateRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSyncState(state: SyncStateRow)

    @Query("UPDATE calendars SET dirty = 1")
    suspend fun markAllCalendarsDirty()

    @Query("UPDATE events SET dirty = 1")
    suspend fun markAllEventsDirty()
}
