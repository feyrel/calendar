package org.feyrel.calendar

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.data.prefs.AppIconBackground
import org.feyrel.calendar.data.prefs.AppIconColor
import org.feyrel.calendar.data.prefs.AppIconConfig
import org.feyrel.calendar.data.prefs.AppIconStyle
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.ui.settings.SettingsPage
import org.feyrel.calendar.ui.settings.SettingsSheet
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
class AppIconAppearanceTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @Test
    fun appSettingsStorePersistsAndMigratesAppIcon() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = AppSettingsStore(context)
        assertEquals(AppIconConfig.Default, store.settings.value.appIcon)

        val custom = AppIconConfig(AppIconStyle.DOTS, AppIconBackground.BLACK, AppIconColor.VIOLET)
        store.setAppIcon(custom)
        assertEquals(custom, store.settings.value.appIcon)

        val reloaded = AppSettingsStore(context)
        assertEquals(custom, reloaded.settings.value.appIcon)

        // Legacy preset names still deserialize cleanly.
        assertEquals(
            AppIconConfig(AppIconStyle.DOTS, AppIconBackground.CHARCOAL, AppIconColor.LIME),
            AppIconConfig.deserialize("CLASSIC_DOTS"),
        )
        assertEquals(0xFF0B1E22L, AppIconConfig.Default.backgroundArgb)
        assertEquals(0xFFA7EDD6L, AppIconConfig.Default.foregroundArgb)
        assertEquals(0xFFA7EDD6L, AppIconConfig.Default.copy(style = AppIconStyle.DOTS).foregroundArgb)
        assertEquals(182, AppIconConfig.all.map { it.aliasClassName }.distinct().size)
        for (icon in AppIconConfig.all) {
            assertEquals(icon, AppIconConfig.deserialize(icon.serialize()))
            val alias = ComponentName(context.packageName, icon.aliasClassName)
            val info = context.packageManager.getActivityInfo(alias, PackageManager.MATCH_DISABLED_COMPONENTS)
            assertTrue(icon.aliasClassName, info.icon != 0)
        }

        // Nearest-color matching maps arbitrary custom hex colors across the full spectrum.
        assertEquals(AppIconColor.GREEN, AppIconColor.closestTo(0xFF22C55EL, AppIconBackground.CHARCOAL))
        assertEquals(AppIconColor.PINK, AppIconColor.closestTo(0xFFEC4899L, AppIconBackground.CHARCOAL))
        assertEquals(AppIconColor.ORANGE, AppIconColor.closestTo(0xFFF97316L, AppIconBackground.CHARCOAL))
        assertEquals(AppIconColor.MONO, AppIconColor.closestTo(0xFFFFFFFFL, AppIconBackground.CHARCOAL))

        // Nearest-background matching maps custom background hex colors.
        assertEquals(AppIconBackground.BLACK, AppIconBackground.closestTo(0xFF000000L))
        assertEquals(AppIconBackground.LIGHT, AppIconBackground.closestTo(0xFFFFFFFFL))
        assertEquals(AppIconBackground.FOREST, AppIconBackground.closestTo(0xFF102818L))
        assertEquals(AppIconBackground.SLATE, AppIconBackground.closestTo(0xFF101C30L))
        assertEquals(AppIconBackground.BURGUNDY, AppIconBackground.closestTo(0xFF2A1220L))
    }

    @Test
    fun appIconManagerTogglesLauncherAliases() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val pm = context.packageManager

        val dotsBlueBlack = AppIconConfig(AppIconStyle.DOTS, AppIconBackground.BLACK, AppIconColor.BLUE)
        AppIconManager.apply(context, dotsBlueBlack)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pm.getComponentEnabledSetting(ComponentName(context.packageName, dotsBlueBlack.aliasClassName)),
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(ComponentName(context.packageName, AppIconConfig.Default.aliasClassName)),
        )

        val scheduleOrangeLight = AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.LIGHT, AppIconColor.ORANGE)
        AppIconManager.apply(context, scheduleOrangeLight)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pm.getComponentEnabledSetting(ComponentName(context.packageName, scheduleOrangeLight.aliasClassName)),
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(ComponentName(context.packageName, dotsBlueBlack.aliasClassName)),
        )
    }

    @Test
    fun appearanceSettingsAllowsSwitchingStylePresetsAndCustomColors() {
        val state = mutableStateOf(AppSettings())
        composeRule.setContent {
            val settings = state.value
            FeyrelCalendarTheme(preference = settings.theme) {
                SettingsSheet(
                    page = SettingsPage.APPEARANCE,
                    settings = settings,
                    syncStatusSummary = "Not configured",
                    onOpenPage = {},
                    onDismiss = {},
                    onSetTheme = {},
                    onSetAccentColor = {},
                    onSetBackgroundColor = {},
                    onSetFontSize = {},
                    onResetThemeColors = {
                        state.value = state.value.copy(accentColorArgb = null)
                    },
                    onSetAppIcon = { state.value = state.value.copy(appIcon = it) },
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

        // At 360 dp the custom picker should fit beside the presets without scrolling sideways.
        fun assertSingleRow(preset: String, custom: String) {
            val first = composeRule.onNodeWithContentDescription(preset).performScrollTo()
            val picker = composeRule.onNodeWithContentDescription(custom).assertIsDisplayed()
            assertEquals(first.getUnclippedBoundsInRoot().top, picker.getUnclippedBoundsInRoot().top)
        }
        assertSingleRow("Accent Sky", "Custom accent color")
        assertSingleRow("Icon Coral", "Custom icon color")

        val themeReset = composeRule.onNodeWithText("Reset theme colors to defaults")
        themeReset.performScrollTo().assertIsNotEnabled()
        composeRule.runOnIdle { state.value = state.value.copy(accentColorArgb = 0xFF123456L) }
        themeReset.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        themeReset.assertIsNotEnabled()

        val iconReset = composeRule.onNodeWithText("Reset app icon colors to defaults")
        iconReset.assertIsNotEnabled()

        // Apply button starts disabled until the user edits the draft icon.
        composeRule.onNodeWithText("Apply").performScrollTo().assertIsNotEnabled()

        // Style options are labeled Lines and Dots; tapping updates draft without applying yet.
        composeRule.onNodeWithText("Lines").performScrollTo().assertIsSelected()
        composeRule.onNodeWithText("Dots").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(AppIconConfig.Default, state.value.appIcon) }
        composeRule.onNodeWithText("Dots").assertIsSelected()
        iconReset.assertIsNotEnabled()
        composeRule.onNodeWithText("Apply").performScrollTo().assertIsEnabled()

        // All quick presets fit on a single line at this width.
        val firstPresetBounds = composeRule.onNodeWithContentDescription("App icon Feyrel, selected")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        val lastPresetBounds = composeRule.onNodeWithContentDescription("App icon Light")
            .getUnclippedBoundsInRoot()
        assertEquals(firstPresetBounds.top, lastPresetBounds.top)

        val symbol = composeRule.onNodeWithText("Symbol color").getUnclippedBoundsInRoot()
        val background = composeRule.onNodeWithText("Background").getUnclippedBoundsInRoot()
        assertTrue(symbol.bottom <= background.top)

        // Pick a quick preset, then customize background & symbol color — still staged in draft.
        composeRule.onNodeWithContentDescription("App icon Sky Dark")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Icon background Pure Black")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithContentDescription("Icon Coral")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle { assertEquals(AppIconConfig.Default, state.value.appIcon) }

        composeRule.onNodeWithContentDescription("Custom icon background color")
            .performScrollTo()
            .assertExists()
        composeRule.onNodeWithContentDescription("Custom icon color")
            .performScrollTo()
            .assertExists()

        // Tapping Apply commits the draft icon and disables Apply again.
        composeRule.onNodeWithText("Apply")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(
                AppIconConfig(AppIconStyle.DOTS, AppIconBackground.BLACK, AppIconColor.CORAL),
                state.value.appIcon,
            )
        }
        composeRule.onNodeWithText("Apply").assertIsNotEnabled()

        // Reset only the colors, keeping Dots in the preview and after Apply.
        iconReset.performScrollTo().assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        iconReset.assertIsNotEnabled()
        composeRule.onNodeWithText("Dots").assertIsSelected()
        composeRule.onNodeWithText("Apply")
            .performScrollTo()
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.runOnIdle {
            assertEquals(AppIconConfig.Default.copy(style = AppIconStyle.DOTS), state.value.appIcon)
        }
    }
}
