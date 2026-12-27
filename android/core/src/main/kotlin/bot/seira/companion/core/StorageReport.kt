package bot.seira.companion.core

import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** What one bot uses on the computer's disk. */
data class BotSpace(val name: String, val bytes: Long)

/**
 * The space that the bots use, as `GET /api/storage` measured it. [bots] keeps the order of the computer, the biggest
 * first. [updates] (old update downloads) and [temporary] (temporary files) belong to no bot; null means that the
 * computer sent a shape that this app does not know.
 */
data class StorageReport(val bots: List<BotSpace>, val updates: Long?, val temporary: Long?) {
    companion object {
        /** Null when the answer has nothing that this app can show. A bot that it cannot read is left out. */
        fun of(answer: JsonObject): StorageReport? {
            val bots = (answer["bots"] as? JsonArray ?: return null).mapNotNull { bot ->
                val fields = bot as? JsonObject ?: return@mapNotNull null
                val name = (fields["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val bytes = fields["totalBytes"].bytes()
                if (name.isNullOrBlank() || bytes == null) null else BotSpace(name, bytes)
            }
            val report = StorageReport(bots, answer["updaterBytes"].bytes(), answer["tmpBytes"].bytes())
            return report.takeUnless { bots.isEmpty() && it.updates == null && it.temporary == null }
        }

        /** The text of the desktop: steps of 1024, with one decimal below 10. */
        fun size(bytes: Long, locale: Locale): String {
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < UNITS.lastIndex) {
                value /= 1024
                unit++
            }
            val format = NumberFormat.getNumberInstance(locale).apply {
                minimumFractionDigits = 0
                maximumFractionDigits = if (unit == 0 || value >= 10) 0 else 1
                roundingMode = RoundingMode.HALF_UP
            }
            return "${format.format(value)} ${UNITS[unit]}"
        }

        private fun JsonElement?.bytes(): Long? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
            ?.takeIf { it >= 0 && it <= MAX_BYTES && it % 1.0 == 0.0 }?.toLong()

        private val UNITS = listOf("B", "KB", "MB", "GB", "TB")

        /** The largest whole number that JSON from the computer holds exactly. */
        private const val MAX_BYTES = 9_007_199_254_740_991.0
    }
}

sealed interface StorageResult {
    data class Report(val report: StorageReport) : StorageResult

    /** This computer does not tell a phone, or tells it in a shape that this app does not know. */
    data object NotAvailable : StorageResult

    data object Failed : StorageResult
}
