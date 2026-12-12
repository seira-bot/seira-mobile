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

    /**
     * The answer to a message, or null while there is none. [baseline] holds the message ids that the thread had
     * when the person spoke. While the bot is busy only an open question counts, because the bot waits for it.
     */
    fun settledReply(transcript: List<Message>, baseline: Set<String>, busy: Boolean, copy: Copy = Copy()): String? {
        // A history page can load older messages after the baseline was taken. A thread that was not loaded at all has
        // no baseline, and then the person's own message marks the start.
        val start = 1 + if (baseline.isEmpty()) {
            transcript.indexOfLast { it.role == Message.Role.USER }
        } else {
            transcript.indexOfLast { it.id in baseline }
        }
        val fresh = transcript.drop(start).filter { it.role == Message.Role.BOT }
        if (busy) {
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
