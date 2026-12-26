package bot.seira.companion.notifications

import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.OptionCard

/** The request behind a notification in the shade, and when the notification was posted. */
data class PostedAsk(val requestId: String, val threadId: String, val postedAt: Long)

/** Which approval and question notifications have nothing left to ask. */
object ClosedAsks {
    /** The list must be this much newer than a notification to close it: the two can cross. */
    const val FRESH_MILLIS = 30_000L

    /** The parts of [state] that can close an ask. The caller looks at the shade only when they change. */
    fun signal(state: CompanionState): Any =
        listOf(state.settledAsks.keys, state.closedAsks, state.openAsksReadAt, state.pendingApprovals.map { it.message.id })

    fun isClosed(state: CompanionState, ask: PostedAsk): Boolean {
        if (ask.requestId in state.settledAsks || ask.requestId in state.closedAsks) return true
        val held = state.messages[ask.threadId].orEmpty().mapNotNull { it.card }.filter { it.requestId == ask.requestId }
        if (held.isNotEmpty()) return held.none(OptionCard::isPending)
        val list = state.openAsks?.takeIf { it.complete } ?: return false
        return state.openAsksReadAt - ask.postedAt > FRESH_MILLIS && list.cards.none { it.card.requestId == ask.requestId }
    }
}
