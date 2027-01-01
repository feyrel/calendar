package org.feyrel.calendar

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.height
import org.feyrel.calendar.data.local.SyncStateRow
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.SyncSchedule
import org.feyrel.calendar.data.prefs.SyncScheduleMode
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.sync.PreparedSyncConnection
import org.feyrel.calendar.sync.SyncProviderKind
import org.feyrel.calendar.sync.SyncTarget
import org.feyrel.calendar.ui.SyncSetupStep
import org.feyrel.calendar.ui.SyncSetupUiState
import org.feyrel.calendar.ui.settings.SettingsPage
import org.feyrel.calendar.ui.settings.SettingsSheet
import org.feyrel.calendar.ui.settings.SyncSettingsContent
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
class SyncSettingsWalkthroughTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun step1_showsDropboxNextcloudWebDavWithoutLocalFolderAndHidesWebDavAdvanced() {
        var setupState by mutableStateOf(SyncSetupUiState())
        var connectedTarget by mutableStateOf<SyncTarget?>(null)
        // Legacy LOCAL_FOLDER row must degrade cleanly to disconnected Step 1.
        val legacyState = SyncStateRow(enabled = true, providerType = "LOCAL_FOLDER")

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SyncSettingsContent(
                        syncState = legacyState,
                        syncSetupState = setupState,
                        conflicts = emptyList(),
                        isSyncing = false,
                        onStartDropboxSignIn = { null },
                        onStartNextcloudSignIn = { _, _, _ -> },
                        onCancelNextcloudSignIn = {},
                        onConnectWebDav = { connectedTarget = it },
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

        // Only Dropbox, Nextcloud, WebDAV exist.
        composeRule.onNodeWithText("Dropbox").assertExists()
        composeRule.onNodeWithText("Nextcloud").assertExists()
        composeRule.onNodeWithText("WebDAV").assertExists()
        composeRule.onNodeWithText("Local folder").assertDoesNotExist()
        composeRule.onNodeWithText("How to get an App key").assertDoesNotExist()
        composeRule.onNodeWithText("Sign in with Dropbox").assertExists()

        // Nextcloud shows server address and waiting state.
        composeRule.onNodeWithText("Nextcloud").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Server address").assertExists()
        composeRule.onNodeWithText("Sign in with Nextcloud").assertExists()
        composeRule.runOnIdle {
            setupState = setupState.copy(waitingForNextcloudApproval = true)
        }
        composeRule.onNodeWithText("Waiting for approval in browser…").assertExists()
        composeRule.onNodeWithText("Cancel").assertExists()

        // WebDAV hides Remote folder until Advanced is expanded.
        composeRule.runOnIdle {
            setupState = SyncSetupUiState()
        }
        composeRule.onNodeWithText("WebDAV").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Remote folder").assertDoesNotExist()
        composeRule.onNodeWithText("Advanced").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Remote folder").assertExists()

        composeRule.onNodeWithText("Server URL").performScrollTo().performTextInput("dav.example.com")
        composeRule.onNodeWithText("Username").performScrollTo().performTextInput("alice")
        composeRule.onNodeWithText("Password").performScrollTo().performTextInput("secret")
        composeRule.onNodeWithText("Connect").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)

