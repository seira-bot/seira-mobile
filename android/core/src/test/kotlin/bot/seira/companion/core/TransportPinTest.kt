package bot.seira.companion.core

import java.util.Base64
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

private val KEY = E2eVectors.v1.text("transportPublicB64u")
private val OTHER_KEY =
    Base64.getUrlEncoder().withoutPadding().encodeToString(E2eVectors.v1.hex("phoneEphemeralPublic"))

/** The pin of the computer's transport key: from the pairing QR, or once for a pairing older than the pin. */
@OptIn(ExperimentalCoroutinesApi::class)
class TransportPinTest {
    private val lan = assertNotNull(CompanionEndpoint.direct("192.168.1.42", 8810, priority = 0))
    private val old = Connection(id = "c1", name = "Mac", host = "192.168.1.42", port = 8810)

    private fun descriptor(key: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("""{"v":1,"k":"$key"}""".toByteArray())

    private fun link(e2e: String?, tokenSymbol: String = "a"): String =
        "seira://pair?address=192.168.1.42%3A8810&token=seira_pair_${tokenSymbol.repeat(43)}" +
            (e2e?.let { "&e2e=$it" } ?: "")

    private fun metadata(e2e: String?, url: String = "http://192.168.1.42:8810"): CompanionConnectionMetadata =
        CompanionJson.decodeFromString(
            """{"serverName":"Mac","endpoints":[{"url":"$url","kind":"lan","priority":0}]""" +
                (e2e?.let { ""","e2e":$it""" } ?: "") + "}",
        )

    private fun announcing(key: String) = metadata("""{"v":1,"k":"$key"}""")

    @Test
    fun v7DescriptorsOfTheSharedVectors() {
        val v7 = E2eVectors.root.child("V7")
        v7.cases("valid").forEach { case ->
            val name = case.text("name")
            val parsed = case.child("parsed").jsonObject
            val route = parsed["h"]?.jsonPrimitive?.content?.let { hostId ->
                val relays = parsed.getValue("r").jsonArray.map { it.jsonPrimitive.content }
                E2eRelayRoute(hostId, relays, localOnly = parsed["routes"]?.jsonPrimitive?.content == "local")
            }
            val expected = E2eDescriptor.Valid(parsed.text("k"), route)
            assertEquals(expected, E2eDescriptor.parse(case.text("value")), name)
            assertEquals(expected, E2eDescriptor.read(case.child("parsed")), name)
            val connection = PairingInvite.parse(link(case.text("value")))?.connection
            assertEquals(KEY, connection?.transportPublicKey, name)
            assertEquals(route, connection?.relayRoute, name)
        }
        v7.cases("invalid").forEach { case ->
            val name = case.text("name")
            val expected = when (case.child("outcome").jsonPrimitive.content) {
                "reject" -> E2eDescriptor.Malformed
                "update" -> E2eDescriptor.UpdateApp
                else -> error("unknown outcome in $name")
            }
            assertEquals(expected, E2eDescriptor.parse(case.text("value")), name)
            val escaped = case.text("value").replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")
            assertNull(PairingInvite.parse(link(escaped)), "$name refuses the whole invite")
        }
        assertNull(PairingInvite.parse(link("")), "an empty value is not a missing one")
        assertNull(PairingInvite.parse(link("${descriptor(KEY)}&e2e=${descriptor(OTHER_KEY)}")))
    }

    @Test
    fun aDescriptorWithNullOrMistypedFieldsIsMalformed() {
        listOf(
            """{"v":true,"k":"$KEY"}""",
            """{"v":1.5,"k":"$KEY"}""",
            """{"v":0.0,"k":"$KEY"}""",
            """{"v":1e999,"k":"$KEY"}""",
            """{"v":1,"k":null}""",
            """{"v":1,"k":"$KEY","h":null,"r":null}""",
            """{"v":1,"k":"$KEY","routes":null}""",
            """{"v":1,"k":"$KEY","h":"nTiyIIOLgw_EhVI7ABlfQQ","r":[7]}""",
        ).forEach { assertEquals(E2eDescriptor.Malformed, E2eDescriptor.read(CompanionJson.parseToJsonElement(it)), it) }
    }

    @Test
    fun aWholeNumberWrittenWithAFractionIsTheSameVersion() {
        fun read(version: String) =
            E2eDescriptor.read(CompanionJson.parseToJsonElement("""{"v":$version,"k":"$KEY"}"""))
        assertEquals(E2eDescriptor.Valid(KEY), read("1.0"))
        assertEquals(E2eDescriptor.UpdateApp, read("2.0"))
    }

    @Test
    fun aDescriptorThatIsNotUtf8IsMalformed() {
        fun encoded(byte: Int): String {
            val text = """{"v":1,"k":"$KEY","x":"_"}""".toByteArray()
            text[text.lastIndexOf('_'.code.toByte())] = byte.toByte()
            return Base64.getUrlEncoder().withoutPadding().encodeToString(text)
        }
        assertEquals(E2eDescriptor.Valid(KEY), E2eDescriptor.parse(encoded('y'.code)))
        assertEquals(E2eDescriptor.Malformed, E2eDescriptor.parse(encoded(0xFF)))
    }

    @Test
    fun anOldPairingPinsOnceAndNeverAgain() {
        val saved = CompanionJson.decodeFromString<Connection>(
            """{"id":"c1","name":"Mac","host":"192.168.1.42","port":8810}""",
        )
        assertNull(saved.reconciling(metadata(null)).transportPublicKey)
        assertNull(saved.reconciling(metadata("""{"v":2,"k":"$KEY"}""")).transportPublicKey)
        assertNull(saved.reconciling(metadata("\"$KEY\"")).transportPublicKey)

        val pinned = saved.reconciling(announcing(KEY))
        assertEquals(KEY, pinned.transportPublicKey)
        val restored = CompanionJson.decodeFromString<Connection>(CompanionJson.encodeToString(pinned))
        assertEquals(KEY, restored.transportPublicKey)

        val other = metadata("""{"v":1,"k":"$OTHER_KEY"}""", url = "http://10.0.0.9:8810")
        assertTrue(restored.refusesTransportKey(other.transportPublicKey))
        assertEquals(restored, restored.reconciling(other), "no route, name or key of the other computer is taken")
        assertEquals(KEY, restored.reconciling(metadata(null)).transportPublicKey)
    }

    @Test
    fun onlyThePinnedComputerChangesItsRelays() {
        val hostId = "nTiyIIOLgw_EhVI7ABlfQQ"
        fun naming(relay: String, key: String, routes: String = "any") =
            metadata("""{"v":1,"k":"$key","h":"$hostId","r":["$relay"],"routes":"$routes"}""")

        val first = naming("relay1.seira.bot", KEY)
        assertEquals(first, CompanionJson.decodeFromString(CompanionJson.encodeToString(first)))
        val route = E2eRelayRoute(hostId, listOf("relay1.seira.bot"))
        val saved = CompanionJson.decodeFromString<Connection>(CompanionJson.encodeToString(old.reconciling(first)))
        assertEquals(route, saved.relayRoute)

        for (other in listOf(
            naming("relay2.seira.bot", OTHER_KEY), metadata(null), metadata("""{"v":1,"k":"$KEY","r":[]}"""),
        )) {
            assertEquals(route, saved.reconciling(other).relayRoute)
        }

        val local = saved.reconciling(naming("relay2.seira.bot", KEY, routes = "local"))
        assertEquals(E2eRelayRoute(hostId, listOf("relay2.seira.bot"), localOnly = true), local.relayRoute)
        val cleared = local.reconciling(announcing(KEY))
        assertNull(cleared.relayRoute)
        assertEquals(KEY, cleared.transportPublicKey)
    }

    @Test
    fun aNewPairingNeverTrustsOnFirstUse() {
        val unpinned = old.settlingTransportPin(saved = null)
        val restored = CompanionJson.decodeFromString<Connection>(CompanionJson.encodeToString(unpinned))
        assertNull(restored.reconciling(announcing(KEY)).transportPublicKey)
    }

    @Test
    fun aServerPairingHasNoPin() {
        val server = old.copy(serverEnvironmentId = "env")
        assertNull(server.reconciling(announcing(KEY)).transportPublicKey)
        assertNull(server.settlingTransportPin(old.copy(transportPublicKey = KEY)).transportPublicKey)
    }

    @Test
    fun aStaleCopyOfThePairingCannotRemoveThePinOrPermitFirstUseAgain() {
        val pinned = old.copy(transportPublicKey = KEY, transportPinSettled = true)
        assertEquals(pinned, old.keepingTransportPin(pinned))
        assertEquals(pinned, old.copy(transportPublicKey = OTHER_KEY).keepingTransportPin(pinned))
        val settled = old.copy(transportPinSettled = true)
        assertNull(old.keepingTransportPin(settled).reconciling(announcing(KEY)).transportPublicKey)
    }

    @Test
    fun anotherKeyOnTheSameAddressIsAnotherComputer() {
        val registry = ConnectionRegistry(listOf(old.copy(transportPublicKey = KEY)), "c1")
        val again = Connection(name = "Mac", host = "192.168.1.42", port = 8810)
        assertNull(registry.matchingConnection(again.copy(transportPublicKey = OTHER_KEY)))
        assertEquals("c1", registry.matchingConnection(again.copy(transportPublicKey = KEY))?.id)
        assertEquals("c1", registry.matchingConnection(again)?.id)
    }

    @Test
    fun aNewPairingStoresThePinOfItsQrAndRefusesAnotherKey() = runTest {
        val f = Fixture(this, answers = { announcing(OTHER_KEY) })
        f.session.pair(assertNotNull(PairingInvite.parse(link(descriptor(KEY)))))
        assertEquals(KEY, f.stored()?.transportPublicKey)
        assertEquals(true, f.stored()?.transportPinSettled)

        runCurrent()
        assertEquals(1, f.reads)
        assertEquals(Session.Status.Unauthorized, f.session.status.value)
        assertEquals(KEY, f.stored()?.transportPublicKey)
        testScheduler.advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, f.streams, "the refused connection is not retried")
        assertEquals(1, f.closedStreams, "the stream to the refused computer is closed")
        assertTrue(f.session.computerNotVerified.value)

        f.session.connect()
        runCurrent()
        assertEquals(2, f.streams, "opening the app again connects again")
        assertTrue(f.session.computerNotVerified.value)
    }

