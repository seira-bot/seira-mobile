package bot.seira.companion.core

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

class AutomationProblemsTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val frames = MutableSharedFlow<StreamFrame>(replay = 16)
    private val asked = CopyOnWriteArrayList<String>()

    @Volatile private var runs = emptyList<RoutineRun>()
    @Volatile private var readCode = 200
    @Volatile private var refused = emptySet<String>()

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val call = "${request.method} ${request.path?.substringBefore('?')}"
                asked += call
                return when {
                    call == READ -> json(
                        CompanionJson.encodeToString(RoutinesResponse.serializer(), RoutinesResponse(listOf(ROUTINE), runs)), readCode,
                    )
                    refused.any { call == seen(it) } -> json("""{"error":"no such active run"}""", 404)
                    call.endsWith("/seen") -> {
                        synchronized(asked) { runs = runs.map { if (call == seen(it.id)) it.copy(seenAt = 1.0) else it } }
                        json("{}")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test
    fun aFailedAndAMissedRunNeedALook() {
        assertEquals(listOf("a", "b"), problems(run("a", "failed"), run("b", "missed")))
    }

    @Test
    fun aSeenRunDoesNot() {
        assertEquals(emptyList(), problems(run("a", "failed", seenAt = 5.0)))
    }

    @Test
    fun aRunThatFinishedStillRunsOrWasStoppedDoesNot() {
        val statuses = listOf("completed", "running", "queued", "waiting", "cancelled", "later")
        assertEquals(emptyList(), problems(*statuses.map { run(it, it) }.toTypedArray()))
    }

    @Test
    fun aRunOfAnAutomationThatIsNotListedDoesNot() {
        assertEquals(emptyList(), problems(run("a", "failed", routineId = "deleted")))
    }

    @Test
    fun aRunOfAnAutomationWhoseBotIsGoneDoesNot() {
        val unseen = RoutinesResponse(listOf(ROUTINE), listOf(run("a", "failed"))).unseenProblemRuns()
        assertEquals(1, unseen.ofBots(listOf(BOT)).size)
        assertEquals(emptyList(), unseen.ofBots(emptyList()))
    }

    @Test
    fun aReadThatStartedBeforeTheMarkDoesNotBringTheRunBack() = runBlocking {
        val problems = AutomationProblems()
        val answer = RoutinesResponse(listOf(ROUTINE), listOf(run("a", "failed")))
        problems.finishRead(problems.startRead(), answer)
        val late = problems.startRead()
        problems.markSeen(listOf(BOT)) {}
        problems.finishRead(late, answer)
        assertEquals(emptyList(), problems.unseen.value)

        problems.finishRead(problems.startRead(), answer)
        assertEquals(1, problems.unseen.value.size, "the computer can ask for attention again")
    }

    @Test
    fun aReadOfTheComputerBeforeIsDropped() {
        val problems = AutomationProblems()
        val late = problems.startRead()
        problems.reset()
        problems.finishRead(late, RoutinesResponse(listOf(ROUTINE), listOf(run("a", "failed"))))
        assertEquals(emptyList(), problems.unseen.value)
    }

    @Test
    fun openingTheTabMarksEachRunOnce() = runBlocking {
        runs = listOf(run("a", "failed"), run("b", "missed"), run("c", "completed"), run("d", "failed", seenAt = 1.0))
        val session = live()
        until { session.unseenProblemRuns.value.size == 2 }
        listOf(async(Dispatchers.Default) { session.lookAtAutomations() }, async(Dispatchers.Default) { session.lookAtAutomations() }).awaitAll()
        session.lookAtAutomations()

        assertEquals(emptyList(), session.unseenProblemRuns.value)
        assertEquals(listOf(seen("a"), seen("b")), asked.filter { it.endsWith("/seen") }.sorted())
        assertNull(session.actionError)
    }

    @Test
    fun aFailedCallKeepsTheRunForTheNextTime() = runBlocking {
        runs = listOf(run("a", "failed"), run("b", "failed"))
        refused = setOf("a")
        val session = live()
        session.lookAtAutomations()
        assertEquals(listOf("a"), session.unseenProblemRuns.value.map { it.id })
        assertNull(session.actionError)

        refused = emptySet()
        session.lookAtAutomations()
        assertEquals(emptyList(), session.unseenProblemRuns.value)
        assertEquals(2, asked.count { it == seen("a") })
        assertEquals(1, asked.count { it == seen("b") })
    }

    @Test
    fun aRunFrameAndALostReadAreReadAgainWithNoScreenOpen() = runBlocking {
        val session = live()
        until { READ in asked }
        readCode = 500
        runs = listOf(run("a", "failed"))
        val before = asked.size
        frames.emit(StreamFrame(Frame.Unknown("routine.run"), seq = 2))
        until { asked.size > before }
        readCode = 200
        until { session.unseenProblemRuns.value.size == 1 }
        assertNull(session.actionError)
        assertTrue(asked.none { it.endsWith("/seen") })
    }

    @Test
    fun theDotReadAsksForLessThanEveryRun() = runBlocking {
        val client = CompanionClient(requireNotNull(Connection.parse(server.url("/").toString())), "device-token")
        client.routines(since = 5)
        assertEquals("/api/routines?since=5", server.takeRequest().path)
        client.routines()
        assertEquals("/api/routines", server.takeRequest().path)
    }

    private fun problems(vararg runs: RoutineRun): List<String> =
        RoutinesResponse(listOf(ROUTINE), runs.toList()).unseenProblemRuns().map { it.id }

    private fun run(id: String, status: String, seenAt: Double? = null, routineId: String = ROUTINE.id) = RoutineRun(
        id = id, routineId = routineId, routineName = "Pulse", botId = BOT.id, runOn = "maus", scheduledFor = 1.0,
        status = status, manual = false, createdAt = 1.0, seenAt = seenAt,
    )

    private fun seen(id: String) = "POST /api/routine-runs/$id/seen"

    private fun json(body: String, code: Int = 200): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private suspend fun live(): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        val session = Session(
            scope = scope,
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
            eventsFn = { _, _, _ -> frames },
            hydrateFn = { _, _ -> Fleet(listOf(BOT), emptyList()) },
        )
        session.awaitRestored()
        scope.launch { AutomationsKeeper(session).run() }
        frames.emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = false), seq = 1))
        session.connect()
        until { session.status.value == Session.Status.Live }
        return session
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(TestWaits.ASYNC_MS) {
        while (!condition()) delay(10)
    }

    private companion object {
        const val READ = "GET /api/routines"

        val BOT: Bot = CompanionJson.decodeFromString(
            Bot.serializer(),
            """{"id":"bot-atlas","threadId":"thread-atlas","name":"Atlas","title":"","description":"","notifications":true,
                "color":"green","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}""",
        )
        val ROUTINE: Routine = CompanionJson.decodeFromString(
            Routine.serializer(),
            """{"id":"routine-1","name":"Pulse","prompt":"Check","botId":"bot-atlas","runOn":"maus","enabled":true,
                "schedule":{"type":"daily","time":"09:00"},"durationMinutes":30,"createdAt":1.0,"updatedAt":1.0}""",
        )
    }
}
