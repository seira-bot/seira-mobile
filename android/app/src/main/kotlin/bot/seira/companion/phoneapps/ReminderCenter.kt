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
    /** The computers that this phone still knows, or null before the session has read them. */
    @Volatile private var computers: Set<String>? = null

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

    /** Deletes what the bots of other computers set. Their bots cannot change it any more. */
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
    fun update(edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        var before = emptyList<PhoneReminder>()
        store.update { all ->
            before = all
            val known = computers
            edit(all).filter { known == null || it.connectionId in known }
        }
        val after = reminders.value.associateBy { it.id }
        before.filter { old -> old.open && after[old.id].let { it == null || !it.open || it.due != old.due } }
            .forEach { notifications.dismiss(it.id) }
        schedule()
    }

    private fun change(id: String, edit: (List<PhoneReminder>) -> List<PhoneReminder>) {
        try {
            update(edit)
        } catch (_: PhoneJobException) {
            // A bot can delete the reminder while its notification is still on the screen.
        } catch (_: IOException) {
            // The reminder stays as it was. Its button must still close the notification.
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