    @Test
    fun aNewPairingWithoutAKeyInItsQrStaysWithoutAPin() = runTest {
        val f = Fixture(this, answers = { announcing(KEY) })
        f.session.pair(assertNotNull(PairingInvite.parse(link(null))))
        runCurrent()
        assertEquals(1, f.reads)
        assertEquals(Session.Status.Live, f.session.status.value)
        assertNull(f.stored()?.transportPublicKey)
    }

    @Test
    fun pairingTheSameComputerAgainWithoutAKeyKeepsItsPin() = runTest {
        val f = Fixture(this, saved = old.copy(transportPublicKey = KEY), answers = { announcing(KEY) })
        f.session.pair(assertNotNull(PairingInvite.parse(link(null))))
        runCurrent()
        assertEquals("c1", f.stored()?.id)
        assertEquals(KEY, f.stored()?.transportPublicKey)
        assertEquals(Session.Status.Live, f.session.status.value)
    }

    @Test
    fun aQrWithAnotherKeyAddsAComputerAndLeavesTheOldPin() = runTest {
        val f = Fixture(this, saved = old.copy(transportPublicKey = KEY), answers = { announcing(OTHER_KEY) })
        f.session.pair(assertNotNull(PairingInvite.parse(link(descriptor(OTHER_KEY)))))
        runCurrent()
        assertNotEquals("c1", f.stored()?.id)
        assertEquals(OTHER_KEY, f.stored()?.transportPublicKey)
        assertEquals(KEY, f.registry.connection("c1")?.transportPublicKey)
        assertEquals(Session.Status.Live, f.session.status.value)
    }

