package bot.seira.companion.core

import kotlinx.serialization.Serializable

/** The morning brief as a deck of decisions. Shapes follow `BriefingView` of the server's phone protocol. */
@Serializable
data class BriefingView(
    val day: String = "",
    val summary: List<String> = emptyList(),
    val cards: List<BriefingCard> = emptyList(),
    val home: BriefingThread? = null,
    /** The next time the brief is posted, epoch milliseconds. */
    val morningAt: Long? = null,
    val rhythmDaysLeft: Int = 0,
) {
    fun without(cardId: String): BriefingView = copy(cards = cards.filterNot { it.id == cardId })
}

@Serializable
data class BriefingThread(val botId: String, val threadId: String)

/** Where Open goes: a chat (both ids) or a page (url). */
@Serializable
data class BriefingOpen(
    val botId: String? = null,
    val threadId: String? = null,
    val url: String? = null,
) {
    val thread: BriefingThread?
        get() = if (!botId.isNullOrBlank() && !threadId.isNullOrBlank()) BriefingThread(botId, threadId) else null

    /** Only an https address opens; any other scheme is dropped. */
    val webUrl: String?
        get() = url?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length > "https://".length }
}

/**
 * [kind] and [swipe] stay wire strings: a value this build does not know reads as a plain open card,
 * so a swipe never runs an action the app did not recognise.
 */
@Serializable
data class BriefingCard(
    val id: String,
    val kind: String = "",
    val title: String = "",
    val text: String = "",
    val why: String? = null,
    val source: String? = null,
    val at: Long? = null,
    val swipe: String = "open",
    val accept: String? = null,
    val open: BriefingOpen? = null,
    val skipForgets: Boolean = false,
) {
    val runsAction: Boolean get() = swipe == "act" && !accept.isNullOrBlank()
}

@Serializable
data class BriefingActionAnswer(
    val ok: Boolean = false,
    val open: BriefingThread? = null,
    val view: BriefingView? = null,
)

/** The computer refused the brief for this phone. It says nothing about the pairing itself. */
class BriefingRefused : java.io.IOException("The brief is not open to this phone.")

enum class BriefingAction(val wire: String) {
    ACCEPT("accept"),
    SKIP("skip"),
    LATER("later"),
    UNDO("undo"),
}

/** What a swipe to the right, or the main button, does for one card. */
sealed interface BriefingPrimary {
    /** Runs the card's own action on the server. Only a card the server marked "act" gets this. */
    data class Accept(val cardId: String) : BriefingPrimary
    data class OpenChat(val thread: BriefingThread) : BriefingPrimary
    data class OpenPage(val url: String) : BriefingPrimary
    data object Nothing : BriefingPrimary
}

object BriefingRules {
    /** How long the server keeps a skip or a later undoable. */
    const val UNDO_WINDOW_MS = 30_000L

    fun primary(card: BriefingCard): BriefingPrimary {
        if (card.runsAction) return BriefingPrimary.Accept(card.id)
        val target = card.open ?: return BriefingPrimary.Nothing
        target.thread?.let { return BriefingPrimary.OpenChat(it) }
        target.webUrl?.let { return BriefingPrimary.OpenPage(it) }
        return BriefingPrimary.Nothing
    }

    /** The label of the main button: the card's own words, or "Open" for a card that only opens. */
    fun primaryLabel(card: BriefingCard, open: String): String =
        if (card.runsAction) card.accept.orEmpty() else open

    /** Whether the deck entry shows: only for a computer that serves the brief and has a card for the person. */
    fun showsEntry(view: BriefingView?): Boolean = view != null && view.cards.isNotEmpty()

    /** The moment a local notification fires, or null when there is none or it is not in the future. */
    fun notifyAt(view: BriefingView?, now: Long): Long? =
        view?.morningAt?.takeIf { it > now }
}
