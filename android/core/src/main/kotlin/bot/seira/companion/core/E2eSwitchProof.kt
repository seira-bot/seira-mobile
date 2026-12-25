package bot.seira.companion.core

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.Serializable
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner

/** `PhoneWorkspaceSwitchProof` of the phone protocol, as it came. It proves nothing before [E2eSwitchChallenge.verify]. */
@Serializable
internal data class PhoneWorkspaceSwitchProof(
    val v: Int,
    val operationId: String,
    val fromWorkspaceId: String,
    val fromEnvironmentId: String? = null,
    val workspaceId: String,
    val environmentId: String,
    /** Milliseconds since the epoch, by the clock of the computer. */
    val issuedAt: Long,
    val expiresAt: Long,
    val signature: String,
)

@Serializable
internal data class PhoneWorkspaceSwitchProofAnswer(val proof: PhoneWorkspaceSwitchProof)

/**
 * One question to the paired computer inside one encrypted session: did the switch finish? Make a new one for each
 * request, just before it leaves.
 *
 * [transportPublicKey] is the pinned key, [handshakeHash] belongs to the session that carries the request, and
 * [deviceId] is the id that this phone got when it paired. Nothing here reads, stores or changes a pin.
 */
internal class E2eSwitchChallenge(
    private val transportPublicKey: ByteArray,
    private val handshakeHash: ByteArray,
    private val deviceId: String,
    private val now: () -> Long,
    private val nonceBytes: ByteArray = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes),
) {
    private val askedAt = now()

    val nonce: String get() = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes)

    /**
     * What the computer signed, or null when the proof is not valid. The ids come from the signed bytes and can name
     * another switch than the one that was asked about: [WorkspaceSwitchGuard] compares them with the pending switch.
     */
    fun verify(proof: PhoneWorkspaceSwitchProof): WorkspaceSwitchCompletion? {
        if (proof.v != VERSION || !hasValidIds(proof) || !isFresh(proof)) return null
        val signature = PhoneSecretCrypto.canonicalBase64Url(proof.signature)
        if (signature == null || signature.size != SIGNATURE_BYTES || !isSigned(message(proof), signature)) return null
        return WorkspaceSwitchCompletion(
            operationId = proof.operationId,
            workspaceId = proof.workspaceId,
            environmentId = proof.environmentId,
            authenticatedByPairing = true,
        )
    }

    private fun hasValidIds(proof: PhoneWorkspaceSwitchProof): Boolean =
        listOf(proof.operationId, proof.fromWorkspaceId, proof.workspaceId, proof.environmentId)
            .all { it.length in 1..MAX_ID_CHARACTERS } &&
            proof.fromEnvironmentId.orEmpty().length <= MAX_ID_CHARACTERS

    /**
     * The clocks of the phone and the computer can differ, so their times are not compared. The proof is younger than
     * the question, because it signs the nonce: it has expired at the latest when its lifetime passed since the question.
     */
    private fun isFresh(proof: PhoneWorkspaceSwitchProof): Boolean {
        if (proof.issuedAt < 0 || proof.expiresAt < 0) return false
        val lifetime = proof.expiresAt - proof.issuedAt
        return lifetime <= MAX_LIFETIME_MILLIS && now() - askedAt in 0 until lifetime
    }

    /** The bytes that the computer signs: `phoneWorkspaceSwitchProofMessage` of the phone protocol. */
    fun message(proof: PhoneWorkspaceSwitchProof): ByteArray = ByteArrayOutputStream().apply {
        fun string(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            write(bytes.size shr 8)
            write(bytes.size)
            write(bytes, 0, bytes.size)
        }
        fun raw(bytes: ByteArray) = write(bytes, 0, bytes.size)
        fun time(value: Long) = raw(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array())
        raw(LABEL.toByteArray(Charsets.UTF_8))
        write(0)
        raw(E2eKeys.keyId(transportPublicKey))
        raw(handshakeHash)
        string(deviceId)
        string(proof.operationId)
        string(proof.fromWorkspaceId)
        string(proof.fromEnvironmentId.orEmpty())
        string(proof.workspaceId)
        string(proof.environmentId)
        raw(nonceBytes)
        time(proof.issuedAt)
        time(proof.expiresAt)
    }.toByteArray()

    /** [signature] is r ‖ s. JCA has no name for that form that every supported Android version knows. */
    private fun isSigned(message: ByteArray, signature: ByteArray): Boolean {
        val curve = SECNamedCurves.getByName("secp256r1")
        val key = ECPublicKeyParameters(
            curve.curve.decodePoint(transportPublicKey),
            ECDomainParameters(curve.curve, curve.g, curve.n, curve.h),
        )
        return ECDSASigner().run {
            init(false, key)
            verifySignature(
                sha256(message),
                BigInteger(1, signature.copyOfRange(0, SIGNATURE_BYTES / 2)),
                BigInteger(1, signature.copyOfRange(SIGNATURE_BYTES / 2, SIGNATURE_BYTES)),
            )
        }
    }

    companion object {
        const val NONCE_BYTES = 32
        private const val LABEL = "seira-switch-proof v1"
        private const val VERSION = 1
        private const val SIGNATURE_BYTES = 64
        private const val MAX_ID_CHARACTERS = 128
        private const val MAX_LIFETIME_MILLIS = 2 * 60_000L
    }
}
