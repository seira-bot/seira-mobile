package bot.seira.companion.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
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
import kotlinx.serialization.json.jsonObject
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
private const val SLOW_BYTES_PER_SECOND = 64.0 * 1024
private const val DEVICE = "device-1"
private const val OPERATION = "0123456789abcdef0123456789abcdef"
private const val OLD = "env-old"
private const val NEW = "env-new"
private const val READY = """{"t":"ready"}"""
private const val RELAY_1 = "relay1.seira.bot"
private const val RELAY_2 = "relay2.seira.bot"

/** How long a relay waits for the computer before it closes with 4408. */
private const val RELAY_OPEN_MILLIS = 10_000L

/** The phone's direct and relay routes against a computer and a relay that are written from the wire spec. */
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

    /** What stands between the phone and a [Computer]. It can read, change and close, but it holds no key. */
    private class FakeRelay(
        val toPhone: (ByteArray) -> ByteArray = { it },
        val toComputer: (ByteArray) -> ByteArray = { it },
        val answer: FakeRelay.(WebSocket) -> Unit = { it.send(READY) },
    ) {
        val hellos = CopyOnWriteArrayList<String>()
        val seen = CopyOnWriteArrayList<ByteArray>()

        fun passToPhone(bytes: ByteArray) = toPhone(bytes.also { seen += it })
        fun passToComputer(bytes: ByteArray) = toComputer(bytes.also { seen += it })
    }

    /** One computer: it answers each stream with what [reply] makes of the request. With [relay] it is behind one. */
    private inner class Computer(
        private val transport: E2eKeyPair = key,
        psks: List<ByteArray> = listOf(E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))),
        private val subprotocol: String = "seira-e2e.v1",
        private val message2: (ByteArray) -> ByteArray = { it },
        private val relay: FakeRelay? = null,
        private val drops: (Received) -> Boolean = { false },
        private val reply: (Received) -> ByteArray? = { ok("""{"ok":true}""") },
    ) : WebSocketListener(), YamuxMux.Events {
        val plainRequests = CopyOnWriteArrayList<RecordedRequest>()
        val heads = CopyOnWriteArrayList<String>()
        val received = ByteArrayOutputStream()
        val closed = CountDownLatch(1)
        @Volatile var closeCode = 0

        private val responder =
            E2eTestComputer(
                transport.privateKey,
                transport.publicKey,
                if (relay == null) E2eRoute.DIRECT else E2eRoute.RELAY,
                psks,
            )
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
                        .setHeader("Sec-WebSocket-Protocol", if (relay == null) subprotocol else "seira-relay.v1")
                }
            }
            server.start()
            servers += server
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val between = checkNotNull(relay)
            between.hellos += text
            between.answer(between, webSocket)
        }

        private fun sendToPhone(bytes: ByteArray) =
            socket.send((relay?.passToPhone(bytes) ?: bytes).toByteString())

        @Synchronized
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val open = session
            val arrived = bytes.toByteArray().let { relay?.passToComputer(it) ?: it }
            if (open == null) {
                val accepted = responder.accept(arrived)
                if (accepted == null) {
                    webSocket.close(4001, null)
                    return
                }
                session = accepted.session
                sendToPhone(message2(accepted.message2))
                return
            }
            val frame = try {
                open.open(arrived)
            } catch (_: E2eException) {
                webSocket.close(4000, null)
                return
            }
            mux.receive(frame)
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
            sendToPhone(checkNotNull(session).seal(frame))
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

        fun closeOutside(code: Int) = socket.close(code, null)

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

    /** A computer that moves to the workspace "work" when the switch is done, as [state] says. */
    private fun switching(state: () -> String, signer: E2eKeyPair = key) = Computer(reply = { request ->
        val operation = """{"id":"$OPERATION","workspaceId":"work","environmentId":"$NEW","state":"${state()}"}"""
        val isOpen = state() == "done"
        val list = """[{"id":"local","environmentId":"$OLD","current":${!isOpen}},""" +
            """{"id":"work","environmentId":"$NEW","current":$isOpen}]"""
        when (request.head.substringBefore(" HTTP/")) {
            "GET /api/phones/self/workspaces" -> ok("""{"workspaces":$list}""")
            "POST /api/phones/self/workspaces/switch" -> ok("""{"workspaces":$list,"switch":$operation}""")
            "GET /api/phones/self/workspaces/switch/$OPERATION" -> ok("""{"switch":$operation}""")
            "POST /api/phones/self/workspaces/switch/$OPERATION/proof" -> proof(request, signer)
            else -> null
        }
    })

    @Test
    fun aPhoneFinishesASwitchAndKeepsItsLink() = runBlocking<Unit> {
        var state = "pending"
        val computer = switching({ state })
        val link = open(connection(computer.endpoint))
        val flow = WorkspaceSwitchFlow()
        assertIs<WorkspaceSwitchResult.Waiting>(flow.start("work", link))
        state = "done"
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.finish(link))
        assertTrue(link.isOpen)
        assertEquals(NEW, link.client.workspaces()?.single { it.current }?.environmentId)
        assertEquals(1, computer.plainRequests.size)
    }

    @Test
    fun aSwitchThatWaitsFinishesOnANewLinkOfTheSamePairingOnly() = runBlocking<Unit> {
        var state = "pending"
        val computer = switching({ state })
        val pairing = connection(computer.endpoint)
        val flow = WorkspaceSwitchFlow()
        val first = open(pairing)
        flow.start("work", first)
        first.close()
        assertFailsWith<APIError> { flow.finish(first) }
        state = "done"
        val again = switching({ state })
        val moved = pairing.copy(port = again.endpoint.port, endpoints = listOf(again.endpoint))
        val second = open(moved)
        assertEquals(WorkspaceSwitchResult.Switched(NEW), flow.finish(second))

        state = "pending"
        flow.start("work", second)
        val rePaired = connection(switching({ state }).endpoint).copy(id = pairing.id, companionDeviceId = "device-2")
        assertEquals(
            WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.PAIRING_CHANGED),
            flow.finish(open(rePaired)),
        )
    }

    @Test
    fun aServerAtTheSameAddressWithoutThePinnedKeyGetsNoSwitchAndNoBearer() = runBlocking<Unit> {
        val stranger = P256.generate()
        val server = Computer(transport = stranger, psks = listOf(E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))))
        assertFailsWith<PhoneRemovedException> { open(connection(server.endpoint)) }
        assertTrue(server.heads.isEmpty())
        assertFalse(TOKEN in server.plainRequests.single().headers.toString())

        var state = "pending"
        val copier = switching({ state }, signer = stranger)
        val link = open(connection(copier.endpoint))
        val flow = WorkspaceSwitchFlow()
        flow.start("work", link)
        state = "done"
        assertEquals(
            WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.VERIFICATION_FAILED),
            flow.finish(link),
        )
    }

    // Through a relay

    private val hostId = ByteArray(E2eKeys.HOST_ID_BYTES) { it.toByte() }

    /** A pairing whose only address is one that the encrypted transport never dials. */
    private fun away(vararg relays: String, localOnly: Boolean = false): Connection {
        val hosted = checkNotNull(
            CompanionEndpoint.create("https://computer.example.com", CompanionEndpointKind.HOSTED, 0),
        )
        return connection(hosted).copy(relayRoute = E2eRelayRoute(hostId.base64Url(), relays.toList(), localOnly))
    }

    private suspend fun openThrough(connection: Connection, vararg relays: Pair<String, Computer>): E2eLink {
        val servers = relays.toMap()
        return E2eLink.open(connection, TOKEN, "test 1.0", OkHttpClient()) { name ->
            servers.getValue(name).server.url("/v1/phone")
        }.also { links += it }
    }

    private fun closing(code: Int, reason: String? = null) = Computer(relay = FakeRelay { it.close(code, reason) })

    private fun ByteArray.withLastByteChanged() = copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }

    @Test
    fun aRelayCarriesTheSessionAndSeesOnlyCiphertext() = runBlocking<Unit> {
        val relay = FakeRelay()
        val computer = Computer(relay = relay)
        val link = openThrough(away(RELAY_1), RELAY_1 to computer)
        assertNull(link.endpoint)
        assertEquals("true", link.client.health()["ok"]?.jsonPrimitive?.content)
        assertTrue("Authorization: Bearer $TOKEN" in computer.heads.single())

        val hello = CompanionJson.parseToJsonElement(relay.hellos.single()).jsonObject
        assertEquals(setOf("t", "v", "hid", "adm"), hello.keys)
        assertEquals(hostId.base64Url(), hello.getValue("hid").jsonPrimitive.content)
        assertEquals(E2eKeys.admission(TOKEN, hostId).base64Url(), hello.getValue("adm").jsonPrimitive.content)

        val outer = computer.plainRequests.single()
        assertEquals("/v1/phone", outer.path)
        assertEquals("seira-relay.v1", outer.getHeader("Sec-WebSocket-Protocol"))
        val psk = E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))
        val wire = relay.seen.joinToString("\n") { it.toString(Charsets.ISO_8859_1) }
        val outside = outer.headers.toString() + relay.hellos.single() + wire
        assertTrue(relay.seen.size >= 4)
        for (secret in listOf(TOKEN, psk.base64Url(), psk.toString(Charsets.ISO_8859_1), "/api/health", "HTTP/1.1")) {
            assertFalse(secret in outside)
        }
    }

    @Test
    fun aRelayThatChangesARecordEndsTheSession() = runBlocking<Unit> {
        var isChanging = false
        val change: (ByteArray) -> ByteArray = { if (isChanging) it.withLastByteChanged() else it }
        val toPhone = Computer(relay = FakeRelay(toPhone = change))
        val first = openThrough(away(RELAY_1), RELAY_1 to toPhone)
        first.client.health()
        isChanging = true
        assertFailsWith<Exception> { first.client.health() }
        toPhone.awaitClose()
        assertEquals(4000, toPhone.closeCode)
        assertFalse(first.isOpen)

        isChanging = false
        val toComputer = Computer(relay = FakeRelay(toComputer = change))
        val second = openThrough(away(RELAY_1), RELAY_1 to toComputer)
        isChanging = true
        assertFailsWith<Exception> { second.client.health() }
        assertFalse(second.isOpen)
        assertTrue(toComputer.heads.isEmpty())
    }

    @Test
    fun aRelayThatForgesTheComputerStopsWithoutAnotherRelay() = runBlocking<Unit> {
        val forger = Computer(relay = FakeRelay(toPhone = { it.withLastByteChanged() }))
        val second = Computer(relay = FakeRelay())
        assertFailsWith<ComputerNotVerifiedException> {
            openThrough(away(RELAY_1, RELAY_2), RELAY_1 to forger, RELAY_2 to second)
        }
        assertTrue(second.plainRequests.isEmpty())
    }

    @Test
    fun theHandshakeWaitsForTheRelay() = runBlocking<Unit> {
        var early = -1
        val slow = FakeRelay { socket ->
            Thread {
                Thread.sleep(200)
                early = seen.size
                socket.send(READY)
            }.start()
        }
        openThrough(away(RELAY_1), RELAY_1 to Computer(relay = slow))
        assertEquals(0, early)
    }

    @Test
    fun onlyReadyStartsTheHandshake() = runBlocking<Unit> {
        val answers = listOf<(WebSocket) -> Unit>(
            { it.send("ready") },
            { it.send("""{"t":"READY"}""") },
            { it.send("""{"t":"plain"}""") },
            { it.send(ByteArray(120).toByteString()) },
        )
        for (send in answers) {
            val relay = FakeRelay { send(it) }
            val computer = Computer(relay = relay)
            val error = assertFailsWith<RelayException> { openThrough(away(RELAY_1), RELAY_1 to computer) }
            assertEquals(RelayException.Reason.UNREACHABLE, error.reason)
            computer.awaitClose()
            assertEquals(4000, computer.closeCode)
            assertTrue(relay.seen.isEmpty())
        }
    }

    @Test
    fun anUnencryptedMessageAfterReadyEndsTheSession() = runBlocking<Unit> {
        val computer = Computer(relay = FakeRelay { socket -> repeat(2) { socket.send(READY) } })
        val error = assertFailsWith<RelayException> { openThrough(away(RELAY_1), RELAY_1 to computer) }
        assertEquals(RelayException.Reason.UNCONFIRMED, error.reason)
        assertTrue(computer.heads.isEmpty())
    }

    @Test
    fun theNextRelayIsTriedUntilNoneKnowsTheComputer() = runBlocking<Unit> {
        val computer = Computer(relay = FakeRelay())
        openThrough(away(RELAY_1, RELAY_2), RELAY_1 to closing(4404), RELAY_2 to computer).client.health()

        val offline = assertFailsWith<RelayException> {
            openThrough(away(RELAY_1, RELAY_2), RELAY_1 to closing(4404), RELAY_2 to closing(4404))
        }
        assertEquals("Your computer is asleep or offline.", offline.message)

        val unknown = assertFailsWith<RelayException> {
            openThrough(away(RELAY_1, RELAY_2), RELAY_1 to closing(1011), RELAY_2 to closing(4404))
        }
        assertEquals(RelayException.Reason.UNCONFIRMED, unknown.reason)
    }

    @Test
    fun aRelayDecidesOnlyWhenToTryAgain() = runBlocking<Unit> {
        val silent = closing(4408)
        val limited = closing(4429)
        val full = closing(4503, """{"retryInMs":60000}""")
        for ((relay, attempts, wait) in listOf(
            Triple(silent, 2, null), Triple(limited, 1, 30_000L), Triple(full, 1, 60_000L),
        )) {
            val second = Computer(relay = FakeRelay())
            val error = assertFailsWith<RelayException> {
                openThrough(away(RELAY_1, RELAY_2), RELAY_1 to relay, RELAY_2 to second)
            }
            assertEquals(wait, error.retryInMillis)
            assertEquals(attempts, relay.plainRequests.size)
            assertTrue(second.plainRequests.isEmpty())
        }
        val restarting = closing(4503, """{"retryInMs":0}""")
        openThrough(away(RELAY_1, RELAY_2), RELAY_1 to restarting, RELAY_2 to Computer(relay = FakeRelay()))
    }

    @Test
    fun aRelayThatGivesUpOnTheComputerGetsASecondTry() = runBlocking<Unit> {
        val relay = FakeRelay { socket ->
            if (hellos.size > 1) {
                socket.send(READY)
            } else {
                Thread {
                    Thread.sleep(RELAY_OPEN_MILLIS + 500)
                    socket.close(4408, null)
                }.start()
            }
        }
        val computer = Computer(relay = relay)
        openThrough(away(RELAY_1), RELAY_1 to computer).client.health()
        assertEquals(2, computer.plainRequests.size)
    }

    @Test
    fun aRelayThatSaysNothingEndsTheTry() = runBlocking<Unit> {
        val silent = Computer(relay = FakeRelay {})
        val start = System.nanoTime()
        val error = assertFailsWith<RelayException> { openThrough(away(RELAY_1), RELAY_1 to silent) }
        val millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertEquals(RelayException.Reason.UNREACHABLE, error.reason)
        assertTrue(millis in RELAY_OPEN_MILLIS..RELAY_OPEN_MILLIS * 2, "the try took $millis ms")
        silent.awaitClose()
        assertEquals(4002, silent.closeCode)
        assertEquals(1, silent.plainRequests.size)
    }

    @Test
    fun aRelayCannotSayThatThePhoneWasRemoved() = runBlocking<Unit> {
        val refused = assertFailsWith<RelayException> { openThrough(away(RELAY_1), RELAY_1 to closing(4001)) }
        assertEquals(RelayException.Reason.UNCONFIRMED, refused.reason)

        val forged = Computer(relay = FakeRelay())
        val link = openThrough(away(RELAY_1), RELAY_1 to forged)
        forged.closeOutside(4001)
        forged.awaitClose()
        assertIs<RelayException>(link.failure)

        val honest = Computer(relay = FakeRelay())
        val removed = openThrough(away(RELAY_1), RELAY_1 to honest)
        honest.goAway(Yamux.GO_AWAY_REMOVED, 4001)
        honest.awaitClose()
        assertIs<PhoneRemovedException>(removed.failure)
    }

    @Test
    fun aDirectRouteComesFirstAndItsRefusalCounts() = runBlocking<Unit> {
        val route = away(RELAY_1).relayRoute
        val direct = Computer()
        val unused = Computer(relay = FakeRelay())
        val link = openThrough(connection(direct.endpoint).copy(relayRoute = route), RELAY_1 to unused)
        assertEquals(direct.endpoint, link.endpoint)
        assertTrue(unused.plainRequests.isEmpty())

        val refusing = Computer(psks = emptyList())
        assertFailsWith<PhoneRemovedException> {
            openThrough(connection(refusing.endpoint).copy(relayRoute = route), RELAY_1 to closing(4404))
        }
        val elsewhere = Computer(psks = emptyList())
        assertNull(openThrough(connection(elsewhere.endpoint).copy(relayRoute = route), RELAY_1 to unused).endpoint)
    }

    @Test
    fun aRelayThatThePairingDoesNotAllowIsNeverDialed() = runBlocking<Unit> {
        val relay = Computer(relay = FakeRelay())
        val foreign = "relay.example.com"
        for (connection in listOf(away(RELAY_1, localOnly = true), away(foreign), away())) {
            val error = assertFailsWith<IOException> {
                openThrough(connection, RELAY_1 to relay, foreign to relay)
            }
            assertEquals("This pairing has no direct route to your computer", error.message)
        }
        assertTrue(relay.plainRequests.isEmpty())
    }

    /** A network of [bytesPerSecond]: a message leaves only after all the messages before it. 0 is a dead network. */
    private class SlowNetwork(private val channel: E2eChannel) : WebSocketListener(), WebSocket {
        @Volatile var bytesPerSecond = Double.POSITIVE_INFINITY

        private val waiting = LinkedBlockingQueue<Pair<Int, () -> Unit>>()
        private val waitingBytes = AtomicLong()
        private lateinit var socket: WebSocket
        private val carrier = thread(start = false, isDaemon = true) {
            try {
                while (true) {
                    val (size, deliver) = waiting.take()
                    while (bytesPerSecond == 0.0) Thread.sleep(20)
                    Thread.sleep((size * 1000 / bytesPerSecond).toLong())
                    deliver()
                    waitingBytes.addAndGet(-size.toLong())
                }
            } catch (_: InterruptedException) {
                // The test is over.
            }
        }

        private fun carry(size: Int, deliver: () -> Unit): Boolean {
            waitingBytes.addAndGet(size.toLong())
            return waiting.add(size to deliver)
        }

        /** Returns when a writer has queued all that the channel lets it queue. */
        fun awaitFullQueue() {
            var before = -1L
            while (queueSize() == 0L || queueSize() > before) {
                before = queueSize()
                Thread.sleep(200)
            }
        }

        override fun send(text: String) = carry(text.length) { socket.send(text) }
        override fun send(bytes: ByteString) = carry(bytes.size) { socket.send(bytes) }
        override fun close(code: Int, reason: String?) = carry(0) { socket.close(code, reason) }
        override fun queueSize() = waitingBytes.get()
        override fun request() = socket.request()

        override fun cancel() {
            carrier.interrupt()
            socket.cancel()
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            carrier.start()
            channel.onOpen(this, response)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = channel.onMessage(this, bytes)
        override fun onMessage(webSocket: WebSocket, text: String) = channel.onMessage(this, text)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
            channel.onClosing(this, code, reason)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            channel.onFailure(this, t, response)
    }

    @Test
    fun aPingDuringALargeUploadOnASlowNetworkKeepsTheSession() = runBlocking<Unit> {
        // More than 1 MiB, and below the receive window of 2 MiB, because the fake computer consumes nothing.
        val upload = ByteArray(1280 * 1024)
        val computer = Computer(reply = { null })
        lateinit var network: SlowNetwork
        val channel = openChannel(computer) { SlowNetwork(it).also { slow -> network = slow } }
        try {
            network.bytesPerSecond = SLOW_BYTES_PER_SECOND
            val stream = channel.openStream()
            var failure: Throwable? = null
            val writer = thread { failure = runCatching { stream.write(upload, 0, upload.size) }.exceptionOrNull() }
            network.awaitFullQueue()
            channel.ping()
            // The channel waits 10 seconds for the pong.
            Thread.sleep(11_000)
            assertNull(channel.failure)
            assertTrue(channel.isOpen)
            assertTrue(writer.isAlive, "the upload ended before the deadline of the pong")

            network.bytesPerSecond = Double.POSITIVE_INFINITY
            writer.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))
            assertFalse(writer.isAlive)
            assertNull(failure)
            channel.shutdown()
            computer.awaitClose()
            assertEquals(1000, computer.closeCode)
            assertEquals(upload.size, computer.received.size())
        } finally {
            network.cancel()
        }
    }

    @Test
    fun aNetworkThatDiesDuringAnUploadEndsTheSession() = runBlocking<Unit> {
        lateinit var network: SlowNetwork
        val channel = openChannel(Computer(reply = { null })) { SlowNetwork(it).also { slow -> network = slow } }
        try {
            network.bytesPerSecond = 0.0
            val stream = channel.openStream()
            val upload = ByteArray(1280 * 1024)
            var failure: Throwable? = null
            val writer = thread { failure = runCatching { stream.write(upload, 0, upload.size) }.exceptionOrNull() }
            network.awaitFullQueue()
            channel.ping()
            writer.join(TimeUnit.SECONDS.toMillis(15))
            assertFalse(writer.isAlive)
            assertIs<IOException>(failure)
            assertIs<SocketTimeoutException>(channel.failure)
            assertFalse(channel.isOpen)
        } finally {
            network.cancel()
        }
    }

    private suspend fun openChannel(
        computer: Computer,
        through: (E2eChannel) -> WebSocketListener = { it },
    ): E2eChannel {
        val psk = E2eKeys.psk(TOKEN, E2eKeys.keyId(key.publicKey))
        val channel = E2eChannel(E2ePhoneHandshake(key.publicKey, psk, E2eRoute.DIRECT, "test 1.0"))
        val request = okhttp3.Request.Builder().url(computer.server.url("/v1/e2e"))
            .header("Sec-WebSocket-Protocol", E2eChannel.SUBPROTOCOL)
            .build()
        OkHttpClient().newWebSocket(request, through(channel))
        channel.verified.await()
        return channel
    }
}
