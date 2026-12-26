package bot.seira.companion.ui.home.inbox

import bot.seira.companion.core.AskQuestionAnswer
import bot.seira.companion.core.BoardCard
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.Chat
import bot.seira.companion.core.OptionCard
import bot.seira.companion.core.Routine
import bot.seira.companion.core.RoutineRun
import bot.seira.companion.ui.ApprovalChoices
import bot.seira.companion.ui.WAITING_LINE
import bot.seira.companion.ui.CardSwipe
import bot.seira.companion.ui.ChatUpdate
import bot.seira.companion.ui.RoutineRules
import bot.seira.companion.ui.UpdateKind

internal enum class DecisionKind { APPROVAL, QUESTION, WAITING }

/** How a decision card can be answered without leaving the Inbox. */
internal sealed interface DecisionAnswer {
    /** [details] holds the bot's line under an option, by label. */
    data class Options(
        val labels: List<String>,
        val primary: String?,
        val details: Map<String, String> = emptyMap(),
    ) : DecisionAnswer
    data object InChat : DecisionAnswer
    data object ReviewSkill : DecisionAnswer
    data object None : DecisionAnswer
}

internal object InboxDecisions {
    fun decisions(updates: List<ChatUpdate>): List<ChatUpdate> =
        updates.filter { it.kind == UpdateKind.NEEDS_YOU }

    /** The same count the tab bar badge and the drawer show. */
    fun count(updates: List<ChatUpdate>): Int = decisions(updates).size

    fun kind(card: OptionCard?): DecisionKind = when {
        card == null -> DecisionKind.WAITING
        card.isPermission && card.questions.isEmpty() -> DecisionKind.APPROVAL
        else -> DecisionKind.QUESTION
    }

    fun answer(card: OptionCard?): DecisionAnswer = when {
        card == null || !card.isPending -> DecisionAnswer.None
        card.skillRequest != null -> DecisionAnswer.ReviewSkill
        card.outboundRequest != null || card.teamMemoryRequest != null || card.quotaSwitch != null -> DecisionAnswer.InChat
        card.questions.isNotEmpty() -> pickOne(card) ?: DecisionAnswer.InChat
        card.options.isEmpty() -> DecisionAnswer.None
        else -> DecisionAnswer.Options(card.options, primaryOption(card))
    }

    /** One question with one pick is answered here. More questions, more picks or free words need the chat. */
    private fun pickOne(card: OptionCard): DecisionAnswer.Options? {
        val question = card.questions.singleOrNull()?.takeIf { !it.allowsMultiple && it.options.isNotEmpty() } ?: return null
        return DecisionAnswer.Options(
            labels = question.options.map { it.label },
            primary = null,
            details = question.options.mapNotNull { option ->
                option.detail?.trim()?.takeIf { it.isNotEmpty() }?.let { option.label to it }
            }.toMap(),
        )
    }

    /** What goes to the computer for a tap on [label]: a structured question takes its own answer format. */
    fun reply(card: OptionCard, label: String): String =
        if (card.questions.isEmpty()) label else AskQuestionAnswer.format(card.questions, listOf(listOf(label)))

    /** The one option that lets the bot continue. It gets the filled button. */
    fun primaryOption(card: OptionCard): String? =
        if (card.isPermission) {
            ApprovalChoices.allowChoice(card.options, isPermission = true)
        } else {
            card.options.firstOrNull { !card.refuses(it) }
        }

    fun title(update: ChatUpdate): String =
        update.card?.let { card -> card.questions.singleOrNull()?.question ?: card.title }?.trim().orEmpty()
            .ifEmpty { update.chat.name }

    fun detail(update: ChatUpdate): String? {
        val asked = update.line.trim()
        if (update.card == null) return (if (asked == WAITING_LINE) update.chat.threadTitle.trim() else asked).takeIf { it.isNotEmpty() }
        return update.line.trim().takeIf { it.isNotEmpty() && it != title(update) }
    }
}

