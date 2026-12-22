package org.feyrel.calendar.ui.sheets

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.feyrel.calendar.R
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.EventOccurrence
import org.feyrel.calendar.model.RecurrenceExceptionType
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.parser.ParseResult
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.capitalizeFirst
import org.feyrel.calendar.ui.formatTime
import org.feyrel.calendar.ui.icons.Add
import org.feyrel.calendar.ui.icons.Close
import org.feyrel.calendar.ui.icons.Delete
import org.feyrel.calendar.ui.icons.ExpandLess
import org.feyrel.calendar.ui.icons.ExpandMore
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Notes
import org.feyrel.calendar.ui.icons.Notifications
import org.feyrel.calendar.ui.icons.OpenInNew
import org.feyrel.calendar.ui.icons.Place
import org.feyrel.calendar.ui.icons.Public
import org.feyrel.calendar.ui.icons.Repeat
import org.feyrel.calendar.ui.icons.Schedule
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.localizedLabel
import org.feyrel.calendar.ui.localizedShortLabel
import org.feyrel.calendar.ui.localizedSummary
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.CalendarTokens
import org.feyrel.calendar.ui.theme.ProvideAppDensity
import org.feyrel.calendar.ui.theme.contrastRatio
import org.feyrel.calendar.ui.theme.ensureReadableAccent
import org.feyrel.calendar.ui.views.hasEnded
import org.feyrel.calendar.ui.views.pastEventGray
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

private val EditorTimeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val EventReminderPresets = listOf(0, 5, 10, 15, 30, 60, 1440)
private val QuickDurationPresets = listOf(15, 30, 60, 120)
private val CommonEventZones = listOf(
    "UTC", "Europe/Berlin", "Europe/London", "America/New_York", "America/Los_Angeles", "Asia/Tokyo",
)

private enum class ActiveDatePicker { START, END, UNTIL }
private enum class ActiveTimePicker { START, END }
private enum class EditorErrorField { TITLE, SCHEDULE, RECURRENCE_INTERVAL, RECURRENCE_UNTIL }
private enum class CustomReminderUnit(val multiplierMinutes: Int) {
    MINUTES(1),
    HOURS(60),
    DAYS(1440),
}

sealed interface EditorClosingDialog {
    data class RecurringSave(
        val onEntireSeries: () -> Boolean,
        val onThisOccurrence: () -> Boolean,
    ) : EditorClosingDialog

    data class RecurringDelete(
        val occurrenceDateIso: String,
        val onEntireSeries: () -> Unit,
        val onThisOccurrence: () -> Unit,
    ) : EditorClosingDialog

    data class DeleteConfirm(
        val eventTitle: String,
        val onConfirm: () -> Unit,
    ) : EditorClosingDialog

    data class DiscardConfirm(
        val onDiscard: () -> Unit,
    ) : EditorClosingDialog
}

