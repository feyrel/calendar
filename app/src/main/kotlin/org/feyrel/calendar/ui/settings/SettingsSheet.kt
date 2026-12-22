package org.feyrel.calendar.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import org.feyrel.calendar.ui.icons.Icons
import org.feyrel.calendar.ui.icons.ArrowBack
import org.feyrel.calendar.ui.icons.KeyboardArrowRight
import org.feyrel.calendar.ui.icons.Info
import org.feyrel.calendar.ui.icons.Notifications
import androidx.compose.material3.Button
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.feyrel.calendar.R
import org.feyrel.calendar.data.prefs.AppFontSize
import org.feyrel.calendar.data.prefs.AppIconBackground
import org.feyrel.calendar.data.prefs.AppIconColor
import org.feyrel.calendar.data.prefs.AppIconConfig
import org.feyrel.calendar.data.prefs.AppIconStyle
import org.feyrel.calendar.data.prefs.AppLanguage
import org.feyrel.calendar.data.prefs.AppSettings
import org.feyrel.calendar.data.prefs.ThemePreference
import org.feyrel.calendar.data.prefs.TimeFormatPreference
import org.feyrel.calendar.data.prefs.TimelineMode
import org.feyrel.calendar.model.CalendarAccount
import org.feyrel.calendar.reminders.ReminderDeliveryStatus
import org.feyrel.calendar.ui.localizedDisplayName
import org.feyrel.calendar.ui.icons.CalendarMonth
import org.feyrel.calendar.ui.icons.DarkMode
import org.feyrel.calendar.ui.icons.ExpandLess
import org.feyrel.calendar.ui.icons.ExpandMore
import org.feyrel.calendar.ui.icons.LightMode
import org.feyrel.calendar.ui.icons.Palette
import org.feyrel.calendar.ui.icons.Security
import org.feyrel.calendar.ui.icons.Sync
import org.feyrel.calendar.ui.sheets.CenteredColorPalette
import org.feyrel.calendar.ui.sheets.DefaultDurationSelector
import org.feyrel.calendar.ui.sheets.formatEventDuration
import org.feyrel.calendar.ui.theme.AccentPresets
import org.feyrel.calendar.ui.theme.defaultAccentArgb
import org.feyrel.calendar.ui.theme.defaultBackgroundArgb
import org.feyrel.calendar.ui.theme.AppAlertDialog
import org.feyrel.calendar.ui.theme.DarkBackgroundPresets
import org.feyrel.calendar.ui.theme.LightBackgroundPresets
import org.feyrel.calendar.ui.theme.NamedColorPreset
import org.feyrel.calendar.ui.theme.ProvideAppDensity
import org.feyrel.calendar.ui.theme.contrastRatio
import org.feyrel.calendar.ui.theme.usesDarkTheme
import java.time.DayOfWeek

private const val SETTINGS_EXPANDED_FRACTION = 0.90f
private val SheetChromeHeight = 96.dp

