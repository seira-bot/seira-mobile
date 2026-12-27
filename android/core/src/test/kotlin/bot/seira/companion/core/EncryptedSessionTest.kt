package bot.seira.companion.core

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

private const val TOKEN = "synthetic-device-token"
private const val OTHER_TOKEN = "synthetic-other-token"
private const val RELAY = "relay1.seira.bot"

private const val MARK_READ = "/api/bots/b1/read"
private const val ROUTE = "/api/phones/self/workspaces"
private const val OPERATION = "0123456789abcdef0123456789abcdef"

/** Shorter than one ping interval, so a link that only ended because nobody used it comes too late. */
private const val BEFORE_IDLE_END_MS = TestWaits.ASYNC_MS / 6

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

    private class Saved(
        @Volatile var registry: ConnectionRegistry,
        /** Runs in each save that brings a pin, before it is written. */
        private val onPin: suspend () -> Unit = {},
    ) : ConnectionStore {
        override suspend fun load(): Connection? = registry.activeConnection
        override suspend fun save(connection: Connection) = error("the registry is written whole")
        override suspend fun clear() = error("the registry is written whole")
        override suspend fun loadRegistry() = ConnectionRegistryRestore(registry, migratedLegacyConnection = false)
        override suspend fun saveRegistry(registry: ConnectionRegistry) {
            if (registry.activeConnection?.transportPublicKey != null) onPin()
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

    private suspend fun Session.markRead() = withShareClient("c1") { it.markBotRead("b1") }

    /** Requests of [markRead], which nothing else in the session makes. */
    private fun marksInside(computer: FakeComputer) = computer.inside.count { it.path == MARK_READ }

    /** The requests of [markRead] that left in plain, and each plain stream after the first one. */
    private fun plainAfterThePin(computer: FakeComputer): List<String?> =
        computer.plain.map { it.path }.filter { it == MARK_READ } +
            computer.plain.map { it.path }.filter { it.orEmpty().startsWith("/api/events") }.drop(1)

    @Test
    fun aSaveThatFailsDoesNotKeepThePlainRoute() = runBlocking<Unit> {
        val computer = computer().also { it.answers["POST $MARK_READ"] = "{}" }
        val saved = Saved(registry(pairing(computer, pin = null)), onPin = { throw IOException("disk full") })
        tokens.held["c1"] = TOKEN
        val session = session(saved = saved)
        session.connect()
        eventually { session.connection.value?.transportPublicKey != null }
        session.markRead()
        eventually { computer.inside.any { it.path == "/api/events" } }
        session.disconnect()
        session.connect()
        session.markRead()
        eventually { computer.inside.count { it.path == "/api/events" } >= 2 }
        assertEquals(2, marksInside(computer))
        assertEquals(emptyList(), plainAfterThePin(computer))
    }

    @Test
    fun aSaveThatIsSlowOrCancelledDoesNotKeepThePlainRoute() = runBlocking<Unit> {
        val computer = computer().also { it.answers["POST $MARK_READ"] = "{}" }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val saved = Saved(registry(pairing(computer, pin = null)), onPin = {
            entered.complete(Unit)
            release.await()
        })
        tokens.held["c1"] = TOKEN
        val session = session(saved = saved)
        session.connect()
        withTimeout(TestWaits.ASYNC_MS) { entered.await() }
        withTimeout(TestWaits.ASYNC_MS) { session.markRead() }
        assertEquals(1, marksInside(computer))

        session.disconnect()
        release.complete(Unit)
        eventually { saved.registry.activeConnection?.transportPublicKey == computer.pin }
        session.connectLive()
        session.markRead()
        assertEquals(2, marksInside(computer))
        assertEquals(emptyList(), plainAfterThePin(computer))
    }

    @Test
    fun workThatHoldsThePlainClientStopsWhenThePairingLearnsItsKey() = runBlocking<Unit> {
        val computer = computer().also { it.answers["POST $MARK_READ"] = "{}" }
        tokens.held["c1"] = TOKEN
        val session = session(saved = Saved(registry(pairing(computer, pin = null))))
        session.awaitRestored()
        val used = mutableListOf<CompanionClient>()
        session.withShareClient("c1") { client ->
            used += client
            if (used.size == 1) {
                session.connect()
                eventually { session.connection.value?.transportPublicKey != null }
            }
            client.markBotRead("b1")
        }
        assertEquals(listOf(false, true), used.map { it.transport != null })
        assertEquals(1, marksInside(computer))
        assertEquals(emptyList(), plainAfterThePin(computer))
    }

    @Test
    fun workThatHoldsAnOlderPlainClientMovesIntoTheSessionToo() = runBlocking<Unit> {
        val computer = computer().also { it.answers["POST $MARK_READ"] = "{}" }
        computer.answers["GET /api/health"] = """{"app":"${DesktopWireIds.SERVER_APP_IDS.first()}"}"""
        val gone = computer().also { it.server.shutdown() }
        tokens.held["c1"] = TOKEN
        val unpinned = pairing(computer, pin = null).copy(endpoints = listOf(computer.endpoint, gone.endpoint))
        val session = session(saved = Saved(registry(unpinned)))
        session.awaitRestored()
        val used = mutableListOf<CompanionClient>()
        session.withShareClient("c1") { client ->
            used += client
            if (used.size == 1) {
                session.connect()
                eventually { session.connection.value?.transportPublicKey != null }
            }
            client.markBotRead("b1")
        }
        assertTrue(computer.plain.any { it.path == "/api/health" }, "the route choice replaced the first client")
        assertEquals(listOf(false, true), used.map { it.transport != null })
        assertEquals(1, marksInside(computer))
        assertEquals(emptyList(), plainAfterThePin(computer))
    }

    @Test
    fun aShareToAnotherComputerFollowsTheKeyOfThatComputer() = runBlocking<Unit> {
        val first = computer()
        val second = computer(token = OTHER_TOKEN).also { it.answers["POST $MARK_READ"] = "{}" }
        val session = session(pairing(first), pairing(second, id = "c2", pin = null))
        session.connectLive()
        assertFailsWith<APIError.Transport> {
            session.withPairedShareClient("c2") { client ->
                client.markBotRead("b1")
                session.activateComputer("c2")
                eventually { session.connection.value?.let { it.id == "c2" && it.needsEncryptedSession } == true }
                client.markBotRead("b1")
            }
        }
        assertEquals(1, second.plain.count { it.path == MARK_READ }, "only the request before the key")
        session.withPairedShareClient("c2") { it.markBotRead("b1") }
        assertEquals(1, marksInside(second))
    }

    @Test
    fun aRemovedPairingDoesNotGoBackToThePlainRoute() = runBlocking<Unit> {
        val computer = computer().also { it.answers["POST $MARK_READ"] = "{}" }
        tokens.held["c1"] = TOKEN
        val session = session(saved = Saved(registry(pairing(computer, pin = null))))
        session.awaitRestored()
        assertFailsWith<APIError.Transport> {
            session.withShareClient("c1") { client ->
                session.connect()
                eventually { session.connection.value?.transportPublicKey != null }
                session.signOutAndAwait()
                client.markBotRead("b1")
            }
        }
        assertEquals(emptyList(), plainAfterThePin(computer))
    }

    @Test
    fun aServerPairingThatReplacesAPinnedPairingSendsItsRequests() = runBlocking<Unit> {
        val computer = computer()
        val environment = """{"environmentId":"env-1","label":"Server"}"""
        computer.answers["GET /.well-known/openmausbot/environment"] = environment
        computer.answers["POST /api/auth/pair"] =
            """{"token":"$OTHER_TOKEN","session":{"id":"s1","label":"Phone","scopes":["client"]},"environment":$environment}"""
        computer.answers["POST $MARK_READ"] = "{}"
        val session = session(pairing(computer))
        session.awaitRestored()
        assertTrue(session.connections.value.single().needsEncryptedSession)

        session.pair(assertNotNull(Connection.parse("http://127.0.0.1:${computer.server.port}")), "ABCDEFGHJKLM")
        val server = session.connections.value.single()
        assertEquals("c1", server.id)
        assertEquals("env-1", server.serverEnvironmentId)
        session.markRead()
        val sent = computer.plain.single { it.path == MARK_READ }
        assertEquals("Bearer $OTHER_TOKEN", sent.getHeader("Authorization"))
    }

    @Test
    fun aPinnedPairingWithSeveralRoutesIsNotProbedInPlain() = runBlocking<Unit> {
        val computer = computer()
        val gone = computer().also { it.server.shutdown() }
        val session = session(pairing(computer).copy(endpoints = listOf(computer.endpoint, gone.endpoint)))
        assertEquals(2, session.also { it.awaitRestored() }.connection.value?.orderedEndpoints?.size)
        session.connectLive()
        assertNothingOutside(computer)
    }

    @Test
    fun aCredentialTravelsInsideTheSessionOnTheLocalNetwork() = runBlocking<Unit> {
        val computer = computer()
        computer.answers["POST /api/bots/b1/secret-cards/m1/provide"] = """{"provided":true,"resumed":false}"""
        val secretKey = P256.generate().publicKey.base64Url()
        val session = session(pairing(computer).copy(activeEndpoint = computer.endpoint, secretPublicKey = secretKey))
        session.connectLive()
        assertEquals(CompanionEndpointKind.LAN, session.connection.value?.activeEndpoint?.kind)
        session.provideCredential(session.prepareCredential("synthetic-credential", secretChat, secretCard))
        val sent = computer.inside.single { it.path.endsWith("/provide") }
        assertFalse("synthetic-credential" in sent.body.decodeToString())
        assertNothingOutside(computer)

        val unpinned = computer()
        unpinned.answers["GET /api/companion/endpoints"] = """{"serverName":"Computer","endpoints":[]}"""
        val plain = session(
            pairing(unpinned, pin = null).copy(
                activeEndpoint = unpinned.endpoint, secretPublicKey = secretKey, transportPinSettled = true,
            ),
        )
        plain.connectLive()
        val refused = assertFailsWith<PhoneSecretException> {
            plain.prepareCredential("synthetic-credential", secretChat, secretCard)
        }
        assertEquals(PhoneSecretException.Reason.INSECURE_TRANSPORT, refused.reason)
    }

    private val secretChat = Chat.BotChat(
        Bot(
            id = "b1", threadId = "t1", name = "Mochi", title = "", description = "", notifications = true,
            color = "green", unread = false, modelSelection = ModelSelection("i", "m"), createdAt = 0.0,
        ),
    )
    private val secretCard = Message(
        "m1", Message.Role.BOT, Message.Kind.SECRET, 1.0,
        secret = SecretRequestCardData(target = "ttsKey", requestKey = "request-1", label = "Voice key"),
    )

    private suspend fun assertEndsAtOnce(computer: FakeComputer, action: suspend () -> Unit) {
        val link = computer.sessions.single()
        action()
        val hasEnded = withContext(Dispatchers.IO) { link.closed.await(BEFORE_IDLE_END_MS, TimeUnit.MILLISECONDS) }
        assertTrue(hasEnded, "the link stayed open")
    }

    @Test
    fun removingAPairingEndsItsLinkAtOnce() = runBlocking<Unit> {
        for (remove in listOf<suspend (Session) -> Unit>({ it.forgetConnection("c1") }, { it.signOutAndAwait() })) {
            val computer = computer()
            val session = session(pairing(computer))
            session.connectLive()
            assertEndsAtOnce(computer) { remove(session) }
        }
    }

    @Test
    fun anEditedAddressEndsTheOldLinkAtOnce() = runBlocking<Unit> {
        val key = P256.generate()
        val old = computer(pinned = key)
        val new = computer(pinned = key)
        val session = session(pairing(old))
        session.connectLive()
        assertEndsAtOnce(old) { assertTrue(session.updateAddressAndAwait("127.0.0.1:${new.server.port}")) }
        eventually { new.inside.any { it.path == "/api/events" } }
        assertNothingOutside(new)
    }

    @Test
    fun aDialThatFinishesAfterTheTransportRetiredIsClosed() = runBlocking<Unit> {
        val computer = computer()
        val opened = CompletableDeferred<E2eLink>()
        val release = CompletableDeferred<Unit>()
        val transport = E2eTransport(pairing(computer), TOKEN) { connection, token ->
            E2eLink.open(connection, token, "test 1.0").also {
                opened.complete(it)
                release.await()
            }
        }
        val caller = async(Dispatchers.Default) { runCatching { transport.open() } }
        val link = withTimeout(TestWaits.ASYNC_MS) { opened.await() }
        transport.retire()
        release.complete(Unit)
        assertIs<IOException>(caller.await().exceptionOrNull())
        assertFalse(link.isOpen)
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

        assertEquals(emptyList(), dialed.toList())
    }

    @Test
    fun aClientThatEndedSendsNothingOfAnyKind() = runBlocking<Unit> {
        val computer = computer()
        val client = CompanionClient(pairing(computer, pin = null), TOKEN, http)
        val browser = assertNotNull(client.browserLive())
        client.endWhen { true }
        for (request in listOf<suspend () -> Unit>(
            { client.fleet() },
            { client.events(null).first() },
            { client.uploadFile(ByteArray(1), "a.txt", "text/plain") },
            { client.downloadFile("t1", "m1", "/files/b.txt") },
            { browser.live("b1").first() },
            { browser.action("b1", "viewer-1", buildJsonObject { }) },
        )) {
            assertEquals("Lost the connection.", assertFailsWith<APIError.Transport> { request() }.message)
        }
        assertEquals(0, computer.server.requestCount)
    }

    @Test
    fun aClientThatEndsDuringARequestDoesNotFollowItsRedirect() = runBlocking<Unit> {
        val hasEnded = AtomicBoolean(false)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                hasEnded.set(true)
                return MockResponse().setResponseCode(307).setHeader("Location", "/moved")
            }
        }
        server.use {
            it.start()
            val client = CompanionClient(Connection(name = "Computer", host = "127.0.0.1", port = it.port), TOKEN, http)
            client.endWhen(hasEnded::get)
            assertFailsWith<APIError.Transport> { client.fleet() }
            assertEquals(1, it.requestCount)
        }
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

    /** The workspaces of [computer]. The switch that a phone starts waits until [isDone] or [isCancelled] says so. */
    private class Workspaces(private val computer: FakeComputer, private val key: E2eKeyPair) {
        @Volatile var isDone = true
        @Volatile var isStarted = false
        @Volatile var signer = key
        @Volatile var isAllowed = true

        /** Runs when the phone asks for the switch, before the answer. */
        @Volatile var onStart: () -> Unit = {}

        /** The person picks the first workspace on the computer. */
        fun goHome() {
            isStarted = false
        }

        /** The phone cancelled its switch. */
        @Volatile var isCancelled = false

        private val isOpen get() = isStarted && isDone
        private val isWaiting get() = isStarted && !isDone && !isCancelled
        private val list get() = """[{"id":"home","environmentId":"env-home","current":${!isOpen}},""" +
            """{"id":"work","environmentId":"env-work","current":$isOpen,""" +
            """"state":"${if (isWaiting) "waiting" else "ready"}"}]"""
        private val state get() = if (isCancelled) "cancelled" else if (isDone) "done" else "pending"
        private val switch get() =
            """{"id":"$OPERATION","workspaceId":"work","environmentId":"env-work","state":"$state"""" +
                (if (isWaiting) ""","canCancel":true}""" else "}")

        fun answer(request: FakeComputer.Seen): Pair<Int, String>? = when ("${request.method} ${request.path}") {
            "GET /api/bots" -> 200 to """{"bots":[${bot(if (isOpen) "work-bot" else "home-bot")}],"groups":[]}"""
            "GET $ROUTE" -> 200 to
                if (isAllowed) """{"workspaces":$list}""" else """{"workspaces":[{"id":"home","current":true}]}"""
            "POST $ROUTE/switch/$OPERATION/cancel" -> {
                isCancelled = isWaiting
                200 to """{"workspaces":$list,"switch":$switch}"""
            }
            "POST $ROUTE/switch" -> {
                isStarted = true
                if (request.body.decodeToString() == """{"id":"work","now":true}""") isDone = true
                onStart()
                200 to """{"workspaces":$list,"switch":$switch}"""
            }
            "GET $ROUTE/switch/$OPERATION" -> if (!isAllowed) 403 to "{}" else 200 to """{"switch":$switch}"""
            "POST $ROUTE/switch/$OPERATION/proof" -> 200 to proof(request)
            else -> null
        }

        private fun proof(request: FakeComputer.Seen): String {
            val nonce = CompanionJson.decodeFromString<Map<String, String>>(request.body.decodeToString()).getValue("nonce")
            val bytes = checkNotNull(PhoneSecretCrypto.canonicalBase64Url(nonce))
            val hash = computer.sessions.last().handshakeHash
            val challenge = E2eSwitchChallenge(key.publicKey, hash, "device-1", { 0 }, bytes)
            val fields =
                PhoneWorkspaceSwitchProof(1, OPERATION, "home", "env-home", "work", "env-work", 1_000, 121_000, "")
            return CompanionJson.encodeToString(PhoneWorkspaceSwitchProofAnswer(challenge.signed(fields, signer.privateKey)))
        }

        private fun bot(id: String): String = CompanionJson.encodeToString(
            Bot(
                id = id, threadId = "t-$id", name = id, title = "", description = "", notifications = true,
                color = "green", unread = false, modelSelection = ModelSelection("i", "m"), createdAt = 0.0,
            ),
        )
    }

    private fun picker(session: Session) = WorkspacePickerModel("c1", session.workspaceSource) { session.connection.value?.id }

    private fun Session.botIds() = state.value.bots.map { it.id }

    @Test
    fun aTapOpensAWorkspaceAndTheChatsOfTheOldOneAreGone() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        computer.reply = Workspaces(computer, key)::answer
        val session = session(pairing(computer))
        session.connectLive()
        assertEquals(listOf("home-bot"), session.botIds())
        val picker = picker(session)
        picker.refresh()
        assertTrue(picker.state.value.canOpen)

        assertTrue(picker.open("work"))
        assertEquals("work", picker.state.value.current?.id)
        assertFalse("home-bot" in session.botIds())
        eventually { session.botIds() == listOf("work-bot") }
        session.await { it is Session.Status.Live }
        picker.refresh()
        assertEquals(1, session.workspaceEpoch.value)
        assertEquals(1, computer.sessionCount, "the link stays open")
        assertTrue(computer.inside.single { it.path.endsWith("/proof") }.authorization == null)
        assertNothingOutside(computer)
    }

    @Test
    fun aSwitchThatWaitsOpensOnceAlsoAfterTheScreenWasLeft() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key).also { it.isDone = false }
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        val left = picker(session)
        left.refresh()
        assertFalse(left.open("work"))
        assertTrue(left.state.value.polling)
        assertEquals(0, session.workspaceEpoch.value)

        val next = picker(session)
        next.refresh()
        assertTrue(next.state.value.polling, "a new screen follows the switch too")
        assertEquals(listOf("home-bot"), session.botIds())
        workspaces.isDone = true
        next.refresh()
        assertEquals("work", next.state.value.current?.id)
        assertFalse(next.state.value.polling)
        eventually { session.botIds() == listOf("work-bot") }
        next.refresh()
        assertEquals(1, session.workspaceEpoch.value)
        assertNothingOutside(computer)
    }

    @Test
    fun openNowAndCancelGoThroughTheEncryptedSession() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key).also { it.isDone = false }
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        val picker = picker(session)
        picker.refresh()
        assertFalse(picker.open("work"))
        assertTrue(picker.state.value.canCancel)
        assertFalse(picker.cancel("work"))
        assertEquals(WorkspaceNotice.CANCELLED, picker.state.value.notice)
        assertEquals(0, session.workspaceEpoch.value)

        workspaces.isCancelled = false
        assertFalse(picker.open("work"))
        assertTrue(picker.open("work", now = true))
        assertEquals("work", picker.state.value.current?.id)
        assertEquals(1, session.workspaceEpoch.value)
        assertNothingOutside(computer)
    }

    @Test
    fun aSwitchThatWaitsEndsWhenTheComputerTakesThePermissionAway() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key).also { it.isDone = false }
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        val picker = picker(session)
        picker.refresh()
        picker.open("work")
        assertEquals("work", picker.state.value.opening)
        workspaces.isAllowed = false
        picker.refresh()
        assertEquals(WorkspaceNotice.NOT_ALLOWED, picker.state.value.notice)
        assertFalse(picker.state.value.polling)
    }

    @Test
    fun aSecondSwitchToTheSameWorkspaceReloadsAgain() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key)
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        val source = session.workspaceSource
        assertEquals(WorkspaceSwitchResult.Switched("env-work"), source.openWorkspace("c1", "work"))
        assertEquals(1, session.workspaceEpoch.value)
        workspaces.goHome()
        assertEquals(WorkspaceSwitchResult.Switched("env-work"), source.openWorkspace("c1", "work"))
        assertEquals(2, session.workspaceEpoch.value)
    }

    @Test
    fun aSwitchThatFinishesAfterTheAppLeftTheScreenStartsNoStream() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key)
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        workspaces.onStart = session::disconnect
        assertEquals(WorkspaceSwitchResult.Switched("env-work"), session.workspaceSource.openWorkspace("c1", "work"))
        assertIs<Session.Status.Offline>(session.status.value)
        assertTrue(session.botIds().isEmpty())
        assertEquals(1, computer.inside.count { it.path == "/api/events" })
        session.connectLive()
        eventually { session.botIds() == listOf("work-bot") }
    }

    @Test
    fun aChangeThatTheListShowedFirstReloadsOnce() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        val workspaces = Workspaces(computer, key).also { it.isDone = false }
        computer.reply = workspaces::answer
        val session = session(pairing(computer))
        session.connectLive()
        assertIs<WorkspaceSwitchResult.Waiting>(session.workspaceSource.openWorkspace("c1", "work"))
        session.workspaceSource.workspaceChanged("c1", "env-work")
        workspaces.isDone = true
        assertEquals(WorkspaceSwitchResult.Switched("env-work"), session.workspaceSource.finishSwitch("c1"))
        assertNull(session.workspaceSource.finishSwitch("c1"))
        assertEquals(1, session.workspaceEpoch.value)
    }

    @Test
    fun aSwitchWithoutAValidProofReloadsNothingByItself() = runBlocking<Unit> {
        val key = P256.generate()
        val computer = computer(pinned = key)
        computer.reply = Workspaces(computer, key).also { it.signer = P256.generate() }::answer
        val session = session(pairing(computer))
        session.connectLive()
        assertEquals(
            WorkspaceSwitchResult.Rejected(WorkspaceSwitchOutcome.Reason.VERIFICATION_FAILED),
            session.workspaceSource.openWorkspace("c1", "work"),
        )
        assertEquals(0, session.workspaceEpoch.value)
    }

    @Test
    fun aPairingWithoutAPinnedKeyOnlyShowsItsWorkspaces() = runBlocking<Unit> {
        val computer = computer()
        computer.answers["GET $ROUTE"] =
            """{"workspaces":[{"id":"home","environmentId":"env-home","current":true},{"id":"work","environmentId":"env-work"}]}"""
        computer.answers["GET /api/companion/endpoints"] = """{"serverName":"Computer","endpoints":[]}"""
        val session = session(pairing(computer, pin = null).copy(transportPinSettled = true))
        session.connectLive()
        val picker = picker(session)
        picker.refresh()
        val state = picker.state.value
        assertEquals(2, state.rows.size)
        assertTrue(state.rows.none(state::opens))
        assertFalse(picker.open("work"))
        assertTrue(runCatching { session.workspaceSource.openWorkspace("c1", "work") }.isFailure)
        assertTrue(computer.plain.none { it.method == "POST" && it.path.orEmpty().startsWith(ROUTE) })
    }

    @Test
    fun aWorkspaceOfAComputerThatIsNotActiveDoesNotOpen() = runBlocking<Unit> {
        val key = P256.generate()
        val first = computer(pinned = key)
        first.reply = Workspaces(first, key)::answer
        val second = computer(token = OTHER_TOKEN)
        val session = session(pairing(first), pairing(second, id = "c2"))
        session.connectLive()
        session.activateComputer("c2")
        eventually { session.connection.value?.id == "c2" }
        assertTrue(runCatching { session.workspaceSource.openWorkspace("c1", "work") }.isFailure)
        assertTrue((first.inside + second.inside).none { it.path == "$ROUTE/switch" })
        assertEquals(0, session.workspaceEpoch.value)
    }

    /** Coroutines can copy an exception to add a stack trace. The first one is then its cause. */
    private fun Throwable?.original(): Throwable? = this?.let { if (it is RelayException && it.cause is RelayException) it.cause else it }
}