/** The stack of decisions: which card is on top, and which can be swiped. */
internal object InboxDeck {
    /** One request. A new request from the same chat is a new card. */
    fun key(update: ChatUpdate): String = "${update.id}:${update.card?.requestId.orEmpty()}"

    /** The cards on the stack: without the ones put off, and with an answer that did not arrive first. */
    fun stack(decisions: List<ChatUpdate>, later: List<String>, unsent: Set<String> = emptySet()): List<ChatUpdate> =
        decisions.filter { key(it) !in later }.sortedBy { key(it) !in unsent }

    /** The cards put off that still wait. */
    fun putOff(decisions: List<ChatUpdate>, later: List<String>): Int = decisions.count { key(it) in later }

    /** Whether a swipe to the right asks to allow. On any other card it opens the chat. */
    fun isSwipeable(update: ChatUpdate): Boolean {
        val card = update.card ?: return false
        return InboxDecisions.answer(card) is DecisionAnswer.Options && CardSwipe.isSwipeable(card)
    }

    /** The request a swipe asked about, or null when it was settled or replaced in the meantime. */
    fun asked(decisions: List<ChatUpdate>, key: String?): ChatUpdate? =
        decisions.firstOrNull { key(it) == key && isSwipeable(it) }
}

internal sealed interface NewsItem {
    val id: String
    val at: Double?

    data class Finished(val update: ChatUpdate, override val at: Double?) : NewsItem {
        override val id: String get() = "done-${update.id}"
    }

    data class RoutineProblem(val routine: Routine, val run: RoutineRun, override val at: Double?) : NewsItem {
        override val id: String get() = "routine-${run.id}"
    }
}

internal object InboxNews {
    const val LIMIT = 20
    const val PROBLEM_WINDOW_MILLIS = 7L * 24 * 60 * 60 * 1000

    fun build(
        updates: List<ChatUpdate>,
        routines: List<Routine>,
        runs: List<RoutineRun>,
        nowMillis: Long,
        /** Every card of the Board. A failed run among them shows there, also after the person moved it to Done. */
        onBoard: List<BoardCard> = emptyList(),
        stampOf: (ChatUpdate) -> Double? = ::taskStamp,
    ): List<NewsItem> {
        val finished = updates
            .filter { it.kind == UpdateKind.TO_REVIEW }
            .map { NewsItem.Finished(it, stampOf(it)) }
        val boardIds = onBoard.mapTo(HashSet()) { it.id }
        val problems = problems(routines, runs, nowMillis)
            .filter { (_, run) -> "routine:${run.id}" !in boardIds }
            .map { (routine, run) -> NewsItem.RoutineProblem(routine, run, run.finishedAt ?: run.scheduledFor) }
        return (finished + problems)
            .sortedWith(compareByDescending<NewsItem> { it.at != null }.thenByDescending { it.at ?: 0.0 })
            .take(LIMIT)
    }

    /**
     * A routine is a problem while its newest run failed. A newer run that
     * started or finished well clears it.
     */
    fun problems(routines: List<Routine>, runs: List<RoutineRun>, nowMillis: Long): List<Pair<Routine, RoutineRun>> {
        val byId = routines.associateBy { it.id }
        return runs.groupBy { it.routineId }.mapNotNull { (id, list) ->
            val routine = byId[id] ?: return@mapNotNull null
            val latest = list.maxByOrNull { it.scheduledFor } ?: return@mapNotNull null
            if (RoutineRules.runStatus(latest.status) != RoutineRules.RunStatus.FAILED) return@mapNotNull null
            val at = latest.finishedAt ?: latest.scheduledFor
            if (nowMillis - at > PROBLEM_WINDOW_MILLIS) null else routine to latest
        }
    }

    fun taskStamp(update: ChatUpdate): Double? {
        val tasks: List<BotTask>? = when (val chat = update.chat) {
            is Chat.BotChat -> chat.bot.tasks
            is Chat.RoomChat -> chat.room.tasks
        }
        return tasks?.firstOrNull { it.threadId == update.chat.threadId }?.let { it.updatedAt ?: it.createdAt }
    }
}
