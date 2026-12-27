package bot.seira.companion.core

import java.time.LocalDate
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class SpendingReportTest {
    private val server = MockWebServer()
    private lateinit var client: CompanionClient
    private val today = LocalDate.of(2026, 3, 1)

    @BeforeTest
    fun setUp() {
        server.start()
        client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "paired-token")
    }

    @AfterTest
    fun tearDown() = server.shutdown()

    private fun sent(name: String): JsonObject = decodeFixture<JsonObject>("usage").getValue(name).jsonObject

    private fun report(body: String) = SpendingReport.of(CompanionJson.parseToJsonElement(body).jsonObject)

    private fun total(fields: String = "") = """"total":{"turns":1,"input":5,"output":1$fields}"""

    @Test
    fun aFullAnswerHasTheOrderAndTheNamesOfTheDesktop() {
        val expected = SpendingReport(
            turns = 4,
            tokens = 514_840,
            costUsd = 6.0,
            notBilledUsd = 1.5,
            unpricedTurns = 1,
            bots = listOf(
                SpendingShare("Scout", 311_500, 1.75),
                SpendingShare("Builder", 22_000, 4.25),
                SpendingShare("Seira", 840, null),
            ),
            models = listOf(
                SpendingShare("gpt-5.6", 309_000, 1.5),
                SpendingShare("Claude Opus 5.6", 24_500, 4.5),
                SpendingShare("local-model", 840, null),
            ),
            budget = null,
        )
        assertEquals(expected, SpendingReport.of(sent("full"), mapOf("claude-opus-5-6" to "Claude Opus 5.6")))
    }

    @Test
    fun anEmptyPeriodHasNoRowsAndNoCost() {
        assertEquals(SpendingReport(0, 0, null, 0.0, 0, emptyList(), emptyList(), null), SpendingReport.of(sent("empty")))
    }

    @Test
    fun withoutPricesTheTokensStay() {
        val report = assertNotNull(SpendingReport.of(sent("unpriced")))
        assertNull(report.costUsd)
        assertEquals(1, report.unpricedTurns)
        assertEquals(listOf(SpendingShare("Seira", 840, null)), report.bots)
        assertEquals(listOf(SpendingShare("local-model", 840, null)), report.models)
    }

    @Test
    fun theBudgetShowsOnlyWhenTheAnswerHasAWholeOne() {
        assertEquals(SpendingBudget(4.25, 5.0, 85, nearing = true, reached = false), SpendingReport.of(sent("budget"))?.budget)
        val whole = listOf("\"spentUsd\":1", "\"monthlyUsd\":5", "\"percent\":20")
        assertNotNull(report("""{${total()},"budget":{${whole.joinToString(",")}}}""")?.budget)
        for (part in whole) {
            assertNull(report("""{${total()},"budget":{${(whole - part).joinToString(",")}}}""")?.budget, part)
        }
    }

    @Test
    fun unknownFieldsHideOnlyTheirOwnPart() {
        val report = assertNotNull(SpendingReport.of(sent("unknown")))
        assertEquals(4.25, report.costUsd)
        assertEquals(0.0, report.notBilledUsd)
        assertEquals(listOf(SpendingShare("Builder", 22_000, 4.25)), report.bots)
        assertEquals(listOf(SpendingShare("claude-opus-5-6", 22_000, 4.25)), report.models)
        assertNull(report.budget)
    }

    @Test
    fun anAnswerWithoutATotalIsNoReport() {
        for (body in listOf("{}", """{"total":7}""", """{"total":{"turns":1}}""", """{"total":{"turns":-1,"input":1,"output":1}}""")) {
            assertNull(report(body), body)
        }
    }

    @Test
    fun aBrokenCostIsNoCost() {
        for (cost in listOf("null", "-1", "\"3\"", "true", "1e300")) {
            assertNull(assertNotNull(report("""{${total(""","costUsd":$cost""")}}""")).costUsd, cost)
        }
    }

    @Test
    fun onlyTheEightLargestShowAndNoneThatUsedNothing() {
        val groups = (0..10).joinToString(",") {
            """{"key":"bot:$it","label":"Bot $it","turns":1,"input":$it,"output":0,"costUsd":${20 - it}}"""
        }
        val report = assertNotNull(report("""{${total()},"groups":[$groups]}"""))
        assertEquals((10 downTo 3).map { "Bot $it" }, report.bots.map { it.name })
        val few = assertNotNull(
            report(
                """{${total()},"groups":[{"key":"bot:a","label":"Idle","turns":1,"input":0,"output":0},
                {"key":"bot:b","label":"Busy","turns":1,"input":1,"output":0}]}""",
            ),
        )
        assertEquals(listOf("Busy"), few.bots.map { it.name })
    }

    @Test
    fun aPrivateBotIsToldFromABotWithThatName() {
        fun group(key: String) = """{"key":"$key","label":"Private bot","turns":1,"input":5,"output":0}"""
        val report = assertNotNull(report("""{${total()},"groups":[${group("bot:private")},${group("bot:b1")}]}"""))
        assertEquals(listOf(true, false), report.bots.map { it.privateBot })
    }

    @Test
    fun thePeriodsHaveTheDaysOfTheDesktop() {
        val days = SpendingPeriod.entries.associateWith { it.days(today).let { (from, to) -> "$from $to" } }
        val expected = mapOf(
            SpendingPeriod.TODAY to "2026-03-01 2026-03-01",
            SpendingPeriod.WEEK to "2026-02-23 2026-03-01",
            SpendingPeriod.MONTH to "2026-03-01 2026-03-01",
            SpendingPeriod.LAST_MONTH to "2026-02-01 2026-02-28",
            SpendingPeriod.DAYS_30 to "2026-01-31 2026-03-01",
        )
        assertEquals(expected, days)
        assertEquals(
            LocalDate.of(2025, 12, 1) to LocalDate.of(2025, 12, 31),
            SpendingPeriod.LAST_MONTH.days(LocalDate.of(2026, 1, 31)),
        )
    }

    @Test
    fun theNumbersHaveTheTextOfTheDesktopWithTheDecimalMarkOfTheLanguage() {
        val costs = mapOf(
            null to "—", 0.0 to "$0", 0.0004 to "<$0.001", 0.004 to "$0.004", 0.25 to "$0.25", 4.5 to "$4.50", 1234.5 to "$1234.50",
        )
        for ((usd, text) in costs) assertEquals(text, SpendingReport.cost(usd, Locale.ENGLISH))
        assertEquals("$4,50", SpendingReport.cost(4.5, Locale.GERMANY))
        val tokens = mapOf(
            0L to "0", 999L to "999", 1_000L to "1k", 12_340L to "12.3k", 311_500L to "312k", 1_250_000L to "1.3M", 250_000_000L to "250M",
        )
        for ((count, text) in tokens) assertEquals(text, SpendingReport.tokens(count, Locale.ENGLISH))
        assertEquals("12,3k", SpendingReport.tokens(12_340, Locale.GERMANY))
        assertEquals("120%", SpendingReport.percent(120, Locale.ENGLISH))
    }

    @Test
    fun asksForOnePeriodAndNamesTheModels() = runBlocking {
        server.enqueue(MockResponse().setBody(sent("budget").toString()))
        server.enqueue(MockResponse().setBody(INSTANCES))
        val report = assertNotNull(client.spendingReport(SpendingPeriod.WEEK, today))
        assertEquals(listOf("Claude Opus 5.6"), report.models.map { it.name })
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/usage?from=2026-02-23&to=2026-03-01&groupBy=bot&splitBy=model", request.path)
        assertEquals("/api/instances", server.takeRequest().path)
    }

    @Test
    fun withoutTheNamesTheModelsHaveTheirIds() = runBlocking {
        server.enqueue(MockResponse().setBody(sent("budget").toString()))
        server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
        val report = assertNotNull(client.spendingReport(SpendingPeriod.MONTH, today))
        assertEquals(listOf("claude-opus-5-6"), report.models.map { it.name })
    }

    @Test
    fun tellsAnOlderComputerFromAFailure() = runBlocking<Unit> {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
        assertNull(client.spendingReport(SpendingPeriod.MONTH, today))
        for (code in listOf(403, 504)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("{}"))
            assertFailsWith<APIError.Status>("$code") { client.spendingReport(SpendingPeriod.MONTH, today) }
        }
    }

    private companion object {
        const val INSTANCES = """{"instances":[{"instanceId":"claude","driverKind":"claude",
            "snapshot":{"state":"available"},
            "models":{"default":"claude-opus-5-6","options":[{"id":"claude-opus-5-6","label":"Claude Opus 5.6"}]}}]}"""
    }
}