    @Test
    fun anOldPairingPinsOnceInTheSessionAndALaterKeyEndsIt() = runTest {
        var key = KEY
        val f = Fixture(this, saved = old, answers = { announcing(key) })
        f.session.connect()
        runCurrent()
        assertEquals(KEY, f.stored()?.transportPublicKey)
        assertEquals(Session.Status.Live, f.session.status.value)

        key = OTHER_KEY
        f.session.refresh()
        runCurrent()
        assertEquals(Session.Status.Unauthorized, f.session.status.value)
        assertEquals(KEY, f.stored()?.transportPublicKey)
    }

    @Test
    fun anAddressEditMadeBeforeThePinWasStoredKeepsThePin() = runTest {
        val answer = CompletableDeferred<CompanionConnectionMetadata>()
        var asked = 0
        val f = Fixture(this, saved = old, answers = { if (asked++ == 0) answer.await() else announcing(OTHER_KEY) })
        f.session.connect()
        runCurrent()

        f.saveGate = CompletableDeferred()
        f.session.updateAddress("192.168.1.42:8810")
        runCurrent()
        answer.complete(announcing(KEY))
        runCurrent()
        f.session.updateAddress("10.0.0.9:8810")
        runCurrent()
        assertNull(f.session.connection.value?.transportPublicKey, "the second edit does not know the pin")
        f.saveGate?.complete(Unit)
        runCurrent()
        assertEquals("10.0.0.9", f.stored()?.host)
        assertEquals(KEY, f.stored()?.transportPublicKey)
        assertEquals(KEY, f.session.connection.value?.transportPublicKey)
        assertEquals(Session.Status.Unauthorized, f.session.status.value, "the edited pairing still refuses another key")
    }

