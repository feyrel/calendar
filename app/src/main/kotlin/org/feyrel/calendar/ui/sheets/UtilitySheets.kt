package org.feyrel.calendar.ui.sheets

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.Add
import org.feyrel.calendar.ui.icons.Check
import org.feyrel.calendar.ui.icons.Colorize
import org.feyrel.calendar.ui.icons.Delete
import org.feyrel.calendar.ui.icons.Edit
import org.feyrel.calendar.ui.icons.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.R
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.formatTime
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.CalendarPalette
import org.feyrel.calendar.ui.theme.CalendarPaletteNamed
import org.feyrel.calendar.ui.theme.NamedColorPreset
import org.feyrel.calendar.ui.theme.ProvideAppDensity
import org.feyrel.calendar.ui.theme.contrastRatio
import org.feyrel.calendar.ui.views.EventMetadataDot
import org.feyrel.calendar.ui.views.EventReminderLine
import org.feyrel.calendar.ui.views.hasEnded
import org.feyrel.calendar.ui.views.pastEventGray
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    query: String,
    results: List<CalendarEvent>,
    calendarsById: Map<String, CalendarAccount>,
    onQueryChange: (String) -> Unit,
    onSelectEvent: (CalendarEvent) -> Unit,
    onDismiss: () -> Unit,
    now: Instant = Instant.now(),
    use24HourTime: Boolean = true,
) {
    val locale = rememberActiveLocale()
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
    val colors = MaterialTheme.colorScheme
    val gray = pastEventGray(colors.surfaceVariant)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        ProvideAppDensity {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.search_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.search_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            val pastEventDesc = stringResource(R.string.label_past_event)
            val allDayText = stringResource(R.string.label_all_day)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (query.isNotBlank() && results.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.search_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
                items(results, key = { it.id }) { event ->
                    val isPast = event.hasEnded(now, today)
                    val calColor = if (isPast) gray else Color(calendarsById[event.calendarId]?.colorArgb ?: 0xFF7AA2F7)
                    val titleColor = if (isPast) gray else colors.onSurface
                    val metadataColor = if (isPast) gray else colors.onSurfaceVariant
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectEvent(event) }
                            .semantics { if (isPast) stateDescription = pastEventDesc },
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(calColor)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(event.title, style = MaterialTheme.typography.titleMedium, color = titleColor)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        event.startDateIso,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = metadataColor,
                                    )
                                    EventMetadataDot(metadataColor)
                                    val formattedTime = event.startLocalTimeIso?.let { iso ->
                                        runCatching { formatTime(LocalTime.parse(iso), use24HourTime, locale) }.getOrDefault(iso)
                                    } ?: allDayText
                                    Text(
                                        formattedTime,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = metadataColor,
                                    )
                                }
                                EventReminderLine(event.reminders, metadataColor)
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarsSheet(
    calendars: List<CalendarAccount>,
    onToggleVisible: (CalendarAccount) -> Unit,
    onCreateCalendar: (String, Long, Int) -> Unit,
    onUpdateCalendar: (CalendarAccount) -> Unit,
    onDeleteCalendar: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        ProvideAppDensity {
            CalendarsSheetContent(
                calendars = calendars,
                onToggleVisible = onToggleVisible,
                onCreateCalendar = onCreateCalendar,
                onUpdateCalendar = onUpdateCalendar,
                onDeleteCalendar = onDeleteCalendar,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CalendarsSheetContent(
    calendars: List<CalendarAccount>,
    onToggleVisible: (CalendarAccount) -> Unit,
    onCreateCalendar: (String, Long, Int) -> Unit,
    onUpdateCalendar: (CalendarAccount) -> Unit,
    onDeleteCalendar: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCreateForm by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var selectedColor by remember { mutableStateOf<Long?>(null) }
    var newDefaultDuration by remember { mutableIntStateOf(CalendarAccount.DEFAULT_DURATION_MINUTES) }
    val context = LocalContext.current
    val defaultCalDisplayName = stringResource(R.string.default_calendar_name)
    val newCalendarColor = selectedColor ?: if (
        newName.trim().equals(CalendarRepository.DEFAULT_CALENDAR_NAME, ignoreCase = true) ||
        newName.trim().equals(defaultCalDisplayName, ignoreCase = true)
    ) {
        CalendarRepository.DEFAULT_CALENDAR_COLOR
    } else {
        CalendarPalette[1]
    }
    var createError by remember { mutableStateOf<String?>(null) }

    var editingCalendarId by remember { mutableStateOf<String?>(null) }
    val editingCalendar = calendars.find { it.id == editingCalendarId }
    var editName by remember { mutableStateOf("") }
    var editColor by remember { mutableLongStateOf(CalendarPalette[0]) }
    var editDefaultDuration by remember { mutableIntStateOf(CalendarAccount.DEFAULT_DURATION_MINUTES) }
    var editError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<CalendarAccount?>(null) }

    val defaultCalName = calendars.firstOrNull { it.isDefault }?.localizedDisplayName(context)
        ?: stringResource(R.string.calendars_default_fallback)

    fun startEditing(cal: CalendarAccount) {
        showCreateForm = false
        createError = null
        editingCalendarId = cal.id
        editName = cal.localizedDisplayName(context)
        editColor = cal.colorArgb
        editDefaultDuration = cal.defaultDurationMinutes
        editError = null
    }

    fun openCreateForm() {
        editingCalendarId = null
        editError = null
        showCreateForm = true
        selectedColor = null
        newDefaultDuration = CalendarAccount.DEFAULT_DURATION_MINUTES
        createError = null
    }

    pendingDelete?.let { toDelete ->
        AppAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.calendars_delete_title)) },
            text = {
                Text(stringResource(R.string.calendars_delete_body, toDelete.localizedDisplayName(context), defaultCalName))
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = toDelete.id
                    pendingDelete = null
                    if (editingCalendarId == id) editingCalendarId = null
                    onDeleteCalendar(id)
                }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.calendars_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        val colorPrefix = stringResource(R.string.calendars_color_prefix)
        val customCalendarColorTitle = stringResource(R.string.color_custom_calendar)
        calendars.forEach { cal ->
            val calDisplayName = cal.localizedDisplayName(context)
            val toggleVisCd = stringResource(R.string.calendars_toggle_visibility_cd, calDisplayName)
            val editCalCd = stringResource(R.string.calendars_edit_cd, calDisplayName)
            val editIconCd = stringResource(R.string.calendars_edit_icon_cd, calDisplayName)
            val deleteCalCd = stringResource(R.string.calendars_delete_cd, calDisplayName)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Checkbox(
                    checked = cal.visible,
                    onCheckedChange = { onToggleVisible(cal) },
                    modifier = Modifier.semantics { contentDescription = toggleVisCd },
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
                            onClick = { startEditing(cal) },
                            onLongClick = { startEditing(cal) },
                        )
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                        .semantics { contentDescription = editCalCd },
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(Color(cal.colorArgb))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(calDisplayName, style = MaterialTheme.typography.bodyLarge)
                        val durationText = stringResource(
                            R.string.calendars_events_duration,
                            formatEventDuration(context, cal.defaultDurationMinutes),
                        )
                        val subtitle = if (cal.isDefault) {
                            stringResource(R.string.calendars_default_prefix, durationText)
                        } else durationText
                        Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(
                    onClick = { startEditing(cal) },
                    modifier = Modifier.semantics { contentDescription = editIconCd },
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!cal.isDefault) {
                    IconButton(
                        onClick = { pendingDelete = cal },
                        modifier = Modifier.semantics { contentDescription = deleteCalCd },
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        // On-demand edit form (name + centered shared palette)
        editingCalendar?.let { target ->
            val editNameCd = stringResource(R.string.calendars_edit_name_cd)
            val saveChangesCd = stringResource(R.string.calendars_save_changes_cd)
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            val targetDisplayName = target.localizedDisplayName(context)
            Text(stringResource(R.string.calendars_edit_title, targetDisplayName), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = editName,
                onValueChange = { editName = it; editError = null },
                label = { Text(stringResource(R.string.calendars_name_label)) },
                singleLine = true,
                isError = editError != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = editNameCd },
            )
            editError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            CenteredColorPalette(
                presets = CalendarPaletteNamed,
                selectedArgb = editColor,
                onSelect = { editColor = it },
                labelPrefix = colorPrefix,
                customDialogTitle = customCalendarColorTitle,
            )
            key(target.id) {
                DefaultDurationSelector(
                    selectedMinutes = editDefaultDuration,
                    onSelect = { editDefaultDuration = it },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { editingCalendarId = null; editError = null },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val trimmed = editName.trim()
                        val duplicate = calendars.any {
                            it.id != target.id && (
                                it.name.equals(trimmed, ignoreCase = true) ||
                                    it.localizedDisplayName(context).equals(trimmed, ignoreCase = true)
                                )
                        }
                        when {
                            trimmed.isEmpty() -> editError = context.getString(R.string.calendars_error_empty_name)
                            duplicate -> editError = context.getString(R.string.calendars_error_duplicate_name, trimmed)
                            else -> {
                                val storedName = if (
                                    target.isDefault &&
                                    target.name == CalendarRepository.DEFAULT_CALENDAR_NAME &&
                                    trimmed == targetDisplayName
                                ) {
                                    CalendarRepository.DEFAULT_CALENDAR_NAME
                                } else {
                                    trimmed
                                }
                                onUpdateCalendar(
                                    target.copy(
                                        name = storedName,
                                        colorArgb = editColor,
                                        defaultDurationMinutes = editDefaultDuration,
                                    )
                                )
                                editingCalendarId = null
                                editError = null
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .semantics { contentDescription = saveChangesCd },
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }

        // On-demand creation form (hidden by default until "Add calendar" is tapped)
        if (showCreateForm) {
            val newNameCd = stringResource(R.string.calendars_new_name_cd)
            val createConfirmCd = stringResource(R.string.calendars_create_confirm_cd)
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            Text(stringResource(R.string.calendars_new_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it; createError = null },
                label = { Text(stringResource(R.string.calendars_new_name_label)) },
                singleLine = true,
                isError = createError != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = newNameCd },
            )
            createError?.let { err ->
                Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            CenteredColorPalette(
                presets = CalendarPaletteNamed,
                selectedArgb = newCalendarColor,
                onSelect = { selectedColor = it },
                labelPrefix = colorPrefix,
                customDialogTitle = customCalendarColorTitle,
            )
            DefaultDurationSelector(
                selectedMinutes = newDefaultDuration,
                onSelect = { newDefaultDuration = it },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        showCreateForm = false
                        createError = null
                        newName = ""
                        newDefaultDuration = CalendarAccount.DEFAULT_DURATION_MINUTES
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        val trimmed = newName.trim()
                        val duplicate = calendars.any {
                            it.name.equals(trimmed, ignoreCase = true) ||
                                it.localizedDisplayName(context).equals(trimmed, ignoreCase = true)
                        }
                        when {
                            trimmed.isEmpty() -> createError = context.getString(R.string.calendars_error_empty_name)
                            duplicate -> createError = context.getString(R.string.calendars_error_duplicate_name, trimmed)
                            else -> {
                                onCreateCalendar(trimmed, newCalendarColor, newDefaultDuration)
                                newName = ""
                                newDefaultDuration = CalendarAccount.DEFAULT_DURATION_MINUTES
                                createError = null
                                showCreateForm = false
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .semantics { contentDescription = createConfirmCd },
                ) {
                    Text(stringResource(R.string.action_create))
                }
            }
        } else if (editingCalendar == null) {
            val addCalendarCd = stringResource(R.string.calendars_add_button)
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            OutlinedButton(
                onClick = { openCreateForm() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .semantics { contentDescription = addCalendarCd },
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(addCalendarCd)
            }
        }
    }
}

internal val DefaultDurationPresets: List<Int> = listOf(15, 30, 45, 60, 90, 120)

internal fun formatEventDuration(context: Context, minutes: Int): String {
    val safe = minutes.coerceAtLeast(1)
    return when {
        safe % 60 == 0 -> context.getString(R.string.duration_short_hours, safe / 60)
        safe > 120 -> context.getString(R.string.duration_short_hours_minutes, safe / 60, safe % 60)
        else -> context.getString(R.string.duration_short_minutes, safe)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DefaultDurationSelector(
    selectedMinutes: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = stringResource(R.string.duration_default_label),
) {
    val context = LocalContext.current
    val isPreset = DefaultDurationPresets.any { it == selectedMinutes }
    var customExpanded by rememberSaveable { mutableStateOf(false) }
    var customInput by remember(selectedMinutes) { mutableStateOf(selectedMinutes.toString()) }
    val parsedCustom = customInput.trim().toIntOrNull()?.takeIf { it in 1..1440 }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DefaultDurationPresets.forEach { mins ->
                val chipLabel = formatEventDuration(context, mins)
                val chipCd = stringResource(R.string.duration_preset_cd, chipLabel)
                FilterChip(
                    selected = selectedMinutes == mins,
                    onClick = {
                        customExpanded = false
                        onSelect(mins)
                    },
                    label = { Text(chipLabel) },
                    modifier = Modifier.semantics {
                        contentDescription = chipCd
                    },
                )
            }
            val customCd = stringResource(R.string.duration_custom_cd)
            FilterChip(
                selected = !isPreset || customExpanded,
                onClick = {
                    customInput = selectedMinutes.toString()
                    customExpanded = !customExpanded
                },
                label = {
                    Text(
                        if (!isPreset) {
                            stringResource(R.string.duration_custom_with_value, formatEventDuration(context, selectedMinutes))
                        } else {
                            stringResource(R.string.label_custom)
                        }
                    )
                },
                modifier = Modifier.semantics {
                    contentDescription = customCd
                },
            )
        }

        if (customExpanded) {
            val minutesInputCd = stringResource(R.string.duration_minutes_cd)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = customInput,
                    onValueChange = { customInput = it },
                    label = { Text(stringResource(R.string.duration_minutes_label)) },
                    singleLine = true,
                    isError = customInput.isNotBlank() && parsedCustom == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .semantics { contentDescription = minutesInputCd },
                )
                Button(
                    enabled = parsedCustom != null,
                    onClick = {
                        parsedCustom?.let {
                            onSelect(it)
                            customExpanded = false
                        }
                    },
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(stringResource(R.string.action_apply))
                }
            }
            if (customInput.isNotBlank() && parsedCustom == null) {
                Text(
                    text = stringResource(R.string.duration_minutes_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun PaletteRow(
    count: Int,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Share the gaps between tap targets. Scroll only below the minimum target width.
        val rowWidth = maxWidth.coerceIn(32.dp * count, 38.dp * count)
        val scroll = if (rowWidth > maxWidth) Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Row(modifier = scroll.width(rowWidth), content = content)
    }
}

@Composable
fun CenteredColorPalette(
    presets: List<NamedColorPreset>,
    selectedArgb: Long?,
    onSelect: (Long) -> Unit,
    labelPrefix: String,
    modifier: Modifier = Modifier,
    defaultArgb: Long = presets.first().argb,
    customDialogTitle: String? = null,
) {
    val locale = rememberActiveLocale()
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    val customLabel = customDialogTitle ?: stringResource(R.string.color_custom_generic, labelPrefix.lowercase(locale))
    val customColor = selectedArgb?.takeIf { argb -> presets.none { it.argb == argb } }
    if (pickerOpen) {
        CustomColorPicker(
            title = customLabel,
            initialArgb = selectedArgb ?: defaultArgb,
            onSelect = onSelect,
            onDismiss = { pickerOpen = false },
        )
    }

    PaletteRow(count = presets.size + 1, modifier = modifier) {
        val swatchModifier = Modifier.weight(1f).height(32.dp).clip(CircleShape)
        presets.forEach { preset ->
            val isSelected = selectedArgb == preset.argb
            val cd = if (isSelected) {
                stringResource(R.string.color_selected_cd, labelPrefix, preset.name)
            } else {
                stringResource(R.string.color_unselected_cd, labelPrefix, preset.name)
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = swatchModifier
                    .clickable { onSelect(preset.argb) }
                    .semantics {
                        role = Role.RadioButton
                        selected = isSelected
                        contentDescription = cd
                    },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(preset.argb))
                        .border(
                            width = if (isSelected) 2.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = CircleShape,
                        ),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = if (contrastRatio(Color.Black, Color(preset.argb)) >= contrastRatio(Color.White, Color(preset.argb))) {
                                Color.Black
                            } else {
                                Color.White
                            },
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        val customSelected = customColor != null
        Box(
            contentAlignment = Alignment.Center,
            modifier = swatchModifier
                .clickable { pickerOpen = true }
                .semantics {
                    role = Role.Button
                    selected = customSelected
                    contentDescription = customLabel
                },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(
                        if (customColor != null) Color(customColor) else MaterialTheme.colorScheme.surfaceVariant,
                    )
                    .border(
                        width = if (customSelected) 2.dp else 1.dp,
                        color = if (customSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        shape = CircleShape,
                    ),
            ) {
                Icon(
                    imageVector = Icons.Default.Colorize,
                    contentDescription = null,
                    tint = if (customColor != null) {
                        if (contrastRatio(Color.Black, Color(customColor)) >= contrastRatio(Color.White, Color(customColor))) {
                            Color.Black
                        } else {
                            Color.White
                        }
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
