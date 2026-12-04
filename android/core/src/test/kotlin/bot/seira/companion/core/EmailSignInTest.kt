package bot.seira.companion.core

import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

class EmailSignInTest {
    private val connection = assertNotNull(
        EmailSignInInvite.parse("https://mini.example/pair?email=dana%40example.com"),
    ).connection

    @Test
    fun descriptorWithBothFlagsOffersEmailSignIn() {
        val environment = decodeFixture<ServerEnvironment>("environment-email-sign-in")
        assertEquals(true, environment.capabilities?.emailSignIn)
        assertEquals(true, environment.capabilities?.appEmailSignIn)
        assertTrue(environment.offersAppEmailSignIn)
    }

    @Test
    fun descriptorWithoutFlagsStillDecodesAndOffersNothing() {
        val environment = decodeFixture<ServerEnvironment>("environment")
        assertFalse(environment.offersAppEmailSignIn)
        assertFalse(ServerEnvironment("e", "l", ServerCapabilities(emailSignIn = true)).offersAppEmailSignIn)
        assertFalse(ServerEnvironment("e", "l", ServerCapabilities(appEmailSignIn = true)).offersAppEmailSignIn)
    }

    @Test
    fun offeredIsReadFromThePublicDescriptorWithoutCredentials() = runBlocking<Unit> {
        val fake = FakeServer { _ -> 200 to fixtureText("environment-email-sign-in") }
        val environment = assertNotNull(CompanionClient.emailSignInOffered(connection, fake.http))
        assertEquals("env_7f3a9c", environment.environmentId)
        assertTrue(fake.requests.all { it.header("Authorization") == null })
    }

    @Test
    fun offeredIsNullWhenTheFlagIsMissingOrTheServerFails() = runBlocking<Unit> {
        assertNull(CompanionClient.emailSignInOffered(connection, FakeServer { 200 to fixtureText("environment") }.http))
        assertNull(CompanionClient.emailSignInOffered(connection, FakeServer { 500 to "{}" }.http))
        assertNull(CompanionClient.emailSignInOffered(connection, FakeServer { throw IOException("down") }.http))
    }

    @Test
    fun startSendsTheAddressAndAppFlagAndReturnsTheAttempt() = runBlocking<Unit> {
        val fake = FakeServer { 200 to fixtureText("email-start-app") }
        val attempt = CompanionClient.startEmailSignIn(connection, "dana@example.com", fake.http)
        assertEquals("Qm9vazNyLXNpZ24taW4tYXR0ZW1wdC10b2tlbi0wMDE", attempt)
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/email/start", request.url.encodedPath)
        assertNull(request.header("Authorization"))
        val body = fake.body(request)
        assertEquals("dana@example.com", body["email"]?.jsonPrimitive?.content)
        assertEquals("true", body["app"]?.jsonPrimitive?.content)
        assertNull(body["attempt"])
    }

    @Test
    fun startWithoutAnAttemptFails() = runBlocking<Unit> {
        val fake = FakeServer { 200 to """{"ok":true}""" }
        assertFailsWith<APIError.Transport> {
            CompanionClient.startEmailSignIn(connection, "dana@example.com", fake.http)
        }
    }

    @Test
    fun verifySendsDigitsOnlyWithTheAttemptAndDecodesThePairingAnswer() = runBlocking<Unit> {
        val fake = FakeServer { 200 to fixtureText("email-verify-app") }
        val response = CompanionClient.verifyEmailSignIn(
            connection, "dana@example.com", "1234 5678", "attempt-1", "Pixel", fake.http,
        )
        assertEquals("seira_sess_Em4iLvRf8nQ2xT7kP3wZ6yB9cD1hJ5gA0sU8mN2o", response.token)
        assertEquals(listOf("client"), response.session.scopes)
        assertEquals("env_7f3a9c", response.environment.environmentId)
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/api/auth/email/verify", request.url.encodedPath)
        assertNull(request.header("Authorization"))
        val body = fake.body(request)
        assertEquals("dana@example.com", body["email"]?.jsonPrimitive?.content)
        assertEquals("12345678", body["code"]?.jsonPrimitive?.content)
        assertEquals("Pixel", body["label"]?.jsonPrimitive?.content)
        assertEquals("true", body["app"]?.jsonPrimitive?.content)
        assertEquals("attempt-1", body["attempt"]?.jsonPrimitive?.content)
    }

    @Test
    fun wrongCodeShowsTheServerMessage() = runBlocking<Unit> {
        val fake = FakeServer { 401 to fixtureText("email-verify-wrong") }
        val error = assertFailsWith<APIError.Status> {
            CompanionClient.verifyEmailSignIn(connection, "dana@example.com", "12345678", "attempt-1", "Pixel", fake.http)
        }
        assertEquals(401, error.code)
        assertEquals("that code is wrong or has expired; request a new one", error.message)
    }

    @Test
    fun inviteLinkCarriesTheServerAndTheAddress() {
        val invite = assertNotNull(EmailSignInInvite.parse("https://mini.example:8443/pair?email=dana%2Btag%40example.com"))
        assertEquals("dana+tag@example.com", invite.email)
        assertEquals("https://mini.example:8443", invite.connection.activeEndpoint?.url)
    }

