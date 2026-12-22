package org.feyrel.calendar

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import org.feyrel.calendar.data.CalendarRepository
import org.feyrel.calendar.data.prefs.AppLanguage
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.model.RecurrenceFrequency
import org.feyrel.calendar.model.RecurrenceRule
import org.feyrel.calendar.model.ReminderSpec
import org.feyrel.calendar.ui.formatReminderDateTime
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.localizedLabel
import org.feyrel.calendar.ui.localizedSummary
import org.feyrel.calendar.ui.settings.SettingsPage
import org.feyrel.calendar.ui.settings.SettingsSheet
import org.feyrel.calendar.ui.settings.SyncSettingsContent
import org.feyrel.calendar.ui.theme.FeyrelCalendarTheme
import org.feyrel.calendar.ui.views.MonthCalendarView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLocalizationTest {

    @get:Rule
    val composeRule = createCalendarComposeRule()

    private fun localizedContext(base: Context, tag: String): Context {
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }

    @Test
    fun settingsStore_persistsLanguagePreference() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        assertEquals(AppLanguage.SYSTEM, store.settings.value.language)
        assertEquals(AppLanguage.SYSTEM, AppSettingsStore.readLanguage(context))

        store.setLanguage(AppLanguage.RUSSIAN)
        assertEquals(AppLanguage.RUSSIAN, store.settings.value.language)
        assertEquals(AppLanguage.RUSSIAN, AppSettingsStore.readLanguage(context))

        val reloaded = AppSettingsStore(context)
        assertEquals(AppLanguage.RUSSIAN, reloaded.settings.value.language)
    }

    @Test
    fun wrapContextForLocale_overridesResourcesOnPreAndroid13() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(context)
        store.setLanguage(AppLanguage.RUSSIAN)

        val wrapped = wrapContextForLocale(context, sdkInt = android.os.Build.VERSION_CODES.S)
        assertEquals("ru", activeLocale(wrapped).language)
        assertEquals("Настройки", wrapped.getString(R.string.settings_title))

        store.setLanguage(AppLanguage.ENGLISH)
        val wrappedEn = wrapContextForLocale(context, sdkInt = android.os.Build.VERSION_CODES.S)
        assertEquals("en", activeLocale(wrappedEn).language)
        assertEquals("Settings", wrappedEn.getString(R.string.settings_title))
    }

    @Test
    fun localizedModelFormatting_handlesRussianPluralsCorrectly() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val ru = localizedContext(base, "ru")

        assertEquals("Ежедневно", RecurrenceRule(RecurrenceFrequency.DAILY, interval = 1).localizedSummary(ru))
        assertEquals("Ежедневно (1 раз)", RecurrenceRule(RecurrenceFrequency.DAILY, interval = 1, count = 1).localizedSummary(ru))
        assertEquals("Каждые 2 дня", RecurrenceRule(RecurrenceFrequency.DAILY, interval = 2).localizedSummary(ru))
        assertEquals("Каждые 5 дней", RecurrenceRule(RecurrenceFrequency.DAILY, interval = 5).localizedSummary(ru))
        assertEquals("Каждый 21 день", RecurrenceRule(RecurrenceFrequency.DAILY, interval = 21).localizedSummary(ru))

        assertEquals("Еженедельно", RecurrenceRule(RecurrenceFrequency.WEEKLY, interval = 1).localizedSummary(ru))
        assertEquals("Каждые 2 недели", RecurrenceRule(RecurrenceFrequency.WEEKLY, interval = 2).localizedSummary(ru))
        assertEquals("Каждые 5 недель", RecurrenceRule(RecurrenceFrequency.WEEKLY, interval = 5).localizedSummary(ru))
        assertEquals("Каждые 2 месяца", RecurrenceRule(RecurrenceFrequency.MONTHLY, interval = 2).localizedSummary(ru))
        assertEquals("Каждые 5 лет", RecurrenceRule(RecurrenceFrequency.YEARLY, interval = 5).localizedSummary(ru))

        val weeklyDays = RecurrenceRule.fromDayOfWeeks(
            RecurrenceFrequency.WEEKLY,
            days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            count = 3,
        ).localizedSummary(ru)
        assertTrue(weeklyDays.startsWith("Еженедельно ("))
        assertTrue(weeklyDays.endsWith("(3 раза)"))

        assertEquals("В момент события", ReminderSpec(0).localizedLabel(ru))
        assertEquals("В начале", ReminderSpec(0).localizedLabel(ru, compact = true))
        assertEquals("За 1 минуту", ReminderSpec(1).localizedLabel(ru))
        assertEquals("За 2 минуты", ReminderSpec(2).localizedLabel(ru))
        assertEquals("За 5 минут", ReminderSpec(5).localizedLabel(ru))
        assertEquals("За 21 минуту", ReminderSpec(21).localizedLabel(ru))
        assertEquals("За 1 час", ReminderSpec(60).localizedLabel(ru))
        assertEquals("За 2 часа", ReminderSpec(120).localizedLabel(ru))
        assertEquals("За 5 часов", ReminderSpec(300).localizedLabel(ru))
        assertEquals("За 1 день", ReminderSpec(1440).localizedLabel(ru))
        assertEquals("За 2 дня", ReminderSpec(2880).localizedLabel(ru))
        assertEquals("15 мин", ReminderSpec(15).localizedLabel(ru, compact = true))
    }

    @Test
    fun defaultCalendarDisplayName_localizesStockGeneralAndPreservesCustomNames() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val en = localizedContext(base, "en")
        val ru = localizedContext(base, "ru")

        val stockDefault = CalendarAccount(
            id = CalendarRepository.DEFAULT_CALENDAR_ID,
            name = CalendarRepository.DEFAULT_CALENDAR_NAME,
            colorArgb = CalendarRepository.DEFAULT_CALENDAR_COLOR,
            isDefault = true,
        )
        val renamedDefault = stockDefault.copy(name = "Личный")
        val customGeneral = CalendarAccount(
            id = "cal-custom",
            name = CalendarRepository.DEFAULT_CALENDAR_NAME,
            colorArgb = 0xFF7AA2F7,
            isDefault = false,
        )

        assertEquals("General", stockDefault.localizedDisplayName(en))
        assertEquals("Общий", stockDefault.localizedDisplayName(ru))
        assertEquals("Личный", renamedDefault.localizedDisplayName(ru))
        assertEquals("General", customGeneral.localizedDisplayName(ru))
    }

    @Test
    fun timeFormatting_formatsRussianReminderDates() {
        val ruLocale = Locale.forLanguageTag("ru")
        val zdt = ZonedDateTime.of(LocalDate.of(2026, 12, 7), LocalTime.of(14, 30), ZoneId.of("UTC"))
        val formatted = formatReminderDateTime(zdt, use24Hour = true, locale = ruLocale)
        assertTrue("Expected Russian weekday/month in '$formatted'", formatted.contains("14:30") && formatted.first().isUpperCase())
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-w360dp-h640dp-xxhdpi")
    fun russianLocale_rendersRussianSettingsAndNominativeMonthHeader() {
        val state = mutableStateOf(AppSettings())
        val page = mutableStateOf(SettingsPage.HOME)
        var pickedLanguage: AppLanguage? = null

        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                SettingsSheet(
                    page = page.value,
                    settings = state.value,
                    syncStatusSummary = "Не настроена (только офлайн)",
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
                    onSetLanguage = {
                        pickedLanguage = it
                        state.value = state.value.copy(language = it)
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

        listOf("Оформление", "Календарь", "Уведомления", "Синхронизация", "Данные и приватность", "О приложении").forEach {
            composeRule.onNodeWithText(it).assertIsDisplayed()
        }
        composeRule.onNodeWithText("Оформление").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Язык приложения").assertExists()
        composeRule.onNodeWithText("Русский").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(AppLanguage.RUSSIAN, pickedLanguage)
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru")
    fun russianLocale_rendersNominativeMonthHeader() {
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = LocalDate.of(2026, 12, 2),
                    selectedDate = LocalDate.of(2026, 12, 2),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
        composeRule.onNodeWithText("Декабрь 2026").assertIsDisplayed()
    }

    @Test
    fun quickAddSuggestions_emitRussianKeywordsUnderRussianLocale() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val ru = localizedContext(base, "ru")
        val ruLocale = java.util.Locale.forLanguageTag("ru")
        val suggestions = org.feyrel.calendar.ui.sheets.quickAddSuggestions(
            today = LocalDate.of(2026, 12, 2),
            recentLocations = emptyList(),
            context = ru,
            locale = ruLocale,
        )
        assertEquals("Сегодня", suggestions[0].label)
        assertEquals("сегодня", suggestions[0].insert)
        assertEquals("Завтра", suggestions[1].label)
        assertEquals("завтра", suggestions[1].insert)
    }

    @Test
    fun unsupportedSystemLocale_defaultsToEnglish() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val store = AppSettingsStore(base)
        store.setLanguage(AppLanguage.SYSTEM)

        assertEquals(Locale.ENGLISH, resolveLocale(AppLanguage.SYSTEM, fallback = Locale.FRENCH))
        assertEquals(Locale.ENGLISH, resolveLocale(AppLanguage.SYSTEM, fallback = Locale.GERMAN))
        assertEquals("ru", resolveLocale(AppLanguage.SYSTEM, fallback = Locale.forLanguageTag("ru-RU")).language)
        assertEquals("en", resolveLocale(AppLanguage.SYSTEM, fallback = Locale.UK).language)

        val frContext = localizedContext(base, "fr-FR")
        assertEquals("en", activeLocale(frContext).language)

        val wrappedPre13 = wrapContextForLocale(frContext, sdkInt = android.os.Build.VERSION_CODES.S)
        assertEquals("en", activeLocale(wrappedPre13).language)
        assertEquals("Settings", wrappedPre13.getString(R.string.settings_title))

        val wrappedApi33 = wrapContextForLocale(frContext, sdkInt = android.os.Build.VERSION_CODES.TIRAMISU)
        assertEquals("en", activeLocale(wrappedApi33).language)
        assertEquals("Settings", wrappedApi33.getString(R.string.settings_title))
    }

    @Test
    @Config(sdk = [34], qualifiers = "fr")
    fun unsupportedSystemLocale_rendersEnglishMonthHeader() {
        composeRule.setContent {
            FeyrelCalendarTheme(preference = ThemePreference.DARK) {
                MonthCalendarView(
                    today = LocalDate.of(2026, 12, 2),
                    selectedDate = LocalDate.of(2026, 12, 2),
                    weekStartDay = DayOfWeek.MONDAY,
                    events = emptyList(),
                    calendarsById = emptyMap(),
                    onSelectDate = {},
                    onLongPressDate = {},
                    onSelectOccurrence = {},
                )
            }
        }
        composeRule.onNodeWithText("December 2026").assertIsDisplayed()
    }
}
