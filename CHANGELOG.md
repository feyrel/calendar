# Changelog

All notable changes to Feyrel Calendar are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.3.0] - 2027-01-01

### Added
- Sync settings now let you configure when automatic sync runs: choose a repeating interval (presets from 15 minutes to 24 hours, or a custom interval from 1 to 1440 minutes), a daily sync time, or manual sync only.
- `.ics` exports now include each event's calendar name and color metadata (using standard `X-` properties ignored by other calendar apps), so importing a Feyrel `.ics` file restores events into their matching calendars and creates missing calendars automatically.

## [0.2.1] - 2026-12-22

### Fixed
- Fixed a crash (`ClassCastException`) when saving an event after using a date or time picker in the event editor.
- Fixed saving a recurring event jumping the calendar back to the series' original start date (which caused events in Month view to appear crossed out as past), and disabled the Save button when editing an event with no unsaved changes.
- Eliminated a brief screen flash when saving or deleting an event from the event editor.
- Fixed the default calendar name showing as `General` instead of `Общий` in the Russian localization (while preserving custom calendar names and cross-device sync compatibility).

## [0.2.0] - 2026-12-21

### Added
- Settings → Data & Privacy now lets you export each calendar separately to its own `.ics` file in addition to exporting all calendars at once, and disables `.ics` export for empty calendars.
- Quick Add now supports date ranges with recurrence or times (automatically creating a daily series bounded by the range when a time is given, e.g., `Meeting daily at 17 21.12-24.12` or `Work 09:00-17:00 21.12-24.12`).
- Quick Add now recognizes natural date ranges (`from 21.12 to 24.12`, `с 21.12 по 24.12`, `21-24 Dec`, `Mon-Fri`, `пн-пт`), continuous multi-day timed spans (`Flight 21.12 22:00 - 22.12 06:00`), and multi-date lists (`Dentist 21.12, 23.12, 27.12 15:00`) that create separate events with batch undo.

### Changed
- Renamed the default calendar from `Personal` to `General` (existing untouched default calendars migrate automatically while preserving custom names).
- Shortened status snackbar durations (2 seconds for confirmations like `Event deleted`, 3.5 seconds when `Undo` is shown).

## [0.1.0] - 2026-12-21

### Added
- First public release of Feyrel Calendar for Android (Android 8.0+).
- Natural-language Quick Add in English and Russian with live preview, recurrence, locations, calendars, multiple reminders, and notes.
- Bottom-first Day, Week, Month, and Agenda views with one-tap gap scheduling.
- Customizable themes, color palettes, interface scaling, and launcher icon presets.
- Offline-first local storage with end-to-end encrypted sync (Dropbox, Nextcloud, WebDAV), encrypted `.fcb` backups, and `.ics` import/export.

[Unreleased]: https://github.com/feyrel/calendar/compare/v0.3.0...HEAD
[0.3.0]: https://github.com/feyrel/calendar/compare/v0.2.1...v0.3.0
[0.2.1]: https://github.com/feyrel/calendar/compare/v0.2.0...v0.2.1
[0.2.0]: https://github.com/feyrel/calendar/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/feyrel/calendar/releases/tag/v0.1.0
