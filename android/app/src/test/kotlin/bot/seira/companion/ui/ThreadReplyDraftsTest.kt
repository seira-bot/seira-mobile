package bot.seira.companion.ui

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThreadReplyDraftsTest {
    @Test
    fun `each thread keeps its own reply until the owner of the chat goes`() {
        val holder = ChatDraftHolder()
        holder.register("room", "conversation")
        holder.threadReplies("conversation")["a"] = ThreadReply("a", "for a", alsoInRoom = true)

        assertEquals(ThreadReply("a", "for a", alsoInRoom = true), holder.threadReplies("conversation")["a"])
        assertEquals("", holder.threadReplies("conversation")["b"].text)
        holder.clearOwner("room")
        assertEquals("", holder.threadReplies("conversation")["a"].text)
    }

    @Test
    fun `a send empties the box and a refusal puts the words and the choice back`() {
        val drafts = ThreadReplyDrafts()
        assertNull(drafts.take("a"))
        drafts["a"] = ThreadReply("a", " first ", alsoInRoom = true)
        val taken = drafts.take("a")!!
        assertEquals(ThreadReply("a", "first", alsoInRoom = true), taken)
        assertEquals(ThreadReply("a"), drafts["a"])

        drafts.restore(taken)
        assertEquals(taken, drafts["a"])
    }

    @Test
    fun `a refused reply goes before what was typed since`() {
        val drafts = ThreadReplyDrafts()
        drafts["a"] = ThreadReply("a", "second")
        drafts.restore(ThreadReply("a", "first"))
        assertEquals("first\nsecond", drafts["a"].text)
    }

    @Test
    fun `the saver brings unsent replies back into a new holder`() {
        val before = ThreadReplyDrafts()
        before["a"] = ThreadReply("a", "unsent", alsoInRoom = true)
        val saver = ThreadReplyDrafts.saver("conversation", ChatDraftHolder())
        val saved = with(saver) { SaverScope { true }.save(before) }!!

        val holder = ChatDraftHolder()
        ThreadReplyDrafts.saver("conversation", holder).restore(saved)
        assertEquals(ThreadReply("a", "unsent", alsoInRoom = true), holder.threadReplies("conversation")["a"])
    }
}
