package bot.seira.companion.core

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.ECPrivateKeySpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

private const val VECTORS = "e2e-vectors-v1"

/** `companion/src/e2e/vectors/v1.sha256` in seira-bot/seira. */
private const val VECTORS_SHA256 = "cb8e4458de4f19b5666f871cc7f880e870830f6f249dc55891b8b4b2790c75b1"

internal fun JsonElement.child(name: String): JsonElement = checkNotNull(jsonObject[name]) { "missing $name" }
internal fun JsonElement.text(name: String): String = child(name).jsonPrimitive.content
internal fun JsonElement.hex(name: String): ByteArray = text(name).hexToByteArray()
internal fun JsonElement.cases(name: String): JsonArray = child(name).jsonArray.also { assertTrue(it.isNotEmpty(), name) }

internal fun privateKey(scalar: ByteArray): PrivateKey =
    KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, scalar), P256.spec))

/** The published inputs, and both sides of the handshake with the published ephemeral keys. */
internal object E2eVectors {
    val root: JsonObject = CompanionJson.parseToJsonElement(fixtureText(VECTORS)).jsonObject
    val inputs = root.child("inputs")
    val v1 = root.child("V1")
    val v6 = root.child("V6")

    val transportPublic = v1.hex("transportPublic")
    val transportPrivate = privateKey(inputs.hex("transportPrivate"))
    val phoneEphemeral =
        E2eKeyPair(privateKey(inputs.hex("phoneEphemeralPrivate")), v1.hex("phoneEphemeralPublic"))
    val computerEphemeral =
        E2eKeyPair(privateKey(inputs.hex("computerEphemeralPrivate")), v1.hex("computerEphemeralPublic"))
    val conn = inputs.text("connB64u")

    fun psk(name: String): ByteArray {
        val token = when (name) {
            "device" -> inputs.text("deviceToken")
            "pairing" -> inputs.text("pairingToken")
            "other" -> inputs.text("otherDeviceToken")
            else -> fail("unknown psk $name")
        }
        return E2eKeys.psk(token, E2eKeys.keyId(transportPublic))
    }

    fun route(vector: JsonElement): E2eRoute {
        val byte = vector.child("transport").jsonPrimitive.int
        return E2eRoute.entries.singleOrNull { it.prologueByte.toInt() == byte } ?: fail("unknown transport $byte")
    }

    fun phone(vector: JsonElement): E2ePhoneHandshake = E2ePhoneHandshake(
        transportPublic, psk(vector.text("psk")), route(vector), vector.hex("payload1"), conn, phoneEphemeral,
    )

    fun computer(route: E2eRoute, vararg psks: String): E2eTestComputer =
        E2eTestComputer(transportPrivate, transportPublic, route, psks.map(::psk), computerEphemeral)

    fun session(name: String): JsonElement {
        assertEquals("V2", name, "unknown session")
        return root.child(name)
    }

    fun phoneSession(): E2eSession = session("V2").let { phone(it).finish(it.hex("message2")) }

    fun computerSession(): E2eSession = session("V2").let {
        assertNotNull(computer(route(it), it.text("psk")).accept(it.hex("message1"))).session
    }
}

/**
 * The responder, written from the wire spec for tests only. A null answer is the close with 4001.
 */
