package bot.seira.companion.ui

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.Saver

/** One reply to a room thread, with its "Also send to room" choice. */
internal data class ThreadReply(val rootId: String, val text: String = "", val alsoInRoom: Boolean = false)

/** The unsent replies to the threads of one room conversation, by thread root. */
class ThreadReplyDrafts {
    private val replies = mutableStateMapOf<String, ThreadReply>()

    internal operator fun get(rootId: String): ThreadReply = replies[rootId] ?: ThreadReply(rootId)

    internal operator fun set(rootId: String, reply: ThreadReply) {
        if (reply.text.isEmpty() && !reply.alsoInRoom) replies.remove(rootId) else replies[rootId] = reply
    }

    /** Empties the box for a send. Null when it holds no words. */
    internal fun take(rootId: String): ThreadReply? {
        val taken = get(rootId).let { it.copy(text = it.text.trim()) }
        if (taken.text.isEmpty()) return null
        replies.remove(rootId)
        return taken
    }

    /** Puts a reply that did not arrive back, before anything typed since. */
    internal fun restore(reply: ThreadReply) {
        val typedSince = get(reply.rootId)
        replies[reply.rootId] =
            if (typedSince.text.isBlank()) reply else typedSince.copy(text = reply.text + "\n" + typedSince.text)
    }

    fun clear() = replies.clear()

    companion object {
        internal fun saver(conversationId: String, holder: ChatDraftHolder): Saver<ThreadReplyDrafts, Any> = Saver(
            save = { drafts ->
                ArrayList(drafts.replies.values.flatMap { listOf(it.rootId, it.text, it.alsoInRoom.toString()) })
            },
            restore = { raw ->
                holder.threadReplies(conversationId).also { drafts ->
                    (raw as? List<*>).orEmpty().filterIsInstance<String>().chunked(3).forEach { saved ->
                        if (saved.size == 3 && saved[0] !in drafts.replies) {
                            drafts[saved[0]] = ThreadReply(saved[0], saved[1], saved[2].toBoolean())
                        }
                    }
                }
            },
        )
    }
}
