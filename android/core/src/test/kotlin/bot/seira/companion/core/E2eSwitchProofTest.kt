package bot.seira.companion.core

import java.security.PrivateKey
import java.security.Signature
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.decodeFromJsonElement

internal fun ByteArray.base64Url(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(this)

internal fun E2eSwitchChallenge.signed(proof: PhoneWorkspaceSwitchProof, key: PrivateKey): PhoneWorkspaceSwitchProof {
    val signature = Signature.getInstance("SHA256withECDSAinP1363Format").run {
        initSign(key)
        update(message(proof))
        sign()
    }
    return proof.copy(signature = signature.base64Url())
}

/** The proof of a finished switch. The Swift twin is `E2eSwitchProofTests.swift`. */
class E2eSwitchProofTest {
    private val vectors = CompanionJson.parseToJsonElement(fixtureText("e2e-switch-proof"))
    private val published = vectors.cases("cases").map {
        it.hex("message") to CompanionJson.decodeFromJsonElement<PhoneWorkspaceSwitchProofAnswer>(it.child("answer")).proof
    }
    private val hash = E2eVectors.root.child("V2").hex("handshakeHash")
    private val key = E2eVectors.transportPrivate
    private var clock = 5_000L

    private fun challenge(
        pin: ByteArray = E2eVectors.transportPublic,
        handshakeHash: ByteArray = hash,
        deviceId: String = vectors.text("deviceId"),
        nonce: ByteArray = checkNotNull(PhoneSecretCrypto.canonicalBase64Url(vectors.text("nonce"))),
    ) = E2eSwitchChallenge(pin, handshakeHash, deviceId, { clock }, nonce)

    @Test
    fun theAnswersOfTheComputerAreRead() {
        assertEquals(2, published.size)
        for ((message, proof) in published) {
            val challenge = challenge()
            assertEquals(vectors.text("nonce"), challenge.nonce)
            assertContentEquals(message, challenge.message(proof))
            assertEquals(
                WorkspaceSwitchCompletion(proof.operationId, proof.workspaceId, proof.environmentId, true),
                challenge.verify(proof),
            )
        }
    }

    @Test
    fun aProofForAnythingElseIsRefused() {
        val proof = published.first().second
        val changed = mapOf(
            "operation" to proof.copy(operationId = "0".repeat(32)),
            "old workspace" to proof.copy(fromWorkspaceId = "other"),
            "old environment" to proof.copy(fromEnvironmentId = null),
            "workspace" to proof.copy(workspaceId = "other"),
            "environment" to proof.copy(environmentId = "11111111-2222-4333-8444-555555555555"),
            "issue time" to proof.copy(issuedAt = proof.issuedAt + 1),
            "expiry time" to proof.copy(expiresAt = proof.expiresAt - 1),
            "version" to proof.copy(v = 2),
        )
        for ((name, other) in changed) assertNull(challenge().verify(other), name)

        assertNull(challenge(handshakeHash = ByteArray(32)).verify(proof), "another session")
        assertNull(challenge(nonce = ByteArray(32)).verify(proof), "a replay for another request")
        assertNull(challenge(deviceId = "another-phone").verify(proof), "another phone")
        assertNull(challenge(pin = P256.generate().publicKey).verify(proof), "another pin")
        assertNotNull(challenge().verify(proof))
    }

    @Test
    fun aSignatureOfAnotherKeyIsRefused() {
        // Only the signer differs here: the message names the pinned key.
        val challenge = challenge()
        val proof = published.first().second
        assertNull(challenge.verify(challenge.signed(proof, P256.generate().privateKey)))
        assertNotNull(challenge.verify(challenge.signed(proof, key)))
    }

    @Test
    fun aSignatureInAnotherFormIsRefused() {
        val proof = published.first().second
        val raw = checkNotNull(PhoneSecretCrypto.canonicalBase64Url(proof.signature))
        val last = proof.signature.last()
        assertEquals('g', last)
        val forms = listOf(
            "", "short", raw.copyOf(63).base64Url(), raw.copyOf(65).base64Url(), ByteArray(64).base64Url(),
            proof.signature + "==", proof.signature.dropLast(1) + 'h',
        )
        for (form in forms) assertNull(challenge().verify(proof.copy(signature = form)), form)
    }

    @Test
    fun aProofExpiresWhenItsLifetimePassedSinceTheQuestion() {
        val proof = published.first().second
        val asked = challenge()
        clock += proof.expiresAt - proof.issuedAt - 1
        assertNotNull(asked.verify(proof))
        clock += 1
        assertNull(asked.verify(proof))

        val beforeTheClockMovedBack = challenge()
        clock -= 1
        assertNull(beforeTheClockMovedBack.verify(proof))
    }

    @Test
    fun aSignedProofWithTimesOrIdsOutsideTheContractIsRefused() {
        val challenge = challenge()
        val proof = published.first().second
        val at = proof.issuedAt
        val bad = mapOf(
            "too long a life" to proof.copy(expiresAt = at + 120_001),
            "no life" to proof.copy(expiresAt = at),
            "expired before it was made" to proof.copy(expiresAt = at - 1),
            "times before the epoch" to proof.copy(issuedAt = -2_000, expiresAt = -1_000),
            "an issue time before the epoch" to proof.copy(issuedAt = Long.MIN_VALUE, expiresAt = 1_000),
            "no operation" to proof.copy(operationId = ""),
            "no old workspace" to proof.copy(fromWorkspaceId = ""),
            "no workspace" to proof.copy(workspaceId = ""),
            "no environment" to proof.copy(environmentId = ""),
            "a long operation" to proof.copy(operationId = "a".repeat(129)),
            "a long old environment" to proof.copy(fromEnvironmentId = "a".repeat(129)),
        )
        for ((name, other) in bad) assertNull(challenge.verify(challenge.signed(other, key)), name)
        assertNotNull(challenge.verify(challenge.signed(proof.copy(operationId = "a".repeat(128)), key)))
    }

    @Test
    fun everyQuestionHasItsOwnNonce() {
        val nonces = List(2) { E2eSwitchChallenge(E2eVectors.transportPublic, hash, "phone", { clock }).nonce }
        assertNotEquals(nonces[0], nonces[1])
        assertEquals(32, PhoneSecretCrypto.canonicalBase64Url(nonces[0])?.size)
    }
}