internal class E2eTestComputer(
    private val transportPrivate: PrivateKey,
    private val transportPublic: ByteArray,
    private val route: E2eRoute,
    private val psks: List<ByteArray>,
    private val ephemeral: E2eKeyPair = P256.generate(),
    private val payload2: (conn: String) -> String = { """{"v":1,"conn":"$it"}""" },
) {
    class Step(val name: String, val hash: ByteArray, val chainingKey: ByteArray, val key: ByteArray?)
    class Accepted(val message2: ByteArray, val session: E2eSession, val steps: List<Step>)

    fun accept(message1: ByteArray): Accepted? {
        if (message1.size !in 81..593) return null
        val remote = message1.copyOf(65)
        return psks.firstNotNullOfOrNull { psk ->
            try {
                answer(psk, remote, message1.copyOfRange(65, message1.size))
            } catch (_: E2eException) {
                null
            }
        }
    }

    private fun answer(psk: ByteArray, remote: ByteArray, sealed: ByteArray): Accepted? {
        val steps = mutableListOf<Step>()
        val state = NoiseSymmetricState(route, transportPublic)
        fun mark(name: String) {
            steps += Step(name, state.handshakeHash, state.chainingKey, state.key)
        }
        mark("s")
        state.mixKeyAndHash(psk)
        mark("msg1.psk")
        state.mixHash(remote)
        state.mixKey(remote)
        mark("msg1.e")
        state.mixKey(P256.dh(transportPrivate, remote))
        mark("msg1.es")
        val conn = connOf(state.decryptAndHash(sealed)) ?: return null
        mark("msg1.payload")
        state.mixHash(ephemeral.publicKey)
        state.mixKey(ephemeral.publicKey)
        mark("msg2.e")
        state.mixKey(P256.dh(ephemeral.privateKey, remote))
        mark("msg2.ee")
        val message2 = ephemeral.publicKey + state.encryptAndHash(payload2(conn).toByteArray())
        mark("msg2.payload")
        val (phoneToComputer, computerToPhone) = state.split()
        val session =
            E2eSession(NoiseCipherState(computerToPhone), NoiseCipherState(phoneToComputer), state.handshakeHash)
        return Accepted(message2, session, steps)
    }

    private fun connOf(payload1: ByteArray): String? {
        val payload = CompanionJson.parseToJsonElement(payload1.toString(Charsets.UTF_8)).jsonObject
        val app = payload["app"]?.jsonPrimitive
        if (payload["v"]?.jsonPrimitive?.content != "1" || (app != null && app.content.length > 40)) return null
        val conn = payload["conn"]?.jsonPrimitive?.content ?: return null
        return conn.takeIf { Base64.getUrlDecoder().decode(it).size == 16 }
    }
}

/**
 * Every case of the shared vectors that belongs to the handshake, the records and the derived keys.
 * [E2eYamuxTest] has the multiplexing cases. [everyGroupIsKnown] names the groups of the later parts, and fails when
 * a group appears that no part owns.
 */
class E2eVectorsTest {
    @Test
    fun theCopyIsThePublishedFile() {
        assertEquals(VECTORS_SHA256, sha256(fixtureBytes(VECTORS)).toHexString())
    }

    @Test
    fun everyGroupIsKnown() {
        val tested = setOf("V1", "V2", "V3", "V4", "V5", "V6", "V7", "V9")
        // The relay token passes only between the computer and the relay.
        val relay = setOf("V8")
        assertEquals(
            setOf("about", "version", "inputs") + tested + relay,
            E2eVectors.root.keys,
        )
        assertEquals(1, E2eVectors.root.child("version").jsonPrimitive.int)
        assertEquals(setOf("handshake", "records", "frames", "sessions"), E2eVectors.v6.jsonObject.keys)
        assertEquals(
            setOf(
                "transportPublic", "transportPublicB64u", "keyId", "hostIdB64u", "phoneEphemeralPublic",
                "computerEphemeralPublic", "credentials", "dh", "points",
            ),
            E2eVectors.v1.jsonObject.keys,
        )
    }

    @Test
    fun v9RelayMessagesOfThePhone() {
        val v9 = E2eVectors.root.child("V9")
        val route = E2eRelayRoute(base64Url(E2eVectors.inputs.hex("hostId")), listOf("relay1.seira.bot"))
        val hello = E2eRelay.hello(route, E2eVectors.inputs.text("deviceToken"))
        assertEquals(v9.cases("phone").single(), CompanionJson.parseToJsonElement(hello))
        val ready = v9.cases("relay").filter { E2eRelay.isReady(it.toString()) }
        assertEquals(listOf("ready"), ready.map { it.text("t") })
    }

    @Test
    fun v1DerivedKeys() {
        val v1 = E2eVectors.v1
        val hostId = E2eVectors.inputs.hex("hostId")
        val keyId = E2eKeys.keyId(E2eVectors.transportPublic)
        assertEquals(v1.text("keyId"), keyId.toHexString())
        assertEquals(v1.text("transportPublicB64u"), base64Url(E2eVectors.transportPublic))
        assertEquals(v1.text("hostIdB64u"), base64Url(hostId))
        v1.cases("credentials").forEach { case ->
            val name = case.text("name")
            val token = case.text("token")
            assertEquals(E2eVectors.inputs.text("${name}Token"), token, name)
            assertEquals(case.text("credHash"), E2eKeys.credentialHash(token).toHexString(), name)
            assertEquals(case.text("psk"), E2eKeys.psk(token, keyId).toHexString(), name)
            val admission = E2eKeys.admission(token, hostId)
            assertEquals(case.text("adm"), admission.toHexString(), name)
            assertEquals(case.text("admB64u"), base64Url(admission), name)
            assertEquals(case.text("admHash"), base64Url(sha256(admission)), name)
        }
    }

