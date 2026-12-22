package bot.seira.companion.ui.chat

import bot.seira.companion.core.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomThreadRulesTest {
    private fun line(
        id: String,
        root: String? = null,
        replyCount: Int? = null,
        alsoInRoom: Boolean? = null,
        kind: Message.Kind = Message.Kind.TEXT,
    ) = Message(
        id, Message.Role.USER, kind, 1.0, text = id,
        threadRootId = root, replyCount = replyCount, alsoInRoom = alsoInRoom,
    )

    @Test
    fun `the pill shows the server count`() {
        assertEquals(3, RoomThreadRules.pillCount(line("root", replyCount = 3), emptyMap()))
    }

    @Test
    fun `no count and no loaded replies means no pill`() {
        assertEquals(0, RoomThreadRules.pillCount(line("root"), emptyMap()))
        assertEquals(0, RoomThreadRules.pillCount(line("root", replyCount = 0), emptyMap()))
    }

    @Test
    fun `a reply that arrived after the page counts at once`() {
        val messages = listOf(line("root", replyCount = 1), line("r1", root = "root"), line("r2", root = "root"))
        val loaded = RoomThreadRules.loadedReplies(messages)
        assertEquals(mapOf("root" to 2), loaded)
        assertEquals(2, RoomThreadRules.pillCount(messages[0], loaded))
    }

    @Test
    fun `a page that holds only some replies keeps the server count`() {
        val messages = listOf(line("root", replyCount = 5), line("r1", root = "root"))
        assertEquals(5, RoomThreadRules.pillCount(messages[0], RoomThreadRules.loadedReplies(messages)))
    }

    @Test
    fun `a reply has no pill of its own`() {
        val messages = listOf(line("root", replyCount = 1), line("r1", root = "root"))
        assertEquals(0, RoomThreadRules.pillCount(messages[1], RoomThreadRules.loadedReplies(messages)))
    }

    @Test
    fun `the room shows a reply only when it was also sent to the room`() {
        assertTrue(RoomThreadRules.shownInRoom(line("plain")))
        assertFalse(RoomThreadRules.shownInRoom(line("r1", root = "root")))
        assertTrue(RoomThreadRules.shownInRoom(line("r2", root = "root", alsoInRoom = true)))
    }

    @Test
    fun `the thread holds its root and its own replies in order`() {
        val messages = listOf(
            line("root"),
            line("r1", root = "root"),
            line("other", root = "elsewhere"),
            line("step", root = "root", kind = Message.Kind.ACTIVITY),
            line("r2", root = "root", alsoInRoom = true),
        )
        val lines = RoomThreadRules.lines(messages, "root")
        assertEquals("root", lines.root?.id)
        assertEquals(listOf("r1", "r2"), lines.replies.map(Message::id))
    }

    @Test
    fun `the pill counts only the lines the thread view lists`() {
        val messages = listOf(
            line("root"),
            line("r1", root = "root"),
            line("step", root = "root", kind = Message.Kind.ACTIVITY),
        )
        assertEquals(1, RoomThreadRules.pillCount(messages[0], RoomThreadRules.loadedReplies(messages)))
    }

    @Test
    fun `a root that is not loaded leaves the thread without one`() {
        assertNull(RoomThreadRules.lines(listOf(line("r1", root = "root")), "root").root)
    }

    @Test
    fun `a reply to a message without replies stays in the room`() {
        assertNull(RoomThreadRules.replyRootId(line("plain"), emptyMap()))
        assertNull(RoomThreadRules.replyRootId(line("plain", replyCount = 0), emptyMap()))
    }

    @Test
    fun `a reply to a message with replies goes to its thread`() {
        assertEquals("root", RoomThreadRules.replyRootId(line("root", replyCount = 1), emptyMap()))
        assertEquals("root", RoomThreadRules.replyRootId(line("root"), mapOf("root" to 1)))
    }

    @Test
    fun `a reply to a thread reply shown in the room goes to that thread`() {
        val copy = line("r1", root = "root", alsoInRoom = true)
        assertEquals("root", RoomThreadRules.replyRootId(copy, emptyMap()))
        assertEquals("root", RoomThreadRules.rootId(copy))
        assertEquals("plain", RoomThreadRules.rootId(line("plain")))
    }

    @Test
    fun `only a line with words can start a thread`() {
        assertTrue(RoomThreadRules.canReplyInThread(line("text")))
        assertTrue(RoomThreadRules.canReplyInThread(line("app", kind = Message.Kind.APP)))
        assertFalse(RoomThreadRules.canReplyInThread(line("step", kind = Message.Kind.ACTIVITY)))
        assertFalse(RoomThreadRules.canReplyInThread(line("blank").copy(text = " \n")))
    }
}
