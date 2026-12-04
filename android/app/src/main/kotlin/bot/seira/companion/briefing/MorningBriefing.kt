package bot.seira.companion.briefing

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import bot.seira.companion.MainActivity
import bot.seira.companion.R
import bot.seira.companion.SeiraApp
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The one planned morning reminder, kept so a delivery can check it is still wanted. */
internal object MorningPlan {
    val lock = Any()
    private const val FILE = "morning_briefing_plan"
    private const val KEY_AT = "at"
    private const val KEY_GENERATION = "generation"
    private const val KEY_ID = "id"
    private const val KEY_CONNECTION = "connection"
    private const val POSTED_FILE = "morning_briefing_posted"

    /** Writes an edit to disk and says whether it landed. A test replaces it to fail a write. */
    internal var writer: (SharedPreferences.Editor) -> Boolean = { it.commit() }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun save(context: Context, at: Long, generation: Int, id: String, connectionId: String?): Boolean =
        writer(
            prefs(context).edit().clear()
                .putLong(KEY_AT, at).putInt(KEY_GENERATION, generation).putString(KEY_ID, id)
                .putString(KEY_CONNECTION, connectionId),
        )

    fun clear(context: Context): Boolean = writer(prefs(context).edit().clear())

    /** The id of the stored plan. Every plan gets a new random id, so an id is never reused. */
    fun id(context: Context): String? = prefs(context).getString(KEY_ID, null)

    /** The connection the stored plan was made for. */
    fun connection(context: Context): String? = prefs(context).getString(KEY_CONNECTION, null)

    private fun posted(context: Context) = context.getSharedPreferences(POSTED_FILE, Context.MODE_PRIVATE)

    /** Keeps the connection of the reminder that is shown. A plan change does not touch it. */
    fun markPosted(context: Context, connectionId: String?): Boolean =
        writer(posted(context).edit().clear().apply { if (connectionId != null) putString(KEY_CONNECTION, connectionId) })

    fun clearPosted(context: Context): Boolean = writer(posted(context).edit().clear())

    fun postedConnection(context: Context): String? = posted(context).getString(KEY_CONNECTION, null)

    fun matches(context: Context, at: Long, generation: Int, id: String?): Boolean {
        val prefs = prefs(context)
        return id != null && prefs.contains(KEY_AT) && prefs.getLong(KEY_AT, 0L) == at &&
            prefs.getInt(KEY_GENERATION, -1) == generation && prefs.getString(KEY_ID, null) == id
    }
}

/** One inexact alarm for the next morning brief. A new alarm replaces the old one. */
open class MorningAlarms(private val context: Context) : MorningAlarmSink {
    override fun schedule(at: Long, generation: Int, connectionId: String?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        synchronized(MorningPlan.lock) {
            cancelStored(manager)
            cancelLegacy(manager)
            val id = UUID.randomUUID().toString()
            val created = pending(at, generation, id, create = true)!!
            if (!MorningPlan.save(context, at, generation, id, connectionId)) {
                created.cancel()
                return
            }
            manager.setAndAllowWhileIdle(AlarmManager.RTC, at, created)
        }
    }

    override fun plannedConnection(): String? = synchronized(MorningPlan.lock) { MorningPlan.connection(context) }

    override fun postedConnection(): String? = synchronized(MorningPlan.lock) { MorningPlan.postedConnection(context) }

    override fun withdrawPosted() {
        synchronized(MorningPlan.lock) {
            NotificationManagerCompat.from(context).cancel(MorningNotification.NOTIFICATION_ID)
            MorningPlan.clearPosted(context)
        }
    }

    override fun cancel() {
        val manager = context.getSystemService(AlarmManager::class.java)
        synchronized(MorningPlan.lock) {
            cancelStored(manager)
            cancelLegacy(manager)
            MorningPlan.clear(context)
        }
    }

    override fun withdraw() {
        synchronized(MorningPlan.lock) {
            cancel()
            withdrawPosted()
        }
    }

    private fun cancelStored(manager: AlarmManager?) {
        val id = MorningPlan.id(context) ?: return
        val stored = pending(0L, 0, id, create = false) ?: return
        manager?.cancel(stored)
        stored.cancel()
    }

    /** The alarm of the build before plans had an id. */
    private fun cancelLegacy(manager: AlarmManager?) {
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm")
        }
        val legacy = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        manager?.cancel(legacy)
        legacy.cancel()
    }

    private fun pending(at: Long, generation: Int, id: String, create: Boolean): PendingIntent? {
        val intent = Intent(context, MorningBriefingReceiver::class.java).apply {
            action = ACTION_ALARM
            data = Uri.parse("seira://briefing/alarm/$id")
            putExtra(EXTRA_AT, at)
            putExtra(EXTRA_GENERATION, generation)
            putExtra(EXTRA_PLAN, id)
        }
        val flags = if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val ACTION_ALARM = "bot.seira.companion.action.MORNING_ALARM"
        const val EXTRA_AT = "at"
        const val EXTRA_GENERATION = "generation"
        const val EXTRA_PLAN = "plan"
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
        val plan = intent.getStringExtra(MorningAlarms.EXTRA_PLAN)
        synchronized(MorningPlan.lock) {
            if (!MorningPlan.matches(context, at, generation, plan)) return false
            val connection = MorningPlan.connection(context)
            if (!MorningPlan.clear(context)) return false
            val shownFor = MorningPlan.postedConnection(context)
            if (shownFor != null && shownFor != connection) {
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            }
            if (!MorningPlan.markPosted(context, connection)) return false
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
