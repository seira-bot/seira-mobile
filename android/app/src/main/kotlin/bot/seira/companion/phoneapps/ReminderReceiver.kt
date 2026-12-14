package bot.seira.companion.phoneapps

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import bot.seira.companion.SeiraApp

private const val DUE_PARAMETER = "due"

internal fun reminderUri(id: String, due: Long? = null): Uri =
    Uri.Builder().scheme("seira").authority("reminder").appendPath(id).apply {
        if (due != null) appendQueryParameter(DUE_PARAMETER, due.toString())
    }.build()

internal fun Uri.reminderDue(): Long? = getQueryParameter(DUE_PARAMETER)?.toLongOrNull()

/** The alarm, the buttons of a reminder, and the system events that drop or move alarms. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = (context.applicationContext as? SeiraApp)?.phoneApps?.reminders ?: return
        handle(reminders, intent)
    }

    internal fun handle(reminders: ReminderCenter, intent: Intent) {
        val uri = intent.data
        val id = uri?.lastPathSegment
        val due = uri?.reminderDue()
        when (intent.action) {
            ACTION_DONE -> if (id != null) reminders.done(id, due)
            ACTION_SNOOZE -> if (id != null) reminders.snooze(id, due)
            ACTION_MISSED -> if (id != null && due != null) reminders.missed(id, due)
            ACTION_DUE,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> reminders.alertDue()
        }
    }

    companion object {
        const val ACTION_DUE = "bot.seira.companion.reminder.DUE"
        const val ACTION_DONE = "bot.seira.companion.reminder.DONE"
        const val ACTION_SNOOZE = "bot.seira.companion.reminder.SNOOZE"
        const val ACTION_MISSED = "bot.seira.companion.reminder.MISSED"
    }
}
