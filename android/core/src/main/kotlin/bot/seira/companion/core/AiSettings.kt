package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

enum class AiProviderState { READY, NEEDS_SIGN_IN, NOT_SET_UP, OFF }

/** A null name means that the computer sent none that is safe to show. */
data class AiProvider(val name: String?, val state: AiProviderState)

/** One AI in an ordered list. A null [name] or [model] has no text that is safe to show. */
data class AiChoice(val name: String?, val model: String?)

enum class AiPoolMode(val wire: String) { EVEN("even"), TURNS("turns"), IN_ORDER("inOrder") }

/** The services behind the helper models and image making. A null [product] has a name in the language of the app. */
enum class AiService(internal val wire: String?, val product: String?) {
    JEV("jev", "TypeSafe Jev"),
    WORKERS_AI("workersai", "Cloudflare Workers AI"),
    OPENROUTER("openrouter", "OpenRouter"),
    GEMINI("gemini", "Gemini"),
    OPENAI("openai", "OpenAI"),
    CODEX("codex", "Codex"),
    XAI("xai", "Grok (xAI)"),
    ELEVENLABS("elevenlabs", "ElevenLabs"),
    CUSTOM("custom", null),
    CLOUD_PLAN(null, null),

    /** The computer sent an id that this app does not know. */
    OTHER(null, null),
}

enum class AiHelperState { NOT_SET_UP, ON, OFF }

/** [BACKUP_ONLY] means that the backup provider makes the images, because the base one has no key. */
enum class AiImagesState { NOT_SET_UP, READY, BACKUP_ONLY }

/** How detailed the images of [AiSettings.imageDetail]'s models are. */
enum class AiImageDetail(internal val wire: String) { LOW("low"), MEDIUM("medium"), HIGH("high") }

/** A null [service] means that the person set none. A null [model] has no text that is safe to show. */
data class AiImageChoice(val service: AiService?, val model: String?)

/**
 * What the phone shows of the desktop's AI page. Null means that the computer did not send the value,
 * or sent a shape that this app does not know: its row stays hidden.
 *
 * Security invariant: `GET /api/instances` and `GET /api/config` can hold a part of a key, an email, a
 * base URL, an account id, a sign-in link and a path. [of] copies only the named fields, and every text
 * goes through [AiSettingsText], so none of those can reach this type.
 */
