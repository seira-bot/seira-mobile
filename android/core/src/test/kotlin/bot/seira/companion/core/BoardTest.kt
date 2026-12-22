package bot.seira.companion.core

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

@OptIn(ExperimentalCoroutinesApi::class)
class BoardTest {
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
    fun everyColumnKeepsTheOrderOfTheServer() {
        val view = decodeFixture<BoardView>("board")
        val state = BoardState().after(BoardAnswer.View(view))

        assertEquals(14, view.cards.size)
        assertTrue(view.cards.all { it.state != null }, "every state of the contract is known")
        assertEquals(listOf("handoff:h1", "todo:td1", "todo:td3"), state.cardsIn(BoardColumn.TODO).map { it.id })
        assertEquals(listOf("thread:thread-t1", "handoff:h2", "handoff:h3"), state.cardsIn(BoardColumn.WORKING).map { it.id })
        assertEquals(
            listOf("handoff:h4", "thread:thread-t2", "handoff:h7", "todo:td2"),
            state.cardsIn(BoardColumn.NEEDS_YOU).map { it.id },
        )
        assertEquals(
            listOf("handoff:h5", "handoff:h6", "thread:thread-t3", "routine:r1"),
            state.cardsIn(BoardColumn.DONE).map { it.id },
        )
        assertEquals(
            BoardCard(
                id = "handoff:h4", column = BoardColumn.NEEDS_YOU, state = BoardCardState.NEEDS_INPUT,
                title = "Book the meeting room", botId = "bot-scout", threadId = "thread-h4",
                question = "Morning or afternoon?", updatedAt = 1_767_225_120_000.0,
            ),
            view.cards.first { it.id == "handoff:h4" },
        )
    }

    @Test
    fun onlyACardThatNeedsThePersonShowsItsDetail() {
        val cards = decodeFixture<BoardView>("board").cards
        assertEquals(listOf("handoff:h4", "handoff:h7"), cards.filter { it.detail != null }.map { it.id })
        assertEquals("The printer is offline.", cards.first { it.id == "handoff:h7" }.detail)
    }

    @Test
    fun aClosedCardNamesWhoClosedIt() {
        val cards = decodeFixture<BoardView>("board").cards
        val state = CompanionState(bots = listOf(bot("bram", "t-bram")))
        assertEquals("Ada", cards.first { it.id == "handoff:h5" }.closerName(state))
        assertNull(cards.first { it.id == "thread:thread-t3" }.closerName(state))
        fun closedBy(botId: String) = BoardCard(
            id = "x", column = BoardColumn.DONE, state = BoardCardState.CLOSED, closedBy = BoardCloser("bot", botId = botId),
        )
        assertEquals("bram", closedBy("bram").closerName(state))
        assertNull(closedBy("gone").closerName(state))
    }

    @Test
    fun aCardThatCannotBePlacedIsLeftOutAndAnUnknownStateStays() {
        val view = CompanionJson.decodeFromString<BoardView>(
            """{"cards":[
                {"id":"a","column":"later","state":"queued"},
                {"id":"b","column":"working","state":"dreaming","closedBy":7},
                {"column":"todo"},
                "x",
                {"id":"b","column":"done"}
            ]}""",
        )
        assertEquals(listOf(BoardCard(id = "b", column = BoardColumn.WORKING)), view.cards)
    }

    @Test
    fun aBodyWithoutCardsIsNotReadAsAnEmptyBoard() = runTest {
        assertFailsWith<SerializationException> { CompanionJson.decodeFromString<BoardView>("""{"cards":null}""") }
        val session = session()
        server.enqueue(json("{}"))
        session.loadBoard()
        assertEquals(BoardState(problem = BoardState.Problem.FAILED), session.board.value)
    }

    @Test
    fun theBoardIsHiddenUntilTheFirstAnswer() = runTest {
        val session = session()
        assertFalse(session.board.value.isOffered)

        server.enqueue(fixture("board"))
        session.loadBoard()

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/board", request.path)
        assertTrue(session.board.value.isOffered)
        assertEquals(14, session.board.value.cards?.size)
    }

