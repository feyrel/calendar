# How Feyrel Calendar works

The Android app reads and writes a local Room database. You can create, edit, search and receive reminders without connecting a storage account. Sync exchanges changes between copies of that database.

## Where to make a change

| Module | Responsibility | Depends on |
| --- | --- | --- |
| [app](../app/src/main/kotlin/org/feyrel/calendar/) | Compose screens, Room, notifications, storage access, sign-in and background work | All four core modules |
| [core-model](../core-model/src/main/kotlin/org/feyrel/calendar/model/) | Events, calendars, recurrence, ICS and backup serialization | No other project module |
| [core-parser](../core-parser/src/main/kotlin/org/feyrel/calendar/parser/) | Quick Add grammar, localized syntax help and diagnostics | core-model |
| [core-crypto](../core-crypto/src/main/kotlin/org/feyrel/calendar/crypto/) | Vault keys, authenticated encryption and encrypted backup files | No other project module |
| [core-sync](../core-sync/src/main/kotlin/org/feyrel/calendar/sync/) | Sync protocol, change merging and remote storage providers | core-model and core-crypto |

The core modules run on the JVM. Android-specific decisions, such as when a reminder should wake the device, live in the app.

## From Quick Add to a reminder

1. `QuickCreateSheet` passes the draft to `CalendarViewModel`. The parser uses the calendar list, locale, time zone and current time to interpret the text. Editing the preview does not require a network request.
2. On save, `CalendarRepository` writes the event through `CalendarDao`. Room flows feed the UI. Recurrence rules and exceptions let `RecurrenceEngine` compute the occurrences needed for a date range.
3. `ReminderScheduler` schedules the next alarm with Android's AlarmManager. `ReminderReceiver` handles delivery. `BootReceiver` requests rescheduling after a reboot, app update or clock change.

For a parser change, start with the English and Russian tests in [core-parser](../core-parser/src/test/kotlin/org/feyrel/calendar/parser/). For a display change, see the [Compose and Robolectric tests](../app/src/test/kotlin/org/feyrel/calendar/).

## Sync and recovery

`AppSyncManager` connects a provider to `EncryptedSyncEngine` through `RoomLocalSyncStore`. Nextcloud uses its own sign-in flow and the WebDAV transport. Dropbox uses its own storage API. Manual sync and periodic WorkManager jobs share the same sync logic.

The engine pulls encrypted updates, compares vector clocks and records conflicts for user resolution. It publishes encrypted batches and conditionally updates the index. A client that has missed compacted history can load a snapshot. The [threat model](THREAT_MODEL.md) explains what the storage provider can see.

A backup is a separate, passphrase-protected file. Restoring it validates the contents before replacing local data. ICS is a plaintext interchange format. See [building and testing](BUILDING.md) to run the integration tests.
