package org.feyrel.calendar

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

internal fun createCalendarComposeRule() = run {
    // Register the Compose host in Robolectric without shipping it in either APK.
    val app = RuntimeEnvironment.getApplication()
    shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    createAndroidComposeRule<ComponentActivity>()
}