    @Test
    fun theReasonOfARefusalEndsWhenAccessComesBack() = runTest {
        var announced = OTHER_KEY
        val f = Fixture(this, saved = old.copy(transportPublicKey = KEY), answers = { announcing(announced) })
        f.session.connect()
        runCurrent()
        assertTrue(f.session.computerNotVerified.value)

        announced = KEY
        f.session.connect()
        runCurrent()
        assertEquals(Session.Status.Live, f.session.status.value)
        assertFalse(f.session.computerNotVerified.value)

        f.removed = true
        f.session.refresh()
        runCurrent()
        assertEquals(Session.Status.Unauthorized, f.session.status.value)
        assertFalse(f.session.computerNotVerified.value, "a removed phone is not an unverified computer")
    }

    @Test
    fun aRefusalEndsTheRightToRestoreBots() = runTest {
        val answer = CompletableDeferred<CompanionConnectionMetadata>()
        val saved = old.copy(serverEnvironmentId = "env", serverScopes = listOf("admin"), transportPublicKey = KEY)
        val f = Fixture(this, saved = saved, answers = { answer.await() })
        f.session.connect()
        runCurrent()
        assertNotNull(f.session.archiveAccess.value)
        answer.complete(announcing(OTHER_KEY))
        runCurrent()
        assertEquals(Session.Status.Unauthorized, f.session.status.value)
        assertNull(f.session.archiveAccess.value)
    }

    @Test
    fun aPairingAnswerWithAnotherKeyThanTheQrIsRefused() = runTest {
        val f = Fixture(this, answers = { announcing(KEY) }, pairingKey = OTHER_KEY)
        val invite = assertNotNull(PairingInvite.parse(link(descriptor(KEY))))
        assertFailsWith<ComputerNotVerifiedException> { f.session.pair(invite) }
        assertEquals(ComputerNotVerifiedException.MESSAGE, f.session.actionError)
        assertTrue(f.registry.connections.isEmpty())
        assertEquals(0, f.streams)
    }

    @Test
    fun aPairingAnswerWithAnotherKeyDoesNotJoinThePinnedPairing() = runTest {
        val f = Fixture(
            this,
            saved = old.copy(transportPublicKey = KEY),
            answers = { announcing(OTHER_KEY) },
            pairingKey = OTHER_KEY,
        )
        f.session.pair(assertNotNull(PairingInvite.parse(link(null))))
        runCurrent()
        assertNotEquals("c1", f.stored()?.id)
        assertNull(f.stored()?.transportPublicKey, "the key of a pairing answer is never a pin")
        assertEquals(KEY, f.registry.connection("c1")?.transportPublicKey)
        assertEquals(Session.Status.Live, f.session.status.value)
        assertFalse(f.session.computerNotVerified.value)
    }