enum class SettingsPage(val title: String, @StringRes val titleRes: Int) {
    HOME("Settings", R.string.settings_title),
    APPEARANCE("Appearance", R.string.settings_appearance),
    CALENDAR("Calendar", R.string.settings_calendar),
    NOTIFICATIONS("Notifications", R.string.settings_notifications),
    SYNC("Encrypted Sync", R.string.settings_sync),
    DATA_PRIVACY("Data & Privacy", R.string.settings_data_privacy),
    ABOUT("About", R.string.settings_about),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    page: SettingsPage,
    settings: AppSettings,
    syncStatusSummary: String,
    onOpenPage: (SettingsPage) -> Unit,
    onDismiss: () -> Unit,
    onSetTheme: (ThemePreference) -> Unit,
    onSetAccentColor: (Long?) -> Unit,
    onSetBackgroundColor: (Long?) -> Unit,
    onSetFontSize: (AppFontSize) -> Unit,
    onResetThemeColors: () -> Unit,
    onSetAppIcon: (AppIconConfig) -> Unit = {},
    onSetWeekStart: (DayOfWeek) -> Unit,
    onSetTimeFormat: (TimeFormatPreference) -> Unit = {},
    onSetTimelineMode: (TimelineMode) -> Unit,
    onSetShowPastEvents: (Boolean) -> Unit = {},
    onSetDefaultReminder: (Int) -> Unit,
    onSetHideLockScreen: (Boolean) -> Unit,
    onExportEncryptedBackup: (String) -> Unit,
    onExportIcsConfirmed: () -> Unit,
    onExportCalendarIcsConfirmed: (CalendarAccount) -> Unit = {},
    onImportIcs: () -> Unit,
    onRestoreBackup: () -> Unit,
    calendars: List<CalendarAccount> = emptyList(),
    calendarEventCounts: Map<String, Int> = emptyMap(),
    onUpdateCalendar: (CalendarAccount) -> Unit = {},
    onSetLanguage: (AppLanguage) -> Unit = {},
    syncOnly: Boolean = false,
    deliveryStatusProvider: (() -> ReminderDeliveryStatus)? = null,
    snackbarHost: @Composable () -> Unit = {},
    syncContent: @Composable () -> Unit,
) {
    val activePage = if (syncOnly) SettingsPage.SYNC else page
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val expandedBodyHeight = (screenHeight * SETTINGS_EXPANDED_FRACTION - SheetChromeHeight)
        .coerceAtLeast(160.dp)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        ProvideAppDensity {
            // Intercept system back inside the sheet so sub-pages return to Settings home.
            BackHandler(enabled = !syncOnly && activePage != SettingsPage.HOME) {
                onOpenPage(SettingsPage.HOME)
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = expandedBodyHeight)
                    .testTag("settings_sheet_container")
                    .imePadding()
                    .navigationBarsPadding(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SettingsTopBar(
                        page = activePage,
                        showBack = !syncOnly && activePage != SettingsPage.HOME,
                        onBack = { onOpenPage(SettingsPage.HOME) },
                    )

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                    )

                    AnimatedContent(
                        targetState = activePage,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth(),
                        transitionSpec = {
                            val enteringSubpage = targetState != SettingsPage.HOME && initialState == SettingsPage.HOME
                            val transform = if (enteringSubpage) {
                                (slideInHorizontally(animationSpec = tween(220)) { it / 4 } + fadeIn(animationSpec = tween(220)))
                                    .togetherWith(slideOutHorizontally(animationSpec = tween(180)) { -it / 6 } + fadeOut(animationSpec = tween(160)))
                            } else {
                                (slideInHorizontally(animationSpec = tween(220)) { -it / 4 } + fadeIn(animationSpec = tween(220)))
                                    .togetherWith(slideOutHorizontally(animationSpec = tween(180)) { it / 6 } + fadeOut(animationSpec = tween(160)))
                            }
                            transform.using(
                                SizeTransform(clip = true) { _, _ -> tween(220) },
                            )
                        },
                        label = "settingsPageTransition",
                    ) { targetPage ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .nestedScroll(SettingsContentScroll)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            when (targetPage) {
                                SettingsPage.HOME -> SettingsHomeList(
                                    onOpenPage = onOpenPage,
                                )
                                SettingsPage.APPEARANCE -> AppearanceSettings(
                                    settings, onSetTheme, onSetLanguage, onSetAccentColor, onSetBackgroundColor,
                                    onSetFontSize, onResetThemeColors, onSetAppIcon,
                                )
                                SettingsPage.CALENDAR -> CalendarSettings(
                                    settings, calendars, onSetWeekStart, onSetTimeFormat,
                                    onSetTimelineMode, onSetShowPastEvents, onSetDefaultReminder, onUpdateCalendar,
                                )
                                SettingsPage.NOTIFICATIONS -> NotificationSettings(
                                    settings = settings,
                                    deliveryStatusProvider = deliveryStatusProvider,
                                    onSetHideLockScreen = onSetHideLockScreen,
                                )
                                SettingsPage.SYNC -> syncContent()
                                SettingsPage.DATA_PRIVACY -> DataPrivacySettings(
                                    calendars = calendars,
                                    calendarEventCounts = calendarEventCounts,
                                    onExportEncryptedBackup = onExportEncryptedBackup,
                                    onExportIcsConfirmed = onExportIcsConfirmed,
                                    onExportCalendarIcsConfirmed = onExportCalendarIcsConfirmed,
                                    onImportIcs = onImportIcs,
                                    onRestoreBackup = onRestoreBackup,
                                )
                                SettingsPage.ABOUT -> AboutSettings()
                            }
                        }
                    }
                }

                // Overlay snackbars at the bottom so transient status messages never jump the sheet height.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    snackbarHost()
                }
            }
        }
    }
}

// Let the handle move the sheet while downward pulls inside the list stay with the list.
private object SettingsContentScroll : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(x = 0f, y = available.y.coerceAtLeast(0f))

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(x = 0f, y = available.y.coerceAtLeast(0f))
}

