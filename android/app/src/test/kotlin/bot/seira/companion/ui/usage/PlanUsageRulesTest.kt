package bot.seira.companion.ui.usage

import bot.seira.companion.R
import bot.seira.companion.core.AiUsageResult
import bot.seira.companion.core.EngineLimit
import bot.seira.companion.core.EngineLimitsReport
import bot.seira.companion.core.LimitWindowUsage
import bot.seira.companion.core.UsageTone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class PlanUsageRulesTest {
    private val claude = EngineLimit(
        engine = "claude",
        name = "Claude",
        driver = "claude",
        window = "weekly",
        usedPercent = 42.0,
        windows = listOf(
            LimitWindowUsage("5-hour", 28.0, 1_000.0),
            LimitWindowUsage("weekly", 42.0, 2_000.0),
        ),
    )
    private val codexOld = EngineLimit(engine = "codex", name = "Codex", driver = "codex", window = "weekly", usedPercent = 62.0)
    private val grokKey = EngineLimit(engine = "grok", name = "Grok", driver = "grok")

    @Test
    fun `a plan with both windows gets the week outside and 5 hours inside`() {
        val ring = PlanUsageRules.ring(claude)!!
        assertEquals(58, ring.outerLeft)
        assertEquals(72, ring.innerLeft)
        assertEquals(58, ring.weeklyLeft)
        assertEquals(72, ring.fiveHourLeft)
        assertEquals(58, ring.left)
        assertEquals(UsageTone.FINE, ring.tone)
        assertEquals(UsageTone.FINE, ring.outerTone)
    }

    @Test
    fun `the ring takes its color from the row, not from the rounded share`() {
        val ring = PlanUsageRules.ring(codexOld.copy(usedPercent = 89.6))!!
        assertEquals(ring.tone, ring.outerTone)
    }

    @Test
    fun `a computer that sends only the deciding window draws one ring`() {
        val ring = PlanUsageRules.ring(codexOld)!!
        assertEquals(38, ring.outerLeft)
        assertNull(ring.innerLeft)
        assertNull(ring.fiveHourLeft)
    }

    @Test
    fun `a 5-hour window alone fills the outer ring`() {
        val ring = PlanUsageRules.ring(claude.copy(windows = listOf(LimitWindowUsage("5-hour", 10.0))))!!
        assertEquals(90, ring.outerLeft)
        assertNull(ring.innerLeft)
    }

    @Test
    fun `an API key reports no usage and gets no ring`() {
        assertEquals(listOf("claude", "codex"), PlanUsageRules.rings(listOf(claude, codexOld, grokKey)).map { it.engine })
    }

    @Test
    fun `the chat warns only when its engine is near the limit`() {
        assertNull(PlanUsageRules.warning(listOf(claude), "claude"))
        val near = claude.copy(windows = listOf(LimitWindowUsage("5-hour", 20.0), LimitWindowUsage("weekly", 93.0)))
        val warning = PlanUsageRules.warning(listOf(near), "claude")!!
        assertEquals("Claude", warning.name)
        assertEquals(7, warning.left)
        assertEquals(UsageTone.NEAR, warning.tone)
    }

    @Test
    fun `a blocked plan warns with nothing left`() {
        val blocked = claude.copy(blocked = true, window = "5-hour")
        val warning = PlanUsageRules.warning(listOf(blocked), "claude")!!
        assertEquals(0, warning.left)
        assertEquals(UsageTone.OUT, warning.tone)
    }

    @Test
    fun `another engine or no engine gives no warning`() {
        val near = codexOld.copy(usedPercent = 95.0)
        assertNull(PlanUsageRules.warning(listOf(near), "claude"))
        assertNull(PlanUsageRules.warning(listOf(near), null))
    }

    @Test
    fun `each known driver has its own mark and others fall back`() {
        assertEquals(R.drawable.ic_engine_claude, PlanUsageRules.mark("claude")?.drawable)
        assertEquals(R.drawable.ic_engine_codex, PlanUsageRules.mark("codex")?.drawable)
        assertEquals(R.drawable.ic_engine_gemini, PlanUsageRules.mark("antigravity")?.drawable)
        assertTrue(PlanUsageRules.mark("grok")!!.tinted)
        assertFalse(PlanUsageRules.mark("claude")!!.tinted)
        assertNull(PlanUsageRules.mark("mistral"))
    }

    @Test
    fun `the store asks at most once a minute per computer`() = runBlocking {
        var now = 0L
        var asks = 0
        val store = PlanUsageStore(clock = { now })
        val report = EngineLimitsReport(engines = listOf(claude))
        val ask: suspend () -> AiUsageResult = { asks++; AiUsageResult.Report(report) }
        store.refresh("pc", ask = ask)
        store.refresh("pc", ask = ask)
        assertEquals(1, asks)
        assertEquals(listOf(claude), store.engines("pc"))
        assertEquals(emptyList(), store.engines("other"))
        now = PlanUsageStore.MIN_GAP_MILLIS
        store.refresh("pc", ask = ask)
        assertEquals(2, asks)
        store.refresh("pc", force = true, ask = ask)
        assertEquals(3, asks)
    }

    @Test
    fun `a failed ask keeps the last report and a missing route clears it`() = runBlocking {
        var now = 0L
        val store = PlanUsageStore(clock = { now })
        store.accept("pc", EngineLimitsReport(engines = listOf(claude)))
        store.refresh("pc") { AiUsageResult.Failed }
        assertEquals(listOf(claude), store.engines("pc"))
        now += PlanUsageStore.MIN_GAP_MILLIS
        store.refresh("pc") { AiUsageResult.NotAvailable }
        assertEquals(emptyList(), store.engines("pc"))
    }

    @Test
    fun `a failed ask does not hold back the next one`() = runBlocking {
        val store = PlanUsageStore(clock = { 0L })
        store.refresh("pc") { AiUsageResult.Failed }
        var asks = 0
        store.refresh("pc") { asks++; AiUsageResult.NotAvailable }
        assertEquals(1, asks)
        store.refresh("pc") { asks++; AiUsageResult.NotAvailable }
        assertEquals(1, asks)
    }

    @Test
    fun `an ask for one computer does not hold back an ask for another`() = runBlocking {
        val store = PlanUsageStore(clock = { 0L })
        var asks = 0
        store.refresh("pc") {
            store.refresh("laptop") { asks++; AiUsageResult.NotAvailable }
            asks++
            AiUsageResult.NotAvailable
        }
        assertEquals(2, asks)
    }

    @Test
    fun `a cancelled ask does not hold back the next one`() = runBlocking {
        val store = PlanUsageStore(clock = { 0L })
        runCatching { store.refresh("pc") { throw CancellationException("left the screen") } }
        var asks = 0
        store.refresh("pc") { asks++; AiUsageResult.NotAvailable }
        assertEquals(1, asks)
    }
}
