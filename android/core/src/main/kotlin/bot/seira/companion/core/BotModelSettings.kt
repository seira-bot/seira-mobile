package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class KeepWarmChoice { FOLLOWS_ON, FOLLOWS_OFF, ON, OFF }

/** One change of the two settings. Each goes out alone and leaves the bot's model as it is. */
sealed interface BotModelChange {
    val body: JsonObject

    /** The whole list, in order. */
    data class Backups(val chain: List<ModelSelection>) : BotModelChange {
        override val body: JsonObject
            get() = buildJsonObject {
                putJsonArray("fallback") {
                    chain.forEach { backup ->
                        addJsonObject {
                            put("instanceId", backup.instanceId)
                            put("model", backup.model)
                        }
                    }
                }
            }
    }

    /** Null follows the workspace. */
    data class KeepWarm(val own: Boolean?) : BotModelChange {
        override val body: JsonObject
            get() = buildJsonObject { put("cacheKeepWarm", own) }
    }
}

sealed interface BotModelRefusal {
    /** The computer is older than these two settings on a phone. */
    data object NeedsUpdate : BotModelRefusal
    data object Forbidden : BotModelRefusal
    data class Server(val sentence: String) : BotModelRefusal
    data object Failed : BotModelRefusal
}

sealed interface BotModelResult {
    data class Changed(val bot: Bot) : BotModelResult
    data class Refused(val reason: BotModelRefusal) : BotModelResult
}

/** What a person should know about a backup before they add it. */
enum class BackupNote { SAME_ACCOUNT, OTHER_SIGN_IN }

/** An AI that can be added as a backup, with the model it starts on. */
data class BackupOffer(val instance: Instance, val model: String, val note: BackupNote?)

/** The backup models and the prompt-cache choice of one bot. */
object BotModelSettings {
    const val MAX_BACKUPS = 5

    /** An older computer names the first field that it does not know. */
    private const val UNSUPPORTED_FIELD = "unsupported model field:"

    /** The version of the account-rotation warning that the desktop shows now. */
    private const val ROTATION_WARNING = 1

