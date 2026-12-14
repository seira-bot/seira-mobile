package bot.seira.companion.phoneapps

import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderAlert
import bot.seira.companion.core.ReminderRules
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps the system alarm and the notifications in step with the saved reminders. */
internal class ReminderCenter(
    val store: PhoneReminderStore,
    private val alarms: ReminderAlarms,
    private val notifications: ReminderNotifications,
    private val callsEnabled: Boolean = true,
    /** A Live call is running, so a second one must not ring over it. */
    private val inCall: () -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The computers that this phone still knows, or null before the session has read them. */
    @Volatile private var computers: Set<String>? = null

    private val _ringing = MutableStateFlow<PhoneReminder?>(null)
    private var unlocking: PhoneReminder? = null
    private var ringUntil = 0L

    /** The call that rings now. */
    val ringing: StateFlow<PhoneReminder?> = _ringing.asStateFlow()

    val reminders: StateFlow<List<PhoneReminder>> get() = store.reminders

    fun exactAllowed(): Boolean = alarms.exactAllowed()

    fun fullScreenAllowed(): Boolean = notifications.fullScreenAllowed()

    @Synchronized
    fun schedule() = alarms.schedule(ReminderRules.next(reminders.value))

    /** Alerts about everything that is due, then waits for the next one. */
    @Synchronized
    fun alertDue() {
        val now = clock()
        var due = emptyList<PhoneReminder>()
        val remembered = save { all -> ReminderRules.takeDue(all, now).let { (taken, rest) -> due = taken; rest } }
        due.forEach { alert(it, late = now - (it.due ?: now) > ReminderRules.LATE_MS) }
        // With a full disk the alert stays due. A new system alarm for it would ring again at once, without end.
        if (remembered) schedule()
    }

    private fun alert(reminder: PhoneReminder, late: Boolean) {
        when {
            reminder.alert != ReminderAlert.CALL || !callsEnabled -> notifications.show(reminder, late)
            late || inCall() || _ringing.value != null || unlocking != null -> notifications.missedCall(reminder)
            else -> {
                ringUntil = clock() + RING_MS
                _ringing.value = reminder
                notifications.ring(reminder)
                alarms.scheduleRingEnd(reminder.id, requireNotNull(reminder.due), ringUntil)
            }
        }
    }

    /** Nobody answered. The call stays open, so the person can snooze it. A call that was moved still has to ring. */
    @Synchronized
    fun missed(id: String, due: Long) {
        val call = currentCall(id, due)?.takeIf { it.pendingAlert == null } ?: return
        dismiss(call)
        notifications.missedCall(call)
    }

    @Synchronized
    fun silenceCall(id: String, due: Long): Boolean {
        val call = currentCall(id, due) ?: return false
        if (unlocking != null || !callsEnabled) return false
        if (_ringing.value == null) {
            if (call.pendingAlert != null) return false
            val posted = notifications.postedRingAt(id)?.takeIf { it >= due } ?: return false
            ringUntil = posted + RING_MS
        } else if (_ringing.value?.matches(call) != true) return false
        if (clock() >= ringUntil) {
            missed(id, due)
            return false
        }
        unlocking = call
        _ringing.value = null
        notifications.dismiss(id)
        return true
    }

    private fun PhoneReminder.matches(call: PhoneReminder): Boolean =
        id == call.id && due == call.due && connectionId == call.connectionId

    private fun currentCall(id: String, due: Long): PhoneReminder? =
        reminders.value.firstOrNull { it.id == id && it.due == due && it.open && it.alert == ReminderAlert.CALL }

    /**
     * Completes the call that rang at [due] and returns it. Null when it was completed, deleted or moved since then, for
     * example while the person unlocked the phone: then nothing may start.
     */
    @Synchronized
    fun answer(id: String, due: Long): PhoneReminder? {
        val call = currentCall(id, due) ?: return null
        if ((unlocking ?: _ringing.value)?.matches(call) != true) return null
        if (clock() >= ringUntil) {
            missed(id, due)
            return null
        }
        try {
            update { ReminderRules.complete(it, id, clock()) }
        } catch (_: IOException) {
            // The person answered this call. A full disk must not refuse it.
            dismiss(call)
        }
        return call
    }

    private fun dismiss(reminder: PhoneReminder) {
        val due = reminder.due
        if (reminder.alert == ReminderAlert.CALL && due != null) {
            if (_ringing.value?.let { it.id == reminder.id && it.due == due } == true) _ringing.value = null
            if (unlocking?.matches(reminder) == true) unlocking = null
            alarms.cancelRingEnd(reminder.id, due)
        }
        notifications.dismiss(reminder.id)
    }

    @Synchronized
    fun done(id: String, due: Long? = null) = actOnNotification(id, due) { ReminderRules.complete(it, id, clock()) }

    @Synchronized
    fun snooze(id: String, due: Long? = null) = actOnNotification(id, due) { all ->
        ReminderRules.change(all, id, clock()) { it.copy(due = clock() + ReminderRules.SNOOZE_MS) }
    }

    @Synchronized
    fun delete(id: String) {
        val reminder = reminders.value.firstOrNull { it.id == id } ?: return
        change(reminder) { ReminderRules.delete(it, id) }
    }

    private fun actOnNotification(id: String, due: Long?, edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        val reminder = if (due == null) {
            reminders.value.firstOrNull { it.id == id && it.open && it.alert != ReminderAlert.CALL }
        } else {
            currentCall(id, due)
        }
        if (reminder != null) change(reminder, edit)
    }

    /** Deletes what the bots of other computers set. Their bots cannot change it any more. */
    @Synchronized
    fun keepOnly(computers: Set<String>) {
        this.computers = computers
        try {
            update { it }
        } catch (_: IOException) {
            // Tried again with the next change and at the next start.
        }
    }

    /**
     * The way to change the list, for bots and for the person. The alert of a reminder that is gone, completed or moved
     * leaves the screen. A job that ends after its computer was removed saves nothing.
     */
    @Synchronized
    fun update(edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        var before = emptyList<PhoneReminder>()
        store.update { all ->
            before = all
            val known = computers
            edit(all).filter { known == null || it.connectionId in known }
        }
        val after = reminders.value.associateBy { it.id }
        before.filter { old ->
            old.open && after[old.id].let { it == null || !it.open || !it.matches(old) || it.alert != old.alert }
        }.forEach(::dismiss)
        schedule()
    }

    private fun change(reminder: PhoneReminder, edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        try {
            update(edit)
        } catch (_: PhoneJobException) {
            dismiss(reminder)
        } catch (_: IOException) {
            // The reminder stays as it was. Its button must still close the notification.
            dismiss(reminder)
        }
    }

    private fun save(edit: (List<PhoneReminder>) -> List<PhoneReminder>): Boolean = try {
        store.update(edit)
        true
    } catch (_: IOException) {
        false
    }

    companion object {
        const val RING_MS = 45_000L
    }
}
