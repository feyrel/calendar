package org.feyrel.calendar.data.prefs

import android.content.Context
import android.graphics.Color as AndroidColor
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.DayOfWeek
import java.util.UUID

enum class ThemePreference {
    DARK,
    LIGHT,
    SYSTEM,
}

enum class AppFontSize(val percent: Int) {
    DEFAULT(100),
    MEDIUM(115),
    LARGE(130),
    EXTRA_LARGE(145),
}

enum class TimelineMode(val days: Int, val shortLabel: String) {
    SEVEN_DAY(7, "7D"),
    THREE_DAY(3, "3D"),
}

enum class SyncScheduleMode {
    MANUAL,
    INTERVAL,
    DAILY,
}

data class SyncSchedule(
    val mode: SyncScheduleMode = SyncScheduleMode.INTERVAL,
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val dailyHour: Int = DEFAULT_DAILY_HOUR,
    val dailyMinute: Int = DEFAULT_DAILY_MINUTE,
) {
    companion object {
        const val MIN_INTERVAL_MINUTES = 1
        const val MAX_INTERVAL_MINUTES = 1440
        const val DEFAULT_INTERVAL_MINUTES = 15
        const val DEFAULT_DAILY_HOUR = 22
        const val DEFAULT_DAILY_MINUTE = 0
        val PresetIntervalMinutes: List<Int> = listOf(15, 30, 60, 360, 720, 1440)
        val Default = SyncSchedule()
    }
}

enum class TimeFormatPreference(val is24Hour: Boolean, val shortLabel: String, val label: String) {
    HOUR_24(true, "24h", "24-hour"),
    HOUR_12(false, "12h", "12-hour"),
}

enum class AppLanguage(val tag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    RUSSIAN("ru"),
}

enum class AppIconStyle {
    SCHEDULE,
    DOTS,
}

enum class AppIconBackground(val argb: Long, val isLight: Boolean) {
    DEEP_TEAL(0xFF0B1E22L, false),
    CHARCOAL(0xFF191919L, false),
    BLACK(0xFF000000L, false),
    SLATE(0xFF141923L, false),
    FOREST(0xFF132219L, false),
    BURGUNDY(0xFF24141BL, false),
    LIGHT(0xFFF4F5F7L, true);

    companion object {
        /** Quick background swatches shown before the custom color picker button. */
        val QuickSwatches: List<AppIconBackground> = listOf(DEEP_TEAL, CHARCOAL, BLACK, SLATE, LIGHT)

        /** Matches any custom ARGB background color to the closest bundled launcher icon background. */
        fun closestTo(argb: Long): AppIconBackground {
            entries.firstOrNull { it.argb == argb }?.let { return it }
            if (ColorUtils.calculateLuminance(argb.toInt()) >= 0.45) return LIGHT
            val hsv = FloatArray(3)
            AndroidColor.colorToHSV(argb.toInt(), hsv)
            if (hsv[2] < 0.06f) return BLACK
            if (hsv[1] < 0.14f) return CHARCOAL
            val hue = hsv[0]
            return when {
                hue in 170f..198f -> DEEP_TEAL
                hue in 75f..170f -> FOREST
                hue in 198f..265f -> SLATE
                else -> BURGUNDY
            }
        }
    }
}

enum class AppIconColor(val darkBgArgb: Long, val lightBgArgb: Long) {
    MINT(0xFFA7EDD6L, 0xFF115E59L),
    LIME(0xFFD1EDAAL, 0xFF3F6B1EL),
    GREEN(0xFF4ADE80L, 0xFF15803DL),
    TEAL(0xFF2DD4BFL, 0xFF0F766EL),
    CYAN(0xFF38BDF8L, 0xFF0369A1L),
    BLUE(0xFF8AB4F8L, 0xFF1D4ED8L),
    INDIGO(0xFF818CF8L, 0xFF4338CAL),
    VIOLET(0xFFA78BFAL, 0xFF6D28D9L),
    PINK(0xFFF472B6L, 0xFFBE185DL),
    CORAL(0xFFFB7185L, 0xFFE11D48L),
    ORANGE(0xFFFB923CL, 0xFFC2410CL),
    AMBER(0xFFF59E0BL, 0xFFB45309L),
    MONO(0xFFE6EDF3L, 0xFF191919L);

    fun argbFor(background: AppIconBackground): Long =
        if (background.isLight) lightBgArgb else darkBgArgb

