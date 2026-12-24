package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The composer's @mention picker, against the desktop's rules
 * (`src/components/Composer.tsx`, `src/lib/mentions.ts`) and the iOS port:
 * the same words open it, the same names fill it, and a pick writes the same
 * text the harness routes on.
 */
class MentionTest {
    private val pool = listOf(
        MentionChoice(MentionChoice.EVERYONE_ID, "everyone", null),
        MentionChoice("a", "Atlas", "blue"),
        MentionChoice("s", "Six", "green"),
        MentionChoice("n", "New Bot", "pink"),
    )

    @Test
    fun anAtThatStartsAWordOpensAQuery() {
        assertEquals("", ComposerMention.query("@"))
        assertEquals("at", ComposerMention.query("hey @at"))
        assertEquals("Six", ComposerMention.query("line one\n@Six"))
        assertEquals("New Bot", ComposerMention.query("@New Bot"))
    }

    @Test
    fun anAtInsideAWordOrAFinishedTagDoesNot() {
        assertNull(ComposerMention.query("hello"))
        assertNull(ComposerMention.query("mail me at ada@example"), "user@host is not a tag")
        assertNull(ComposerMention.query("@Atlas look at this\nand that"))
        assertNull(ComposerMention.query("@" + "x".repeat(25)))
    }

    @Test
    fun choicesFilterCaseInsensitivelyAndCloseOnACompletedTag() {
        assertEquals(pool, ComposerMention.choices(pool, ""))
        assertEquals(listOf("Six"), ComposerMention.choices(pool, "si").map { it.name })
        assertEquals(listOf("New Bot"), ComposerMention.choices(pool, "BOT").map { it.name })
        assertEquals(emptyList(), ComposerMention.choices(pool, "Six "))
        assertEquals(emptyList(), ComposerMention.choices(pool, "zzz"))
    }

    @Test
    fun pickingReplacesTheQueryWithTheTagAndASpace() {
        val atlas = pool[1]
        assertEquals("ask @Atlas ", ComposerMention.complete("ask @at", atlas))
        assertEquals("@New Bot ", ComposerMention.complete("@", pool[3]))
        assertNull(ComposerMention.complete("no tag here", atlas))
        // The completed draft no longer offers the same bot again.
        val done = requireNotNull(ComposerMention.complete("ask @at", atlas))
        assertEquals(emptyList(), ComposerMention.choicesFor(done, pool))
    }

    @Test
    fun aRoomOffersEveryoneAndItsVisibleMembers() {
        val room = Room(
            "r", "rt", "Team", listOf("b2", "b1", "gone", "b3"),
            GroupResponder("mentions"), "", false, 1.0,
        )
        val bots = listOf(bot("b1", "Atlas"), bot("b2", "Six"), bot("b3", "Ghost", hidden = true), bot("b4", "Outsider"))
        assertEquals(
            listOf("everyone", "Six", "Atlas"),
            ComposerMention.pool(Chat.RoomChat(room), bots).map { it.name },
            "members in room order; hidden, missing and non-members left out",
        )
        assertEquals(
            listOf("Six", "Atlas"),
            ComposerMention.pool(Chat.RoomChat(room.copy(dm = true)), bots).map { it.name },
        )
    }

    @Test
    fun aRoomOffersTheDepartmentsOfItsActiveBots() {
        val bots = listOf(
            bot("b1", "Atlas", section = "Design"),
            bot("b2", "Six", section = " design "),
            bot("b3", "Ghost", hidden = true, section = "Design"),
            bot("b4", "Juniper", section = "Ops Team"),
            bot("b5", "Quill", section = "  "),
            bot("b6", "Hidden Only", hidden = true, section = "Archive"),
            bot("b7", "Outsider", section = "Sales"),
        )
        val pool = ComposerMention.pool(Chat.RoomChat(room("b1", "b2", "b3", "b4", "b5", "b6")), bots)
        assertEquals(
            listOf("everyone" to 4, "Design" to 2, "Ops Team" to 1, "Atlas" to null, "Six" to null, "Juniper" to null, "Quill" to null),
            pool.map { it.name to it.reach },
        )
        val ops = ComposerMention.choicesFor("ask @op", pool).single()
        val done = requireNotNull(ComposerMention.complete("ask @op", ops))
        assertEquals("ask @Ops Team ", done)
        assertEquals(emptyList(), ComposerMention.choicesFor(done, pool))
    }

    @Test
    fun aDepartmentNamedLikeAReservedTagOrAMemberIsNotOffered() {
        val sections = listOf("Everyone", "ROOM", "all", "You", "devs", "atlas")
        val bots = sections.mapIndexed { index, section -> bot("b$index", if (index == 0) "Atlas" else "Bot $index", section = section) }
        val pool = ComposerMention.pool(Chat.RoomChat(room("b0", "b1", "b2", "b3", "b4", "b5")), bots)
        assertEquals(listOf("everyone", "Atlas", "Bot 1", "Bot 2", "Bot 3", "Bot 4", "Bot 5"), pool.map { it.name })
    }

    @Test
    fun allAndRoomFindTheWholeRoom() {
        val pool = ComposerMention.pool(Chat.RoomChat(room("b1")), listOf(bot("b1", "Six")))
        for (typed in listOf("all", "room", "every")) {
            val choice = ComposerMention.choicesFor("@$typed", pool).single()
            assertEquals("@everyone ", ComposerMention.complete("@$typed", choice))
        }
        assertEquals(emptyList(), ComposerMention.choicesFor("@all ", pool))
        assertEquals(emptyList(), ComposerMention.choicesFor("@room ", pool))
    }

    @Test
    fun aMemberNamedLikeARoomTagKeepsThatName() {
        val pool = ComposerMention.pool(Chat.RoomChat(room("b1", "b2")), listOf(bot("b1", "Everyone"), bot("b2", "All")))
        assertEquals(listOf("room", "Everyone", "All"), pool.map { it.name })
        assertEquals(listOf("b2"), ComposerMention.choicesFor("@all", pool).map { it.id })
    }

    @Test
    fun aOneToOneChatOffersNoDepartment() {
        val bots = listOf(bot("b1", "Atlas", section = "Design"), bot("b2", "Six", section = "Design"))
        assertEquals(listOf("Atlas", "Six"), ComposerMention.pool(Chat.RoomChat(room("b1", "b2").copy(dm = true)), bots).map { it.name })
        assertEquals(listOf("Six"), ComposerMention.pool(Chat.BotChat(bots[0]), bots).map { it.name })
    }

    @Test
    fun aBotChatOffersEveryOtherVisibleBot() {
        val bots = listOf(bot("b1", "Atlas"), bot("b2", "Six"), bot("b3", "Ghost", hidden = true))
        assertEquals(listOf("Six"), ComposerMention.pool(Chat.BotChat(bots[0]), bots).map { it.name })
    }

    private fun room(vararg memberIds: String) = Room(
        "r", "rt", "Team", memberIds.toList(), GroupResponder("mentions"), "", false, 1.0,
    )

    private fun bot(id: String, name: String, hidden: Boolean = false, section: String? = null) = Bot(
        id, "t-$id", name, "", "", true, "green", false,
        ModelSelection("engine", "default"), 1.0,
        hidden = hidden,
        section = section,
    )
}
