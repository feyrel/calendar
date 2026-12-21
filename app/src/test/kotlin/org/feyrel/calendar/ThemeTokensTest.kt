package org.feyrel.calendar

import android.content.Context
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.data.prefs.AppFontSize
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.theme.NoIndication
import org.feyrel.calendar.ui.theme.LightBackgroundPresets
import org.feyrel.calendar.ui.theme.buildUnifiedColorScheme
import org.feyrel.calendar.ui.theme.contrastRatio
import org.feyrel.calendar.ui.theme.parseHexColorArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeTokensTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun theme_disablesPressHighlightIndicationAndMaterialRipple() {
        var rippleConfig: RippleConfiguration? = RippleConfiguration()
        var indication: Indication? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                rippleConfig = LocalRippleConfiguration.current
                indication = LocalIndication.current
            }
        }
        composeRule.waitForIdle()
        assertNull(rippleConfig)
        assertSame(NoIndication, indication)
    }

    @Test
    fun defaultSchemes_useFeyrelColorsAndReadableChipContainers() {
        val dark = buildUnifiedColorScheme(isDark = true)
        assertEquals(Color(0xFF0E1116), dark.background)
        val deepTeal = buildUnifiedColorScheme(isDark = true, backgroundColor = Color(0xFF0B1E22))
        assertEquals(dark.secondary, deepTeal.secondary)
        assertEquals(Color(0xFF2DD4BF), dark.primary)
        assertEquals(Color(0xFFA7EDD6), dark.secondary)
        assertEquals(dark.primaryContainer, dark.secondaryContainer)
        assertEquals(dark.onPrimaryContainer, dark.onSecondaryContainer)

        val light = buildUnifiedColorScheme(isDark = false)
        assertEquals(Color(0xFFF3F8F7), light.background)
        assertEquals(Color(0xFF0F766E), light.primary)
        assertEquals(Color(0xFF115E59), light.secondary)
        assertEquals(light.primaryContainer, light.secondaryContainer)
        assertEquals(light.onPrimaryContainer, light.onSecondaryContainer)

        for (scheme in listOf(dark, light)) {
            assertTrue(contrastRatio(scheme.primary, scheme.onPrimary) >= 4.5f)
            assertTrue(contrastRatio(scheme.secondaryContainer, scheme.onSecondaryContainer) >= 4.5f)
        }
        assertTrue(dark.background.red < 0.15f && dark.onBackground.red > 0.8f)
        assertTrue(light.background.red > 0.9f && light.onBackground.red < 0.15f)
    }

    @Test
    fun lowContrastCustomAccent_isAutomaticallyAdjustedForReadability() {
        // Dark blue accent on near-black background -> contrast ratio lifted >= 3.2
        val darkBg = Color(0xFF0E1116)
        val unreadableDarkAccent = Color(0xFF151922)
        val scheme = buildUnifiedColorScheme(isDark = true, accentColor = unreadableDarkAccent, backgroundColor = darkBg)
        assertTrue(contrastRatio(scheme.primary, scheme.background) >= 3.2f)
    }

    @Test
    fun pureBlack_keepsGridAndToolsDistinguishable() {
        val scheme = buildUnifiedColorScheme(isDark = true, backgroundColor = Color.Black)
        assertEquals(Color.Black, scheme.background)
        assertTrue(contrastRatio(scheme.outlineVariant, scheme.background) >= 1.8f)
        assertTrue(contrastRatio(scheme.outline, scheme.background) >= 3f)
        assertTrue(contrastRatio(scheme.onSurface, scheme.surfaceVariant) >= 4.5f)
    }

    @Test
    @Config(sdk = [34], qualifiers = "notnight")
    fun freshSettings_followPhoneLightThemeAndKeepExplicitChoices() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        val defaultTheme = store.settings.value.theme
        assertEquals(ThemePreference.SYSTEM, defaultTheme)
        var background = Color.Unspecified
        composeRule.setContent {
            FeyrelCalendarTheme(preference = defaultTheme) { background = MaterialTheme.colorScheme.background }
        }
        composeRule.runOnIdle { assertEquals(buildUnifiedColorScheme(isDark = false).background, background) }

        store.setTheme(ThemePreference.DARK)
        assertEquals(ThemePreference.DARK, AppSettingsStore(context).settings.value.theme)
    }

    @Test
    @Config(sdk = [34], qualifiers = "night")
    fun systemTheme_followsPhoneDarkTheme() {
        var background = Color.Unspecified
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.SYSTEM) { background = MaterialTheme.colorScheme.background }
        }
        composeRule.runOnIdle { assertEquals(buildUnifiedColorScheme(isDark = true).background, background) }
    }

    @Test
    fun legacyBlackBackground_staysWithDarkAfterSwitchingToLight() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("feyrel_calendar_settings", Context.MODE_PRIVATE).edit()
            .putLong("background_color_argb", 0xFF000000)
            .putString("theme", ThemePreference.LIGHT.name)
            .apply()

        val store = AppSettingsStore(context)
        assertNull(store.settings.value.backgroundColorArgb(darkTheme = false))
        store.setTheme(ThemePreference.DARK)
        assertEquals(0xFF000000L, store.settings.value.backgroundColorArgb(darkTheme = true))
        store.setTheme(ThemePreference.LIGHT)
        assertNull(AppSettingsStore(context).settings.value.backgroundColorArgb(darkTheme = false))
    }

    @Test
    fun lightBackgroundPresets_differFromWhite() {
        for (preset in LightBackgroundPresets.filter { it.name != "Pure White" }) {
            val minimum = if (preset.name == "Feyrel") 1.07f else 1.09f
            assertTrue(preset.name, contrastRatio(Color(preset.argb), Color.White) >= minimum)
        }
    }

    @Test
    fun appFontSize_scalesSystemTextWithoutChangingDp() {
        var density = Density(1f)
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, fontScale = 1.2f)) {
                FeyrelCalendarTheme(preference = ThemePreference.LIGHT, fontSize = AppFontSize.LARGE) {
                    density = LocalDensity.current
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(2f, density.density, 0.001f)
            assertEquals(1.56f, density.fontScale, 0.001f)
        }
    }

    @Test
    fun customThemeColors_parsePersistAndResetCleanly() {
        assertEquals(0xFF2DD4BFL, parseHexColorArgb("#2DD4BF"))
        assertEquals(0xFF000000L, parseHexColorArgb("000000"))
        assertNull(parseHexColorArgb("#ZZZZZZ"))
        assertNull(parseHexColorArgb("#123"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        store.setAccentColor(0xFF2DD4BF)
        store.setBackgroundColor(0xFF000000, darkTheme = true)
        store.setBackgroundColor(0xFFF6EBDD, darkTheme = false)
        store.setFontSize(AppFontSize.LARGE)

        val reloaded = AppSettingsStore(context)
        assertEquals(0xFF2DD4BFL, reloaded.settings.value.accentColorArgb)
        assertEquals(0xFF000000L, reloaded.settings.value.backgroundColorArgb(darkTheme = true))
        assertEquals(0xFFF6EBDDL, reloaded.settings.value.backgroundColorArgb(darkTheme = false))
        assertEquals(AppFontSize.LARGE, reloaded.settings.value.fontSize)

        reloaded.resetThemeColors()
        val afterReset = AppSettingsStore(context)
        assertNull(afterReset.settings.value.accentColorArgb)
        assertNull(afterReset.settings.value.backgroundColorArgb(darkTheme = true))
        assertNull(afterReset.settings.value.backgroundColorArgb(darkTheme = false))
        assertEquals(AppFontSize.LARGE, afterReset.settings.value.fontSize)
    }
}
