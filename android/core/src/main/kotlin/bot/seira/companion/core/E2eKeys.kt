package bot.seira.companion.core

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.EllipticCurve
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Every failure of the encrypted phone connection. The reason is for local use and never goes on the wire. */
class E2eException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason {
        INVALID_PUBLIC_KEY,
        /** A credential, psk, key id, host id or app label that this protocol cannot use. */
        INVALID_INPUT,
        MESSAGE_SIZE,
        RECORD_SIZE,
        /** The other side does not hold the expected keys, or the bytes changed, repeated or moved on the way. */
        AUTHENTICATION_FAILED,
        /** The computer's handshake payload is not version 1 of this protocol. */
        PAYLOAD_VERSION,
        /** The computer answered a different handshake. */
        PAYLOAD_CONN,
        /** This direction used all its record numbers. Close normally and connect again. */
        NONCE_EXHAUSTED,
        /** The handshake was already used, or the session ended. */
        CLOSED,
    }
}

/** The values that the phone derives from the computer's transport key and its own credential. */
object E2eKeys {
    const val KEY_ID_BYTES = 16
    const val HOST_ID_BYTES = 16
    private const val PSK_LABEL = "seira-e2e psk v1"
    private const val ADMISSION_LABEL = "seira-relay admission v1"

    /** Exactly one 65-byte uncompressed point on P-256, with both coordinates below the field prime. */
    fun isPublicKey(raw: ByteArray): Boolean = P256.decode(raw) != null

    fun keyId(transportPublicKey: ByteArray): ByteArray {
        if (!isPublicKey(transportPublicKey)) throw E2eException(E2eException.Reason.INVALID_PUBLIC_KEY)
        return sha256(transportPublicKey).copyOf(KEY_ID_BYTES)
    }

    /** [credential] is the device token, or the pairing token while the pairing window is open. */
    fun psk(credential: String, keyId: ByteArray): ByteArray = derive(credential, PSK_LABEL, keyId, KEY_ID_BYTES)

    /** What the phone shows the relay. It reveals nothing about the psk. */
    fun admission(credential: String, hostId: ByteArray): ByteArray =
        derive(credential, ADMISSION_LABEL, hostId, HOST_ID_BYTES)

    internal fun credentialHash(credential: String): ByteArray {
        // Security invariant: a missing credential must not become a key that anyone can compute.
        if (credential.isEmpty()) throw E2eException(E2eException.Reason.INVALID_INPUT)
        return sha256(credential.toByteArray(Charsets.UTF_8))
    }

    private fun derive(credential: String, label: String, id: ByteArray, idBytes: Int): ByteArray {
        if (id.size != idBytes) throw E2eException(E2eException.Reason.INVALID_INPUT)
        return hmacSha256(credentialHash(credential), label.toByteArray(Charsets.UTF_8) + id)
    }
}

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

internal fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(message)
    }

internal class E2eKeyPair(val privateKey: PrivateKey, val publicKey: ByteArray)

internal object P256 {
    const val PUBLIC_KEY_BYTES = 65
    private const val COORDINATE_BYTES = 32

    private val p = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val a = p - BigInteger.valueOf(3)
    private val b = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)

    val spec = ECParameterSpec(
        EllipticCurve(ECFieldFp(p), a, b),
        ECPoint(
            BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16),
            BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16),
        ),
        BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16),
        1,
    )

    /**
     * Security invariant: JCA providers differ in what they check, so the point is checked here.
     * The curve has cofactor 1 and this encoding has no form for infinity, so a point on the
     * curve is a valid public key.
     */
    fun decode(raw: ByteArray): ECPoint? {
        if (raw.size != PUBLIC_KEY_BYTES || raw[0] != 0x04.toByte()) return null
        val x = BigInteger(1, raw.copyOfRange(1, 1 + COORDINATE_BYTES))
        val y = BigInteger(1, raw.copyOfRange(1 + COORDINATE_BYTES, PUBLIC_KEY_BYTES))
        if (x >= p || y >= p) return null
        val right = (x * x * x + a * x + b).mod(p)
        return ECPoint(x, y).takeIf { (y * y).mod(p) == right }
    }

    fun generate(): E2eKeyPair {
        val pair = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec("secp256r1"))
            generateKeyPair()
        }
        val point = (pair.public as ECPublicKey).w
        return E2eKeyPair(pair.private, byteArrayOf(0x04) + coordinate(point.affineX) + coordinate(point.affineY))
    }

    /** The 32-byte X coordinate of the shared point. */
    fun dh(privateKey: PrivateKey, publicKey: ByteArray): ByteArray {
        val point = decode(publicKey) ?: throw E2eException(E2eException.Reason.INVALID_PUBLIC_KEY)
        val secret = try {
            KeyAgreement.getInstance("ECDH").run {
                init(privateKey)
                doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, spec)), true)
                generateSecret()
            }
        } catch (error: GeneralSecurityException) {
            throw E2eException(E2eException.Reason.INVALID_PUBLIC_KEY, error)
        }
        check(secret.size == COORDINATE_BYTES)
        return secret
    }

    private fun coordinate(value: BigInteger): ByteArray {
        val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(COORDINATE_BYTES - bytes.size) + bytes
    }
}
