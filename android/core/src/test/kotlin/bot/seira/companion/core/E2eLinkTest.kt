package bot.seira.companion.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import okio.ByteString.Companion.toByteString

private const val TOKEN = "synthetic-device-token"
private const val WAIT_SECONDS = 10L
private const val DEVICE = "device-1"
private const val OPERATION = "0123456789abcdef0123456789abcdef"
private const val OLD = "env-old"
private const val NEW = "env-new"

/** The phone's direct route against a computer that is written from the wire spec. */
class E2eLinkTest {
    private val key = P256.generate()
    private val servers = mutableListOf<MockWebServer>()
    private val links = mutableListOf<E2eLink>()

    @AfterTest
    fun close() {
        links.forEach(E2eLink::close)
        servers.forEach { runCatching { it.shutdown() } }
    }

    private class Received(val head: String, val body: String, val handshakeHash: ByteArray)

    /** One computer: it answers each stream with what [reply] makes of the request. */
    private inner class Computer(
        private val transport: E2eKeyPair = key,
        psks: List<ByteArray> = listOf(E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))),
        private val subprotocol: String = "seira-e2e.v1",
        private val message2: (ByteArray) -> ByteArray = { it },
        private val drops: (Received) -> Boolean = { false },
        private val reply: (Received) -> ByteArray? = { ok("""{"ok":true}""") },
    ) : WebSocketListener(), YamuxMux.Events {
        val plainRequests = CopyOnWriteArrayList<RecordedRequest>()
        val heads = CopyOnWriteArrayList<String>()
        val received = ByteArrayOutputStream()
        val closed = CountDownLatch(1)
        @Volatile var closeCode = 0

        private val responder =
            E2eTestComputer(transport.privateKey, transport.publicKey, E2eRoute.DIRECT, psks)
        private val mux = YamuxMux(YamuxMux.Role.COMPUTER, this)
        private val opened = mutableListOf<Long>()
        private val dropped = mutableListOf<Long>()
        private val requests = HashMap<Long, StringBuilder>()
        private val outgoing = LinkedHashMap<Long, ByteArray>()
        private var session: E2eSession? = null
        private lateinit var socket: WebSocket

        val server = MockWebServer().also { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    plainRequests += request
                    return MockResponse().withWebSocketUpgrade(this@Computer)
                        .setHeader("Sec-WebSocket-Protocol", subprotocol)
                }
            }
            server.start()
            servers += server
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
        }

        @Synchronized
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val open = session
            if (open == null) {
                val accepted = responder.accept(bytes.toByteArray())
                if (accepted == null) {
                    webSocket.close(4001, null)
                    return
                }
                session = accepted.session
                webSocket.send(message2(accepted.message2).toByteString())
                return
            }
            mux.receive(open.open(bytes.toByteArray()))
            opened.forEach(mux::accept)
            opened.clear()
            dropped.forEach(mux::reset)
            dropped.clear()
            pump()
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            closeCode = code
            webSocket.close(1000, null)
            closed.countDown()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = closed.countDown()

        private fun pump() {
            for ((id, bytes) in outgoing.toMap()) {
                var sent = 0
                while (sent < bytes.size) {
                    val size = mux.write(id, bytes, sent)
                    if (size == 0) break
                    sent += size
                }
                if (sent == bytes.size) outgoing.remove(id) else outgoing[id] = bytes.copyOfRange(sent, bytes.size)
            }
        }

        override fun send(frame: ByteArray) {
            socket.send(checkNotNull(session).seal(frame).toByteString())
        }

        override fun opened(streamId: Long) {
            opened += streamId
        }

        override fun data(streamId: Long, bytes: ByteArray) {
            received.write(bytes)
            val text = requests.getOrPut(streamId) { StringBuilder() }
            text.append(bytes.toString(Charsets.ISO_8859_1))
            val end = text.indexOf("\r\n\r\n")
            if (end < 0) return
            val head = text.substring(0, end)
            val body = text.substring(end + 4)
            val length = Regex("(?im)^content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
            if (body.length < length) return
            heads += head
            requests.remove(streamId)
            val request = Received(head, body, checkNotNull(session).handshakeHash)
            if (drops(request)) dropped += streamId else reply(request)?.let { outgoing[streamId] = it }
        }

        override fun ended(streamId: Long) = Unit
        override fun reset(streamId: Long) = Unit
        override fun writable(streamId: Long) = Unit

        @Synchronized
        fun goAway(code: Long, close: Int) {
            mux.goAway(code)
            socket.close(close, null)
        }

        fun sendRaw(bytes: ByteArray) = socket.send(bytes.toByteString())

        fun awaitClose() = assertTrue(closed.await(WAIT_SECONDS, TimeUnit.SECONDS), "the phone did not close")

        val endpoint get() = endpoint(0)

        fun endpoint(priority: Int) = checkNotNull(
            CompanionEndpoint.direct("127.0.0.1", server.port, CompanionEndpointKind.LAN, priority),
        )
    }

    private fun ok(body: String, headers: String = "") =
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n$headers\r\n$body"
            .toByteArray()

    private fun connection(vararg endpoints: CompanionEndpoint, pin: ByteArray? = key.publicKey) = Connection(
        name = "Computer",
        host = "127.0.0.1",
        port = endpoints.first().port,
        endpoints = endpoints.toList(),
        transportPublicKey = pin?.base64Url(),
        transportPinSettled = true,
        companionDeviceId = DEVICE,
    )

    private suspend fun open(connection: Connection, token: String = TOKEN) =
        E2eLink.open(connection, token, "test 1.0").also { links += it }

    @Test
    fun aRequestTravelsOnlyInsideTheSession() = runBlocking<Unit> {
        val computer = Computer()
        val link = open(connection(computer.endpoint))
        assertTrue(link.isOpen)
        assertEquals("true", link.client.health()["ok"]?.jsonPrimitive?.content)

        assertTrue(computer.heads.single().startsWith("GET /api/health HTTP/1.1"))
        assertTrue("Authorization: Bearer $TOKEN" in computer.heads.single())
        val outer = computer.plainRequests.single()
        assertEquals("/v1/e2e", outer.path)
        assertEquals("seira-e2e.v1", outer.getHeader("Sec-WebSocket-Protocol"))
        assertNull(outer.getHeader("Origin"))
        assertFalse(TOKEN in outer.headers.toString())
    }

    @Test
    fun aComputerWithAnotherKeySeesNoStreamAndNoBearer() = runBlocking<Unit> {
        val other = P256.generate()
        val psk = E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))
        val computer = Computer(transport = other, psks = listOf(psk))
        val direct = Computer().endpoint(1)
        // It cannot read message 1, so the honest answer is 4001 and the next route is tried.
        val link = open(connection(computer.endpoint, direct))
        assertEquals(direct, link.endpoint)
        computer.awaitClose()
        assertTrue(computer.heads.isEmpty())
        assertEquals(listOf("/v1/e2e"), computer.plainRequests.map { it.path })
    }

    @Test
    fun aForgedAnswerStopsAtOnceWithoutAnotherRoute() = runBlocking<Unit> {
        val forger = Computer(message2 = { it.dropLast(1).toByteArray() + (it.last() + 1).toByte() })
        val second = Computer()
        assertFailsWith<ComputerNotVerifiedException> { open(connection(forger.endpoint, second.endpoint(1))) }
        forger.awaitClose()
        assertEquals(4000, forger.closeCode)
        assertEquals(0, forger.received.size())
        assertTrue(second.plainRequests.isEmpty())
    }

    @Test
    fun aPairingWithoutAPinOpensNothing() = runBlocking<Unit> {
        val computer = Computer()
        assertFailsWith<ComputerNotVerifiedException> { open(connection(computer.endpoint, pin = null)) }
        assertTrue(computer.plainRequests.isEmpty())
    }

    @Test
    fun aHostedRouteIsNeverDialed() = runBlocking<Unit> {
        val hosted = checkNotNull(
            CompanionEndpoint.create("https://computer.example.com", CompanionEndpointKind.HOSTED, 0),
        )
        val error = assertFailsWith<IOException> { open(connection(hosted)) }
        assertEquals("This pairing has no direct route to your computer", error.message)
    }

    @Test
    fun aServerWithoutTheSubprotocolIsRefused() = runBlocking<Unit> {
        val computer = Computer(subprotocol = "chat")
        assertFailsWith<IOException> { open(connection(computer.endpoint)) }
        assertEquals(0, computer.received.size())
    }

    @Test
    fun aRemovedPhoneIsToldToPairAgain() = runBlocking<Unit> {
        val computer = Computer()
        val error = assertFailsWith<PhoneRemovedException> { open(connection(computer.endpoint), "another-token") }
        assertEquals("This phone was removed from your computer. Pair again.", error.message)

        val live = Computer()
        val link = open(connection(live.endpoint))
        live.goAway(Yamux.GO_AWAY_REMOVED, 4001)
        live.awaitClose()
        assertIs<PhoneRemovedException>(link.failure)
        assertFalse(link.isOpen)
    }

    @Test
    fun aBadRecordClosesTheSession() = runBlocking<Unit> {
        val computer = Computer()
        val link = open(connection(computer.endpoint))
        computer.sendRaw(ByteArray(40))
        computer.awaitClose()
        assertEquals(4000, computer.closeCode)
        assertFalse(link.isOpen)
        assertFailsWith<Exception> { link.client.health() }
    }

    @Test
    fun largeBodiesPassTheWindowInBothDirections() = runBlocking<Unit> {
        val answer = ByteArray(5 * 1024 * 1024) { (it % 251).toByte() }
        val computer = Computer(reply = { answer })
        val channel = openChannel(computer)
        val socket = E2eSocketFactory(channel).createSocket("any.invalid", 80)
        socket.soTimeout = 10_000
        socket.getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
        val read = ByteArray(answer.size)
        java.io.DataInputStream(socket.getInputStream()).readFully(read)
        assertContentEquals(answer, read)

        // Nothing is consumed on the fake computer, so this stays below its receive window of 2 MiB.
        socket.getOutputStream().write(ByteArray(1024 * 1024))
        socket.close()
        assertTrue(socket.isClosed)
        channel.shutdown()
        computer.awaitClose()
        assertEquals(1000, computer.closeCode)
        assertEquals(1024 * 1024 + 18, computer.received.size())
    }

    @Test
    fun aReadTimesOutAndACloseWakesAReader() = runBlocking<Unit> {
        val channel = openChannel(Computer(reply = { null }))
        val socket = E2eSocketFactory(channel).createSocket("any.invalid", 80)
        socket.soTimeout = 50
        assertFailsWith<SocketTimeoutException> { socket.getInputStream().read() }

        socket.soTimeout = 0
        var failure: Throwable? = null
        val reader = Thread { failure = runCatching { socket.getInputStream().read() }.exceptionOrNull() }
        reader.start()
        Thread.sleep(50)
        socket.close()
        reader.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))
        assertFalse(reader.isAlive)
        assertIs<IOException>(failure)
        channel.shutdown()
    }

    @Test
    fun theSessionNameIsTheOnlyNameThatResolves() {
        val dns = E2eDns("h-00.e2e.invalid")
        assertEquals("192.0.2.1", dns.lookup("h-00.e2e.invalid").single().hostAddress)
        assertFailsWith<UnknownHostException> { dns.lookup("localhost") }
    }

    private val finished = PhoneWorkspaceSwitch(OPERATION, "work", NEW, "done")

    /** What the computer signs for the switch it finished, with the fields that [change] makes of it. */
    private fun proof(
        request: Received,
        signer: E2eKeyPair = key,
        change: (PhoneWorkspaceSwitchProof) -> PhoneWorkspaceSwitchProof = { it },
    ): ByteArray {
        val nonce = CompanionJson.parseToJsonElement(request.body).text("nonce")
        val bytes = checkNotNull(PhoneSecretCrypto.canonicalBase64Url(nonce))
        val challenge = E2eSwitchChallenge(key.publicKey, request.handshakeHash, DEVICE, { 0 }, bytes)
        val fields = PhoneWorkspaceSwitchProof(1, OPERATION, "local", OLD, "work", NEW, 1_000, 121_000, "")
        val answer = PhoneWorkspaceSwitchProofAnswer(challenge.signed(change(fields), signer.privateKey))
        return ok(CompanionJson.encodeToString(answer))
    }

    /** The guard of a switch that this phone started and the computer accepted. */
    private fun startedGuard() = WorkspaceSwitchGuard(OLD, now = { 0 }).also {
        it.begin("pairing", "work", NEW)
        assertTrue(it.bind("pairing", OPERATION, "work", NEW))
    }

    private fun rejected(reason: WorkspaceSwitchOutcome.Reason) = WorkspaceSwitchOutcome.Rejected(reason)

    @Test
    fun aProofOfThePairedComputerMovesThePinOnceAndCarriesNoBearer() = runBlocking<Unit> {
        val computer = Computer(reply = { proof(it) })
        val link = open(connection(computer.endpoint))
        val guard = startedGuard()
        val completion = link.proveWorkspaceSwitch(finished)
        assertEquals(OLD, guard.pin)
        assertEquals(WorkspaceSwitchOutcome.Repinned(NEW), guard.complete("pairing", completion))
        assertEquals(NEW, guard.pin)
        assertEquals(
            rejected(WorkspaceSwitchOutcome.Reason.NO_PENDING_SWITCH),
            guard.complete("pairing", completion),
        )

        val head = computer.heads.single()
        assertTrue(head.startsWith("POST /api/phones/self/workspaces/switch/$OPERATION/proof HTTP/1.1"))
        assertFalse("authorization" in head.lowercase())
        assertFalse(TOKEN in computer.received.toString(Charsets.ISO_8859_1.name()))
    }

    @Test
    fun aServerThatOnlyCopiesTheEnvironmentGetsNoPinChange() = runBlocking<Unit> {
        val stranger = P256.generate()
        val computer = Computer(reply = { proof(it, signer = stranger) })
        val completion = open(connection(computer.endpoint)).proveWorkspaceSwitch(finished)
        assertNull(completion)
        assertEquals(1, computer.heads.size)
        val guard = startedGuard()
        assertEquals(
            rejected(WorkspaceSwitchOutcome.Reason.VERIFICATION_FAILED),
            guard.complete("pairing", completion),
        )
        assertEquals(OLD, guard.pin)
    }

    @Test
    fun aRepeatedProofIsRefusedInTheSameSessionAndInAnother() = runBlocking<Unit> {
        var first: ByteArray? = null
        val replay: (Received) -> ByteArray? = { request -> first ?: proof(request).also { first = it } }
        val link = open(connection(Computer(reply = replay).endpoint))
        assertNotNull(link.proveWorkspaceSwitch(finished))
        assertNull(link.proveWorkspaceSwitch(finished))
        assertNull(open(connection(Computer(reply = replay).endpoint)).proveWorkspaceSwitch(finished))
    }

    @Test
    fun aProofThatComesAfterItExpiredIsRefused() = runBlocking<Unit> {
        var now = 0L
        val computer = Computer(reply = { request -> proof(request).also { now += 120_000 } })
        assertNull(open(connection(computer.endpoint)).proveWorkspaceSwitch(finished) { now })
        assertEquals(1, computer.heads.size)
    }

    @Test
    fun aSignedProofOfAnotherSwitchKeepsThePin() = runBlocking<Unit> {
        val others = mapOf<WorkspaceSwitchOutcome.Reason, (PhoneWorkspaceSwitchProof) -> PhoneWorkspaceSwitchProof>(
            WorkspaceSwitchOutcome.Reason.WRONG_OPERATION to { it.copy(operationId = "f".repeat(32)) },
            WorkspaceSwitchOutcome.Reason.WRONG_WORKSPACE to { it.copy(workspaceId = "other") },
            WorkspaceSwitchOutcome.Reason.WRONG_ENVIRONMENT to { it.copy(environmentId = "env-other") },
        )
        for ((reason, change) in others) {
            val computer = Computer(reply = { proof(it, change = change) })
            val guard = startedGuard()
            val completion = open(connection(computer.endpoint)).proveWorkspaceSwitch(finished)
            assertEquals(rejected(reason), guard.complete("pairing", completion))
            assertEquals(OLD, guard.pin)
        }
    }

    @Test
    fun anAnswerWithoutAProofIsNoProof() = runBlocking<Unit> {
        val refusal = """{"error":"proof_used"}"""
        val refused = "HTTP/1.1 409 Conflict\r\nContent-Length: ${refusal.length}\r\n\r\n$refusal".toByteArray()
        for (answer in listOf(refused, ok("{}"), ok("""{"proof":{"v":1,"environmentId":"$NEW"}}"""))) {
            val computer = Computer(reply = { answer })
            assertNull(open(connection(computer.endpoint)).proveWorkspaceSwitch(finished))
            assertEquals(1, computer.heads.size)
        }
        val link = open(connection(Computer(reply = { proof(it) }).endpoint))
        link.close()
        assertNull(link.proveWorkspaceSwitch(finished))
    }

    @Test
    fun aLostAnswerIsNotAskedForAgain() = runBlocking<Unit> {
        val computer = Computer(drops = { it.head.startsWith("POST") })
        val link = open(connection(computer.endpoint))
        link.client.health()
        assertNull(link.proveWorkspaceSwitch(finished))
        assertEquals(1, computer.heads.count { it.startsWith("POST") })
    }

    @Test
    fun aPairingWithoutADeviceIdAsksNothing() = runBlocking<Unit> {
        for (id in listOf(null, "")) {
            val computer = Computer(reply = { proof(it) })
            val link = open(connection(computer.endpoint).copy(companionDeviceId = id))
            assertNull(link.proveWorkspaceSwitch(finished))
            assertTrue(computer.heads.isEmpty())
        }
    }

    private suspend fun openChannel(computer: Computer): E2eChannel {
        val psk = E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))
        val channel = E2eChannel(E2ePhoneHandshake(key.publicKey, psk, E2eRoute.DIRECT, "test 1.0"))
        val request = okhttp3.Request.Builder().url(computer.server.url("/v1/e2e"))
            .header("Sec-WebSocket-Protocol", E2eChannel.SUBPROTOCOL)
            .build()
        OkHttpClient().newWebSocket(request, channel)
        channel.verified.await()
        return channel
    }
}
