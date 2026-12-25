package bot.seira.companion.core

import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import okhttp3.mockwebserver.SocketPolicy

/**
 * `board-needs-you.json` is the Board of one question, one failed hand-off, one failed run and one todo with no bot.
 * `board-needs-you-answered.json` is the same Board after the person answered the question.
 */
class NeedsYouTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val reads = AtomicInteger()
    private val frames = MutableSharedFlow<StreamFrame>(replay = 16)

    private val failedRun = Frame.Notify(
        NotificationFrame("routine-failed", "bot-atlas", "Atlas", "thread-atlas", "Atlas", "The sheet was not found."),
    )

    @Volatile private var board = answer("board-needs-you")

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/api/board?goals=1") return MockResponse().setResponseCode(404)
                reads.incrementAndGet()
                return board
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
    fun aQuestionAFailedHandOffAndAFailedRunAreThree() {
        val needs = fleet(asking = true).needsYou(board("board-needs-you", waiting = setOf("thread-other")))
        assertEquals(3, needs.count)
        assertEquals(setOf<ChatTarget>(ChatTarget.Bot("bot-atlas", "thread-other")), needs.chats)
        assertEquals(listOf("routine:r1", "handoff:h1"), needs.cards.map { it.id }, "the question has no second row")
    }

    @Test
    fun oneAnswerLeavesTwoBeforeAndAfterTheNextRead() {
        val state = fleet(asking = false)
        assertEquals(2, state.needsYou(board("board-needs-you", waiting = setOf("thread-other"))).count)
        assertEquals(2, state.needsYou(board("board-needs-you-answered")).count)
    }

    @Test
    fun aQuestionThatThePhoneDoesNotKnowOfStaysACard() {
        val needs = fleet(asking = false).needsYou(board("board-needs-you"))
        assertEquals(listOf("thread:thread-other", "routine:r1", "handoff:h1"), needs.cards.map { it.id })
    }

    @Test
    fun aFailureInAChatThatAsksIsItsOwnItem() {
        val state = BoardState(
            cards = listOf(
                BoardCard("handoff:a", BoardColumn.NEEDS_YOU, BoardCardState.FAILED, threadId = "thread-other"),
                BoardCard("handoff:b", BoardColumn.NEEDS_YOU, BoardCardState.NEEDS_INPUT, threadId = "thread-other"),
                BoardCard("thread:c", BoardColumn.NEEDS_YOU, BoardCardState.WAITING_ON_YOU, threadId = "thread-atlas", isStuck = true),
            ),
        )
        val needs = fleet(asking = true).needsYou(state)
        assertEquals(listOf("handoff:a", "thread:c"), needs.cards.map { it.id })
        assertEquals(3, needs.count)
    }

    @Test
    fun anUnreadReplyDoesNotCount() {
        val state = fleet(asking = false, unread = true)
        assertEquals(1, state.unreadCount)
        assertEquals(0, state.needsYou(board("board-empty")).count)
    }

    @Test
    fun theIconFollowsTheBoardWithNoScreenOpen() = runBlocking {
        val sink = Badges()
        val session = live(sink)
        until { sink.last == 3 }

        board = answer("board-needs-you-answered")
        val before = reads.get()
        frames.emit(StreamFrame(Frame.Bot(bot(asking = false)), seq = 2))
        until { sink.last == 2 }
        until { reads.get() > before }
        until { session.board.value.cards?.size == 4 }
        assertEquals(2, sink.last)

        board = answer("board-empty")
        frames.emit(StreamFrame(Frame.Unknown("routine.run"), seq = 3))
        until { sink.last == 0 }
    }

    @Test
    fun aNotificationCarriesTheNumberThatIncludesItsOwnQuestion() = runBlocking {
        board = answer("board-empty")
        val sink = Badges()
        val session = live(sink, asking = false)
        until { session.board.value.isEmpty }
        frames.emit(StreamFrame(Frame.Bot(bot(asking = true)), seq = 2))
        frames.emit(StreamFrame(Frame.Notify(NotificationFrame("reply", "bot-atlas", "Atlas", "thread-other", "Atlas", "Which one?")), seq = 3))
        until { sink.withNotification != null }
        assertEquals(1, sink.withNotification)
    }

    @Test
    fun aNotificationAboutAFailedRunCarriesTheNumberThatIncludesIt() = runBlocking {
        board = answer("board-empty")
        val sink = Badges()
        val session = live(sink, asking = false)
        until { session.board.value.isEmpty }
        board = answer("board-needs-you-answered")
        frames.emit(StreamFrame(failedRun, seq = 2))
        until { sink.withNotification != null }
        assertEquals(2, sink.withNotification)
    }

    @Test
    fun aNotificationAboutAFailedRunArrivesWhenTheBoardDoesNotAnswer() = runBlocking {
        val sink = Badges()
        val session = live(sink, asking = false)
        until { session.board.value.cards != null }
        board = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
        frames.emit(StreamFrame(failedRun, seq = 2))
        until { sink.withNotification != null }
        assertEquals(3, sink.withNotification)
    }

    @Test
    fun aFailedReadIsTriedAgainWithNoOtherChange() = runBlocking {
        board = answer("board-empty", code = 500)
        val sink = Badges()
        val session = live(sink, asking = false)
        until { session.board.value.problem == BoardState.Problem.FAILED }
        board = answer("board-needs-you-answered")
        until { sink.last == 2 }
    }

    @Test
    fun anAnswerCountsWhileTheNextReadFails() = runBlocking {
        val sink = Badges()
        val session = live(sink)
        until { sink.last == 3 }
        board = answer("board-empty", code = 500)
        frames.emit(StreamFrame(Frame.Bot(bot(asking = false)), seq = 2))
        until { session.board.value.problem == BoardState.Problem.FAILED }
        assertEquals(2, sink.last)
    }

    @Test
    fun aComputerWithoutTheBoardRouteCountsTheChatsAndIsAskedOnce() = runBlocking {
        board = answer("board-no-route", code = 404)
        val sink = Badges()
        val session = live(sink)
        until { session.board.value.isUnavailable }
        until { sink.last == 1 }
        assertFalse(session.board.value.isOffered)
        assertNull(session.board.value.cards)

        frames.emit(StreamFrame(Frame.Bot(bot(asking = false)), seq = 2))
        until { sink.last == 0 }
        // Longer than the time between two reads.
        delay(2_500)
        assertEquals(1, reads.get())
    }

    private suspend fun live(sink: Badges, asking: Boolean = true): Session {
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
            notificationSink = sink,
            eventsFn = { _, _, _ -> frames },
            hydrateFn = { _, _ -> Fleet(listOf(bot(asking)), emptyList()) },
        )
        session.awaitRestored()
        scope.launch { NeedsYouKeeper(session).run() }
        frames.emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = false), seq = 1))
        session.connect()
        until { session.status.value == Session.Status.Live }
        return session
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(TestWaits.ASYNC_MS) {
        while (!condition()) delay(10)
    }

    private fun board(name: String, waiting: Set<String> = emptySet()) =
        BoardState().after(BoardAnswer.View(decodeFixture<BoardView>(name)), waiting).also { assertTrue(it.isOffered) }

    private fun fleet(asking: Boolean, unread: Boolean = false) = CompanionState(bots = listOf(bot(asking, unread)))

    /** Atlas with its main thread, and one more thread that waits for the person while [asking]. */
    private fun bot(asking: Boolean, unread: Boolean = false): Bot = CompanionJson.decodeFromString(
        Bot.serializer(),
        """{"id":"bot-atlas","threadId":"thread-atlas","name":"Atlas","title":"","description":"","notifications":true,
            "color":"green","unread":$unread,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},
            "tasks":[{"threadId":"thread-atlas","title":"Launch","createdAt":1.0,"unread":$unread},
                {"threadId":"thread-other","title":"Pick a mailing list","createdAt":2.0${if (asking) ""","activity":"waiting-on-you"""" else ""}}]}""",
    )

    private fun answer(name: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(fixtureText(name))

    private class Badges : NotificationSink {
        @Volatile var last = -1
        @Volatile var withNotification: Int? = null

        override fun deliver(notification: NotificationFrame, sequence: Int?) {
            withNotification = last
        }

        override fun setBadge(count: Int) {
            last = count
        }
    }
}
