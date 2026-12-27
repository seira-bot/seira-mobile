package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

enum class PeopleState(internal val sent: String) {
    /** The computer keeps the list. */
    Listed("listed"),

    /** An organization's Admin keeps the list, and the people are those who signed in here. */
    ManagedElsewhere("managedElsewhere"),
    NotShared("notShared"),
    MyCloud("myCloud"),
    TeamCloud("teamCloud"),
    ;

    /** Only the owner uses such a place, so it has no People page. */
    val isForOnePerson: Boolean get() = this == NotShared || this == MyCloud
}

enum class PersonRole { Admin, Member }

/**
 * [entry] is an address, or an `@domain` entry that lets in everyone there. [role] and [devices] are null when this app
 * cannot read them. [lastSeenAt] is in epoch milliseconds. [via] is the `@domain` entry that let this person in.
 */
data class PersonEntry(
    val entry: String,
    val role: PersonRole?,
    val lastSeenAt: Long?,
    val devices: Int?,
    val via: String? = null,
) {
    /** The domain of an entry that lets in everyone there, without its `@`. */
    val domain: String? get() = entry.takeIf { it.startsWith("@") }?.drop(1)
}

/** How many people hold a place. A null [limit] is no limit. */
data class PeoplePlaces(val used: Int, val limit: Int?)

/**
 * Who can sign in to the computer, as `GET /api/people/summary` tells an admin's phone, in the order of the computer.
 * [places] is null where no plan applies.
 */
data class PeopleSummary(val state: PeopleState, val people: List<PersonEntry>, val places: PeoplePlaces?) {
    companion object {
        /**
         * Null when this app cannot read the answer, or does not know its state. An entry without an address is left
         * out, and a list of only such entries is not an empty list.
         */
        fun of(answer: JsonObject): PeopleSummary? {
            val state = PeopleState.entries.firstOrNull { it.sent == answer["state"].text() } ?: return null
            val sent = answer["people"] as? JsonArray ?: return null
            val people = sent.mapNotNull { (it as? JsonObject)?.let(::person) }
            if (people.isEmpty() && sent.isNotEmpty()) return null
            return PeopleSummary(state, people, (answer["places"] as? JsonObject)?.let(::places))
        }

        private fun person(fields: JsonObject): PersonEntry? {
            val entry = fields["entry"].text() ?: return null
            val role = when (fields["role"].text()) {
                "admin" -> PersonRole.Admin
                "member" -> PersonRole.Member
                else -> null
            }
            return PersonEntry(entry, role, fields["lastSeenAt"].time(), fields["devices"].count(), fields["via"].text())
        }

        private fun places(fields: JsonObject): PeoplePlaces? {
            val used = fields["used"].count() ?: return null
            if (fields["limit"] === JsonNull) return PeoplePlaces(used, null)
            return fields["limit"].count()?.let { PeoplePlaces(used, it) }
        }

        private fun JsonElement?.text(): String? =
            (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeUnless { it.isBlank() }

        private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        private fun JsonElement?.count(): Int? = number()?.takeIf { it >= 0 && it <= MOST && it % 1.0 == 0.0 }?.toInt()

        private fun JsonElement?.time(): Long? = number()?.takeIf { it > 0 && it < LATEST }?.toLong()

        private const val MOST = 1_000_000_000.0

        /** The last millisecond of the year 9999. */
        private const val LATEST = 253_402_300_799_999.0
    }
}

sealed interface PeopleResult {
    data class People(val summary: PeopleSummary) : PeopleResult

    /** This computer does not tell a phone, or tells it in a shape that this app does not know. */
    data object NotAvailable : PeopleResult

    data object Failed : PeopleResult
}