private val AppSettings.hasCustomThemeColors: Boolean
    get() = accentColorArgb != null || lightBackgroundColorArgb != null || darkBackgroundColorArgb != null

@Composable
private fun SettingsTopBar(
    page: SettingsPage,
    showBack: Boolean,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_top_bar")
            .padding(start = if (showBack) 4.dp else 16.dp, end = 16.dp, bottom = 4.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showBack) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_back_cd),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = stringResource(page.titleRes),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SettingsSectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

private data class SettingsCategoryItem(
    val page: SettingsPage,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
)

@Composable
private fun ThemePreference.localizedLabel(): String = when (this) {
    ThemePreference.DARK -> stringResource(R.string.settings_theme_dark)
    ThemePreference.LIGHT -> stringResource(R.string.settings_theme_light)
    ThemePreference.SYSTEM -> stringResource(R.string.settings_theme_system)
}

@Composable
private fun AppLanguage.localizedLabel(): String = when (this) {
    AppLanguage.SYSTEM -> stringResource(R.string.settings_language_system)
    AppLanguage.ENGLISH -> stringResource(R.string.settings_language_english)
    AppLanguage.RUSSIAN -> stringResource(R.string.settings_language_russian)
}

@Composable
private fun AppIconStyle.localizedLabel(): String = when (this) {
    AppIconStyle.SCHEDULE -> stringResource(R.string.settings_app_icon_style_schedule)
    AppIconStyle.DOTS -> stringResource(R.string.settings_app_icon_style_dots)
}

@Composable
private fun AppIconBackground.localizedLabel(): String = when (this) {
    AppIconBackground.DEEP_TEAL -> stringResource(R.string.settings_app_icon_bg_deep_teal)
    AppIconBackground.CHARCOAL -> stringResource(R.string.settings_app_icon_bg_charcoal)
    AppIconBackground.BLACK -> stringResource(R.string.settings_app_icon_bg_black)
    AppIconBackground.SLATE -> stringResource(R.string.settings_app_icon_bg_slate)
    AppIconBackground.FOREST -> stringResource(R.string.settings_app_icon_bg_forest)
    AppIconBackground.BURGUNDY -> stringResource(R.string.settings_app_icon_bg_burgundy)
    AppIconBackground.LIGHT -> stringResource(R.string.settings_app_icon_bg_light)
}

@Composable
private fun AppIconColor.localizedLabel(): String = when (this) {
    AppIconColor.MINT -> stringResource(R.string.settings_app_icon_color_mint)
    AppIconColor.LIME -> stringResource(R.string.settings_app_icon_color_lime)
    AppIconColor.GREEN -> stringResource(R.string.settings_app_icon_color_green)
    AppIconColor.TEAL -> stringResource(R.string.settings_app_icon_color_teal)
    AppIconColor.CYAN -> stringResource(R.string.settings_app_icon_color_cyan)
    AppIconColor.BLUE -> stringResource(R.string.settings_app_icon_color_blue)
    AppIconColor.INDIGO -> stringResource(R.string.settings_app_icon_color_indigo)
    AppIconColor.VIOLET -> stringResource(R.string.settings_app_icon_color_violet)
    AppIconColor.PINK -> stringResource(R.string.settings_app_icon_color_pink)
    AppIconColor.CORAL -> stringResource(R.string.settings_app_icon_color_coral)
    AppIconColor.ORANGE -> stringResource(R.string.settings_app_icon_color_orange)
    AppIconColor.AMBER -> stringResource(R.string.settings_app_icon_color_amber)
    AppIconColor.MONO -> stringResource(R.string.settings_app_icon_color_mono)
}

private data class AppIconPreset(
    @StringRes val labelRes: Int,
    val background: AppIconBackground,
    val color: AppIconColor,
)

private val QuickAppIconPresets = listOf(
    AppIconPreset(R.string.settings_app_icon_feyrel, AppIconBackground.DEEP_TEAL, AppIconColor.MINT),
    AppIconPreset(R.string.settings_app_icon_lime_dark, AppIconBackground.CHARCOAL, AppIconColor.LIME),
    AppIconPreset(R.string.settings_app_icon_sky_dark, AppIconBackground.CHARCOAL, AppIconColor.BLUE),
    AppIconPreset(R.string.settings_app_icon_teal_dark, AppIconBackground.CHARCOAL, AppIconColor.TEAL),
    AppIconPreset(R.string.settings_app_icon_violet_dark, AppIconBackground.CHARCOAL, AppIconColor.VIOLET),
    AppIconPreset(R.string.settings_app_icon_mono_dark, AppIconBackground.BLACK, AppIconColor.MONO),
    AppIconPreset(R.string.settings_app_icon_mono_light, AppIconBackground.LIGHT, AppIconColor.MONO),
)

