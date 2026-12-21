package bot.seira.companion.core

/**
 * The suggested next message in the composer (seira#1657): the prompts on the conversation's last text line, when that
 * line is the bot's and the bot is idle. The field shows the first one in grey; Space in the empty field or a tap puts it
 * in the field, and the person presses Send. Port of iOS `NextMessage`.
 */
object NextMessage {
    /** The most choices listed under the first one. */
    const val OTHERS_MAX = 3

    fun choices(messages: List<Message>, busy: Boolean): List<String> {
        if (busy) return emptyList()
        val last = messages.lastOrNull { it.kind == Message.Kind.TEXT } ?: return emptyList()
        if (last.role != Message.Role.BOT) return emptyList()
        return SuggestedReplies.clean(last.suggestedReplies).map { it.prompt }
    }

    /** The draft after an edit that typed one space into the empty field: the first choice, or `null` for any other edit. */
    fun spaceFills(previous: String, next: String, choices: List<String>): String? =
        if (previous.isEmpty() && next == " ") choices.firstOrNull() else null
}
