package bot.seira.companion.phoneapps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import bot.seira.companion.MainActivity
import bot.seira.companion.R
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderAlert
import bot.seira.companion.notifications.NotificationText

/** Shows a due reminder. An alarm repeats its sound until the person acts on it. */
internal open class ReminderNotifications(private val context: Context) {
    open fun enabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    @SuppressLint("MissingPermission")
    open fun show(reminder: PhoneReminder, late: Boolean) {
        if (!enabled()) return
        NotificationManagerCompat.from(context).notify(reminder.id, NOTIFICATION_ID, build(reminder, late))
    }

    open fun dismiss(id: String) = NotificationManagerCompat.from(context).cancel(id, NOTIFICATION_ID)

    internal fun build(reminder: PhoneReminder, late: Boolean): Notification {
        val rings = reminder.alert == ReminderAlert.ALARM && !late
        val channel = if (rings) alarmChannel() else reminderChannel()
        val publicVersion = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(context.getString(if (rings) R.string.phone_apps_alarm else R.string.phone_apps_reminder))
            .build()
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(reminder.title))
            .setCategory(if (rings) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(open())
            .addAction(0, context.getString(R.string.phone_apps_done), action(ReminderReceiver.ACTION_DONE, reminder.id))
            .addAction(0, context.getString(R.string.phone_apps_snooze), action(ReminderReceiver.ACTION_SNOOZE, reminder.id))
        reminder.due?.let { builder.setWhen(it).setShowWhen(true) }
        reminder.notes?.let {
            builder.setContentText(NotificationText.anchored(it))
                .setStyle(NotificationCompat.BigTextStyle().bigText(NotificationText.anchored(it)))
        }
        if (rings) builder.setTimeoutAfter(RING_MS)
        return builder.build().apply { if (rings) flags = flags or Notification.FLAG_INSISTENT }
    }

    private fun action(name: String, id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java).setAction(name).setData(Uri.parse("seira://reminder/${Uri.encode(id)}")),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun open(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun reminderChannel(): String {
        create(NotificationChannel(REMINDERS, context.getString(R.string.phone_apps_reminders_channel), NotificationManager.IMPORTANCE_HIGH))
        return REMINDERS
    }

    private fun alarmChannel(): String {
        create(
            NotificationChannel(ALARMS, context.getString(R.string.phone_apps_alarms_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
            },
        )
        return ALARMS
    }

    private fun create(channel: NotificationChannel) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        const val REMINDERS = "phone_reminders"
        const val ALARMS = "phone_alarms"
        const val NOTIFICATION_ID = 41
        private const val RING_MS = 10 * 60_000L
    }
}
