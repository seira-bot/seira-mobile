package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Which bots may use one entry of the Vault. */
sealed interface VaultBots {
    data object All : VaultBots

    /** The ids of these bots only. An empty list is no bot. */
    data class Only(val ids: List<String>) : VaultBots

    /** The computer sent a shape that this app does not know, so the page says nothing about it. */
    data object Unknown : VaultBots
}

data class VaultLogin(val site: String, val hasTwoFactorKey: Boolean, val bots: VaultBots)

data class VaultSecret(val name: String, val bots: VaultBots)

/**
 * The names in the computer's Vault, as `GET /api/vault` tells them to a phone. It reads only the fields below: an
 * older server that this phone is paired with directly answers with more, and those never leave the answer.
 */
data class VaultNames(
    val logins: List<VaultLogin>,
    val secrets: List<VaultSecret>,
    val onePassword: Boolean,
    val bitwarden: Boolean,
) {
    val isEmpty: Boolean get() = logins.isEmpty() && secrets.isEmpty()

    companion object {
        /**
         * Null when this app cannot read the answer. An entry that it cannot read is left out, but an answer with
         * only such entries is not an empty Vault.
         */
        fun of(answer: JsonObject): VaultNames? {
            val sentLogins = answer["logins"] as? JsonArray ?: return null
            val sentSecrets = answer["secrets"] as? JsonArray ?: return null
            val logins = sentLogins.mapNotNull { sent ->
                val fields = sent as? JsonObject ?: return@mapNotNull null
                val site = fields["site"].text() ?: return@mapNotNull null
                VaultLogin(site, fields["hasTotp"].isTrue(), fields["bots"].bots())
            }
            val secrets = sentSecrets.mapNotNull { sent ->
                val fields = sent as? JsonObject ?: return@mapNotNull null
                val name = fields["name"].text() ?: return@mapNotNull null
                VaultSecret(name, fields["bots"].bots())
            }
            val names = VaultNames(logins, secrets, answer["onePassword"].connected(), answer["bitwarden"].connected())
            return names.takeUnless { it.isEmpty && sentLogins.size + sentSecrets.size > 0 }
        }

        private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

        private fun JsonElement?.text(): String? = string()?.takeUnless { it.isBlank() }

        private fun JsonElement?.isTrue(): Boolean =
            (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

        private fun JsonElement?.connected(): Boolean = (this as? JsonObject)?.get("connected").isTrue()

        private fun JsonElement?.bots(): VaultBots {
            if (string() == "all") return VaultBots.All
            val sent = this as? JsonArray ?: return VaultBots.Unknown
            val ids = sent.mapNotNull { it.text() }
            return if (ids.size == sent.size) VaultBots.Only(ids) else VaultBots.Unknown
        }
    }
}

sealed interface VaultResult {
    data class Names(val names: VaultNames) : VaultResult

    /** This computer does not tell a phone, or tells it in a shape that this app does not know. */
    data object NotAvailable : VaultResult

    data object Failed : VaultResult
}