    @Test
    fun thePairingAnswerCarriesTheKeyAndSurvivesADescriptorThatDoesNotRead() {
        fun answer(e2e: String) = CompanionJson.decodeFromString<PairResponse>(
            """{"token":"t","device":{"id":"d","name":"Pixel","createdAt":1,"lastSeenAt":1},"serverName":"Mac","e2e":$e2e}""",
        )
        val read = answer("""{"v":1,"k":"$KEY"}""")
        assertEquals(KEY, read.transportPublicKey)
        assertEquals(read, CompanionJson.decodeFromString<PairResponse>(CompanionJson.encodeToString(read)))
        assertNull(answer("null").transportPublicKey)
        assertNull(answer("""{"v":1}""").transportPublicKey)
    }

    @Test
    fun removingThePairingRemovesItsPin() = runTest {
        val f = Fixture(this, saved = old.copy(transportPublicKey = KEY), answers = { announcing(KEY) })
        f.session.signOutAndAwait()
        assertTrue(f.registry.connections.isEmpty())
        f.session.pair(assertNotNull(PairingInvite.parse(link(null))))
        assertNull(f.stored()?.transportPublicKey)
    }

    private inner class Fixture(
        scope: TestScope,
        saved: Connection? = null,
        pairingKey: String? = null,
        answers: suspend () -> CompanionConnectionMetadata,
    ) {
        var registry = ConnectionRegistry(listOfNotNull(saved), saved?.id)
        var saveGate: CompletableDeferred<Unit>? = null
        var reads = 0
        var streams = 0
        var closedStreams = 0
        var removed = false

        // Runs each call at once on the test thread, so the test clock covers it.
        private val inline = object : AbstractExecutorService() {
            override fun execute(command: Runnable) = command.run()
            override fun shutdown() = Unit
            override fun shutdownNow(): List<Runnable> = emptyList()
            override fun isShutdown() = false
            override fun isTerminated() = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
        }

        private val http = OkHttpClient.Builder().dispatcher(Dispatcher(inline)).addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"environmentId":"env","label":"Mac"}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()

        fun stored(): Connection? = registry.activeConnection

        private val connections = object : ConnectionStore {
            override suspend fun load(): Connection? = stored()
            override suspend fun save(connection: Connection) = error("the registry is written whole")
            override suspend fun clear() = error("the registry is written whole")
            override suspend fun loadRegistry() = ConnectionRegistryRestore(registry, migratedLegacyConnection = false)
            override suspend fun saveRegistry(registry: ConnectionRegistry) {
                saveGate?.await()
                this@Fixture.registry = registry
            }
        }

        private val tokens = object : TokenStore {
            val held = mutableMapOf("c1" to "device-token")
            override suspend fun save(connectionId: String, token: String) = held.set(connectionId, token)
            override suspend fun read(connectionId: String): TokenStore.ReadResult =
                held[connectionId]?.let { TokenStore.ReadResult.Found(it) } ?: TokenStore.ReadResult.Missing
            override suspend fun remove(connectionId: String) {
                held.remove(connectionId)
            }
        }

        val session = Session(
            scope = scope.backgroundScope,
            connectionStore = connections,
            tokenStore = tokens,
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            httpClient = http,
            pairFn = { invited, _, _, _ ->
                val device = PairedDevice("device-1", "Pixel", 1.0, 1.0)
                PairingOutcome(PairResponse("new-token", device, "Mac", null, listOf(lan), pairingKey), invited)
            },
            eventsFn = { _, _, _ ->
                flow {
                    streams += 1
                    if (removed) throw APIError.Status(401, "Unauthorized")
                    emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = true, botArchiveRestore = true), seq = 1))
                    try {
                        awaitCancellation()
                    } finally {
                        closedStreams += 1
                    }
                }
            },
            metadataFn = {
                reads += 1
                answers()
            },
        )
    }
}
