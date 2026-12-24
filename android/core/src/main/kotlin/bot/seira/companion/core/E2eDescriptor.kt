package bot.seira.companion.core

import java.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * The `e2e` pairing descriptor, version 1, from the pairing QR or from the computer's endpoint list. The whole
 * descriptor is checked. Only the transport key can become a pin: a descriptor grants no trust to the relays that it
 * names.
 */
sealed interface E2eDescriptor {
    /** [transportPublicKey] is the canonical base64url of the uncompressed P-256 point. */
    data class Valid(val transportPublicKey: String, val relayRoute: E2eRelayRoute? = null) : E2eDescriptor

    /** A newer version of the protocol. It never means plain pairing. */
    data object UpdateApp : E2eDescriptor

    data object Malformed : E2eDescriptor

    companion object {
        private const val VERSION = 1.0
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0
        private const val MAX_ENCODED_CHARACTERS = 1_024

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
            // JSON has one number type: 1.0 is the integer 1, as in the reference parser.
            val version = (fields["v"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return Malformed
            if (version % 1.0 != 0.0 || version !in VERSION..MAX_SAFE_INTEGER) return Malformed
            if (version > VERSION) return UpdateApp
            val key = fields["k"].text() ?: return Malformed
            if (PhoneSecretCrypto.canonicalBase64Url(key)?.let(E2eKeys::isPublicKey) != true) return Malformed
            if ("routes" in fields && fields["routes"].text() !in setOf("any", "local")) return Malformed
            if ("h" !in fields && "r" !in fields) return Valid(key)
            val route = relayRoute(fields)?.takeIf { it.isValid } ?: return Malformed
            return Valid(key, route)
        }

        internal fun write(transportPublicKey: String, relayRoute: E2eRelayRoute?): JsonObject = buildJsonObject {
            put("v", 1)
            put("k", transportPublicKey)
            if (relayRoute == null) return@buildJsonObject
            put("h", relayRoute.hostId)
            put("r", JsonArray(relayRoute.relays.map { JsonPrimitive(it) }))
            if (relayRoute.localOnly) put("routes", "local")
        }

        private fun relayRoute(fields: JsonObject): E2eRelayRoute? {
            val hostId = fields["h"].text() ?: return null
            val relays = (fields["r"] as? JsonArray)?.map { it.text() ?: return null } ?: return null
            return E2eRelayRoute(hostId, relays, localOnly = fields["routes"].text() == "local")
        }

        private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/**
 * Whether the computer announced another transport key than the pinned one. An answer without a readable key says
 * nothing about the pin and leaves it as it is.
 */
fun Connection.refusesTransportKey(announced: String?): Boolean =
    transportPublicKey != null && announced != null && transportPublicKey != announced

/** The computer is not the one that the pairing or its QR names. */
class ComputerNotVerifiedException : IOException(MESSAGE) {
    companion object {
        const val MESSAGE = "Couldn't verify your computer. Pair again from your computer's Settings."
    }
}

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
internal fun Connection.settlingTransportPin(saved: Connection?): Connection = copy(
    transportPublicKey = if (pairedWithServer) null else transportPublicKey ?: saved?.transportPublicKey,
    transportPinSettled = true,
)

/** Security invariant: a copy made before [saved] was stored must not change its pin or permit first use again. */
internal fun Connection.keepingTransportPin(saved: Connection?): Connection = copy(
    transportPublicKey = saved?.transportPublicKey ?: transportPublicKey,
    transportPinSettled = saved?.transportPinSettled ?: transportPinSettled,
)
