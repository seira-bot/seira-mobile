package bot.seira.companion.core

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The route, bound into the handshake: a message made for one route fails on the other. */
enum class E2eRoute(internal val prologueByte: Byte) {
    RELAY(0x01),
    DIRECT(0x02),
}

/**
 * The phone's side of `Noise_NKpsk0_P256_AESGCM_SHA256`, for one connection attempt.
 *
 * Send [message1] as one binary message, then give the computer's answer to [finish]. Every
 * [E2eException] from [finish] is a hard stop: the computer is not verified. Do not retry by
 * itself, use another key, or fall back to a plain route.
 *
 * It proves only that the other side holds the private half of the given transport key and the
 * psk. The caller owns the pin; nothing here reads, stores or changes it.
 */
class E2ePhoneHandshake internal constructor(
    transportPublicKey: ByteArray,
    psk: ByteArray,
    route: E2eRoute,
    payload1: ByteArray,
    private val conn: String,
    ephemeral: E2eKeyPair,
) {
    private class Pending(val state: NoiseSymmetricState, val ephemeral: E2eKeyPair)

    private var pending: Pending?

    val message1: ByteArray

    private constructor(transportPublicKey: ByteArray, psk: ByteArray, route: E2eRoute, app: String, conn: String) :
        this(transportPublicKey, psk, route, encodePayload1(conn, app), conn, P256.generate())

    /**
     * [transportPublicKey] is the pinned key and [psk] comes from [E2eKeys.psk]. [app] is a
     * platform and version label of at most [MAX_APP_CHARACTERS] characters.
     */
    constructor(transportPublicKey: ByteArray, psk: ByteArray, route: E2eRoute, app: String) :
        this(transportPublicKey, psk, route, app, newConn())

    init {
        if (!E2eKeys.isPublicKey(transportPublicKey)) throw E2eException(E2eException.Reason.INVALID_PUBLIC_KEY)
        if (psk.size != NoiseSymmetricState.KEY_BYTES) throw E2eException(E2eException.Reason.INVALID_INPUT)
        if (payload1.size > MAX_PAYLOAD_BYTES) throw E2eException(E2eException.Reason.MESSAGE_SIZE)
        val state = NoiseSymmetricState(route, transportPublicKey)
        state.mixKeyAndHash(psk)
        state.mixHash(ephemeral.publicKey)
        state.mixKey(ephemeral.publicKey)
        state.mixKey(P256.dh(ephemeral.privateKey, transportPublicKey))
        message1 = ephemeral.publicKey + state.encryptAndHash(payload1)
        pending = Pending(state, ephemeral)
    }

    /** Works once, whatever the result. */
    @Synchronized
    fun finish(message2: ByteArray): E2eSession {
        val current = pending ?: throw E2eException(E2eException.Reason.CLOSED)
        pending = null
        val state = current.state
        if (message2.size !in MIN_MESSAGE_BYTES..MAX_MESSAGE_BYTES) {
            throw E2eException(E2eException.Reason.MESSAGE_SIZE)
        }
        val remoteEphemeral = message2.copyOf(P256.PUBLIC_KEY_BYTES)
        val shared = P256.dh(current.ephemeral.privateKey, remoteEphemeral)
        state.mixHash(remoteEphemeral)
        state.mixKey(remoteEphemeral)
        state.mixKey(shared)
        checkPayload2(state.decryptAndHash(message2.copyOfRange(P256.PUBLIC_KEY_BYTES, message2.size)))
        val (phoneToComputer, computerToPhone) = state.split()
        return E2eSession(NoiseCipherState(phoneToComputer), NoiseCipherState(computerToPhone), state.handshakeHash)
    }

    private fun checkPayload2(bytes: ByteArray) {
        val payload = try {
            Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
        val version = payload?.get("v") as? JsonPrimitive
        // kotlinx.serialization 1.9 keeps an unquoted word such as 1d as a literal, and toDouble() reads it as 1.
        if (version == null || version.isString || !JSON_NUMBER.matches(version.content) || version.content.toDouble() != 1.0) {
            throw E2eException(E2eException.Reason.PAYLOAD_VERSION)
        }
        val echo = (payload["conn"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (echo == null || !MessageDigest.isEqual(echo.toByteArray(Charsets.UTF_8), conn.toByteArray(Charsets.UTF_8))) {
            throw E2eException(E2eException.Reason.PAYLOAD_CONN)
        }
    }

    companion object {
        const val MAX_APP_CHARACTERS = 40
        internal const val MAX_PAYLOAD_BYTES = 512
        internal const val MIN_MESSAGE_BYTES = P256.PUBLIC_KEY_BYTES + NoiseCipherState.TAG_BYTES
        internal const val MAX_MESSAGE_BYTES = MIN_MESSAGE_BYTES + MAX_PAYLOAD_BYTES
        private const val CONN_BYTES = 16
        private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

        private fun newConn(): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(CONN_BYTES).also(SecureRandom()::nextBytes))

        private fun encodePayload1(conn: String, app: String): ByteArray {
            if (app.length > MAX_APP_CHARACTERS) throw E2eException(E2eException.Reason.INVALID_INPUT)
            return buildJsonObject {
                put("v", 1)
                put("conn", conn)
                put("app", app)
            }.toString().toByteArray(Charsets.UTF_8)
        }
    }
}

/**
 * The records of one verified connection. Each binary message after the handshake is exactly one.
 *
 * Send records in the order that [seal] returned them, and give received ones to [open] in the
 * order they came. After any failure, in either direction, the session stays closed.
 */
class E2eSession internal constructor(
    private val sending: NoiseCipherState,
    private val receiving: NoiseCipherState,
    handshakeHash: ByteArray,
) {
    private val hash = handshakeHash.copyOf()

    /** What binds a proof to this one connection. */
    val handshakeHash: ByteArray get() = hash.copyOf()

    @get:Synchronized
    var isOpen: Boolean = true
        private set

    @Synchronized
    fun seal(plaintext: ByteArray): ByteArray = orClose {
        if (plaintext.size > MAX_PLAINTEXT_BYTES) throw E2eException(E2eException.Reason.RECORD_SIZE)
        sending.encrypt(NO_DATA, plaintext)
    }

    @Synchronized
    fun open(record: ByteArray): ByteArray = orClose {
        if (record.size !in NoiseCipherState.TAG_BYTES..MAX_RECORD_BYTES) {
            throw E2eException(E2eException.Reason.RECORD_SIZE)
        }
        receiving.decrypt(NO_DATA, record)
    }

    @Synchronized
    fun close() {
        isOpen = false
        sending.wipe()
        receiving.wipe()
    }

    private inline fun orClose(operation: () -> ByteArray): ByteArray {
        if (!isOpen) throw E2eException(E2eException.Reason.CLOSED)
        var done = false
        try {
            return operation().also { done = true }
        } finally {
            if (!done) close()
        }
    }

    companion object {
        const val MAX_RECORD_BYTES = 65_535
        const val MAX_PLAINTEXT_BYTES = MAX_RECORD_BYTES - NoiseCipherState.TAG_BYTES
        private val NO_DATA = ByteArray(0)
    }
}

/** Noise rev 34, section 5.2, always with a key: in this pattern the psk comes before the first encryption. */
internal class NoiseSymmetricState(route: E2eRoute, responderStatic: ByteArray) {
    var chainingKey: ByteArray = PROTOCOL_NAME.toByteArray(Charsets.US_ASCII).copyOf(HASH_BYTES)
        private set
    var handshakeHash: ByteArray = chainingKey
        private set
    var key: ByteArray? = null
        private set
    private var cipher: NoiseCipherState? = null

    init {
        mixHash(prologue(route))
        mixHash(responderStatic)
    }

    fun mixHash(data: ByteArray) {
        handshakeHash = sha256(handshakeHash + data)
    }

    fun mixKey(input: ByteArray) {
        val (nextChainingKey, nextKey) = hkdf(input, 2)
        chainingKey = nextChainingKey
        useKey(nextKey)
    }

    fun mixKeyAndHash(input: ByteArray) {
        val (nextChainingKey, hashInput, nextKey) = hkdf(input, 3)
        chainingKey = nextChainingKey
        mixHash(hashInput)
        useKey(nextKey)
    }

    fun encryptAndHash(plaintext: ByteArray): ByteArray =
        checkNotNull(cipher).encrypt(handshakeHash, plaintext).also(::mixHash)

    fun decryptAndHash(ciphertext: ByteArray): ByteArray =
        checkNotNull(cipher).decrypt(handshakeHash, ciphertext).also { mixHash(ciphertext) }

    /** The phone-to-computer key, then the computer-to-phone key. */
    fun split(): List<ByteArray> = hkdf(ByteArray(0), 2)

    private fun useKey(next: ByteArray) {
        key = next
        cipher = NoiseCipherState(next)
    }

    private fun hkdf(input: ByteArray, outputs: Int): List<ByteArray> {
        val temporary = hmacSha256(chainingKey, input)
        return (1..outputs).runningFold(ByteArray(0)) { previous, index ->
            hmacSha256(temporary, previous + index.toByte())
        }.drop(1)
    }

    companion object {
        const val PROTOCOL_NAME = "Noise_NKpsk0_P256_AESGCM_SHA256"
        const val KEY_BYTES = 32
        private const val HASH_BYTES = 32

        fun prologue(route: E2eRoute): ByteArray =
            "seira-e2e/1".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x00, route.prologueByte)
    }
}

/** One direction's key and record number. [firstNonce] other than 0 is for tests of the limit. */
internal class NoiseCipherState(key: ByteArray, firstNonce: Long = 0) {
    private val key = key.copyOf()
    private var nonce = firstNonce

    fun encrypt(associatedData: ByteArray, plaintext: ByteArray): ByteArray =
        run(Cipher.ENCRYPT_MODE, associatedData, plaintext)

    fun decrypt(associatedData: ByteArray, ciphertext: ByteArray): ByteArray =
        run(Cipher.DECRYPT_MODE, associatedData, ciphertext)

    fun wipe() = key.fill(0)

    private fun run(mode: Int, associatedData: ByteArray, input: ByteArray): ByteArray {
        if (nonce >= NONCE_LIMIT) throw E2eException(E2eException.Reason.NONCE_EXHAUSTED)
        val output = try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonceBytes(nonce)))
                updateAAD(associatedData)
                doFinal(input)
            }
        } catch (error: GeneralSecurityException) {
            throw E2eException(E2eException.Reason.AUTHENTICATION_FAILED, error)
        }
        nonce += 1
        return output
    }

    companion object {
        const val TAG_BYTES = 16
        const val NONCE_LIMIT = 1L shl 32

        fun nonceBytes(nonce: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(nonce).array()
    }
}
