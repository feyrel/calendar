package org.feyrel.calendar.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.feyrel.calendar.R
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.AppFontSize
import org.feyrel.calendar.data.prefs.AppIconConfig
import org.feyrel.calendar.data.prefs.AppLanguage
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.PendingDropboxAuth
import org.feyrel.calendar.data.prefs.SyncSchedule
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimeFormatPreference
import org.feyrel.calendar.data.prefs.TimelineMode
import org.feyrel.calendar.resolveLocale
import org.feyrel.calendar.crypto.EncryptedBackupCodec
import org.feyrel.calendar.crypto.EncryptedBackupFile
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.model.IcsCodec
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.model.SyncConflict
import org.feyrel.calendar.parser.CalendarTarget
import org.feyrel.calendar.parser.ParseContext
import org.feyrel.calendar.parser.ParseResult
import org.feyrel.calendar.parser.PlaintextEventParser
import org.feyrel.calendar.sync.AppSyncManager
import org.feyrel.calendar.sync.DropboxAuthorization
import org.feyrel.calendar.sync.NextcloudLoginFlow
import org.feyrel.calendar.sync.PreparedSyncConnection
import org.feyrel.calendar.sync.SyncTarget
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Arrays
import java.util.UUID

enum class CalendarViewMode(val label: String, @StringRes val labelRes: Int) {
    YEAR("Year", R.string.view_mode_year),
    MONTH("Month", R.string.view_mode_month),
    WEEK("Week", R.string.view_mode_week),
    DAY("Day", R.string.view_mode_day),
}

private const val RECENT_LOCATION_COUNT = 4
private const val SEARCH_DEBOUNCE_MS = 150L
private const val DEFAULT_ICS_EXPORT_FILE_NAME = "feyrel-calendar-export.ics"

