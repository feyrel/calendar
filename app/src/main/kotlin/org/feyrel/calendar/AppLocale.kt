package org.feyrel.calendar

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import org.feyrel.calendar.data.prefs.AppLanguage
import org.feyrel.calendar.data.prefs.AppSettingsStore
import java.util.Locale

private fun isSupportedLanguage(locale: Locale): Boolean =
    when (locale.language.lowercase(Locale.ROOT)) {
        "en", "ru" -> true
        else -> false
    }

fun normalizeSupportedLocale(locale: Locale): Locale =
    if (isSupportedLanguage(locale)) locale else Locale.ENGLISH

fun systemDefaultLocale(): Locale {
    val locales = Resources.getSystem().configuration.locales
    val primary = if (!locales.isEmpty) locales[0] else Locale.getDefault()
    return normalizeSupportedLocale(primary)
}

fun resolveLocale(language: AppLanguage, fallback: Locale = systemDefaultLocale()): Locale =
    when (val tag = language.tag) {
        null -> normalizeSupportedLocale(fallback)
        else -> Locale.forLanguageTag(tag)
    }

fun activeLocale(context: Context): Locale {
    val locales = context.resources.configuration.locales
    val primary = if (!locales.isEmpty) locales[0] else Locale.getDefault()
    return normalizeSupportedLocale(primary)
}

@Composable
fun rememberActiveLocale(): Locale {
    val configuration = LocalConfiguration.current
    val primary = configuration.locales.get(0) ?: Locale.getDefault()
    return normalizeSupportedLocale(primary)
}

fun applyAppLanguage(context: Context, language: AppLanguage) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
        val target = if (language.tag == null) {
            LocaleList.getEmptyLocaleList()
        } else {
            LocaleList.forLanguageTags(language.tag)
        }
        if (localeManager.applicationLocales != target) {
            localeManager.applicationLocales = target
        }
    }
}

fun readSystemAppLanguage(context: Context): AppLanguage? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val localeManager = context.getSystemService(LocaleManager::class.java) ?: return null
    val locales = localeManager.applicationLocales
    if (locales.isEmpty) return AppLanguage.SYSTEM
    return when (locales[0]?.language) {
        "ru" -> AppLanguage.RUSSIAN
        "en" -> AppLanguage.ENGLISH
        else -> AppLanguage.SYSTEM
    }
}

fun wrapContextForLocale(base: Context, sdkInt: Int = Build.VERSION.SDK_INT): Context {
    val locales = base.resources.configuration.locales
    val primary = if (!locales.isEmpty) locales[0] else Locale.getDefault()
    val targetLocale = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
        if (isSupportedLanguage(primary)) return base else Locale.ENGLISH
    } else {
        when (val tag = AppSettingsStore.readLanguage(base).tag) {
            null -> if (isSupportedLanguage(primary)) return base else Locale.ENGLISH
            else -> Locale.forLanguageTag(tag)
        }
    }
    val config = Configuration(base.resources.configuration)
    config.setLocale(targetLocale)
    config.setLocales(LocaleList(targetLocale))
    return base.createConfigurationContext(config)
}