sealed interface EditorTarget {
    data class NewEvent(
        val initialDate: LocalDate,
        val initialTime: LocalTime? = null,
        val fromParse: ParseResult? = null,
    ) : EditorTarget
    data class EditOccurrence(val occurrence: EventOccurrence) : EditorTarget
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditorSheet(
    target: EditorTarget,
    calendars: List<CalendarAccount>,
    defaultReminderMinutes: Int,
    onDismiss: () -> Unit,
    onSaveSeries: (CalendarEvent) -> Unit,
    onModifySingleOccurrence: (
        eventId: String,
        occurrenceDateIso: String,
        title: String,
        description: String,
        location: String,
        allDay: Boolean,
        startMillis: Long,
        endMillis: Long,
        startDateIso: String,
        endDateIso: String,
        reminders: List<ReminderSpec>,
    ) -> Unit,
    onDeleteSeries: (String) -> Unit,
    onCancelSingleOccurrence: (String, String) -> Unit,
    now: Instant = Instant.now(),
    use24HourTime: Boolean = true,
    recentLocations: List<String> = emptyList(),
) {
    var isDirty by remember(target) { mutableStateOf(false) }
    var externalDismissRequests by remember(target) { mutableIntStateOf(0) }
    var closingDialog by remember(target) { mutableStateOf<EditorClosingDialog?>(null) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { next ->
            if (next == SheetValue.Hidden && isDirty) {
                externalDismissRequests++
                false
            } else {
                true
            }
        },
    )
    // Compose all sheet-closing confirmation dialogs before ModalBottomSheet so when the sheet
    // closes on confirm, ModalBottomSheet tears down before the dialog window — preventing a
    // 1-frame undimmed sheet flash.
    when (val dialog = closingDialog) {
        is EditorClosingDialog.RecurringSave -> AppAlertDialog(
            onDismissRequest = { closingDialog = null },
            title = { Text(stringResource(R.string.editor_recurring_edit_title)) },
            text = { Text(stringResource(R.string.editor_recurring_edit_body)) },
            confirmButton = {
                TextButton(onClick = { if (!dialog.onEntireSeries()) closingDialog = null }) {
                    Text(stringResource(R.string.editor_entire_series))
                }
            },
            dismissButton = {
                TextButton(onClick = { if (!dialog.onThisOccurrence()) closingDialog = null }) {
                    Text(stringResource(R.string.editor_this_occurrence))
                }
            },
        )
        is EditorClosingDialog.RecurringDelete -> AppAlertDialog(
            onDismissRequest = { closingDialog = null },
            title = { Text(stringResource(R.string.editor_recurring_delete_title)) },
            text = { Text(stringResource(R.string.editor_recurring_delete_body, dialog.occurrenceDateIso)) },
            confirmButton = {
                TextButton(onClick = dialog.onEntireSeries) {
                    Text(stringResource(R.string.editor_entire_series), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = dialog.onThisOccurrence) {
                    Text(stringResource(R.string.editor_this_occurrence))
                }
            },
        )
        is EditorClosingDialog.DeleteConfirm -> AppAlertDialog(
            onDismissRequest = { closingDialog = null },
            title = { Text(stringResource(R.string.editor_delete_confirm_title)) },
            text = { Text(stringResource(R.string.editor_delete_confirm_body, dialog.eventTitle)) },
            confirmButton = {
                TextButton(onClick = dialog.onConfirm) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { closingDialog = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
        is EditorClosingDialog.DiscardConfirm -> AppAlertDialog(
            onDismissRequest = { closingDialog = null },
            title = { Text(stringResource(R.string.editor_discard_title)) },
            text = { Text(stringResource(R.string.editor_discard_body)) },
            confirmButton = {
                TextButton(onClick = dialog.onDiscard) {
                    Text(stringResource(R.string.editor_discard_action), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { closingDialog = null }) {
                    Text(stringResource(R.string.editor_keep_editing))
                }
            },
        )
        null -> Unit
    }
    ModalBottomSheet(
        onDismissRequest = {
            if (isDirty) {
                externalDismissRequests++
            } else {
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        ProvideAppDensity {
            EventEditorContent(
                target = target,
                calendars = calendars,
                defaultReminderMinutes = defaultReminderMinutes,
                onDismiss = onDismiss,
                onSaveSeries = onSaveSeries,
                onModifySingleOccurrence = onModifySingleOccurrence,
                onDeleteSeries = onDeleteSeries,
                onCancelSingleOccurrence = onCancelSingleOccurrence,
                now = now,
                use24HourTime = use24HourTime,
                recentLocations = recentLocations,
                onDirtyChange = { isDirty = it },
                externalDismissRequests = externalDismissRequests,
                onRequestClosingDialog = { closingDialog = it },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EventEditorContent(
    target: EditorTarget,
    calendars: List<CalendarAccount>,
    defaultReminderMinutes: Int,
    onDismiss: () -> Unit,
    onSaveSeries: (CalendarEvent) -> Unit,
    onModifySingleOccurrence: (
        eventId: String,
        occurrenceDateIso: String,
        title: String,
        description: String,
        location: String,
        allDay: Boolean,
        startMillis: Long,
        endMillis: Long,
        startDateIso: String,
        endDateIso: String,
        reminders: List<ReminderSpec>,
    ) -> Unit,
    onDeleteSeries: (String) -> Unit,
    onCancelSingleOccurrence: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
    use24HourTime: Boolean = true,
    recentLocations: List<String> = emptyList(),
    onDirtyChange: (Boolean) -> Unit = {},
    externalDismissRequests: Int = 0,
    onRequestClosingDialog: ((EditorClosingDialog) -> Unit)? = null,
) {
    // Delegate into a non-inline composable inside key() so Compose emits proper
    // replace-group boundaries around conditional dialogs.
    key(target) {
        EventEditorBody(
            target = target,
            calendars = calendars,
            defaultReminderMinutes = defaultReminderMinutes,
            onDismiss = onDismiss,
            onSaveSeries = onSaveSeries,
            onModifySingleOccurrence = onModifySingleOccurrence,
            onDeleteSeries = onDeleteSeries,
            onCancelSingleOccurrence = onCancelSingleOccurrence,
            modifier = modifier,
            now = now,
            use24HourTime = use24HourTime,
            recentLocations = recentLocations,
            onDirtyChange = onDirtyChange,
            externalDismissRequests = externalDismissRequests,
            onRequestClosingDialog = onRequestClosingDialog,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EventEditorBody(
    target: EditorTarget,
    calendars: List<CalendarAccount>,
    defaultReminderMinutes: Int,
    onDismiss: () -> Unit,
    onSaveSeries: (CalendarEvent) -> Unit,
    onModifySingleOccurrence: (
        eventId: String,
        occurrenceDateIso: String,
        title: String,
        description: String,
        location: String,
        allDay: Boolean,
        startMillis: Long,
        endMillis: Long,
        startDateIso: String,
        endDateIso: String,
        reminders: List<ReminderSpec>,
    ) -> Unit,
    onDeleteSeries: (String) -> Unit,
    onCancelSingleOccurrence: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
    use24HourTime: Boolean = true,
    recentLocations: List<String> = emptyList(),
    onDirtyChange: (Boolean) -> Unit = {},
    externalDismissRequests: Int = 0,
    onRequestClosingDialog: ((EditorClosingDialog) -> Unit)? = null,
) {
        val context = LocalContext.current
        val locale = rememberActiveLocale()
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val editingOcc = (target as? EditorTarget.EditOccurrence)?.occurrence
        val existingEvent = editingOcc?.event
        val fromParse = (target as? EditorTarget.NewEvent)?.fromParse

        val defaultCalId = existingEvent?.calendarId
            ?: fromParse?.calendarId
            ?: calendars.firstOrNull { it.isDefault }?.id
            ?: calendars.firstOrNull()?.id
            ?: org.feyrel.calendar.data.CalendarRepository.DEFAULT_CALENDAR_ID

        val initialTitle = editingOcc?.title ?: fromParse?.title ?: ""
        val initialDescription = editingOcc?.description ?: fromParse?.note ?: ""
        val initialLocation = editingOcc?.location ?: fromParse?.location ?: ""
        val initialAllDay = editingOcc?.allDay ?: fromParse?.allDay ?: false

        var title by rememberSaveable { mutableStateOf(initialTitle) }
        var description by rememberSaveable { mutableStateOf(initialDescription) }
        var location by rememberSaveable { mutableStateOf(initialLocation) }
        var calendarId by rememberSaveable { mutableStateOf(defaultCalId) }
        var allDay by rememberSaveable { mutableStateOf(initialAllDay) }

        val phoneZone = ZoneId.systemDefault()
        val today = remember(now, phoneZone) { now.atZone(phoneZone).toLocalDate() }
        val isPast = editingOcc?.hasEnded(now, today) == true
        val eventTitleColor = if (isPast) pastEventGray(MaterialTheme.colorScheme.surface)
        else MaterialTheme.colorScheme.onSurface
        val initialZone = existingEvent?.zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: fromParse?.zoneId
            ?: phoneZone
        val occurrenceStart = editingOcc?.takeUnless { it.allDay }?.startZoned?.withZoneSameInstant(initialZone)
        val occurrenceEnd = editingOcc?.takeUnless { it.allDay }?.endZoned?.withZoneSameInstant(initialZone)
        val initialStartDate = occurrenceStart?.toLocalDate()
            ?: editingOcc?.startDate
            ?: fromParse?.startDate
            ?: (target as? EditorTarget.NewEvent)?.initialDate
            ?: LocalDate.now()
        val initialSlotTime = (target as? EditorTarget.NewEvent)?.initialTime
        val initialCalendarDurationMinutes = (
            calendars.find { it.id == defaultCalId }?.defaultDurationMinutes
                ?: CalendarAccount.DEFAULT_DURATION_MINUTES
            ).coerceAtLeast(1)
        val initialStartTime = (occurrenceStart?.toLocalTime() ?: fromParse?.startTime ?: initialSlotTime ?: LocalTime.of(9, 0))
            .truncatedTo(ChronoUnit.MINUTES)
        val computedDefaultEnd = if (existingEvent == null && fromParse == null) {
            initialStartDate.atTime(initialStartTime).plusMinutes(initialCalendarDurationMinutes.toLong())
        } else null
        val initialEndDate = occurrenceEnd?.toLocalDate()
            ?: editingOcc?.endDateInclusive
            ?: fromParse?.endDateInclusive
            ?: computedDefaultEnd?.toLocalDate()
            ?: initialStartDate
        val initialEndTime = (
            occurrenceEnd?.toLocalTime()
                ?: fromParse?.endTime
                ?: computedDefaultEnd?.toLocalTime()
                ?: LocalTime.of(10, 0)
            ).truncatedTo(ChronoUnit.MINUTES)

        var startDateIso by rememberSaveable { mutableStateOf(initialStartDate.toString()) }
        var endDateIso by rememberSaveable { mutableStateOf(initialEndDate.toString()) }
        var startTimeIso by rememberSaveable { mutableStateOf(initialStartTime.format(EditorTimeFormat)) }
        var endTimeIso by rememberSaveable { mutableStateOf(initialEndTime.format(EditorTimeFormat)) }

        val startDate = remember(startDateIso) { LocalDate.parse(startDateIso) }
        val endDate = remember(endDateIso) { LocalDate.parse(endDateIso) }
        val startTime = remember(startTimeIso) { LocalTime.parse(startTimeIso) }
        val endTime = remember(endTimeIso) { LocalTime.parse(endTimeIso) }

        var hasCustomEndTime by rememberSaveable {
            mutableStateOf(existingEvent != null || (fromParse != null && !fromParse.usedDefaultDuration))
        }
        var zoneIdStr by rememberSaveable { mutableStateOf(initialZone.id) }
        var timezoneExpanded by rememberSaveable { mutableStateOf(false) }

        val initialRule = existingEvent?.recurrenceRule ?: fromParse?.recurrenceRule
        val initialRecurrenceInterval = (initialRule?.interval ?: 1).toString()
        val initialRecurrenceDays = initialRule?.dayOfWeeks() ?: emptySet()
        val initialRecurrenceUntil = initialRule?.untilDateIso ?: ""

        var recurrenceFreq by rememberSaveable { mutableStateOf(initialRule?.frequency) }
        var recurrenceIntervalStr by rememberSaveable { mutableStateOf(initialRecurrenceInterval) }
        var recurrenceDays by remember { mutableStateOf(initialRecurrenceDays) }
        var recurrenceUntilIso by rememberSaveable { mutableStateOf(initialRecurrenceUntil) }
        var repeatExpanded by rememberSaveable { mutableStateOf(false) }

        val initialReminders = editingOcc?.reminders
            ?: fromParse?.reminders
            ?: if (defaultReminderMinutes > 0) listOf(ReminderSpec(defaultReminderMinutes)) else emptyList()
        val initialReminderSet = remember(initialReminders) { initialReminders.map { it.minutesBefore }.toSet() }
        var selectedReminders by remember { mutableStateOf(initialReminderSet) }
        var remindersExpanded by rememberSaveable { mutableStateOf(false) }

        var activeDatePicker by remember { mutableStateOf<ActiveDatePicker?>(null) }
        var activeTimePicker by remember { mutableStateOf<ActiveTimePicker?>(null) }
        var showCustomReminderDialog by remember { mutableStateOf(false) }

        var validationError by remember { mutableStateOf<String?>(null) }
        var errorField by remember { mutableStateOf<EditorErrorField?>(null) }
        var showRecurringSaveChoice by remember { mutableStateOf(false) }
        var showRecurringDeleteChoice by remember { mutableStateOf(false) }
        var showDeleteConfirm by remember { mutableStateOf(false) }
        var showDiscardConfirm by remember { mutableStateOf(false) }

        val isDirty = title != initialTitle ||
            description != initialDescription ||
            location != initialLocation ||
            calendarId != defaultCalId ||
            allDay != initialAllDay ||
            startDate != initialStartDate ||
            endDate != initialEndDate ||
            (!allDay && (startTime != initialStartTime || endTime != initialEndTime)) ||
            zoneIdStr != initialZone.id ||
            recurrenceFreq != initialRule?.frequency ||
            recurrenceIntervalStr != initialRecurrenceInterval ||
            recurrenceDays != initialRecurrenceDays ||
            recurrenceUntilIso != initialRecurrenceUntil ||
            selectedReminders != initialReminderSet

        LaunchedEffect(isDirty) {
            onDirtyChange(isDirty)
        }

        fun requestDiscardDialog() {
            if (onRequestClosingDialog != null) {
                onRequestClosingDialog(EditorClosingDialog.DiscardConfirm(onDiscard = onDismiss))
            } else {
                showDiscardConfirm = true
            }
        }

        LaunchedEffect(externalDismissRequests) {
            if (externalDismissRequests > 0) {
                if (isDirty) requestDiscardDialog() else onDismiss()
            }
        }

        BackHandler(enabled = isDirty) {
            requestDiscardDialog()
        }

        fun requestDismiss() {
            if (isDirty) requestDiscardDialog() else onDismiss()
        }

        fun clearError(field: EditorErrorField) {
            if (errorField == field) {
                errorField = null
                validationError = null
            }
        }

        fun updateStartDate(newStartDate: LocalDate) {
            if (allDay) {
                val spanDays = ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(0L)
                startDateIso = newStartDate.toString()
                endDateIso = newStartDate.plusDays(spanDays).toString()
            } else {
                val durationMins = ChronoUnit.MINUTES
                    .between(startDate.atTime(startTime), endDate.atTime(endTime))
                    .coerceAtLeast(1L)
                val newEnd = newStartDate.atTime(startTime).plusMinutes(durationMins)
                startDateIso = newStartDate.toString()
                endDateIso = newEnd.toLocalDate().toString()
                endTimeIso = newEnd.toLocalTime().format(EditorTimeFormat)
            }
            clearError(EditorErrorField.SCHEDULE)
        }

        fun updateStartTime(newStartTime: LocalTime) {
            val clean = newStartTime.truncatedTo(ChronoUnit.MINUTES)
            val durationMins = ChronoUnit.MINUTES
                .between(startDate.atTime(startTime), endDate.atTime(endTime))
                .coerceAtLeast(1L)
            val newEnd = startDate.atTime(clean).plusMinutes(durationMins)
            startTimeIso = clean.format(EditorTimeFormat)
            endDateIso = newEnd.toLocalDate().toString()
            endTimeIso = newEnd.toLocalTime().format(EditorTimeFormat)
            clearError(EditorErrorField.SCHEDULE)
        }

        fun applyQuickDuration(minutes: Int) {
            val newEnd = startDate.atTime(startTime).plusMinutes(minutes.toLong())
            endDateIso = newEnd.toLocalDate().toString()
            endTimeIso = newEnd.toLocalTime().format(EditorTimeFormat)
            hasCustomEndTime = true
            clearError(EditorErrorField.SCHEDULE)
        }

        fun scrollToField(field: EditorErrorField) {
            val targetIndex = when (field) {
                EditorErrorField.TITLE -> 0
                EditorErrorField.SCHEDULE -> 1
                EditorErrorField.RECURRENCE_INTERVAL,
                EditorErrorField.RECURRENCE_UNTIL,
                -> 2
            }
            scope.launch { listState.animateScrollToItem(targetIndex) }
        }

        fun failValidation(field: EditorErrorField, message: String): Nothing? {
            errorField = field
            validationError = message
            if (field == EditorErrorField.RECURRENCE_INTERVAL || field == EditorErrorField.RECURRENCE_UNTIL) {
                repeatExpanded = true
            }
            scrollToField(field)
            return null
        }

        fun buildValidated(saveAsSeries: Boolean = false): Triple<CalendarEvent, Long, Long>? {
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty()) {
                return failValidation(EditorErrorField.TITLE, context.getString(R.string.editor_error_title_required))
            }
            if (endDate.isBefore(startDate)) {
                return failValidation(EditorErrorField.SCHEDULE, context.getString(R.string.editor_error_end_before_start_date))
            }
            val zone = runCatching { ZoneId.of(zoneIdStr) }.getOrNull()
                ?: return failValidation(EditorErrorField.SCHEDULE, context.getString(R.string.editor_error_invalid_timezone, zoneIdStr))

            val isEditingRecurringSeries = saveAsSeries && existingEvent != null && editingOcc?.isRecurringInstance == true
            val effectiveStartDate: LocalDate
            val effectiveEndDate: LocalDate
            if (isEditingRecurringSeries) {
                val originalSeriesStart = runCatching { LocalDate.parse(existingEvent!!.startDateIso) }.getOrDefault(startDate)
                val dayShift = ChronoUnit.DAYS.between(initialStartDate, startDate)
                val spanDays = ChronoUnit.DAYS.between(startDate, endDate)
                effectiveStartDate = originalSeriesStart.plusDays(dayShift)
                effectiveEndDate = effectiveStartDate.plusDays(spanDays)
            } else {
                effectiveStartDate = startDate
                effectiveEndDate = endDate
            }

            val untilIso = recurrenceUntilIso.trim().ifEmpty { null }
            val untilDate = if (recurrenceFreq != null && untilIso != null) {
                val parsed = runCatching { LocalDate.parse(untilIso) }.getOrNull()
                    ?: return failValidation(EditorErrorField.RECURRENCE_UNTIL, context.getString(R.string.editor_error_until_format))
                if (parsed.isBefore(effectiveStartDate)) {
                    return failValidation(EditorErrorField.RECURRENCE_UNTIL, context.getString(R.string.editor_error_until_before_start))
                }
                parsed
            } else null

            val intervalVal = if (recurrenceFreq != null) {
                recurrenceIntervalStr.trim().toIntOrNull()?.takeIf { it in 1..365 }
                    ?: return failValidation(EditorErrorField.RECURRENCE_INTERVAL, context.getString(R.string.editor_error_interval_range))
            } else 1

            val rule = recurrenceFreq?.let { freq ->
                val preservedCount = if (untilDate == null && freq == initialRule?.frequency) initialRule.count else null
                RecurrenceRule.fromDayOfWeeks(
                    frequency = freq,
                    interval = intervalVal,
                    days = if (freq == RecurrenceFrequency.WEEKLY) recurrenceDays else emptySet(),
                    untilDateIso = untilDate?.toString(),
                    count = preservedCount,
                )
            }

            val remindersList = selectedReminders.sorted().map { ReminderSpec(it) }

            val startMillis: Long
            val endMillis: Long
            val startLocalTime: String?
            val durationMins: Int

            if (allDay) {
                startMillis = effectiveStartDate.atStartOfDay(zone).toInstant().toEpochMilli()
                endMillis = effectiveEndDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                startLocalTime = null
                durationMins = ((ChronoUnit.DAYS.between(effectiveStartDate, effectiveEndDate) + 1) * 1440).toInt()
            } else {
                val relativeStart = fromParse?.relativeStartInstant?.atZone(initialZone)
                val relativeEnd = fromParse?.durationMinutes?.let { relativeStart?.plusMinutes(it.toLong()) }

                fun resolveTime(date: LocalDate, time: LocalTime, original: ZonedDateTime?): ZonedDateTime {
                    return original?.takeIf {
                        it.zone == zone && it.toLocalDate() == date &&
                            it.toLocalTime().truncatedTo(ChronoUnit.MINUTES) == time
                    } ?: date.atTime(time).atZone(zone)
                }

                val occStartZdt = resolveTime(startDate, startTime, occurrenceStart ?: relativeStart)
                val occEndZdt = resolveTime(endDate, endTime, occurrenceEnd ?: relativeEnd)
                if (!occEndZdt.isAfter(occStartZdt)) {
                    return failValidation(EditorErrorField.SCHEDULE, context.getString(R.string.editor_error_end_before_start_time))
                }
                val startZdt = if (isEditingRecurringSeries) {
                    effectiveStartDate.atTime(startTime).atZone(zone)
                } else occStartZdt
                val endZdt = if (isEditingRecurringSeries) {
                    val mins = ChronoUnit.MINUTES.between(occStartZdt, occEndZdt).coerceAtLeast(1L)
                    startZdt.plusMinutes(mins)
                } else occEndZdt
                startMillis = startZdt.toInstant().toEpochMilli()
                endMillis = endZdt.toInstant().toEpochMilli()
                startLocalTime = startTime.format(EditorTimeFormat)
                durationMins = ChronoUnit.MINUTES.between(startZdt, endZdt).coerceAtLeast(1L).toInt()
            }

            val updatedExceptions = if (isEditingRecurringSeries) {
                existingEvent!!.exceptions.filterNot {
                    it.originalDateIso == editingOcc!!.occurrenceDateIso && it.type == RecurrenceExceptionType.MODIFIED
                }
            } else {
                existingEvent?.exceptions ?: emptyList()
            }

            errorField = null
            validationError = null
            val event = CalendarEvent(
                id = existingEvent?.id ?: UUID.randomUUID().toString(),
                calendarId = calendarId,
                title = cleanTitle,
                description = description.trim(),
                location = location.trim(),
                allDay = allDay,
                startEpochMillis = startMillis,
                endEpochMillis = endMillis,
                startDateIso = effectiveStartDate.toString(),
                endDateIso = effectiveEndDate.toString(),
                startLocalTimeIso = startLocalTime,
                durationMinutes = durationMins,
                zoneId = zone.id,
                recurrenceRule = rule,
                reminders = remindersList,
                exceptions = updatedExceptions,
                createdAtUtc = existingEvent?.createdAtUtc ?: 0L,
                updatedAtUtc = System.currentTimeMillis(),
                vectorClock = existingEvent?.vectorClock ?: emptyMap(),
            )
            return Triple(event, startMillis, endMillis)
        }

        // Native Date Picker Dialog
        activeDatePicker?.let { picker ->
            val currentSelection = when (picker) {
                ActiveDatePicker.START -> startDate
                ActiveDatePicker.END -> endDate
                ActiveDatePicker.UNTIL -> runCatching { LocalDate.parse(recurrenceUntilIso) }.getOrNull() ?: startDate.plusMonths(1)
            }
            val initialUtcMillis = remember(picker, currentSelection) {
                currentSelection.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }
            val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialUtcMillis)
            DatePickerDialog(
                onDismissRequest = { activeDatePicker = null },
                confirmButton = {
                    ProvideAppDensity {
                        TextButton(
                            onClick = {
                                val chosen = pickerState.selectedDateMillis?.let {
                                    Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                                }
                                if (chosen != null) {
                                    when (picker) {
                                        ActiveDatePicker.START -> updateStartDate(chosen)
                                        ActiveDatePicker.END -> {
                                            endDateIso = chosen.toString()
                                            hasCustomEndTime = true
                                            clearError(EditorErrorField.SCHEDULE)
                                        }
                                        ActiveDatePicker.UNTIL -> {
                                            recurrenceUntilIso = chosen.toString()
                                            clearError(EditorErrorField.RECURRENCE_UNTIL)
                                        }
                                    }
                                }
                                activeDatePicker = null
                            },
                        ) {
                            Text(stringResource(R.string.editor_ok))
                        }
                    }
                },
                dismissButton = {
                    ProvideAppDensity {
                        TextButton(onClick = { activeDatePicker = null }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                },
            ) {
                ProvideAppDensity {
                    DatePicker(state = pickerState)
                }
            }
        }

        // Native Time Picker Dialog (with dial / keyboard toggle)
        activeTimePicker?.let { picker ->
            val currentTime = if (picker == ActiveTimePicker.START) startTime else endTime
            val timeState = rememberTimePickerState(
                initialHour = currentTime.hour,
                initialMinute = currentTime.minute,
                is24Hour = use24HourTime,
            )
            var useKeyboardInput by remember(picker) { mutableStateOf(false) }
            AppAlertDialog(
                onDismissRequest = { activeTimePicker = null },
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (picker == ActiveTimePicker.START) {
                                stringResource(R.string.editor_pick_start_time_cd)
                            } else {
                                stringResource(R.string.editor_pick_end_time_cd)
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        TextButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                            Text(
                                text = if (useKeyboardInput) {
                                    stringResource(R.string.editor_time_picker_dial)
                                } else {
                                    stringResource(R.string.editor_time_picker_keyboard)
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                },
                text = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (useKeyboardInput) {
                            TimeInput(state = timeState)
                        } else {
                            TimePicker(state = timeState)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val chosen = LocalTime.of(timeState.hour, timeState.minute)
                            if (picker == ActiveTimePicker.START) {
                                updateStartTime(chosen)
                            } else {
                                endTimeIso = chosen.format(EditorTimeFormat)
                                hasCustomEndTime = true
                                clearError(EditorErrorField.SCHEDULE)
                            }
                            activeTimePicker = null
                        },
                    ) {
                        Text(stringResource(R.string.editor_ok))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { activeTimePicker = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        // Custom Reminder Dialog
        if (showCustomReminderDialog) {
            var amountStr by remember { mutableStateOf("20") }
            var unit by remember { mutableStateOf(CustomReminderUnit.MINUTES) }
            val parsedAmount = amountStr.toIntOrNull()?.takeIf { it in 1..999 }
            AppAlertDialog(
                onDismissRequest = { showCustomReminderDialog = false },
                title = { Text(stringResource(R.string.editor_custom_reminder_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = amountStr,
                            onValueChange = { input ->
                                if (input.isEmpty() || input.all { it.isDigit() }) {
                                    amountStr = input.take(3)
                                }
                            },
                            label = { Text(stringResource(R.string.editor_custom_reminder_value)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CustomReminderUnit.entries.forEach { candidate ->
                                val labelRes = when (candidate) {
                                    CustomReminderUnit.MINUTES -> R.string.editor_unit_minutes
                                    CustomReminderUnit.HOURS -> R.string.editor_unit_hours
                                    CustomReminderUnit.DAYS -> R.string.editor_unit_days
                                }
                                EditorFilterChip(
                                    selected = unit == candidate,
                                    onClick = { unit = candidate },
                                    label = { Text(stringResource(labelRes)) },
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = parsedAmount != null,
                        onClick = {
                            val totalMinutes = (parsedAmount ?: return@TextButton) * unit.multiplierMinutes
                            selectedReminders = selectedReminders + totalMinutes
                            showCustomReminderDialog = false
                        },
                    ) {
                        Text(stringResource(R.string.action_apply))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCustomReminderDialog = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        // Recurring Save Choice Dialog
        if (showRecurringSaveChoice && editingOcc != null) {
            AppAlertDialog(
                onDismissRequest = { showRecurringSaveChoice = false },
                title = { Text(stringResource(R.string.editor_recurring_edit_title)) },
                text = { Text(stringResource(R.string.editor_recurring_edit_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showRecurringSaveChoice = false
                        val built = buildValidated(saveAsSeries = true) ?: return@TextButton
                        onSaveSeries(built.first)
                    }) {
                        Text(stringResource(R.string.editor_entire_series))
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showRecurringSaveChoice = false
                        val built = buildValidated(saveAsSeries = false) ?: return@TextButton
                        val evt = built.first
                        onModifySingleOccurrence(
                            editingOcc.event.id,
                            editingOcc.occurrenceDateIso,
                            evt.title,
                            evt.description,
                            evt.location,
                            evt.allDay,
                            built.second,
                            built.third,
                            evt.startDateIso,
                            evt.endDateIso,
                            evt.reminders,
                        )
                    }) {
                        Text(stringResource(R.string.editor_this_occurrence))
                    }
                },
            )
        }

        // Recurring Delete Choice Dialog
        if (showRecurringDeleteChoice && editingOcc != null) {
            AppAlertDialog(
                onDismissRequest = { showRecurringDeleteChoice = false },
                title = { Text(stringResource(R.string.editor_recurring_delete_title)) },
                text = { Text(stringResource(R.string.editor_recurring_delete_body, editingOcc.occurrenceDateIso)) },
                confirmButton = {
                    TextButton(onClick = {
                        showRecurringDeleteChoice = false
                        onDeleteSeries(editingOcc.event.id)
                    }) {
                        Text(stringResource(R.string.editor_entire_series), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showRecurringDeleteChoice = false
                        onCancelSingleOccurrence(editingOcc.event.id, editingOcc.occurrenceDateIso)
                    }) {
                        Text(stringResource(R.string.editor_this_occurrence))
                    }
                },
            )
        }

        // Non-recurring Delete Confirmation Dialog
        if (showDeleteConfirm && existingEvent != null) {
            AppAlertDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = { Text(stringResource(R.string.editor_delete_confirm_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.editor_delete_confirm_body,
                            title.trim().ifEmpty { existingEvent.title },
                        ),
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDeleteConfirm = false
                        onDeleteSeries(existingEvent.id)
                    }) {
                        Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirm = false }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            )
        }

        // Unsaved Changes Confirmation Dialog
        if (showDiscardConfirm) {
            AppAlertDialog(
                onDismissRequest = { showDiscardConfirm = false },
                title = { Text(stringResource(R.string.editor_discard_title)) },
                text = { Text(stringResource(R.string.editor_discard_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showDiscardConfirm = false
                        onDismiss()
                    }) {
                        Text(stringResource(R.string.editor_discard_action), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDiscardConfirm = false }) {
                        Text(stringResource(R.string.editor_keep_editing))
                    }
                },
            )
        }

        val selectedCalendar = calendars.find { it.id == calendarId } ?: calendars.firstOrNull()
        val editorSurface = MaterialTheme.colorScheme.surface
        val calendarAccent = remember(selectedCalendar?.colorArgb, editorSurface) {
            val raw = selectedCalendar?.let { Color(it.colorArgb) } ?: Color(0xFF7AA2F7)
            ensureReadableAccent(raw, editorSurface, minRatio = 2.5f)
        }
        val pastEventDesc = stringResource(R.string.label_past_event)
        val stateExpanded = stringResource(R.string.editor_state_expanded)
        val stateCollapsed = stringResource(R.string.editor_state_collapsed)
        val deleteCd = stringResource(R.string.editor_delete_event_cd)
        val saveCd = stringResource(R.string.editor_save_event_cd)

        val previewRule = remember(recurrenceFreq, recurrenceIntervalStr, recurrenceDays, recurrenceUntilIso, initialRule) {
            recurrenceFreq?.let { freq ->
                val interval = recurrenceIntervalStr.trim().toIntOrNull()?.coerceIn(1, 365) ?: 1
                val untilIso = recurrenceUntilIso.trim().takeIf { it.isNotEmpty() && runCatching { LocalDate.parse(it) }.isSuccess }
                val preservedCount = if (untilIso == null && freq == initialRule?.frequency) initialRule.count else null
                RecurrenceRule.fromDayOfWeeks(
                    frequency = freq,
                    interval = interval,
                    days = if (freq == RecurrenceFrequency.WEEKLY) recurrenceDays else emptySet(),
                    untilDateIso = untilIso,
                    count = preservedCount,
                )
            }
        }
        val repeatSummary = previewRule?.localizedSummary(context)
            ?: stringResource(R.string.editor_does_not_repeat)

        val reminderSummary = remember(selectedReminders, context) {
            val list = selectedReminders.sorted().map { ReminderSpec(it) }
            if (list.isEmpty()) context.getString(R.string.editor_no_reminders) else list.localizedSummary(context)
        }

        val currentDurationMinutes = remember(allDay, startDate, endDate, startTime, endTime) {
            if (allDay) null
            else ChronoUnit.MINUTES.between(startDate.atTime(startTime), endDate.atTime(endTime))
        }
        val allDaySpanDays = remember(allDay, startDate, endDate) {
            if (!allDay) null
            else ChronoUnit.DAYS.between(startDate, endDate) + 1L
        }

        val filteredRecentLocations = remember(recentLocations, location) {
            recentLocations
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(location.trim(), ignoreCase = true) }
                .distinct()
                .take(4)
        }

        Column(
            modifier = modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag("event_editor_fields"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Hero Title & Calendar Picker
                item(key = "hero") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (existingEvent == null) {
                                stringResource(R.string.editor_new_event)
                            } else {
                                stringResource(R.string.editor_edit_event)
                            },
                            color = if (isPast) eventTitleColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .semantics { if (isPast) stateDescription = pastEventDesc },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (errorField == EditorErrorField.TITLE) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            selectedCalendar?.let { Color(it.colorArgb) } ?: calendarAccent
                                        },
                                    ),
                            )
                            TextField(
                                value = title,
                                onValueChange = {
                                    title = it
                                    if (it.isNotBlank()) clearError(EditorErrorField.TITLE)
                                },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.editor_title_label),
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    )
                                },
                                textStyle = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = eventTitleColor,
                                ),
                                singleLine = true,
                                isError = errorField == EditorErrorField.TITLE,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    errorContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    errorIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("editor_title_input"),
                            )
                        }

                        if (errorField == EditorErrorField.TITLE && validationError != null) {
                            Text(
                                text = validationError!!,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }

                        if (calendars.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(top = 2.dp),
                            ) {
                                items(calendars, key = { it.id }) { cal ->
                                    CalendarPill(
                                        calendar = cal,
                                        selected = calendarId == cal.id,
                                        onClick = {
                                            calendarId = cal.id
                                            if (!hasCustomEndTime && !allDay) {
                                                val endLdt = startDate.atTime(startTime)
                                                    .plusMinutes(cal.defaultDurationMinutes.coerceAtLeast(1).toLong())
                                                endDateIso = endLdt.toLocalDate().toString()
                                                endTimeIso = endLdt.toLocalTime().format(EditorTimeFormat)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Schedule Card (All-day, Starts, Ends, Duration presets, Timezone)
                item(key = "schedule") {
                    val scheduleHasError = errorField == EditorErrorField.SCHEDULE
                    EditorSectionCard(
                        borderColor = if (scheduleHasError) MaterialTheme.colorScheme.error else null,
                    ) {
                        // All-day toggle row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .toggleable(value = allDay, role = Role.Switch, onValueChange = {
                                    allDay = it
                                    clearError(EditorErrorField.SCHEDULE)
                                })
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = stringResource(R.string.editor_all_day_event),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                            Switch(checked = allDay, onCheckedChange = null)
                        }

                        CardHairlineDivider()

                        // Starts row
                        DateTimeScheduleRow(
                            label = stringResource(R.string.editor_start_label),
                            dateText = formatEditorDate(startDate, today, locale),
                            timeText = if (allDay) null else formatTime(startTime, use24HourTime, locale),
                            dateContentDesc = stringResource(R.string.editor_pick_start_date_cd),
                            timeContentDesc = stringResource(R.string.editor_pick_start_time_cd),
                            isError = false,
                            onDateClick = { activeDatePicker = ActiveDatePicker.START },
                            onTimeClick = { activeTimePicker = ActiveTimePicker.START },
                        )

                        // Ends row
                        DateTimeScheduleRow(
                            label = stringResource(R.string.editor_end_label),
                            dateText = formatEditorDate(endDate, today, locale),
                            timeText = if (allDay) null else formatTime(endTime, use24HourTime, locale),
                            dateContentDesc = stringResource(R.string.editor_pick_end_date_cd),
                            timeContentDesc = stringResource(R.string.editor_pick_end_time_cd),
                            isError = scheduleHasError,
                            onDateClick = { activeDatePicker = ActiveDatePicker.END },
                            onTimeClick = { activeTimePicker = ActiveTimePicker.END },
                        )

                        if (scheduleHasError && validationError != null) {
                            Text(
                                text = validationError!!,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                            )
                        }

                        // Duration summary & quick presets
                        if (!allDay) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val durationText = currentDurationMinutes?.takeIf { it > 0L }?.let {
                                    formatEditorDuration(context, it)
                                }
                                if (durationText != null) {
                                    Text(
                                        text = durationText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    Spacer(Modifier.width(1.dp))
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    QuickDurationPresets.forEach { presetMins ->
                                        val isCurrent = currentDurationMinutes == presetMins.toLong()
                                        DurationPresetPill(
                                            label = formatEditorDuration(context, presetMins.toLong()),
                                            selected = isCurrent,
                                            onClick = { applyQuickDuration(presetMins) },
                                        )
                                    }
                                }
                            }
                        } else if (allDaySpanDays != null && allDaySpanDays > 1L) {
                            Text(
                                text = context.resources.getQuantityString(
                                    R.plurals.editor_duration_days,
                                    allDaySpanDays.toInt(),
                                    allDaySpanDays.toInt(),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                            )
                        }

                        // Collapsible Timezone row
                        if (!allDay) {
                            CardHairlineDivider()
                            CollapsibleSectionRow(
                                icon = Icons.Default.Public,
                                title = stringResource(R.string.editor_another_timezone),
                                subtitle = if (zoneIdStr != phoneZone.id) zoneIdStr else null,
                                expanded = timezoneExpanded,
                                stateExpanded = stateExpanded,
                                stateCollapsed = stateCollapsed,
                                onToggle = { timezoneExpanded = !timezoneExpanded },
                            )
                            AnimatedVisibility(
                                visible = timezoneExpanded,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut(),
                            ) {
                                val zones = remember(phoneZone, initialZone) {
                                    (listOf(phoneZone.id, initialZone.id) + CommonEventZones).distinct()
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                                ) {
                                    zones.forEach { zone ->
                                        EditorFilterChip(
                                            selected = zoneIdStr == zone,
                                            onClick = {
                                                zoneIdStr = zone
                                                clearError(EditorErrorField.SCHEDULE)
                                            },
                                            label = { Text(zone) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Repeat & Reminders Card
                item(key = "repeat_and_reminders") {
                    val hasRecurrenceError = errorField == EditorErrorField.RECURRENCE_INTERVAL ||
                        errorField == EditorErrorField.RECURRENCE_UNTIL
                    EditorSectionCard(
                        borderColor = if (hasRecurrenceError) MaterialTheme.colorScheme.error else null,
                    ) {
                        // Collapsible Repeat section
                        CollapsibleSectionRow(
                            icon = Icons.Default.Repeat,
                            title = stringResource(R.string.editor_repeat_label),
                            subtitle = repeatSummary,
                            expanded = repeatExpanded,
                            stateExpanded = stateExpanded,
                            stateCollapsed = stateCollapsed,
                            onToggle = { repeatExpanded = !repeatExpanded },
                        )

                        AnimatedVisibility(
                            visible = repeatExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Column(
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    EditorFilterChip(
                                        selected = recurrenceFreq == null,
                                        onClick = {
                                            recurrenceFreq = null
                                            clearError(EditorErrorField.RECURRENCE_INTERVAL)
                                            clearError(EditorErrorField.RECURRENCE_UNTIL)
                                        },
                                        label = { Text(stringResource(R.string.label_none)) },
                                    )
                                    RecurrenceFrequency.entries.forEach { freq ->
                                        EditorFilterChip(
                                            selected = recurrenceFreq == freq,
                                            onClick = { recurrenceFreq = freq },
                                            label = { Text(freq.localizedLabel(context)) },
                                        )
                                    }
                                }

                                if (recurrenceFreq == RecurrenceFrequency.WEEKLY) {
                                    WeekdaySelectorRow(
                                        selectedDays = recurrenceDays,
                                        locale = locale,
                                        onToggleDay = { dow ->
                                            recurrenceDays = if (dow in recurrenceDays) recurrenceDays - dow else recurrenceDays + dow
                                        },
                                    )
                                }

                                if (recurrenceFreq != null) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        OutlinedTextField(
                                            value = recurrenceIntervalStr,
                                            onValueChange = { input ->
                                                if (input.isEmpty() || input.all { it.isDigit() }) {
                                                    recurrenceIntervalStr = input.take(3)
                                                    clearError(EditorErrorField.RECURRENCE_INTERVAL)
                                                }
                                            },
                                            label = { Text(stringResource(R.string.editor_every_n_label)) },
                                            singleLine = true,
                                            isError = errorField == EditorErrorField.RECURRENCE_INTERVAL,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.weight(0.38f),
                                        )

                                        val parsedUntil = runCatching { LocalDate.parse(recurrenceUntilIso) }.getOrNull()
                                        Row(
                                            modifier = Modifier.weight(0.62f),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ScheduleValuePill(
                                                text = if (parsedUntil != null) {
                                                    stringResource(
                                                        R.string.editor_until_date_button,
                                                        formatEditorDate(parsedUntil, today, locale),
                                                    )
                                                } else {
                                                    stringResource(R.string.editor_set_end_date)
                                                },
                                                contentDesc = stringResource(R.string.editor_pick_until_date_cd),
                                                isError = errorField == EditorErrorField.RECURRENCE_UNTIL,
                                                onClick = { activeDatePicker = ActiveDatePicker.UNTIL },
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (parsedUntil != null) {
                                                IconButton(
                                                    onClick = {
                                                        recurrenceUntilIso = ""
                                                        clearError(EditorErrorField.RECURRENCE_UNTIL)
                                                    },
                                                    modifier = Modifier.size(36.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = stringResource(R.string.editor_clear_until_cd),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (hasRecurrenceError && validationError != null) {
                                        Text(
                                            text = validationError!!,
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }

                        CardHairlineDivider()

                        // Collapsible Reminders section
                        CollapsibleSectionRow(
                            icon = Icons.Default.Notifications,
                            title = stringResource(R.string.editor_reminders_label),
                            subtitle = reminderSummary,
                            expanded = remindersExpanded,
                            stateExpanded = stateExpanded,
                            stateCollapsed = stateCollapsed,
                            onToggle = { remindersExpanded = !remindersExpanded },
                        )

                        AnimatedVisibility(
                            visible = remindersExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            val reminderOptions = remember(initialReminders, selectedReminders) {
                                (EventReminderPresets + initialReminders.map { it.minutesBefore } + selectedReminders)
                                    .distinct()
                                    .sorted()
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                            ) {
                                reminderOptions.forEach { mins ->
                                    val selected = mins in selectedReminders
                                    EditorFilterChip(
                                        selected = selected,
                                        onClick = {
                                            selectedReminders = if (selected) selectedReminders - mins else selectedReminders + mins
                                        },
                                        label = { Text(ReminderSpec(mins).localizedLabel(context, compact = true)) },
                                    )
                                }
                                EditorFilterChip(
                                    selected = false,
                                    onClick = { showCustomReminderDialog = true },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = { Text(stringResource(R.string.editor_custom_reminder)) },
                                )
                            }
                        }
                    }
                }

                // 4. Details Card (Location + recent suggestions + Open in Maps, Notes)
                item(key = "details") {
                    EditorSectionCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Place,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            TextField(
                                value = location,
                                onValueChange = { location = it },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.editor_location_label),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            if (location.isNotBlank()) {
                                IconButton(
                                    onClick = { openLocationInMaps(context, location.trim()) },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.OpenInNew,
                                        contentDescription = stringResource(R.string.editor_open_in_maps_cd),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        if (filteredRecentLocations.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                contentPadding = PaddingValues(start = 46.dp, end = 14.dp, bottom = 8.dp),
                            ) {
                                items(filteredRecentLocations, key = { it }) { suggestion ->
                                    Surface(
                                        shape = RoundedCornerShape(CalendarTokens.CornerSmall),
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                                        modifier = Modifier.clickable { location = suggestion },
                                    ) {
                                        Text(
                                            text = suggestion,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }

                        CardHairlineDivider()

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Notes,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(top = 16.dp)
                                    .size(20.dp),
                            )
                            TextField(
                                value = description,
                                onValueChange = { description = it },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.editor_notes_label),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                },
                                minLines = 2,
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            // Bottom-accessible action bar (Delete | Cancel | Save)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (existingEvent != null) {
                    IconButton(
                        onClick = {
                            if (editingOcc?.isRecurringInstance == true) {
                                if (onRequestClosingDialog != null) {
                                    onRequestClosingDialog(
                                        EditorClosingDialog.RecurringDelete(
                                            occurrenceDateIso = editingOcc.occurrenceDateIso,
                                            onEntireSeries = { onDeleteSeries(editingOcc.event.id) },
                                            onThisOccurrence = {
                                                onCancelSingleOccurrence(editingOcc.event.id, editingOcc.occurrenceDateIso)
                                            },
                                        )
                                    )
                                } else {
                                    showRecurringDeleteChoice = true
                                }
                            } else {
                                if (onRequestClosingDialog != null) {
                                    onRequestClosingDialog(
                                        EditorClosingDialog.DeleteConfirm(
                                            eventTitle = title.trim().ifEmpty { existingEvent.title },
                                            onConfirm = { onDeleteSeries(existingEvent.id) },
                                        )
                                    )
                                } else {
                                    showDeleteConfirm = true
                                }
                            }
                        },
                        modifier = Modifier.semantics { contentDescription = deleteCd },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    Spacer(Modifier.width(48.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = ::requestDismiss,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        enabled = existingEvent == null || isDirty,
                        onClick = {
                            val built = buildValidated() ?: return@Button
                            if (editingOcc?.isRecurringInstance == true) {
                                if (onRequestClosingDialog != null) {
                                    onRequestClosingDialog(
                                        EditorClosingDialog.RecurringSave(
                                            onEntireSeries = {
                                                val seriesBuilt = buildValidated(saveAsSeries = true) ?: return@RecurringSave false
                                                onSaveSeries(seriesBuilt.first)
                                                true
                                            },
                                            onThisOccurrence = {
                                                val singleBuilt = buildValidated(saveAsSeries = false) ?: return@RecurringSave false
                                                val evt = singleBuilt.first
                                                onModifySingleOccurrence(
                                                    editingOcc.event.id,
                                                    editingOcc.occurrenceDateIso,
                                                    evt.title,
                                                    evt.description,
                                                    evt.location,
                                                    evt.allDay,
                                                    singleBuilt.second,
                                                    singleBuilt.third,
                                                    evt.startDateIso,
                                                    evt.endDateIso,
                                                    evt.reminders,
                                                )
                                                true
                                            },
                                        )
                                    )
                                } else {
                                    showRecurringSaveChoice = true
                                }
                            } else {
                                onSaveSeries(built.first)
                            }
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .semantics { contentDescription = saveCd },
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                }
            }
        }
}

@Composable
private fun EditorSectionCard(
    borderColor: Color? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(CalendarTokens.CornerMedium),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.48f),
        border = BorderStroke(
            width = if (borderColor != null) 1.dp else CalendarTokens.HairlineWidth,
            color = borderColor ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun CardHairlineDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        thickness = CalendarTokens.HairlineWidth,
        modifier = Modifier.padding(horizontal = 14.dp),
    )
}

@Composable
private fun CalendarPill(
    calendar: CalendarAccount,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val calColor = Color(calendar.colorArgb)
    val surface = MaterialTheme.colorScheme.surface
    val readableAccent = remember(calColor, surface) {
        ensureReadableAccent(calColor, surface, minRatio = 3f)
    }
    val containerColor = if (selected) readableAccent.copy(alpha = 0.18f) else Color.Transparent
    val borderColor = if (selected) readableAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    val labelColor = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .semantics { this.selected = selected }
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(calColor),
            )
            val context = LocalContext.current
            Text(
                text = calendar.localizedDisplayName(context),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DateTimeScheduleRow(
    label: String,
    dateText: String,
    timeText: String?,
    dateContentDesc: String,
    timeContentDesc: String,
    isError: Boolean,
    onDateClick: () -> Unit,
    onTimeClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ScheduleValuePill(
                text = dateText,
                contentDesc = dateContentDesc,
                isError = isError,
                onClick = onDateClick,
            )
            if (timeText != null) {
                ScheduleValuePill(
                    text = timeText,
                    contentDesc = timeContentDesc,
                    isError = isError,
                    onClick = onTimeClick,
                )
            }
        }
    }
}

@Composable
private fun ScheduleValuePill(
    text: String,
    contentDesc: String,
    isError: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (isError) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    }
    val fg = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(CalendarTokens.CornerSmall),
        color = bg,
        border = if (isError) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
        modifier = modifier
            .clip(RoundedCornerShape(CalendarTokens.CornerSmall))
            .semantics { contentDescription = contentDesc }
            .clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun DurationPresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = remember(scheme.primary, scheme.surface) {
        ensureReadableAccent(scheme.primary, scheme.surface, minRatio = 3f)
    }
    val fg = if (selected) {
        if (contrastRatio(Color.White, fill) >= contrastRatio(Color.Black, fill)) Color.White else Color.Black
    } else {
        scheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) fill else scheme.surfaceContainerHighest.copy(alpha = 0.55f),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .semantics { this.selected = selected }
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun CollapsibleSectionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    expanded: Boolean,
    stateExpanded: String,
    stateCollapsed: String,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .semantics {
                stateDescription = if (expanded) stateExpanded else stateCollapsed
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun WeekdaySelectorRow(
    selectedDays: Set<DayOfWeek>,
    locale: Locale,
    onToggleDay: (DayOfWeek) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = remember(scheme.primary, scheme.surface) {
        ensureReadableAccent(scheme.primary, scheme.surface, minRatio = 3f)
    }
    val selectedFg = if (contrastRatio(Color.White, fill) >= contrastRatio(Color.Black, fill)) Color.White else Color.Black

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DayOfWeek.entries.forEach { dow ->
            val isSelected = dow in selectedDays
            val narrow = dow.getDisplayName(TextStyle.NARROW_STANDALONE, locale).capitalizeFirst(locale)
            val fullLabel = dow.localizedShortLabel(locale)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) fill else Color.Transparent)
                    .border(
                        width = 1.dp,
                        color = if (isSelected) fill else scheme.outlineVariant.copy(alpha = 0.7f),
                        shape = CircleShape,
                    )
                    .semantics { contentDescription = fullLabel }
                    .toggleable(value = isSelected, role = Role.Checkbox, onValueChange = { onToggleDay(dow) }),
            ) {
                Text(
                    text = narrow,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) selectedFg else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EditorFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = remember(scheme.primary, scheme.surface) {
        ensureReadableAccent(scheme.primary, scheme.surface, minRatio = 3f)
    }
    val foreground = if (contrastRatio(Color.White, fill) >= contrastRatio(Color.Black, fill)) Color.White else Color.Black
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        leadingIcon = leadingIcon,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = fill,
            selectedLabelColor = foreground,
        ),
    )
}

private fun formatEditorDate(date: LocalDate, today: LocalDate, locale: Locale): String {
    val pattern = if (date.year == today.year) "EEE, d MMM" else "EEE, d MMM yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, locale)).capitalizeFirst(locale)
}

private fun formatEditorDuration(context: Context, totalMinutes: Long): String {
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        hours <= 0L -> context.getString(R.string.editor_duration_minutes, mins.toInt())
        mins == 0L -> context.getString(R.string.editor_duration_hours, hours.toInt())
        else -> context.getString(R.string.editor_duration_hours_minutes, hours.toInt(), mins.toInt())
    }
}

private fun openLocationInMaps(context: Context, query: String) {
    val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