@Composable
private fun SettingsHomeList(
    onOpenPage: (SettingsPage) -> Unit,
) {
    val categories = listOf(
        SettingsCategoryItem(
            page = SettingsPage.APPEARANCE,
            title = stringResource(SettingsPage.APPEARANCE.titleRes),
            subtitle = stringResource(R.string.settings_appearance_subtitle),
            icon = Icons.Default.Palette,
        ),
        SettingsCategoryItem(
            page = SettingsPage.CALENDAR,
            title = stringResource(SettingsPage.CALENDAR.titleRes),
            subtitle = stringResource(R.string.settings_calendar_subtitle),
            icon = Icons.Default.CalendarMonth,
        ),
        SettingsCategoryItem(
            page = SettingsPage.NOTIFICATIONS,
            title = stringResource(SettingsPage.NOTIFICATIONS.titleRes),
            subtitle = stringResource(R.string.settings_notifications_subtitle),
            icon = Icons.Default.Notifications,
        ),
        SettingsCategoryItem(
            page = SettingsPage.SYNC,
            title = stringResource(R.string.settings_sync_home_title),
            subtitle = stringResource(R.string.settings_sync_subtitle),
            icon = Icons.Default.Sync,
        ),
        SettingsCategoryItem(
            page = SettingsPage.DATA_PRIVACY,
            title = stringResource(SettingsPage.DATA_PRIVACY.titleRes),
            subtitle = stringResource(R.string.settings_data_privacy_subtitle),
            icon = Icons.Default.Security,
        ),
        SettingsCategoryItem(
            page = SettingsPage.ABOUT,
            title = stringResource(SettingsPage.ABOUT.titleRes),
            subtitle = stringResource(R.string.settings_about_subtitle),
            icon = Icons.Default.Info,
        ),
    )

    SettingsCategoryGroup(items = categories, onOpenPage = onOpenPage)
}

