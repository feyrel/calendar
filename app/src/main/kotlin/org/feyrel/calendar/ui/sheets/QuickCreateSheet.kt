package org.feyrel.calendar.ui.sheets

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.HelpOutline
import org.feyrel.calendar.ui.icons.Edit
import org.feyrel.calendar.ui.icons.ErrorOutline
import org.feyrel.calendar.ui.icons.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.feyrel.calendar.ui.theme.ProvideAppDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.feyrel.calendar.R
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.parser.DiagnosticSeverity
import org.feyrel.calendar.parser.ParseResult
import org.feyrel.calendar.parser.PlaintextEventParser
import org.feyrel.calendar.parser.SpanKind
import org.feyrel.calendar.parser.TokenSpan
import org.feyrel.calendar.rememberActiveLocale
import org.feyrel.calendar.ui.capitalizeFirst
import org.feyrel.calendar.ui.formatTime
import org.feyrel.calendar.ui.formatTimeRange
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.localizedLabel
import org.feyrel.calendar.ui.localizedSummary
import org.feyrel.calendar.ui.theme.TokenColors
import org.feyrel.calendar.ui.theme.ensureReadableAccent
import java.time.LocalDate
import java.util.Locale
import java.time.format.DateTimeFormatter

private val HELP_EXAMPLES: Set<String> = (
    PlaintextEventParser.syntaxHelp(Locale.ENGLISH) +
        PlaintextEventParser.syntaxHelp(Locale.forLanguageTag("ru"))
    ).map { it.example }.toSet()
private const val SUGGESTED_DAYS_AHEAD = 6
private const val SUGGESTED_LOCATIONS = 4
private const val LOCATION_QUOTE_CHARACTERS = "\"“”„‟«»"
private const val LOCATION_TRAILING_PUNCTUATION = ".,;:!?"

/** Text that one tap inserts into the draft. */
data class QuickSuggestion(val label: String, val insert: String)

/**
 * Chips under the field: the next few days, then the places used most recently. They insert
 * plain text that the parser already understands, so the draft stays the single source of truth.
 */
