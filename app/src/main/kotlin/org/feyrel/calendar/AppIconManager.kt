package org.feyrel.calendar

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import org.feyrel.calendar.data.prefs.AppIconBackground
import org.feyrel.calendar.data.prefs.AppIconColor
import org.feyrel.calendar.data.prefs.AppIconConfig
import org.feyrel.calendar.data.prefs.AppIconStyle

/**
 * Switches the active launcher `<activity-alias>` so the user can change the home-screen
 * icon style and colors from Appearance settings.
 */
object AppIconManager {

    // The old default alias now shows Feyrel. Preserve an explicitly saved Lime choice.
    fun restoreLegacyLimeChoice(context: Context, icon: AppIconConfig) {
        if (icon != AppIconConfig(AppIconStyle.SCHEDULE, AppIconBackground.CHARCOAL, AppIconColor.LIME)) return
        val target = ComponentName(context.packageName, icon.aliasClassName)
        if (!isEffectivelyEnabled(context.packageManager, target, defaultEnabled = false)) {
            apply(context, icon)
        }
    }

    fun apply(context: Context, icon: AppIconConfig) {
        val pm = context.packageManager
        val pkg = context.packageName
        // Enable the target alias first so the launcher always sees an active MAIN/LAUNCHER entry.
        val targetComponent = ComponentName(pkg, icon.aliasClassName)
        if (!isEffectivelyEnabled(pm, targetComponent, defaultEnabled = icon == AppIconConfig.Default)) {
            pm.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }
        AppIconConfig.all.forEach { entry ->
            if (entry != icon) {
                val component = ComponentName(pkg, entry.aliasClassName)
                if (isEffectivelyEnabled(pm, component, defaultEnabled = entry == AppIconConfig.Default)) {
                    pm.setComponentEnabledSetting(
                        component,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }

    private fun isEffectivelyEnabled(
        pm: PackageManager,
        component: ComponentName,
        defaultEnabled: Boolean,
    ): Boolean = when (pm.getComponentEnabledSetting(component)) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
        else -> defaultEnabled
    }
}
