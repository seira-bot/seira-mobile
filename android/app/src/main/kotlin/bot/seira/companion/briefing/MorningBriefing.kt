package bot.seira.companion.briefing

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import bot.seira.companion.MainActivity
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One inexact alarm for the next morning brief. A new alarm replaces the old one. */
open class MorningAlarms(private val context: Context) : MorningAlarmSink {
    override fun schedule(at: Long) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        manager.setAndAllowWhileIdle(AlarmManager.RTC, at, pending())
    }

    override fun cancel() {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        manager.cancel(pending())
    }

    private fun pending(): PendingIntent {
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm")
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val ACTION_ALARM = "bot.seira.companion.action.MORNING_ALARM"
    }
}

/** Posts "Your morning is ready" when the alarm fires. Not exported: only this app's alarm reaches it. */
class MorningBriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MorningAlarms.ACTION_ALARM) return
        MorningNotification.post(context.applicationContext)
        val app = context.applicationContext as? SeiraApp ?: return
        app.appScope.launch { app.briefing.refresh() }
    }
}

object MorningNotification {
    const val CHANNEL_ID = "morning_briefing"
    const val NOTIFICATION_ID = 4103
    const val ACTION_OPEN = "bot.seira.companion.action.OPEN_BRIEFING"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        if (system.getNotificationChannel(CHANNEL_ID) != null) return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.morning_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = context.getString(R.string.morning_channel_description) },
        )
    }

    fun openIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun post(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            0,
            openIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_seira_mark)
            .setContentTitle(context.getString(R.string.morning_ready_title))
            .setContentText(context.getString(R.string.morning_ready_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }
}

/** A tap on the morning notification asks the root screen to open the deck. */
object BriefingOpenRequest {
    private const val LIFETIME_MS = 10_000L
    private val requested = MutableStateFlow(0L)

    val requests: StateFlow<Long> = requested

    fun request(now: Long = System.currentTimeMillis()) {
        requested.value = now
    }

    /** True once for a request that is still fresh. */
    fun take(request: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (request == 0L || requested.value != request) return false
        requested.value = 0L
        return now - request <= LIFETIME_MS
    }
}