data class AiSettings(
    val providers: List<AiProvider> = emptyList(),
    val pool: Boolean? = null,
    val poolMode: AiPoolMode? = null,
    val poolMembers: List<AiChoice>? = null,
    val continueAfterLimit: Boolean? = null,
    val savedResets: Boolean? = null,
    /** How many saved resets the bots always leave. Null while [savedResets] is not on. */
    val savedResetsKept: Int? = null,
    val recovery: Boolean? = null,
    /** In the order that they are tried. Null while [recovery] is not on. */
    val backups: List<AiChoice>? = null,
    val accountRotation: Boolean? = null,
    val helpers: AiHelperState? = null,
    /** The service that decides now. Null while [helpers] is not set up. */
    val helperService: AiService? = null,
    /** As it takes effect: false while [helpers] is not on. */
    val roomRouting: Boolean? = null,
    val images: AiImagesState? = null,
    val imagePrimary: AiImageChoice? = null,
    val imageFallback: AiImageChoice? = null,
    val imagesPerTurn: Int? = null,
    /** Null while no image provider uses a model that takes a detail level. */
    val imageDetail: AiImageDetail? = null,
) {
    val isEmpty: Boolean get() = this == AiSettings()

    companion object {
        /** The version of the desktop's rotation warning that this app knows. */
        private const val ROTATION_WARNING = 1.0

        /** [config] is the answer of `GET /api/config`, [instances] that of `GET /api/instances`. */
        fun of(config: JsonObject, instances: JsonObject): AiSettings {
            val listed = instances["instances"].entries
            val turnedOff = instances["hidden"].entries.orEmpty().filter { it["instanceId"].text != null }
            val known = (listed.orEmpty() + turnedOff).asReversed()
                .mapNotNull { entry -> entry["instanceId"].text?.let { it to entry } }.toMap()

            val pool = config["aiPool"]
            val poolOn = pool["enabled"].flag
            val saved = config["savedCodexResets"]
            // The desktop shows saved resets only where Codex is in its list.
            val savedOn = saved["enabled"].flag
                .takeIf { listed == null || listed.any { it["driverKind"].text == "codex" } }
            // The desktop from the Mac App Store has none of the settings from the backup model on.
            val store = config["macAppStore"].flag == true
            val recovery = config["automaticRecovery"].takeUnless { store }
            val recoveryOn = recovery["enabled"].flag
            val decider = config["decider"].takeUnless { store }
            val helpers = helpers(decider)
            val images = config["imageGen"].takeUnless { store }
            val imagePrimary = imageChoice(images["primary"])
            val imageFallback = images["fallback"].let { fallback ->
                if (fallback is JsonNull) AiImageChoice(null, null) else imageChoice(fallback)
            }
            return AiSettings(
                providers = providers(listed.orEmpty(), turnedOff),
                pool = poolOn,
                poolMode = pool["mode"].text?.takeIf { poolOn == true }
                    ?.let { wire -> AiPoolMode.entries.firstOrNull { it.wire == wire } },
                poolMembers = if (poolOn == true) (pool["members"] as? JsonArray)?.choices(known) else null,
                continueAfterLimit = config["continueAfterLimit"]["enabled"].flag,
                savedResets = savedOn,
                savedResetsKept = if (savedOn == true) kept(saved["keep"]) else null,
                recovery = recoveryOn,
                backups = if (recoveryOn == true) {
                    backups(recovery["backup"], config["automaticRecoveryLaterBackups"])?.choices(known)
                } else {
                    null
                },
                accountRotation = rotation(config["accountRotation"].takeUnless { store }),
                helpers = helpers,
                helperService = helperService(decider),
                roomRouting = roomRouting(decider["jobs"]["roomRouting"].flag, helpers),
                images = imagesState(images),
                imagePrimary = imagePrimary,
                imageFallback = imageFallback,
                imagesPerTurn = images["maxPerTurn"].whole(1..100),
                imageDetail = imageDetail(images["complexity"])
                    .takeIf { listOf(imagePrimary, imageFallback).any(::takesDetail) },
            )
        }

        private fun helpers(decider: JsonElement?): AiHelperState? {
            val configured = decider["configured"].flag ?: return null
            if (!configured) return AiHelperState.NOT_SET_UP
            return decider["enabled"].flag?.let { if (it) AiHelperState.ON else AiHelperState.OFF }
        }

        /** Without a key the computer sends a default that nobody picked, so the service shows only once it is set up. */
        private fun helperService(decider: JsonElement?): AiService? {
            if (decider["configured"].flag != true) return null
            val included = decider["included"].present
            if (included != null && included.flag == null) return null
            // The Cloud plan decides through a provider that the person has no account with.
            return if (included.flag == true) AiService.CLOUD_PLAN else service(decider["provider"])
        }

        private fun roomRouting(chosen: Boolean?, helpers: AiHelperState?): Boolean? = when {
            chosen != true -> chosen
            else -> helpers?.let { it == AiHelperState.ON }
        }

        private fun imagesState(images: JsonElement?): AiImagesState? {
            val ready = images["ready"].flag ?: return null
            return when {
                !ready -> AiImagesState.NOT_SET_UP
                images["primary"]["configured"].flag == false -> AiImagesState.BACKUP_ONLY
                else -> AiImagesState.READY
            }
        }

        /** Only the GPT-Image-2.6 models of OpenAI take a detail level. */
        private fun takesDetail(choice: AiImageChoice?): Boolean =
            choice?.service == AiService.OPENAI && choice.model?.startsWith("gpt-image-2.6-") == true

        /** The computer leaves the level out until a person picks one, and then uses the highest. */
        private fun imageDetail(level: JsonElement?): AiImageDetail? {
            val picked = level.present ?: return AiImageDetail.HIGH
            return AiImageDetail.entries.firstOrNull { it.wire == picked.text }
        }

        /** A custom model can name a private server, and so can that of a service that this app does not know. */
        private fun imageChoice(choice: JsonElement?): AiImageChoice? = service(choice["provider"])?.let { service ->
            AiImageChoice(service, AiSettingsText.safe(choice["model"].text).takeIf { service.product != null })
        }

        private fun service(id: JsonElement?): AiService? = id.text?.let { wire ->
            AiService.entries.firstOrNull { it.wire == wire } ?: AiService.OTHER
        }

        /** The desktop's order: the AIs that are ready or take a sign-in, the other ones, then those turned off. */
        private fun providers(listed: List<JsonObject>, turnedOff: List<JsonObject>): List<AiProvider> {
            val shown = listed.mapNotNull { entry ->
                state(entry)?.let { state ->
                    val featured = state == AiProviderState.READY || entry["authentication"] is JsonObject
                    featured to AiProvider(name(entry), state)
                }
            }
            val (featured, others) = shown.partition { it.first }
            return (featured + others).map { it.second } +
                turnedOff.map { AiProvider(name(it), AiProviderState.OFF) }
        }

        private fun state(entry: JsonObject): AiProviderState? {
            if (entry["instanceId"].text == null) return null
            val signedIn = entry["snapshot"]["authenticated"].present
            if (signedIn != null && signedIn.flag == null) return null
            return when (entry["snapshot"]["state"].text) {
                "unavailable" -> AiProviderState.NOT_SET_UP
                "available" -> when {
                    // Cline is ready only after it says that it is signed in.
                    signedIn == null && entry["driverKind"].text == "clineAgent" -> AiProviderState.NOT_SET_UP
                    // A custom endpoint brings its own credential, so its sign-in state does not count.
                    signedIn.flag == false && entry["access"].text != "custom" -> AiProviderState.NEEDS_SIGN_IN
                    else -> AiProviderState.READY
                }
                else -> null
            }
        }

        private fun name(entry: JsonObject): String? =
            AiSettingsText.safeName(entry["displayName"].text) ?: PRODUCT_NAMES[entry["driverKind"].text]

        /** The saved models in order. One entry with an unknown shape hides the list, because its order would be wrong. */
        private fun List<JsonElement>.choices(known: Map<String, JsonObject>): List<AiChoice>? = map { member ->
            val instanceId = member["instanceId"].text ?: return null
            val model = member["model"].text ?: return null
            val entry = known[instanceId]
            val label = entry?.get("models")["options"].entries.orEmpty()
                .firstOrNull { it["id"].text == model }?.get("label").text
            AiChoice(entry?.let(::name), AiSettingsText.safe(label) ?: AiSettingsText.safe(model))
        }

        private fun backups(first: JsonElement?, later: JsonElement?): List<JsonElement>? {
            val backup = first.present ?: return emptyList()
            val rest = later.present ?: return listOf(backup)
            return (rest as? JsonArray)?.let { listOf(backup) + it }
        }

        private fun kept(keep: JsonElement?): Int? {
            val value = keep.present ?: return 0
            return value.whole(0..100)
        }

        /** As on the desktop, it is on only after the person agreed to the warning. Another version of it is unknown here. */
        private fun rotation(raw: JsonElement?): Boolean? {
            val enabled = raw["enabled"].flag ?: return null
            if (!enabled) return false
            val accepted = raw["accepted"].present ?: return false
            return if (accepted.number == ROTATION_WARNING) true else null
        }

        private val PRODUCT_NAMES = mapOf(
            "claudeAgent" to "Claude",
            "codex" to "Codex",
            "antigravityAgent" to "Google Gemini (Antigravity)",
            "grokAgent" to "Grok",
            "cursorAgent" to "Cursor",
            "copilotAgent" to "GitHub Copilot",
            "commandCodeAgent" to "Command Code",
            "opencodeGo" to "OpenCode",
        )

        private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

        private val JsonElement?.entries: List<JsonObject>?
            get() = (this as? JsonArray)?.filterIsInstance<JsonObject>()

        private val JsonElement?.present: JsonElement?
            get() = takeUnless { it is JsonNull }

        private val JsonElement?.text: String?
            get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        private val JsonElement?.flag: Boolean?
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

        private val JsonElement?.number: Double?
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

        private fun JsonElement?.whole(range: IntRange): Int? =
            number?.takeIf { it >= range.first && it <= range.last && it % 1.0 == 0.0 }?.toInt()
    }
}

