package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BotModelSettingsTest {
    private fun bot(extra: String = ""): Bot = CompanionJson.decodeFromString(
        """{"id":"a","threadId":"t","name":"Ada","title":"","description":"","notifications":true,
            "color":"green","unread":false,"createdAt":1.0,
            "modelSelection":{"instanceId":"codex","model":"m"}$extra}""",
    )

    private fun config(body: String): ConfigStatus = CompanionJson.decodeFromString(body)

    private val workspaceOn = config("""{"cacheKeepWarm":{"enabled":true,"windowMinutes":120}}""")
    private val workspaceOff = config("""{"cacheKeepWarm":{"enabled":false,"windowMinutes":120}}""")

    @Test
    fun backupsKeepTheirOrder() {
        val bot = bot(""","fallback":[{"instanceId":"grok","model":"g4"},{"instanceId":"claude","model":"s5","later":1}]""")
        val expected = listOf(ModelSelection("grok", "g4"), ModelSelection("claude", "s5"))
        assertEquals(expected, BotModelSettings.backups(bot, canAdminister = true))
        assertEquals(expected, BotModelSettings.backups(bot, canAdminister = false))
        assertEquals(expected, bot.forTask("t")?.let { BotModelSettings.backups(it, canAdminister = true) })
    }

    @Test
    fun anAbsentListMeansNoneOnlyToAnAdmin() {
        for (extra in listOf("", ""","fallback":null""")) {
            assertEquals(emptyList(), BotModelSettings.backups(bot(extra), canAdminister = true))
            assertNull(BotModelSettings.backups(bot(extra), canAdminister = false))
        }
        assertEquals(emptyList(), BotModelSettings.backups(bot(""","fallback":[]"""), canAdminister = false))
    }

    @Test
    fun anUnknownBackupShapeKeepsTheBotAndHidesTheList() {
        val shapes = listOf(
            "true", "3", "\"grok\"", "{\"instanceId\":\"grok\",\"model\":\"g4\"}", "[\"grok\"]", "[null]",
            "[{\"instanceId\":\"grok\"}]", "[{\"instanceId\":\"grok\",\"model\":4}]",
            "[{\"instanceId\":\" \",\"model\":\"g4\"}]",
            "[{\"instanceId\":\"grok\",\"model\":\"g4\"},{\"model\":\"s5\"}]",
        )
        for (shape in shapes) {
            val bot = bot(""","fallback":$shape""")
            assertEquals("Ada", bot.name)
            assertNull(BotModelSettings.backups(bot, canAdminister = true), shape)
        }
    }

    @Test
    fun keepWarmFollowsTheWorkspaceUnlessTheBotSaysOtherwise() {
        for (extra in listOf("", ""","cacheKeepWarm":null""")) {
            assertEquals(KeepWarmChoice.FOLLOWS_ON, BotModelSettings.keepWarm(bot(extra), workspaceOn))
            assertEquals(KeepWarmChoice.FOLLOWS_OFF, BotModelSettings.keepWarm(bot(extra), workspaceOff))
        }
        assertEquals(KeepWarmChoice.ON, BotModelSettings.keepWarm(bot(""","cacheKeepWarm":true"""), workspaceOff))
        assertEquals(KeepWarmChoice.OFF, BotModelSettings.keepWarm(bot(""","cacheKeepWarm":false"""), workspaceOn))
    }

    @Test
    fun keepWarmIsHiddenWithoutTheWorkspaceSetting() {
        val own = bot(""","cacheKeepWarm":true""")
        assertNull(BotModelSettings.keepWarm(own, null))
        for (body in listOf("{}", """{"cacheKeepWarm":null}""")) {
            assertNull(BotModelSettings.keepWarm(own, config(body)), body)
        }
    }

    @Test
    fun anUnknownKeepWarmShapeKeepsTheRecordAndHidesTheRow() {
        for (shape in listOf("\"true\"", "1", "[]", "{\"enabled\":true}")) {
            val bot = bot(""","cacheKeepWarm":$shape""")
            assertEquals("Ada", bot.name)
            assertNull(BotModelSettings.keepWarm(bot, workspaceOn), shape)
        }
        for (shape in listOf("true", "[]", "{}", "{\"enabled\":\"true\"}", "{\"enabled\":1}")) {
            val config = config("""{"phoneWorksOn":true,"cacheKeepWarm":$shape}""")
            assertEquals(true, config.phoneWorksOn)
            assertNull(BotModelSettings.keepWarm(bot(), config), shape)
        }
    }

    @Test
    fun aBackupReadsAsTheCatalogNamesIt() {
        val instances = listOf(
            Instance(
                "claude", "claude", "Claude", ProviderSnapshot("available"),
                ModelCatalog("s5", listOf(ModelOption("s5", "Sonnet 5"))),
            ),
            Instance("grok", "grok", " ", ProviderSnapshot("available"), ModelCatalog("", emptyList())),
        )
        assertEquals("Claude · Sonnet 5", BotModelSettings.label(ModelSelection("claude", "s5"), instances))
        assertEquals("Claude · old", BotModelSettings.label(ModelSelection("claude", "old"), instances))
        assertEquals("grok · g4", BotModelSettings.label(ModelSelection("grok", "g4"), instances))
        assertEquals("gone · x", BotModelSettings.label(ModelSelection("gone", "x"), emptyList()))
    }
}
