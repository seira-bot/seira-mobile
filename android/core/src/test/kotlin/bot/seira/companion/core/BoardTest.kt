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
        assertEquals("/api/board?goals=1", request.path)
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

    @Test
    fun onlyTheMovesOfTheComputerAreOffered() {
        val moves = decodeFixture<BoardView>("board").cards.mapNotNull { card -> card.move?.let { card.id to it } }
        assertEquals(
            listOf(
                "todo:td3" to BoardColumn.WORKING,
                "handoff:h4" to BoardColumn.DONE,
                "thread:thread-t2" to BoardColumn.DONE,
                "handoff:h7" to BoardColumn.DONE,
                "todo:td2" to BoardColumn.DONE,
            ),
            moves,
        )
        assertEquals(
            mapOf("todo:td3" to BoardColumn.WORKING, "todo:td4" to BoardColumn.TODO),
            decodeFixture<BoardView>("board-todos").cards.associate { it.id to it.move },
        )
        assertTrue(decodeFixture<BoardView>("board-empty").cards.isEmpty())
    }

    @Test
    fun aGoalIsOneCardAndItsPartsAreNot() {
        val state = goals()
        assertEquals(emptyList(), state.cardsIn(BoardColumn.TODO))
        assertEquals(listOf("goal:t1", "goal:t2"), state.cardsIn(BoardColumn.NEEDS_YOU).map { it.id })
        assertEquals(listOf("goal:t3"), state.cardsIn(BoardColumn.DONE).map { it.id })
        assertEquals(0, state.cardsIn(BoardColumn.TODO).size)
        assertEquals(1, state.cardsIn(BoardColumn.DONE).size)

        val trip = requireNotNull(state.goal("goal:t1"))
        assertEquals("Plan the summer trip", trip.title)
        assertEquals(BoardProgress(done = 1, total = 4), state.progressOf(trip))
        assertNull(state.goal("handoff:h1"))
    }

    @Test
    fun everyQuestionOfAGoalCountsInNeedsYou() {
        val state = goals()
        assertEquals(2, state.needsYouIn("goal:t1"))
        assertEquals(1, state.needsYouIn("goal:t2"))
        assertEquals(0, state.needsYouIn("goal:t3"))
        assertEquals(3, state.needsYouCards().size)

        val alone = BoardState(cards = listOf(BoardCard(id = "g", column = BoardColumn.NEEDS_YOU, isGoal = true)))
        assertEquals(1, alone.needsYouCards().size, "a goal that is shown counts, also without its parts")
    }

    @Test
    fun thePartsThatNeedThePersonComeFirst() {
        assertEquals(
            listOf("handoff:h4", "handoff:h2", "handoff:h3", "handoff:h1"),
            goals().partsOf("goal:t1").map { it.id },
        )
        fun part(id: String, column: BoardColumn, idle: Boolean = false, at: Double = 0.0) =
            BoardCard(id = id, column = column, parentCardId = "g", isIdle = idle, updatedAt = at)
        val mixed = BoardState(
            cards = listOf(
                part("idle", BoardColumn.WORKING, idle = true, at = 9.0),
                part("done", BoardColumn.DONE, at = 8.0),
                part("old", BoardColumn.WORKING, at = 1.0),
                part("new", BoardColumn.WORKING, at = 2.0),
                BoardCard(id = "g", column = BoardColumn.WORKING, isGoal = true, parentCardId = "g"),
            ),
        )
        assertEquals(listOf("new", "old", "done", "idle"), mixed.partsOf("g").map { it.id })
        assertEquals(listOf("g"), mixed.cardsIn(BoardColumn.WORKING).map { it.id }, "a goal is never hidden as a part")
        assertEquals(BoardProgress(done = 1, total = 4), mixed.progressOf(requireNotNull(mixed.goal("g"))))
    }

    @Test
    fun aPartSaysItsQuestionElseTheNewestWords() {
        val parts = goals().partsOf("goal:t1") + goals().partsOf("goal:t2")
        assertEquals(
            mapOf(
                "handoff:h4" to "Which week?",
                "handoff:h2" to "Sea view or garden view?",
                "handoff:h3" to null,
                "handoff:h1" to null,
                "thread:thread-t2" to "I will look at the albums next.",
                "handoff:h5" to null,
            ),
            parts.associate { it.id to it.words },
        )
    }

    @Test
    fun aStuckConversationIsMarked() {
        assertEquals(listOf("thread:thread-t2"), goals().cards.orEmpty().filter { it.isStuck }.map { it.id })
    }

    @Test
    fun onlyThePartsOfAGoalOfferAMove() {
        val moves = goals().cards.orEmpty().filter { it.move != null }.map { it.id }
        assertEquals(listOf("handoff:h4", "handoff:h2", "thread:thread-t2"), moves)
    }

    @Test
    fun aComputerWithoutGoalsShowsEveryHandOff() {
        val cards = decodeFixture<BoardView>("board").cards
        val state = BoardState(cards = cards)
        BoardColumn.entries.forEach { column ->
            assertEquals(cards.filter { it.column == column }, state.cardsIn(column))
            assertEquals(cards.filter { it.column == column && column == BoardColumn.NEEDS_YOU }, state.needsYouCards().filter { it.column == column })
        }
    }

    @Test
    fun aPartWhoseGoalIsMissingShowsAsItsOwnCard() {
        val state = BoardState(cards = goals().cards.orEmpty().filter { it.id != "goal:t1" })
        assertEquals(listOf("handoff:h3"), state.cardsIn(BoardColumn.TODO).map { it.id })
        assertEquals(listOf("handoff:h4", "handoff:h2", "goal:t2"), state.cardsIn(BoardColumn.NEEDS_YOU).map { it.id })
        assertEquals(3, state.needsYouCards().size)
        assertEquals(listOf("goal:t3", "handoff:h1"), state.cardsIn(BoardColumn.DONE).map { it.id })
    }

    @Test
    fun oddGoalFieldsDoNotDropTheCard() {
        val view = CompanionJson.decodeFromString<BoardView>(
            """{"cards":[{"id":"g","kind":"goal","column":"working","children":"many","stuck":"yes","idle":1,"statusLine":{}}]}""",
        )
        assertEquals(listOf(BoardCard(id = "g", column = BoardColumn.WORKING, isGoal = true)), view.cards)
    }

    private fun goals() = BoardState().after(BoardAnswer.View(decodeFixture<BoardView>("board-goals")))

    @Test
    fun aRepeatingTodoMovesOnlyToDone() {
        val view = CompanionJson.decodeFromString<BoardView>(
            """{"cards":[${listOf("todo", "needs-you", "done").joinToString(",") {
                """{"id":"$it","kind":"todo","column":"$it","botId":"b","routineId":"r"}"""
            }}]}""",
        )
        assertEquals(listOf(null, BoardColumn.DONE, null), view.cards.map { it.move })
    }

    @Test
    fun aComputerWithTheMoveRouteIsAskedOnceAndNothingMoves() = runTest {
        val session = session()
        session.checkBoardMoves()
        assertEquals(0, server.requestCount, "no Board, no question")

        server.enqueue(fixture("board"))
        session.loadBoard()
        server.takeRequest()
        server.enqueue(fixture("board-move-empty-body", code = 400))
        session.checkBoardMoves()
        session.checkBoardMoves()

        val request = server.takeRequest()
        assertEquals("POST /api/board/move", "${request.method} ${request.path}")
        assertEquals("{}", request.body.readUtf8())
        assertEquals(2, server.requestCount)
        assertTrue(session.boardMovesOffered.value)

        session.signOutAndAwait()
        assertFalse(session.boardMovesOffered.value)
    }

    @Test
    fun aComputerWithoutTheMoveRouteKeepsTheBoardReadable() = runTest {
        for ((name, code) in listOf("board-move-no-route" to 404, "board-admin-only" to 403)) {
            val session = session()
            server.enqueue(fixture("board"))
            session.loadBoard()
            server.enqueue(fixture(name, code))
            session.checkBoardMoves()
            val asked = server.requestCount
            session.checkBoardMoves()

            assertEquals(asked, server.requestCount, "$name is a clear answer")
            assertFalse(session.boardMovesOffered.value)
            assertEquals(14, session.board.value.cards?.size)
        }
    }

    @Test
    fun anUnclearAnswerIsAskedAgain() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        server.enqueue(MockResponse().setResponseCode(502))
        session.checkBoardMoves()
        assertFalse(session.boardMovesOffered.value)
        server.enqueue(fixture("board-move-empty-body", code = 400))
        session.checkBoardMoves()
        assertTrue(session.boardMovesOffered.value)
        assertNull(session.actionError)
    }

    @Test
    fun aMoveIsSentAndTheBoardIsReadAgain() = runTest {
        val session = session()
        server.enqueue(json("""{"ok":true}"""))
        server.enqueue(fixture("board-todos"))

        assertEquals(BoardMoveOutcome.Moved, session.moveBoardCard("todo:td3", BoardColumn.WORKING))

        val request = server.takeRequest()
        assertEquals("POST /api/board/move", "${request.method} ${request.path}")
        assertEquals("""{"cardId":"todo:td3","column":"working"}""", request.body.readUtf8())
        assertEquals("GET /api/board?goals=1", server.takeRequest().let { "${it.method} ${it.path}" })
        assertEquals(2, session.board.value.cards?.size)
    }

    @Test
    fun aRefusedMoveKeepsTheCardsAndTheReason() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        val before = session.board.value
        server.enqueue(fixture("board-move-refused", code = 409))

        assertEquals(
            BoardMoveOutcome.Failed("only a todo in To do can start"),
            session.moveBoardCard("todo:td3", BoardColumn.WORKING),
        )
        assertEquals(before, session.board.value)
        assertEquals(2, server.requestCount)
        assertNull(session.actionError)
    }

    @Test
    fun aCardThatIsGoneReadsTheBoardAgain() = runTest {
        val session = session()
        server.enqueue(fixture("board-move-card-gone", code = 404))
        server.enqueue(fixture("board-empty"))
        assertEquals(BoardMoveOutcome.Gone, session.moveBoardCard("todo:gone", BoardColumn.WORKING))
        assertTrue(session.board.value.isEmpty)
    }

    @Test
    fun aMoveOnAComputerThatLostTheRouteHidesTheMoves() = runTest {
        val session = session()
        server.enqueue(fixture("board"))
        session.loadBoard()
        server.enqueue(fixture("board-move-empty-body", code = 400))
        session.checkBoardMoves()
        server.enqueue(fixture("board-move-no-route", code = 404))
        assertEquals(BoardMoveOutcome.Failed(null), session.moveBoardCard("todo:td3", BoardColumn.WORKING))
        assertFalse(session.boardMovesOffered.value)
        assertEquals(14, session.board.value.cards?.size)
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
