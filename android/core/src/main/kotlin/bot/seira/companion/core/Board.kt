package bot.seira.companion.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement

/** The four columns of the Board, in the order it shows them. */
enum class BoardColumn(val wire: String) {
    TODO("todo"),
    WORKING("working"),
    NEEDS_YOU("needs-you"),
    DONE("done"),
}

enum class BoardCardState(val wire: String) {
    QUEUED("queued"),
    RUNNING("running"),
    WAITING_TEAMMATE("waiting-teammate"),
    NEEDS_INPUT("needs-input"),
    WAITING_ON_YOU("waiting-on-you"),
    FAILED("failed"),
    COMPLETED("completed"),
    CLOSED("closed"),
    OPEN("open"),
    SCHEDULED("scheduled"),
    UNASSIGNED("unassigned"),
}

/** Who moved a card to Done: a person with a name, or a bot. */
@Serializable
data class BoardCloser(val kind: String, val name: String? = null, val botId: String? = null)

/** How many hand-offs of a goal are done, of those the person may see. */
@Serializable
data class BoardProgress(val done: Int, val total: Int)

/** One piece of work on the Board, with the fields the list shows and the moves need. */
data class BoardCard(
    val id: String,
    val column: BoardColumn,
    /** Null for a state this build does not know. The card still shows in its column. */
    val state: BoardCardState? = null,
    /** Empty when the conversation has no title yet. */
    val title: String = "",
    /** Empty for a todo that has no bot yet. */
    val botId: String = "",
    /** The conversation to open. Absent for work that never reached one. */
    val threadId: String? = null,
    val question: String? = null,
    val error: String? = null,
    val closedBy: BoardCloser? = null,
    /** Milliseconds since 1970. */
    val updatedAt: Double = 0.0,
    /** A todo, the only kind that a person can start or send back to its bot. */
    val isTodo: Boolean = false,
    /** The automation behind the work. The computer starts such a todo only at its set time. */
    val routineId: String? = null,
    /** The parent of the hand-offs of one goal. */
    val isGoal: Boolean = false,
    /** The goal that this card is a part of. */
    val parentCardId: String? = null,
    /** Only on a goal. */
    val progress: BoardProgress? = null,
    /** A conversation that made no progress for a day. The computer puts it in Needs you. */
    val isStuck: Boolean = false,
    /** A conversation in Working whose bot does nothing now. */
    val isIdle: Boolean = false,
    /** The bot's newest words. */
    val statusLine: String? = null,
) {
    /** Where a person may move this card. The computer refuses every other move. */
    val move: BoardColumn?
        get() {
            if (isGoal) return null
            if (column == BoardColumn.NEEDS_YOU) return BoardColumn.DONE
            if (!isTodo || botId.isEmpty() || routineId != null) return null
            return when (column) {
                BoardColumn.TODO -> BoardColumn.WORKING
                BoardColumn.DONE -> BoardColumn.TODO
                else -> null
            }
        }

    /** The bot's question or the failure's own words, only while the card asks for them. */
    val detail: String?
        get() = when (state) {
            BoardCardState.NEEDS_INPUT -> question
            BoardCardState.FAILED -> error
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }

    /** What a part of a goal says for itself: the question, the problem, or else the bot's newest words. */
    val words: String?
        get() = detail ?: statusLine?.trim()?.takeIf { it.isNotEmpty() }

    /** The exact conversation a tap opens, or null when this phone does not know it. */
    fun chat(state: CompanionState): Chat? {
        val thread = threadId?.takeIf { it.isNotBlank() } ?: return null
        return state.chat(ChatTarget.Bot(botId, thread))
            ?: state.roomOwningTask(thread)?.let { state.chat(ChatTarget.Room(it.id, thread)) }
    }

    /** The name of the person or bot that moved the card to Done, or null when nobody is named. */
    fun closerName(state: CompanionState): String? {
        val by = closedBy?.takeIf { this.state == BoardCardState.CLOSED } ?: return null
        val name = if (by.kind == "bot") by.botId?.let(state::bot)?.name else by.name
        return name?.takeIf { it.isNotEmpty() }
    }
}

/** The answer of `GET /api/board`. A card this build cannot place, such as one in a new column, is left out. */
@Serializable(with = BoardViewSerializer::class)
data class BoardView(val cards: List<BoardCard> = emptyList())

@Serializable
private data class BoardCardWire(
    val id: String,
    val column: String,
    val state: String? = null,
    val title: String? = null,
    val botId: String? = null,
    val threadId: String? = null,
    val question: String? = null,
    val error: String? = null,
    val closedBy: JsonElement? = null,
    val updatedAt: Double? = null,
    val kind: String? = null,
    val routineId: String? = null,
    val parentCardId: String? = null,
    val children: JsonElement? = null,
    val stuck: JsonElement? = null,
    val idle: JsonElement? = null,
    val statusLine: JsonElement? = null,
)

