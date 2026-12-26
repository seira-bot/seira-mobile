package bot.seira.companion.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

/** `GET /api/inbox`, read for the asks alone. Rows stay JSON so that a newer kind of row never breaks the others. */
@Serializable
internal data class InboxResponse(
    val rows: List<JsonElement>,
    /** The bot of the person's own inbox on a team server; null on a desktop. */
    val botId: String? = null,
) {
    val openAsks: OpenAsks
        get() {
            // A team server lists only what was sent to the person's inbox, not the asks in their own chats.
            var complete = botId == null && rows.size < OpenAsks.MAX_ROWS
            val waiting = rows.mapNotNull { row ->
                try {
                    CompanionJson.decodeFromJsonElement<InboxRow>(row)
                } catch (_: SerializationException) {
                    complete = false
                    null
                } catch (_: IllegalArgumentException) {
                    complete = false
                    null
                }
            }.filter { it.kind == "ask" && it.tab == "needs-you" }
            return OpenAsks(
                cards = waiting.mapNotNull { row ->
                    val card = row.card ?: return@mapNotNull null
                    if (!card.isPending) return@mapNotNull null
                    OpenAsk(row.origin?.threadId, row.origin?.messageId ?: row.id, row.at, card)
                },
                words = waiting.filter { it.card == null && it.text.isNotBlank() }
                    .mapNotNull { row -> row.origin?.let { it.threadId to row.text } }
                    .distinctBy { it.first }
                    .toMap(),
                complete = complete,
            )
        }
}

@Serializable
internal data class InboxRow(
    val id: String,
    val kind: String,
    val tab: String,
    val text: String = "",
    val at: Double,
    val origin: InboxOrigin? = null,
    val card: OptionCard? = null,
)

@Serializable
internal data class InboxOrigin(val threadId: String, val messageId: String? = null)

/** A card the computer lists as waiting for the person, also when the phone does not hold its chat. */
data class OpenAsk(
    /** The conversation that asked; null when the person may not open it. */
    val threadId: String?,
    val messageId: String,
    val at: Double,
    val card: OptionCard,
)

/** What the computer says waits for the person. The desktop's Inbox shows the same list. */
data class OpenAsks(
    /** Newest first. */
    val cards: List<OpenAsk> = emptyList(),
    /** What a password, sign-in or connect card asks, by thread. Those are answered in the chat. */
    val words: Map<String, String> = emptyMap(),
    /** False when the list can miss an ask, so a card that is not in it can still wait. */
    val complete: Boolean = true,
) {
    internal companion object {
        /** The computer sends no more rows than this. */
        const val MAX_ROWS = 200
    }
}

/** What became of an answer to a card. */
sealed interface AskResult {
    /** The computer took it. [outcome] is what it did with it, when it says. */
    data class Taken(val outcome: String?) : AskResult {
        /** The request no longer waited, so nothing used the answer. */
        val closed: Boolean get() = outcome == "unavailable"
    }

    /** Nothing arrived, so the card still waits. */
    data class Failed(val message: String) : AskResult
}

enum class AsksRead { LOADED, UNAVAILABLE, FAILED }

private const val MAX_SETTLED_ASKS = 200

/** Every request the phone holds an unanswered card for. */
internal fun CompanionState.heldAsks(): Set<String> = messages.values.flatMapTo(HashSet()) { thread ->
    thread.mapNotNull { message -> message.card?.takeIf(OptionCard::isPending)?.requestId }
}

/**
 * The computer took an answer to [requestId]: the card stops waiting now, not when the patched message arrives. A
 * missed patch would otherwise leave an answered card on the screen.
 */
fun CompanionState.settleAsk(requestId: String, threadId: String): CompanionState {
    val settled = ((settledAsks - requestId) + (requestId to threadId)).entries
        .toList().takeLast(MAX_SETTLED_ASKS).associate { it.key to it.value }
    val next = copy(settledAsks = settled)
    return if (next.pendingApprovals.any { it.threadId == threadId }) next else next.notWaiting(threadId)
}

/** The bot's next frame says what it does. Until then, it does not wait for the person any more. */
private fun CompanionState.notWaiting(threadId: String): CompanionState {
    fun quiet(activity: String?) = activity.takeIf { it != WAITING_ON_YOU }
    return copy(
        bots = bots.map { bot ->
            if (bot.threadId != threadId && bot.tasks.orEmpty().none { it.threadId == threadId }) return@map bot
            bot.copy(
                activity = if (bot.threadId == threadId) quiet(bot.activity) else bot.activity,
                tasks = bot.tasks?.map { if (it.threadId == threadId) it.copy(activity = quiet(it.activity)) else it },
            )
        },
    )
}

/**
 * Takes the computer's list. [held] are the requests the phone held when it asked: one of them that the list leaves out
 * was answered, passed or expired, while a card that arrived since then still waits. [readAt] is when the phone asked.
 */
internal fun CompanionState.withOpenAsks(list: OpenAsks, held: Set<String>, readAt: Long = 0): CompanionState {
    val open = list.cards.mapNotNullTo(HashSet()) { it.card.requestId }
    val closed = if (list.complete) closedAsks + held else closedAsks
    return copy(openAsks = list, openAsksReadAt = readAt, closedAsks = closed - open)
}

/** The computer has no list for this phone, so the phone's own reading of the chats stands. */
internal fun CompanionState.withoutOpenAsks(): CompanionState = copy(openAsks = null, closedAsks = emptySet())

/** The listed asks that no chat on the phone holds. */
internal fun CompanionState.listedApprovals(): List<PendingApproval> = openAsks?.cards.orEmpty().mapNotNull { ask ->
    val threadId = ask.threadId ?: return@mapNotNull null
    val requestId = ask.card.requestId
    if (requestId in settledAsks || transcript(threadId).any { it.card?.requestId == requestId }) return@mapNotNull null
    val message = Message(id = ask.messageId, role = Message.Role.BOT, kind = Message.Kind.OPTIONS, at = ask.at, card = ask.card)
    PendingApproval(threadId, message)
}

/**
 * The questions on [branch] that the person has written past, by the computer's rule: in a chat with one bot any later
 * line passes them, in a room only a reply to the question does. Used without a complete list.
 */
internal fun passedQuestions(branch: List<Message>, room: Boolean): Set<String> {
    val passed = mutableSetOf<String>()
    val repliedTo = mutableSetOf<String>()
    var spoke = false
    for (message in branch.asReversed()) {
        if (message.role == Message.Role.USER) {
            if (message.from != null || message.via == "api") continue
            spoke = true
            message.replyToId?.let(repliedTo::add)
        } else if (message.card?.asksQuestion == true && if (room) message.id in repliedTo else spoke) {
            passed += message.id
        }
    }
    return passed
}

private val OptionCard.asksQuestion: Boolean get() = requestType == "question" || questionRequest != null
