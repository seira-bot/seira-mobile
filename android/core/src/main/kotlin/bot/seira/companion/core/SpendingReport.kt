package bot.seira.companion.core

import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** The periods of the desktop's Spending page, in its order. */
enum class SpendingPeriod {
    TODAY, WEEK, MONTH, LAST_MONTH, DAYS_30;

    /** The first and the last day. The computer keeps its books in UTC, so [today] is the day in UTC. */
    fun days(today: LocalDate): Pair<LocalDate, LocalDate> = when (this) {
        TODAY -> today to today
        WEEK -> today.minusDays(6) to today
        MONTH -> today.withDayOfMonth(1) to today
        LAST_MONTH -> today.withDayOfMonth(1).let { it.minusMonths(1) to it.minusDays(1) }
        DAYS_30 -> today.minusDays(29) to today
    }
}

/** What one bot or one model used. A null [costUsd] means that no turn has a price. */
data class SpendingShare(val name: String, val tokens: Long, val costUsd: Double?, val privateBot: Boolean = false)

/** This month's limit for the whole computer, whatever the period of the report is. */
data class SpendingBudget(
    val spentUsd: Double,
    val monthlyUsd: Double,
    val percent: Int,
    val nearing: Boolean,
    val reached: Boolean,
)

/**
 * The spending of one period, from `GET /api/usage`. [notBilledUsd] is the part that ran on an AI signed in with a
 * subscription, and [unpricedTurns] have no price, so the cost leaves them out.
 */
data class SpendingReport(
    val turns: Long,
    val tokens: Long,
    val costUsd: Double?,
    val notBilledUsd: Double,
    val unpricedTurns: Long,
    val bots: List<SpendingShare>,
    val models: List<SpendingShare>,
    val budget: SpendingBudget?,
) {
    companion object {
        /**
         * Null when the answer has no total that this app can read. A part that it cannot read is left out. The answer
         * is grouped by bot and split by model. [modelNames] maps the id of a model to its name.
         */
        fun of(answer: JsonObject, modelNames: Map<String, String> = emptyMap()): SpendingReport? {
            val total = counts(answer["total"]) ?: return null
            val groups = (answer["groups"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            val bots = groups.mapNotNull { group -> counts(group)?.let { group to it } }
            val models = LinkedHashMap<String, Pair<String, Counts>>()
            for (piece in groups.flatMap { (it["segments"] as? JsonArray).orEmpty() }.filterIsInstance<JsonObject>()) {
                val id = piece["label"].text() ?: continue
                val key = piece["key"].text() ?: id
                val found = counts(piece) ?: continue
                models[key] = id to (models[key]?.second?.plus(found) ?: found)
            }
            return SpendingReport(
                turns = total.turns,
                tokens = total.input + total.output,
                costUsd = total.costUsd,
                notBilledUsd = (answer["notBilled"] as? JsonObject)?.get("usd").amount() ?: 0.0,
                unpricedTurns = total.unpriced,
                bots = largest(
                    bots.mapNotNull { (group, counts) ->
                        val name = group["label"].text() ?: return@mapNotNull null
                        SpendingShare(name, counts.used, counts.costUsd, group["key"].text() == PRIVATE_BOT)
                    },
                ),
                models = largest(
                    models.values.map { (id, counts) -> SpendingShare(modelNames[id] ?: id, counts.used, counts.costUsd) },
                ),
                budget = budget(answer["budget"]),
            )
        }

        /** The names of the desktop: the first AI that offers a model gives its name. */
        fun modelNames(instances: List<Instance>): Map<String, String> = buildMap {
            for (option in instances.flatMap { it.models.options }) {
                if (option.label.isNotBlank()) putIfAbsent(option.id, option.label)
            }
        }

        /** The text of the desktop: a sliver of a cent never reads as nothing. */
        fun cost(usd: Double?, locale: Locale): String = when {
            usd == null -> "—"
            usd > 0 && usd < 0.001 -> "<$" + number(0.001, 3, 3, locale)
            else -> (if (usd == 0.0) 0 else if (usd < 0.01) 3 else 2).let { "$" + number(usd, it, it, locale) }
        }

        fun tokens(count: Long, locale: Locale): String = when {
            count < 1_000 -> number(count.toDouble(), 0, 0, locale)
            count < 1_000_000 -> scaled(count / 1_000.0, locale) + "k"
            else -> scaled(count / 1_000_000.0, locale) + "M"
        }

        fun percent(value: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(value / 100.0)

        private fun scaled(value: Double, locale: Locale) = number(value, 0, if (value >= 100) 0 else 1, locale)

        private fun number(value: Double, least: Int, most: Int, locale: Locale): String =
            NumberFormat.getNumberInstance(locale).apply {
                isGroupingUsed = false
                minimumFractionDigits = least
                maximumFractionDigits = most
                roundingMode = RoundingMode.HALF_UP
            }.format(value)

        /** The rows of the desktop: the eight with the most tokens, and none that used nothing. */
        private fun largest(shares: List<SpendingShare>): List<SpendingShare> =
            shares.filter { it.tokens > 0 }.sortedByDescending { it.tokens }.take(MAX_ROWS)

        private data class Counts(
            val turns: Long,
            val input: Long,
            val output: Long,
            val cached: Long,
            val costUsd: Double?,
            val unpriced: Long,
        ) {
            /** What the desktop shows for a bot or a model: input that came from a cache does not count. */
            val used: Long get() = max(0, input - min(cached, input)) + output

            fun plus(other: Counts) = Counts(
                turns + other.turns,
                input + other.input,
                output + other.output,
                cached + other.cached,
                if (costUsd == null && other.costUsd == null) null else (costUsd ?: 0.0) + (other.costUsd ?: 0.0),
                unpriced + other.unpriced,
            )
        }

        private fun counts(value: JsonElement?): Counts? {
            val fields = value as? JsonObject ?: return null
            return Counts(
                turns = fields["turns"].whole() ?: return null,
                input = fields["input"].whole() ?: return null,
                output = fields["output"].whole() ?: return null,
                cached = fields["cachedInput"].whole() ?: 0,
                costUsd = fields["costUsd"].amount(),
                unpriced = fields["unpriced"].whole() ?: 0,
            )
        }

        private fun budget(value: JsonElement?): SpendingBudget? {
            val fields = value as? JsonObject ?: return null
            return SpendingBudget(
                spentUsd = fields["spentUsd"].amount() ?: return null,
                monthlyUsd = fields["monthlyUsd"].amount()?.takeIf { it > 0 } ?: return null,
                percent = fields["percent"].amount()?.takeIf { it <= MAX_PERCENT }?.toInt() ?: return null,
                nearing = fields["warn"].isTrue(),
                reached = fields["exceeded"].isTrue(),
            )
        }

        private fun JsonElement?.text(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

        private fun JsonElement?.amount(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it >= 0 && it <= MAX_AMOUNT }

        private fun JsonElement?.whole(): Long? = amount()?.takeIf { it % 1.0 == 0.0 }?.toLong()

        private fun JsonElement?.isTrue(): Boolean =
            (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

        private const val PRIVATE_BOT = "bot:private"
        private const val MAX_ROWS = 8
        private const val MAX_PERCENT = 1_000_000.0

        /** Sums of thousands of such numbers still fit in a Long. */
        private const val MAX_AMOUNT = 1_000_000_000_000_000.0
    }
}

sealed interface SpendingResult {
    data class Report(val report: SpendingReport) : SpendingResult

    /** This computer does not tell a phone, such as an older one, or tells it in a shape that this app does not know. */
    data object NotAvailable : SpendingResult

    data object Failed : SpendingResult
}
