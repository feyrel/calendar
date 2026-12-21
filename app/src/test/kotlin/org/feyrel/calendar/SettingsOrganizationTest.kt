package org.feyrel.calendar

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.height
import org.feyrel.calendar.data.prefs.AppFontSize
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimeFormatPreference
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.reminders.ReminderDeliveryStatus
import org.feyrel.calendar.ui.icsExportFileName
import org.feyrel.calendar.ui.settings.SettingsPage
import org.feyrel.calendar.ui.settings.SettingsSheet
import org.feyrel.calendar.ui.settings.SyncSettingsContent
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.theme.buildUnifiedColorScheme
import org.feyrel.calendar.ui.theme.usesDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class SettingsOrganizationTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun settingsSheetOpensCategoriesInExpandedSubpages() {
        val state = mutableStateOf(AppSettings(darkBackgroundColorArgb = 0xFF000000L))
        val calendarsState = mutableStateOf(
            listOf(
                CalendarAccount(id = "cal-1", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true),
            )
        )
        val page = mutableStateOf(SettingsPage.HOME)
        var renderedBackground = Color.Unspecified

        composeRule.setContent {
            val settings = state.value
            FeyrelCalendarTheme(
                preference = settings.theme,
                backgroundColorArgb = settings.backgroundColorArgb(settings.theme.usesDarkTheme()),
                fontSize = settings.fontSize,
            ) {
                renderedBackground = MaterialTheme.colorScheme.background
                SettingsSheet(
                    page = page.value,
                    settings = settings,
                    syncStatusSummary = "Not configured",
                    onOpenPage = { page.value = it },
                    onDismiss = {},
                    onSetTheme = { state.value = state.value.copy(theme = it) },
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = { state.value = state.value.copy(fontSize = it) },
                    onResetThemeColors = {},
                    onSetWeekStart = { state.value = state.value.copy(weekStartDay = it) },
                    onSetTimeFormat = { state.value = state.value.copy(timeFormat = it) },
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                    calendars = calendarsState.value,
                    calendarEventCounts = mapOf("cal-1" to 2),
                    onUpdateCalendar = { updated ->
                        calendarsState.value = calendarsState.value.map { if (it.id == updated.id) updated else it }
                    },
                ) {
                    SyncSettingsContent(
                        syncState = null,
                        conflicts = emptyList(),
                        isSyncing = false,
                        onStartDropboxSignIn = { null },
                        onStartNextcloudSignIn = { _, _, _ -> },
                        onCancelNextcloudSignIn = {},
                        onConnectWebDav = {},
                        onCompletePassphrase = {},
                        onBackToStorageSelection = {},
                        onSyncNow = {},
                        onDisconnect = {},
                        onResolveKeepLocal = {},
                        onResolveKeepRemote = {},
                        onResolveKeepBoth = {},
                    )
                }
            }
        }

        fun openCategory(title: String) {
            composeRule.onNodeWithText(title).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        }

        fun goBackHome() {
            composeRule.onNodeWithContentDescription("Back to Settings")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.runOnIdle { assertEquals(SettingsPage.HOME, page.value) }
        }

        // Home opens tall enough to display all categories without cutting them off.
        listOf("Appearance", "Calendar", "Notifications", "Synchronization", "Data & Privacy", "About").forEach {
            composeRule.onNodeWithText(it).assertIsDisplayed()
        }
        composeRule.onNodeWithText("Week starts on").assertDoesNotExist()

        // Opening a category navigates to its dedicated sub-page.
        openCategory("Calendar")
        composeRule.runOnIdle { assertEquals(SettingsPage.CALENDAR, page.value) }
        composeRule.onNodeWithText("Week starts on").assertExists()
        composeRule.onNodeWithText("Appearance").assertDoesNotExist()
        composeRule.onNodeWithText("Sunday").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(DayOfWeek.SUNDAY, state.value.weekStartDay) }
        composeRule.onNodeWithText("Time format").assertExists()
        composeRule.onNodeWithText("12-hour").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(TimeFormatPreference.HOUR_12, state.value.timeFormat) }
        composeRule.onNodeWithText("12-hour").assertIsSelected()
        composeRule.onNodeWithText("24-hour").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(TimeFormatPreference.HOUR_24, state.value.timeFormat) }

        composeRule.onNodeWithContentDescription("Set default event duration for Personal")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Default duration 30m")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(30, calendarsState.value.single().defaultDurationMinutes) }
        goBackHome()
        composeRule.onNodeWithText("Week starts on").assertDoesNotExist()

        openCategory("Appearance")
        composeRule.onNodeWithText("UI Scale").assertExists()
        composeRule.onNodeWithText("Dark").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(Color.Black, renderedBackground) }
        val lightMode = composeRule.onNode(
            hasText("Light") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
        )
        lightMode.performSemanticsAction(SemanticsActions.OnClick)
        lightMode.assertIsSelected()
        composeRule.runOnIdle {
            assertEquals(buildUnifiedColorScheme(isDark = false).background, renderedBackground)
        }
        composeRule.onNodeWithText("Dark").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(Color.Black, renderedBackground) }
        composeRule.onNodeWithText("130%").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("130%").assertIsSelected()
        assertEquals(AppFontSize.LARGE, state.value.fontSize)
        goBackHome()

        openCategory("Notifications")
        composeRule.onNodeWithText("Delivery & reliability").assertExists()
        composeRule.onNodeWithText("Battery optimization").assertExists()
        composeRule.onNodeWithText("Hide details on lock screen").assertExists()
        goBackHome()

        openCategory("Data & Privacy")
        composeRule.onNodeWithText("Backup & Transfer").assertExists()
        composeRule.onNodeWithText("Back up").assertExists()
        composeRule.onNodeWithText("Restore").assertExists()
        composeRule.onNodeWithText("Import").assertExists()
        composeRule.onNodeWithText("Export all").assertExists()
        composeRule.onNodeWithText("Export by calendar").assertExists()
        composeRule.onNodeWithContentDescription("Export Personal as ICS").assertExists()
        goBackHome()

        openCategory("Synchronization")
        composeRule.onNodeWithText("Encrypted Sync").assertExists()
        goBackHome()

        openCategory("About")
        composeRule.onNodeWithText("Version ${BuildConfig.VERSION_NAME} · Build ${BuildConfig.VERSION_CODE}")
            .assertExists()
        val website = composeRule.onNodeWithText("Website")
        if (BuildConfig.PROJECT_WEBSITE_URL.isBlank()) website.assertDoesNotExist() else website.assertExists()
        listOf("GitHub", "Issue tracker", "Donate").forEach {
            composeRule.onNodeWithText(it).assertExists()
        }
        goBackHome()
    }

    @Test
    fun uiScalePropagatesIntoSettingsSheetAndDialogs() {
        val state = mutableStateOf(AppSettings())
        val showDialog = mutableStateOf(false)
        var outerFontScale = 0f
        var sheetFontScale = 0f
        var dialogTextFontScale = 0f
        var dialogButtonFontScale = 0f

        composeRule.setContent {
            val settings = state.value
            FeyrelCalendarTheme(
                preference = settings.theme,
                fontSize = settings.fontSize,
            ) {
                outerFontScale = LocalDensity.current.fontScale
                SettingsSheet(
                    page = SettingsPage.APPEARANCE,
                    settings = settings,
                    syncStatusSummary = "Not configured",
                    onOpenPage = {},
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = { state.value = state.value.copy(fontSize = it) },
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                    snackbarHost = {
                        sheetFontScale = LocalDensity.current.fontScale
                    },
                ) {}

                if (showDialog.value) {
                    AppAlertDialog(
                        onDismissRequest = { showDialog.value = false },
                        title = { Text("Scale check") },
                        text = {
                            dialogTextFontScale = LocalDensity.current.fontScale
                            Text("Body")
                        },
                        confirmButton = {
                            dialogButtonFontScale = LocalDensity.current.fontScale
                            Text("OK")
                        },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            assertEquals(1.0f, outerFontScale, 0.001f)
            assertEquals(outerFontScale, sheetFontScale, 0.001f)
        }

        composeRule.onNodeWithText("130%").performSemanticsAction(SemanticsActions.OnClick)
        showDialog.value = true
        composeRule.onNodeWithText("Scale check").assertIsDisplayed()

        composeRule.runOnIdle {
            assertEquals(1.3f, outerFontScale, 0.001f)
            assertEquals(1.3f, sheetFontScale, 0.001f)
            assertEquals(1.3f, dialogTextFontScale, 0.001f)
            assertEquals(1.3f, dialogButtonFontScale, 0.001f)
        }
    }

    @Test
    fun notificationSettingsDisplaysDeliveryStatuses() {
        val status = mutableStateOf(
            ReminderDeliveryStatus(
                notificationsEnabled = false,
                exactAlarmsAllowed = false,
                batteryUnrestricted = false,
            ),
        )
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = SettingsPage.NOTIFICATIONS,
                    settings = AppSettings(),
                    syncStatusSummary = "Not configured",
                    onOpenPage = {},
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                    deliveryStatusProvider = { status.value },
                ) {}
            }
        }

        composeRule.onNodeWithText("Delivery & reliability").assertExists()
        composeRule.onNodeWithText("Disabled").assertExists()
        composeRule.onNodeWithText("Restricted").assertExists()
        composeRule.onNodeWithText("Optimized").assertExists()
        composeRule.onNodeWithText("Hide details on lock screen").assertExists()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
    fun notificationsAndAboutWrapContentHeightCompactly() {
        val page = mutableStateOf(SettingsPage.APPEARANCE)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = page.value,
                    settings = AppSettings(),
                    syncStatusSummary = "Not configured",
                    onOpenPage = { page.value = it },
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                ) {}
            }
        }

        val expandedHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height

        composeRule.runOnIdle { page.value = SettingsPage.NOTIFICATIONS }
        val notificationsHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected Notifications sheet ($notificationsHeight) to be shorter than expanded height ($expandedHeight)",
            notificationsHeight < expandedHeight,
        )

        composeRule.runOnIdle { page.value = SettingsPage.ABOUT }
        val aboutHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected About sheet ($aboutHeight) to be shorter than expanded height ($expandedHeight)",
            aboutHeight < expandedHeight,
        )

        composeRule.runOnIdle { page.value = SettingsPage.DATA_PRIVACY }
        val dataPrivacyHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height
        assertTrue(
            "Expected Data & Privacy sheet ($dataPrivacyHeight) to be shorter than expanded height ($expandedHeight)",
            dataPrivacyHeight < expandedHeight,
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
    fun settingsHomeToSubpageTransitionAnimatesHeightWithoutTopBarJump() {
        val page = mutableStateOf(SettingsPage.HOME)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = page.value,
                    settings = AppSettings(),
                    syncStatusSummary = "Not configured",
                    onOpenPage = { page.value = it },
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                ) {}
            }
        }

        val homeTopBarHeight = composeRule.onNodeWithTag("settings_top_bar").getUnclippedBoundsInRoot().height
        val homeSheetHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height

        composeRule.mainClock.autoAdvance = false
        page.value = SettingsPage.APPEARANCE
        val sampledHeights = mutableListOf<Float>()
        repeat(20) {
            composeRule.mainClock.advanceTimeByFrame()
            sampledHeights += composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height.value
        }

        val appearanceTopBarHeight = composeRule.onNodeWithTag("settings_top_bar").getUnclippedBoundsInRoot().height
        composeRule.mainClock.autoAdvance = true
        val finalSheetHeight = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height

        assertEquals(
            "Top bar height should not jump between Settings home and subpages",
            homeTopBarHeight.value,
            appearanceTopBarHeight.value,
            0.5f,
        )
        assertTrue(
            "Expected Appearance ($finalSheetHeight) to be taller than Home ($homeSheetHeight)",
            finalSheetHeight > homeSheetHeight,
        )
        assertTrue(
            "Expected intermediate heights between ${homeSheetHeight.value} and ${finalSheetHeight.value}, got $sampledHeights",
            sampledHeights.any { it > homeSheetHeight.value + 5f && it < finalSheetHeight.value - 5f },
        )
    }

    @Test
    fun dataPrivacyExportsAllAndIndividualCalendarsSeparately() {
        val personal = CalendarAccount(id = "cal-personal", name = "Personal", colorArgb = 0xFF7AA2F7, isDefault = true)
        val work = CalendarAccount(id = "cal-work", name = "Work", colorArgb = 0xFF22C55E, isDefault = false)
        var exportAllCalls = 0
        val exportedCalendars = mutableListOf<CalendarAccount>()

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = SettingsPage.DATA_PRIVACY,
                    settings = AppSettings(),
                    syncStatusSummary = "Not configured",
                    onOpenPage = {},
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = { exportAllCalls++ },
                    onExportCalendarIcsConfirmed = { exportedCalendars += it },
                    onImportIcs = {},
                    onRestoreBackup = {},
                    calendars = listOf(personal, work),
                    calendarEventCounts = mapOf(work.id to 3),
                ) {}
            }
        }

        composeRule.onNodeWithText("Export all")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(1, exportAllCalls)
            assertTrue(exportedCalendars.isEmpty())
        }

        composeRule.onNodeWithContentDescription("Personal has no events to export")
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithText("Empty").assertExists()

        composeRule.onNodeWithContentDescription("Export Work as ICS")
            .performScrollTo()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(1, exportAllCalls)
            assertEquals(listOf(work), exportedCalendars)
        }

        assertEquals("feyrel-calendar-export.ics", icsExportFileName(null))
        assertEquals("feyrel-calendar-Work.ics", icsExportFileName("Work"))
        assertEquals("feyrel-calendar-My-Work-Q1.ics", icsExportFileName("  My / Work: Q1?  "))
        assertEquals("feyrel-calendar-Работа.ics", icsExportFileName("Работа"))
        assertEquals("feyrel-calendar-export.ics", icsExportFileName("///"))
    }

    @Test
    fun dataPrivacyDisablesAllIcsExportsWhenNoEventsExist() {
        val general = CalendarAccount(id = "cal-general", name = "General", colorArgb = 0xFF9CA3AF, isDefault = true)
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = SettingsPage.DATA_PRIVACY,
                    settings = AppSettings(),
                    syncStatusSummary = "Not configured",
                    onOpenPage = {},
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {},
                    onSetWeekStart = {},
                    onSetTimelineMode = {},
                    onSetDefaultReminder = {},
                    onSetHideLockScreen = {},
                    onExportEncryptedBackup = {},
                    onExportIcsConfirmed = {},
                    onExportCalendarIcsConfirmed = {},
                    onImportIcs = {},
                    onRestoreBackup = {},
                    calendars = listOf(general),
                    calendarEventCounts = emptyMap(),
                ) {}
            }
        }

        composeRule.onNodeWithText("Export all").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("General has no events to export")
            .performScrollTo()
            .assertIsNotEnabled()
    }
}