    private val SUBSCRIPTION_DRIVERS =
        setOf("claudeAgent", "codex", "grokAgent", "antigravityAgent", "opencodeGo", "commandCodeAgent")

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
        val workspaceOn = workspaceKeepsWarm(config) ?: return null
        val own = bot.cacheKeepWarm.present
            ?: return if (workspaceOn) KeepWarmChoice.FOLLOWS_ON else KeepWarmChoice.FOLLOWS_OFF
        return own.flag?.let { if (it) KeepWarmChoice.ON else KeepWarmChoice.OFF }
    }

    /** The workspace's own setting, or null when it has none. */
    fun workspaceKeepsWarm(config: ConfigStatus?): Boolean? =
        (config?.cacheKeepWarm as? JsonObject)?.get("enabled").flag

    /** The provider and the model as the catalog names them, or their ids. */
    fun label(backup: ModelSelection, instances: List<Instance>): String {
        val model = instances.firstOrNull { it.instanceId == backup.instanceId }
            ?.models?.options?.firstOrNull { it.id == backup.model }?.label ?: backup.model
        return "${providerName(backup.instanceId, instances)} · $model"
    }

    fun providerName(instanceId: String, instances: List<Instance>): String =
        instances.firstOrNull { it.instanceId == instanceId }?.displayName?.trim()?.ifEmpty { null } ?: instanceId

    /**
     * The AIs that can be added to [chain]: available, with a model that neither the bot's own
     * model nor another backup uses. [main] is the bot's default model. Empty when the list is full.
     */
    fun offers(main: ModelSelection, chain: List<ModelSelection>, instances: List<Instance>, config: ConfigStatus?): List<BackupOffer> {
        if (chain.size >= MAX_BACKUPS) return emptyList()
        val mainInstance = instances.firstOrNull { it.instanceId == main.instanceId }
        return instances.mapNotNull { instance ->
            if (!instance.snapshot.isAvailable || instance.models.defaultModel.isBlank()) return@mapNotNull null
            val candidates = listOfNotNull(instance.models.defaultModel.takeIf { defaultOffered(instance) }) +
                offered(instance).map { it.id }
            val model = candidates.firstOrNull { it.isNotBlank() && !taken(instance.instanceId, it, main, chain) }
                ?: return@mapNotNull null
            BackupOffer(instance, model, note(mainInstance, instance, config))
        }
    }

    /** The models that the backup at [index] can use. Its own model comes first when the AI no longer offers it. */
    fun models(index: Int, main: ModelSelection, chain: List<ModelSelection>, instances: List<Instance>): List<ModelOption> {
        val entry = chain.getOrNull(index) ?: return emptyList()
        val others = chain.filterIndexed { at, _ -> at != index }
        val offered = instances.firstOrNull { it.instanceId == entry.instanceId }?.let(::offered).orEmpty()
            .filter { !taken(entry.instanceId, it.id, main, others) }
            .distinctBy { it.id }
        return if (offered.any { it.id == entry.model }) offered else listOf(ModelOption(entry.model, entry.model)) + offered
    }

    /** [chain] with the backup at [from] one place up (-1) or down (1); unchanged at the end of the list. */
    fun moved(chain: List<ModelSelection>, from: Int, by: Int): List<ModelSelection> {
        val to = from + by
        if (from !in chain.indices || to !in chain.indices) return chain
        return chain.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun refusal(error: Throwable): BotModelRefusal {
        val status = error as? APIError.Status ?: return BotModelRefusal.Failed
        val sentence = status.serverMessage?.trim().orEmpty()
        return when {
            status.code == 400 && sentence.startsWith(UNSUPPORTED_FIELD) -> BotModelRefusal.NeedsUpdate
            status.code == 403 -> BotModelRefusal.Forbidden
            sentence.isEmpty() -> BotModelRefusal.Failed
            else -> BotModelRefusal.Server(sentence)
        }
    }

    private fun taken(instanceId: String, model: String, main: ModelSelection, chain: List<ModelSelection>): Boolean =
        (main.instanceId == instanceId && main.model == model) ||
            chain.any { it.instanceId == instanceId && it.model == model }

    private fun offered(instance: Instance): List<ModelOption> = instance.models.options.filter {
        it.orgBlocked != true && it.needsCliUpdate == null &&
            (instance.snapshot.authenticated != false || it.custom == true)
    }

    private fun defaultOffered(instance: Instance): Boolean {
        val listed = instance.models.options.firstOrNull { it.id == instance.models.defaultModel }
            ?: return instance.snapshot.authenticated != false
        return listed in offered(instance)
    }

    /** The same rule as the desktop's: another sign-in to one subscription service stands in only while the main one is signed out. */
    private fun note(main: Instance?, backup: Instance, config: ConfigStatus?): BackupNote? {
        if (main == null) return null
        if (backup.instanceId == main.instanceId) return BackupNote.SAME_ACCOUNT
        val sameService = backup.driverKind == main.driverKind && main.driverKind in SUBSCRIPTION_DRIVERS
        val rotates = rotates(config) && takesTurns(main) && takesTurns(backup)
        return BackupNote.OTHER_SIGN_IN.takeIf { sameService && backup.access != "api" && !rotates }
    }

    private fun rotates(config: ConfigStatus?): Boolean {
        val rotation = config?.accountRotation as? JsonObject ?: return false
        val accepted = (rotation["accepted"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        return rotation["enabled"].flag == true && accepted == ROTATION_WARNING
    }

    private fun takesTurns(instance: Instance): Boolean =
        instance.access == "subscription" && instance.snapshot.billing != "metered" &&
            instance.managed.present == null && instance.trialCredit.present == null

    private val JsonElement?.present: JsonElement?
        get() = takeUnless { it is JsonNull }

    private val JsonElement?.text: String?
        get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private val JsonElement?.flag: Boolean?
        get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
}
