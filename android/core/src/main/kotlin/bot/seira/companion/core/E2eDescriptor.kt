package bot.seira.companion.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The `e2e` pairing descriptor, version 1, from the pairing QR or from the computer's endpoint list. The whole
 * descriptor is checked, but only the transport key is read: a descriptor grants no trust to the relays that it names.
 */
sealed interface E2eDescriptor {
    /** [transportPublicKey] is the canonical base64url of the uncompressed P-256 point. */
    data class Valid(val transportPublicKey: String) : E2eDescriptor

    /** A newer version of the protocol. It never means plain pairing. */
    data object UpdateApp : E2eDescriptor

    data object Malformed : E2eDescriptor

    companion object {
        private const val VERSION = 1L
        private const val MAX_ENCODED_CHARACTERS = 1_024
        private const val MAX_RELAYS = 4
        private val RELAY_HOST = Regex("relay[1-9][0-9]?\\.seira\\.bot")

        /** The base64url text of the QR parameter. */
        fun parse(encoded: String): E2eDescriptor {
            if (encoded.length > MAX_ENCODED_CHARACTERS) return Malformed
            val bytes = PhoneSecretCrypto.canonicalBase64Url(encoded) ?: return Malformed
            val value = runCatching {
                CompanionJson.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
            }.getOrNull() ?: return Malformed
            return read(value)
        }

        /** The object of a JSON answer. */
        fun read(value: JsonElement): E2eDescriptor {
            val fields = value as? JsonObject ?: return Malformed
            val version = (fields["v"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return Malformed
            if (version < VERSION) return Malformed
            if (version > VERSION) return UpdateApp
            val key = fields["k"].text() ?: return Malformed
            if (PhoneSecretCrypto.canonicalBase64Url(key)?.let(E2eKeys::isPublicKey) != true) return Malformed
            if (!relaysAreValid(fields)) return Malformed
            if ("routes" in fields && fields["routes"].text() !in setOf("any", "local")) return Malformed
            return Valid(key)
        }

        private fun relaysAreValid(fields: JsonObject): Boolean {
            if ("h" !in fields && "r" !in fields) return true
            val host = fields["h"].text()?.let(PhoneSecretCrypto::canonicalBase64Url)
            val relays = fields["r"] as? JsonArray
            return host?.size == E2eKeys.HOST_ID_BYTES && relays != null && relays.size in 1..MAX_RELAYS &&
                relays.all { relay -> relay.text()?.let(RELAY_HOST::matches) == true }
        }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/**
 * Whether the computer announced another transport key than the pinned one. An answer without a readable key says
 * nothing about the pin and leaves it as it is.
 */
fun Connection.refusesTransportKey(metadata: CompanionConnectionMetadata): Boolean =
    transportPublicKey != null && metadata.transportPublicKey != null &&
        transportPublicKey != metadata.transportPublicKey

/**
 * Security invariant: trust on first use is only for a pairing saved before pairings recorded where their pin comes
 * from. A pinned key is never replaced here.
 */
internal fun Connection.transportKeyAfterFirstUse(metadata: CompanionConnectionMetadata): String? =
    if (transportPublicKey != null || transportPinSettled == true || pairedWithServer) {
        transportPublicKey
    } else {
        metadata.transportPublicKey
    }

/**
 * Close trust on first use for a new pairing: its pin is the key of its own QR, or the pin of the pairing it replaces
 * ([saved]), or none. A pairing by code or with an older computer stays without a pin until a QR brings one.
 */
fun Connection.settlingTransportPin(saved: Connection?): Connection = copy(
    transportPublicKey = if (pairedWithServer) null else transportPublicKey ?: saved?.transportPublicKey,
    transportPinSettled = true,
)

/** Security invariant: a copy made before [saved] was stored must not change its pin or permit first use again. */
internal fun Connection.keepingTransportPin(saved: Connection?): Connection = copy(
    transportPublicKey = saved?.transportPublicKey ?: transportPublicKey,
    transportPinSettled = saved?.transportPinSettled ?: transportPinSettled,
)
