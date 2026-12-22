package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

enum class KeepWarmChoice { FOLLOWS_ON, FOLLOWS_OFF, ON, OFF }

/** The two model settings that a phone shows and only the computer changes. */
object BotModelSettings {
    /**
     * The backup models in order; empty when the bot has none. Null when the phone cannot tell:
     * the shape is unknown, or the list is absent for a phone without the admin scope. The server
     * drops the field for a member of a shared desktop, so there an absent list does not mean none.
     */
    fun backups(bot: Bot, canAdminister: Boolean): List<ModelSelection>? {
        val raw = bot.fallback.present ?: return emptyList<ModelSelection>().takeIf { canAdminister }
        val entries = raw as? JsonArray ?: return null
        return entries.map { entry ->
            val fields = entry as? JsonObject ?: return null
            ModelSelection(
                instanceId = fields["instanceId"].text ?: return null,
                model = fields["model"].text ?: return null,
            )
        }
    }

    /** Null when the workspace has no such setting, as on the desktop, or when a value has an unknown shape. */
    fun keepWarm(bot: Bot, config: ConfigStatus?): KeepWarmChoice? {
        val workspaceOn = (config?.cacheKeepWarm as? JsonObject)?.get("enabled").flag ?: return null
        val own = bot.cacheKeepWarm.present
            ?: return if (workspaceOn) KeepWarmChoice.FOLLOWS_ON else KeepWarmChoice.FOLLOWS_OFF
        return own.flag?.let { if (it) KeepWarmChoice.ON else KeepWarmChoice.OFF }
    }

    /** The provider and the model as the catalog names them, or their ids. */
    fun label(backup: ModelSelection, instances: List<Instance>): String {
        val instance = instances.firstOrNull { it.instanceId == backup.instanceId }
        val provider = instance?.displayName?.trim()?.ifEmpty { null } ?: backup.instanceId
        val model = instance?.models?.options?.firstOrNull { it.id == backup.model }?.label ?: backup.model
        return "$provider · $model"
    }

    private val JsonElement?.present: JsonElement?
        get() = takeUnless { it is JsonNull }

    private val JsonElement?.text: String?
        get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private val JsonElement?.flag: Boolean?
        get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}