/**
 * A person types the name of an account or an endpoint, and a local model can be named by its file. Such a
 * text can hold an email, an address, a path or a part of a key: then none of it is shown.
 */
internal object AiSettingsText {
    private const val MAX_LENGTH = 120

    private val privateText = listOf(
        // An email. A model id such as claude@20250514 is none.
        "\\S@\\S*[A-Za-z]",
        // A URL, a host with a port, an IP address, or a host name.
        "://",
        "\\S:\\d{2,5}(?!\\w)",
        "\\d{1,3}(\\.\\d{1,3}){3}",
        "([\\w-]+\\.){2,}[A-Za-z]{2,}(?![\\w-])",
        "\\w\\.(com|net|org|io|local|lan|internal)(?![\\w-])",
        // An absolute path.
        "(^|[^\\w])(~?/\\w|[A-Za-z]:/)",
        "\\\\",
        // A key, or the end of one after dots.
        "\\b(sk|rk|xai|gsk|csk|hf|pplx|ghp|gho|npm)[-_]\\w[\\w-]{7,}",
        "\\bAIza[\\w-]{10,}",
        "(…|\\.{3}|[•*]{2,})\\s*\\w{4}(?!\\w)",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    /** A computer names an AI with an address of its own after the host in that address. */
    private val hostName = Regex(
        """localhost|[\w-]+(\.[\w-]+)*\.[a-z][\w-]*\.?|\[?[\da-f:.]*:[\da-f:.]*:[\da-f:.]*(%\w+)?\]?""",
        RegexOption.IGNORE_CASE,
    )

    /** The name of an AI. A model can have the form of a host name, so [safe] lets one pass. */
    fun safeName(text: String?): String? = safe(text)?.takeUnless { hostName.matches(it) }

    fun safe(text: String?): String? {
        val shown = text?.trim().orEmpty()
        if (shown.isEmpty() || shown.length > MAX_LENGTH || shown.any(Char::isISOControl)) return null
        return shown.takeUnless { privateText.any { pattern -> pattern.containsMatchIn(shown) } }
    }
}
