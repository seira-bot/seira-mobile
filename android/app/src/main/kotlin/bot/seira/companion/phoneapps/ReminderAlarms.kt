package bot.seira.companion.phoneapps

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import bot.seira.companion.MainActivity
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderAlert

/** One system alarm, for the reminder that alerts next. */
internal open class ReminderAlarms(private val context: Context) {
    private val manager: AlarmManager? get() = context.getSystemService(AlarmManager::class.java)

    /** Android 12 and later ask the person before an app may set exact alarms. */
    open fun exactAllowed(): Boolean = Build.VERSION.SDK_INT < 31 || manager?.canScheduleExactAlarms() == true

    open fun schedule(next: PhoneReminder?) {
        val manager = manager ?: return
        val at = next?.pendingAlert
        if (at == null) {
            manager.cancel(fire())
            return
        }
        try {
            when {
                !exactAllowed() -> manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire())
                next.alert == ReminderAlert.NOTIFICATION -> manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire())
                else -> manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, open()), fire())
            }
        } catch (_: SecurityException) {
            // The person can take the exact-alarm access back between the check and the call.
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire())
        }
    }

    /** Ends the ring of a call also when the process is gone by then. */
    open fun scheduleRingEnd(id: String, due: Long, at: Long) {
        val manager = manager ?: return
        try {
            if (exactAllowed()) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ringEnd(id, due))
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ringEnd(id, due))
            }
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ringEnd(id, due))
        }
    }

    open fun cancelRingEnd(id: String, due: Long) {
        manager?.cancel(ringEnd(id, due))
    }

    private fun ringEnd(id: String, due: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java)
            .setAction(ReminderReceiver.ACTION_MISSED)
            .setData(reminderUri(id, due)),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun fire(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_DUE).setData(Uri.parse("seira://reminder/due")),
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
}
