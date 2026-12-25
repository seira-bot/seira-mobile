package bot.seira.companion.core

import java.io.IOException
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Where a relay can find the computer, as the `e2e` descriptor names it.
 *
 * Security invariant: this is only a hint. It grants no trust to a relay and never changes the pin.
 */
@Serializable
data class E2eRelayRoute(
    /** Canonical base64url of the id that the relay knows the computer by. */
    val hostId: String,
    /** The relays, in the order to try them. */
    val relays: List<String>,
    /** The computer allows this phone on direct routes only, so no relay may be dialed. */
    val localOnly: Boolean = false,
) {
    internal val hostIdBytes: ByteArray?
        get() = PhoneSecretCrypto.canonicalBase64Url(hostId)?.takeIf { it.size == E2eKeys.HOST_ID_BYTES }

    /** Checked on each use too, because a saved pairing is read back without the descriptor's checks. */
    internal val isValid: Boolean
        get() = hostIdBytes != null && relays.size in 1..MAX_RELAYS && relays.all(RELAY_HOST::matches)
}

private const val MAX_RELAYS = 4
private val RELAY_HOST = Regex("relay[1-9][0-9]?\\.seira\\.bot")

/**
 * No session through a relay. It never means that this phone was removed: whatever the relay says outside the
 * encryption can be false.
 */
class RelayException(
    val reason: Reason,
    /** The shortest wait before the next attempt, when the relay asked for one. */
    val retryInMillis: Long? = null,
    cause: Throwable? = null,
    internal val closeCode: Int? = null,
) : IOException(reason.message, cause) {
    enum class Reason(internal val message: String) {
        /** No relay knows the computer, or none admits this phone. The relay does not say which. */
        COMPUTER_OFFLINE("Your computer is asleep or offline."),

        /** The relay answered, but the computer behind it did not prove itself. */
        UNCONFIRMED("Couldn't reach your computer through Seira Relay. Trying again…"),
        BUSY("Seira Relay is busy. Trying again…"),
        UNREACHABLE("Can't reach Seira Relay right now. Trying again…"),
    }
}

/** What passes between the phone and a relay outside the encryption. */
internal object E2eRelay {
    const val PATH = "/v1/phone"
    const val SUBPROTOCOL = "seira-relay.v1"
    const val CLOSE_MALFORMED = 4400
    const val CLOSE_NOT_CONNECTED = 4404
    const val CLOSE_NO_DATA_SOCKET = 4408
    const val CLOSE_LIMITED = 4429
    const val CLOSE_RESTARTING = 4503
    private const val MAX_TEXT_CHARACTERS = 1_024
    private const val LIMITED_WAIT_MILLIS = 30_000L
    private const val RESTARTING_WAIT_MILLIS = 5_000L

    /** Security invariant: the relay learns the host id and the admission value, never the credential or its psk. */
    fun hello(route: E2eRelayRoute, credential: String): String {
        val hostId = requireNotNull(route.hostIdBytes)
        return buildJsonObject {
            put("t", "phone")
            put("v", 1)
            put("hid", route.hostId)
            put("adm", Base64.getUrlEncoder().withoutPadding().encodeToString(E2eKeys.admission(credential, hostId)))
        }.toString()
    }

    fun isReady(text: String): Boolean =
        (objectOf(text)?.get("t") as? JsonPrimitive)?.takeIf { it.isString }?.content == "ready"

    fun closed(code: Int, reason: String): RelayException {
        val cause = IOException("The relay closed the connection ($code)")
        return when (code) {
            CLOSE_NOT_CONNECTED -> RelayException(RelayException.Reason.COMPUTER_OFFLINE, null, cause, code)
            CLOSE_LIMITED -> RelayException(RelayException.Reason.BUSY, LIMITED_WAIT_MILLIS, cause, code)
            CLOSE_RESTARTING -> RelayException(RelayException.Reason.BUSY, restartWait(reason), cause, code)
            CLOSE_MALFORMED -> RelayException(RelayException.Reason.UNREACHABLE, null, cause, code)
            else -> RelayException(RelayException.Reason.UNCONFIRMED, null, cause, code)
        }
    }

    private fun restartWait(reason: String): Long =
        (objectOf(reason)?.get("retryInMs") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            ?.takeIf { it >= 0 } ?: RESTARTING_WAIT_MILLIS

    private fun objectOf(text: String): JsonObject? {
        if (text.length > MAX_TEXT_CHARACTERS) return null
        return runCatching { CompanionJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
    }
}
