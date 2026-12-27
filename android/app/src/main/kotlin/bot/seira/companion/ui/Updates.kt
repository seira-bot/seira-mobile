package bot.seira.companion.ui

import androidx.compose.runtime.Immutable
import bot.seira.companion.core.ActivityDetail
import bot.seira.companion.core.Chat
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Message
import bot.seira.companion.core.OptionCard
import bot.seira.companion.core.PendingApproval
import bot.seira.companion.core.forTask
import bot.seira.companion.core.isStatusNotice
import bot.seira.companion.core.label
import bot.seira.companion.core.previewLine
import bot.seira.companion.core.rosterPreview
import bot.seira.companion.core.takeLastCharacters
import bot.seira.companion.core.visibleTasks
import bot.seira.companion.core.waitingChats

/**
 * What the Updates pill shows: only the chats doing something — the port of
 * `ios/App/Updates.swift`.
 *
 * Three kinds, in the order a person cares about them — a bot that has stopped
 * and needs an answer, a bot mid-turn, and a bot that finished with something you
 * have not read. A bot that is idle and read is not an update and never appears
 * here; that is what the roster below is for.
 */
internal enum class UpdateKind { NEEDS_YOU, WORKING, TO_REVIEW }

@Immutable
internal data class ChatUpdate(
    val chat: Chat,
    val kind: UpdateKind,
    /** One line under the name — the question, what it is doing, or what it said. */
    val line: String,
    /** The card to answer, when [kind] is [UpdateKind.NEEDS_YOU]. */
    val card: OptionCard? = null,
    /** The message that holds [card], so a tap can land on it. */
    val messageId: String? = null,
) {
    val id: String get() = chat.conversationId
}

private const val WAITING_ON_YOU = "waiting-on-you"

/** The line of a chat that waits for a reason the phone does not know. */
internal const val WAITING_LINE = "Waiting on you"

internal fun CompanionState.waitingCount(): Int = waitingChats().size

/**
 * Every chat worth a line on the pill and the sheet. [detail] is the reader's
 * Activity setting: the lines fold tool calls and webhooks by the same rule as
 * the roster, so Hidden means hidden here too (MOCA-204, as on iOS).
 */
internal fun CompanionState.updates(detail: ActivityDetail): List<ChatUpdate> =
    updates(pendingApprovals, detail)

/**
 * The same derivation for a caller that already holds the pending approvals.
 * [CompanionState.pendingApprovals] walks every thread's visible transcript, and
 * the roster reads it for its own rows on the frame it draws the pill.
 */
internal fun CompanionState.updates(pending: List<PendingApproval>, detail: ActivityDetail): List<ChatUpdate> {
    val out = mutableListOf<ChatUpdate>()
    val seen = mutableSetOf<String>()

    // Newest approval first, one per conversation: the pill headlines the most recent
    // thing that stopped, and the sheet lists the rest.
    for (approval in pending) {
        val chat = ThreadResolution.chatOrNull(this, approval.threadId) ?: continue
        if (!seen.add(chat.conversationId)) continue
        val card = approval.message.card
        // The short form, as iOS writes it: a held send reads "Linear · Create
        // linear comment ×2", never its raw arguments.
        out += ChatUpdate(chat, UpdateKind.NEEDS_YOU, card?.previewLine.orEmpty(), card, approval.message.id)
    }

    for (bot in bots) {
        if (bot.hidden == true) continue
        // Old desktops expose only the selected conversation. New desktops
        // expose each task's own runtime flags, including active siblings.
        val conversations = if (bot.tasks == null) listOf(bot)
            else bot.visibleTasks.mapNotNull { bot.forTask(it.threadId) }
        for (conversation in conversations) {
            val chat = Chat.BotChat(conversation)
            if (!seen.add(chat.conversationId)) continue
            val held = pendingQueued[conversation.threadId]?.size ?: 0
            when {
                conversation.activity == WAITING_ON_YOU ->
                    out += ChatUpdate(chat, UpdateKind.NEEDS_YOU, openAsks?.words?.get(conversation.threadId) ?: WAITING_LINE)
                held > 0 ->
                    out += ChatUpdate(
                        chat, UpdateKind.WORKING,
                        if (held == 1) "Queued — waiting for an available slot" else "$held messages queued",
                    )
                conversation.busy == true ->
                    out += ChatUpdate(chat, UpdateKind.WORKING, workingLine(chat.threadId, detail))
                conversation.unread ->
                    out += ChatUpdate(chat, UpdateKind.TO_REVIEW, lastLine(chat.threadId, detail))
            }
        }
    }

        for (room in rooms) {
            val chat = Chat.RoomChat(room)
            if (chat.conversationId in seen) continue
            val held = pendingQueued[room.threadId]?.size ?: 0
            when {
                held > 0 -> {
                    seen += chat.conversationId
                    out += ChatUpdate(
                        chat, UpdateKind.WORKING,
                        if (held == 1) "Queued — waiting for an available slot" else "$held messages queued",
                    )
                }
                room.busyBotId != null -> {
                seen += chat.conversationId
                out += ChatUpdate(chat, UpdateKind.WORKING, workingLine(room.threadId, detail))
            }
            room.unread -> {
                seen += chat.conversationId
                out += ChatUpdate(chat, UpdateKind.TO_REVIEW, lastLine(room.threadId, detail))
            }
        }
    }

    // Stable, so what each pass appended survives the grouping: approvals newest
    // first, then bots and rooms in fleet order.
    return out.sortedBy(ChatUpdate::kind)
}