    @Test
    fun v1SharedSecrets() {
        val phone = E2eVectors.phoneEphemeral
        val computer = E2eVectors.computerEphemeral
        E2eVectors.v1.child("dh").jsonObject.keys.forEach { name ->
            val (phoneSide, computerSide) = when (name) {
                "es" -> P256.dh(phone.privateKey, E2eVectors.transportPublic) to
                    P256.dh(E2eVectors.transportPrivate, phone.publicKey)
                "ee" -> P256.dh(phone.privateKey, computer.publicKey) to
                    P256.dh(computer.privateKey, phone.publicKey)
                else -> fail("unknown shared secret $name")
            }
            val expected = E2eVectors.v1.child("dh").text(name)
            assertEquals(expected, phoneSide.toHexString(), name)
            assertEquals(expected, computerSide.toHexString(), name)
        }
    }

    @Test
    fun v1Points() {
        E2eVectors.v1.cases("points").forEach { case ->
            val name = case.text("name")
            val point = case.hex("hex")
            if (case.child("valid").jsonPrimitive.boolean) {
                assertTrue(E2eKeys.isPublicKey(point), name)
                E2eKeys.keyId(point)
                P256.dh(E2eVectors.phoneEphemeral.privateKey, point)
                return@forEach
            }
            assertFalse(E2eKeys.isPublicKey(point), name)
            listOf<() -> Any>(
                { E2eKeys.keyId(point) },
                { P256.dh(E2eVectors.phoneEphemeral.privateKey, point) },
                { E2ePhoneHandshake(point, ByteArray(32), E2eRoute.DIRECT, "vector/1") },
            ).forEach { use ->
                val error = assertFailsWith<E2eException>(name) { use() }
                assertEquals(E2eException.Reason.INVALID_PUBLIC_KEY, error.reason, name)
            }
        }
    }

    @Test
    fun v2AndV3Handshakes() {
        listOf("V2", "V3").forEach { name ->
            val vector = E2eVectors.root.child(name)
            val route = E2eVectors.route(vector)
            assertEquals(vector.text("prologue"), NoiseSymmetricState.prologue(route).toHexString(), name)

            val phone = E2eVectors.phone(vector)
            assertEquals(vector.text("message1"), phone.message1.toHexString(), name)
            val accepted = assertNotNull(E2eVectors.computer(route, vector.text("psk")).accept(phone.message1), name)
            assertEquals(vector.text("message2"), accepted.message2.toHexString(), name)
            checkTrace(name, vector.cases("trace"), accepted.steps)

            val session = phone.finish(vector.hex("message2"))
            assertTrue(session.isOpen, name)
            assertEquals(vector.text("handshakeHash"), session.handshakeHash.toHexString(), name)
            assertEquals(vector.text("handshakeHash"), accepted.session.handshakeHash.toHexString(), name)
            // The phone's keys are visible only through what they seal and open.
            val phoneToComputer = NoiseCipherState(vector.hex("kPc"))
            val computerToPhone = NoiseCipherState(vector.hex("kCp"))
            val none = ByteArray(0)
            assertContentEquals(phoneToComputer.encrypt(none, none), session.seal(none), name)
            assertContentEquals(none, session.open(computerToPhone.encrypt(none, none)), name)
        }
    }

    private fun checkTrace(name: String, expected: JsonArray, steps: List<E2eTestComputer.Step>) {
        val protocolName = NoiseSymmetricState.PROTOCOL_NAME.toByteArray().copyOf(32)
        val (before, after) = expected.partition { it.text("step") in setOf("init", "prologue") }
        assertEquals(listOf("init", "prologue"), before.map { it.text("step") }, name)
        val prologue = E2eVectors.root.child(name).hex("prologue")
        val hashes = listOf(protocolName, sha256(protocolName + prologue))
        before.zip(hashes).forEach { (step, hash) ->
            assertEquals(step.text("h"), hash.toHexString(), name)
            assertEquals(step.text("ck"), protocolName.toHexString(), name)
            assertEquals(JsonNull, step.child("k"), name)
        }
        assertEquals(after.map { it.text("step") }, steps.map { it.name }, name)
        after.zip(steps).forEach { (step, actual) ->
            val label = "$name ${actual.name}"
            assertEquals(step.text("h"), actual.hash.toHexString(), label)
            assertEquals(step.text("ck"), actual.chainingKey.toHexString(), label)
            assertEquals(step.child("k").takeIf { it != JsonNull }?.jsonPrimitive?.content, actual.key?.toHexString(), label)
        }
    }

