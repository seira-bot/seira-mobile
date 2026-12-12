package bot.seira.companion.phoneapps

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import bot.seira.companion.BuildConfig
import bot.seira.companion.core.PhoneCapability
import bot.seira.companion.core.PhoneJob
import bot.seira.companion.core.PhoneJobApi
import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneJobOutcome
import bot.seira.companion.core.PhoneJobRunner
import bot.seira.companion.core.PhoneRegistration
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.Session
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Settings shows about the phone apps. */
data class PhoneAppsState(
    val calendarWanted: Boolean = false,
    val remindersWanted: Boolean = false,
    val calendarGranted: Boolean = false,
    val notificationsOn: Boolean = false,
    val exactAlarms: Boolean = true,
    val fullScreenCalls: Boolean = true,
) {
    val calendar: Boolean get() = calendarWanted && calendarGranted
    val reminders: Boolean get() = remindersWanted && notificationsOn

    val allowed: Set<PhoneCapability> get() = buildSet {
        if (calendar) add(PhoneCapability.CALENDAR)
        if (reminders) add(PhoneCapability.REMINDERS)
    }
}

/** The person's choices. Every app is off until they turn it on. */
internal class PhoneAppsPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("seira.phone_apps", Context.MODE_PRIVATE))

    var calendar: Boolean by flag("calendar")
    var reminders: Boolean by flag("reminders")

    /** The system shows its calendar question only so often. After that only the system settings can change it. */
    var calendarAsked: Boolean by flag("calendar_asked")

    /** A computer may still hold a registration of this phone. */
    var everOffered: Boolean by flag("ever_offered")

    val installId: String
        get() = prefs.getString("install_id", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("install_id", it).apply() }

    private fun flag(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, false)

        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            prefs.edit().putBoolean(key, value).apply()
    }
}

/**
 * Offers the phone's calendar and reminders to the bots of the paired computer, for as long as the phone is connected.
 * The phone decides which apps exist; the computer decides which bot may read or change them.
 */
class PhoneApps internal constructor(
    private val preferences: PhoneAppsPreferences,
    internal val reminders: ReminderCenter,
    private val calendar: PhoneCalendar,
    private val calendarGranted: () -> Boolean,
    private val notificationsOn: () -> Boolean,
    private val deviceName: () -> String,
    private val appVersion: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context, deviceName: () -> String, appVersion: String, inCall: () -> Boolean) : this(
        preferences = PhoneAppsPreferences(context),
        reminders = ReminderCenter(
            PhoneReminderStore(context),
            ReminderAlarms(context),
            ReminderNotifications(context),
            callsEnabled = BuildConfig.LIVE_CALLS,
            inCall = inCall,
        ),
        calendar = PhoneCalendar(context.contentResolver),
        calendarGranted = {
            CALENDAR_PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        },
        notificationsOn = { ReminderNotifications(context).enabled() },
        deviceName = deviceName,
        appVersion = appVersion,
    )

    private val reminderTools = PhoneReminders(reminders.store, exact = reminders::exactAllowed, calls = BuildConfig.LIVE_CALLS)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<PhoneAppsState> = _state.asStateFlow()

    /** What bots set, for the list in Settings. */
    val savedReminders: StateFlow<List<PhoneReminder>> get() = reminders.reminders

    fun refresh() {
        _state.value = read()
    }

    fun setCalendar(on: Boolean) {
        preferences.calendar = on
        refresh()
    }

    fun setReminders(on: Boolean) {
        preferences.reminders = on
        refresh()
    }

    /** True the first time, when the system can still show its question. */
    fun takeCalendarQuestion(): Boolean = !preferences.calendarAsked.also { preferences.calendarAsked = true }

    fun deleteReminder(id: String) = reminders.delete(id)

    fun start(scope: CoroutineScope, session: Session) {
        scope.launch(io) { reminders.alertDue() }
        scope.launch {
            session.restoreState.map { it is Session.RestoreState.Unpaired }.distinctUntilChanged().collect { unpaired ->
                if (unpaired) withContext(io) { reminders.clear() }
            }
        }
        scope.launch {
            combine(session.status, session.runtimeEpoch, state) { status, _, apps ->
                (if (status is Session.Status.Live) session.accessBinding() else null) to apps.allowed
            }.distinctUntilChanged().collectLatest { (binding, allowed) ->
                if (binding != null) serve(session.phoneJobs(binding), allowed)
            }
        }
    }

    internal suspend fun serve(api: PhoneJobApi, allowed: Set<PhoneCapability>) {
        if (allowed.isEmpty()) {
            if (preferences.everOffered) withdraw(api)
            return
        }
        preferences.everOffered = true
        PhoneJobRunner(api, ::run).serve(registration(allowed))
    }

    private suspend fun withdraw(api: PhoneJobApi) {
        try {
            api.unregister()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Tried again at the next connection. The phone takes no jobs meanwhile, so the bots reach nothing.
        }
    }

    private fun registration(allowed: Set<PhoneCapability>) = PhoneRegistration(
        installId = preferences.installId,
        name = deviceName().trim().take(MAX_NAME).ifEmpty { "Android" },
        platform = "android",
        appVersion = appVersion.take(MAX_VERSION),
        timeZone = TimeZone.getDefault().id.take(MAX_ZONE),
        capabilities = allowed.associate { it.wire to "full" },
    )

    /** Checks the choice again for each job: it can change while a job is on its way. */
    internal suspend fun run(job: PhoneJob): PhoneJobOutcome = withContext(io) {
        val capability = PhoneCapability.of(job.tool)
            ?: throw PhoneJobException("This phone does not support ${job.tool}.", PhoneJobCode.UNSUPPORTED)
        if (capability !in read().allowed) {
            throw PhoneJobException("The person turned this off in the Seira app on the phone.", PhoneJobCode.DENIED)
        }
        val arguments = ToolArguments(job.arguments)
        PhoneJobOutcome.Ok(
            when (capability) {
                PhoneCapability.CALENDAR -> calendar.run(job.tool, arguments)
                PhoneCapability.REMINDERS -> reminderTools.run(job.tool, arguments).also {
                    if (job.tool != "PHONE_LIST_REMINDERS") reminders.changed()
                }
            },
        )
    }

    private fun read() = PhoneAppsState(
        calendarWanted = preferences.calendar,
        remindersWanted = preferences.reminders,
        calendarGranted = calendarGranted(),
        notificationsOn = notificationsOn(),
        exactAlarms = reminders.exactAllowed(),
        fullScreenCalls = !BuildConfig.LIVE_CALLS || reminders.fullScreenAllowed(),
    )

    companion object {
        val CALENDAR_PERMISSIONS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        private const val MAX_NAME = 120
        private const val MAX_VERSION = 40
        private const val MAX_ZONE = 64
    }
}
