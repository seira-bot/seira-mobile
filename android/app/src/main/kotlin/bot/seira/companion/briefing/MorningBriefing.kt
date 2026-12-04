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

/** The one planned morning reminder, kept so a delivery can check it is still wanted. */
internal object MorningPlan {
    val lock = Any()
    private const val FILE = "morning_briefing_plan"
    private const val KEY_AT = "at"
    private const val KEY_GENERATION = "generation"

    fun save(context: Context, at: Long, generation: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putLong(KEY_AT, at).putInt(KEY_GENERATION, generation).commit()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    fun matches(context: Context, at: Long, generation: Int): Boolean {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return prefs.contains(KEY_AT) && prefs.getLong(KEY_AT, 0L) == at && prefs.getInt(KEY_GENERATION, -1) == generation
    }
}

/** One inexact alarm for the next morning brief. A new alarm replaces the old one. */
open class MorningAlarms(private val context: Context) : MorningAlarmSink {
    override fun schedule(at: Long, generation: Int) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        synchronized(MorningPlan.lock) {
            MorningPlan.save(context, at, generation)
            manager.setAndAllowWhileIdle(AlarmManager.RTC, at, pending(at, generation))
        }
    }

    override fun cancel() {
        val manager = context.getSystemService(AlarmManager::class.java)
        synchronized(MorningPlan.lock) {
            MorningPlan.clear(context)
            manager?.cancel(pending(0L, -1))
        }
    }

    override fun withdraw() {
        synchronized(MorningPlan.lock) {
            cancel()
            NotificationManagerCompat.from(context).cancel(MorningNotification.NOTIFICATION_ID)
        }
    }

    private fun pending(at: Long, generation: Int): PendingIntent {
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm")
            putExtra(EXTRA_AT, at)
            putExtra(EXTRA_GENERATION, generation)
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val ACTION_ALARM = "bot.seira.companion.action.MORNING_ALARM"
        const val EXTRA_AT = "at"
        const val EXTRA_GENERATION = "generation"
    }
}

/** Posts "Your morning is ready" when the alarm fires. Not exported: only this app's alarm reaches it. */
class MorningBriefingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != MorningAlarms.ACTION_ALARM) return
        if (!MorningNotification.deliver(context.applicationContext, intent)) return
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

    /** Posts the reminder only while the plan the alarm carries is still the current plan. */
    fun deliver(context: Context, intent: Intent): Boolean {
        val at = intent.getLongExtra(MorningAlarms.EXTRA_AT, 0L)
        val generation = intent.getIntExtra(MorningAlarms.EXTRA_GENERATION, -1)
        synchronized(MorningPlan.lock) {
            if (!MorningPlan.matches(context, at, generation)) return false
            MorningPlan.clear(context)
            post(context)
            return true
        }
    }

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
