package bot.seira.companion.core

import java.net.ConnectException
import java.net.UnknownHostException
import kotlinx.serialization.json.JsonNull

/** One new todo for one bot. The computer takes no other field from a phone. */
data class TodoDraft(val title: String, val botId: String, val note: String = "") {
    internal fun trimmed() = copy(title = title.trim(), note = note.trim())
}

/** The rules of a new todo. */
object Todos {
    /** The limits of the server, in UTF-16 units after a trim. */
    const val TITLE_LIMIT = 120
    const val NOTE_LIMIT = 2000

    /** The bots that the person may give work to, the Chief first. */
    fun bots(all: List<Bot>): List<Bot> = all
        .filter { it.hidden != true && (it.movedTo == null || it.movedTo == JsonNull) }
        .filter { it.yourAccess != "none" && it.yourAccess != "view" }
        .sortedByDescending { it.chiefOfStaff == true }

    /** The bot a new todo starts with: the Chief, else the bot used last, else the first one of [bots]. */
    fun defaultBot(bots: List<Bot>, lastUsed: String?): Bot? =
        bots.firstOrNull { it.chiefOfStaff == true } ?: bots.firstOrNull { it.id == lastUsed } ?: bots.firstOrNull()

    fun canAdd(title: String, note: String): Boolean =
        title.isNotBlank() && title.trim().length <= TITLE_LIMIT && note.trim().length <= NOTE_LIMIT
}

/** How far a new todo is. */
sealed interface TodoAdd {
    data object Idle : TodoAdd

    data object Sending : TodoAdd

    data object Added : TodoAdd

    /** The computer added nothing. [reason] is its own words, or null when it gave none. */
    data class Refused(val reason: String?) : TodoAdd

    /** The computer is older than the route, and added nothing. */
    data object NoRoute : TodoAdd

    /** The answer was lost, and the Board that was read after it does not have the todo. */
    data object NotAdded : TodoAdd

    /**
     * The answer was lost, and so was the Board: the todo may be there. Sending it again could add it twice.
     * [known] are the todos that the Board had before.
     */
    data class Unclear(val draft: TodoDraft, val known: Set<String>) : TodoAdd

    /** Whether a new request cannot repeat one that may have worked. */
    val canSend: Boolean
        get() = when (this) {
            Idle, NoRoute, NotAdded, is Refused -> true
            Sending, Added, is Unclear -> false
        }

    companion object {
        /** What a failed request says about the todo, or null when the computer may have added it. */
        fun of(error: Throwable): TodoAdd? = when {
            error is APIError && error.lacksRoute -> NoRoute
            error is APIError.Status && error.code in 400..499 -> Refused(error.serverMessage)
            generateSequence(error) { it.cause }.any { it is ConnectException || it is UnknownHostException } ->
                Refused(Session.OFFLINE_MESSAGE)
            else -> null
        }
    }
}

internal fun BoardState.todoIds(): Set<String> = cards.orEmpty().filter { it.isTodo }.mapTo(HashSet()) { it.id }

/** Whether this card shows [draft]. The Board leaves Markdown signs out of a title, so only letters and digits count. */
internal fun BoardCard.isFor(draft: TodoDraft): Boolean =
    isTodo && botId == draft.botId && title.filter(Char::isLetterOrDigit) == draft.title.filter(Char::isLetterOrDigit)
