package bot.seira.companion.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** The effort that a new bot starts with. [PROVIDER_DEFAULT] is the computer's answer when nobody chose one. */
enum class NewBotEffort(val wire: String?) {
    PROVIDER_DEFAULT(null),
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max"),
}

/** The memory that all bot work on the computer may use together, in GB as the desktop writes it. */
sealed interface BotMemoryLimit {
    data class Fixed(val gb: String) : BotMemoryLimit

    /** Nobody chose a number, so the computer uses its own. */
    data class Auto(val gb: String) : BotMemoryLimit
}

/**
 * What the phone shows of the desktop's "You and your bots" page. Null means that the computer did
 * not send the value, or sent a shape that this app does not know: its row stays hidden.
 */
data class YouAndBotsSettings(
    val name: String? = null,
    val newBotEffort: NewBotEffort? = null,
    val groupTurnMinutes: Int? = null,
    val toolTimeMinutes: Int? = null,
    val botMemory: BotMemoryLimit? = null,
    val parallelThreads: Int? = null,
) {
    companion object {
        /** [canAdminister] is whether this phone's pairing has the admin scope. */
        fun of(config: ConfigStatus, canAdminister: Boolean): YouAndBotsSettings {
            val settings = YouAndBotsSettings(
                name = config.profile?.name?.trim()?.takeIf { it.isNotEmpty() },
                newBotEffort = effort(config.newBots),
            )
            // The desktop hides Limits from a member of a team who is not an admin.
            return if (config.team != null && !canAdminister) settings else settings.withLimits(config)
        }

        private fun YouAndBotsSettings.withLimits(config: ConfigStatus): YouAndBotsSettings = copy(
            groupTurnMinutes = config.rooms["turnTimeoutMinutes"].count,
            // The desktop from the Mac App Store has no such setting, though its server still sends the number.
            toolTimeMinutes = config.mcp["callTimeoutMinutes"].count.takeUnless { config.macAppStore.isTrue },
            botMemory = memory(config.botMemory),
            parallelThreads = config.threads["maxConcurrentPerBot"].count,
        )

        private fun effort(newBots: JsonElement?): NewBotEffort? {
            val fields = newBots as? JsonObject ?: return null
            val level = fields["effort"].present ?: return NewBotEffort.PROVIDER_DEFAULT
            val wire = (level as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            return NewBotEffort.entries.firstOrNull { it.wire == wire }
        }

        /** `envGb` was fixed when the computer started Seira and wins over `gb`; a null `gb` is Auto. */
        private fun memory(botMemory: JsonElement?): BotMemoryLimit? {
            val fields = botMemory as? JsonObject ?: return null
            fields["envGb"].present?.let { return it.gb?.let(BotMemoryLimit::Fixed) }
            val saved = fields["gb"] ?: return null
            saved.present?.let { return it.gb?.let(BotMemoryLimit::Fixed) }
            return fields["autoGb"].gb?.let(BotMemoryLimit::Auto)
        }

        private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

        private val JsonElement?.present: JsonElement?
            get() = takeUnless { it is JsonNull }

        private val JsonElement?.isTrue: Boolean
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

        private val JsonElement?.number: Double?
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it > 0 && it <= MAX_NUMBER }

        private val JsonElement?.count: Int?
            get() = number?.takeIf { it % 1.0 == 0.0 }?.toInt()

        private val JsonElement?.gb: String?
            get() = number?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }

        private const val MAX_NUMBER = 1_000_000.0
    }
}
