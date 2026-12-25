package bot.seira.companion.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val WAITING_ON_YOU = "waiting-on-you"

/** Everything that needs the person now. The Inbox, its tab, the Board and the app icon all show [count]. */
data class NeedsYou(
    /** The conversations that wait for an answer. */
    val chats: Set<ChatTarget> = emptySet(),
    /** The rest of the Needs you column of the Board: failed runs, failed hand-offs, stuck work and other waits. */
    val cards: List<BoardCard> = emptyList(),
) {
    val count: Int get() = chats.size + cards.size
}

/** The conversations with an open question or approval, or whose bot stopped to wait for the person. */
fun CompanionState.waitingChats(): Set<ChatTarget> {
    val waiting = mutableSetOf<ChatTarget>()
    for (threadId in pendingApprovals.mapTo(mutableSetOf(), PendingApproval::threadId)) {
        chatOfThread(threadId)?.let { waiting += it.target }
    }
    for (bot in bots) {
        if (bot.hidden == true) continue
        val tasks = bot.tasks
        if (tasks == null) {
            if (bot.activity == WAITING_ON_YOU) waiting += ChatTarget.Bot(bot.id, bot.threadId)
            continue
        }
        val firstByThread = mutableMapOf<String, BotTask>()
        for (task in tasks) {
            val first = firstByThread.getOrPut(task.threadId) { task }
            if (task.routineRunId != null) continue
            val activity = first.activity ?: if (task.threadId == bot.threadId) bot.activity else null
            if (activity == WAITING_ON_YOU) waiting += ChatTarget.Bot(bot.id, task.threadId)
        }
    }
    return waiting
}

/** The chat that holds a thread, or null when the phone does not know the thread. */
fun CompanionState.chatOfThread(threadId: String): Chat? =
    botForThread(threadId)?.let(Chat::BotChat)
        ?: roomForThread(threadId)?.let(Chat::RoomChat)
        ?: roomOwningTask(threadId)?.let { chat(ChatTarget.Room(it.id, threadId)) }

/** Joins the chats that wait with the Board. A question shows once, and a failure is its own item, also in a chat that waits. */
fun CompanionState.needsYou(board: BoardState): NeedsYou {
    val chats = waitingChats()
    val waiting = chats.mapTo(HashSet()) { it.threadId }
    return NeedsYou(
        chats,
        board.needsYouCards().filter { card ->
            val thread = card.threadId
            card.state == BoardCardState.FAILED || thread == null || thread !in waiting && thread !in board.waitingWhenRead
        },
    )
}

/**
 * Reads the Board again when its Needs you column can have changed, also while no screen shows it, so that the number
 * on the app icon stays right. A computer without a Board for this phone is asked once per connection.
 */
class NeedsYouKeeper(private val session: Session) {
    suspend fun run() {
        combine(session.status, session.runtimeEpoch) { status, runtime -> (status is Session.Status.Live) to runtime }
            .distinctUntilChanged()
            .collectLatest { (live, _) ->
                if (!live) return@collectLatest
                var asked = false
                val work = session.state.map { it.waitingChats() to it.busyThreads() }.distinctUntilChanged()
                combine(work, session.needsYouSignals) { now, signals -> now to signals }
                    .conflate()
                    .collect {
                        val board = session.board.value
                        val refused = board.isUnavailable || board.problem == BoardState.Problem.REFUSED
                        if (asked && refused) return@collect
                        asked = true
                        session.loadBoard()
                        delay(REREAD_MILLIS)
                    }
            }
    }

    private companion object {
        /** The shortest time between two reads. */
        const val REREAD_MILLIS = 2_000L
    }
}

/** Whether work on the Board can have started or stopped to need the person. */
internal val Frame.changesNeedsYou: Boolean
    get() = when (this) {
        is Frame.Notify -> true
        is Frame.Unknown -> kind == "todos" || kind == "routine.run"
        else -> false
    }

private fun CompanionState.busyThreads(): Set<String> = buildSet {
    for (bot in bots) {
        if (bot.busy == true) add(bot.threadId)
        bot.tasks.orEmpty().forEach { if (it.busy == true) add(it.threadId) }
    }
    for (room in rooms) if (room.busyBotId != null) add(room.threadId)
}
