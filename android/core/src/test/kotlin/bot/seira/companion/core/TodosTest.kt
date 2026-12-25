package bot.seira.companion.core

import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy

class TodosTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stamps = TodoDraft(title = "Buy **stamps**", botId = "bot-scout", note = "Ten of them")

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    @Test
    fun theChiefIsFirstThenTheBotUsedLastThenTheFirst() {
        val scout = bot("scout")
        val chief = bot("chief").copy(chiefOfStaff = true)
        val atlas = bot("atlas")

        assertEquals(chief, Todos.defaultBot(listOf(scout, chief, atlas), lastUsed = "atlas"))
        assertEquals(atlas, Todos.defaultBot(listOf(scout, atlas), lastUsed = "atlas"))
        assertEquals(scout, Todos.defaultBot(listOf(scout, atlas), lastUsed = "gone"))
        assertEquals(scout, Todos.defaultBot(listOf(scout, atlas), lastUsed = null))
        assertNull(Todos.defaultBot(emptyList(), lastUsed = "atlas"))
        assertEquals(listOf(chief, scout, atlas), Todos.bots(listOf(scout, chief, atlas)))
    }

    @Test
    fun onlyBotsThatThePersonMayChatWithAreOffered() {
        val all = listOf(
            bot("old-server"),
            bot("none").copy(yourAccess = "none"),
            bot("view").copy(yourAccess = "view", chiefOfStaff = true),
            bot("chat").copy(yourAccess = "chat"),
            bot("edit").copy(yourAccess = "edit", movedTo = JsonNull),
            bot("hidden").copy(hidden = true),
            bot("moved").copy(movedTo = JsonObject(emptyMap())),
        )
        assertEquals(listOf("old-server", "chat", "edit"), Todos.bots(all).map { it.id })
    }

    @Test
    fun theLimitsAreThoseOfTheServer() {
        assertFalse(Todos.canAdd(title = "  ", note = ""))
        assertTrue(Todos.canAdd(title = " ${"x".repeat(120)} ", note = "x".repeat(2000)))
        assertFalse(Todos.canAdd(title = "x".repeat(121), note = ""))
        assertFalse(Todos.canAdd(title = "x", note = "x".repeat(2001)))
    }

    @Test
    fun aComputerWithTheRouteIsAskedOnceAndNothingIsAdded() = runBlocking {
        val session = session()
        session.checkTodos()
        assertEquals(0, server.requestCount, "no Board, no question")

        readBoard(session, "board")
        server.enqueue(fixture("todo-empty-body", code = 400))
        session.checkTodos()
        session.checkTodos()

        val request = server.takeRequest()
        assertEquals("POST /api/todos", "${request.method} ${request.path}")
        assertEquals("{}", request.body.readUtf8())
        assertEquals(2, server.requestCount)
        assertTrue(session.todosOffered.value)

        session.signOutAndAwait()
        assertFalse(session.todosOffered.value)
    }

    @Test
    fun aComputerWithoutTheRouteIsAClearAnswer() = runBlocking {
        for ((name, code) in listOf("todo-no-route" to 404, "board-admin-only" to 403, "board-no-permission" to 403)) {
            val session = session()
            readBoard(session, "board")
            server.enqueue(fixture(name, code))
            session.checkTodos()
            val asked = server.requestCount
            session.checkTodos()

            assertEquals(asked, server.requestCount, name)
            assertFalse(session.todosOffered.value, name)
            assertEquals(14, session.board.value.cards?.size)
            server.takeRequest()
        }
    }

    @Test
    fun anUnclearAnswerToTheQuestionIsAskedAgain() = runBlocking {
        val session = session()
        readBoard(session, "board")
        server.enqueue(MockResponse().setResponseCode(502))
        session.checkTodos()
        assertFalse(session.todosOffered.value)
        server.enqueue(fixture("todo-empty-body", code = 400))
        session.checkTodos()
        assertTrue(session.todosOffered.value)
        assertNull(session.actionError)
    }

    @Test
    fun anAddedTodoIsSentOnceAndTheBoardIsReadAgain() = runBlocking {
        val session = session()
        readBoard(session, "board-empty")
        server.enqueue(fixture("todo-added"))
        server.enqueue(fixture("board-todo-added"))

        session.addTodo(stamps.copy(title = "  Buy **stamps** ", note = " Ten of them\n"))
        session.addTodo(stamps)
        assertEquals(TodoAdd.Added, session.settled())
        session.addTodo(stamps)

        val request = server.takeRequest()
        assertEquals("POST /api/todos", "${request.method} ${request.path}")
        assertEquals(
            """{"todos":[{"title":"Buy **stamps**","note":"Ten of them","botId":"bot-scout"}]}""",
            request.body.readUtf8(),
        )
        assertEquals("GET /api/board?goals=1", nextRequest())
        within { session.board.first { board -> board.cards?.map { it.id } == listOf("todo:td5") } }
        assertEquals(3, server.requestCount)

        session.forgetTodoAdd()
        assertEquals<TodoAdd>(TodoAdd.Idle, session.todoAdd.value)
    }

    @Test
    fun anEmptyNoteIsLeftOut() = runBlocking {
        val session = session()
        server.enqueue(fixture("todo-added"))
        server.enqueue(fixture("board-todo-added"))
        session.addTodo(stamps.copy(note = " "))
        session.settled()
        assertEquals("""{"todos":[{"title":"Buy **stamps**","botId":"bot-scout"}]}""", server.takeRequest().body.readUtf8())
    }

    @Test
    fun aRefusedTodoSaysWhyAndCanBeSentAgain() = runBlocking {
        val session = session()
        readBoard(session, "board")
        val before = session.board.value
        server.enqueue(fixture("todo-refused", code = 403))
        session.addTodo(stamps)
        assertEquals(TodoAdd.Refused("You cannot give work to this bot."), session.settled())
        assertEquals(before, session.board.value)
        assertEquals(2, server.requestCount)
        assertNull(session.actionError)

        server.enqueue(fixture("todo-added"))
        server.enqueue(fixture("board-todo-added"))
        session.addTodo(stamps.copy(botId = "bot-atlas"))
        assertEquals(TodoAdd.Added, session.settled())
    }

    @Test
    fun aComputerThatLostTheRouteHidesTheButton() = runBlocking {
        val session = session()
        readBoard(session, "board")
        server.enqueue(fixture("todo-empty-body", code = 400))
        session.checkTodos()
        server.enqueue(fixture("todo-no-route", code = 404))
        session.addTodo(stamps)
        assertEquals(TodoAdd.NoRoute, session.settled())
        assertFalse(session.todosOffered.value)
    }

    @Test
    fun aLostAnswerIsNotSentAgainWhenTheBoardHasTheTodo() = runBlocking {
        val session = session()
        readBoard(session, "board-empty")
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(fixture("board-todo-added"))
        session.addTodo(stamps)
        assertEquals(TodoAdd.Added, session.settled())
        assertEquals("POST /api/todos", nextRequest())
        assertEquals("GET /api/board?goals=1", nextRequest())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aGatewayThatAsksForARetryDoesNotSendTheTodoTwice() = runBlocking {
        val session = session()
        readBoard(session, "board-empty")
        server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
        server.enqueue(fixture("board-todo-added"))
        session.addTodo(stamps)
        assertEquals(TodoAdd.Added, session.settled())
        assertEquals("POST /api/todos", nextRequest())
        assertEquals("GET /api/board?goals=1", nextRequest())
    }

    @Test
    fun aLostAnswerWithoutTheTodoOnTheBoardCanBeSentAgain() = runBlocking {
        val session = session()
        readBoard(session, "board-todo-added")
        server.enqueue(MockResponse().setResponseCode(504))
        server.enqueue(fixture("board-todo-added"))
        session.addTodo(stamps)
        assertEquals(TodoAdd.NotAdded, session.settled(), "the same todo from before does not count")
        assertTrue(session.todoAdd.value.canSend)
    }

    @Test
    fun aLostAnswerWithoutABoardIsNeverSentAgainBeforeTheBoardIsRead() = runBlocking {
        val session = session()
        readBoard(session, "board-empty")
        server.enqueue(MockResponse().setResponseCode(504))
        server.enqueue(MockResponse().setResponseCode(504))
        session.addTodo(stamps)
        assertIs<TodoAdd.Unclear>(session.settled())
        session.addTodo(stamps)
        assertEquals(3, server.requestCount)

        server.enqueue(MockResponse().setResponseCode(504))
        session.checkLostTodo()
        assertIs<TodoAdd.Unclear>(session.settled())
        server.enqueue(fixture("board-todo-added"))
        session.checkLostTodo()
        assertEquals(TodoAdd.Added, session.settled())
        assertEquals(1, List(server.requestCount - 1) { nextRequest() }.count { it.startsWith("POST") })
    }

    @Test
    fun aComputerThatCannotBeReachedAddedNothing() = runBlocking {
        val session = session()
        server.shutdown()
        session.addTodo(stamps)
        assertEquals(TodoAdd.Refused(Session.OFFLINE_MESSAGE), session.settled())
    }

    @Test
    fun anAnswerForAComputerThatThePhoneLeftIsDropped() = runBlocking {
        val session = session()
        readBoard(session, "board-empty")
        server.enqueue(fixture("todo-refused", code = 403).setHeadersDelay(500, TimeUnit.MILLISECONDS))
        session.addTodo(stamps)
        assertEquals("POST /api/todos", nextRequest())
        session.signOutAndAwait()
        assertEquals<TodoAdd>(TodoAdd.Idle, session.todoAdd.value)
        Thread.sleep(TestWaits.QUIET_MS)
        assertEquals<TodoAdd>(TodoAdd.Idle, session.todoAdd.value)
    }

    private suspend fun readBoard(session: Session, name: String) {
        server.enqueue(fixture(name))
        session.loadBoard()
        server.takeRequest()
    }

    private fun nextRequest(): String = server.takeRequest().let { "${it.method} ${it.path}" }

    private suspend fun <T> within(block: suspend () -> T): T = withTimeout(TestWaits.ASYNC_MS) { block() }

    private suspend fun Session.settled(): TodoAdd = within { todoAdd.first { it != TodoAdd.Sending } }

    private fun bot(id: String): Bot = CompanionJson.decodeFromString(
        Bot.serializer(),
        """{"id":"$id","threadId":"t-$id","name":"$id","title":"","description":"","notifications":true,
            "color":"#000000","unread":false,"createdAt":1.0,"modelSelection":{"instanceId":"codex","model":"m"}}""",
    )

    private suspend fun session(): Session {
        val connection = requireNotNull(Connection.parse(server.url("/").toString()))
        return Session(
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
            eventsFn = { _, _, _ -> emptyFlow() },
            hydrateFn = { _, _ -> Fleet(emptyList(), emptyList()) },
        ).also { it.awaitRestored() }
    }

    private fun fixture(name: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(fixtureText(name))
}