    companion object {
        /** The core quick-swatch colors shown in the palette before the custom picker button. */
        val QuickSwatches: List<AppIconColor> = listOf(MINT, LIME, BLUE, TEAL, VIOLET, CORAL, AMBER, MONO)

        /** Matches any custom ARGB color to the closest bundled launcher icon color. */
        fun closestTo(argb: Long, background: AppIconBackground): AppIconColor {
            entries.firstOrNull { it.argbFor(background) == argb }?.let { return it }
            val targetHsv = FloatArray(3)
            AndroidColor.colorToHSV(argb.toInt(), targetHsv)
            if (targetHsv[1] < 0.14f) return MONO
            val candHsv = FloatArray(3)
            return entries
                .filter { it != MONO }
                .minBy { candidate ->
                    AndroidColor.colorToHSV(candidate.argbFor(background).toInt(), candHsv)
                    val rawDh = kotlin.math.abs(targetHsv[0] - candHsv[0])
                    val dh = minOf(rawDh, 360f - rawDh) / 180f
                    val ds = targetHsv[1] - candHsv[1]
                    val dv = targetHsv[2] - candHsv[2]
                    dh * dh * 6f + ds * ds + dv * dv * 0.5f
                }
        }
    }
}

data class AppIconConfig(
    val style: AppIconStyle = AppIconStyle.SCHEDULE,
    val background: AppIconBackground = AppIconBackground.DEEP_TEAL,
    val color: AppIconColor = AppIconColor.MINT,
) {
    val backgroundArgb: Long get() = background.argb
    val foregroundArgb: Long get() = color.argbFor(background)

    val aliasClassName: String
        get() = if (this == Default) {
            "org.feyrel.calendar.LauncherLimeDark"
        } else {
            "org.feyrel.calendar.Launcher_${style.name}_${background.name}_${color.name}"
        }

    fun serialize(): String = "${style.name}:${background.name}:${color.name}"

    companion object {
        val Default = AppIconConfig()

        val all: List<AppIconConfig> = buildList {
            AppIconStyle.entries.forEach { s ->
                AppIconBackground.entries.forEach { b ->
                    AppIconColor.entries.forEach { c ->
                        add(AppIconConfig(s, b, c))
                    }
                }
            }
        }

        fun deserialize(raw: String?): AppIconConfig {
            if (raw.isNullOrBlank()) return Default
            val parts = raw.split(':')
            if (parts.size == 3) {
                val style = runCatching { AppIconStyle.valueOf(parts[0]) }.getOrNull()
                val bg = runCatching { AppIconBackground.valueOf(parts[1]) }.getOrNull()
                val color = runCatching { AppIconColor.valueOf(parts[2]) }.getOrNull()
                if (style != null && bg != null && color != null) {
                    return AppIconConfig(style, bg, color)
                }
            }
            // Migrate legacy single-preset enum names cleanly.
            return when (raw) {
                "SKY_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.BLUE)
                "TEAL_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.TEAL)
                "VIOLET_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.VIOLET)
                "CORAL_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.CORAL)
                "AMBER_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.AMBER)
                "MONO_DARK" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.BLACK, AppIconColor.MONO)
                "COBALT_LIGHT" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.LIGHT, AppIconColor.BLUE)
                "MONO_LIGHT" -> AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.LIGHT, AppIconColor.MONO)
                "CLASSIC_DOTS" -> AppIconConfig(AppIconStyle.DOTS, AppIconBackground.CHARCOAL, AppIconColor.LIME)
                else -> Default
            }
        }
    }
}

data class PendingDropboxAuth(
    val appKey: String,
    val verifier: String,
    val state: String,
    val redirectUri: String,
)

data class AppSettings(
    val theme: ThemePreference = ThemePreference.SYSTEM,
    val accentColorArgb: Long? = null,
    val lightBackgroundColorArgb: Long? = null,
    val darkBackgroundColorArgb: Long? = null,
    val fontSize: AppFontSize = AppFontSize.DEFAULT,
    val weekStartDay: DayOfWeek = DayOfWeek.MONDAY,
    val timeFormat: TimeFormatPreference = TimeFormatPreference.HOUR_24,
    val defaultReminderMinutes: Int = 15,
    val hideNotificationDetailsOnLockScreen: Boolean = true,
    val timelineMode: TimelineMode = TimelineMode.SEVEN_DAY,
    val showPastEvents: Boolean = true,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val appIcon: AppIconConfig = AppIconConfig.Default,
    val syncSchedule: SyncSchedule = SyncSchedule.Default,
    val deviceId: String = "",
) {
    fun backgroundColorArgb(darkTheme: Boolean): Long? =
        if (darkTheme) darkBackgroundColorArgb else lightBackgroundColorArgb
}

class AppSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val deviceId: String
        get() = _settings.value.deviceId

    fun hasPromptedNotificationPermission(): Boolean =
        prefs.getBoolean(KEY_NOTIF_PERMISSION_PROMPTED, false)

    fun markNotificationPermissionPrompted() {
        prefs.edit().putBoolean(KEY_NOTIF_PERMISSION_PROMPTED, true).apply()
    }

    fun hasPromptedReminderNotifications(): Boolean =
        prefs.getBoolean(KEY_REMINDER_NOTIF_PROMPTED, false)

    fun markReminderNotificationsPrompted() {
        prefs.edit().putBoolean(KEY_REMINDER_NOTIF_PROMPTED, true).apply()
    }

    private fun load(): AppSettings {
        var id = prefs.getString(KEY_DEVICE_ID, null)
        if (id.isNullOrBlank()) {
            id = "dev-" + UUID.randomUUID().toString().take(12)
            prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        }
        val theme = runCatching {
            prefs.getString(KEY_THEME, null)?.let(ThemePreference::valueOf)
        }.getOrNull() ?: ThemePreference.SYSTEM
        val weekStart = runCatching {
            DayOfWeek.valueOf(prefs.getString(KEY_WEEK_START, DayOfWeek.MONDAY.name) ?: DayOfWeek.MONDAY.name)
        }.getOrDefault(DayOfWeek.MONDAY)
        val timeFormat = runCatching {
            prefs.getString(KEY_TIME_FORMAT, null)?.let(TimeFormatPreference::valueOf)
        }.getOrNull() ?: TimeFormatPreference.HOUR_24
        val timelineMode = runCatching {
            TimelineMode.valueOf(prefs.getString(KEY_TIMELINE_MODE, TimelineMode.SEVEN_DAY.name) ?: TimelineMode.SEVEN_DAY.name)
        }.getOrDefault(TimelineMode.SEVEN_DAY)
        val accent = if (prefs.contains(KEY_ACCENT_COLOR)) prefs.getLong(KEY_ACCENT_COLOR, 0L) else null
        migrateBackgroundColor()
        val fontSize = runCatching {
            prefs.getString(KEY_FONT_SIZE, null)?.let(AppFontSize::valueOf)
        }.getOrNull() ?: AppFontSize.DEFAULT
        val language = runCatching {
            prefs.getString(KEY_LANGUAGE, null)?.let(AppLanguage::valueOf)
        }.getOrNull() ?: AppLanguage.SYSTEM
        val appIcon = AppIconConfig.deserialize(prefs.getString(KEY_APP_ICON, null))
        val syncScheduleMode = runCatching {
            prefs.getString(KEY_SYNC_SCHEDULE_MODE, null)?.let(SyncScheduleMode::valueOf)
        }.getOrNull() ?: SyncScheduleMode.INTERVAL
        val syncSchedule = SyncSchedule(
            mode = syncScheduleMode,
            intervalMinutes = prefs.getInt(KEY_SYNC_INTERVAL_MINUTES, SyncSchedule.DEFAULT_INTERVAL_MINUTES)
                .coerceIn(SyncSchedule.MIN_INTERVAL_MINUTES, SyncSchedule.MAX_INTERVAL_MINUTES),
            dailyHour = prefs.getInt(KEY_SYNC_DAILY_HOUR, SyncSchedule.DEFAULT_DAILY_HOUR)
                .coerceIn(0, 23),
            dailyMinute = prefs.getInt(KEY_SYNC_DAILY_MINUTE, SyncSchedule.DEFAULT_DAILY_MINUTE)
                .coerceIn(0, 59),
        )
        return AppSettings(
            theme = theme,
            accentColorArgb = accent,
            lightBackgroundColorArgb = readColor(KEY_LIGHT_BACKGROUND),
            darkBackgroundColorArgb = readColor(KEY_DARK_BACKGROUND),
            fontSize = fontSize,
            weekStartDay = weekStart,
            timeFormat = timeFormat,
            defaultReminderMinutes = prefs.getInt(KEY_DEFAULT_REMINDER, 15),
            hideNotificationDetailsOnLockScreen = prefs.getBoolean(KEY_HIDE_LOCKSCREEN, true),
            timelineMode = timelineMode,
            showPastEvents = prefs.getBoolean(KEY_SHOW_PAST_EVENTS, true),
            language = language,
            appIcon = appIcon,
            syncSchedule = syncSchedule,
            deviceId = id,
        )
    }

    private fun readColor(key: String): Long? =
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    private fun migrateBackgroundColor() {
        val legacyColor = readColor(KEY_LEGACY_BACKGROUND) ?: return
        // The old override could outlive a theme switch. Keep a black override with Dark, for example.
        val key = if (ColorUtils.calculateLuminance(legacyColor.toInt()) < 0.18) {
            KEY_DARK_BACKGROUND
        } else {
            KEY_LIGHT_BACKGROUND
        }
        prefs.edit().apply {
            if (!prefs.contains(key)) putLong(key, legacyColor)
            remove(KEY_LEGACY_BACKGROUND)
        }.apply()
    }

    fun setAccentColor(argb: Long?) {
        prefs.edit().apply {
            if (argb == null) remove(KEY_ACCENT_COLOR) else putLong(KEY_ACCENT_COLOR, argb)
        }.apply()
        _settings.update { it.copy(accentColorArgb = argb) }
    }

    fun setBackgroundColor(argb: Long?, darkTheme: Boolean) {
        val key = if (darkTheme) KEY_DARK_BACKGROUND else KEY_LIGHT_BACKGROUND
        prefs.edit().apply {
            if (argb == null) remove(key) else putLong(key, argb)
        }.apply()
        _settings.update {
            if (darkTheme) it.copy(darkBackgroundColorArgb = argb)
            else it.copy(lightBackgroundColorArgb = argb)
        }
    }

    fun setFontSize(size: AppFontSize) {
        prefs.edit().putString(KEY_FONT_SIZE, size.name).apply()
        _settings.update { it.copy(fontSize = size) }
    }

    fun resetThemeColors() {
        prefs.edit()
            .remove(KEY_ACCENT_COLOR)
            .remove(KEY_LIGHT_BACKGROUND)
            .remove(KEY_DARK_BACKGROUND)
            .apply()
        _settings.update {
            it.copy(
                accentColorArgb = null,
                lightBackgroundColorArgb = null,
                darkBackgroundColorArgb = null,
            )
        }
    }

    fun setTimelineMode(mode: TimelineMode) {
        prefs.edit().putString(KEY_TIMELINE_MODE, mode.name).apply()
        _settings.update { it.copy(timelineMode = mode) }
    }

    fun setShowPastEvents(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_PAST_EVENTS, show).apply()
        _settings.update { it.copy(showPastEvents = show) }
    }

    fun setTheme(theme: ThemePreference) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _settings.update { it.copy(theme = theme) }
    }

    fun setWeekStartDay(day: DayOfWeek) {
        prefs.edit().putString(KEY_WEEK_START, day.name).apply()
        _settings.update { it.copy(weekStartDay = day) }
    }

    fun setTimeFormat(format: TimeFormatPreference) {
        prefs.edit().putString(KEY_TIME_FORMAT, format.name).apply()
        _settings.update { it.copy(timeFormat = format) }
    }

    fun setDefaultReminderMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(0, 10080)
        prefs.edit().putInt(KEY_DEFAULT_REMINDER, clamped).apply()
        _settings.update { it.copy(defaultReminderMinutes = clamped) }
    }

    fun setHideNotificationDetailsOnLockScreen(hide: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE_LOCKSCREEN, hide).apply()
        _settings.update { it.copy(hideNotificationDetailsOnLockScreen = hide) }
    }

    fun setLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.name).apply()
        _settings.update { it.copy(language = language) }
    }

    fun setAppIcon(icon: AppIconConfig) {
        prefs.edit().putString(KEY_APP_ICON, icon.serialize()).apply()
        _settings.update { it.copy(appIcon = icon) }
    }

    fun setSyncSchedule(schedule: SyncSchedule) {
        val normalized = schedule.copy(
            intervalMinutes = schedule.intervalMinutes
                .coerceIn(SyncSchedule.MIN_INTERVAL_MINUTES, SyncSchedule.MAX_INTERVAL_MINUTES),
            dailyHour = schedule.dailyHour.coerceIn(0, 23),
            dailyMinute = schedule.dailyMinute.coerceIn(0, 59),
        )
        prefs.edit()
            .putString(KEY_SYNC_SCHEDULE_MODE, normalized.mode.name)
            .putInt(KEY_SYNC_INTERVAL_MINUTES, normalized.intervalMinutes)
            .putInt(KEY_SYNC_DAILY_HOUR, normalized.dailyHour)
            .putInt(KEY_SYNC_DAILY_MINUTE, normalized.dailyMinute)
            .apply()
        _settings.update { it.copy(syncSchedule = normalized) }
    }

    fun savePendingDropboxAuth(pending: PendingDropboxAuth) {
        prefs.edit()
            .putString(KEY_DROPBOX_PENDING_KEY, pending.appKey)
            .putString(KEY_DROPBOX_PENDING_VERIFIER, pending.verifier)
            .putString(KEY_DROPBOX_PENDING_STATE, pending.state)
            .putString(KEY_DROPBOX_PENDING_REDIRECT, pending.redirectUri)
            .apply()
    }

    fun consumePendingDropboxAuth(): PendingDropboxAuth? {
        val appKey = prefs.getString(KEY_DROPBOX_PENDING_KEY, null)
        val verifier = prefs.getString(KEY_DROPBOX_PENDING_VERIFIER, null)
        val state = prefs.getString(KEY_DROPBOX_PENDING_STATE, null)
        val redirectUri = prefs.getString(KEY_DROPBOX_PENDING_REDIRECT, null)
        clearPendingDropboxAuth()
        if (appKey.isNullOrBlank() || verifier.isNullOrBlank() || state.isNullOrBlank() || redirectUri.isNullOrBlank()) {
            return null
        }
        return PendingDropboxAuth(appKey, verifier, state, redirectUri)
    }

    fun clearPendingDropboxAuth() {
        prefs.edit()
            .remove(KEY_DROPBOX_PENDING_KEY)
            .remove(KEY_DROPBOX_PENDING_VERIFIER)
            .remove(KEY_DROPBOX_PENDING_STATE)
            .remove(KEY_DROPBOX_PENDING_REDIRECT)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "feyrel_calendar_settings"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_THEME = "theme"
        private const val KEY_WEEK_START = "week_start_day"
        private const val KEY_TIME_FORMAT = "time_format"
        private const val KEY_DEFAULT_REMINDER = "default_reminder_minutes"
        private const val KEY_HIDE_LOCKSCREEN = "hide_lockscreen_details"
        private const val KEY_TIMELINE_MODE = "timeline_mode"
        private const val KEY_SHOW_PAST_EVENTS = "show_past_events"
        private const val KEY_ACCENT_COLOR = "accent_color_argb"
        private const val KEY_LEGACY_BACKGROUND = "background_color_argb"
        private const val KEY_LIGHT_BACKGROUND = "light_background_color_argb"
        private const val KEY_DARK_BACKGROUND = "dark_background_color_argb"
        private const val KEY_FONT_SIZE = "font_size"
        private const val KEY_LANGUAGE = "app_language"
        private const val KEY_APP_ICON = "app_icon"
        private const val KEY_SYNC_SCHEDULE_MODE = "sync_schedule_mode"
        private const val KEY_SYNC_INTERVAL_MINUTES = "sync_interval_minutes"
        private const val KEY_SYNC_DAILY_HOUR = "sync_daily_hour"
        private const val KEY_SYNC_DAILY_MINUTE = "sync_daily_minute"
        private const val KEY_NOTIF_PERMISSION_PROMPTED = "notif_permission_prompted"
        private const val KEY_REMINDER_NOTIF_PROMPTED = "reminder_notif_prompted"
        private const val KEY_DROPBOX_PENDING_KEY = "dropbox_pending_key"
        private const val KEY_DROPBOX_PENDING_VERIFIER = "dropbox_pending_verifier"
        private const val KEY_DROPBOX_PENDING_STATE = "dropbox_pending_state"
        private const val KEY_DROPBOX_PENDING_REDIRECT = "dropbox_pending_redirect"

        fun readLanguage(context: Context): AppLanguage {
            val appCtx = context.applicationContext ?: context
            val raw = appCtx
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE, null)
            return runCatching { raw?.let(AppLanguage::valueOf) }.getOrNull() ?: AppLanguage.SYSTEM
        }

        fun readHideNotificationDetailsOnLockScreen(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HIDE_LOCKSCREEN, true)

        fun readUse24HourTime(context: Context): Boolean {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TIME_FORMAT, null)
            val pref = runCatching { raw?.let(TimeFormatPreference::valueOf) }.getOrNull()
                ?: TimeFormatPreference.HOUR_24
            return pref.is24Hour
        }
    }
}
