package bot.seira.companion.core

import kotlinx.serialization.Serializable

/** How a reminder tells the person that it is due. */
enum class ReminderAlert(val wire: String, val meaning: String) {
    NOTIFICATION("notification", "shows a notification at the due time"),
    ALARM("alarm", "rings like an alarm clock at the due time until the person stops it"),
    CALL("call", "rings like a phone call from Seira at the due time, and Answer starts a Live call; the title is the reason"),
}

/** The lists that exist without being made. Their names are part of what a bot reads, so they are not translated. */
enum class ReminderList(val title: String, val alert: ReminderAlert) {
    REMINDERS("Reminders", ReminderAlert.NOTIFICATION),
    ALARMS("Alarms", ReminderAlert.ALARM),
    CALLS("Calls", ReminderAlert.CALL),
    ;

    companion object {
        fun named(name: String): ReminderList? = entries.firstOrNull { it.title.equals(name.trim(), ignoreCase = true) }
    }
}

/** One reminder that this phone keeps. Times are epoch milliseconds. */
@Serializable
data class PhoneReminder(
    val id: String,
    val title: String,
    val notes: String? = null,
    val list: String = ReminderList.REMINDERS.title,
    val due: Long? = null,
    val completedAt: Long? = null,
    val createdAt: Long = 0,
    /** The due time that already alerted. A new due time alerts again. */
    val alertedDue: Long? = null,
    /** The saved connection of the computer whose bot set it. */
    val connectionId: String? = null,
    val scheduledCall: Boolean = false,
) {
    val open: Boolean get() = completedAt == null
    val alert: ReminderAlert get() = when {
        scheduledCall -> ReminderAlert.CALL
        ReminderList.named(list) == ReminderList.ALARMS -> ReminderAlert.ALARM
        else -> ReminderAlert.NOTIFICATION
    }

    /** The time of the alert that is still to come, or null. */
    val pendingAlert: Long? get() = due?.takeIf { open && it != alertedDue }
}

/** Pure rules over the saved list, so the store only reads and writes. */
object ReminderRules {
    const val MAX_OPEN = 300
    const val MAX_COMPLETED = 100

    /** An alert that comes later than this, for example after the phone was off, does not ring. */
    const val LATE_MS = 10 * 60_000L
    const val SNOOZE_MS = 10 * 60_000L

    fun add(all: List<PhoneReminder>, reminder: PhoneReminder, now: Long): List<PhoneReminder> {
        if (all.count { it.open } >= MAX_OPEN) {
            throw PhoneJobException("The phone already has $MAX_OPEN open reminders. Delete or complete some first.")
        }
        requireFuture(reminder.due, now)
        return all + reminder
    }

    fun change(all: List<PhoneReminder>, id: String, now: Long, edit: (PhoneReminder) -> PhoneReminder): List<PhoneReminder> {
        val before = find(all, id)
        val after = edit(before)
        if (after.due != before.due) requireFuture(after.due, now)
        return all.map { if (it.id == id) after else it }
    }

    fun complete(all: List<PhoneReminder>, id: String, now: Long): List<PhoneReminder> {
        find(all, id)
        val changed = all.map { if (it.id == id && it.open) it.copy(completedAt = now) else it }
        val kept = changed.filter { !it.open }.groupBy { it.connectionId }.values
            .flatMap { done -> done.sortedByDescending { it.completedAt }.take(MAX_COMPLETED) }.map { it.id }.toSet()
        return changed.filter { it.open || it.id in kept }
    }

    fun delete(all: List<PhoneReminder>, id: String): List<PhoneReminder> {
        find(all, id)
        return all.filter { it.id != id }
    }

    fun find(all: List<PhoneReminder>, id: String): PhoneReminder =
        all.firstOrNull { it.id == id } ?: throw PhoneJobException("There is no reminder with this id.", PhoneJobCode.NOT_FOUND)

    fun filter(all: List<PhoneReminder>, list: String?, from: Long?, to: Long?, completed: Boolean): List<PhoneReminder> =
        all.filter { it.open != completed }
            .filter { list == null || it.list.equals(list.trim(), ignoreCase = true) }
            .filter { from == null || (it.due != null && it.due >= from) }
            .filter { to == null || (it.due != null && it.due <= to) }
            .sortedWith(compareBy(nullsLast()) { it.due })

    /** The reminder that alerts next. */
    fun next(all: List<PhoneReminder>): PhoneReminder? = all.filter { it.pendingAlert != null }.minByOrNull { it.due!! }

    /** The reminders to alert about at [now], and the list that remembers they did. */
    fun takeDue(all: List<PhoneReminder>, now: Long): Pair<List<PhoneReminder>, List<PhoneReminder>> {
        val due = all.filter { reminder -> reminder.pendingAlert?.let { it <= now } == true }
        val ids = due.map { it.id }.toSet()
        return due to all.map { if (it.id in ids) it.copy(alertedDue = it.due) else it }
    }

    private fun requireFuture(due: Long?, now: Long) {
        if (due != null && due <= now) throw PhoneJobException("This due time has already passed on the phone.")
    }
}
