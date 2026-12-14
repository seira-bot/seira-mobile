package bot.seira.companion.phoneapps

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import bot.seira.companion.BuildConfig
import bot.seira.companion.core.Connection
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
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What Settings shows about the phone apps. The choices are for the bots of [computer] only. */
data class PhoneAppsState(
    val computer: Connection? = null,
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

/** The person's choices, one set for each paired computer. Every app is off until they turn it on for that computer. */
internal class PhoneAppsPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("seira.phone_apps", Context.MODE_PRIVATE))

    fun wants(capability: PhoneCapability, computer: String): Boolean = prefs.getBoolean(choice(capability.wire, computer), false)

    fun choose(capability: PhoneCapability, computer: String, on: Boolean) =
        prefs.edit().putBoolean(choice(capability.wire, computer), on).apply()

    /** [computer] may still hold a registration of this phone. */
    fun offered(computer: String): Boolean = prefs.getBoolean(choice(OFFERED, computer), false)

    fun setOffered(computer: String) = prefs.edit().putBoolean(choice(OFFERED, computer), true).apply()

    /** A computer that is paired again starts with every app off. */
    fun keepOnly(computers: Set<String>) {
        val gone = prefs.all.keys.filter { SEPARATOR in it && it.substringAfter(SEPARATOR) !in computers }
        if (gone.isNotEmpty()) prefs.edit().apply { gone.forEach(::remove) }.apply()
    }

    /** The system shows its calendar question only so often. After that only the system settings can change it. */
    var calendarAsked: Boolean
        get() = prefs.getBoolean("calendar_asked", false)
        set(value) = prefs.edit().putBoolean("calendar_asked", value).apply()

    val installId: String
        get() = prefs.getString("install_id", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("install_id", it).apply() }

    private fun choice(name: String, computer: String) = "$name$SEPARATOR$computer"

    private companion object {
        const val SEPARATOR = ":"
        const val OFFERED = "offered"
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

    private val _state = MutableStateFlow(read(computer = null))
    val state: StateFlow<PhoneAppsState> = _state.asStateFlow()

    /** What bots set, for the list in Settings. */
    val savedReminders: StateFlow<List<PhoneReminder>> get() = reminders.reminders

    fun refresh() = _state.update { read(it.computer) }

    /** Settings shows the choices for [computer], the one that the phone uses now. */
    internal fun show(computer: Connection?) {
        _state.value = read(computer)
    }

    /** [computer] is the one that Settings showed, so a switch of computers cannot move the choice to another one. */
    fun setCalendar(computer: String, on: Boolean) = choose(PhoneCapability.CALENDAR, computer, on)

    fun setReminders(computer: String, on: Boolean) = choose(PhoneCapability.REMINDERS, computer, on)

    private fun choose(capability: PhoneCapability, computer: String, on: Boolean) {
        preferences.choose(capability, computer, on)
        refresh()
    }

    /** What the bots of [computer] may use now. */
    internal fun allowed(computer: String): Set<PhoneCapability> = choices(computer).allowed

    /** True the first time, when the system can still show its question. */
    fun takeCalendarQuestion(): Boolean = !preferences.calendarAsked.also { preferences.calendarAsked = true }

    fun deleteReminder(id: String) = reminders.delete(id)

    fun start(scope: CoroutineScope, session: Session) {
        scope.launch(io) { reminders.alertDue() }
        scope.launch {
            // The session sets the computers before the state, so the state must be read first. Before the session has
            // read them, the list is empty too, and every reminder would go.
            merge(session.restoreState, session.connections).collect {
                if (session.restoreState.value is Session.RestoreState.Pending) return@collect
                val computers = session.connections.value.map { it.id }.toSet()
                preferences.keepOnly(computers)
                withContext(io) { reminders.keepOnly(computers) }
            }
        }
        scope.launch { session.connection.collect(::show) }
        scope.launch {
            combine(session.status, session.runtimeEpoch, state) { status, _, _ ->
                val binding = if (status is Session.Status.Live) session.accessBinding() else null
                binding to binding?.runtime?.connectionId?.let(::allowed)
            }.distinctUntilChanged().collectLatest { (binding, allowed) ->
                val computer = binding?.runtime?.connectionId
                if (computer != null && allowed != null) serve(session.phoneJobs(binding), allowed, computer)
            }
        }
    }

    internal suspend fun serve(api: PhoneJobApi, allowed: Set<PhoneCapability>, connectionId: String) {
        if (allowed.isEmpty()) {
            if (preferences.offered(connectionId)) withdraw(api)
            return
        }
        preferences.setOffered(connectionId)
        PhoneJobRunner(api, run = { run(it, connectionId) }).serve(registration(allowed))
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
    internal suspend fun run(job: PhoneJob, connectionId: String): PhoneJobOutcome = withContext(io) {
        val capability = PhoneCapability.of(job.tool)
            ?: throw PhoneJobException("This phone does not support ${job.tool}.", PhoneJobCode.UNSUPPORTED)
        if (capability !in allowed(connectionId)) {
            throw PhoneJobException("The person turned this off in the Seira app on the phone.", PhoneJobCode.DENIED)
        }
        val arguments = ToolArguments(job.arguments)
        PhoneJobOutcome.Ok(
            when (capability) {
                PhoneCapability.CALENDAR -> calendar.run(job.tool, arguments)
                PhoneCapability.REMINDERS -> PhoneReminders(
                    reminders.store,
                    connectionId,
                    save = reminders::update,
                    exact = reminders::exactAllowed,
                    calls = BuildConfig.LIVE_CALLS,
                ).run(job.tool, arguments)
            },
        )
    }

    private fun read(computer: Connection?) = choices(computer?.id).copy(computer = computer)

    private fun choices(computer: String?) = PhoneAppsState(
        calendarWanted = computer != null && preferences.wants(PhoneCapability.CALENDAR, computer),
        remindersWanted = computer != null && preferences.wants(PhoneCapability.REMINDERS, computer),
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
