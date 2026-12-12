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
    private val _ringing = MutableStateFlow<PhoneReminder?>(null)

    /** The call that rings now. */
    val ringing: StateFlow<PhoneReminder?> = _ringing.asStateFlow()

    val reminders: StateFlow<List<PhoneReminder>> get() = store.reminders

    fun exactAllowed(): Boolean = alarms.exactAllowed()

    fun fullScreenAllowed(): Boolean = notifications.fullScreenAllowed()

    /** A bot changed the list. A call that it moved, completed or deleted stops ringing. */
    fun changed() {
        val call = _ringing.value
        if (call != null && reminders.value.none { it.id == call.id && it.open && it.due == call.due }) stopRinging(call.id)
        schedule()
    }

    fun schedule() = alarms.schedule(ReminderRules.next(reminders.value))

    /** Alerts about everything that is due, then waits for the next one. */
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
            late || inCall() || _ringing.value != null -> notifications.missedCall(reminder)
            else -> {
                _ringing.value = reminder
                notifications.ring(reminder)
                alarms.scheduleRingEnd(reminder.id, clock() + RING_MS)
            }
        }
    }

    /** Nobody answered. The call stays open, so the person can snooze it. */
    fun missed(id: String) {
        stopRinging(id)
        reminders.value.firstOrNull { it.id == id && it.open }?.let(notifications::missedCall)
    }

    fun stopRinging(id: String) {
        _ringing.value?.takeIf { it.id == id }?.let { _ringing.compareAndSet(it, null) }
        alarms.cancelRingEnd(id)
        notifications.dismiss(id)
    }

    fun done(id: String) = change(id) { ReminderRules.complete(it, id, clock()) }

    fun snooze(id: String) = change(id) { all ->
        ReminderRules.change(all, id, clock()) { it.copy(due = clock() + ReminderRules.SNOOZE_MS) }
    }

    fun delete(id: String) = change(id) { ReminderRules.delete(it, id) }

    fun clear() {
        reminders.value.forEach { stopRinging(it.id) }
        save { emptyList() }
        schedule()
    }

    private fun change(id: String, edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        try {
            save(edit)
        } catch (_: PhoneJobException) {
            // A bot can delete the reminder while its notification is still on the screen.
        }
        stopRinging(id)
        schedule()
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
