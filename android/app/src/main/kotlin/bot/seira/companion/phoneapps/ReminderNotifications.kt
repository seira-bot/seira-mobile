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
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import bot.seira.companion.MainActivity
import bot.seira.companion.R
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderAlert
import bot.seira.companion.notifications.NotificationText
import bot.seira.companion.shortcuts.BotIcons

/** Shows a due reminder. An alarm repeats its sound until the person acts on it. */
internal open class ReminderNotifications(private val context: Context) {
    open fun enabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Android 14 and later let the person decide. Without it a locked phone shows the call only as a notification. */
    open fun fullScreenAllowed(): Boolean =
        Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true

    open fun show(reminder: PhoneReminder, late: Boolean) = post(reminder.id, build(reminder, late))

    open fun ring(call: PhoneReminder) = post(call.id, buildRing(call, callerName(context, call)))

    /** Android can keep the ring notification after the app process exits. */
    fun postedRingAt(id: String): Long? = context.getSystemService(NotificationManager::class.java)
        ?.activeNotifications?.firstOrNull {
            it.tag == id && it.id == NOTIFICATION_ID && it.notification.channelId == CALLS
        }?.postTime

    open fun missedCall(call: PhoneReminder) = post(
        call.id,
        build(
            call.copy(title = context.getString(R.string.phone_call_missed, callerName(context, call)), notes = call.title),
            late = true,
        ),
    )

    @SuppressLint("MissingPermission")
    private fun post(id: String, notification: Notification) {
        if (enabled()) NotificationManagerCompat.from(context).notify(id, NOTIFICATION_ID, notification)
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
            .addAction(0, context.getString(R.string.phone_apps_done), action(ReminderReceiver.ACTION_DONE, reminder))
            .addAction(0, context.getString(R.string.phone_apps_snooze), action(ReminderReceiver.ACTION_SNOOZE, reminder))
        reminder.due?.let { builder.setWhen(it).setShowWhen(true) }
        reminder.notes?.let {
            builder.setContentText(NotificationText.anchored(it))
                .setStyle(NotificationCompat.BigTextStyle().bigText(NotificationText.anchored(it)))
        }
        if (rings) builder.setTimeoutAfter(RING_MS)
        return builder.build().apply { if (rings) flags = flags or Notification.FLAG_INSISTENT }
    }

    /** The incoming call of Android, with Answer and Decline. A locked phone opens the ring screen. */
    internal fun buildRing(call: PhoneReminder, caller: String): Notification {
        val person = Person.Builder()
            .setName(caller)
            .setIcon(IconCompat.createWithBitmap(BotIcons.circle(null, caller, null)))
            .setImportant(true)
            .build()
        val channel = callChannel()
        val incoming = context.getString(R.string.phone_call_incoming)
        val publicVersion = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(NotificationText.anchored(caller))
            .setContentText(incoming)
            .build()
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentText(NotificationText.anchored(call.title))
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    person,
                    action(ReminderReceiver.ACTION_DONE, call),
                    callScreen(IncomingCallActivity.ACTION_ANSWER, call),
                ),
            )
            .setFullScreenIntent(callScreen(IncomingCallActivity.ACTION_RING, call), true)
            .setContentIntent(callScreen(IncomingCallActivity.ACTION_RING, call))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setTimeoutAfter(ReminderCenter.RING_MS)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT }
    }

    private fun callScreen(action: String, call: PhoneReminder): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        IncomingCallActivity.intent(context, action, call),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(name: String, reminder: PhoneReminder): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java).setAction(name)
            .setData(reminderUri(reminder.id, reminder.due.takeIf { reminder.alert == ReminderAlert.CALL })),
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

    private fun callChannel(): String {
        create(
            NotificationChannel(CALLS, context.getString(R.string.phone_call_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 1_000, 1_000)
            },
        )
        return CALLS
    }

    private fun create(channel: NotificationChannel) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    companion object {
        const val REMINDERS = "phone_reminders"
        const val ALARMS = "phone_alarms"
        const val CALLS = "phone_calls"
        const val NOTIFICATION_ID = 41
        private const val RING_MS = 10 * 60_000L
    }
}
