package bot.seira.companion.core

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class E2eNoiseTest {
    private val transport = P256.generate()
    private val psk = E2eKeys.psk("seira_test", E2eKeys.keyId(transport.publicKey))

    private fun phone(route: E2eRoute = E2eRoute.DIRECT, key: ByteArray = transport.publicKey) =
        E2ePhoneHandshake(key, psk, route, "test/1")

    private fun computer(
        route: E2eRoute = E2eRoute.DIRECT,
        payload2: (String) -> String = { """{"v":1,"conn":"$it"}""" },
    ) = E2eTestComputer(transport.privateKey, transport.publicKey, route, listOf(psk), payload2 = payload2)

    private fun sessions(): Pair<E2eSession, E2eSession> {
        val phone = phone()
        val accepted = assertNotNull(computer().accept(phone.message1))
        return phone.finish(accepted.message2) to accepted.session
    }

    private fun assertRefused(reason: E2eException.Reason, label: String? = null, block: () -> Unit) {
        assertEquals(reason, assertFailsWith<E2eException>(label) { block() }.reason, label)
    }

    private fun assertDead(session: E2eSession, peer: E2eSession, label: String? = null) {
        assertFalse(session.isOpen, label)
        val good = peer.seal(ByteArray(1))
        assertRefused(E2eException.Reason.CLOSED, label) { session.open(good) }
        assertRefused(E2eException.Reason.CLOSED, label) { session.seal(ByteArray(1)) }
    }

    private fun ByteArray.flipped(index: Int): ByteArray =
        copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

    @Test
    fun aFreshHandshakeCarriesRecordsBothWaysOnEachRoute() {
        E2eRoute.entries.forEach { route ->
            val phone = phone(route)
            val accepted = assertNotNull(computer(route).accept(phone.message1), route.name)
            val session = phone.finish(accepted.message2)
            assertContentEquals(accepted.session.handshakeHash, session.handshakeHash)
            repeat(3) { index ->
                val text = "record $index".toByteArray()
                assertContentEquals(text, accepted.session.open(session.seal(text)))
                assertContentEquals(text, session.open(accepted.session.seal(text)))
            }
        }
        assertNull(computer(E2eRoute.RELAY).accept(phone(E2eRoute.DIRECT).message1), "the route is part of the handshake")
    }

    @Test
    fun eachHandshakeHasItsOwnKeyAndConnection() {
        val first = phone()
        val second = phone()
        assertFalse(first.message1.copyOf(65).contentEquals(second.message1.copyOf(65)))
        assertTrue(E2eKeys.isPublicKey(first.message1.copyOf(65)))
        val answer = assertNotNull(computer().accept(second.message1)).message2
        assertRefused(E2eException.Reason.AUTHENTICATION_FAILED) { first.finish(answer) }

        val conns = mutableListOf<String>()
        repeat(2) { computer { conn -> conns.add(conn).toString() }.accept(phone().message1) }
        assertEquals(listOf(22, 22), conns.map(String::length))
        assertEquals(2, conns.toSet().size, "each attempt has its own random conn")
    }

    @Test
    fun aHandshakeFinishesOnce() {
        val phone = phone()
        val answer = assertNotNull(computer().accept(phone.message1)).message2
        phone.finish(answer)
        assertRefused(E2eException.Reason.CLOSED) { phone.finish(answer) }
    }

    @Test
    fun aComputerWithoutThePinnedKeyIsRefused() {
        val phone = phone(key = P256.generate().publicKey)
        assertNull(computer().accept(phone.message1))
    }

    @Test
    fun refusesPointsThatAreNotOneUncompressedPointOnTheCurve() {
        val good = transport.publicKey
        val prime = "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff".hexToByteArray()
        val bad = mapOf(
            "empty" to ByteArray(0),
            "infinity" to ByteArray(1),
            "infinity padded to 65 bytes" to ByteArray(65),
            "one byte short" to good.copyOf(64),
            "one byte long" to good.copyOf(66),
            "wrong prefix" to good.copyOf().also { it[0] = 0x05 },
            "off the curve" to good.flipped(64),
            "x is the prime" to byteArrayOf(0x04) + prime + good.copyOfRange(33, 65),
            "y is the prime" to good.copyOf(33) + prime,
            "all ones" to byteArrayOf(0x04) + ByteArray(64) { -1 },
        )
        bad.forEach { (name, point) ->
            assertFalse(E2eKeys.isPublicKey(point), name)
            assertRefused(E2eException.Reason.INVALID_PUBLIC_KEY, name) { phone(key = point) }
            if (point.size == 65) {
                val phone = phone()
                val answer = assertNotNull(computer().accept(phone.message1)).message2
                assertRefused(E2eException.Reason.INVALID_PUBLIC_KEY, name) {
                    phone.finish(point + answer.copyOfRange(65, answer.size))
                }
            }
        }
    }

    @Test
    fun message2HasExactSizeLimits() {
        listOf(0, 80, 594).forEach { size ->
            assertRefused(E2eException.Reason.MESSAGE_SIZE, "$size") { phone().finish(ByteArray(size)) }
        }
        listOf(512 to null, 513 to E2eException.Reason.MESSAGE_SIZE).forEach { (size, refusal) ->
            val phone = phone()
            val padded = computer { conn -> """{"v":1,"conn":"$conn"}""".padEnd(size) }
            val answer = assertNotNull(padded.accept(phone.message1)).message2
            if (refusal == null) phone.finish(answer) else assertRefused(refusal) { phone.finish(answer) }
        }
    }

    @Test
    fun payload2AcceptsOnlyVersionOneAndTheSameConn() {
        val accepted = listOf<(String) -> String>(
            { """ { "conn" : "$it" , "x" : [1] , "v" : 1 } """ },
            { """{"v":1.0,"conn":"$it"}""" },
        )
        accepted.forEach { payload ->
            val phone = phone()
            phone.finish(assertNotNull(computer(payload2 = payload).accept(phone.message1)).message2)
        }
        val refused = listOf<Pair<E2eException.Reason, (String) -> String>>(
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":"1","conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":true,"conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":1d,"conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":null,"conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":[1],"conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"conn":"$it"}""" },
            E2eException.Reason.PAYLOAD_VERSION to { """[1,"$it"]""" },
            E2eException.Reason.PAYLOAD_VERSION to { """{"v":1,"conn":"$it"""" },
            E2eException.Reason.PAYLOAD_VERSION to { "" },
            E2eException.Reason.PAYLOAD_CONN to { """{"v":1}""" },
            E2eException.Reason.PAYLOAD_CONN to { """{"v":1,"conn":null}""" },
            E2eException.Reason.PAYLOAD_CONN to { """{"v":1,"conn":["$it"]}""" },
            E2eException.Reason.PAYLOAD_CONN to { """{"v":1,"conn":"$it="}""" },
            E2eException.Reason.PAYLOAD_CONN to { """{"v":1,"conn":"${it.dropLast(1)}"}""" },
        )
        refused.forEach { (reason, payload) ->
            val phone = phone()
            val answer = assertNotNull(computer(payload2 = payload).accept(phone.message1)).message2
            assertRefused(reason, payload("conn")) { phone.finish(answer) }
        }
    }

    @Test
    fun refusesInputsThatTheProtocolCannotUse() {
        val key = transport.publicKey
        val invalid = E2eException.Reason.INVALID_INPUT
        assertRefused(invalid) { E2ePhoneHandshake(key, psk.copyOf(31), E2eRoute.DIRECT, "test/1") }
        assertRefused(invalid) { E2ePhoneHandshake(key, psk, E2eRoute.DIRECT, "x".repeat(41)) }
        val longest = E2ePhoneHandshake(key, psk, E2eRoute.DIRECT, "\u0001".repeat(40))
        assertNotNull(computer().accept(longest.message1))
        assertRefused(invalid) { E2eKeys.psk("", E2eKeys.keyId(key)) }
        assertRefused(invalid) { E2eKeys.psk("seira_test", ByteArray(15)) }
        assertRefused(invalid) { E2eKeys.admission("seira_test", ByteArray(17)) }
        assertRefused(E2eException.Reason.MESSAGE_SIZE) {
            E2ePhoneHandshake(key, psk, E2eRoute.DIRECT, ByteArray(513), "conn", P256.generate())
        }
    }

    @Test
    fun aDamagedOrMisplacedRecordEndsTheSession() {
        val damage = mapOf<String, (List<ByteArray>) -> ByteArray>(
            "first ciphertext byte" to { it[0].flipped(0) },
            "last tag byte" to { it[0].flipped(it[0].lastIndex) },
            "one byte short" to { it[0].copyOf(it[0].size - 1) },
            "one byte long" to { it[0].copyOf(it[0].size + 1) },
            "only a tag" to { it[0].copyOf(16) },
            "reordered" to { it[1] },
        )
        damage.forEach { (name, change) ->
            val (phone, computer) = sessions()
            val records = List(2) { computer.seal("record $it".toByteArray()) }
            assertRefused(E2eException.Reason.AUTHENTICATION_FAILED, name) { phone.open(change(records)) }
            assertDead(phone, computer, name)
        }
    }

    @Test
    fun aReplayedOrReflectedRecordEndsTheSession() {
        val (phone, computer) = sessions()
        val record = computer.seal(ByteArray(4))
        phone.open(record)
        assertRefused(E2eException.Reason.AUTHENTICATION_FAILED) { phone.open(record) }
        assertDead(phone, computer)

        val (other, otherComputer) = sessions()
        val own = other.seal(ByteArray(4))
        assertRefused(E2eException.Reason.AUTHENTICATION_FAILED) { other.open(own) }
        assertDead(other, otherComputer)
    }

    @Test
    fun recordsHaveExactSizeLimits() {
        val (phone, computer) = sessions()
        val largest = ByteArray(65_519) { it.toByte() }
        val record = phone.seal(largest)
        assertEquals(65_535, record.size)
        assertContentEquals(largest, computer.open(record))
        assertEquals(0, computer.open(phone.seal(ByteArray(0))).size)

        assertRefused(E2eException.Reason.RECORD_SIZE) { phone.seal(ByteArray(65_520)) }
        assertDead(phone, computer)
        listOf(0, 15, 65_536).forEach { size ->
            val (receiver, sender) = sessions()
            assertRefused(E2eException.Reason.RECORD_SIZE, "$size") { receiver.open(ByteArray(size)) }
            assertDead(receiver, sender, "$size")
        }
    }

    @Test
    fun aDirectionStopsBeforeItsRecordNumberReachesTheLimit() {
        val key = ByteArray(32) { 7 }
        val last = NoiseCipherState.NONCE_LIMIT - 1
        assertEquals(4_294_967_295L, last)
        fun session() = E2eSession(NoiseCipherState(key, last), NoiseCipherState(key, last), ByteArray(32))

        val sender = session()
        val receiver = session()
        val record = sender.seal(ByteArray(1))
        assertContentEquals(ByteArray(1), receiver.open(record))
        assertRefused(E2eException.Reason.NONCE_EXHAUSTED) { sender.seal(ByteArray(1)) }
        assertFalse(sender.isOpen)
        assertRefused(E2eException.Reason.NONCE_EXHAUSTED) { receiver.open(record) }
        assertFalse(receiver.isOpen)
    }

    @Test
    fun aClosedSessionStaysClosed() {
        val (phone, computer) = sessions()
        assertTrue(phone.isOpen)
        phone.close()
        assertDead(phone, computer)
    }

    @Test
    fun closingOrFailingErasesBothKeys() {
        val key = ByteArray(32) { 7 }
        val text = "text".toByteArray()
        fun sealedWith(key: ByteArray) = NoiseCipherState(key).encrypt(ByteArray(0), text)
        val endings = mapOf<String, (E2eSession) -> Unit>(
            "closed" to { it.close() },
            "bad record" to { assertRefused(E2eException.Reason.AUTHENTICATION_FAILED) { it.open(ByteArray(16)) } },
            "too large to send" to { assertRefused(E2eException.Reason.RECORD_SIZE) { it.seal(ByteArray(65_520)) } },
        )
        endings.forEach { (name, end) ->
            val sending = NoiseCipherState(key)
            val receiving = NoiseCipherState(key)
            end(E2eSession(sending, receiving, ByteArray(32)))
            listOf(sending, receiving).forEach { state ->
                assertContentEquals(sealedWith(ByteArray(32)), state.encrypt(ByteArray(0), text), name)
            }
        }
    }

    @Test
    fun aCallerCannotChangeTheHandshakeHash() {
        val (phone, computer) = sessions()
        phone.handshakeHash.fill(0)
        assertContentEquals(computer.handshakeHash, phone.handshakeHash)
    }

    @Test
    fun concurrentSealsNeverShareARecordNumber() {
        val (phone, _) = sessions()
        val results = List(4) { mutableListOf<String>() }
        results.map { own ->
            thread { repeat(500) { own += phone.seal(ByteArray(8)).toHexString() } }
        }.forEach(Thread::join)
        assertEquals(2_000, results.flatten().toSet().size)
    }
}
