package org.feyrel.calendar

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.luminance
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.reminders.ReminderDeliveryStatus
import org.feyrel.calendar.ui.CalendarViewMode
import org.feyrel.calendar.ui.CalendarViewModel
import org.feyrel.calendar.ui.icsExportFileName
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.icons.Close
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Notifications
import org.feyrel.calendar.ui.components.CompactBottomBar
import org.feyrel.calendar.ui.components.DualCollapsibleFabOverlay
import org.feyrel.calendar.ui.components.FabMenuState
import org.feyrel.calendar.ui.sheets.CalendarsSheet
import org.feyrel.calendar.ui.sheets.EditorTarget
import org.feyrel.calendar.ui.sheets.EventEditorSheet
import org.feyrel.calendar.ui.sheets.QuickCreateSheet
import org.feyrel.calendar.ui.sheets.quickAddSuggestions
import org.feyrel.calendar.ui.sheets.SearchSheet
import org.feyrel.calendar.ui.settings.SettingsPage
import org.feyrel.calendar.ui.settings.SettingsSheet
import org.feyrel.calendar.ui.settings.SyncSettingsContent
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.theme.usesDarkTheme
import org.feyrel.calendar.ui.views.ActiveViewSlot
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.feyrel.calendar.ui.views.MonthGridSize
import org.feyrel.calendar.ui.views.TimeGridCalendarView
import org.feyrel.calendar.ui.views.TimelineSlot
import org.feyrel.calendar.ui.views.WeekCalendarView
import org.feyrel.calendar.ui.views.YearCalendarView
import org.feyrel.calendar.ui.views.rememberEventClock
import java.time.LocalDate
import java.time.YearMonth