internal fun quickAddSuggestions(
    today: LocalDate,
    recentLocations: List<String>,
    context: Context? = null,
    locale: Locale = Locale.ENGLISH,
): List<QuickSuggestion> = buildList {
    val suggestionDayFmt = DateTimeFormatter.ofPattern("EEE d", locale)
    val isRussian = locale.language.equals("ru", ignoreCase = true)
    add(QuickSuggestion(context?.getString(R.string.label_today) ?: if (isRussian) "Сегодня" else "Today", if (isRussian) "сегодня" else "today"))
    add(QuickSuggestion(context?.getString(R.string.label_tomorrow) ?: if (isRussian) "Завтра" else "Tomorrow", if (isRussian) "завтра" else "tmr"))
    (2..SUGGESTED_DAYS_AHEAD).forEach { daysAhead ->
        val date = today.plusDays(daysAhead.toLong())
        // A day-month that passed this year rolls to next year, which is the one meant across New Year.
        val dotDate = String.format(Locale.ROOT, "%02d.%02d", date.dayOfMonth, date.monthValue)
        add(QuickSuggestion(date.format(suggestionDayFmt).capitalizeFirst(locale), dotDate))
    }
    recentLocations.asSequence()
        .filter { it.isNotBlank() && it.none { char -> char in LOCATION_QUOTE_CHARACTERS } }
        .distinct()
        .take(SUGGESTED_LOCATIONS)
        .forEach { location ->
            val quoted = location.any { it.isWhitespace() || it in "!#@" } ||
                location.last() in LOCATION_TRAILING_PUNCTUATION
            add(QuickSuggestion(location, if (quoted) "@\"$location\"" else "@$location"))
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCreateSheet(
    preselectedDate: LocalDate?,
    initialDraftText: String,
    calendars: List<CalendarAccount>,
    onDraftChange: (String) -> Unit,
    parseInput: (String, LocalDate?) -> ParseResult,
    onDismiss: () -> Unit,
    onSave: (ParseResult) -> Unit,
    onOpenInForm: (ParseResult) -> Unit,
    suggestions: List<QuickSuggestion> = emptyList(),
    use24HourTime: Boolean = true,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        ProvideAppDensity {
            QuickCreateContent(
                preselectedDate = preselectedDate,
                initialDraftText = initialDraftText,
                calendars = calendars,
                suggestions = suggestions,
                use24HourTime = use24HourTime,
                onDraftChange = onDraftChange,
                parseInput = parseInput,
                onSave = onSave,
                onOpenInForm = onOpenInForm,
            )
        }
    }
}

/**
 * Applies optional manual calendar/reminder overrides with deterministic precedence:
 * - An explicit `#calendar` tag in text takes precedence over manual calendar selection.
 * - Manual reminder override merges with explicit `!reminder` tokens without dropping text tokens.
 */
internal fun applyQuickManualOverrides(
    parsed: ParseResult,
    manualCalendarId: String?,
    calendars: List<CalendarAccount>,
    manualReminderMinutes: Int?,
): ParseResult {
    val hasExplicitCalendarTag = parsed.spans.any { it.kind == SpanKind.CALENDAR }
    val resolvedCal = if (!hasExplicitCalendarTag && manualCalendarId != null) {
        calendars.find { it.id == manualCalendarId }
    } else null

    val mergedReminders = if (manualReminderMinutes != null) {
        (parsed.reminders + ReminderSpec(manualReminderMinutes)).distinctBy { it.minutesBefore }.sortedBy { it.minutesBefore }
    } else {
        parsed.reminders
    }

    val applyCalendarDefaultDuration =
        resolvedCal != null && parsed.usedDefaultDuration && parsed.startTime != null
    val overriddenDuration = if (applyCalendarDefaultDuration) {
        resolvedCal.defaultDurationMinutes.coerceAtLeast(1)
    } else {
        parsed.durationMinutes
    }
    val overriddenEndZdt = if (applyCalendarDefaultDuration && overriddenDuration != null) {
        val relativeStart = parsed.relativeStartInstant
        if (relativeStart != null) {
            relativeStart.atZone(parsed.zoneId).plusMinutes(overriddenDuration.toLong())
        } else {
            parsed.startDate?.atTime(parsed.startTime)?.atZone(parsed.zoneId)?.plusMinutes(overriddenDuration.toLong())
        }
    } else null
    val overriddenEndTime = if (applyCalendarDefaultDuration && overriddenDuration != null) {
        overriddenEndZdt?.toLocalTime() ?: parsed.startTime!!.plusMinutes(overriddenDuration.toLong())
    } else {
        parsed.endTime
    }
    val overriddenEndDate = if (applyCalendarDefaultDuration && overriddenDuration != null) {
        overriddenEndZdt?.toLocalDate() ?: parsed.endDateInclusive
    } else {
        parsed.endDateInclusive
    }

    return parsed.copy(
        calendarId = resolvedCal?.id ?: parsed.calendarId,
        calendarName = resolvedCal?.name ?: parsed.calendarName,
        durationMinutes = overriddenDuration,
        endTime = overriddenEndTime,
        endDateInclusive = overriddenEndDate,
        reminders = mergedReminders,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickCreateContent(
    preselectedDate: LocalDate?,
    parseInput: (String, LocalDate?) -> ParseResult,
    onSave: (ParseResult) -> Unit,
    onOpenInForm: (ParseResult) -> Unit,
    modifier: Modifier = Modifier,
    initialDraftText: String = "",
    calendars: List<CalendarAccount> = emptyList(),
    onDraftChange: ((String) -> Unit)? = null,
    suggestions: List<QuickSuggestion> = emptyList(),
    use24HourTime: Boolean = true,
) {
    var fieldValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initialDraftText, TextRange(initialDraftText.length)))
    }
    val text = fieldValue.text
    fun updateField(next: TextFieldValue) {
        val textChanged = next.text != fieldValue.text
        // Feed the keyboard's composing range and caret back with the edit.
        fieldValue = next
        if (textChanged) onDraftChange?.invoke(next.text)
    }
    fun replaceDraft(next: String, caret: Int = next.length) {
        updateField(TextFieldValue(next, TextRange(caret)))
    }

    var showHelp by rememberSaveable { mutableStateOf(false) }
    var manualCalendarId by rememberSaveable { mutableStateOf<String?>(null) }
    var manualReminderMinutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var saveSubmitted by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val locale = rememberActiveLocale()

    val context = LocalContext.current
    val baseResult = remember(text, preselectedDate, calendars, use24HourTime, locale, parseInput) {
        parseInput(text, preselectedDate)
    }
    val result = remember(baseResult, manualCalendarId, calendars, manualReminderMinutes, context) {
        val overridden = applyQuickManualOverrides(baseResult, manualCalendarId, calendars, manualReminderMinutes)
        val matched = calendars.find { it.id == overridden.calendarId }
        if (matched != null) overridden.copy(calendarName = matched.localizedDisplayName(context)) else overridden
    }

    fun insertAtCaret(insert: String) {
        val noteStart = baseResult.spans.firstOrNull { it.kind == SpanKind.NOTE }?.start ?: text.length
        val caret = fieldValue.selection.min.coerceIn(0, noteStart)
        val leading = if (caret > 0 && !text[caret - 1].isWhitespace()) " " else ""
        val next = text.substring(0, caret) + leading + insert + " " + text.substring(caret)
        replaceDraft(next, caret + leading.length + insert.length + 1)
        // A chip click would otherwise take the focus and the keyboard with it.
        runCatching { focusRequester.requestFocus() }
    }
    // Tokens are coloured in the field itself, so a misparse such as "Wed" read as a weekday
    // shows where it happens instead of only in the preview above.
    val fieldBackground = MaterialTheme.colorScheme.surface
    val fieldHighlight = remember(text, result.spans, fieldBackground) {
        tokenHighlight(highlightedTokens(text, result.spans, fieldBackground))
    }

    // Re-arm save guard if user edits text after a save attempt
    LaunchedEffect(text) {
        saveSubmitted = false
    }

    fun submitSave() {
        if (saveSubmitted || !result.canSave) return
        saveSubmitted = true
        onSave(result)
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.quick_add_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (text.isNotEmpty()) {
                TextButton(onClick = {
                    replaceDraft("")
                    manualCalendarId = null
                    manualReminderMinutes = null
                }) {
                    Text(stringResource(R.string.action_clear))
                }
            }
        }

        val previewDateFmt = remember(locale) { DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale) }

        // Live syntax-highlighted preview of parsed tokens & fields (above keyboard)
        if (text.isNotBlank()) {
            LivePreviewCard(result = result, use24HourTime = use24HourTime)
        } else if (preselectedDate != null) {
            val dateLabel = preselectedDate.format(previewDateFmt).capitalizeFirst(locale)
            val slotStart = result.startTime
            val slotEnd = result.endTime
            Text(
                text = if (slotStart != null && slotEnd != null) {
                    "$dateLabel · ${formatTimeRange(slotStart, slotEnd, use24HourTime, locale = locale)}"
                } else {
                    stringResource(R.string.quick_add_date_context, dateLabel)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = if (use24HourTime) {
                    stringResource(R.string.quick_add_examples_24h)
                } else {
                    stringResource(R.string.quick_add_examples_12h)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Compact optional manual calendar & reminder chips (explicit text #tag / !rem takes precedence)
        if (calendars.size > 1 || text.isNotBlank()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val hasExplicitTag = baseResult.spans.any { it.kind == SpanKind.CALENDAR }
                if (calendars.size > 1 && !hasExplicitTag) {
                    calendars.forEach { cal ->
                        val selected = (manualCalendarId ?: result.calendarId) == cal.id
                        FilterChip(
                            selected = selected,
                            onClick = { manualCalendarId = cal.id },
                            label = { Text("#${cal.localizedDisplayName(context)}", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                listOf(
                    5 to stringResource(R.string.quick_add_reminder_chip_5m),
                    10 to stringResource(R.string.quick_add_reminder_chip_10m),
                    30 to stringResource(R.string.quick_add_reminder_chip_30m),
                ).forEach { (mins, label) ->
                    val active = manualReminderMinutes == mins
                    FilterChip(
                        selected = active,
                        onClick = { manualReminderMinutes = if (active) null else mins },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }

        val inputCd = stringResource(R.string.quick_add_input_cd)
        // Focused text input
        OutlinedTextField(
            value = fieldValue,
            onValueChange = ::updateField,
            placeholder = { Text(stringResource(R.string.quick_add_placeholder)) },
            singleLine = false,
            maxLines = 3,
            isError = result.hasErrors,
            visualTransformation = fieldHighlight,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = { submitSave() }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .semantics { contentDescription = inputCd },
        )

        // One-tap inserts for the next days and for recent places
        if (suggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(suggestions, key = { it.insert }) { suggestion ->
                    SuggestionChip(
                        onClick = { insertAtCaret(suggestion.insert) },
                        label = { Text(suggestion.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                    )
                }
            }
        }

        val helpCd = stringResource(R.string.quick_add_help_cd)
        val saveCd = stringResource(R.string.quick_add_save_cd)
        // Bottom-accessible actions (Help | Edit in Form | Save) right above keyboard
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { showHelp = !showHelp },
                modifier = Modifier.semantics { contentDescription = helpCd },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    tint = if (showHelp) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onOpenInForm(result) },
                    enabled = result.additionalDates.isEmpty(),
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.quick_add_form))
                }
                Button(
                    onClick = { submitSave() },
                    enabled = result.canSave && !saveSubmitted,
                    modifier = Modifier
                        .height(48.dp)
                        .semantics { contentDescription = saveCd },
                ) {
                    val saveLabel = if (result.additionalDates.isNotEmpty()) {
                        stringResource(R.string.action_save_count, result.allDates.size)
                    } else {
                        stringResource(R.string.action_save)
                    }
                    Text(saveLabel)
                }
            }
        }

        // Syntax help sits below the actions so the field and Save stay in place. An example
        // fills an empty draft or replaces another example; it never overwrites typed text.
        if (showHelp) {
            val canTryExample = text.isBlank() || text in HELP_EXAMPLES
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (canTryExample) {
                            stringResource(R.string.quick_add_help_tap)
                        } else {
                            stringResource(R.string.quick_add_help_clear)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    PlaintextEventParser.syntaxHelp(locale).forEach { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (canTryExample) replaceDraft(item.example) }
                                .padding(vertical = 3.dp),
                        ) {
                            Text(
                                text = item.example,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = item.meaning,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Colours every recognised token in place. Invalid and ambiguous tokens are underlined. */
internal fun highlightedTokens(text: String, spans: List<TokenSpan>, background: Color): AnnotatedString =
    buildAnnotatedString {
        append(text)
        for (span in spans) {
            val safeStart = span.start.coerceIn(0, text.length)
            val safeEnd = span.endExclusive.coerceIn(safeStart, text.length)
            if (safeEnd <= safeStart) continue
            val color = when (span.kind) {
                SpanKind.DATE -> TokenColors.Date
                SpanKind.TIME -> TokenColors.Time
                SpanKind.DURATION -> TokenColors.Duration
                SpanKind.RECURRENCE -> TokenColors.Recurrence
                SpanKind.REMINDER -> TokenColors.Reminder
                SpanKind.CALENDAR -> TokenColors.Calendar
                SpanKind.LOCATION -> TokenColors.Location
                SpanKind.NOTE -> TokenColors.Note
                SpanKind.AMBIGUOUS -> TokenColors.Ambiguous
                SpanKind.ERROR -> TokenColors.Error
            }
            addStyle(
                SpanStyle(
                    color = ensureReadableAccent(color, background, minRatio = 4.5f),
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (span.kind == SpanKind.ERROR || span.kind == SpanKind.AMBIGUOUS) {
                        TextDecoration.Underline
                    } else null,
                ),
                start = safeStart,
                end = safeEnd,
            )
        }
    }

/** Shows the coloured copy in place of the field text. The text itself is unchanged. */
internal fun tokenHighlight(highlighted: AnnotatedString): VisualTransformation =
    VisualTransformation { input ->
        TransformedText(if (input.text == highlighted.text) highlighted else input, OffsetMapping.Identity)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LivePreviewCard(result: ParseResult, use24HourTime: Boolean) {
    val context = LocalContext.current
    val locale = rememberActiveLocale()
    val previewDateFmt = remember(locale) { DateTimeFormatter.ofPattern("EEE, d MMM yyyy", locale) }
    val shortDateFmt = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val previewSurface = MaterialTheme.colorScheme.surfaceVariant
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = result.title.ifBlank { stringResource(R.string.quick_add_missing_title) },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (result.title.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val isMultiDayTimedSpan = !result.allDay &&
                    result.startDate != null &&
                    result.endDateInclusive != null &&
                    result.endDateInclusive != result.startDate &&
                    result.startTime != null &&
                    result.endTime != null

                if (result.additionalDates.isNotEmpty()) {
                    val allDates = result.allDates
                    val shown = allDates.take(3).joinToString(", ") { it.format(shortDateFmt) }
                    val multiLabel = if (allDates.size > 3) {
                        stringResource(R.string.quick_add_multi_dates_more, shown, allDates.size - 3)
                    } else shown
                    PreviewChip(text = multiLabel, accent = TokenColors.Date)
                } else if (isMultiDayTimedSpan) {
                    val startLabel = "${result.startDate!!.format(previewDateFmt).capitalizeFirst(locale)} ${formatTime(result.startTime!!, use24HourTime, locale)}"
                    val endLabel = "${result.endDateInclusive!!.format(previewDateFmt).capitalizeFirst(locale)} ${formatTime(result.endTime!!, use24HourTime, locale)}"
                    PreviewChip(text = "$startLabel – $endLabel", accent = TokenColors.Date)
                } else if (result.startDate != null) {
                    val dateLabel = if (result.endDateInclusive != null && result.endDateInclusive != result.startDate) {
                        "${result.startDate!!.format(previewDateFmt).capitalizeFirst(locale)} – ${result.endDateInclusive!!.format(previewDateFmt).capitalizeFirst(locale)}"
                    } else {
                        val formatted = result.startDate!!.format(previewDateFmt).capitalizeFirst(locale)
                        if (result.dateFromPreselection) stringResource(R.string.quick_add_selected_suffix, formatted) else formatted
                    }
                    PreviewChip(text = dateLabel, accent = TokenColors.Date)
                }

                if (result.allDay) {
                    PreviewChip(text = stringResource(R.string.label_all_day), accent = TokenColors.Time)
                } else if (!isMultiDayTimedSpan && result.startTime != null && result.endTime != null) {
                    val baseTime = formatTimeRange(result.startTime!!, result.endTime!!, use24HourTime, locale = locale)
                    // The default is whatever the parser applied, so the label cannot drift from it.
                    val timeStr = if (result.usedDefaultDuration) {
                        stringResource(R.string.quick_add_default_duration_suffix, baseTime, result.durationMinutes ?: 0)
                    } else baseTime
                    PreviewChip(text = timeStr, accent = TokenColors.Time)
                }

                result.recurrenceRule?.let { rule ->
                    PreviewChip(text = rule.localizedSummary(context), accent = TokenColors.Recurrence)
                }

                result.calendarName?.let { calName ->
                    PreviewChip(text = "#$calName", accent = TokenColors.Calendar)
                }

                if (result.location.isNotBlank()) {
                    PreviewChip(text = "@${result.location}", accent = TokenColors.Location)
                }

                result.reminders.forEach { rem ->
                    PreviewChip(text = "🔔 ${rem.localizedLabel(context)}", accent = TokenColors.Reminder)
                }
            }

            if (result.note.isNotBlank()) {
                Text(
                    text = stringResource(R.string.quick_add_note_preview, result.note),
                    style = MaterialTheme.typography.bodySmall,
                    color = ensureReadableAccent(TokenColors.Note, previewSurface, minRatio = 4.5f),
                )
            }

            result.diagnostics.forEach { diag ->
                val isError = diag.severity == DiagnosticSeverity.ERROR
                if (diag.severity == DiagnosticSeverity.INFO) {
                    // A notice does not block saving, so it gets none of the warning styling.
                    Text(
                        text = diag.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 2.dp),
                    )
                    return@forEach
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = if (isError) MaterialTheme.colorScheme.errorContainer else TokenColors.Ambiguous.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else TokenColors.Ambiguous,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = diag.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewChip(text: String, accent: Color) {
    val background = accent.copy(alpha = 0.18f).compositeOver(MaterialTheme.colorScheme.surfaceVariant)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = background,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = ensureReadableAccent(accent, background, minRatio = 4.5f),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
