package org.feyrel.calendar.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CalendarRow::class,
        EventRow::class,
        SyncConflictRow::class,
        SyncStateRow::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class CalendarDatabase : RoomDatabase() {
    abstract fun calendarDao(): CalendarDao

    companion object {
        @Volatile
        private var INSTANCE: CalendarDatabase? = null

        private val ADD_SYNC_PROVIDERS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_state ADD COLUMN dropboxAppKey TEXT")
                db.execSQL("ALTER TABLE sync_state ADD COLUMN localFolderUri TEXT")
            }
        }

        private val INDEX_ACTIVE_EVENTS = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX index_events_deleted_startEpochMillis ON events(deleted, startEpochMillis)")
                db.execSQL("DROP INDEX index_events_deleted")
            }
        }

        internal val ADD_CALENDAR_DEFAULT_DURATION = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE calendars ADD COLUMN defaultDurationMinutes INTEGER NOT NULL DEFAULT 60")
            }
        }

        internal val INDEX_DIRTY_EVENTS = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_events_dirty ON events(dirty)")
            }
        }

        fun getInstance(context: Context): CalendarDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CalendarDatabase::class.java,
                    "feyrel_calendar.db",
                ).addMigrations(
                    ADD_SYNC_PROVIDERS,
                    INDEX_ACTIVE_EVENTS,
                    ADD_CALENDAR_DEFAULT_DURATION,
                    INDEX_DIRTY_EVENTS,
                ).build().also { INSTANCE = it }
            }
        }
    }
}
