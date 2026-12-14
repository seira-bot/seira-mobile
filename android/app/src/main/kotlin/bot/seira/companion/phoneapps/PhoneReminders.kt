package bot.seira.companion.phoneapps

import bot.seira.companion.core.PhoneJobCode
import bot.seira.companion.core.PhoneJobException
import bot.seira.companion.core.PhoneReminder
import bot.seira.companion.core.PhoneTime
import bot.seira.companion.core.ReminderList
import bot.seira.companion.core.ReminderRules
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The reminder tools, on the list that Seira keeps on this phone. Android has no shared reminders provider. The bots of
 * the computer [connectionId] see and change only what that computer set.
 */
internal class PhoneReminders(
    private val store: PhoneReminderStore,
    private val connectionId: String,
    private val save: ((List<PhoneReminder>) -> List<PhoneReminder>) -> Unit = store::update,
    /** False when the phone may ring some minutes late. */
    private val exact: () -> Boolean = { true },
    /** False in a build without Live calls. Its list "Calls" then shows notifications only. */
    private val calls: Boolean = true,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    fun run(tool: String, arguments: ToolArguments): JsonElement = when (tool) {
        "PHONE_LIST_REMINDERS" -> list(arguments)
        "PHONE_CREATE_REMINDER" -> create(arguments)
        "PHONE_UPDATE_REMINDER" -> update(arguments)
        "PHONE_COMPLETE_REMINDER" -> {
            val id = arguments.required("id")
            change { ReminderRules.complete(it, id, clock()) }
            buildJsonObject { put("completed", id) }
        }
        "PHONE_DELETE_REMINDER" -> {
            val id = arguments.required("id")
            change { ReminderRules.delete(it, id) }
            buildJsonObject { put("deleted", id) }
        }
        else -> throw PhoneJobException("This phone does not support $tool.", PhoneJobCode.UNSUPPORTED)
    }

    private fun list(arguments: ToolArguments): JsonElement {
        val found = ReminderRules.filter(
            own(),
            list = arguments.text("list")?.takeIf { it.isNotBlank() },
            from = arguments.text("from")?.let { PhoneTime.millis(it, zone()) },
            to = arguments.text("to")?.let { PhoneTime.millis(it, zone()) },
            completed = arguments.flag("completed") == true,
        )
        return buildJsonObject {
            put("reminders", buildJsonArray { found.forEach { add(describe(it, full = false)) } })
            put("lists", lists())
        }
    }

    private fun create(arguments: ToolArguments): JsonElement {
        val name = arguments.text("list")?.trim()?.takeIf { it.isNotEmpty() }
        val list = name?.let { ReminderList.named(it) }
        val reminder = PhoneReminder(
            id = newId(),
            title = arguments.required("title").trim(),
            notes = arguments.text("notes")?.takeIf { it.isNotBlank() },
            list = list?.title ?: name ?: ReminderList.REMINDERS.title,
            due = arguments.text("due")?.let { PhoneTime.millis(it, zone()) },
            createdAt = clock(),
            connectionId = connectionId,
            scheduledCall = calls && list == ReminderList.CALLS,
        )
        change { ReminderRules.add(it, reminder, clock()) }
        return saved(reminder.id)
    }

    private fun update(arguments: ToolArguments): JsonElement {
        val id = arguments.required("id")
        val title = arguments.text("title")?.trim()?.takeIf { it.isNotEmpty() }
        val notes = arguments.text("notes")
        val due = arguments.text("due")?.let { PhoneTime.millis(it, zone()) }
        if (title == null && notes == null && due == null) throw PhoneJobException("There is nothing to change.")
        change { all ->
            ReminderRules.change(all, id, clock()) { before ->
                before.copy(
                    title = title ?: before.title,
                    notes = if (notes == null) before.notes else notes.takeIf { it.isNotBlank() },
                    due = due ?: before.due,
                )
            }
        }
        return saved(id)
    }

    /** The lists go with the answer, so a bot that made a plain reminder learns that the phone can also ring. */
    private fun saved(id: String): JsonElement {
        val reminder = ReminderRules.find(own(), id)
        return buildJsonObject {
            put("reminder", describe(reminder, full = true))
            put("lists", lists())
            if (reminder.due != null && !exact()) {
                put("note", "The phone may alert some minutes late: exact alarms are not allowed in the Seira app settings.")
            }
        }
    }

    private fun own(): List<PhoneReminder> = store.reminders.value.filter { it.connectionId == connectionId }

    private fun change(edit: (List<PhoneReminder>) -> List<PhoneReminder>) = save { all ->
        val (own, others) = all.partition { it.connectionId == connectionId }
        others + edit(own)
    }

    private fun lists() = buildJsonArray {
        ReminderList.entries.filter { calls || it != ReminderList.CALLS }.forEach { list ->
            add(
                buildJsonObject {
                    put("name", list.title)
                    put("alert", list.alert.wire)
                    put("meaning", list.alert.meaning)
                },
            )
        }
    }

    private fun describe(reminder: PhoneReminder, full: Boolean): JsonObject = buildJsonObject {
        put("id", reminder.id)
        put("title", reminder.title)
        put("list", reminder.list)
        put("alert", reminder.alert.wire)
        reminder.notes?.let { put("notes", if (full) it else it.take(MAX_LISTED_NOTES)) }
        reminder.due?.let { put("due", PhoneTime.format(it, zone())) }
        put("completed", !reminder.open)
    }

    private companion object {
        const val MAX_LISTED_NOTES = 200
    }
}