/**
 * Every ask that waits, for the Inbox: a chat with two open cards has two rows here and one in [updates]. A chat that
 * waits without a card (a password, a sign-in) comes last, with its words.
 */
internal fun CompanionState.decisions(updates: List<ChatUpdate>, pending: List<PendingApproval> = pendingApprovals): List<ChatUpdate> =
    pending.mapNotNull { approval ->
        val chat = ThreadResolution.chatOrNull(this, approval.threadId) ?: return@mapNotNull null
        val card = approval.message.card ?: return@mapNotNull null
        ChatUpdate(chat, UpdateKind.NEEDS_YOU, card.previewLine, card, approval.message.id)
    } + updates.filter { it.kind == UpdateKind.NEEDS_YOU && it.card == null }

private fun CompanionState.workingLine(threadId: String, detail: ActivityDetail): String {
    val live = streaming[threadId]
    if (!live.isNullOrEmpty()) return live.takeLastCharacters(STREAM_TAIL).replace('\n', ' ')
    // A tool's name is often its raw command line. Only a reader who wants tool
    // calls sees it; a status notice is for everyone.
    val last = visibleTranscript(threadId).lastOrNull()
    if (last?.kind == Message.Kind.ACTIVITY && (detail != ActivityDetail.HIDDEN || isStatusNotice(last))) {
        last.tool?.let { return it.label }
    }
    return WORKING_LINE
}

/** What the chat last said, read by the roster's rule (no digest, webhook as its task). */
private fun CompanionState.lastLine(threadId: String, detail: ActivityDetail): String =
    rosterPreview(visibleTranscript(threadId), detail)

/** How much of a streaming turn the working line carries. */
private const val STREAM_TAIL = 120

private const val WORKING_LINE = "Working…"

/**
 * The words the pill and the sheet put around a derivation, kept out of the
 * composables so they can be pinned without a device.
 */
internal object UpdatesSummary {
    /** At most this many faces stack in the pill. */
    const val MASCOTS = 3

    /** The pill's first line: who, and what they are doing about it. */
    fun headline(updates: List<ChatUpdate>): String {
        val first = updates.firstOrNull() ?: return "All quiet"
        return when (first.kind) {
            UpdateKind.NEEDS_YOU -> "${first.chat.name} needs you"
            UpdateKind.WORKING -> "${first.chat.name} is working"
            UpdateKind.TO_REVIEW -> "${first.chat.name} has an update"
        }
    }

    /**
     * The pill's second line: the one update's own line while it is alone, and
     * how many others there are once it is not.
     */
    fun subline(updates: List<ChatUpdate>): String {
        val first = updates.firstOrNull() ?: return "Nothing needs you"
        val rest = updates.size - 1
        if (rest == 0) return first.line.ifEmpty { " " }
        return if (rest == 1) "1 more update" else "$rest more updates"
    }

    /** The sheet's header, beside the title. */
    fun count(updates: List<ChatUpdate>): String =
        if (updates.isEmpty()) "All quiet" else "${updates.size} active"

    fun section(kind: UpdateKind): String = when (kind) {
        UpdateKind.NEEDS_YOU -> "Needs you"
        UpdateKind.WORKING -> "Working"
        UpdateKind.TO_REVIEW -> "To review"
    }

    /**
     * The heading as the sheet draws it. Uppercased by the invariant rules, which
     * is what Swift's `uppercased()` does — a reader in `tr-TR` must still read
     * WORKING and not WORKİNG.
     */
    fun sectionLabel(kind: UpdateKind): String = section(kind).uppercase()
}
