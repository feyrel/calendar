package org.feyrel.calendar.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.feyrel.calendar.CalendarApplication
import org.feyrel.calendar.MainActivity
import org.feyrel.calendar.R
import org.feyrel.calendar.data.prefs.AppSettingsStore
import org.feyrel.calendar.wrapContextForLocale

object ReminderNotifier {
    const val CHANNEL_ID = "feyrel_calendar_reminders"

    fun ensureChannel(context: Context) {
        val localized = wrapContextForLocale(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = localized.getString(R.string.notification_channel_description)
        }
        nm.createNotificationChannel(channel)
    }

    fun notify(context: Context, title: String, timeSummary: String, notificationId: Int): Boolean {
        ensureChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        val hideOnLockScreen = (context.applicationContext as? CalendarApplication)
            ?.settingsStore?.settings?.value?.hideNotificationDetailsOnLockScreen
            ?: AppSettingsStore.readHideNotificationDetailsOnLockScreen(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val localized = wrapContextForLocale(context)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_calendar)
            .setContentTitle(localized.getString(R.string.notification_private_title))
            .setContentText(localized.getString(R.string.notification_private_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_calendar)
            .setContentTitle(title)
            .setContentText(timeSummary)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setVisibility(
                if (hideOnLockScreen) NotificationCompat.VISIBILITY_PRIVATE
                else NotificationCompat.VISIBILITY_PUBLIC,
            )
        if (hideOnLockScreen) {
            builder.setPublicVersion(publicVersion)
        }

        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        return true
    }
}
