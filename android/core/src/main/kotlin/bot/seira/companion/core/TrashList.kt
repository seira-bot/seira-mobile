package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** One deleted conversation of a bot or a group. [title] is null when it has none. */
data class TrashedThread(
    val isGroup: Boolean,
    val ownerId: String,
    val ownerName: String,
    val threadId: String,
    val title: String?,
    /** When the computer deletes it for good, in epoch milliseconds. */
    val purgeAt: Double,
) {
    /** Whole days left, rounded up, and never less than one, as on the desktop. */
    fun daysLeft(now: Long): Int = kotlin.math.ceil((purgeAt - now) / DAY_MS).coerceIn(1.0, MAX_DAYS).toInt()

    companion object {
        private const val DAY_MS = 86_400_000.0
        private const val MAX_DAYS = 9_999.0

        /**
         * The Trash of `GET /api/trash`, in the order of the computer, the last deleted first. A conversation that this
         * app cannot read is left out. Null when it can read nothing of the answer, so that this never looks like an
         * empty Trash.
         */
        fun listOf(answer: JsonObject): List<TrashedThread>? {
            val sent = answer["threads"] as? JsonArray ?: return null
            return sent.mapNotNull(::of).takeUnless { it.isEmpty() && sent.isNotEmpty() }
        }

        private fun of(value: JsonElement): TrashedThread? {
            val fields = value as? JsonObject ?: return null
            val task = fields["task"] as? JsonObject ?: return null
            val kind = fields["kind"].text()
            if (kind != "bot" && kind != "room") return null
            return TrashedThread(
                isGroup = kind == "room",
                ownerId = fields["ownerId"].text()?.takeIf(::isRouteId) ?: return null,
                ownerName = fields["ownerName"].text() ?: return null,
                threadId = task["threadId"].text()?.takeIf(::isRouteId) ?: return null,
                title = task["title"].text()?.takeIf(String::isNotBlank),
                purgeAt = (fields["purgeAt"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                    ?.takeIf { it.isFinite() } ?: return null,
            )
        }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun isRouteId(value: String): Boolean =
            value.isNotEmpty() && value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
    }
}

sealed interface TrashResult {
    data class Threads(val threads: List<TrashedThread>) : TrashResult

    /** This computer does not tell a phone, or tells it in a shape that this app does not know. */
    data object NotAvailable : TrashResult

    data object Failed : TrashResult
}

enum class TrashRestoreResult {
    Restored,

    /** The computer said no: the conversation is not in the Trash any more, or its removal has started. */
    Refused,

    /** No usable answer, so the computer may have restored it or not. */
    Unknown,
}