@Composable
private fun SettingsCategoryGroup(
    items: List<SettingsCategoryItem>,
    onOpenPage: (SettingsPage) -> Unit,
) {
    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 62.dp, end = 12.dp),
                        thickness = 0.5.dp,
                        color = dividerColor,
                    )
                }
                SettingsCategoryRow(
                    icon = item.icon,
                    title = item.title,
                    subtitle = item.subtitle,
                    onClick = { onOpenPage(item.page) },
                )
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            modifier = Modifier.size(38.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings(
    settings: AppSettings,
    onSetTheme: (ThemePreference) -> Unit,
    onSetLanguage: (AppLanguage) -> Unit,
    onSetAccentColor: (Long?) -> Unit,
    onSetBackgroundColor: (Long?) -> Unit,
    onSetFontSize: (AppFontSize) -> Unit,
    onResetThemeColors: () -> Unit,
    onSetAppIcon: (AppIconConfig) -> Unit,
) {
    val darkTheme = settings.theme.usesDarkTheme()
    val backgroundColorArgb = settings.backgroundColorArgb(darkTheme)
    val currentBg = MaterialTheme.colorScheme.background
    val rawAccent = settings.accentColorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
    val lowContrast = contrastRatio(rawAccent, currentBg) < 3.2f

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(title = stringResource(R.string.settings_section_theme_scale)) {
            Text(stringResource(R.string.settings_theme_mode), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePreference.entries.forEach { pref ->
                    val icon = when (pref) {
                        ThemePreference.DARK -> Icons.Default.DarkMode
                        ThemePreference.LIGHT -> Icons.Default.LightMode
                        ThemePreference.SYSTEM -> null
                    }
                    FilterChip(
                        selected = settings.theme == pref,
                        onClick = { onSetTheme(pref) },
                        leadingIcon = icon?.let { image ->
                            { Icon(imageVector = image, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        },
                        label = { Text(pref.localizedLabel()) },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Text(stringResource(R.string.settings_ui_scale), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppFontSize.entries.forEach { size ->
                    FilterChip(
                        selected = settings.fontSize == size,
                        onClick = { onSetFontSize(size) },
                        label = { Text("${size.percent}%") },
                    )
                }
            }
        }

        SettingsSectionCard(title = stringResource(R.string.settings_section_language)) {
            Text(stringResource(R.string.settings_language_label), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = settings.language == language,
                        onClick = { onSetLanguage(language) },
                        label = { Text(language.localizedLabel()) },
                    )
                }
            }
        }

        SettingsSectionCard(title = stringResource(R.string.settings_section_colors)) {
            Text(stringResource(R.string.settings_accent_color), style = MaterialTheme.typography.labelLarge)
            CenteredColorPalette(
                presets = AccentPresets,
                selectedArgb = settings.accentColorArgb ?: defaultAccentArgb(darkTheme),
                onSelect = { onSetAccentColor(it) },
                labelPrefix = stringResource(R.string.settings_accent_prefix),
                defaultArgb = MaterialTheme.colorScheme.primary.toArgb().toLong() and 0xFFFFFFFFL,
                customDialogTitle = stringResource(R.string.color_custom_accent),
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            val bgPresets = if (darkTheme) DarkBackgroundPresets else LightBackgroundPresets
            Text(stringResource(R.string.settings_background_color), style = MaterialTheme.typography.labelLarge)
            CenteredColorPalette(
                presets = bgPresets,
                selectedArgb = backgroundColorArgb ?: defaultBackgroundArgb(darkTheme),
                onSelect = { onSetBackgroundColor(it) },
                labelPrefix = stringResource(R.string.settings_background_prefix),
                defaultArgb = currentBg.toArgb().toLong() and 0xFFFFFFFFL,
                customDialogTitle = stringResource(R.string.color_custom_background),
            )

            if (lowContrast) {
                Text(
                    text = stringResource(R.string.settings_low_contrast_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            TextButton(
                onClick = onResetThemeColors,
                enabled = settings.hasCustomThemeColors,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(stringResource(R.string.settings_reset_theme_colors))
            }
        }

        SettingsSectionCard(title = stringResource(R.string.settings_section_app_icon)) {
            var draftIcon by remember(settings.appIcon) { mutableStateOf(settings.appIcon) }
            val hasPendingIconChange = draftIcon != settings.appIcon

            // Live preview of the draft style + background + symbol color, with Apply button.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconPreviewBox(
                    icon = draftIcon,
                    size = 56.dp,
                    cornerRadius = 15.dp,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${draftIcon.style.localizedLabel()} · ${draftIcon.background.localizedLabel()}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = draftIcon.color.localizedLabel(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = { onSetAppIcon(draftIcon) },
                    enabled = hasPendingIconChange,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.action_apply))
                }
            }
            Text(
                text = stringResource(R.string.settings_app_icon_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            // Icon drawing style: Lines vs Dots.
            Text(stringResource(R.string.settings_app_icon_style), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppIconStyle.entries.forEach { style ->
                    FilterChip(
                        selected = draftIcon.style == style,
                        onClick = { draftIcon = draftIcon.copy(style = style) },
                        label = { Text(style.localizedLabel()) },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            // Show presets in the selected style, wrapping on narrow screens.
            Text(stringResource(R.string.settings_app_icon_presets), style = MaterialTheme.typography.labelLarge)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                QuickAppIconPresets.forEach { preset ->
                    val option = draftIcon.copy(background = preset.background, color = preset.color)
                    val isSelected = draftIcon.background == preset.background && draftIcon.color == preset.color
                    val label = stringResource(preset.labelRes)
                    val cd = if (isSelected) {
                        stringResource(R.string.settings_app_icon_selected_cd, label)
                    } else {
                        stringResource(R.string.settings_app_icon_unselected_cd, label)
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Transparent,
                        border = BorderStroke(
                            width = if (isSelected) 2.dp else 0.75.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                            },
                        ),
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .semantics {
                                contentDescription = cd
                                selected = isSelected
                            }
                            .clickable(role = Role.RadioButton) { draftIcon = option },
                    ) {
                        Box(modifier = Modifier.padding(2.dp)) {
                            AppIconPreviewBox(
                                icon = option,
                                size = 34.dp,
                                cornerRadius = 10.dp,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Text(stringResource(R.string.settings_app_icon_symbol_color), style = MaterialTheme.typography.labelLarge)
            val iconColorPresets = AppIconColor.QuickSwatches.map { iconColor ->
                NamedColorPreset(iconColor.localizedLabel(), iconColor.argbFor(draftIcon.background))
            }
            CenteredColorPalette(
                presets = iconColorPresets,
                selectedArgb = draftIcon.foregroundArgb,
                onSelect = { argb ->
                    draftIcon = draftIcon.copy(color = AppIconColor.closestTo(argb, draftIcon.background))
                },
                labelPrefix = stringResource(R.string.settings_app_icon_color_prefix),
                defaultArgb = AppIconConfig.Default.foregroundArgb,
                customDialogTitle = stringResource(R.string.color_custom_icon),
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Text(stringResource(R.string.settings_app_icon_background), style = MaterialTheme.typography.labelLarge)
            val iconBgPresets = AppIconBackground.QuickSwatches.map { bg ->
                NamedColorPreset(bg.localizedLabel(), bg.argb)
            }
            CenteredColorPalette(
                presets = iconBgPresets,
                selectedArgb = draftIcon.backgroundArgb,
                onSelect = { argb ->
                    draftIcon = draftIcon.copy(background = AppIconBackground.closestTo(argb))
                },
                labelPrefix = stringResource(R.string.settings_app_icon_bg_prefix),
                defaultArgb = AppIconConfig.Default.backgroundArgb,
                customDialogTitle = stringResource(R.string.color_custom_icon_background),
            )

            val iconWithDefaultColors = AppIconConfig.Default.copy(style = draftIcon.style)
            TextButton(
                onClick = { draftIcon = iconWithDefaultColors },
                enabled = draftIcon != iconWithDefaultColors,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(stringResource(R.string.settings_reset_app_icon))
            }
        }
    }
}

@Composable
private fun AppIconPreviewBox(
    icon: AppIconConfig,
    size: androidx.compose.ui.unit.Dp,
    cornerRadius: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(icon.backgroundArgb)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(
                when (icon.style) {
                    AppIconStyle.SCHEDULE -> R.drawable.ic_launcher_foreground
                    AppIconStyle.DOTS -> R.drawable.ic_launcher_foreground_classic_dots
                }
            ),
            contentDescription = null,
            tint = Color(icon.foregroundArgb),
            modifier = Modifier
                .fillMaxSize()
                .scale(1.5f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarSettings(
    settings: AppSettings,
    calendars: List<CalendarAccount>,
    onSetWeekStart: (DayOfWeek) -> Unit,
    onSetTimeFormat: (TimeFormatPreference) -> Unit,
    onSetTimelineMode: (TimelineMode) -> Unit,
    onSetShowPastEvents: (Boolean) -> Unit,
    onSetDefaultReminder: (Int) -> Unit,
    onUpdateCalendar: (CalendarAccount) -> Unit,
) {
    val context = LocalContext.current
    var expandedCalendarId by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(title = stringResource(R.string.settings_section_layout)) {
            Text(stringResource(R.string.settings_week_starts_on), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    DayOfWeek.MONDAY to stringResource(R.string.settings_week_monday),
                    DayOfWeek.SUNDAY to stringResource(R.string.settings_week_sunday),
                ).forEach { (dow, label) ->
                    FilterChip(
                        selected = settings.weekStartDay == dow,
                        onClick = { onSetWeekStart(dow) },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Text(stringResource(R.string.settings_time_format), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeFormatPreference.entries.forEach { format ->
                    val label = if (format.is24Hour) {
                        stringResource(R.string.settings_time_format_24h)
                    } else {
                        stringResource(R.string.settings_time_format_12h)
                    }
                    FilterChip(
                        selected = settings.timeFormat == format,
                        onClick = { onSetTimeFormat(format) },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Text(stringResource(R.string.settings_week_view_timeline), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    TimelineMode.SEVEN_DAY to stringResource(R.string.settings_timeline_7_days),
                    TimelineMode.THREE_DAY to stringResource(R.string.settings_timeline_3_days),
                ).forEach { (mode, label) ->
                    FilterChip(
                        selected = settings.timelineMode == mode,
                        onClick = { onSetTimelineMode(mode) },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .toggleable(
                        value = settings.showPastEvents,
                        role = Role.Switch,
                        onValueChange = onSetShowPastEvents,
                    )
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.settings_show_past_events_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        stringResource(R.string.settings_show_past_events_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.showPastEvents,
                    onCheckedChange = null,
                )
            }
        }

        SettingsSectionCard(title = stringResource(R.string.settings_section_events)) {
            Text(stringResource(R.string.settings_default_reminder_form), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    0 to stringResource(R.string.label_none),
                    5 to stringResource(R.string.reminder_short_minutes, 5),
                    10 to stringResource(R.string.reminder_short_minutes, 10),
                    15 to stringResource(R.string.reminder_short_minutes, 15),
                    30 to stringResource(R.string.reminder_short_minutes, 30),
                    60 to stringResource(R.string.reminder_short_hours, 1),
                ).forEach { (m, label) ->
                    FilterChip(
                        selected = settings.defaultReminderMinutes == m,
                        onClick = { onSetDefaultReminder(m) },
                        label = { Text(label) },
                    )
                }
            }

            if (calendars.isNotEmpty()) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f),
                )

                Text(stringResource(R.string.settings_default_duration_by_calendar), style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    calendars.forEach { cal ->
                        val calDisplayName = cal.localizedDisplayName(context)
                        val expanded = expandedCalendarId == cal.id
                        val durationCd = stringResource(R.string.settings_set_duration_for_cd, calDisplayName)
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) {
                                        expandedCalendarId = if (expanded) null else cal.id
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                                    .semantics {
                                        contentDescription = durationCd
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(Color(cal.colorArgb)),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = calDisplayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatEventDuration(context, cal.defaultDurationMinutes),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (expanded) {
                                DefaultDurationSelector(
                                    selectedMinutes = cal.defaultDurationMinutes,
                                    onSelect = { mins ->
                                        onUpdateCalendar(cal.copy(defaultDurationMinutes = mins))
                                    },
                                    label = null,
                                    modifier = Modifier.padding(start = 22.dp, bottom = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationSettings(
    settings: AppSettings,
    deliveryStatusProvider: (() -> ReminderDeliveryStatus)?,
    onSetHideLockScreen: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val readDeliveryStatus = remember(context, deliveryStatusProvider) {
        deliveryStatusProvider ?: { ReminderDeliveryStatus.read(context) }
    }
    var deliveryStatus by remember(readDeliveryStatus) { mutableStateOf(readDeliveryStatus()) }

    DisposableEffect(lifecycleOwner, readDeliveryStatus) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                deliveryStatus = readDeliveryStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        deliveryStatus = readDeliveryStatus()
        if (!granted) {
            ReminderDeliveryStatus.openNotificationSettings(context)
        }
    }

    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(title = stringResource(R.string.settings_section_delivery)) {
            DeliveryStatusRow(
                title = stringResource(R.string.settings_notif_permission_title),
                subtitle = stringResource(
                    if (deliveryStatus.notificationsEnabled) {
                        R.string.settings_notif_permission_allowed_sub
                    } else {
                        R.string.settings_notif_permission_disabled_sub
                    },
                ),
                statusLabel = stringResource(
                    if (deliveryStatus.notificationsEnabled) {
                        R.string.settings_delivery_status_allowed
                    } else {
                        R.string.settings_delivery_status_disabled
                    },
                ),
                isHealthy = deliveryStatus.notificationsEnabled,
                onClick = {
                    if (!deliveryStatus.notificationsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        ReminderDeliveryStatus.openNotificationSettings(context)
                    }
                },
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                DeliveryStatusRow(
                    title = stringResource(R.string.settings_exact_alarms_title),
                    subtitle = stringResource(R.string.settings_exact_alarms_sub),
                    statusLabel = stringResource(
                        if (deliveryStatus.exactAlarmsAllowed) {
                            R.string.settings_delivery_status_allowed
                        } else {
                            R.string.settings_delivery_status_restricted
                        },
                    ),
                    isHealthy = deliveryStatus.exactAlarmsAllowed,
                    onClick = { ReminderDeliveryStatus.openExactAlarmSettings(context) },
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            DeliveryStatusRow(
                title = stringResource(R.string.settings_battery_title),
                subtitle = stringResource(
                    if (deliveryStatus.batteryUnrestricted) {
                        R.string.settings_battery_unrestricted_sub
                    } else {
                        R.string.settings_battery_optimized_sub
                    },
                ),
                statusLabel = stringResource(
                    if (deliveryStatus.batteryUnrestricted) {
                        R.string.settings_delivery_status_unrestricted
                    } else {
                        R.string.settings_delivery_status_optimized
                    },
                ),
                isHealthy = deliveryStatus.batteryUnrestricted,
                onClick = { ReminderDeliveryStatus.openBatterySettings(context) },
            )

            Text(
                text = stringResource(R.string.settings_delivery_oem_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsSectionCard(title = stringResource(R.string.settings_section_privacy)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .toggleable(
                        value = settings.hideNotificationDetailsOnLockScreen,
                        role = Role.Switch,
                        onValueChange = onSetHideLockScreen,
                    )
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.settings_hide_lockscreen_title),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        stringResource(R.string.settings_hide_lockscreen_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.hideNotificationDetailsOnLockScreen,
                    onCheckedChange = null,
                )
            }
        }
    }
}

@Composable
private fun DeliveryStatusRow(
    title: String,
    subtitle: String,
    statusLabel: String,
    isHealthy: Boolean,
    onClick: () -> Unit,
) {
    val badgeBg = if (isHealthy) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val badgeFg = if (isHealthy) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Surface(
                    color = badgeBg,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun DataPrivacySettings(
    calendars: List<CalendarAccount>,
    calendarEventCounts: Map<String, Int>,
    onExportEncryptedBackup: (String) -> Unit,
    onExportIcsConfirmed: () -> Unit,
    onExportCalendarIcsConfirmed: (CalendarAccount) -> Unit,
    onImportIcs: () -> Unit,
    onRestoreBackup: () -> Unit,
) {
    val context = LocalContext.current
    var showEncryptedBackupDialog by remember { mutableStateOf(false) }
    var backupPassphrase by remember { mutableStateOf("") }
    var backupPassConfirm by remember { mutableStateOf("") }
    var backupPassError by remember { mutableStateOf<String?>(null) }

    if (showEncryptedBackupDialog) {
        AppAlertDialog(
            onDismissRequest = {
                showEncryptedBackupDialog = false
                backupPassphrase = ""
                backupPassConfirm = ""
                backupPassError = null
            },
            title = { Text(stringResource(R.string.settings_backup_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.settings_backup_dialog_body),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = backupPassphrase,
                        onValueChange = { backupPassphrase = it; backupPassError = null },
                        label = { Text(stringResource(R.string.settings_backup_passphrase_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = backupPassConfirm,
                        onValueChange = { backupPassConfirm = it; backupPassError = null },
                        label = { Text(stringResource(R.string.settings_backup_passphrase_confirm_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    backupPassError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        backupPassphrase.length < 8 ->
                            backupPassError = context.getString(R.string.settings_backup_passphrase_min_error)
                        backupPassphrase != backupPassConfirm ->
                            backupPassError = context.getString(R.string.settings_backup_passphrase_mismatch_error)
                        else -> {
                            val pass = backupPassphrase
                            showEncryptedBackupDialog = false
                            backupPassphrase = ""
                            backupPassConfirm = ""
                            backupPassError = null
                            onExportEncryptedBackup(pass)
                        }
                    }
                }) { Text(stringResource(R.string.settings_choose_destination)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showEncryptedBackupDialog = false
                    backupPassphrase = ""
                    backupPassConfirm = ""
                    backupPassError = null
                }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    val dividerColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionCard(title = stringResource(R.string.settings_section_backup_transfer)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_backup_encrypted_label),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { showEncryptedBackupDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) { Text(stringResource(R.string.settings_backup_create_button)) }
                    OutlinedButton(
                        onClick = onRestoreBackup,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) { Text(stringResource(R.string.settings_backup_restore_button)) }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_backup_ics_label),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                val hasAnyEvents = calendarEventCounts.values.any { it > 0 }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onImportIcs,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) { Text(stringResource(R.string.settings_ics_import_button)) }
                    OutlinedButton(
                        onClick = onExportIcsConfirmed,
                        enabled = hasAnyEvents,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_ics_export_all_button),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (calendars.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.settings_ics_export_by_calendar),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        calendars.forEach { cal ->
                            val calDisplayName = cal.localizedDisplayName(context)
                            val hasEvents = (calendarEventCounts[cal.id] ?: 0) > 0
                            val exportCd = if (hasEvents) {
                                stringResource(R.string.settings_ics_export_calendar_cd, calDisplayName)
                            } else {
                                stringResource(R.string.settings_ics_export_calendar_empty_cd, calDisplayName)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = hasEvents, role = Role.Button) {
                                        onExportCalendarIcsConfirmed(cal)
                                    }
                                    .padding(vertical = 8.dp, horizontal = 4.dp)
                                    .semantics {
                                        contentDescription = exportCd
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(Color(cal.colorArgb).copy(alpha = if (hasEvents) 1f else 0.45f)),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = calDisplayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (hasEvents) MaterialTheme.colorScheme.onSurface else mutedColor,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (hasEvents) R.string.settings_ics_export_button
                                        else R.string.settings_ics_export_empty_label,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (hasEvents) MaterialTheme.colorScheme.primary else mutedColor,
                                )
                                if (hasEvents) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.settings_offline_footer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