    @Test
    fun v4Records() {
        val v4 = E2eVectors.root.child("V4")
        val vector = E2eVectors.session(v4.text("session"))
        assertEquals(vector.text("kPc"), v4.text("kPc"))
        assertEquals(vector.text("kCp"), v4.text("kCp"))
        val phone = E2eVectors.phoneSession()
        val computer = E2eVectors.computerSession()
        v4.cases("records").forEach { case ->
            val n = case.child("n").jsonPrimitive.long
            val label = "${case.text("direction")} $n"
            val (sender, receiver) = when (case.text("direction")) {
                "pc" -> phone to computer
                "cp" -> computer to phone
                else -> fail("unknown direction $label")
            }
            assertEquals(case.text("nonce"), NoiseCipherState.nonceBytes(n).toHexString(), label)
            assertEquals(case.text("record"), sender.seal(case.hex("frame")).toHexString(), label)
            assertEquals(case.text("frame"), receiver.open(case.hex("record")).toHexString(), label)
        }
    }

    @Test
    fun v6HandshakesThatMustFail() {
        E2eVectors.v6.cases("handshake").forEach { case ->
            val name = case.text("name")
            when (case.text("side")) {
                "computer" -> {
                    assertEquals("close_4001", case.text("expect"), name)
                    val candidates = case.cases("candidates").map { it.jsonPrimitive.content }.toTypedArray()
                    assertNull(E2eVectors.computer(E2eVectors.route(case), *candidates).accept(case.hex("message1")), name)
                }
                "phone" -> {
                    assertEquals("hard_stop", case.text("expect"), name)
                    val vector = E2eVectors.session(case.text("session"))
                    assertEquals(E2eVectors.route(vector), E2eVectors.route(case), name)
                    val phone = E2eVectors.phone(vector)
                    val error = assertFailsWith<E2eException>(name) { phone.finish(case.hex("message2")) }
                    assertEquals(phoneReason(name), error.reason, name)
                    val again = assertFailsWith<E2eException>(name) { phone.finish(vector.hex("message2")) }
                    assertEquals(E2eException.Reason.CLOSED, again.reason, "$name: the good answer comes too late")
                }
                else -> fail("unknown side in $name")
            }
        }
    }

    private fun phoneReason(name: String): E2eException.Reason = when (name) {
        "message2_other_key", "message2_ciphertext_bit", "message2_tag_bit" -> E2eException.Reason.AUTHENTICATION_FAILED
        "message2_key_bit" -> E2eException.Reason.INVALID_PUBLIC_KEY
        "payload2_wrong_conn" -> E2eException.Reason.PAYLOAD_CONN
        "payload2_v2" -> E2eException.Reason.PAYLOAD_VERSION
        else -> fail("unknown case $name")
    }

    @Test
    fun v6RecordsThatMustFail() {
        E2eVectors.v6.cases("records").forEach { case ->
            val name = case.text("name")
            E2eVectors.session(case.text("session"))
            val receiver = when (case.text("receiver")) {
                "computer" -> E2eVectors.computerSession()
                "phone" -> E2eVectors.phoneSession()
                else -> fail("unknown receiver in $name")
            }
            val records = case.cases("records").map { it.jsonPrimitive.content.hexToByteArray() }
            val failsAt = case.child("failsAt").jsonPrimitive.int
            records.take(failsAt).forEach { receiver.open(it) }
            val error = assertFailsWith<E2eException>(name) { receiver.open(records[failsAt]) }
            val expected =
                if (name == "empty") E2eException.Reason.RECORD_SIZE else E2eException.Reason.AUTHENTICATION_FAILED
            assertEquals(expected, error.reason, name)
            assertFalse(receiver.isOpen, name)
            records.drop(failsAt).forEach { record ->
                val later = assertFailsWith<E2eException>(name) { receiver.open(record) }
                assertEquals(E2eException.Reason.CLOSED, later.reason, name)
            }
        }
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