    @Test
    fun anEmptyBoardStaysVisible() = runTest {
        val session = session()
        server.enqueue(fixture("board-empty"))
        session.loadBoard()
        assertTrue(session.board.value.isOffered)
        assertTrue(session.board.value.isEmpty)
        assertNull(session.board.value.problem)
    }

    @Test
    fun aComputerWithoutTheRouteHidesTheBoardUntilItIsUpdated() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        server.enqueue(fixture("board-no-route", code = 404))
        session.loadBoard()
        assertFalse(session.board.value.isOffered)

        server.enqueue(json("""{"error":"boom"}""", code = 500))
        session.loadBoard()
        assertFalse(session.board.value.isOffered, "a failed read does not bring the Board back")

        server.enqueue(fixture("board-empty"))
        session.loadBoard()
        assertTrue(session.board.value.isOffered)
    }

    @Test
    fun anOlderServerThatAsksAClientForTheAdminScopeHidesTheBoard() = runTest {
        val session = session()
        server.enqueue(fixture("board-admin-only", code = 403))
        session.loadBoard()
        assertFalse(session.board.value.isOffered)
    }

    @Test
    fun anErrorCodeAfterTheAdminScopeSentenceStillHidesTheBoard() = runTest {
        val session = session()
        server.enqueue(json("""{"error":"forbidden: this session lacks the admin scope","errorCode":"SEI-AUTH-299"}""", 403))
        session.loadBoard()
        assertFalse(session.board.value.isOffered)
    }

    @Test
    fun noPermissionShowsInPlaceAndDropsTheCards() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        server.enqueue(fixture("board-no-permission", code = 403))
        session.loadBoard()

        assertEquals(BoardState(problem = BoardState.Problem.REFUSED), session.board.value)
        assertTrue(session.board.value.isOffered)
        assertNull(session.actionError)
    }

    @Test
    fun aFailedReadShowsInPlaceAndKeepsTheCards() = runTest {
        val session = session()
        server.enqueue(MockResponse().setResponseCode(500))
        session.loadBoard()
        assertTrue(session.board.value.isOffered)
        assertEquals(BoardState.Problem.FAILED, session.board.value.problem)

        server.enqueue(fixture("board"))
        session.loadBoard()
        assertNull(session.board.value.problem)

        server.enqueue(MockResponse().setResponseCode(500))
        session.loadBoard()
        assertEquals(BoardState.Problem.FAILED, session.board.value.problem)
        assertEquals(14, session.board.value.cards?.size)
        assertNull(session.actionError)
    }

    @Test
    fun unpairingForgetsTheBoard() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        session.signOutAndAwait()
        assertEquals(BoardState(), session.board.value)
    }

    @Test
    fun aCardOpensItsExactConversationOnly() {
        val state = CompanionState(
            bots = listOf(bot("mira", "t-home", "t-photos")),
            rooms = listOf(room("ops", "g-ops")),
        )
        fun chat(threadId: String?) =
            BoardCard(id = "x", column = BoardColumn.TODO, botId = "mira", threadId = threadId).chat(state)?.target

        assertEquals(ChatTarget.Bot("mira", "t-photos"), chat("t-photos"))
        assertEquals(ChatTarget.Room("ops", "g-ops"), chat("g-ops"))
        assertNull(chat("t-gone"))
        assertNull(chat(null))
    }

    private fun bot(id: String, vararg threads: String): Bot = CompanionJson.decodeFromString(
        """{"id":"$id","threadId":"${threads.first()}","name":"$id","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"},
            "tasks":[${threads.joinToString(",") { """{"threadId":"$it","title":"x","createdAt":1.0}""" }}]}""",
    )

    private fun room(id: String, threadId: String): Room = CompanionJson.decodeFromString(
        """{"id":"$id","threadId":"$threadId","name":"Ops","memberIds":[],"defaultResponder":{"kind":"auto"},
            "bulletin":"","unread":false,"createdAt":1.0}""",
    )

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

    private fun fixture(name: String, code: Int = 200) = json(fixtureText(name), code)

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
