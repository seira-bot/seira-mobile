package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Cases of `WalkieTests.swift`. */
class WalkieTest {
    private fun text(id: String, body: String, role: Message.Role = Message.Role.BOT) =
        Message(id, role, Message.Kind.TEXT, 0.0, text = body)

    private fun card(id: String, requestId: String? = "r", answered: String? = null) = Message(
        id, Message.Role.BOT, Message.Kind.OPTIONS, 0.0,
        card = OptionCard("Ship it?", "The build is green.", listOf("Yes", "No"), answered = answered, requestId = requestId),
    )

    private fun reply(busy: Boolean, vararg fresh: Message) =
        Walkie.settledReply(listOf(text("a", "Old")) + fresh, baseline = setOf("a"), busy = busy)

    @Test
    fun `nothing new means no reply`() = assertNull(reply(busy = false))

    @Test
    fun `half an answer waits until the turn ends`() {
        assertNull(reply(true, text("b", "Half")))
        assertEquals("Half\n\nDone.", reply(false, text("b", "Half"), text("c", "Done.")))
    }

    @Test
    fun `an open question is heard while the bot waits and a settled one is not`() {
        assertEquals("Ship it? The build is green.", reply(true, text("b", "Half"), card("c")))
        assertNull(reply(true, card("c", answered = "Yes")))
    }

    @Test
    fun `the words of the person and receipts are never read`() {
        val digest = Message("d", Message.Role.BOT, Message.Kind.DIGEST, 0.0, text = "[digest] tools")
        assertNull(reply(false, text("b", "Mine", Message.Role.USER), digest))
    }

    @Test
    fun `older history that loads later is not an answer`() {
        val transcript = listOf(text("z", "Very old"), text("a", "Old"), text("b", "New"))
        assertEquals("New", Walkie.settledReply(transcript, baseline = setOf("a"), busy = false))

        val unloaded = listOf(text("a", "Old"), text("m", "Mine", Message.Role.USER), text("b", "New"))
        assertEquals("New", Walkie.settledReply(unloaded, baseline = emptySet(), busy = false))
    }

    @Test
    fun `markdown sounds like sentences`() {
        assertEquals(
            "Title. Bold and code. first. Read the docs at a link.",
            Walkie.speakable("# Title\n\n**Bold** and `code`\n\n- [x] first\n\nRead [the docs](https://a.test/x) at https://a.test/y"),
        )
        assertEquals("snake_case_name stays.", Walkie.speakable("snake_case_name stays"))
    }

    @Test
    fun `a code block is skipped`() = assertEquals(
        "Run pnpm test first. Code omitted. Then ship.",
        Walkie.speakable("Run `pnpm test` first.\n```sh\n| a | b |\npnpm test\n```\nThen ship."),
    )

    @Test
    fun `a table is read row by row`() = assertEquals(
        "Intro. A, B. 1, 2. After.",
        Walkie.speakable("Intro\n| A | B |\n|---|:-:|\n| 1 | 2 |\nAfter\n\n---"),
    )

    @Test
    fun `a long reply stops at a sentence and points to the chat`() {
        val spoken = Walkie.speakable(List(30) { "This sentence makes the reply long." }.joinToString(" "), limit = 120)
        assertTrue(spoken.endsWith("long. The rest is in the chat."), spoken)
        assertTrue(spoken.length <= 120 + " The rest is in the chat.".length)
    }

    @Test
    fun `the fixed sentences follow the language of the phone`() {
        val copy = Walkie.Copy(code = "Kode dilewati.", link = "\$1 tautan")
        assertEquals("Lihat \$1 tautan. Kode dilewati.", Walkie.speakable("Lihat https://a.test\n```\nx\n```", copy = copy))
    }
}
