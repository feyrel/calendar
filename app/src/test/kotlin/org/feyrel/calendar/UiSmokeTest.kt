package org.feyrel.calendar

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.awaitCancellation
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.CalendarEvent
import org.feyrel.calendar.model.RecurrenceEngine
import org.feyrel.calendar.parser.CalendarTarget
import org.feyrel.calendar.parser.ParseContext
import org.feyrel.calendar.parser.ParseResult
import org.feyrel.calendar.parser.PlaintextEventParser
import org.feyrel.calendar.ui.sheets.EditorTarget
import org.feyrel.calendar.ui.sheets.EventEditorContent
import org.feyrel.calendar.ui.sheets.QuickCreateContent
import org.feyrel.calendar.ui.sheets.QuickSuggestion
import org.feyrel.calendar.ui.sheets.quickAddSuggestions
import org.feyrel.calendar.ui.sheets.highlightedTokens
import org.feyrel.calendar.ui.sheets.tokenHighlight
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class UiSmokeTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    private val parser = PlaintextEventParser()
    private val berlin = ZoneId.of("Europe/Berlin")
    private val clock = Clock.fixed(Instant.parse("2026-12-02T09:00:00Z"), berlin)
    private val calendars = listOf(
        CalendarAccount(id = "cal-1", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true),
        CalendarAccount(id = "cal-2", name = "Work", colorArgb = 0xFF9ECE6A),
    )

    @Test
    fun quickCreateContent_updatesLivePreview_blocksAmbiguousAndInvalid_andSavesValid() {
        var saved: ParseResult? = null
        val targets = calendars.map { CalendarTarget(it.id, it.name, it.colorArgb) }

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = null,
                    parseInput = { input, pre ->
                        parser.parse(
                            input,
                            ParseContext(
                                clock = clock,
                                zoneId = berlin,
                                locale = Locale.ENGLISH,
                                preselectedDate = pre,
                                availableCalendars = targets,
                                defaultCalendarId = "cal-1",
                            ),
                        )
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }

        // Empty input -> Save disabled
        composeRule.onNodeWithContentDescription("Save quick event").assertIsNotEnabled()

        // Ambiguous slash date -> Save stays disabled and warning is shown
        composeRule.onNodeWithContentDescription("Quick event plaintext input")
            .performTextInput("Trip 03/04 10:00")
        composeRule.onNodeWithContentDescription("Save quick event").assertIsNotEnabled()

        // Clear and enter valid plaintext -> live preview updates and Save becomes enabled
        composeRule.onNodeWithContentDescription("Quick event plaintext input").performTextClearance()
        composeRule.onNodeWithContentDescription("Quick event plaintext input")
            .performTextInput("Meeting tmr at 10@discord!5m#work")

        composeRule.onNodeWithText("Meeting").assertIsDisplayed()
        composeRule.onNodeWithText("#Work").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled().performClick()

        assertNotNull(saved)
        assertEquals("Meeting", saved?.title)
        assertEquals("cal-2", saved?.calendarId)
    }

    @Test
    fun quickCreateContent_reparsesCalendarTagsWhenCalendarsLoad() {
        val available = mutableStateOf(emptyList<CalendarAccount>())
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                val current = available.value
                QuickCreateContent(
                    preselectedDate = null,
                    initialDraftText = "Call tmr #work",
                    calendars = current,
                    parseInput = { input, _ ->
                        parser.parse(input, ParseContext(
                            clock = clock,
                            zoneId = berlin,
                            availableCalendars = current.map { CalendarTarget(it.id, it.name, it.colorArgb) },
                        ))
                    },
                    onSave = {},
                    onOpenInForm = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Save quick event").assertIsNotEnabled()
        composeRule.runOnIdle { available.value = calendars }
        composeRule.onNodeWithText("#Work").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled()
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class)
    fun quickCreateContent_keepsTheWordTheKeyboardIsComposing() {
        var draft = "Call "
        var connection: InputConnection? = null
        val keyboard = PlatformTextInputInterceptor { request, _ ->
            connection = request.createInputConnection(EditorInfo())
            awaitCancellation()
        }

        composeRule.setContent {
            InterceptPlatformTextInput(keyboard) {
                FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                    QuickCreateContent(
                        preselectedDate = LocalDate.of(2026, 12, 3),
                        initialDraftText = draft,
                        onDraftChange = { draft = it },
                        parseInput = { input, pre ->
                            parser.parse(input, ParseContext(clock = clock, zoneId = berlin, preselectedDate = pre))
                        },
                        onSave = {},
                        onOpenInForm = {},
                    )
                }
            }
        }

        val input = composeRule.onNodeWithContentDescription("Quick event plaintext input")
        composeRule.runOnIdle { assertTrue(requireNotNull(connection).setComposingText("tom", 1)) }
        input.assertTextEquals("Call tom")
        composeRule.runOnIdle { assertTrue(requireNotNull(connection).setComposingText("tomorrow", 1)) }
        input.assertTextEquals("Call tomorrow")
        composeRule.runOnIdle { assertTrue(requireNotNull(connection).commitText("tomorrow", 1)) }
        input.assertTextEquals("Call tomorrow")
        assertEquals("Call tomorrow", draft)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h568dp-xxhdpi", fontScale = 1.5f)
    fun eventEditorContent_smallScreenLargeFont_validatesAndSavesNewEvent() {
        var savedTitle: String? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.NewEvent(initialDate = LocalDate.of(2026, 12, 15)),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { savedTitle = it.title },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        // Empty title shows validation error without needing to scroll
        composeRule.onNodeWithContentDescription("Save event").performClick()
        composeRule.onNodeWithText("Title is required").assertIsDisplayed()

        composeRule.onNodeWithText("Title").performTextInput("Dentist Appointment")
        composeRule.onNodeWithContentDescription("Save event").performClick()

        assertEquals("Dentist Appointment", savedTitle)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h600dp-xxhdpi")
    fun eventEditor_collapsesTimezoneAndKeepsCustomRemindersSelected() {
        val parsed = parser.parse("Call tomorrow at 16 !17m", ParseContext(clock = clock, zoneId = berlin))
        val event = parsed.toCalendarEvent(fallbackCalendarId = "cal-1")
        val date = requireNotNull(parsed.startDate)
        val occurrence = RecurrenceEngine.expandEvents(listOf(event), date, date, ZoneId.of("UTC")).single()
        var saved: CalendarEvent? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.EditOccurrence(occurrence),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { saved = it },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithText("Edit Event").assertIsDisplayed()
        composeRule.onNodeWithText("Notes").assertDoesNotExist()
        val fields = composeRule.onNodeWithTag("event_editor_fields")
        fields.performScrollToNode(hasText("Another timezone"))
        composeRule.onNodeWithText("Asia/Tokyo").assertDoesNotExist()
        composeRule.onNodeWithText("Another timezone").performClick()
        fields.performScrollToNode(hasText("Asia/Tokyo"))
        composeRule.onNodeWithText("Asia/Tokyo").assertIsDisplayed()
        fields.performScrollToNode(hasText("Another timezone"))
        composeRule.onNodeWithText("Another timezone").performClick()
        composeRule.onNodeWithText("Asia/Tokyo").assertDoesNotExist()

        fields.performScrollToNode(hasText("Reminders"))
        composeRule.onNodeWithText("Reminders").performClick()
        fields.performScrollToNode(hasText("17m"))
        composeRule.onNodeWithText("17m").assertIsSelected().performClick()
        composeRule.onNodeWithText("17m").assertIsNotSelected().performClick()
        composeRule.onNodeWithText("17m").assertIsSelected()
        composeRule.onNodeWithText("5m").assertIsNotSelected().performClick()
        composeRule.onNodeWithContentDescription("Save event").performClick()
        assertEquals(listOf(5, 17), saved?.reminders?.map { it.minutesBefore })
        assertEquals(event.startEpochMillis, saved?.startEpochMillis)
        assertEquals(event.endEpochMillis, saved?.endEpochMillis)
    }

    @Test
    fun eventEditor_preservesRelativeStartWhenOpeningQuickAddInForm() {
        val now = Instant.parse("2026-10-25T00:45:30Z")
        val parsed = parser.parse(
            "Call in 30m for 15m",
            ParseContext(clock = Clock.fixed(now, berlin), zoneId = berlin),
        )
        var saved: CalendarEvent? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.NewEvent(initialDate = requireNotNull(parsed.startDate), fromParse = parsed),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { saved = it },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Save event").performClick()
        assertEquals(now.plusSeconds(1800).toEpochMilli(), saved?.startEpochMillis)
        assertEquals(now.plusSeconds(2700).toEpochMilli(), saved?.endEpochMillis)
    }

    @Test
    fun quickCreateContent_preventsDuplicateSave_preservesDraft_andRespectsOverridePrecedence() {
        var saveCount = 0
        var lastSaved: ParseResult? = null
        val draft = androidx.compose.runtime.mutableStateOf("Standup 10:00")
        val targets = calendars.map { CalendarTarget(it.id, it.name, it.colorArgb) }

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = LocalDate.of(2026, 12, 10),
                    initialDraftText = draft.value,
                    calendars = calendars,
                    onDraftChange = { draft.value = it },
                    parseInput = { input, pre ->
                        parser.parse(
                            input,
                            ParseContext(
                                clock = clock,
                                zoneId = berlin,
                                locale = Locale.ENGLISH,
                                preselectedDate = pre,
                                availableCalendars = targets,
                                defaultCalendarId = "cal-1",
                            ),
                        )
                    },
                    onSave = {
                        saveCount++
                        lastSaved = it
                    },
                    onOpenInForm = {},
                )
            }
        }

        // Manual calendar chip selects Work when no #tag in text
        composeRule.onNodeWithText("#Work").performClick()
        // Rapid double click on Save -> only saves once!
        composeRule.onNodeWithContentDescription("Save quick event").performClick()
        composeRule.onNodeWithContentDescription("Save quick event").assertIsNotEnabled()
        assertEquals(1, saveCount)
        assertEquals("cal-2", lastSaved?.calendarId)

        // Typing explicit #personal overrides manual #Work selection
        composeRule.onNodeWithContentDescription("Quick event plaintext input")
            .performTextReplacement("Standup 10:00 #personal")
        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled().performClick()
        assertEquals(2, saveCount)
        assertEquals("cal-1", lastSaved?.calendarId)
    }

    @Test
    fun quickCreateContent_showsAPastDateNoticeWithoutBlockingSave() {
        var saved: ParseResult? = null
        val targets = calendars.map { CalendarTarget(it.id, it.name, it.colorArgb) }

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = LocalDate.of(2026, 12, 8),
                    parseInput = { input, pre ->
                        parser.parse(
                            input,
                            ParseContext(
                                clock = clock,
                                zoneId = berlin,
                                locale = Locale.ENGLISH,
                                preselectedDate = pre,
                                availableCalendars = targets,
                                defaultCalendarId = "cal-1",
                            ),
                        )
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Quick event plaintext input").performTextInput("Trip 1.12")
        composeRule.onNodeWithText("1 Dec has already passed this year, so the date is 1 Dec 2027").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled().performClick()
        assertEquals(LocalDate.of(2027, 12, 1), saved?.startDate)
    }

    @Test
    fun quickCreateContent_previewsANoteAndTheFormOpensWithIt() {
        var saved: ParseResult? = null
        val targets = calendars.map { CalendarTarget(it.id, it.name, it.colorArgb) }

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = LocalDate.of(2026, 12, 8),
                    parseInput = { input, pre ->
                        parser.parse(
                            input,
                            ParseContext(
                                clock = clock,
                                zoneId = berlin,
                                locale = Locale.ENGLISH,
                                preselectedDate = pre,
                                availableCalendars = targets,
                                defaultCalendarId = "cal-1",
                            ),
                        )
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Quick event plaintext input").performTextInput("Meeting tmr 14:00 // bring laptop")
        composeRule.onNodeWithText("Note: bring laptop").assertIsDisplayed()
        composeRule.onNodeWithText("Meeting").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled().performClick()
        assertEquals("bring laptop", saved?.note)
        assertEquals("Meeting", saved?.title)
    }

    @Test
    fun eventEditor_opensWithTheNoteFromQuickAdd() {
        val parsed = parser.parse("Call tmr 10:00 // bring laptop", ParseContext(clock = clock, zoneId = berlin))
        var saved: CalendarEvent? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.NewEvent(initialDate = requireNotNull(parsed.startDate), fromParse = parsed),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { saved = it },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Save event").performClick()
        assertEquals("bring laptop", saved?.description)
        assertEquals("Call", saved?.title)
    }

    @Test
    fun quickCreateContent_helpNeverOverwritesTypedText() {
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = null,
                    parseInput = { input, pre ->
                        parser.parse(input, ParseContext(clock = clock, zoneId = berlin, preselectedDate = pre))
                    },
                    onSave = {},
                    onOpenInForm = {},
                )
            }
        }
        val input = composeRule.onNodeWithContentDescription("Quick event plaintext input")
        fun tapExample(example: String) =
            composeRule.onNodeWithText(example).performSemanticsAction(SemanticsActions.OnClick) { it() }

        composeRule.onNodeWithContentDescription("Toggle syntax help").performClick()
        composeRule.onNodeWithText("Supported syntax (tap an example)").assertIsDisplayed()

        // An empty draft takes the example.
        tapExample("Call in 30m")
        input.assertTextContains("Call in 30m")
        // So does another example: the user is browsing.
        tapExample("Gym mon wed fri 18:00")
        input.assertTextContains("Gym mon wed fri 18:00")

        // Typed text is left alone and the header says why.
        // Not one of the examples: that would count as browsing them.
        input.performTextReplacement("Doctor visit tmr 15:00")
        // The preview card now pushes the panel below the fold on this short screen.
        composeRule.onNodeWithText("Supported syntax (clear the text to try an example)").assertExists()
        tapExample("Standup daily 09:30 for 15m #work")
        input.assertTextContains("Doctor visit tmr 15:00")
    }

    @Test
    fun quickAddSuggestions_offerTheNextDaysAndRecentPlaces() {
        val today = LocalDate.of(2026, 12, 30)
        val suggestions = quickAddSuggestions(today, listOf("Home", "Room 204", "Cafe #1", "", "Zoom", "Fifth"))

        assertEquals(
            listOf(
                "Today" to "today",
                "Tomorrow" to "tmr",
                "Fri 1" to "01.01",
                "Sat 2" to "02.01",
                "Sun 3" to "03.01",
                "Mon 4" to "04.01",
                "Tue 5" to "05.01",
                "Home" to "@Home",
                "Room 204" to "@\"Room 204\"",
                "Cafe #1" to "@\"Cafe #1\"",
                "Zoom" to "@Zoom",
            ),
            suggestions.map { it.label to it.insert },
        )

        // Each inserted day parses back to the day it names, also across New Year.
        val thatDay = Clock.fixed(today.atTime(9, 0).atZone(berlin).toInstant(), berlin)
        for (daysAhead in 0..6) {
            val insert = suggestions[daysAhead].insert
            assertEquals(insert, today.plusDays(daysAhead.toLong()), parser.parse("Call $insert", ParseContext(clock = thatDay, zoneId = berlin)).startDate)
        }
    }

    @Test
    fun quickAddSuggestions_preservePunctuationInRecentPlaces() {
        val suggestions = quickAddSuggestions(LocalDate.of(2026, 12, 2), listOf("Dock?", "Room 3", "Room “West”"))
        val locations = suggestions.drop(7)

        assertEquals(listOf("Dock?", "Room 3"), locations.map { it.label })
        assertEquals(listOf("Dock?", "Room 3"), locations.map {
            parser.parse("Call tmr ${it.insert}", ParseContext(clock = clock, zoneId = berlin)).location
        })
    }

    @Test
    fun quickCreateContent_insertChipsAddTextAtTheCaret() {
        var saved: ParseResult? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = null,
                    suggestions = listOf(QuickSuggestion("Tomorrow", "tmr"), QuickSuggestion("Room 204", "@\"Room 204\"")),
                    parseInput = { input, pre ->
                        parser.parse(input, ParseContext(clock = clock, zoneId = berlin, preselectedDate = pre))
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }
        val input = composeRule.onNodeWithContentDescription("Quick event plaintext input")

        input.performTextInput("Dentist ")
        composeRule.onNodeWithText("Tomorrow").performClick()
        input.assertTextContains("Dentist tmr ")
        composeRule.onNodeWithText("Room 204").performClick()
        input.assertTextContains("Dentist tmr @\"Room 204\" ")

        composeRule.onNodeWithContentDescription("Save quick event").assertIsEnabled().performClick()
        assertEquals("Dentist", saved?.title)
        assertEquals("Room 204", saved?.location)
        assertEquals(LocalDate.of(2026, 12, 3), saved?.startDate)
    }

    @Test
    fun quickCreateContent_insertChipsRespectStartOfDraftAndKeepNotesIntact() {
        var saved: ParseResult? = null
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = null,
                    suggestions = listOf(QuickSuggestion("Tomorrow", "tmr"), QuickSuggestion("Home", "@Home")),
                    parseInput = { input, pre ->
                        parser.parse(input, ParseContext(clock = clock, zoneId = berlin, preselectedDate = pre))
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }
        val input = composeRule.onNodeWithContentDescription("Quick event plaintext input")

        input.performTextInput("Dentist // bring notes")
        composeRule.onNodeWithText("Home").performClick()
        input.assertTextContains("Dentist @Home // bring notes")

        input.performSemanticsAction(SemanticsActions.SetSelection) { it(0, 0, false) }
        composeRule.onNodeWithText("Tomorrow").performClick()
        input.assertTextContains("tmr Dentist @Home // bring notes")

        composeRule.onNodeWithContentDescription("Save quick event").performClick()
        assertEquals("Home", saved?.location)
        assertEquals("bring notes", saved?.note)
    }

    @Test
    fun quickCreateContent_labelsTheDefaultDurationItApplied() {
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = LocalDate.of(2026, 12, 8),
                    parseInput = { input, pre ->
                        parser.parse(input, ParseContext(clock = clock, zoneId = berlin, preselectedDate = pre))
                    },
                    onSave = {},
                    onOpenInForm = {},
                )
            }
        }
        composeRule.onNodeWithContentDescription("Quick event plaintext input").performTextInput("Call at 16")
        composeRule.onNodeWithText("16:00–17:00 (default 60m)").assertIsDisplayed()
    }

    @Test
    fun highlightedTokens_coloursEachRecognisedTokenInPlace() {
        val input = "Meeting tmr at 10@discord!5m"
        val result = parser.parse(input, ParseContext(clock = clock, zoneId = berlin))

        val annotated = highlightedTokens(input, result.spans, Color.Black)
        assertEquals(input, annotated.text)
        assertEquals(
            listOf("tmr", "at 10", "@discord", "!5m"),
            annotated.spanStyles.map { input.substring(it.start, it.end) },
        )
        assertTrue(annotated.spanStyles.all { it.item.color != Color.Unspecified && it.item.color != Color.Black })

        val transformation = tokenHighlight(annotated)
        assertEquals(annotated, transformation.filter(AnnotatedString(input)).text)
        val nextEdit = AnnotatedString("$input // notes")
        assertEquals(nextEdit, transformation.filter(nextEdit).text)
    }

    @Test
    fun quickCreateContent_appliesCalendarDefaultDurationOnManualSwitch() {
        val customCals = listOf(
            CalendarAccount(id = "cal-1", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true, defaultDurationMinutes = 60),
            CalendarAccount(id = "cal-2", name = "Work", colorArgb = 0xFF9ECE6A, defaultDurationMinutes = 30),
        )
        val targets = customCals.map { CalendarTarget(it.id, it.name, it.colorArgb, it.defaultDurationMinutes) }
        var saved: ParseResult? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                QuickCreateContent(
                    preselectedDate = LocalDate.of(2026, 12, 8),
                    calendars = customCals,
                    parseInput = { input, pre ->
                        parser.parse(
                            input,
                            ParseContext(
                                clock = clock,
                                zoneId = berlin,
                                preselectedDate = pre,
                                availableCalendars = targets,
                                defaultCalendarId = "cal-1",
                                defaultDurationMinutes = 60,
                            ),
                        )
                    },
                    onSave = { saved = it },
                    onOpenInForm = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("Quick event plaintext input").performTextInput("Call at 16")
        composeRule.onNodeWithText("16:00–17:00 (default 60m)").assertIsDisplayed()

        // Selecting #Work updates preview and saved duration to Work's 30m default.
        composeRule.onNodeWithText("#Work").performClick()
        composeRule.onNodeWithText("16:00–16:30 (default 30m)").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Save quick event").performClick()
        assertEquals("cal-2", saved?.calendarId)
        assertEquals(30, saved?.durationMinutes)
    }

    @Test
    fun eventEditorContent_usesCalendarDefaultDurationAndUpdatesWhenSwitchingUntouchedCalendar() {
        val customCals = listOf(
            CalendarAccount(id = "cal-1", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true, defaultDurationMinutes = 45),
            CalendarAccount(id = "cal-2", name = "Work", colorArgb = 0xFF9ECE6A, defaultDurationMinutes = 90),
        )
        var saved: CalendarEvent? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.NewEvent(initialDate = LocalDate.of(2026, 12, 15)),
                    calendars = customCals,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { saved = it },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        // Starts with Personal's 45m default (09:00 -> 09:45)
        composeRule.onNodeWithText("09:45").assertIsDisplayed()

        // Switching to Work updates end time to 90m (09:00 -> 10:30)
        val fields = composeRule.onNodeWithTag("event_editor_fields")
        fields.performScrollToNode(hasText("Work"))
        composeRule.onNodeWithText("Work").performClick()
        fields.performScrollToNode(hasText("10:30"))
        composeRule.onNodeWithText("10:30").assertIsDisplayed()

        // Picking a quick duration preset protects it from subsequent calendar switches
        composeRule.onNodeWithText("30m").performClick()
        fields.performScrollToNode(hasText("09:30"))
        composeRule.onNodeWithText("09:30").assertIsDisplayed()
        fields.performScrollToNode(hasText("Personal"))
        composeRule.onNodeWithText("Personal").performClick()
        fields.performScrollToNode(hasText("09:30"))
        composeRule.onNodeWithText("09:30").assertIsDisplayed()

        fields.performScrollToNode(hasText("Title"))
        composeRule.onNodeWithText("Title").performTextInput("Design Review")
        composeRule.onNodeWithContentDescription("Save event").performClick()

        assertEquals("cal-1", saved?.calendarId)
        assertEquals(30, saved?.durationMinutes)
    }

    @Test
    fun eventEditor_confirmsDeleteAndDiscardAndSupportsRecentLocations() {
        val parsed = parser.parse("Standup tomorrow at 10", ParseContext(clock = clock, zoneId = berlin))
        val event = parsed.toCalendarEvent(fallbackCalendarId = "cal-1")
        val date = requireNotNull(parsed.startDate)
        val occurrence = RecurrenceEngine.expandEvents(listOf(event), date, date, berlin).single()
        var deletedId: String? = null
        var dismissed = false
        var saved: CalendarEvent? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.EditOccurrence(occurrence),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    recentLocations = listOf("Room 204", "Cafe"),
                    onDismiss = { dismissed = true },
                    onSaveSeries = { saved = it },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteSeries = { deletedId = it },
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        // Delete prompts for confirmation first
        composeRule.onNodeWithContentDescription("Delete event").performClick()
        composeRule.onNodeWithText("Delete event?").assertIsDisplayed()
        composeRule.onNode(hasText("Cancel") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(null, deletedId)

        // Picking a recent location marks the form dirty and prompts before discarding
        val fields = composeRule.onNodeWithTag("event_editor_fields")
        fields.performScrollToNode(hasText("Room 204"))
        composeRule.onNodeWithText("Room 204").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep editing").performClick()
        assertEquals(false, dismissed)

        // Saving persists the chosen recent location
        composeRule.onNodeWithContentDescription("Save event").performClick()
        assertEquals("Room 204", saved?.location)
    }

    @Test
    fun eventEditor_saveButtonDisabledWhenEditingUnchangedEvent_andEnabledOnEdit() {
        val parsed = parser.parse("Standup daily at 10:00", ParseContext(clock = clock, zoneId = berlin))
        val event = parsed.toCalendarEvent(fallbackCalendarId = "cal-1")
        val targetDate = LocalDate.of(2026, 12, 12)
        val occurrence = RecurrenceEngine.expandEvents(listOf(event), targetDate, targetDate, berlin).single()
        var saveSeriesCount = 0
        var modifySingleCount = 0

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.EditOccurrence(occurrence),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { saveSeriesCount++ },
                    onModifySingleOccurrence = { _, _, _, _, _, _, _, _, _, _, _ -> modifySingleCount++ },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Save event").assertIsNotEnabled()
        composeRule.onNodeWithTag("editor_title_input").performTextReplacement("Standup Edited")
        composeRule.onNodeWithContentDescription("Save event").assertIsEnabled()
        assertEquals(0, saveSeriesCount)
        assertEquals(0, modifySingleCount)
    }

    @Test
    fun eventEditor_editRecurringEventAfterPickerAndPressSave_showsRecurringChoiceWithoutCrash() {
        val parsed = parser.parse("Standup daily at 10:00", ParseContext(clock = clock, zoneId = berlin))
        val event = parsed.toCalendarEvent(fallbackCalendarId = "cal-1")
        val targetDate = LocalDate.of(2026, 12, 12)
        val occurrence = RecurrenceEngine.expandEvents(listOf(event), targetDate, targetDate, berlin).single()
        var savedSeries: CalendarEvent? = null
        var modifiedTitle: String? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                EventEditorContent(
                    target = EditorTarget.EditOccurrence(occurrence),
                    calendars = calendars,
                    defaultReminderMinutes = 15,
                    onDismiss = {},
                    onSaveSeries = { savedSeries = it },
                    onModifySingleOccurrence = { _, _, t, _, _, _, _, _, _, _, _ -> modifiedTitle = t },
                    onDeleteSeries = {},
                    onCancelSingleOccurrence = { _, _ -> },
                )
            }
        }

        // Open time picker, confirm, edit title, then press Save -> must not crash with ClassCastException
        composeRule.onNodeWithContentDescription("Start time").performClick()
        composeRule.onNodeWithText("OK").performClick()
        composeRule.onNodeWithTag("editor_title_input").performTextReplacement("Updated Standup")
        composeRule.onNodeWithContentDescription("Save event").performClick()
        composeRule.onNodeWithText("Edit recurring event").assertIsDisplayed()
        composeRule.onNodeWithText("This occurrence").performClick()
        assertEquals("Updated Standup", modifiedTitle)

        // Press Save again and choose Entire series
        composeRule.onNodeWithContentDescription("Save event").performClick()
        composeRule.onNodeWithText("Entire series").performClick()
        assertEquals("Updated Standup", savedSeries?.title)
    }
}
