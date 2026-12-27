package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Why the built-in browser does not run on the computer now. */
enum class BrowserNotice { INSTALLS_FIRST, NOT_INSTALLED, UNAVAILABLE }

enum class PrivateDesktops { SHARED, PER_BOT }

/**
 * The settings of the desktop's Desktops & browser page that a phone may read. A null field has no row:
 * the computer does not send it, or sends a shape that this app does not know.
 */
data class DesktopSettings(
    val builtInBrowser: Boolean? = null,
    val browserNotice: BrowserNotice? = null,
    val privateDesktops: PrivateDesktops? = null,
    val ownServers: Boolean? = null,
    /** Only an older computer sends this. */
    val cloudVm: Boolean? = null,
    /** The names of the shared browser profiles. */
    val browserProfiles: List<String>? = null,
    /** Null also where the computer cannot repeat saved steps: the desktop hides the switch there. */
    val savedSteps: Boolean? = null,
) {
    val isEmpty: Boolean get() = this == DesktopSettings()

    companion object {
        fun from(config: ConfigStatus): DesktopSettings {
            val browser = config.features?.browser.flag
            return DesktopSettings(
                builtInBrowser = browser,
                browserNotice = browser?.let { notice(config.browserEngine, on = it) },
                privateDesktops = privateDesktops(config.localVm).takeUnless { config.cloudHome.flag == true },
                ownServers = config.vps?.configured,
                cloudVm = config.box?.configured,
                browserProfiles = profiles(config.browserProfiles)?.takeIf { it.isNotEmpty() || browser == true },
                savedSteps = config.features?.savedSteps.flag.takeIf { config.features?.savedStepsHere.flag == true },
            )
        }

        private fun notice(engine: JsonElement?, on: Boolean): BrowserNotice? {
            val fields = engine as? JsonObject ?: return null
            if (fields["kind"].text != "unavailable") return null
            if (fields["installable"].flag != true) return BrowserNotice.UNAVAILABLE
            return if (on) BrowserNotice.INSTALLS_FIRST else BrowserNotice.NOT_INSTALLED
        }

        /** The desktop shows its third mode, `pool`, as Shared. */
        private fun privateDesktops(localVm: JsonElement?): PrivateDesktops? =
            when ((localVm as? JsonObject)?.get("mode").text) {
                "shared", "pool" -> PrivateDesktops.SHARED
                "per-bot" -> PrivateDesktops.PER_BOT
                else -> null
            }

        private fun profiles(raw: JsonElement?): List<String>? =
            (raw as? JsonArray)?.map { (it as? JsonObject)?.get("name").text ?: return null }

        private val JsonElement?.text: String?
            get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

        private val JsonElement?.flag: Boolean?
            get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    }
}
