package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Where one suggestion stands. [STARTED] is final. */
enum class TaskSuggestionState { OPEN, HIDDEN, STARTED }

/** What the person does with one suggestion. [SHOW] is Undo after [HIDE]. */
enum class TaskSuggestionAction(val wire: String) { START("start"), HIDE("hide"), SHOW("show") }

/** The action no longer applies, such as Start on a started entry. [current] is the card line as the computer has it now. */
class TaskSuggestionConflict(val current: Message) : java.io.IOException("This suggestion changed.")

/** One task a bot offers to do. [icon] is always a name from [TaskSuggestions.ICONS]. */
data class TaskSuggestion(
    val id: String,
    val title: String,
    val description: String?,
    val icon: String,
    val state: TaskSuggestionState,
)

/** The "Tasks I could help with" card on a bot line. A null [intro] means the phone shows its own heading. */
data class TaskSuggestionsCard(val intro: String?, val suggestions: List<TaskSuggestion>)

/**
 * The `taskSuggestions` field on a bot line (seira `phone-protocol/src/task-suggestions.ts`). Start sends the title as the
 * person's own line, so the card grants nothing that the person could not type. The server owns the state; the phone only
 * reads it and asks for a change. Port of iOS `TaskSuggestions`.
 */
object TaskSuggestions {
    const val MAX = 5
    const val TITLE_MAX = 80
    const val DESCRIPTION_MAX = 240
    const val INTRO_MAX = 200

    /** How many entries are read at most, so a huge list costs a bounded amount of work. */
    private const val READ = 16

    val ICONS = listOf("idea", "mail", "calendar", "document", "search", "chart", "reminder", "message", "task")
    const val DEFAULT_ICON = "idea"

    /** The card of a line, or null when the field is absent or has no entry the phone can show. Never throws. */
    fun card(field: JsonElement?): TaskSuggestionsCard? {
        if (field !is JsonObject) return null
        val list = field["suggestions"] as? JsonArray ?: return null
        val kept = mutableListOf<TaskSuggestion>()
        val seen = mutableSetOf<String>()
        for (entry in list.take(READ)) {
            if (kept.size == MAX) break
            if (entry !is JsonObject) continue
            val id = text(entry["id"], Int.MAX_VALUE) ?: continue
            val title = text(entry["title"], TITLE_MAX) ?: continue
            val state = state(entry["state"]) ?: continue
            if (!seen.add(id)) continue
            kept += TaskSuggestion(
                id = id,
                title = title,
                description = text(entry["description"], DESCRIPTION_MAX),
                icon = icon(entry["icon"]),
                state = state,
            )
        }
        if (kept.isEmpty()) return null
        return TaskSuggestionsCard(text(field["intro"], INTRO_MAX), kept)
    }

    fun card(message: Message): TaskSuggestionsCard? =
        if (message.role == Message.Role.BOT) card(message.taskSuggestions) else null

    fun icon(value: JsonElement?): String {
        val name = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
        return if (name in ICONS) name!! else DEFAULT_ICON
    }

    private fun state(value: JsonElement?): TaskSuggestionState? =
        when ((value as? JsonPrimitive)?.takeIf { it.isString }?.content) {
            "open" -> TaskSuggestionState.OPEN
            "hidden" -> TaskSuggestionState.HIDDEN
            "started" -> TaskSuggestionState.STARTED
            else -> null
        }

    private fun text(value: JsonElement?, max: Int): String? {
        val raw = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val clean = raw.replace(CONTROL, " ").replace(SPACES, " ").trim().ifEmpty { return null }
        return clean.takeIf { it.codePointCount(0, it.length) <= max }
    }

    private val CONTROL = Regex("[\\u0000-\\u001F\\u007F]")
    private val SPACES = Regex("\\s+")
}
