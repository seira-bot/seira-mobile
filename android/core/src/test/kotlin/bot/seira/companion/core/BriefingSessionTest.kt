package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class BriefingSessionTest {
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aRefusedActionIsABriefingRefusalAndLeavesTheAccessAlone() = runTest {
        val session = session()
        val binding = assertNotNull(session.accessBinding())
        val generation = session.accessGeneration.value
        server.enqueue(MockResponse().setResponseCode(403).setHeader("Content-Type", "application/json").setBody("""{"error":"no"}"""))

        val result = session.briefingAction(binding, "a", BriefingAction.SKIP)

        assertIs<BriefingRefused>(result.exceptionOrNull())
        assertTrue(session.status.value !is Session.Status.Unauthorized)
        assertEquals(generation, session.accessGeneration.value)
        assertTrue(session.isServing(binding))
    }

    @Test
    fun anUnpairedAnswerStillEndsAccess() = runTest {
        val session = session()
        val binding = assertNotNull(session.accessBinding())
        val generation = session.accessGeneration.value
        server.enqueue(MockResponse().setResponseCode(401).setHeader("Content-Type", "application/json").setBody("""{"error":"no"}"""))

        assertTrue(session.briefingAction(binding, "a", BriefingAction.SKIP).isFailure)

        assertEquals(generation + 1, session.accessGeneration.value)
        assertEquals(Session.Status.Unauthorized, session.status.value)
    }

    /** A scheduled call keeps the access that the person answered it with, also on the same computer. */
    @Test
    fun aCallAnsweredBeforeAccessEndedReachesNoComputer() = runTest {
        val session = session()
        val answered = assertNotNull(session.accessBinding())
        server.enqueue(MockResponse().setResponseCode(401).setHeader("Content-Type", "application/json").setBody("""{"error":"no"}"""))
        assertTrue(session.briefingAction(answered, "a", BriefingAction.SKIP).isFailure)
        val sent = server.requestCount

        assertFailsWith<APIError.Transport> { session.startLiveCall("b1", "t1", "offer", answered) }

        assertEquals(sent, server.requestCount)
        assertEquals(answered.runtime, session.runtimeBinding())
    }

    private suspend fun TestScope.session(): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        return Session(
            scope = backgroundScope,
            connectionStore = object : ConnectionStore {
                override suspend fun load(): Connection = connection
                override suspend fun save(connection: Connection) = Unit
                override suspend fun clear() = Unit
                override suspend fun loadRegistry() = ConnectionRegistryRestore(
                    ConnectionRegistry(listOf(connection), connection.id),
                    migratedLegacyConnection = false,
                )
            },
            tokenStore = object : TokenStore {
                override suspend fun save(connectionId: String, token: String) = Unit
                override suspend fun read(connectionId: String): TokenStore.ReadResult =
                    TokenStore.ReadResult.Found("device-token")
                override suspend fun remove(connectionId: String) = Unit
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ -> emptyFlow() },
            hydrateFn = { _, _ -> Fleet(emptyList(), emptyList()) },
        ).also { it.awaitRestored() }
    }
}