    @Test
    fun inviteLinkWithoutAnAddressStillChoosesTheServer() {
        val invite = assertNotNull(EmailSignInInvite.parse("https://mini.example/pair"))
        assertNull(invite.email)
        assertEquals("https://mini.example", invite.connection.activeEndpoint?.url)
    }

    @Test
    fun malformedInviteLinksAreRejected() {
        val long = "a".repeat(250) + "%40example.com"
        for (bad in listOf(
            "https://mini.example/pair?email=nobody",
            "https://mini.example/pair?email=",
            "https://mini.example/pair?email=a%20b%40example.com",
            "https://mini.example/pair?email=a%0Ab%40example.com",
            "https://mini.example/pair?email=$long",
            "https://mini.example/pair?other=x",
            "https://mini.example/pair?email=a%40b.c&email=d%40e.f",
            "https://mini.example/other?email=a%40b.c",
            "https://mini.example/pair?email=a%40b.c#code=ABCDEFGHJKLM",
            "https://user:pw@mini.example/pair?email=a%40b.c",
            "http://public.example/pair?email=a%40b.c",
            "http://mini.example/pair?email=a%40b.c",
            "https://mini.example/pair?email=%20a%40b.c",
            "https://mini.example/pair?email=a%40b.c%20",
            "ftp://mini.example/pair",
        )) assertNull(EmailSignInInvite.parse(bad), bad)
    }

    @Test
    fun codeLinksStayWithThePairingParser() {
        val link = "https://mini.example/pair#code=ABCD-EFGH-JKLM"
        assertNotNull(PairingInvite.parse(link))
        assertNull(EmailSignInInvite.parse(link))
        assertNull(PairingInvite.parse("https://mini.example/pair?email=a%40b.c"))
        assertNull(PairingInvite.parse("https://mini.example/pair"))
    }

    @Test
    fun signingInStoresTheBearerLikeAServerPairing() = runBlocking<Unit> {
        val fake = FakeServer { 200 to fixtureText("email-verify-app") }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store()
        val tokens = Tokens()
        val session = Session(
            scope, store, tokens, InMemoryOnboardingStore(), { "Pixel" }, httpClient = fake.http,
            eventsFn = { _, _, _ -> flow { awaitCancellation() } },
        )
        try {
            session.signInWithEmail(connection, "dana@example.com", "12345678", "attempt-1")
            val saved = assertNotNull(store.saved)
            assertEquals("Acme team", saved.name)
            assertEquals("env_7f3a9c", saved.serverEnvironmentId)
            assertEquals(listOf("client"), saved.serverScopes)
            assertEquals("seira_sess_Em4iLvRf8nQ2xT7kP3wZ6yB9cD1hJ5gA0sU8mN2o", tokens.values[saved.id])
            val serialized = CompanionJson.encodeToString(Connection.serializer(), saved)
            assertFalse(serialized.contains("seira_sess_"))
            assertFalse(serialized.contains("attempt-1"))
            assertTrue(fake.requests.any { it.url.encodedPath == "/api/auth/email/verify" })
        } finally {
            session.disconnect()
            scope.cancel()
        }
    }

    @Test
    fun aRejectedCodeSavesNothing() = runBlocking<Unit> {
        val fake = FakeServer { 401 to fixtureText("email-verify-wrong") }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = Store()
        val tokens = Tokens()
        val session = Session(
            scope, store, tokens, InMemoryOnboardingStore(), { "Pixel" }, httpClient = fake.http,
            eventsFn = { _, _, _ -> flow { awaitCancellation() } },
        )
        try {
            assertFailsWith<APIError.Status> {
                session.signInWithEmail(connection, "dana@example.com", "12345678", "attempt-1")
            }
            assertNull(store.saved)
            assertTrue(tokens.values.isEmpty())
        } finally {
            session.disconnect()
            scope.cancel()
        }
    }


    @Test
    fun linksArrivingWhileACodeIsRequestedAreHeldOrDropped() = runBlocking<Unit> {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fake = FakeServer {
            entered.countDown()
            release.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS)
            200 to fixtureText("email-start-app")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = Session(
            scope, Store(), Tokens(), InMemoryOnboardingStore(), { "Pixel" }, httpClient = fake.http,
            eventsFn = { _, _, _ -> flow { awaitCancellation() } },
        )
        try {
            session.beginPairing()
            val start = scope.async { session.startEmailSignIn(connection, "dana@example.com") }
            assertTrue(entered.await(TestWaits.ASYNC_MS, TimeUnit.MILLISECONDS))
            session.receivePairingURL("https://other.example/pair#code=ABCD-EFGH-JKLM")
            session.receivePairingURL("https://other.example/pair?email=a%40b.c")
            assertNull(session.pairingInvite.value)
            assertNull(session.emailSignInInvite.value)
            release.countDown()
            assertTrue(start.await().isNotEmpty())
            assertEquals("https://other.example", session.pairingInvite.value?.connection?.activeEndpoint?.url)
            assertNull(session.emailSignInInvite.value)
        } finally {
            release.countDown()
            session.disconnect()
            scope.cancel()
        }
    }

