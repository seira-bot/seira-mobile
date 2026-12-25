package bot.seira.companion.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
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
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient

private const val TOKEN = "synthetic-device-token"
private const val OTHER_TOKEN = "synthetic-other-token"
private const val RELAY = "relay1.seira.bot"

/** A session with a pinned computer: everything travels inside the encrypted session, and nothing beside it. */
class EncryptedSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val computers = mutableListOf<FakeComputer>()

    /** Every address that the phone's own HTTP client was asked for. */
    private val dialed = CopyOnWriteArrayList<String>()
    private val http = OkHttpClient.Builder().eventListener(object : EventListener() {
        override fun callStart(call: Call) {
            dialed += call.request().url.toString()
        }
    }).build()
    private val relays = ConcurrentHashMap<String, FakeComputer>()
    private val tokens = object : TokenStore {
        val held = ConcurrentHashMap<String, String>()
        override suspend fun save(connectionId: String, token: String) {
            held[connectionId] = token
        }
        override suspend fun read(connectionId: String): TokenStore.ReadResult =
            held[connectionId]?.let { TokenStore.ReadResult.Found(it) } ?: TokenStore.ReadResult.Missing
        override suspend fun remove(connectionId: String) {
            held.remove(connectionId)
        }
    }
    private val pushStore = InMemoryPushRegistrationStore()
    private val network = object : NetworkMonitor {
        @Volatile var isOnline: Boolean? = null
        override val changes = MutableSharedFlow<Unit>()
        override fun vpnActive(): Boolean? = null
        override fun online(): Boolean? = isOnline
    }

    private class Saved(@Volatile var registry: ConnectionRegistry) : ConnectionStore {
        override suspend fun load(): Connection? = registry.activeConnection
        override suspend fun save(connection: Connection) = error("the registry is written whole")
        override suspend fun clear() = error("the registry is written whole")
        override suspend fun loadRegistry() = ConnectionRegistryRestore(registry, migratedLegacyConnection = false)
        override suspend fun saveRegistry(registry: ConnectionRegistry) {
            this.registry = registry
        }
    }

    @AfterTest
    fun close() {
        scope.cancel()
        computers.forEach(FakeComputer::close)
    }

    private fun computer(
        token: String = TOKEN,
        pinned: E2eKeyPair = P256.generate(),
        transport: E2eKeyPair = pinned,
        isForger: Boolean = false,
        behindRelay: Boolean = false,
    ) = FakeComputer(token, pinned, transport, isForger, behindRelay).also { computers += it }

    private fun pairing(computer: FakeComputer, id: String = "c1", pin: String? = computer.pin) = Connection(
        id = id,
        name = "Computer",
        host = "127.0.0.1",
        port = computer.server.port,
        endpoints = listOf(computer.endpoint),
        transportPublicKey = pin,
        companionDeviceId = "device-1",
    )

    private fun session(vararg pairings: Connection, saved: Saved = Saved(registry(*pairings))): Session {
        pairings.forEach { tokens.held[it.id] = if (it.id == "c1") TOKEN else OTHER_TOKEN }
        return Session(
            scope = scope,
            connectionStore = saved,
            tokenStore = tokens,
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Phone" },
            httpClient = http,
            networkMonitor = network,
            routeChoiceFn = { CompanionClient.firstReachableRoute(it, http) },
            pushStore = pushStore,
            linkFn = { connection, token ->
                E2eLink.open(connection, token, "test 1.0", http) { relays.getValue(it).server.url("/v1/phone") }
            },
        )
    }

    private fun registry(vararg pairings: Connection) = ConnectionRegistry(pairings.toList(), pairings.first().id)

    private suspend fun Session.await(what: (Session.Status) -> Boolean): Session.Status =
        withTimeout(TestWaits.ASYNC_MS) { status.first(what) }

    private suspend fun Session.connectLive() {
        connect()
        await { it is Session.Status.Live }
    }

    private suspend fun eventually(condition: suspend () -> Boolean) = withTimeout(TestWaits.ASYNC_MS) {
        while (!condition()) delay(10)
    }

    private fun assertNothingOutside(computer: FakeComputer) {
        assertEquals(emptyList(), computer.plain.map { it.path })
        assertTrue(computer.outside.none { TOKEN in it.headers.toString() || OTHER_TOKEN in it.headers.toString() })
        assertTrue(dialed.all { it.endsWith("/v1/e2e") || it.endsWith("/v1/phone") }, dialed.toString())
    }

    @Test
    fun theWholeSessionTravelsInOneLink() = runBlocking<Unit> {
        val computer = computer()
        computer.answers["POST /api/files"] = """{"path":"/files/a.txt","name":"a.txt","mime":"text/plain","bytes":3000000}"""
        computer.answers["POST /api/threads/t1/messages/m1/file"] = "x".repeat(3_000_000)
        computer.answers["POST /api/bots/b1/browser/action"] = "{}"
        val session = session(pairing(computer))
        session.applyPushToken("push-token")
        session.connectLive()

        val upload = ByteArray(3_000_000) { (it % 251).toByte() }
        session.withShareClient("c1") { it.uploadFile(upload, "a.txt", "text/plain") }
        assertEquals(3_000_000, session.downloadFile("t1", "m1", "/files/b.txt")?.data?.size)
        val browser = assertNotNull(session.browserLive())
        assertEquals(BrowserLiveMessage.Ready("viewer-1"), withTimeout(TestWaits.ASYNC_MS) { browser.live("b1").first() })
        browser.action("b1", "viewer-1", buildJsonObject { })
        eventually { pushStore.accepted("c1") != null }
        eventually { computer.inside.any { it.path == "/api/companion/endpoints" } }

        val paths = computer.inside.map { "${it.method} ${it.path}" }
        for (expected in listOf(
            "GET /api/events", "GET /api/bots", "POST /api/files", "POST /api/threads/t1/messages/m1/file",
            "GET /api/bots/b1/browser/live", "POST /api/bots/b1/browser/action", "PUT /api/push/device",
        )) {
            assertTrue(expected in paths, "$expected is missing in $paths")
        }
        assertContentEquals(upload, computer.inside.single { it.path == "/api/files" }.body)
        assertTrue(computer.inside.all { it.authorization == "Bearer $TOKEN" })
        assertEquals(1, computer.sessionCount)
        assertNothingOutside(computer)
    }

    @Test
    fun aLostLinkComesBack() = runBlocking<Unit> {
        val computer = computer()
        val session = session(pairing(computer))
        session.connectLive()
        computer.sessions.single().drop()
        assertEquals(
            Session.Status.Offline(Session.LOST_CONNECTION_MESSAGE),
            session.await { it is Session.Status.Offline },
        )
        session.await { it is Session.Status.Live }
        assertEquals(2, computer.sessionCount)
        assertNothingOutside(computer)
    }

    @Test
    fun aRequestWithoutAStreamOpensTheLinkItself() = runBlocking<Unit> {
        val computer = computer()
        val session = session(pairing(computer))
        session.awaitRestored()
        session.withShareClient("c1") { it.fleet() }
        assertEquals("/api/bots", computer.inside.single().path)

        session.connectLive()
        session.disconnect()
        computer.sessions.single().drop()
        assertTrue(computer.sessions.single().closed.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS))
        eventually { runCatching { session.withShareClient("c1") { it.fleet() } }.isSuccess }
        assertEquals(2, computer.sessionCount)
        assertNothingOutside(computer)
    }

    @Test
    fun aComputerWithoutThePinnedKeyGetsNothing() = runBlocking<Unit> {
        val stranger = computer(transport = P256.generate())
        val session = session(pairing(stranger))
        session.connect()
        session.await { it is Session.Status.Unauthorized }
        assertFalse(session.computerNotVerified.value, "an honest computer that does not know the phone says so")
        assertEquals(emptyList(), stranger.inside.toList())
        assertNothingOutside(stranger)
    }

    @Test
    fun aComputerThatForgesItsAnswerStopsTheSessionUntilThePersonAsksAgain() = runBlocking<Unit> {
        val forger = computer(isForger = true)
        val relay = computer(pinned = P256.generate(), behindRelay = true)
        relays[RELAY] = relay
        val route = E2eRelayRoute(ByteArray(E2eKeys.HOST_ID_BYTES).base64Url(), listOf(RELAY))
        val session = session(pairing(forger).copy(relayRoute = route))
        session.connect()
        session.await { it is Session.Status.Unauthorized }
        assertTrue(session.computerNotVerified.value)

        val error = assertFailsWith<APIError.Transport> { session.withShareClient("c1") { it.fleet() } }
        assertIs<ComputerNotVerifiedException>(error.cause)
        delay(TestWaits.QUIET_MS * 2)
        assertEquals(1, forger.sessionCount, "neither the stream nor a request dials again")

        session.refresh()
        assertEquals(2, forger.sessionCount)
        assertTrue(session.computerNotVerified.value)
        assertEquals(emptyList(), forger.inside.toList())
        assertEquals(0, relay.sessionCount)
        assertNothingOutside(forger)
    }

    @Test
    fun aPairingSavedBeforeThisVersionMovesOverWithoutANewPairing() = runBlocking<Unit> {
        val computer = computer()
        val saved = CompanionJson.decodeFromString<Connection>(
            """{"id":"c1","name":"Computer","host":"127.0.0.1","port":${computer.server.port},""" +
                """"companionDeviceId":"device-1","transportPublicKey":"${computer.pin}","transportPinSettled":true}""",
        )
        val session = session(saved)
        session.connectLive()
        assertEquals(1, computer.sessionCount)
        assertNothingOutside(computer)
    }

    @Test
    fun aPairingWithoutAPinMovesOverAsSoonAsItLearnsTheKey() = runBlocking<Unit> {
        val computer = computer()
        val saved = Saved(registry(pairing(computer, pin = null)))
        tokens.held["c1"] = TOKEN
        val session = session(saved = saved)
        session.connect()
        eventually { computer.sessionCount == 1 }
        val plainRequests = computer.plain.size
        session.await { it is Session.Status.Live }
        session.withShareClient("c1") { it.fleet() }
        assertEquals(computer.pin, saved.registry.activeConnection?.transportPublicKey)
        assertEquals(plainRequests, computer.plain.size, "nothing is plain after the first encrypted session")
        assertTrue(computer.inside.any { it.path == "/api/events" })
    }

    @Test
    fun aPairingWithoutAPinAndAServerPairingStayAsTheyAre() = runBlocking<Unit> {
        val computer = computer()
        computer.answers["GET /api/companion/endpoints"] = """{"serverName":"Computer","endpoints":[]}"""
        val session = session(pairing(computer, pin = null).copy(transportPinSettled = true))
        session.connectLive()
        session.withShareClient("c1") { it.fleet() }
        assertEquals(0, computer.sessionCount)
        assertTrue(computer.plain.any { it.path == "/api/bots?messages=50" && it.getHeader("Authorization") != null })
        assertFalse(pairing(computer).copy(serverEnvironmentId = "env").needsEncryptedSession)
    }

    @Test
    fun aHostedRouteIsNeverDialedForAPinnedPairing() = runBlocking<Unit> {
        val computer = computer()
        val hosted = checkNotNull(
            CompanionEndpoint.create("https://127.0.0.1:${computer.server.port}", CompanionEndpointKind.HOSTED, 0),
        )
        val session = session(pairing(computer).copy(activeEndpoint = hosted, endpoints = listOf(hosted)))
        session.connect()
        assertEquals(
            Session.Status.Offline(Session.NO_ENCRYPTED_ROUTE_MESSAGE),
            session.await { it is Session.Status.Offline },
        )
        assertFailsWith<APIError> { session.withShareClient("c1") { it.fleet() } }
        assertEquals(emptyList(), dialed.toList())
        assertEquals(0, computer.outside.size)
    }

    @Test
    fun aClientOutsideTheSessionCannotCarryTheBearerOfAPinnedPairing() = runBlocking<Unit> {
        val computer = computer()
        val client = CompanionClient(pairing(computer), TOKEN, http)
        assertFailsWith<APIError.BadUrl> { client.fleet() }
        assertFailsWith<APIError.BadUrl> { client.events(null).first() }
        assertNull(client.browserLive())

        val plain = CompanionClient(pairing(computer, pin = null), TOKEN, http)
        plain.stop()
        assertFailsWith<APIError.Transport> { plain.fleet() }
        assertEquals(emptyList(), dialed.toList())
    }

    @Test
    fun aRemovalInsideTheSessionEndsAccess() = runBlocking<Unit> {
        val computer = computer()
        val session = session(pairing(computer))
        session.connectLive()
        computer.sessions.single().removePhone()
        session.await { it is Session.Status.Unauthorized }
        assertFalse(session.computerNotVerified.value)
        val error = assertFailsWith<APIError.Status> { session.withShareClient("c1") { it.fleet() } }
        assertTrue(error.isUnauthorized)
        assertEquals(1, computer.sessionCount)
    }

    @Test
    fun awayFromHomeTheRelayCarriesTheSession() = runBlocking<Unit> {
        val key = P256.generate()
        val home = computer(pinned = key)
        val away = computer(pinned = key, behindRelay = true)
        home.server.shutdown()
        relays[RELAY] = away
        val route = E2eRelayRoute(ByteArray(E2eKeys.HOST_ID_BYTES).base64Url(), listOf(RELAY))
        val session = session(pairing(home).copy(relayRoute = route))
        session.connectLive()
        session.withShareClient("c1") { it.fleet() }
        assertEquals(1, away.sessionCount)
        assertTrue(away.inside.all { it.authorization == "Bearer $TOKEN" })
        assertNothingOutside(away)
    }

    @Test
    fun aNetworkChangeOpensANewLink() = runBlocking<Unit> {
        val computer = computer()
        val session = session(pairing(computer))
        session.connectLive()
        eventually { network.changes.subscriptionCount.value > 0 }
        network.changes.emit(Unit)
        eventually { computer.sessionCount == 2 }
        session.await { it is Session.Status.Live }
        assertNothingOutside(computer)
    }

    @Test
    fun anotherSavedComputerGetsItsOwnLinkForAShare() = runBlocking<Unit> {
        val first = computer()
        val second = computer(token = OTHER_TOKEN)
        val session = session(pairing(first), pairing(second, id = "c2"))
        session.connectLive()
        session.withPairedShareClient("c2") { it.fleet() }
        assertEquals("Bearer $OTHER_TOKEN", second.inside.single().authorization)
        assertTrue(second.sessions.single().closed.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS))
        assertNothingOutside(first)
        assertNothingOutside(second)
    }

    @Test
    fun removingAPairingUnregistersPushInsideASessionAndEndsIt() = runBlocking<Unit> {
        val first = computer()
        val second = computer(token = OTHER_TOKEN)
        pushStore.save("c1", "signature")
        pushStore.save("c2", "signature")
        val session = session(pairing(first), pairing(second, id = "c2"))
        session.connectLive()
        for ((id, computer) in listOf("c2" to second, "c1" to first)) {
            session.forgetConnection(id)
            eventually { computer.inside.any { it.method == "DELETE" && it.path == "/api/push/device" } }
            assertTrue(
                computer.sessions.single().closed.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS),
            )
            assertNothingOutside(computer)
        }
    }

    @Test
    fun theReasonTellsThePersonWhatToDo() = runBlocking<Unit> {
        val computer = computer()
        computer.server.shutdown()
        val session = session(pairing(computer))
        session.connect()
        val unreachable = assertIs<Session.Status.Offline>(session.await { it is Session.Status.Offline })
        assertTrue("isn't answering on port ${computer.server.port}" in unreachable.message, unreachable.message)

        network.isOnline = false
        session.refresh()
        assertEquals(
            Session.Status.Offline(Session.PHONE_OFFLINE_MESSAGE),
            session.await { it == Session.Status.Offline(Session.PHONE_OFFLINE_MESSAGE) },
        )

        network.isOnline = true
        val local = pairing(computer).copy(
            relayRoute = E2eRelayRoute(ByteArray(E2eKeys.HOST_ID_BYTES).base64Url(), listOf(RELAY), localOnly = true),
        )
        val restricted = session(local)
        restricted.connect()
        assertEquals(
            Session.Status.Offline(Session.LOCAL_ONLY_MESSAGE),
            restricted.await { it is Session.Status.Offline },
        )
    }

    @Test
    fun callersThatWaitTogetherShareOneAttempt() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        var dials = 0
        val transport = E2eTransport(pairing(computer()), TOKEN) { _, _ ->
            dials += 1
            release.await()
            throw IOException("no route")
        }
        val callers = List(5) { async(Dispatchers.Default) { runCatching { transport.open() }.exceptionOrNull()?.message } }
        delay(TestWaits.QUIET_MS)
        release.complete(Unit)
        assertEquals(List(5) { "no route" }, callers.awaitAll())
        assertEquals(1, dials)
        runCatching { transport.open() }
        assertEquals(2, dials)
    }

    @Test
    fun aRelayThatAskedForAWaitIsLeftAloneButDirectRoutesAreNot() = runBlocking<Unit> {
        var now = 0L
        val busy = RelayException(RelayException.Reason.BUSY, retryInMillis = Long.MAX_VALUE)
        val relayDials = mutableListOf<Boolean>()
        val route = E2eRelayRoute(ByteArray(E2eKeys.HOST_ID_BYTES).base64Url(), listOf(RELAY))
        val transport = E2eTransport(pairing(computer()).copy(relayRoute = route), TOKEN, clock = { now }) { connection, _ ->
            relayDials += connection.relayRoute != null
            throw if (connection.relayRoute != null) busy else IOException("no direct route")
        }
        assertSame(busy, runCatching { transport.open() }.exceptionOrNull().original())
        assertSame(busy, runCatching { transport.open() }.exceptionOrNull().original())
        now += 300_000L * 1_000_000
        runCatching { transport.open() }
        assertEquals(listOf(true, false, true), relayDials)
    }

    @Test
    fun aRetiredTransportOpensNothingAndFollowsOnlyItsOwnComputer() = runBlocking<Unit> {
        val computer = computer()
        val transport = E2eTransport(pairing(computer), TOKEN) { connection, token ->
            E2eLink.open(connection, token, "test 1.0")
        }
        val other = pairing(computer()).copy(name = "Other")
        transport.follow(other)
        assertEquals("Computer", transport.pairing.name)
        transport.follow(pairing(computer).copy(name = "Renamed"))
        assertEquals("Renamed", transport.pairing.name)

        val link = transport.open()
        transport.retire()
        assertSame(link, transport.open(), "work in progress ends on the link that it started on")
        transport.close()
        assertFalse(link.isOpen)
        assertFailsWith<IOException> { transport.open() }
        assertEquals(1, computer.sessionCount)
    }

    @Test
    fun aLinkThatNobodyUsesEnds() = runBlocking<Unit> {
        val computer = computer()
        val transport = E2eTransport(pairing(computer), TOKEN) { connection, token ->
            E2eLink.open(connection, token, "test 1.0")
        }
        val link = transport.open()
        val stream = link.channel.openStream()
        repeat(2) { link.channel.ping() }
        assertTrue(link.isOpen, "a stream keeps the link")
        stream.close()
        transport.open()
        link.channel.ping()
        assertTrue(link.isOpen, "a caller that was just given the link still finds it")
        link.channel.ping()
        assertFalse(link.isOpen)
        assertTrue(transport.open().isOpen)
        assertEquals(2, computer.sessionCount)
        transport.close()
    }

    /** Coroutines can copy an exception to add a stack trace. The first one is then its cause. */
    private fun Throwable?.original(): Throwable? = this?.let { if (it is RelayException && it.cause is RelayException) it.cause else it }
}
