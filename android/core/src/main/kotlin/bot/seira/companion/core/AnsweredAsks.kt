package bot.seira.companion.core

import kotlinx.serialization.Serializable

/** Who answered; `name` for a person signed in to the server, or a bot. */
@Serializable
data class Answerer(val kind: String, val name: String? = null)

/** A question or an approval that was already answered (`GET /api/needs-you/answered`). */
@Serializable
data class AnsweredAsk(
    val id: String,
    /** When the bot asked, not when the answer came. */
    val at: Double,
    val botId: String,
    val threadId: String,
    val kind: String,
    val title: String,
    /** An approval: the tool's name, never what it was called with. */
    val tool: String? = null,
    /** "answer", "allow" or "deny". */
    val answer: String,
    /** A question: the answer's words. */
    val text: String? = null,
    val answeredBy: Answerer? = null,
)

@Serializable
internal data class AnsweredAsksResponse(val items: List<AnsweredAsk>)

sealed interface AnsweredAsksResult {
    data class Loaded(val items: List<AnsweredAsk>) : AnsweredAsksResult
    /** The computer has no such list, or this pairing may not read it. */
    data object Unavailable : AnsweredAsksResult
    data object Failed : AnsweredAsksResult
}