        composeRule.runOnIdle {
            assertTrue(connectedTarget is SyncTarget.WebDav)
        }
    }

    @Test
    fun step2_distinguishesNewVaultCreationFromExistingVaultUnlock() {
        var setupState by mutableStateOf(
            SyncSetupUiState(
                step = SyncSetupStep.EnterPassphrase(
                    PreparedSyncConnection(
                        providerKind = SyncProviderKind.DROPBOX,
                        displayLocation = "/Apps/Feyrel Calendar",
                        vaultExists = false,
                    ),
                ),
            ),
        )
        var submittedPassphrase by mutableStateOf<String?>(null)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SyncSettingsContent(
                        syncState = null,
                        syncSetupState = setupState,
                        conflicts = emptyList(),
                        isSyncing = false,
                        onStartDropboxSignIn = { null },
                        onStartNextcloudSignIn = { _, _, _ -> },
                        onCancelNextcloudSignIn = {},
                        onConnectWebDav = {},
                        onCompletePassphrase = { submittedPassphrase = it },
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

        // Creating a new vault requires confirmation.
        composeRule.onNodeWithText("Create encryption passphrase").assertExists()
        composeRule.onNodeWithText("Confirm passphrase").assertExists()
        composeRule.onNodeWithText("Create Vault & Sync").assertIsNotEnabled()

        composeRule.onNodeWithText("Encryption passphrase (8+ characters)").performScrollTo().performTextReplacement("correct-horse")
        composeRule.onNodeWithText("Confirm passphrase").performScrollTo().performTextInput("wrong-horse")
        composeRule.onNodeWithText("Passphrases do not match.").assertExists()
        composeRule.onNodeWithText("Create Vault & Sync").assertIsNotEnabled()

        // Existing vault shows Unlock UI without confirmation field.
        composeRule.runOnIdle {
            setupState = SyncSetupUiState(
                step = SyncSetupStep.EnterPassphrase(
                    PreparedSyncConnection(
                        providerKind = SyncProviderKind.NEXTCLOUD,
                        displayLocation = "cloud.example.com",
                        vaultExists = true,
                    ),
                ),
            )
        }
        composeRule.onNodeWithText("Unlock existing calendar").assertExists()
        composeRule.onNodeWithText("Confirm passphrase").assertDoesNotExist()
        composeRule.onNodeWithText("Encryption passphrase (8+ characters)").performScrollTo().performTextReplacement("correct-horse")
        composeRule.onNodeWithText("Unlock & Sync").performScrollTo().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.runOnIdle {
            assertEquals("correct-horse", submittedPassphrase)
        }
    }

    @Test
    fun connectedCard_hidesTechnicalDetailsUntilExpanded() {
        val connectedState = SyncStateRow(
            enabled = true,
            providerType = SyncProviderKind.DROPBOX.name,
            remotePath = "",
            vaultId = "vault-123",
            maxEpoch = 7L,
            lastSyncedAtUtc = 1_700_000_000_000L,
        )

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SyncSettingsContent(
                        syncState = connectedState,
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

        composeRule.onNodeWithText("Dropbox · /Apps/Feyrel Calendar").assertExists()
        composeRule.onNodeWithText("Vault: vault-123 · Epoch 7").assertDoesNotExist()
        composeRule.onNodeWithText("Technical details").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Vault: vault-123 · Epoch 7").assertExists()
    }

    @Test
    fun syncNowButton_showsLoadingStateAndIgnoresRepeatClicks() {
        val connectedState = SyncStateRow(
            enabled = true,
            providerType = SyncProviderKind.DROPBOX.name,
            remotePath = "",
            lastSyncedAtUtc = 1_700_000_000_000L,
        )
        var isSyncing by mutableStateOf(false)
        var clicks = 0

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SyncSettingsContent(
                        syncState = connectedState,
                        conflicts = emptyList(),
                        isSyncing = isSyncing,
                        onStartDropboxSignIn = { null },
                        onStartNextcloudSignIn = { _, _, _ -> },
                        onCancelNextcloudSignIn = {},
                        onConnectWebDav = {},
                        onCompletePassphrase = {},
                        onBackToStorageSelection = {},
                        onSyncNow = {
                            clicks++
                            isSyncing = true
                        },
                        onDisconnect = {},
                        onResolveKeepLocal = {},
                        onResolveKeepRemote = {},
                        onResolveKeepBoth = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Sync Now").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        val syncingButton = composeRule.onNode(hasText("Syncing…") and hasClickAction())
        syncingButton.assertExists()
        syncingButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(1, clicks)
        }
    }

    @Test
    fun connectedSyncSheet_wrapsCompactlyInsteadOfFillingScreen() {
        val connectedState = SyncStateRow(
            enabled = true,
            providerType = SyncProviderKind.DROPBOX.name,
            remotePath = "",
            lastSyncedAtUtc = 1_700_000_000_000L,
        )
        var showSnackbar by mutableStateOf(false)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = SettingsPage.SYNC,
                    syncOnly = true,
                    settings = AppSettings(),
                    syncStatusSummary = "Synced",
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
                    snackbarHost = {
                        if (showSnackbar) {
                            Spacer(modifier = Modifier.height(64.dp))
                        }
                    },
                ) {
                    SyncSettingsContent(
                        syncState = connectedState,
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

        val heightBefore = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height
        // On a 640dp screen, previously forced to ~530dp (90%); wrapping connected content should be well below 420dp.
        assertTrue("Expected compact sync sheet height (< 420dp), was $heightBefore", heightBefore.value < 420f)

        // Showing a transient snackbar must overlay without changing sheet height.
        composeRule.runOnIdle { showSnackbar = true }
        val heightDuring = composeRule.onNodeWithTag("settings_sheet_container").getUnclippedBoundsInRoot().height
        assertEquals(heightBefore.value, heightDuring.value, 0.5f)
    }

    @Test
    fun syncScheduleCard_supportsIntervalCustomDailyAndManualModes() {
        val connectedState = SyncStateRow(
            enabled = true,
            providerType = SyncProviderKind.DROPBOX.name,
            remotePath = "",
            lastSyncedAtUtc = 1_700_000_000_000L,
        )
        var schedule by mutableStateOf(SyncSchedule.Default)

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SyncSettingsContent(
                        syncState = connectedState,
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
                        syncSchedule = schedule,
                        onSyncScheduleChange = { schedule = it },
                        use24HourTime = true,
                    )
                }
            }
        }

        // Collapsed by default with current schedule badge.
        composeRule.onNodeWithText("Sync schedule").assertExists()
        composeRule.onNodeWithText("Every 15m").assertExists()
        composeRule.onNodeWithText("Sync schedule").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)

        // Select 1h preset.
        composeRule.onNodeWithText("1h").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(SyncScheduleMode.INTERVAL, schedule.mode)
            assertEquals(60, schedule.intervalMinutes)
        }
        composeRule.onNodeWithText("Every 1h").assertExists()

        // Enter custom 1 minute interval.
        composeRule.onNodeWithText("Custom").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Minutes (1–1440)").performScrollTo().performTextReplacement("1")
        composeRule.onNodeWithText("Apply").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(SyncScheduleMode.INTERVAL, schedule.mode)
            assertEquals(1, schedule.intervalMinutes)
        }
        composeRule.onNodeWithText("Every 1m").assertExists()
        composeRule.onNodeWithText(
            "Intervals under 15m may be delayed by Android battery optimization while the screen is off.",
        ).assertExists()

        // Switch to Daily mode.
        composeRule.onNodeWithText("Daily").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(SyncScheduleMode.DAILY, schedule.mode)
        }
        composeRule.onNodeWithText("Daily · 22:00").assertExists()
        composeRule.onNodeWithText("Sync time").assertExists()

        // Switch to Manual mode.
        composeRule.onNodeWithText("Manual").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(SyncScheduleMode.MANUAL, schedule.mode)
        }
        composeRule.onNodeWithText(
            "Manual sync only. Sign in with the same Dropbox account and passphrase on other devices.",
        ).assertExists()
    }
}
