package bot.seira.companion.ui.usage

import bot.seira.companion.R
import bot.seira.companion.core.AiUsageResult
import bot.seira.companion.core.EngineLimit
import bot.seira.companion.core.EngineLimitsReport
import bot.seira.companion.core.EngineUsage
import bot.seira.companion.core.LimitWindowKind
import bot.seira.companion.core.UsageRow
import bot.seira.companion.core.UsageTone
import bot.seira.companion.core.usageRows
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One plan in the drawer: the share left in each window it reports. */
internal data class PlanRing(
    val engine: String,
    val name: String,
    val driver: String,
    /** The weekly window, or the only long window the plan reports. */
    val outerLeft: Int?,
    val outerTone: UsageTone?,
    /** The 5-hour window, when the plan reports one next to a longer window. */
    val innerLeft: Int?,
    val innerTone: UsageTone?,
    val weeklyLeft: Int?,
    val fiveHourLeft: Int?,
    /** The lowest share left over all windows. */
    val left: Int,
    val tone: UsageTone,
)

/** A plan that is near or at its limit, for the chip above the chat field. */
internal data class PlanLimitWarning(val name: String, val left: Int, val tone: UsageTone)

internal object PlanUsageRules {
    fun rings(engines: List<EngineLimit>): List<PlanRing> = EngineUsage.reporting(engines).mapNotNull(::ring)

    fun ring(limit: EngineLimit): PlanRing? {
        val rows = usageRows(limit)
        if (rows.isEmpty()) return null
        fun first(kind: LimitWindowKind): UsageRow? = rows.firstOrNull { EngineUsage.windowKind(it.window) == kind }
        val weekly = first(LimitWindowKind.WEEKLY)
        val fiveHour = first(LimitWindowKind.FIVE_HOUR)
        val longest = weekly ?: first(LimitWindowKind.OTHER)
        return PlanRing(
            engine = limit.engine,
            name = limit.name.ifBlank { limit.engine.replaceFirstChar { it.uppercase() } },
            driver = limit.driver,
            outerLeft = (longest ?: fiveHour)?.left,
            outerTone = (longest ?: fiveHour)?.tone,
            innerLeft = fiveHour?.takeIf { longest != null }?.left,
            innerTone = fiveHour?.takeIf { longest != null }?.tone,
            weeklyLeft = weekly?.left,
            fiveHourLeft = fiveHour?.left,
            left = rows.minOf { it.left },
            tone = rows.maxOf { it.tone },
        )
    }

    /** The warning for the engine a chat runs on, or null while its plan has room. */
    fun warning(engines: List<EngineLimit>, instanceId: String?): PlanLimitWarning? {
        instanceId ?: return null
        val limit = engines.firstOrNull { it.engine == instanceId } ?: return null
        val ring = ring(limit) ?: return null
        if (ring.tone == UsageTone.FINE) return null
        return PlanLimitWarning(ring.name, ring.left, ring.tone)
    }

    /** The plan's own mark. Null for a driver without one. */
    fun mark(driver: String): EngineMark? = when (driver) {
        "claude", "claudeAgent" -> EngineMark(R.drawable.ic_engine_claude, tinted = false)
        "codex" -> EngineMark(R.drawable.ic_engine_codex, tinted = false)
        "antigravity", "antigravityAgent", "gemini" -> EngineMark(R.drawable.ic_engine_gemini, tinted = false)
        "grok", "grokAgent" -> EngineMark(R.drawable.ic_engine_grok, tinted = true)
        "opencode", "opencodeGo" -> EngineMark(R.drawable.ic_engine_opencode, tinted = true)
        else -> null
    }
}

/** [tinted] marks are one colour and take the text colour. */
internal data class EngineMark(val drawable: Int, val tinted: Boolean)

/** The last usage report of the paired computer, shared by the drawer and the chats. */
class PlanUsageStore(private val clock: () -> Long = System::currentTimeMillis) {
    data class Snapshot(val connectionId: String, val report: EngineLimitsReport)

    private val _snapshot = MutableStateFlow<Snapshot?>(null)
    val snapshot: StateFlow<Snapshot?> = _snapshot.asStateFlow()
    private var lastAsk: Pair<String, Long>? = null

    fun engines(connectionId: String?): List<EngineLimit> =
        _snapshot.value?.takeIf { it.connectionId == connectionId }?.report?.engines.orEmpty()

    fun accept(connectionId: String, report: EngineLimitsReport) {
        _snapshot.value = Snapshot(connectionId, report)
    }

    private val asking = mutableSetOf<String>()

    /** Whether a new ask is due: at most once a minute per computer unless [force] is set. */
    fun due(connectionId: String, force: Boolean = false): Boolean {
        val last = lastAsk ?: return true
        return force || last.first != connectionId || clock() - last.second >= MIN_GAP_MILLIS
    }

    suspend fun refresh(connectionId: String?, force: Boolean = false, ask: suspend () -> AiUsageResult) {
        connectionId ?: return
        if (connectionId in asking || !due(connectionId, force)) return
        asking += connectionId
        try {
            // A failed ask does not count, so the next trigger asks again.
            when (val result = ask()) {
                is AiUsageResult.Report -> {
                    lastAsk = connectionId to clock()
                    accept(connectionId, result.report)
                }
                AiUsageResult.NotAvailable -> {
                    lastAsk = connectionId to clock()
                    accept(connectionId, EngineLimitsReport())
                }
                AiUsageResult.Failed -> Unit
            }
        } finally {
            asking -= connectionId
        }
    }

    companion object {
        const val MIN_GAP_MILLIS = 60_000L
    }
}