class MainActivity : ComponentActivity() {
    private val pendingDropboxCallback = MutableStateFlow<Uri?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(wrapContextForLocale(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as CalendarApplication
        if (savedInstanceState == null) {
            app.appScope.launch { app.repository.rescheduleAllReminders() }
            handleOAuthIntent(intent)
        }
        readSystemAppLanguage(this)?.let { systemLang ->
            if (systemLang != app.settingsStore.settings.value.language) {
                app.settingsStore.setLanguage(systemLang)
            }
        }
        setContent {
            val vm: CalendarViewModel = viewModel(
                factory = CalendarViewModel.Factory(app.repository, app.settingsStore) { app.syncManager }
            )
            val oauthCallback by pendingDropboxCallback.collectAsStateWithLifecycle()
            CalendarAppRoot(
                vm = vm,
                pendingDropboxCallback = oauthCallback,
                onConsumeDropboxCallback = { pendingDropboxCallback.value = null },
            ) { lightBackground ->
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightBackground
                    isAppearanceLightNavigationBars = lightBackground
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == BuildConfig.OAUTH_REDIRECT_SCHEME &&
            data.host == "oauth" &&
            data.path == "/dropbox"
        ) {
            pendingDropboxCallback.value = data
        }
    }
}

private enum class ActiveSheet {
    NONE,
    QUICK_CREATE,
    EVENT_EDITOR,
    SEARCH,
    CALENDARS,
}

@Composable
fun CalendarAppRoot(
    vm: CalendarViewModel,
    pendingDropboxCallback: Uri? = null,
    onConsumeDropboxCallback: () -> Unit = {},
    onLightSystemBars: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val calendars by vm.calendars.collectAsStateWithLifecycle()
    val rangeSource = remember(vm) { vm::eventsInRange }
    val viewMode by vm.viewMode.collectAsStateWithLifecycle()
    val selectedDate by vm.selectedDate.collectAsStateWithLifecycle()
    val todayJumpTick by vm.todayJumpTick.collectAsStateWithLifecycle()
    val conflicts by vm.unresolvedConflicts.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val syncSetupState by vm.syncSetupState.collectAsStateWithLifecycle()
    val statusMessage by vm.statusMessage.collectAsStateWithLifecycle()
    val recentLocations by vm.recentLocations.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val monthAgendaScrollState = rememberLazyListState()
    var monthOpenTick by rememberSaveable { mutableIntStateOf(0) }
    var monthGridSize by rememberSaveable { mutableStateOf(MonthGridSize.MONTH) }
    val density = LocalDensity.current
    val weekTimelineScrollState = rememberScrollState(
        initial = remember(density) { with(density) { (56.dp * 7).roundToPx() } }
    )
    var fabMenuState by remember { mutableStateOf(FabMenuState.COLLAPSED) }
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var syncOpenedFromTools by rememberSaveable { mutableStateOf(false) }
    var quickPreselectedDate by remember { mutableStateOf<LocalDate?>(null) }
    var quickSlot by remember { mutableStateOf<TimelineSlot?>(null) }
    var editorTarget by remember { mutableStateOf<EditorTarget?>(null) }
    var pendingEncryptedRestoreContent by remember { mutableStateOf<String?>(null) }
    var restorePassphraseInput by remember { mutableStateOf("") }
    var showReminderNotifBanner by rememberSaveable { mutableStateOf(false) }

    val calendarsById = remember(calendars) { calendars.associateBy { it.id } }

    LaunchedEffect(pendingDropboxCallback) {
        val uri = pendingDropboxCallback ?: return@LaunchedEffect
        onConsumeDropboxCallback()
        settingsPage = SettingsPage.SYNC
        vm.handleDropboxOAuthCallback(uri)
    }

    // Request POST_NOTIFICATIONS on Android 13+ once if not yet granted
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val reminderNotifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted || ReminderDeliveryStatus.areNotificationsEnabled(context)) {
            showReminderNotifBanner = false
        } else {
            ReminderDeliveryStatus.openNotificationSettings(context)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, showReminderNotifBanner) {
        if (!showReminderNotifBanner) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && ReminderDeliveryStatus.areNotificationsEnabled(context)) {
                    showReminderNotifBanner = false
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    fun maybePromptReminderNotifications(hasReminders: Boolean) {
        if (!hasReminders) return
        if (ReminderDeliveryStatus.areNotificationsEnabled(context)) return
        if (!vm.shouldPromptReminderNotifications()) return
        vm.markReminderNotificationsPrompted()
        showReminderNotifBanner = true
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted && vm.shouldPromptNotificationPermission()) {
                vm.markNotificationPermissionPrompted()
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(statusMessage) {
        val message = statusMessage ?: return@LaunchedEffect
        val timeoutMs = if (message.undo != null) SNACKBAR_UNDO_DURATION_MS else SNACKBAR_SHORT_DURATION_MS
        val dismissJob = launch {
            delay(timeoutMs)
            snackbarHostState.currentSnackbarData?.dismiss()
        }
        val result = try {
            snackbarHostState.showSnackbar(
                message = message.resolve(context),
                actionLabel = if (message.undo != null) context.getString(R.string.action_undo) else null,
                duration = SnackbarDuration.Indefinite,
            )
        } finally {
            dismissJob.cancel()
        }
        vm.clearStatusMessage(message)
        if (result == SnackbarResult.ActionPerformed) message.undo?.invoke()
    }

    // SAF launchers for ICS, encrypted backups and legacy JSON restore
    val exportIcsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri ->
        vm.exportIcsToUri(context, uri)
    }

    val importIcsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importIcsFromUri(context, uri)
    }

    val exportEncryptedBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        vm.exportEncryptedBackupToUri(context, uri)
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.readBackupFromUri(context, uri) { encrypted ->
                restorePassphraseInput = ""
                pendingEncryptedRestoreContent = encrypted
            }
        }
    }

    fun openQuickAddFor(date: LocalDate, slot: TimelineSlot? = null) {
        if (activeSheet == ActiveSheet.QUICK_CREATE) return
        fabMenuState = FabMenuState.COLLAPSED
        quickPreselectedDate = date
        quickSlot = slot
        activeSheet = ActiveSheet.QUICK_CREATE
    }

    val darkTheme = settings.theme.usesDarkTheme()
    val eventClock = rememberEventClock()
    FeyrelCalendarTheme(
        preference = settings.theme,
        accentColorArgb = settings.accentColorArgb,
        backgroundColorArgb = settings.backgroundColorArgb(darkTheme),
        fontSize = settings.fontSize,
    ) {
        val lightBackground = MaterialTheme.colorScheme.background.luminance() > 0.179f
        SideEffect { onLightSystemBars(lightBackground) }
        Scaffold(
            snackbarHost = {
                if (settingsPage == null) MinimalSnackbarHost(snackbarHostState)
            },
            bottomBar = {
                CompactBottomBar(
                    currentMode = viewMode,
                    onSelectMode = { mode ->
                        fabMenuState = FabMenuState.COLLAPSED
                        if (mode == viewMode) {
                            vm.jumpToToday()
                        } else if (mode == CalendarViewMode.DAY) {
                            vm.selectDate(vm.today())
                        }
                        vm.setViewMode(mode)
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(bottom = innerPadding.calculateBottomPadding()),
            ) {
                AnimatedVisibility(
                    visible = showReminderNotifBanner,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    ReminderNotificationsBanner(
                        onEnable = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                reminderNotifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                ReminderDeliveryStatus.openNotificationSettings(context)
                            }
                        },
                        onDismiss = { showReminderNotifBanner = false },
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                ActiveViewSlot(active = viewMode == CalendarViewMode.YEAR, warmAfterMillis = 900L) {
                    YearCalendarView(
                        today = vm.today(),
                        selectedDate = selectedDate,
                        weekStartDay = settings.weekStartDay,
                        todayJumpTick = todayJumpTick,
                        onOpenMonth = { month ->
                            val date = when (month) {
                                YearMonth.from(selectedDate) -> selectedDate
                                YearMonth.from(vm.today()) -> vm.today()
                                else -> month.atDay(1)
                            }
                            monthGridSize = MonthGridSize.MONTH
                            monthOpenTick++
                            vm.selectDate(date)
                            vm.setViewMode(CalendarViewMode.MONTH)
                        },
                    )
                }

                ActiveViewSlot(active = viewMode == CalendarViewMode.MONTH) {
                    val monthNow = if (viewMode == CalendarViewMode.MONTH) eventClock.value else remember { eventClock.value }
                    MonthCalendarView(
                        now = monthNow,
                        today = vm.today(),
                        selectedDate = selectedDate,
                        weekStartDay = settings.weekStartDay,
                        rangeSource = rangeSource,
                        calendarsById = calendarsById,
                        onSelectDate = { vm.selectDate(it) },
                        onLongPressDate = { date -> openQuickAddFor(date) },
                        onSelectOccurrence = { occ ->
                            editorTarget = EditorTarget.EditOccurrence(occ)
                            activeSheet = ActiveSheet.EVENT_EDITOR
                        },
                        todayJumpTick = todayJumpTick,
                        agendaListState = monthAgendaScrollState,
                        monthOpenTick = monthOpenTick,
                        gridSize = monthGridSize,
                        onGridSizeChange = { monthGridSize = it },
                        use24HourTime = settings.timeFormat.is24Hour,
                        showPastEvents = settings.showPastEvents,
                    )
                }

                ActiveViewSlot(active = viewMode == CalendarViewMode.WEEK, warmAfterMillis = 1450L) {
                    val weekNow = if (viewMode == CalendarViewMode.WEEK) eventClock.value else remember { eventClock.value }
                    WeekCalendarView(
                        now = weekNow,
                        timelineMode = settings.timelineMode,
                        today = vm.today(),
                        selectedDate = selectedDate,
                        weekStartDay = settings.weekStartDay,
                        rangeSource = rangeSource,
                        calendarsById = calendarsById,
                        onSelectDate = { vm.selectDate(it) },
                        onSelectTimelineMode = { vm.setTimelineMode(it) },
                        onCreateAtSlot = ::openQuickAddFor,
                        onSelectOccurrence = { occ ->
                            editorTarget = EditorTarget.EditOccurrence(occ)
                            activeSheet = ActiveSheet.EVENT_EDITOR
                        },
                        todayJumpTick = todayJumpTick,
                        scrollState = weekTimelineScrollState,
                        isActive = { viewMode == CalendarViewMode.WEEK && settingsPage == null },
                        use24HourTime = settings.timeFormat.is24Hour,
                    )
                }

                ActiveViewSlot(active = viewMode == CalendarViewMode.DAY, warmAfterMillis = 2000L) {
                    val dayNow = if (viewMode == CalendarViewMode.DAY) eventClock.value else remember { eventClock.value }
                    TimeGridCalendarView(
                        now = dayNow,
                        dayCount = 1,
                        today = vm.today(),
                        selectedDate = selectedDate,
                        weekStartDay = settings.weekStartDay,
                        rangeSource = rangeSource,
                        calendarsById = calendarsById,
                        onSelectDate = vm::selectDate,
                        onCreateAtSlot = ::openQuickAddFor,
                        onSelectOccurrence = { occ ->
                            editorTarget = EditorTarget.EditOccurrence(occ)
                            activeSheet = ActiveSheet.EVENT_EDITOR
                        },
                        todayJumpTick = todayJumpTick,
                        isActive = { viewMode == CalendarViewMode.DAY && settingsPage == null },
                        use24HourTime = settings.timeFormat.is24Hour,
                    )
                }

                DualCollapsibleFabOverlay(
                    menuState = fabMenuState,
                    conflictCount = conflicts.size,
                    onChangeMenuState = { fabMenuState = it },
                    onOpenQuickAdd = { openQuickAddFor(selectedDate) },
                    onOpenTraditionalForm = {
                        editorTarget = EditorTarget.NewEvent(initialDate = selectedDate)
                        activeSheet = ActiveSheet.EVENT_EDITOR
                    },
                    onOpenSearch = { activeSheet = ActiveSheet.SEARCH },
                    onOpenCalendars = { activeSheet = ActiveSheet.CALENDARS },
                    onOpenSync = {
                        syncOpenedFromTools = true
                        settingsPage = SettingsPage.SYNC
                    },
                    onOpenSettings = {
                        syncOpenedFromTools = false
                        settingsPage = SettingsPage.HOME
                    },
                )
                }
            }
        }

        when (activeSheet) {
            ActiveSheet.QUICK_CREATE -> {
                val slot = quickSlot
                QuickCreateSheet(
                    preselectedDate = quickPreselectedDate,
                    initialDraftText = if (slot == null) vm.quickAddDraft else "",
                    calendars = calendars,
                    suggestions = quickAddSuggestions(vm.today(), recentLocations, context, activeLocale(context)),
                    use24HourTime = settings.timeFormat.is24Hour,
                    onDraftChange = { text ->
                        if (slot == null) vm.setQuickAddDraft(text)
                    },
                    parseInput = { text, date ->
                        vm.parseQuickInput(text, date, slot?.startTime, slot?.durationMinutes)
                    },
                    onDismiss = { activeSheet = ActiveSheet.NONE },
                    onSave = { parsed ->
                        val hasReminders = parsed.reminders.isNotEmpty()
                        vm.saveQuickParsed(parsed) {
                            if (slot == null) vm.clearQuickAddDraft()
                            activeSheet = ActiveSheet.NONE
                            maybePromptReminderNotifications(hasReminders)
                        }
                    },
                    onOpenInForm = { parsed ->
                        editorTarget = EditorTarget.NewEvent(
                            initialDate = parsed.startDate ?: selectedDate,
                            fromParse = parsed,
                        )
                        activeSheet = ActiveSheet.EVENT_EDITOR
                    },
                )
            }

            ActiveSheet.EVENT_EDITOR -> {
                val target = editorTarget
                if (target != null) {
                    EventEditorSheet(
                        target = target,
                        now = eventClock.value,
                        calendars = calendars,
                        defaultReminderMinutes = settings.defaultReminderMinutes,
                        use24HourTime = settings.timeFormat.is24Hour,
                        recentLocations = recentLocations,
                        onDismiss = { activeSheet = ActiveSheet.NONE },
                        onSaveSeries = { event ->
                            val hasReminders = event.reminders.isNotEmpty()
                            val focusDate = if (target is EditorTarget.EditOccurrence && target.occurrence.isRecurringInstance) {
                                val oldSeriesStart = runCatching { LocalDate.parse(target.occurrence.event.startDateIso) }.getOrNull()
                                val newSeriesStart = runCatching { LocalDate.parse(event.startDateIso) }.getOrNull()
                                if (oldSeriesStart != null && newSeriesStart != null) {
                                    val dayShift = java.time.temporal.ChronoUnit.DAYS.between(oldSeriesStart, newSeriesStart)
                                    target.occurrence.startDate.plusDays(dayShift)
                                } else {
                                    target.occurrence.startDate
                                }
                            } else {
                                LocalDate.parse(event.startDateIso)
                            }
                            activeSheet = ActiveSheet.NONE
                            vm.saveEvent(event, selectDate = focusDate) {
                                maybePromptReminderNotifications(hasReminders)
                            }
                        },
                        onModifySingleOccurrence = { eventId, occIso, t, d, l, allDay, sMs, eMs, sIso, eIso, rems ->
                            val hasReminders = rems.isNotEmpty()
                            activeSheet = ActiveSheet.NONE
                            vm.modifySingleOccurrence(eventId, occIso, t, d, l, allDay, sMs, eMs, sIso, eIso, rems) {
                                maybePromptReminderNotifications(hasReminders)
                            }
                        },
                        onDeleteSeries = { eventId ->
                            activeSheet = ActiveSheet.NONE
                            vm.deleteEventSeries(eventId)
                        },
                        onCancelSingleOccurrence = { eventId, occIso ->
                            activeSheet = ActiveSheet.NONE
                            vm.cancelSingleOccurrence(eventId, occIso)
                        },
                    )
                }
            }

            ActiveSheet.SEARCH -> {
                var selectedResult by remember { mutableStateOf<CalendarEvent?>(null) }
                LaunchedEffect(selectedResult) {
                    val event = selectedResult ?: return@LaunchedEffect
                    val occurrence = withContext(Dispatchers.Default) {
                        vm.findBestOccurrenceForEdit(event)
                    }
                    if (occurrence != null) {
                        editorTarget = EditorTarget.EditOccurrence(occurrence)
                        activeSheet = ActiveSheet.EVENT_EDITOR
                    }
                    selectedResult = null
                }
                SearchSheet(
                    now = eventClock.value,
                    query = vm.searchQuery.collectAsStateWithLifecycle().value,
                    results = vm.searchResults.collectAsStateWithLifecycle().value,
                    calendarsById = calendarsById,
                    use24HourTime = settings.timeFormat.is24Hour,
                    onQueryChange = { vm.setSearchQuery(it) },
                    onSelectEvent = { selectedResult = it },
                    onDismiss = { activeSheet = ActiveSheet.NONE },
                )
            }

            ActiveSheet.CALENDARS -> CalendarsSheet(
                calendars = calendars,
                onToggleVisible = { vm.toggleCalendarVisibility(it) },
                onCreateCalendar = { name, color, durationMinutes ->
                    vm.createCalendar(name, color, durationMinutes)
                },
                onUpdateCalendar = { vm.updateCalendar(it) },
                onDeleteCalendar = { vm.deleteCalendar(it) },
                onDismiss = { activeSheet = ActiveSheet.NONE },
            )

            ActiveSheet.NONE -> Unit
        }

        settingsPage?.let { page ->
            SettingsSheet(
                page = page,
                syncOnly = syncOpenedFromTools,
                onOpenPage = { settingsPage = it },
                onDismiss = {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    settingsPage = null
                },
                settings = settings,
                syncStatusSummary = syncState?.lastStatus
                    ?.takeUnless { syncState?.enabled != true && it == "Not configured" }
                    ?: stringResource(R.string.sync_not_configured),
                onSetTheme = { vm.setTheme(it) },
                onSetLanguage = { language ->
                    vm.setLanguage(language)
                    applyAppLanguage(context, language)
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        (context as? Activity)?.recreate()
                    }
                },
                onSetAccentColor = { vm.setAccentColor(it) },
                onSetBackgroundColor = { vm.setBackgroundColor(it, darkTheme) },
                onSetFontSize = { vm.setFontSize(it) },
                onResetThemeColors = { vm.resetThemeColors() },
                onSetAppIcon = { icon ->
                    vm.setAppIcon(icon)
                    AppIconManager.apply(context, icon)
                },
                onSetWeekStart = { vm.setWeekStartDay(it) },
                onSetTimeFormat = { vm.setTimeFormat(it) },
                onSetTimelineMode = { vm.setTimelineMode(it) },
                onSetShowPastEvents = { vm.setShowPastEvents(it) },
                onSetDefaultReminder = { vm.setDefaultReminderMinutes(it) },
                onSetHideLockScreen = { vm.setHideNotificationDetailsOnLockScreen(it) },
                onExportEncryptedBackup = { pass ->
                    vm.stageEncryptedBackupPassphrase(pass)
                    exportEncryptedBackupLauncher.launch("feyrel-calendar-backup.fcb")
                },
                onExportIcsConfirmed = {
                    vm.stageIcsExportCalendar(null)
                    exportIcsLauncher.launch(icsExportFileName())
                },
                onExportCalendarIcsConfirmed = { calendar ->
                    vm.stageIcsExportCalendar(calendar)
                    exportIcsLauncher.launch(icsExportFileName(calendar.localizedDisplayName(context)))
                },
                onImportIcs = {
                    importIcsLauncher.launch(arrayOf("text/calendar", "text/plain", "*/*"))
                },
                onRestoreBackup = {
                    restoreBackupLauncher.launch(arrayOf("application/octet-stream", "application/json", "*/*"))
                },
                calendars = calendars,
                calendarEventCounts = vm.calendarEventCounts.collectAsStateWithLifecycle().value,
                onUpdateCalendar = { vm.updateCalendar(it) },
                snackbarHost = { MinimalSnackbarHost(snackbarHostState) },
            ) {
                SyncSettingsContent(
                    syncState = syncState,
                    syncSetupState = syncSetupState,
                    conflicts = conflicts,
                    isSyncing = vm.isSyncing.collectAsStateWithLifecycle().value,
                    onStartDropboxSignIn = { appKey ->
                        vm.startDropboxRedirectAuth(appKey, "${BuildConfig.OAUTH_REDIRECT_SCHEME}://oauth/dropbox")
                    },
                    onStartNextcloudSignIn = vm::startNextcloudLogin,
                    onCancelNextcloudSignIn = vm::cancelNextcloudLogin,
                    onConnectWebDav = vm::prepareStorageConnection,
                    onCompletePassphrase = vm::completeSyncWithPassphrase,
                    onBackToStorageSelection = vm::cancelSyncSetupStep,
                    onClearSetupError = vm::clearSyncSetupError,
                    onSyncNow = { vm.triggerSyncNow() },
                    onDisconnect = { vm.disconnectSync() },
                    onResolveKeepLocal = { vm.resolveConflictKeepLocal(it) },
                    onResolveKeepRemote = { vm.resolveConflictKeepRemote(it) },
                    onResolveKeepBoth = { vm.resolveConflictKeepBoth(it) },
                    syncSchedule = settings.syncSchedule,
                    onSyncScheduleChange = { vm.setSyncSchedule(it) },
                    use24HourTime = settings.timeFormat.is24Hour,
                )
            }
        }

        pendingEncryptedRestoreContent?.let { encContent ->
            AppAlertDialog(
                onDismissRequest = {
                    pendingEncryptedRestoreContent = null
                    restorePassphraseInput = ""
                },
                title = { Text(stringResource(R.string.decrypt_backup_title)) },
                text = {
                    OutlinedTextField(
                        value = restorePassphraseInput,
                        onValueChange = { restorePassphraseInput = it },
                        label = { Text(stringResource(R.string.decrypt_backup_passphrase_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = restorePassphraseInput.isNotEmpty(),
                        onClick = {
                            val pass = restorePassphraseInput
                            pendingEncryptedRestoreContent = null
                            restorePassphraseInput = ""
                            vm.restoreEncryptedBackup(encContent, pass)
                        },
                    ) { Text(stringResource(R.string.action_restore)) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        pendingEncryptedRestoreContent = null
                        restorePassphraseInput = ""
                    }) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
    }
}

@Composable
internal fun ReminderNotificationsBanner(
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(14.dp),
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Notifications,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.reminder_notif_banner_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.reminder_notif_banner_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                )
            }
            TextButton(onClick = onEnable) {
                Text(stringResource(R.string.reminder_notif_banner_enable))
            }
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.reminder_notif_banner_dismiss_cd),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private const val SNACKBAR_SHORT_DURATION_MS = 2_000L
private const val SNACKBAR_UNDO_DURATION_MS = 3_500L

@Composable
private fun MinimalSnackbarHost(hostState: SnackbarHostState) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        ) { data ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                shadowElevation = 3.dp,
                modifier = Modifier.widthIn(max = 340.dp),
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 14.dp,
                        end = if (data.visuals.actionLabel != null) 6.dp else 14.dp,
                        top = if (data.visuals.actionLabel != null) 4.dp else 10.dp,
                        bottom = if (data.visuals.actionLabel != null) 4.dp else 10.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    data.visuals.actionLabel?.let { actionLabel ->
                        TextButton(
                            onClick = { data.performAction() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