internal fun icsExportFileName(calendarName: String? = null): String {
    val slug = calendarName
        ?.trim()
        ?.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]+"""), "-")
        ?.replace(Regex("""\s+"""), "-")
        ?.replace(Regex("""-+"""), "-")
        ?.trim('-', '.')
        ?.take(64)
        ?.trim('-', '.')
        .orEmpty()
    return if (slug.isEmpty()) DEFAULT_ICS_EXPORT_FILE_NAME else "feyrel-calendar-$slug.ics"
}

internal class CalendarStatusMessage(
    val text: String,
    val undo: (() -> Unit)? = null,
    private val resolver: ((Context) -> String)? = null,
) {
    fun resolve(context: Context): String = resolver?.invoke(context) ?: text
}

sealed interface SyncSetupStep {
    data object ConnectStorage : SyncSetupStep
    data class EnterPassphrase(val prepared: PreparedSyncConnection) : SyncSetupStep
}

data class SyncSetupUiState(
    val step: SyncSetupStep = SyncSetupStep.ConnectStorage,
    val isConnecting: Boolean = false,
    val waitingForNextcloudApproval: Boolean = false,
    val setupError: String? = null,
)

class CalendarViewModel(
    private val repository: CalendarRepository,
    private val settingsStore: AppSettingsStore,
    private val syncManagerProvider: () -> AppSyncManager? = { null },
    private val clock: Clock? = null,
    private val zoneId: ZoneId? = null,
) : ViewModel() {

    private fun currentZone(): ZoneId = zoneId ?: ZoneId.systemDefault()
    private fun currentClock(): Clock = clock ?: Clock.system(currentZone())

    private var pendingEncryptedBackupPassphrase: CharArray? = null
    private var pendingIcsExportCalendar: CalendarAccount? = null

    fun stageIcsExportCalendar(calendar: CalendarAccount?) {
        pendingIcsExportCalendar = calendar
    }

    private fun consumeIcsExportCalendar(): CalendarAccount? {
        val staged = pendingIcsExportCalendar
        pendingIcsExportCalendar = null
        return staged
    }

    fun stageEncryptedBackupPassphrase(passphrase: String) {
        clearPendingEncryptedBackupPassphrase()
        pendingEncryptedBackupPassphrase = passphrase.toCharArray()
    }

    private fun consumeEncryptedBackupPassphrase(): CharArray? {
        val staged = pendingEncryptedBackupPassphrase
        pendingEncryptedBackupPassphrase = null
        return staged
    }

    private fun clearPendingEncryptedBackupPassphrase() {
        pendingEncryptedBackupPassphrase?.let { Arrays.fill(it, '\u0000') }
        pendingEncryptedBackupPassphrase = null
    }

    override fun onCleared() {
        nextcloudPollJob?.cancel()
        clearPendingEncryptedBackupPassphrase()
        pendingIcsExportCalendar = null
        super.onCleared()
    }

    private val parser by lazy { PlaintextEventParser() }

    val settings: StateFlow<AppSettings> = settingsStore.settings

    val calendars: StateFlow<List<CalendarAccount>> = repository.activeCalendars
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val calendarEventCounts: StateFlow<Map<String, Int>> = repository.activeEventCountsByCalendar
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val unresolvedConflicts: StateFlow<List<SyncConflict>> = repository.unresolvedConflicts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncState: StateFlow<SyncStateRow?> = repository.syncState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Places used most recently, offered as one-tap locations in Quick Add. */
    val recentLocations: StateFlow<List<String>> = repository.recentLocations(RECENT_LOCATION_COUNT)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _viewMode = MutableStateFlow(CalendarViewMode.MONTH)
    val viewMode: StateFlow<CalendarViewMode> = _viewMode.asStateFlow()

    private val _selectedDate = MutableStateFlow(LocalDate.now(currentClock().withZone(currentZone())))
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    private val _todayJumpTick = MutableStateFlow(0)
    val todayJumpTick: StateFlow<Int> = _todayJumpTick.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
    val searchResults: StateFlow<List<CalendarEvent>> = _searchQuery
        .debounce { q -> if (q.isBlank()) 0L else SEARCH_DEBOUNCE_MS }
        .flatMapLatest { q ->
            if (q.isBlank()) flowOf(emptyList()) else repository.searchEvents(q)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _statusMessage = MutableStateFlow<CalendarStatusMessage?>(null)
    internal val statusMessage: StateFlow<CalendarStatusMessage?> = _statusMessage.asStateFlow()

    var quickAddDraft: String = ""
        private set

    fun setQuickAddDraft(text: String) {
        quickAddDraft = text
    }

    fun clearQuickAddDraft() {
        quickAddDraft = ""
    }

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncSetupState = MutableStateFlow(SyncSetupUiState())
    val syncSetupState: StateFlow<SyncSetupUiState> = _syncSetupState.asStateFlow()

    private var nextcloudPollJob: Job? = null

    fun eventsInRange(first: LocalDate, last: LocalDate, zone: ZoneId, includeFollowing: Boolean) =
        repository.eventsInRange(first, last, zone, includeFollowing)

    fun today(): LocalDate = LocalDate.now(currentClock().withZone(currentZone()))

    fun setViewMode(mode: CalendarViewMode) {
        _viewMode.value = mode
    }

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    fun jumpToToday() {
        _selectedDate.value = today()
        _todayJumpTick.value = _todayJumpTick.value + 1
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    internal fun clearStatusMessage(message: CalendarStatusMessage) {
        _statusMessage.compareAndSet(message, null)
    }

    fun postStatusMessage(msg: String) {
        _statusMessage.value = CalendarStatusMessage(msg)
    }

    private fun postLocalizedStatus(fallbackText: String, resolver: (Context) -> String) {
        _statusMessage.value = CalendarStatusMessage(fallbackText, resolver = resolver)
    }

    fun findBestOccurrenceForEdit(event: CalendarEvent): EventOccurrence? {
        val zone = currentZone()
        val startDate = runCatching { LocalDate.parse(event.startDateIso) }.getOrElse { today() }
        if (event.recurrenceRule == null) {
            val anchor = if (event.allDay) {
                startDate
            } else {
                Instant.ofEpochMilli(event.startEpochMillis).atZone(zone).toLocalDate()
            }
            return RecurrenceEngine.expandEvents(listOf(event), anchor.minusDays(1), anchor.plusDays(1), zone).firstOrNull()
        }
        val nowDate = today()
        RecurrenceEngine.expandEvents(listOf(event), nowDate, nowDate.plusYears(2), zone)
            .firstOrNull()?.let { return it }
        RecurrenceEngine.expandEvents(listOf(event), startDate, startDate.plusYears(2), zone)
            .firstOrNull()?.let { return it }
        RecurrenceEngine.expandEvents(listOf(event), nowDate.minusYears(2), nowDate, zone)
            .firstOrNull()?.let { return it }
        val eventZone = runCatching { ZoneId.of(event.zoneId) }.getOrDefault(zone)
        val endDate = runCatching { LocalDate.parse(event.endDateIso) }.getOrDefault(startDate)
        val startZdt = Instant.ofEpochMilli(event.startEpochMillis).atZone(eventZone).withZoneSameInstant(zone)
        val endZdt = Instant.ofEpochMilli(event.endEpochMillis).atZone(eventZone).withZoneSameInstant(zone)
        return EventOccurrence(
            event = event,
            occurrenceDateIso = event.startDateIso,
            startDate = startDate,
            endDateInclusive = endDate,
            startZoned = startZdt,
            endZoned = endZdt,
            title = event.title,
            description = event.description,
            location = event.location,
            allDay = event.allDay,
            reminders = event.reminders,
            isRecurringInstance = true,
            isExceptionOverride = false,
        )
    }

    fun parseQuickInput(
        input: String,
        preselectedDate: LocalDate?,
        preselectedStartTime: java.time.LocalTime? = null,
        preselectedDurationMinutes: Int? = null,
    ): ParseResult {
        val cals = calendars.value
        val locale = resolveLocale(settings.value.language)
        val targets = cals.flatMap { cal ->
            val primary = CalendarTarget(cal.id, cal.name, cal.colorArgb, cal.defaultDurationMinutes)
            if (cal.isDefault && cal.name == CalendarRepository.DEFAULT_CALENDAR_NAME && locale.language == "ru") {
                listOf(
                    CalendarTarget(cal.id, "Общий", cal.colorArgb, cal.defaultDurationMinutes),
                    primary,
                )
            } else {
                listOf(primary)
            }
        }
        val defaultCal = cals.firstOrNull { it.isDefault } ?: cals.firstOrNull()
        val ctx = ParseContext(
            clock = currentClock(),
            zoneId = currentZone(),
            locale = locale,
            preselectedDate = preselectedDate,
            availableCalendars = targets,
            defaultCalendarId = defaultCal?.id,
            defaultDurationMinutes = defaultCal?.defaultDurationMinutes ?: CalendarAccount.DEFAULT_DURATION_MINUTES,
            preselectedStartTime = preselectedStartTime,
            preselectedDurationMinutes = preselectedDurationMinutes,
            use24HourClock = settings.value.timeFormat.is24Hour,
        )
        return parser.parse(input, ctx)
    }

    fun saveQuickParsed(result: ParseResult, onSaved: () -> Unit = {}) {
        if (!result.canSave) return
        viewModelScope.launch {
            val defaultCal = repository.ensureDefaultCalendar()
            val events = result.toCalendarEvents(fallbackCalendarId = defaultCal.id)
            val savedList = events.map { repository.saveEvent(it) }
            val first = savedList.first()
            _selectedDate.value = LocalDate.parse(first.startDateIso)
            _statusMessage.value = if (savedList.size == 1) {
                CalendarStatusMessage(
                    text = "Saved \"${first.title}\"",
                    undo = { undoQuickSave(savedList) },
                ) { it.getString(R.string.status_saved_event, first.title) }
            } else {
                CalendarStatusMessage(
                    text = "Saved ${savedList.size} events: \"${first.title}\"",
                    undo = { undoQuickSave(savedList) },
                ) { it.getString(R.string.status_saved_events_count, savedList.size, first.title) }
            }
            onSaved()
        }
    }

    private fun undoQuickSave(events: List<CalendarEvent>) {
        if (events.isEmpty()) return
        viewModelScope.launch {
            events.forEach { repository.deleteEventSeries(it.id) }
            val first = events.first()
            if (events.size == 1) {
                postLocalizedStatus("Removed \"${first.title}\"") {
                    it.getString(R.string.status_removed_event, first.title)
                }
            } else {
                postLocalizedStatus("Removed ${events.size} events: \"${first.title}\"") {
                    it.getString(R.string.status_removed_events_count, events.size, first.title)
                }
            }
        }
    }

    fun saveEvent(
        event: CalendarEvent,
        selectDate: LocalDate? = LocalDate.parse(event.startDateIso),
        onSaved: () -> Unit = {},
    ) {
        viewModelScope.launch {
            val defaultCal = repository.ensureDefaultCalendar()
            val fixed = if (event.calendarId.isBlank()) event.copy(calendarId = defaultCal.id) else event
            repository.saveEvent(fixed)
            selectDate?.let { _selectedDate.value = it }
            postLocalizedStatus("Saved \"${fixed.title}\"") {
                it.getString(R.string.status_saved_event, fixed.title)
            }
            onSaved()
        }
    }

    fun deleteEventSeries(eventId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteEventSeries(eventId)
            postLocalizedStatus("Event deleted") { it.getString(R.string.status_event_deleted) }
            onDone()
        }
    }

    fun cancelSingleOccurrence(eventId: String, occurrenceDateIso: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            repository.cancelSingleOccurrence(eventId, occurrenceDateIso)
            postLocalizedStatus("Occurrence cancelled") { it.getString(R.string.status_occurrence_cancelled) }
            onDone()
        }
    }

    fun modifySingleOccurrence(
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
        onDone: () -> Unit = {},
    ) {
        viewModelScope.launch {
            repository.modifySingleOccurrence(
                eventId = eventId,
                occurrenceDateIso = occurrenceDateIso,
                overrideTitle = overrideTitle,
                overrideDescription = overrideDescription,
                overrideLocation = overrideLocation,
                overrideAllDay = overrideAllDay,
                overrideStartEpochMillis = overrideStartEpochMillis,
                overrideEndEpochMillis = overrideEndEpochMillis,
                overrideStartDateIso = overrideStartDateIso,
                overrideEndDateIso = overrideEndDateIso,
                overrideReminders = overrideReminders,
            )
            postLocalizedStatus("Occurrence updated") { it.getString(R.string.status_occurrence_updated) }
            onDone()
        }
    }

    fun createCalendar(
        name: String,
        colorArgb: Long,
        defaultDurationMinutes: Int = CalendarAccount.DEFAULT_DURATION_MINUTES,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val clampedDuration = defaultDurationMinutes.coerceIn(1, 1440)
        viewModelScope.launch {
            repository.saveCalendar(
                CalendarAccount(
                    id = UUID.randomUUID().toString(),
                    name = trimmed,
                    colorArgb = colorArgb,
                    visible = true,
                    isDefault = false,
                    defaultDurationMinutes = clampedDuration,
                )
            )
            postLocalizedStatus("Created calendar \"$trimmed\"") {
                it.getString(R.string.status_created_calendar, trimmed)
            }
        }
    }

    fun toggleCalendarVisibility(calendar: CalendarAccount) {
        viewModelScope.launch {
            repository.saveCalendar(calendar.copy(visible = !calendar.visible))
        }
    }

    fun updateCalendar(calendar: CalendarAccount) {
        viewModelScope.launch {
            repository.saveCalendar(
                calendar.copy(defaultDurationMinutes = calendar.defaultDurationMinutes.coerceIn(1, 1440))
            )
        }
    }

    fun deleteCalendar(calendarId: String) {
        viewModelScope.launch {
            repository.deleteCalendar(calendarId)
            postLocalizedStatus("Calendar deleted") { it.getString(R.string.status_calendar_deleted) }
        }
    }

    fun setTheme(theme: ThemePreference) = settingsStore.setTheme(theme)
    fun setLanguage(language: AppLanguage) = settingsStore.setLanguage(language)
    fun setAppIcon(icon: AppIconConfig) = settingsStore.setAppIcon(icon)
    fun setAccentColor(argb: Long?) = settingsStore.setAccentColor(argb)
    fun setBackgroundColor(argb: Long?, darkTheme: Boolean) = settingsStore.setBackgroundColor(argb, darkTheme)
    fun setFontSize(size: AppFontSize) = settingsStore.setFontSize(size)
    fun resetThemeColors() = settingsStore.resetThemeColors()
    fun setWeekStartDay(day: DayOfWeek) = settingsStore.setWeekStartDay(day)
    fun setTimeFormat(format: TimeFormatPreference) = settingsStore.setTimeFormat(format)
    fun setDefaultReminderMinutes(minutes: Int) = settingsStore.setDefaultReminderMinutes(minutes)
    fun setHideNotificationDetailsOnLockScreen(hide: Boolean) = settingsStore.setHideNotificationDetailsOnLockScreen(hide)
    fun setTimelineMode(mode: TimelineMode) = settingsStore.setTimelineMode(mode)
    fun setShowPastEvents(show: Boolean) = settingsStore.setShowPastEvents(show)
    fun setSyncSchedule(schedule: SyncSchedule) {
        settingsStore.setSyncSchedule(schedule)
        val mgr = syncManagerProvider() ?: return
        viewModelScope.launch {
            mgr.rescheduleSyncIfEnabled()
        }
    }
    fun shouldPromptNotificationPermission(): Boolean = !settingsStore.hasPromptedNotificationPermission()
    fun markNotificationPermissionPrompted() = settingsStore.markNotificationPermissionPrompted()
    fun shouldPromptReminderNotifications(): Boolean = !settingsStore.hasPromptedReminderNotifications()
    fun markReminderNotificationsPrompted() = settingsStore.markReminderNotificationsPrompted()

    fun resolveConflictKeepLocal(conflictId: String) {
        viewModelScope.launch {
            repository.resolveConflictKeepLocal(conflictId)
            postLocalizedStatus("Conflict resolved: kept local version") {
                it.getString(R.string.status_conflict_kept_local)
            }
        }
    }

    fun resolveConflictKeepRemote(conflictId: String) {
        viewModelScope.launch {
            repository.resolveConflictKeepRemote(conflictId)
            postLocalizedStatus("Conflict resolved: kept remote version") {
                it.getString(R.string.status_conflict_kept_remote)
            }
        }
    }

    fun resolveConflictKeepBoth(conflictId: String) {
        viewModelScope.launch {
            repository.resolveConflictKeepBoth(conflictId)
            postLocalizedStatus("Conflict resolved: kept both versions") {
                it.getString(R.string.status_conflict_kept_both)
            }
        }
    }

    suspend fun exportIcs(): String = repository.exportAllToIcs()

    suspend fun exportCalendarIcs(calendarId: String): String = repository.exportCalendarToIcs(calendarId)

    fun importIcs(content: String) {
        viewModelScope.launch {
            runCatching { repository.importFromIcs(content) }
                .onSuccess { res ->
                    val warn = if (res.warnings.isNotEmpty()) " (${res.warnings.size} skipped)" else ""
                    postLocalizedStatus("Imported ${res.events.size} events$warn") { ctx ->
                        val base = ctx.resources.getQuantityString(
                            R.plurals.status_imported_events_count,
                            res.events.size,
                            res.events.size,
                        )
                        if (res.warnings.isNotEmpty()) {
                            "$base ${ctx.getString(R.string.status_imported_events_skipped_suffix, res.warnings.size)}"
                        } else base
                    }
                }
                .onFailure { e ->
                    postLocalizedStatus("ICS import failed: ${e.message}") {
                        it.getString(R.string.status_ics_import_failed, e.message.orEmpty())
                    }
                }
        }
    }

    suspend fun exportEncryptedBackup(passphrase: String): String {
        val chars = passphrase.toCharArray()
        return try {
            repository.exportEncryptedBackup(chars)
        } finally {
            java.util.Arrays.fill(chars, '\u0000')
        }
    }

    fun restoreEncryptedBackup(content: String, passphrase: String) {
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            try {
                runCatching { repository.restoreEncryptedBackup(content, chars) }
                    .onSuccess { (cals, evts) ->
                        postLocalizedStatus("Restored $cals calendars and $evts events from encrypted backup") { ctx ->
                            val calsStr = ctx.resources.getQuantityString(R.plurals.count_calendars, cals, cals)
                            val evtsStr = ctx.resources.getQuantityString(R.plurals.count_events, evts, evts)
                            ctx.getString(R.string.status_restored_encrypted, calsStr, evtsStr)
                        }
                    }
                    .onFailure { e ->
                        postLocalizedStatus("Encrypted restore failed (existing data unchanged): ${e.message}") {
                            it.getString(R.string.status_encrypted_restore_failed, e.message.orEmpty())
                        }
                    }
            } finally {
                java.util.Arrays.fill(chars, '\u0000')
            }
        }
    }

    fun restoreBackupJson(content: String) {
        viewModelScope.launch {
            runCatching { repository.restoreLocalBackupJson(content) }
                .onSuccess { (cals, evts) ->
                    postLocalizedStatus("Restored $cals calendars and $evts events") { ctx ->
                        val calsStr = ctx.resources.getQuantityString(R.plurals.count_calendars, cals, cals)
                        val evtsStr = ctx.resources.getQuantityString(R.plurals.count_events, evts, evts)
                        ctx.getString(R.string.status_restored_json, calsStr, evtsStr)
                    }
                }
                .onFailure { e ->
                    postLocalizedStatus("Restore failed (existing data unchanged): ${e.message}") {
                        it.getString(R.string.status_restore_unchanged_failed, e.message.orEmpty())
                    }
                }
        }
    }

    fun prepareStorageConnection(target: SyncTarget) {
        val mgr = syncManagerProvider() ?: return
        if (_syncSetupState.value.isConnecting || _isSyncing.value) return
        nextcloudPollJob?.cancel()
        nextcloudPollJob = null
        viewModelScope.launch {
            _syncSetupState.update {
                it.copy(isConnecting = true, waitingForNextcloudApproval = false, setupError = null)
            }
            mgr.prepareConnection(target)
                .onSuccess { prepared ->
                    _syncSetupState.value = SyncSetupUiState(step = SyncSetupStep.EnterPassphrase(prepared))
                }
                .onFailure { err ->
                    _syncSetupState.update {
                        it.copy(isConnecting = false, setupError = err.message ?: "Sync setup failed")
                    }
                }
        }
    }

    fun completeSyncWithPassphrase(passphrase: String) {
        val mgr = syncManagerProvider() ?: return
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            _syncSetupState.update { it.copy(setupError = null) }
            try {
                mgr.completeSetupWithPassphrase(passphrase)
                    .onSuccess {
                        _syncSetupState.value = SyncSetupUiState()
                        postStatusMessage(it)
                    }
                    .onFailure { err ->
                        val msg = err.message
                        _syncSetupState.update { it.copy(setupError = msg) }
                        if (msg != null) postStatusMessage(msg)
                        else postLocalizedStatus("Sync setup failed") { it.getString(R.string.status_sync_setup_failed) }
                    }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun cancelSyncSetupStep() {
        nextcloudPollJob?.cancel()
        nextcloudPollJob = null
        syncManagerProvider()?.cancelPendingConnection()
        settingsStore.clearPendingDropboxAuth()
        _syncSetupState.value = SyncSetupUiState()
    }

    fun clearSyncSetupError() {
        _syncSetupState.update { it.copy(setupError = null) }
    }

    fun startDropboxRedirectAuth(appKey: String, redirectUri: String): String? {
        nextcloudPollJob?.cancel()
        nextcloudPollJob = null
        val cleanKey = appKey.trim()
        val verifier = DropboxAuthorization.createVerifier()
        val state = DropboxAuthorization.createState()
        return runCatching {
            DropboxAuthorization.consentUrl(cleanKey, verifier, redirectUri, state)
        }.onSuccess {
            settingsStore.savePendingDropboxAuth(PendingDropboxAuth(cleanKey, verifier, state, redirectUri))
            _syncSetupState.update { it.copy(setupError = null) }
        }.onFailure { err ->
            _syncSetupState.update { it.copy(setupError = err.message) }
        }.getOrNull()
    }

    fun handleDropboxOAuthCallback(uri: Uri) {
        val pending = settingsStore.consumePendingDropboxAuth()
        val oauthError = uri.getQueryParameter("error")
        if (oauthError != null) {
            val desc = uri.getQueryParameter("error_description")
            _syncSetupState.update {
                it.copy(setupError = desc ?: "Dropbox sign-in was cancelled.")
            }
            return
        }
        val code = uri.getQueryParameter("code")?.trim()
        val returnedState = uri.getQueryParameter("state")
        if (pending == null || code.isNullOrEmpty() || returnedState != pending.state) {
            _syncSetupState.update {
                it.copy(setupError = "Dropbox sign-in expired or could not be verified. Please try again.")
            }
            return
        }
        prepareStorageConnection(
            SyncTarget.Dropbox(
                appKey = pending.appKey,
                code = code,
                verifier = pending.verifier,
                redirectUri = pending.redirectUri,
            ),
        )
    }

    fun startNextcloudLogin(
        serverAddress: String,
        allowInsecureHttp: Boolean,
        onOpenBrowser: (String) -> Unit,
    ) {
        val mgr = syncManagerProvider() ?: return
        nextcloudPollJob?.cancel()
        nextcloudPollJob = viewModelScope.launch {
            _syncSetupState.update {
                it.copy(isConnecting = true, waitingForNextcloudApproval = false, setupError = null)
            }
            try {
                val flow = mgr.nextcloudLoginFlow(allowInsecureHttp)
                val normalized = flow.normalizeServerUrl(serverAddress)
                val session = flow.start(normalized)
                _syncSetupState.update {
                    it.copy(isConnecting = false, waitingForNextcloudApproval = true, setupError = null)
                }
                onOpenBrowser(session.loginUrl)

                var credentials: org.feyrel.calendar.sync.NextcloudCredentials? = null
                for (attempt in 1..150) {
                    delay(2_000L)
                    credentials = flow.poll(session)
                    if (credentials != null) break
                }
                if (credentials == null) {
                    _syncSetupState.update {
                        it.copy(
                            waitingForNextcloudApproval = false,
                            setupError = "Nextcloud sign-in timed out. Please try again.",
                        )
                    }
                    return@launch
                }
                _syncSetupState.update {
                    it.copy(waitingForNextcloudApproval = false, isConnecting = true, setupError = null)
                }
                val davUrl = NextcloudLoginFlow.webDavBaseUrl(credentials)
                mgr.prepareConnection(
                    SyncTarget.Nextcloud(
                        serverUrl = davUrl,
                        username = credentials.loginName,
                        appPassword = credentials.appPassword,
                        allowInsecureHttp = allowInsecureHttp,
                    ),
                ).onSuccess { prepared ->
                    _syncSetupState.value = SyncSetupUiState(step = SyncSetupStep.EnterPassphrase(prepared))
                }.onFailure { err ->
                    _syncSetupState.update {
                        it.copy(isConnecting = false, setupError = err.message ?: "Sync setup failed")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncSetupState.update {
                    it.copy(
                        isConnecting = false,
                        waitingForNextcloudApproval = false,
                        setupError = e.message ?: "Nextcloud sign-in failed",
                    )
                }
            }
        }
    }

    fun cancelNextcloudLogin() {
        nextcloudPollJob?.cancel()
        nextcloudPollJob = null
        _syncSetupState.update {
            it.copy(isConnecting = false, waitingForNextcloudApproval = false)
        }
    }

    fun configureAndSync(target: SyncTarget, passphrase: String) {
        val mgr = syncManagerProvider() ?: return
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                mgr.configureAndSync(target, passphrase)
                    .onSuccess { postStatusMessage(it) }
                    .onFailure { err ->
                        val msg = err.message
                        if (msg != null) postStatusMessage(msg)
                        else postLocalizedStatus("Sync setup failed") { it.getString(R.string.status_sync_setup_failed) }
                    }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun exportIcsToUri(context: Context, uri: Uri?) {
        val targetCalendar = consumeIcsExportCalendar()
        if (uri == null) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            try {
                val ics = if (targetCalendar != null) {
                    exportCalendarIcs(targetCalendar.id)
                } else {
                    exportIcs()
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use {
                        it.write(ics.toByteArray(Charsets.UTF_8))
                    } ?: error(appContext.getString(R.string.error_cannot_write_file))
                }
                if (targetCalendar != null) {
                    postLocalizedStatus("Exported \"${targetCalendar.name}\" to ICS") {
                        it.getString(R.string.status_exported_calendar_ics, targetCalendar.localizedDisplayName(it))
                    }
                } else {
                    postLocalizedStatus("Exported ICS") { it.getString(R.string.status_exported_ics) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLocalizedStatus("ICS export failed: ${e.message}") {
                    it.getString(R.string.status_ics_export_failed, e.message.orEmpty())
                }
            }
        }
    }

    fun importIcsFromUri(context: Context, uri: Uri) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        readBoundedUtf8Stream(
                            stream,
                            IcsCodec.MAX_IMPORT_BYTES,
                            appContext.getString(R.string.error_ics_size_limit),
                        )
                    } ?: error(appContext.getString(R.string.error_cannot_read_file))
                }
                importIcs(content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLocalizedStatus("ICS import failed: ${e.message}") {
                    it.getString(R.string.status_ics_import_failed, e.message.orEmpty())
                }
            }
        }
    }

    fun exportEncryptedBackupToUri(context: Context, uri: Uri?) {
        val pass = consumeEncryptedBackupPassphrase()
        val appContext = context.applicationContext
        if (uri == null) {
            pass?.let { Arrays.fill(it, '\u0000') }
            return
        }
        if (pass == null || pass.isEmpty()) {
            pass?.let { Arrays.fill(it, '\u0000') }
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, uri) }
            }
            postLocalizedStatus("Encrypted backup failed") {
                it.getString(R.string.status_encrypted_backup_failed, it.getString(R.string.error_cannot_write_file))
            }
            return
        }
        viewModelScope.launch {
            try {
                val encrypted = withContext(Dispatchers.Default) {
                    repository.exportEncryptedBackup(pass)
                }
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri)?.use {
                        it.write(encrypted.toByteArray(Charsets.UTF_8))
                    } ?: error(appContext.getString(R.string.error_cannot_write_file))
                }
                postLocalizedStatus("Saved encrypted backup") { it.getString(R.string.status_saved_encrypted_backup) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLocalizedStatus("Encrypted backup failed: ${e.message}") {
                    it.getString(R.string.status_encrypted_backup_failed, e.message.orEmpty())
                }
            } finally {
                Arrays.fill(pass, '\u0000')
            }
        }
    }

    fun readBackupFromUri(context: Context, uri: Uri, onEncryptedContent: (String) -> Unit) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        readBackupStream(
                            stream,
                            appContext.getString(R.string.error_backup_size_limit),
                        )
                    } ?: error(appContext.getString(R.string.error_cannot_read_file))
                }
                if (EncryptedBackupCodec.isEncryptedBackup(content)) {
                    onEncryptedContent(content)
                } else {
                    restoreBackupJson(content)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                postLocalizedStatus("Restore failed: ${e.message}") {
                    it.getString(R.string.status_restore_failed, e.message.orEmpty())
                }
            }
        }
    }

    fun triggerSyncNow() {
        val mgr = syncManagerProvider() ?: return
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                mgr.syncNow()
                    .onSuccess { postStatusMessage(it) }
                    .onFailure { err ->
                        val msg = err.message
                        if (msg != null) postStatusMessage(msg)
                        else postLocalizedStatus("Sync failed") { it.getString(R.string.status_sync_failed) }
                    }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun disconnectSync() {
        val mgr = syncManagerProvider() ?: return
        viewModelScope.launch {
            mgr.disconnectSync()
            postLocalizedStatus("Sync disconnected and local credentials cleared") {
                it.getString(R.string.status_sync_disconnected)
            }
        }
    }

    class Factory(
        private val repository: CalendarRepository,
        private val settingsStore: AppSettingsStore,
        private val syncManagerProvider: () -> AppSyncManager,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CalendarViewModel(repository, settingsStore, syncManagerProvider) as T
        }
    }
}


// The encrypted JSON envelope is ASCII and includes Base64 overhead. BackupCodec
// separately enforces the 16 MiB limit on decrypted data and legacy JSON.
internal fun readBackupStream(stream: java.io.InputStream, limitError: String): String =
    readBoundedUtf8Stream(stream, EncryptedBackupFile.MAX_BACKUP_FILE_CHARS, limitError)

private fun readBoundedUtf8Stream(stream: java.io.InputStream, maxBytes: Int, limitError: String): String {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val read = stream.read(buf)
        if (read == -1) break
        total += read
        require(total <= maxBytes) { limitError }
        out.write(buf, 0, read)
    }
    return out.toByteArray().toString(Charsets.UTF_8)
}
