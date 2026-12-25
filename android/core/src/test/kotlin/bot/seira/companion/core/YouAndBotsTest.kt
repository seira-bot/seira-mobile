package bot.seira.companion.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class YouAndBotsTest {
    private fun config(body: String): ConfigStatus = CompanionJson.decodeFromString(body)

    private fun settings(body: String): YouAndBotsSettings = YouAndBotsSettings.of(config(body), canAdminister = true)

    private fun memory(body: String): BotMemoryLimit? = settings("""{"botMemory":$body}""").botMemory

    @Test
    fun aFullAnswerFillsEveryRow() {
        assertEquals(
            YouAndBotsSettings(
                name = "Ada Lovelace",
                newBotEffort = NewBotEffort.PROVIDER_DEFAULT,
                groupTurnMinutes = 5,
                toolTimeMinutes = 10,
                botMemory = BotMemoryLimit.Auto("10"),
                parallelThreads = 16,
            ),
            YouAndBotsSettings.of(decodeFixture<ConfigStatus>("config-you-and-bots"), canAdminister = false),
        )
    }

    @Test
    fun anOlderAnswerHidesTheRowsThatItDoesNotSend() {
        assertEquals(
            YouAndBotsSettings(name = "Ada Lovelace", groupTurnMinutes = 5),
            YouAndBotsSettings.of(decodeFixture<ConfigStatus>("config"), canAdminister = false),
        )
        assertEquals(YouAndBotsSettings(), settings("{}"))
    }

    @Test
    fun anEffortIsTheProviderDefaultOnlyWhenTheComputerSaysThatNobodyChoseOne() {
        assertEquals(NewBotEffort.PROVIDER_DEFAULT, settings("""{"newBots":{"effort":null}}""").newBotEffort)
        val levels = listOf(
            "none" to NewBotEffort.NONE,
            "low" to NewBotEffort.LOW,
            "medium" to NewBotEffort.MEDIUM,
            "high" to NewBotEffort.HIGH,
            "xhigh" to NewBotEffort.XHIGH,
            "max" to NewBotEffort.MAX,
        )
        for ((wire, effort) in levels) {
            assertEquals(effort, settings("""{"newBots":{"effort":"$wire"}}""").newBotEffort)
        }
        for (shape in listOf("null", "3", "[]", """{"effort":"later"}""", """{"effort":2}""", """{"effort":{}}""")) {
            assertNull(settings("""{"newBots":$shape}""").newBotEffort, shape)
        }
    }

    @Test
    fun theMemoryIsTheFixedNumberThenTheSavedOneThenAuto() {
        assertEquals(BotMemoryLimit.Fixed("9.8"), memory("""{"gb":9.8,"autoGb":10,"envGb":null}"""))
        assertEquals(BotMemoryLimit.Fixed("4"), memory("""{"gb":4,"autoGb":10,"envGb":null}"""))
        assertEquals(BotMemoryLimit.Fixed("6"), memory("""{"gb":4,"autoGb":10,"envGb":6}"""))
        assertEquals(BotMemoryLimit.Auto("10.5"), memory("""{"gb":null,"autoGb":10.5,"envGb":null}"""))
        val unknown = listOf(
            "null", "8", "{}", """{"autoGb":10}""", """{"gb":null}""", """{"gb":"4","autoGb":10}""",
            """{"gb":0,"autoGb":10}""", """{"gb":4,"autoGb":10,"envGb":"6"}""", """{"gb":null,"autoGb":[10]}""",
        )
        for (shape in unknown) assertNull(memory(shape), shape)
    }

    @Test
    fun anUnknownShapeHidesOnlyItsOwnRow() {
        val fields = listOf("profile", "newBots", "rooms", "mcp", "botMemory", "threads")
        val good = mapOf(
            "profile" to """{"name":"Ada","email":""}""",
            "newBots" to """{"effort":"high"}""",
            "rooms" to """{"turnTimeoutMinutes":5}""",
            "mcp" to """{"callTimeoutMinutes":10}""",
            "botMemory" to """{"gb":8,"autoGb":10,"envGb":null}""",
            "threads" to """{"maxConcurrentPerBot":3}""",
        )
        val full = YouAndBotsSettings("Ada", NewBotEffort.HIGH, 5, 10, BotMemoryLimit.Fixed("8"), 3)
        for (broken in fields) {
            val expected = when (broken) {
                "profile" -> full.copy(name = null)
                "newBots" -> full.copy(newBotEffort = null)
                "rooms" -> full.copy(groupTurnMinutes = null)
                "mcp" -> full.copy(toolTimeMinutes = null)
                "botMemory" -> full.copy(botMemory = null)
                else -> full.copy(parallelThreads = null)
            }
            for (shape in listOf("null", "true", "7", "\"later\"", "[1]")) {
                val body = fields.joinToString(",", "{", "}") { "\"$it\":${if (it == broken) shape else good[it]}" }
                assertEquals(expected, settings(body), "$broken: $shape")
            }
        }
    }

    @Test
    fun aNumberThatIsNoCountHidesItsRow() {
        for (value in listOf("null", "0", "-1", "2.5", "\"5\"", "true", "{}", "1e300")) {
            val body = """{"rooms":{"turnTimeoutMinutes":$value},"mcp":{"callTimeoutMinutes":$value},
                "threads":{"maxConcurrentPerBot":$value}}"""
            assertEquals(YouAndBotsSettings(), settings(body), value)
        }
    }

    @Test
    fun aNameThatIsBlankOrNoTextHidesItsRow() {
        for (profile in listOf("""{"name":"  ","email":""}""", """{"name":3,"email":""}""", "{}")) {
            assertNull(settings("""{"profile":$profile}""").name, profile)
        }
        assertEquals("Ada", settings("""{"profile":{"name":" Ada "}}""").name)
    }

    @Test
    fun aBrokenNameKeepsTheEmailAndAGoodProfileKeepsBoth() {
        val good = config("""{"profile":{"name":"Ada","email":"ada@example.com","later":1}}""")
        assertEquals(Profile("Ada", "ada@example.com"), good.profile)
        for (name in listOf("3", "null", "{}", "[\"Ada\"]")) {
            val broken = config("""{"profile":{"name":$name,"email":"ada@example.com"}}""")
            assertEquals(Profile("", "ada@example.com"), broken.profile, name)
        }
    }

    @Test
    fun onlyAnAdminOfATeamSeesItsLimits() {
        val values = """"profile":{"name":"Ada","email":""},"newBots":{"effort":"high"},
            "rooms":{"turnTimeoutMinutes":5},"mcp":{"callTimeoutMinutes":10},
            "botMemory":{"gb":8,"autoGb":10,"envGb":null},"threads":{"maxConcurrentPerBot":3}"""
        val full = YouAndBotsSettings("Ada", NewBotEffort.HIGH, 5, 10, BotMemoryLimit.Fixed("8"), 3)
        val team = config("""{"team":{"id":"t1","name":"Studio"},$values}""")
        assertEquals(YouAndBotsSettings("Ada", NewBotEffort.HIGH), YouAndBotsSettings.of(team, canAdminister = false))
        assertEquals(full, YouAndBotsSettings.of(team, canAdminister = true))
        assertEquals(full, YouAndBotsSettings.of(config("{$values}"), canAdminister = false))
    }

    @Test
    fun theMacAppStoreDesktopHasNoToolTimeLimit() {
        val body = """"mcp":{"callTimeoutMinutes":10},"threads":{"maxConcurrentPerBot":3}"""
        assertEquals(YouAndBotsSettings(parallelThreads = 3), settings("""{"macAppStore":true,$body}"""))
        assertEquals(10, settings("""{"macAppStore":"later",$body}""").toolTimeMinutes)
    }
}