object BoardViewSerializer : KSerializer<BoardView> {
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): BoardView {
        val input = decoder as? JsonDecoder
            ?: throw SerializationException("BoardView can only be decoded from JSON")
        val cards = (input.decodeJsonElement() as? JsonObject)?.get("cards") as? JsonArray
            ?: throw SerializationException("BoardView needs a list of cards")
        return BoardView(cards.mapNotNull { card(input, it) }.distinctBy { it.id })
    }

    private fun card(input: JsonDecoder, entry: JsonElement): BoardCard? {
        val wire = runCatching { input.json.decodeFromJsonElement<BoardCardWire>(entry) }.getOrNull() ?: return null
        val column = BoardColumn.entries.firstOrNull { it.wire == wire.column } ?: return null
        return BoardCard(
            id = wire.id,
            column = column,
            state = BoardCardState.entries.firstOrNull { it.wire == wire.state },
            title = wire.title.orEmpty(),
            botId = wire.botId.orEmpty(),
            threadId = wire.threadId,
            question = wire.question,
            error = wire.error,
            closedBy = wire.closedBy?.let { runCatching { input.json.decodeFromJsonElement<BoardCloser>(it) }.getOrNull() },
            updatedAt = wire.updatedAt ?: 0.0,
            isTodo = wire.kind == "todo",
            routineId = wire.routineId,
            isGoal = wire.kind == "goal",
            parentCardId = wire.parentCardId,
            progress = wire.children?.let { runCatching { input.json.decodeFromJsonElement<BoardProgress>(it) }.getOrNull() },
            isStuck = wire.stuck.isTrue(),
            isIdle = wire.idle.isTrue(),
            statusLine = (wire.statusLine as? JsonPrimitive)?.takeIf { it.isString }?.content,
        )
    }

    private fun JsonElement?.isTrue(): Boolean = (this as? JsonPrimitive)?.booleanOrNull == true

    override fun serialize(encoder: Encoder, value: BoardView): Unit =
        throw SerializationException("The phone only reads the Board")
}

/** How one read of the Board ended. */
sealed interface BoardAnswer {
    data class View(val view: BoardView) : BoardAnswer

    /** This computer has no Board for phones. */
    data object Unavailable : BoardAnswer

    /** The computer has a Board, and this phone may not read it. */
    data object Refused : BoardAnswer

    data object Failed : BoardAnswer

    companion object {
        internal const val ADMIN_ONLY = "forbidden: this session lacks the admin scope"

        /**
         * A server without the route answers 404 to an owner's phone. To a client session it answers 403 and asks for
         * the admin scope, because it asks that for every route it does not list. A server with the route asks only for
         * the client scope.
         */
        fun of(error: Throwable): BoardAnswer = when {
            error !is APIError.Status -> Failed
            error.code == 404 -> Unavailable
            error.code == 403 -> if (error.serverMessage?.startsWith(ADMIN_ONLY) == true) Unavailable else Refused
            else -> Failed
        }
    }
}

/** How a move of a card ended. */
sealed interface BoardMoveOutcome {
    data object Moved : BoardMoveOutcome

    /** The person can no longer see the card. */
    data object Gone : BoardMoveOutcome

    /** Nothing changed. [reason] is the computer's own words, or null when it gave none. */
    data class Failed(val reason: String?) : BoardMoveOutcome
}

/** What the Inbox shows of the Board. */
data class BoardState(
    /** Null until the computer sent a Board. */
    val cards: List<BoardCard>? = null,
    val problem: Problem? = null,
    /** The computer said that it has no Board. */
    val isUnavailable: Boolean = false,
    /** The threads that waited for the person when [cards] were read. An answer since then settles their questions. */
    val waitingWhenRead: Set<String> = emptySet(),
) {
    enum class Problem { REFUSED, FAILED }

    /** Whether the Inbox offers the Board: from the first answer on, unless the computer has none. */
    val isOffered: Boolean get() = cards != null || problem != null
    val isEmpty: Boolean get() = cards?.isEmpty() == true

    /**
     * The cards that a column shows, in the order the computer sent them. A part of a goal shows on the screen of its
     * goal, and only a part whose goal is missing shows here.
     */
    fun cardsIn(column: BoardColumn): List<BoardCard> {
        val goals = cards.orEmpty().filter { it.isGoal }.mapTo(HashSet()) { it.id }
        return cards.orEmpty().filter { it.column == column && (it.isGoal || it.parentCardId !in goals) }
    }

    /** The work that needs the person: every part of a goal on its own, and a goal only when none of its parts does. */
    fun needsYouCards(): List<BoardCard> = cards.orEmpty()
        .filter { it.column == BoardColumn.NEEDS_YOU && (!it.isGoal || needsYouIn(it.id) == 0) }

    fun goal(id: String): BoardCard? = cards?.firstOrNull { it.isGoal && it.id == id }

    /** The parts of one goal, those that need the person first, and the newest first among equals. */
    fun partsOf(goalId: String): List<BoardCard> = cards.orEmpty()
        .filter { !it.isGoal && it.parentCardId == goalId }
        .sortedWith(compareBy<BoardCard> { it.partRank }.thenByDescending { it.updatedAt })

    /** How many parts of one goal need the person. */
    fun needsYouIn(goalId: String): Int =
        cards.orEmpty().count { !it.isGoal && it.parentCardId == goalId && it.column == BoardColumn.NEEDS_YOU }

    /** What the computer counted, or a count of the parts when it sent none. */
    fun progressOf(goal: BoardCard): BoardProgress = goal.progress
        ?: partsOf(goal.id).let { parts -> BoardProgress(parts.count { it.column == BoardColumn.DONE }, parts.size) }

    private val BoardCard.partRank: Int
        get() = if (isIdle) PART_ORDER.size else PART_ORDER.indexOf(column)

    /** A failed read keeps the last cards, and does not bring back a Board that the computer said it does not have. */
    fun after(answer: BoardAnswer, waiting: Set<String> = emptySet()): BoardState = when (answer) {
        is BoardAnswer.View -> BoardState(cards = answer.view.cards, waitingWhenRead = waiting)
        BoardAnswer.Unavailable -> BoardState(isUnavailable = true)
        BoardAnswer.Refused -> BoardState(problem = Problem.REFUSED)
        BoardAnswer.Failed -> if (isUnavailable) this else copy(problem = Problem.FAILED)
    }

    private companion object {
        val PART_ORDER = listOf(BoardColumn.NEEDS_YOU, BoardColumn.WORKING, BoardColumn.TODO, BoardColumn.DONE)
    }
}
