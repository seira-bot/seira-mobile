package bot.seira.companion.core

/** What the phone says after a Walkie turn, and how Markdown sounds. Port of `Walkie.swift`. */
object Walkie {
    /** The fixed sentences that the phone says itself. */
    data class Copy(
        val secret: String = "It needs a credential from you. Open the chat to enter it.",
        val code: String = "Code omitted.",
        val link: String = "a link",
        val rest: String = "The rest is in the chat.",
    )

    /** How the computer names the person's message: the line itself, or the queue entry that becomes the line. */
    sealed interface Sent {
        data class Line(val messageId: String) : Sent
        data class Held(val queueId: String) : Sent
    }

    /**
     * Null when no reply can be matched: the computer did not say which message it stored, or it added the message to
     * a turn that was already running. The text of that turn can answer the request before it.
     */
    fun sent(receipt: SendReceipt): Sent? = when (receipt) {
        is SendReceipt.Queued -> Sent.Held(receipt.queueId)
        is SendReceipt.Sent -> if (receipt.steered) null else receipt.messageId?.let(Sent::Line)
    }

    /** True when a message that waited went into a running turn after all, so it gets no reply of its own. */
    fun joinedRunningTurn(transcript: List<Message>, sent: Sent): Boolean =
        transcript.firstOrNull { it.isLineOf(sent) }?.steered == true

    private fun Message.isLineOf(sent: Sent): Boolean = role == Message.Role.USER && when (sent) {
        is Sent.Line -> id == sent.messageId
        is Sent.Held -> queueId == sent.queueId
    }

    /**
     * The answer to [sent], or null while there is none. It counts only from the person's own line up to the next
     * turn, so an answer to another message is never taken for this one. While the bot is busy only an open question
     * counts, because the bot waits for it.
     */
    fun settledReply(transcript: List<Message>, sent: Sent, busy: Boolean, copy: Copy = Copy()): String? {
        val own = transcript.indexOfFirst { it.isLineOf(sent) }
        if (own < 0 || transcript[own].steered == true) return null
        // Messages that waited together start one turn together.
        val after = transcript.drop(own + 1)
            .let { rest -> if (sent is Sent.Held) rest.dropWhile { it.role == Message.Role.USER && it.queueId != null } else rest }
        val turn = after.takeWhile { it.role != Message.Role.USER || it.steered == true }
        val fresh = turn.filter { it.role == Message.Role.BOT }
        if (busy && turn.size == after.size) {
            return fresh.lastOrNull { it.kind == Message.Kind.OPTIONS && it.card?.isPending == true }?.let { spoken(it, copy) }
        }
        return fresh.mapNotNull { spoken(it, copy) }.joinToString("\n\n").ifEmpty { null }
    }

    private fun spoken(message: Message, copy: Copy): String? = when (message.kind) {
        Message.Kind.TEXT, Message.Kind.APP, Message.Kind.WIDGET, Message.Kind.CONNECTOR, Message.Kind.SIGNIN,
        Message.Kind.UNKNOWN,
        -> message.text
        Message.Kind.OPTIONS -> message.card?.spokenLine
        Message.Kind.SECRET -> copy.secret
        Message.Kind.ROUTINE_RUN -> message.routineRunPreview
        Message.Kind.ACTIVITY, Message.Kind.SCREEN, Message.Kind.DIGEST, Message.Kind.COMPACTION, Message.Kind.GOAL_RUN,
        Message.Kind.BURST, Message.Kind.CALL,
        -> null
    }?.trim()?.ifEmpty { null }

    /** [markdown] as plain sentences, cut at [limit] with a pointer to the chat. */
    fun speakable(markdown: String, limit: Int = 600, copy: Copy = Copy()): String {
        val blocks = Markdown.blocks(tablesAsSentences(markdown))
        val spoken = blocks.mapNotNull { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> sentence(plain(block.text, copy))
                is MarkdownBlock.Heading -> sentence(plain(block.text, copy))
                is MarkdownBlock.Quote -> sentence(plain(block.text, copy))
                is MarkdownBlock.Bullet -> sentence(plain(block.text.replace(TASK_MARK, ""), copy))
                is MarkdownBlock.Ordered -> sentence(plain(block.text.replace(TASK_MARK, ""), copy))
                is MarkdownBlock.Code -> copy.code
                MarkdownBlock.Rule -> null
            }
        }
        return truncated(spoken.joinToString(" ").replace(SPACES, " "), limit, copy)
    }

    private fun tablesAsSentences(markdown: String): String {
        var fence: String? = null
        return markdown.replace("\r\n", "\n").split('\n').mapNotNull { line ->
            val trimmed = line.trim()
            val open = fence
            when {
                open != null -> line.also { if (trimmed.startsWith(open)) fence = null }
                trimmed.startsWith("```") || trimmed.startsWith("~~~") -> line.also { fence = trimmed.take(3) }
                DELIMITER_ROW.matches(trimmed) && '|' in trimmed -> null
                trimmed.startsWith("|") -> {
                    val cells = trimmed.trim('|').split('|').map(String::trim).filter(String::isNotEmpty)
                    sentence(cells.joinToString(", "))?.let { "\n$it\n" }
                }
                else -> line
            }
        }.joinToString("\n")
    }

    private fun plain(text: String, copy: Copy): String = text
        .replace(LINK, "$1")
        .replace(URL, Regex.escapeReplacement(copy.link))
        .replace("**", "").replace("__", "").replace("~~", "").replace("`", "")
        .replace(EMPHASIS, "$1")

    private fun sentence(text: String): String? {
        val line = text.trim(' ', ',')
        return when {
            line.isEmpty() -> null
            line.last() in ".!?:;…。！？" -> line
            else -> "$line."
        }
    }

    private fun truncated(text: String, limit: Int, copy: Copy): String {
        if (text.length <= limit) return text
        val head = text.take(limit)
        val end = head.indexOfLast { it in ".!?。！？" }
        val cut = when {
            end > limit / 3 -> head.take(end + 1)
            ' ' in head -> head.substringBeforeLast(' ') + "…"
            else -> "$head…"
        }
        return "$cut ${copy.rest}"
    }

    private val SPACES = Regex("\\s+")
    private val LINK = Regex("!?\\[([^\\]]*)\\]\\([^)]*\\)")
    private val URL = Regex("https?://\\S+")
    private val EMPHASIS = Regex("(?<!\\w)[*_](.+?)[*_](?!\\w)")
    private val TASK_MARK = Regex("^\\[[ xX]\\]\\s+")
    private val DELIMITER_ROW = Regex("\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?")
}
