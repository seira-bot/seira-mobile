package bot.seira.companion.core

import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** When the computer removes something by itself. */
sealed interface DataLimit {
    /** Nobody turned it on, so nothing is removed. */
    data object Off : DataLimit

    data class Days(val days: Int) : DataLimit

    /** In MiB as the desktop writes it. */
    data class Size(val mib: String) : DataLimit
}

/**
 * What the phone shows of the desktop's Data page. Null means that the computer did not send the
 * value, or sent a shape that this app does not know: its row stays hidden.
 */
data class DataSettings(
    val oldConversations: DataLimit? = null,
    val oldEventLogs: DataLimit? = null,
    val eventLogSize: DataLimit? = null,
    val approvalDays: Int? = null,
    /** The days were set outside the app, so the desktop cannot change them either. */
    val approvalDaysFixed: Boolean = false,
) {
    val isEmpty: Boolean get() = this == DataSettings()

    companion object {
        fun of(config: ConfigStatus): DataSettings {
            val threads = config.threads as? JsonObject
            val decisions = config.decisions as? JsonObject
            val approvalDays = decisions?.get("retentionDays").whole(MAX_DAYS)?.toInt()
            return DataSettings(
                oldConversations = threads?.limit("cleanupDays", ::days),
                oldEventLogs = threads?.limit("eventLogRetentionDays", ::days),
                eventLogSize = threads?.limit("eventLogMaxBytes", ::size),
                approvalDays = approvalDays,
                approvalDaysFixed = approvalDays != null && decisions?.get("fixed").isTrue,
            )
        }

        /** The computer leaves out a limit that is off. An older one sends no `threads` at all, which says nothing. */
        private fun JsonObject.limit(key: String, read: (JsonElement) -> DataLimit?): DataLimit? {
            val value = get(key)
            return if (value == null || value is JsonNull) DataLimit.Off else read(value)
        }

        private fun days(value: JsonElement): DataLimit? = value.whole(MAX_DAYS)?.let { DataLimit.Days(it.toInt()) }

        /** The desktop writes at most two decimals, and none that it does not need. */
        private fun size(value: JsonElement): DataLimit? {
            val hundredths = ((value.whole(MAX_BYTES) ?: return null) * 100.0 / BYTES_PER_MIB).roundToLong()
            if (hundredths == 0L) return null
            val decimals = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
            val whole = (hundredths / 100).toString()
            return DataLimit.Size(if (decimals.isEmpty()) whole else "$whole.$decimals")
        }

        private fun JsonElement?.whole(max: Double): Long? =
            (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it > 0 && it <= max && it % 1.0 == 0.0 }?.toLong()

        private val JsonElement?.isTrue: Boolean
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

        private const val MAX_DAYS = 1_000_000.0
        private const val BYTES_PER_MIB = 1_048_576.0
        private const val MAX_BYTES = BYTES_PER_MIB * 1_000_000
    }
}
