package bot.seira.companion.phoneapps

import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.ReminderRules
import java.io.IOException
import kotlinx.coroutines.flow.StateFlow

/** Keeps the system alarm and the notifications in step with the saved reminders. */
internal class ReminderCenter(
    val store: PhoneReminderStore,
    private val alarms: ReminderAlarms,
    private val notifications: ReminderNotifications,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val reminders: StateFlow<List<PhoneReminder>> get() = store.reminders

    fun exactAllowed(): Boolean = alarms.exactAllowed()

    fun schedule() = alarms.schedule(ReminderRules.next(reminders.value))

    /** Alerts about everything that is due, then waits for the next one. */
    fun alertDue() {
        val now = clock()
        var due = emptyList<PhoneReminder>()
        val remembered = save { all -> ReminderRules.takeDue(all, now).let { (taken, rest) -> due = taken; rest } }
        due.forEach { notifications.show(it, late = now - (it.due ?: now) > ReminderRules.LATE_MS) }
        // With a full disk the alert stays due. A new system alarm for it would ring again at once, without end.
        if (remembered) schedule()
    }

    fun done(id: String) = change(id) { ReminderRules.complete(it, id, clock()) }

    fun snooze(id: String) = change(id) { all ->
        ReminderRules.change(all, id, clock()) { it.copy(due = clock() + ReminderRules.SNOOZE_MS) }
    }

    fun delete(id: String) = change(id) { ReminderRules.delete(it, id) }

    fun clear() {
        reminders.value.forEach { notifications.dismiss(it.id) }
        save { emptyList() }
        schedule()
    }

    private fun change(id: String, edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        try {
            save(edit)
        } catch (_: PhoneJobException) {
            // A bot can delete the reminder while its notification is still on the screen.
        }
        notifications.dismiss(id)
        schedule()
    }

    private fun save(edit: (List<PhoneReminder>) -> List<PhoneReminder>): Boolean = try {
        store.update(edit)
        true
    } catch (_: IOException) {
        false
    }
}
