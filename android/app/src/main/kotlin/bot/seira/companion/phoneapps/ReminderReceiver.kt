package bot.seira.companion.phoneapps

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import bot.seira.companion.SeiraApp

/** The alarm, the buttons of a reminder, and the system events that drop or move alarms. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminders = (context.applicationContext as? SeiraApp)?.phoneApps?.reminders ?: return
        handle(reminders, intent)
    }

    internal fun handle(reminders: ReminderCenter, intent: Intent) {
        val id = intent.data?.lastPathSegment
        when (intent.action) {
            ACTION_DONE -> id?.let(reminders::done)
            ACTION_SNOOZE -> id?.let(reminders::snooze)
            ACTION_MISSED -> id?.let(reminders::missed)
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
