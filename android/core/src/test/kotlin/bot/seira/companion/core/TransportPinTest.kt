package bot.seira.companion.core

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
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
import kotlinx.serialization.json.jsonPrimitive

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
            val expected = E2eDescriptor.Valid(case.child("parsed").text("k"))
            assertEquals(expected, E2eDescriptor.parse(case.text("value")), name)
            assertEquals(expected, E2eDescriptor.read(case.child("parsed")), name)
            assertEquals(KEY, PairingInvite.parse(link(case.text("value")))?.connection?.transportPublicKey, name)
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
            """{"v":1,"k":null}""",
            """{"v":1,"k":"$KEY","h":null,"r":null}""",
            """{"v":1,"k":"$KEY","routes":null}""",
            """{"v":1,"k":"$KEY","h":"nTiyIIOLgw_EhVI7ABlfQQ","r":[7]}""",
        ).forEach { assertEquals(E2eDescriptor.Malformed, E2eDescriptor.read(CompanionJson.parseToJsonElement(it)), it) }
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
        assertTrue(restored.refusesTransportKey(other))
        assertEquals(restored, restored.reconciling(other), "no route, name or key of the other computer is taken")
        assertEquals(KEY, restored.reconciling(metadata(null)).transportPublicKey)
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
        val f = Fixture(this, saved = old, answers = { if (asked++ == 0) answer.await() else metadata(null) })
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
        answers: suspend () -> CompanionConnectionMetadata,
    ) {
        var registry = ConnectionRegistry(listOfNotNull(saved), saved?.id)
        var saveGate: CompletableDeferred<Unit>? = null
        var reads = 0
        var streams = 0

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
            pairFn = { invited, _, _, _ ->
                val device = PairedDevice("device-1", "Pixel", 1.0, 1.0)
                PairingOutcome(PairResponse("new-token", device, "Mac", endpoints = listOf(lan)), invited)
            },
            eventsFn = { _, _, _ ->
                flow {
                    streams += 1
                    emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = true), seq = 1))
                    awaitCancellation()
                }
            },
            metadataFn = {
                reads += 1
                answers()
            },
        )
    }
}