    @Test
    fun startWaitsTwentySecondsAndVerifyEightSeconds() = runBlocking<Unit> {
        val start = FakeServer { 200 to fixtureText("email-start-app") }
        CompanionClient.startEmailSignIn(connection, "dana@example.com", start.http)
        assertEquals(listOf(20_000), start.readTimeouts)
        val verify = FakeServer { 200 to fixtureText("email-verify-app") }
        CompanionClient.verifyEmailSignIn(connection, "dana@example.com", "12345678", "a", "Pixel", verify.http)
        assertEquals(listOf(8_000), verify.readTimeouts)
    }

    @Test
    fun anUnprotectedRouteSendsNothing() = runBlocking<Unit> {
        val local = assertNotNull(Connection.parse("http://192.168.1.20:8799"))
        val fake = FakeServer { 200 to fixtureText("environment-email-sign-in") }
        assertNull(CompanionClient.emailSignInOffered(local, fake.http))
        assertFailsWith<APIError.Transport> { CompanionClient.startEmailSignIn(local, "dana@example.com", fake.http) }
        assertFailsWith<APIError.Transport> {
            CompanionClient.verifyEmailSignIn(local, "dana@example.com", "12345678", "a", "Pixel", fake.http)
        }
        assertTrue(fake.requests.isEmpty())
        assertNull(CompanionClient.emailSignInTarget(local))
    }

    @Test
    fun aTailnetRouteIsProtected() = runBlocking<Unit> {
        val tailnet = assertNotNull(Connection.parse("http://box.tail1234.ts.net:8799"))
        val fake = FakeServer { 200 to fixtureText("email-start-app") }
        CompanionClient.startEmailSignIn(tailnet, "dana@example.com", fake.http)
        assertEquals(1, fake.requests.size)
        assertEquals("box.tail1234.ts.net:8799", CompanionClient.emailSignInTarget(tailnet))
    }

    @Test
    fun targetNamesTheHostTheWayTheEmailDoes() {
        assertEquals("team.example.com", CompanionClient.emailSignInHost("https://team.example.com"))
        assertEquals("team.example.com", CompanionClient.emailSignInHost("https://team.example.com:443"))
        assertEquals("team.example.com:8443", CompanionClient.emailSignInHost("https://team.example.com:8443"))
        assertEquals("100.64.0.5:8799", CompanionClient.emailSignInHost("http://100.64.0.5:8799"))
        assertEquals("100.64.0.5", CompanionClient.emailSignInHost("http://100.64.0.5:80"))
        assertEquals("[fd00::1]:8443", CompanionClient.emailSignInHost("https://[fd00::1]:8443"))
        assertEquals("team.example.com", CompanionClient.emailSignInTarget(
            assertNotNull(Connection.parse("https://team.example.com")),
        ))
    }

    @Test
    fun aRedirectIsAnErrorAndTheOtherHostGetsNothing() = runBlocking<Unit> {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName("team.example.com")
            .addSubjectAlternativeName("other.example.com")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val other = MockWebServer().apply {
            useHttps(serverTls.sslSocketFactory(), false)
            enqueue(MockResponse().setBody(fixtureText("email-start-app")))
            enqueue(MockResponse().setBody(fixtureText("email-verify-app")))
            enqueue(MockResponse().setBody(fixtureText("environment-email-sign-in")))
            start()
        }
        val team = MockWebServer().apply {
            useHttps(serverTls.sslSocketFactory(), false)
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(302)
                    .setHeader("Location", "https://other.example.com:${other.port}${request.path}")
            }
            start()
        }
        try {
            val http = OkHttpClient.Builder()
                .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .dns(object : Dns {
                    override fun lookup(hostname: String) = listOf(InetAddress.getLoopbackAddress())
                })
                .build()
            val target = assertNotNull(Connection.parse("https://team.example.com:${team.port}"))
            assertFailsWith<APIError.Status> { CompanionClient.startEmailSignIn(target, "dana@example.com", http) }
            assertFailsWith<APIError.Status> {
                CompanionClient.verifyEmailSignIn(target, "dana@example.com", "12345678", "a", "Pixel", http)
            }
            assertNull(CompanionClient.emailSignInOffered(target, http))
            assertEquals(0, other.requestCount)
            assertEquals(3, team.requestCount)
        } finally {
            team.shutdown()
            other.shutdown()
        }
    }

    private class FakeServer(val answer: (Request) -> Pair<Int, String>) {
        val requests = CopyOnWriteArrayList<Request>()
        val readTimeouts = CopyOnWriteArrayList<Int>()
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            readTimeouts += chain.readTimeoutMillis()
            val (status, body) = answer(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()

        fun body(request: Request): JsonObject =
            CompanionJson.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
    }

    private class Store : ConnectionStore {
        var saved: Connection? = null
        override suspend fun loadRegistry() = ConnectionRegistryRestore(
            ConnectionRegistry(listOfNotNull(saved), saved?.id), migratedLegacyConnection = false,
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
