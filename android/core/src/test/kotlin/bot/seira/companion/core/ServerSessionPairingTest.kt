package bot.seira.companion.core

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

class ServerSessionPairingTest {
    @Test
    fun pairsWithServerPersistsBearerSeparatelyAndRestoresIdentity() = runBlocking<Unit> {
        Fixture().use { fixture ->
            fixture.session.pair(fixture.invite, "attempt-1234")
            val saved = assertNotNull(fixture.store.saved)
            assertEquals("headless mini", saved.name)
            assertEquals("env-fixture", saved.serverEnvironmentId)
            assertEquals(listOf("client"), saved.serverScopes)
            assertEquals("seira_sess_fixture", fixture.tokens.values[saved.id])
            val serialized = CompanionJson.encodeToString(saved)
            assertFalse(serialized.contains("ABCDEFGHJKLM"))
            assertFalse(serialized.contains("seira_sess_fixture"))
            assertEquals(saved, CompanionJson.decodeFromString<Connection>(serialized))
            val post = fixture.requests.single { it.url.encodedPath == "/api/auth/pair" }
            assertNull(post.header("Authorization"))
            val body = CompanionJson.parseToJsonElement(Buffer().also { post.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals("ABCDEFGHJKLM", body["code"]?.jsonPrimitive?.content)
            assertEquals("Pixel", body["label"]?.jsonPrimitive?.content)
            assertEquals("attempt-1234", body["attemptId"]?.jsonPrimitive?.content)
            assertNull(body["cookie"])
            assertEquals("/.well-known/openmausbot/environment", fixture.requests.first().url.encodedPath)
            assertTrue(fixture.requests.none { it.url.encodedPath == "/api/pair" })
        }
    }

    @Test
    fun failedDescriptorNeverSpendsCodeOrSavesAConnection() = runBlocking<Unit> {
        Fixture { request -> if (request.url.encodedPath.contains("well-known")) 404 to "{}" else null }.use { f ->
            val error = assertFailsWith<ServerAddressError> { f.session.pair(f.invite) }
            assertEquals(
                "https://mini.example isn't a Seira server. Check the address and try again.",
                error.message,
            )
            assertNull(f.store.saved)
            assertTrue(f.tokens.values.isEmpty())
            assertEquals(2, f.requests.size)
        }
    }

    @Test
    fun environmentAsksTheOpenMausBotPathFirstThenFallsBackToSeiraOn404() = runBlocking<Unit> {
        val connection = assertNotNull(Connection.parse("https://mini.example"))
        Fixture { request ->
            if (request.url.encodedPath == "/.well-known/openmausbot/environment") 404 to "{}" else null
        }.use { f ->
            val environment = CompanionClient(connection, null, f.http).environment()
            assertEquals("env-fixture", environment.environmentId)
            assertEquals(
                listOf("/.well-known/openmausbot/environment", "/.well-known/seira/environment"),
                f.requests.map { it.url.encodedPath },
            )
            assertTrue(f.requests.all { it.header("Authorization") == null })
        }
    }

    @Test
    fun environmentDoesNotFallBackWhenTheFirstPathAnswers500() = runBlocking<Unit> {
        val connection = assertNotNull(Connection.parse("https://mini.example"))
        Fixture { 500 to "{}" }.use { f ->
            val error = assertFailsWith<APIError.Status> { CompanionClient(connection, null, f.http).environment() }
            assertEquals(500, error.code)
            assertEquals(listOf("/.well-known/openmausbot/environment"), f.requests.map { it.url.encodedPath })
        }
    }

    @Test
    fun environmentThrowsTheLast404WhenBothPathsAnswer404() = runBlocking<Unit> {
        val connection = assertNotNull(Connection.parse("https://mini.example"))
        Fixture { 404 to "{}" }.use { f ->
            val error = assertFailsWith<APIError.Status> { CompanionClient(connection, null, f.http).environment() }
            assertEquals(404, error.code)
            assertEquals(2, f.requests.size)
        }
    }

    @Test
    fun unreachableServerNamesTheAddressAndSendsNoCode() = runBlocking<Unit> {
        val reachable = java.util.concurrent.atomic.AtomicBoolean(false)
        Fixture { request ->
            if (!reachable.get() && request.url.encodedPath.contains("well-known")) {
                throw IOException("Failed to connect to mini.example/203.0.113.7:443")
            }
            null
        }.use { f ->
            val error = assertFailsWith<ServerAddressError> { f.session.pair(f.invite, "attempt-unreachable") }
            assertEquals(
                "Couldn't reach https://mini.example: Failed to connect to mini.example/203.0.113.7:443.",
                error.message,
            )
            assertTrue(
                f.requests.none { it.url.encodedPath == "/api/auth/pair" },
                "the code must not be sent to an address that never answered",
            )
            assertNull(f.store.saved)
            // The code never left the phone, so it is not spent: the same code and attempt
            // pair once the address answers.
            reachable.set(true)
            f.session.pair(f.invite, "attempt-unreachable")
            assertNotNull(f.store.saved)
            val post = f.requests.single { it.url.encodedPath == "/api/auth/pair" }
            val body = CompanionJson.parseToJsonElement(Buffer().also { post.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals("attempt-unreachable", body["attemptId"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun failedRedemptionSurfacesTheServerMessageWithoutSavingCredentials() = runBlocking<Unit> {
        Fixture { request -> if (request.url.encodedPath == "/api/auth/pair") 401 to """{"error":"code expired"}""" else null }.use { f ->
            val error = assertFailsWith<APIError.Status> { f.session.pair(f.invite) }
            assertEquals(401, error.code)
            assertEquals("code expired", error.message)
            assertNull(f.store.saved)
            assertTrue(f.tokens.values.isEmpty())
        }
    }

    @Test
    fun rateLimitedCodeCanBeRetriedWithTheSameAttempt() = runBlocking<Unit> {
        var calls = 0
        Fixture { request ->
            if (request.url.encodedPath == "/api/auth/pair" && calls++ == 0)
                429 to """{"error":"try again in 60s"}""" else null
        }.use { f ->
            val error = assertFailsWith<ServerPairingRetryError> { f.session.pair(f.invite, "retry-429") }
            assertEquals("try again in 60s", error.message)
            assertNull(f.store.saved)
            f.session.pair(f.invite, "retry-429")
            val posts = f.requests.filter { it.url.encodedPath == "/api/auth/pair" }
            assertEquals(2, posts.size)
            assertEquals(1, posts.map { Buffer().also { buffer -> it.body!!.writeTo(buffer) }.readUtf8() }.distinct().size)
            assertNotNull(f.store.saved)
        }
    }

    @Test
    fun lostResponseAllowsAnIdempotentRetryOfTheSameCode() = runBlocking<Unit> {
        var calls = 0
        Fixture { request ->
            if (request.url.encodedPath == "/api/auth/pair" && calls++ == 0) throw IOException("lost response")
            null
        }.use { f ->
            assertFailsWith<ServerPairingRetryError> { f.session.pair(f.invite, "retry-1234") }
            assertNull(f.store.saved)
            f.session.pair(f.invite, "retry-1234")
            val posts = f.requests.filter { it.url.encodedPath == "/api/auth/pair" }
            assertEquals(2, posts.size)
            assertEquals(1, posts.map { Buffer().also { buffer -> it.body!!.writeTo(buffer) }.readUtf8() }.distinct().size)
            assertNotNull(f.store.saved)
        }
    }

    @Test
    fun publicHttpIsRejectedBeforeManualPairingOrSendingSavedCredentials() = runBlocking<Unit> {
        val public = assertNotNull(Connection.parse("http://public.example:8799"))
        Fixture().use { f ->
            assertFailsWith<APIError.Transport> { f.session.pair(public, "ABCDEFGHJKLM") }
            assertFailsWith<APIError.Transport> {
                CompanionClient.pairWithServer(public, "ABCDEFGHJKLM", "Pixel", "attempt-1234", f.http)
            }
            val saved = public.copy(serverEnvironmentId = "env-fixture")
            assertFailsWith<APIError.Transport> { CompanionClient(saved, "saved-bearer", f.http).fleet() }
            assertTrue(f.requests.isEmpty(), "No identity probe, pairing code or bearer may reach public HTTP")
            // The rejected local preflight must not spend a code that never reached the server.
            f.session.pair(f.invite, "corrected-origin")
            assertNotNull(f.store.saved)
        }
    }

    @Test
    fun replacedServerNeverReceivesTheSavedBearerOrStartsTheStream() = runBlocking<Unit> {
        val saved = assertNotNull(Connection.parse("https://mini.example")).copy(serverEnvironmentId = "old-env")
        Fixture(saved = saved).use { f ->
            f.session.connect()
            withTimeout(TestWaits.ASYNC_MS) { f.session.status.first { it == Session.Status.Unauthorized } }
            assertEquals(0, f.streamStarts)
            assertTrue(f.requests.isNotEmpty())
            assertTrue(f.requests.all { it.header("Authorization") == null })
        }
    }

    @Test
    fun aSecondServerOnTheSameAddressIsSavedBesideTheFirst() = runBlocking<Unit> {
        val first = assertNotNull(Connection.parse("https://mini.example"))
            .copy(id = "first", name = "old mini", serverEnvironmentId = "old-env")
        Fixture(saved = first).use { f ->
            f.session.awaitRestored()
            f.tokens.values["first"] = "first-bearer"
            f.session.pair(f.invite, "attempt-second")
            val computers = f.session.connections.value
            assertEquals(2, computers.size)
            val added = computers.single { it.id != "first" }
            assertEquals("env-fixture", added.serverEnvironmentId)
            assertEquals(first, computers.single { it.id == "first" })
            assertEquals("first-bearer", f.tokens.values["first"])
            assertEquals("seira_sess_fixture", f.tokens.values[added.id])
            assertEquals(added.id, f.session.connection.value?.id)
        }
    }

    @Test
    fun authenticatedActionsOnSavedConnectionsVerifyIdentityBeforeSendingTheBearer() = runBlocking<Unit> {
        val saved = assertNotNull(Connection.parse("https://mini.example")).copy(serverEnvironmentId = "old-env")
        Fixture().use { f ->
            val client = CompanionClient(saved, "saved-bearer", f.http)
            assertFailsWith<APIError.Status> { client.fleet() }
            assertEquals(1, f.requests.size)
            assertEquals("/.well-known/openmausbot/environment", f.requests.single().url.encodedPath)
            assertNull(f.requests.single().header("Authorization"))
        }
    }

    @Test
    fun sharingToAnInactiveSavedServerDoesNotBypassIdentityVerification() = runBlocking<Unit> {
        val active = Connection(name = "desktop", host = "192.168.1.20", port = 8810)
        val saved = assertNotNull(Connection.parse("https://mini.example")).copy(serverEnvironmentId = "old-env")
        Fixture(saved = active, extraSaved = saved).use { f ->
            f.session.awaitRestored()
            assertFailsWith<APIError.Status> {
                f.session.withPairedShareClient(saved.id) { it.fleet() }
            }
            assertEquals(active.id, f.session.connection.value?.id)
            assertEquals(1, f.requests.size)
            assertNull(f.requests.single().header("Authorization"))
            assertEquals("/.well-known/openmausbot/environment", f.requests.single().url.encodedPath)
        }
    }

    @Test
    fun matchingServerReceivesBearerOnlyAfterAPublicIdentityCheck() = runBlocking<Unit> {
        val saved = assertNotNull(Connection.parse("https://mini.example")).copy(serverEnvironmentId = "env-fixture")
        Fixture { request -> if (request.url.encodedPath == "/api/bots") 200 to "{\"bots\":[],\"groups\":[]}" else null }.use { f ->
            CompanionClient(saved, "saved-bearer", f.http).fleet()
            assertEquals(listOf("/.well-known/openmausbot/environment", "/api/bots"), f.requests.map { it.url.encodedPath })
            assertNull(f.requests.first().header("Authorization"))
            assertEquals("Bearer saved-bearer", f.requests.last().header("Authorization"))
        }
    }

    @Test
    fun redirectedDescriptorIsRejectedWithoutFollowingIt() = runBlocking<Unit> {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302)
                .setHeader("Location", "/other-environment"))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("{\"environmentId\":\"env-fixture\",\"label\":\"mini\"}"))
            server.start()
            val connection = assertNotNull(Connection.parse(server.url("/").toString()))
            val error = assertFailsWith<APIError.Status> { CompanionClient(connection, null).environment() }
            assertEquals(302, error.code)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun theSessionReadsTheVersionOfTheConnectedComputer() = runBlocking<Unit> {
        val desktop = Connection(name = "desktop", host = "192.168.1.20", port = 8810)
        suspend fun versionOf(saved: Connection, status: Int, body: String): String? =
            Fixture(saved = saved) { if (it.url.encodedPath == "/api/health") status to body else null }.use { f ->
                f.session.awaitRestored()
                f.session.computerVersion().also {
                    val read = f.requests.single { it.url.encodedPath == "/api/health" }
                    assertEquals("Bearer seira_sess_fixture", read.header("Authorization"))
                }
            }
        for (saved in listOf(desktop, serverSaved())) {
            assertEquals("0.1.55", versionOf(saved, 200, """{"app":"openmausbot","version":"0.1.55"}"""))
            assertNull(versionOf(saved, 200, """{"app":"openmausbot"}"""))
            assertNull(versionOf(saved, 500, "{}"))
        }
        Fixture().use { f -> assertNull(f.session.computerVersion()) }
    }

    @Test
    fun legacyConnectionsDecodeWithoutServerFields() {
        val old = CompanionJson.decodeFromString<Connection>("""{"name":"Mac","host":"192.168.1.9","port":8810}""")
        assertFalse(old.pairedWithServer)
        assertNull(old.serverScopes)
    }

    private fun serverSaved() =
        assertNotNull(Connection.parse("https://mini.example")).copy(serverEnvironmentId = "env-fixture")

    private suspend fun Fixture.logouts(expected: Int): List<Request> {
        withTimeout(TestWaits.ASYNC_MS) { while (requests.count { it.url.encodedPath == "/api/auth/logout" } < expected) delay(10) }
        delay(100)
        return requests.filter { it.url.encodedPath == "/api/auth/logout" }
    }

    @Test
    fun signingOutOfAServerPairingSendsOneLogoutWithTheOldToken() = runBlocking<Unit> {
        val saved = serverSaved()
        Fixture(saved = saved).use { f ->
            f.session.awaitRestored()
            f.session.signOutAndAwait()
            val logouts = f.logouts(1)
            assertEquals(1, logouts.size)
            assertEquals("POST", logouts.single().method)
            assertEquals("Bearer seira_sess_fixture", logouts.single().header("Authorization"))
            assertTrue(f.tokens.values.isEmpty())
            assertNull(f.session.connection.value)
            assertEquals(Session.Status.Unpaired, f.session.status.value)
        }
    }

    @Test
    fun forgettingAnInactiveServerPairingSendsLogoutWithTheStoredToken() = runBlocking<Unit> {
        val active = Connection(name = "desktop", host = "192.168.1.20", port = 8810)
        val saved = serverSaved()
        Fixture(saved = active, extraSaved = saved).use { f ->
            f.tokens.values[saved.id] = "seira_sess_inactive"
            f.session.awaitRestored()
            f.session.forgetConnection(saved.id)
            val logouts = f.logouts(1)
            assertEquals("Bearer seira_sess_inactive", logouts.single().header("Authorization"))
            assertNull(f.tokens.values[saved.id])
            assertEquals(active.id, f.session.connection.value?.id)
        }
    }

    @Test
    fun aLogoutThatNeverAnswersDoesNotHoldBackSignOut() = runBlocking<Unit> {
        val release = java.util.concurrent.CountDownLatch(1)
        Fixture(saved = serverSaved()) { request ->
            if (request.url.encodedPath == "/api/auth/logout") release.await(TestWaits.ASYNC_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            null
        }.use { f ->
            try {
                f.session.awaitRestored()
                withTimeout(TestWaits.ASYNC_MS) { f.session.signOutAndAwait() }
                assertEquals(Session.Status.Unpaired, f.session.status.value)
                assertTrue(f.tokens.values.isEmpty())
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun aLogoutThatFailsStillRemovesTheTokenAndThePairing() = runBlocking<Unit> {
        Fixture(saved = serverSaved()) { request ->
            if (request.url.encodedPath == "/api/auth/logout") throw IOException("offline")
            null
        }.use { f ->
            f.session.awaitRestored()
            f.session.signOutAndAwait()
            f.logouts(1)
            assertEquals(Session.Status.Unpaired, f.session.status.value)
            assertTrue(f.tokens.values.isEmpty())
            assertTrue(f.session.connections.value.isEmpty())
        }
    }

    @Test
    fun aCompanionPairingSendsNoLogout() = runBlocking<Unit> {
        val companion = Connection(name = "desktop", host = "192.168.1.20", port = 8810)
        Fixture(saved = companion).use { f ->
            f.session.awaitRestored()
            f.session.signOutAndAwait()
            delay(300)
            assertTrue(f.requests.none { it.url.encodedPath == "/api/auth/logout" })
            assertTrue(f.tokens.values.isEmpty())
            assertEquals(Session.Status.Unpaired, f.session.status.value)
        }
    }

    @Test
    fun pairingAgainFromAServerPairingRevokesTheOldSession() = runBlocking<Unit> {
        Fixture(saved = serverSaved()).use { f ->
            f.session.awaitRestored()
            f.session.pairAgainAndAwait()
            val logouts = f.logouts(1)
            assertEquals("Bearer seira_sess_fixture", logouts.single().header("Authorization"))
            assertTrue(f.tokens.values.isEmpty())
        }
    }

    private class Fixture(
        val saved: Connection? = null,
        val extraSaved: Connection? = null,
        val response: (Request) -> Pair<Int, String>? = { null },
    ) : AutoCloseable {
        val requests = CopyOnWriteArrayList<Request>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store(saved, extraSaved)
        val tokens = Tokens().apply { listOfNotNull(saved, extraSaved).forEach { values[it.id] = "seira_sess_fixture" } }
        @Volatile var streamStarts = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val (status, body) = response(request) ?: if (request.url.encodedPath == "/api/auth/pair") {
                200 to """{"token":"seira_sess_fixture","session":{"id":"s1","label":"Pixel","scopes":["client"]},"environment":{"environmentId":"env-fixture","label":"headless mini"}}"""
            } else {
                200 to """{"environmentId":"env-fixture","label":"headless mini"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val invite = assertNotNull(PairingInvite.parse("https://mini.example/pair#code=ABCD-EFGH-JKLM"))
        val session = Session(
            scope, store, tokens, InMemoryOnboardingStore(), { "Pixel" }, httpClient = http,
            eventsFn = { _, _, _ -> flow { streamStarts++; awaitCancellation() } },
        )
        override fun close() { session.disconnect(); scope.cancel() }
    }

    private class Store(var saved: Connection?, val extra: Connection? = null) : ConnectionStore {
        override suspend fun loadRegistry() = ConnectionRegistryRestore(
            ConnectionRegistry(listOfNotNull(saved, extra), saved?.id), migratedLegacyConnection = false,
        )
        override suspend fun load() = saved
        override suspend fun save(connection: Connection) { saved = connection }
        override suspend fun clear() { saved = null }
    }
    private class Tokens : TokenStore {
        val values = mutableMapOf<String, String>()
        override suspend fun save(connectionId: String, token: String) { values[connectionId] = token }
        override suspend fun read(connectionId: String): TokenStore.ReadResult =
            values[connectionId]?.let { TokenStore.ReadResult.Found(it) } ?: TokenStore.ReadResult.Missing
        override suspend fun remove(connectionId: String) { values.remove(connectionId) }
    }
}
