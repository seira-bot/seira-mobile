package bot.seira.companion.ui.profile

import bot.seira.companion.core.Bot
import bot.seira.companion.core.CompanionJson
import bot.seira.companion.core.Instance
import bot.seira.companion.core.PauseState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotActionRulesTest {
    private fun bot(threadId: String, pinned: Boolean? = null, tasks: String = ""): Bot = CompanionJson.decodeFromString(
        """{"id":"b","threadId":"$threadId","name":"Scout","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,${if (pinned == null) "" else "\"pinned\":$pinned,"}
            ${if (tasks.isEmpty()) "" else "\"tasks\":[$tasks],"}
            "modelSelection":{"instanceId":"codex","model":"m"}}""",
    )

    private fun task(id: String, extra: String = "") = """{"threadId":"$id","title":"x","createdAt":1.0$extra}"""

    @Test
    fun `delete all needs an admin and two threads, and skips a routine's runs`() {
        val two = bot("t1", tasks = listOf(task("t1"), task("t2")).joinToString(","))
        val oneAndARun = bot("t1", tasks = listOf(task("t1"), task("r1", ",\"routineRunId\":\"run\"")).joinToString(","))
        assertTrue(BotAction.DELETE_ALL in BotActionRules.visible(two, canAdminister = true))
        assertFalse(BotAction.DELETE_ALL in BotActionRules.visible(two, canAdminister = false))
        assertFalse(BotAction.DELETE_ALL in BotActionRules.visible(oneAndARun, canAdminister = true))
        assertEquals(listOf("t1"), BotActionRules.deletableThreads(oneAndARun).map { it.threadId })
    }

    @Test
    fun `a running thread means no fresh conversation`() {
        assertTrue(BotActionRules.deleteAllStartsFresh(bot("t1", tasks = listOf(task("t1"), task("t2")).joinToString(","))))
        assertFalse(BotActionRules.deleteAllStartsFresh(bot("t1", tasks = listOf(task("t1"), task("t2", ",\"busy\":true")).joinToString(","))))
        assertFalse(BotActionRules.deleteAllStartsFresh(bot("t1", tasks = listOf(task("t1", ",\"activity\":\"working\""), task("t2")).joinToString(","))))
    }

    @Test
    fun `copy is hidden when the bot has no conversation`() {
        assertEquals(
            listOf(BotAction.NEW_THREAD, BotAction.PIN, BotAction.MARK_UNREAD, BotAction.MARK_ALL_READ, BotAction.MOVE),
            BotActionRules.visible(bot("")),
        )
        assertTrue(BotAction.COPY_ID in BotActionRules.visible(bot("t1")))
    }

    @Test
    fun `Chief of Staff and Duplicate are for an admin, and a new Chief needs an engine that runs agents`() {
        val visible = BotActionRules.visible(bot("t1"), canAdminister = false)
        assertFalse(BotAction.CHIEF in visible)
        assertFalse(BotAction.DUPLICATE in visible)
        val engines = { agents: Boolean ->
            listOf(
                CompanionJson.decodeFromString<Instance>(
                    """{"instanceId":"codex","driverKind":"codex","snapshot":{"state":"available","authenticated":true},
                    "models":{"default":"m","options":[]},"capabilities":{"agentsMcp":$agents}}""",
                ),
            )
        }
        assertTrue(BotActionRules.canMakeChief(bot("t1"), engines(true)))
        assertFalse(BotActionRules.canMakeChief(bot("t1"), engines(false)))
        assertFalse(BotActionRules.canMakeChief(bot("t1"), null))
    }

    @Test
    fun `archive is for an admin, never the built-in bot, and keeps a Chief and the last active bot`() {
        val plain = bot("t1")
        assertFalse(BotAction.ARCHIVE in BotActionRules.visible(plain, canAdminister = false))
        val builtIn = CompanionJson.decodeFromString<Bot>(
            """{"id":"seira","threadId":"t0","name":"Seira","title":"","description":"","notifications":true,"color":"#000000",
            "unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},"defaultBot":{}}""",
        )
        assertFalse(BotAction.ARCHIVE in BotActionRules.visible(builtIn, canAdminister = true))
        val chief = plain.copy(chiefOfStaff = true)
        assertEquals(ArchiveBlock.CHIEF, BotActionRules.archiveBlock(chief, listOf(chief, bot("t2"))))
        assertEquals(ArchiveBlock.LAST, BotActionRules.archiveBlock(plain, listOf(plain, bot("t2").copy(hidden = true))))
        assertEquals(null, BotActionRules.archiveBlock(plain, listOf(plain, bot("t2"))))
        assertEquals(listOf("t2"), bot.seira.companion.ui.ArchivedBots.of(listOf(plain, bot("t2").copy(hidden = true))).map { it.threadId })
        val moved = bot("t3").copy(hidden = true, movedTo = CompanionJson.parseToJsonElement("""{"state":"moved"}"""))
        assertEquals(listOf("t2"), bot.seira.companion.ui.ArchivedBots.of(listOf(plain, bot("t2").copy(hidden = true), moved)).map { it.threadId })
    }

    @Test
    fun `pausing shows for an admin once the pause state is known`() {
        val known = PauseState()
        assertFalse(BotAction.PAUSE in BotActionRules.visible(bot("t1"), canAdminister = false, pause = known))
        assertFalse(BotAction.PAUSE in BotActionRules.visible(bot("t1"), canAdminister = true, pause = null))
        assertEquals(
            listOf(
                BotAction.NEW_THREAD, BotAction.PIN, BotAction.CHIEF, BotAction.MARK_UNREAD, BotAction.MARK_ALL_READ,
                BotAction.MOVE, BotAction.DUPLICATE, BotAction.PAUSE, BotAction.PAUSE_ALL, BotAction.COPY_ID, BotAction.ARCHIVE,
            ),
            BotActionRules.visible(bot("t1"), canAdminister = true, pause = known),
        )
    }

    @Test
    fun `a bot paused with its department or every bot is resumed from there`() {
        assertTrue(BotActionRules.pauseHeldElsewhere(bot("t1"), PauseState(departments = listOf("Sales"), heldBots = listOf("b"))))
        assertFalse(BotActionRules.pauseHeldElsewhere(bot("t1"), PauseState(bots = listOf("b"), heldBots = listOf("b"))))
        assertFalse(BotActionRules.pauseHeldElsewhere(bot("t1"), PauseState()))
    }

    @Test
    fun `pin reads from the bot`() {
        assertFalse(BotActionRules.isPinned(bot("t1")))
        assertTrue(BotActionRules.isPinned(bot("t1", pinned = true)))
    }

    @Test
    fun `departments match without regard to case`() {
        assertTrue(BotActionRules.sameDepartment("Sales", " sales"))
        assertTrue(BotActionRules.sameDepartment("", " "))
        assertFalse(BotActionRules.sameDepartment("Sales", ""))
    }
}
