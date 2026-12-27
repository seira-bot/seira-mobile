package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** [lastSeenAt] is in epoch milliseconds, and null when the computer sent no time that this app can read. */
data class PairedPhone(val name: String, val lastSeenAt: Long?, val isThisPhone: Boolean)

/** The ways in that a phone may use. A way that the computer did not say is null. */
data class PhoneWaysIn(val sameWifi: Boolean?, val anywhere: Boolean?)

/**
 * The phones that are paired with the computer, as `GET /api/companion/devices` tells them to a phone: this phone
 * first, then the one that was seen last. [ways] is null for a server that this phone is paired with directly.
 */
data class PairedPhones(val phones: List<PairedPhone>, val ways: PhoneWaysIn?) {
    companion object {
        /**
         * Null when this app cannot read the answer. An entry without a name is left out. The phone that asks is
         * always in the list, so an answer without any phone is not one that this app knows.
         */
        fun of(answer: JsonObject): PairedPhones? {
            val sent = answer["devices"] as? JsonArray ?: return null
            val phones = sent.mapNotNull { entry ->
                val fields = entry as? JsonObject ?: return@mapNotNull null
                val name = fields["name"].text() ?: return@mapNotNull null
                PairedPhone(name, fields["lastSeenAt"].time(), fields["you"].flag() == true)
            }
            if (phones.isEmpty()) return null
            val order = compareByDescending<PairedPhone> { it.isThisPhone }.thenByDescending { it.lastSeenAt ?: 0L }
            return PairedPhones(phones.sortedWith(order), (answer["ways"] as? JsonObject)?.let(::waysIn))
        }

        private fun waysIn(fields: JsonObject): PhoneWaysIn? =
            PhoneWaysIn(fields["wifi"].flag(), fields["anywhere"].flag())
                .takeUnless { it.sameWifi == null && it.anywhere == null }

        private fun JsonElement?.text(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeUnless { it.isBlank() }

        private fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

        private fun JsonElement?.time(): Long? =
            (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it > 0 && it < LATEST }?.toLong()

        /** The last millisecond of the year 9999. */
        private const val LATEST = 253_402_300_799_999.0
    }
}

sealed interface PairedPhonesResult {
    data class Phones(val list: PairedPhones) : PairedPhonesResult

    /** This computer does not tell a phone, or tells it in a shape that this app does not know. */
    data object NotAvailable : PairedPhonesResult

    data object Failed : PairedPhonesResult
}
