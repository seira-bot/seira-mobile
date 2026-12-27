package bot.seira.companion.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** `inbox.json` is the computer's own answer while one question waits. */
class OpenAsksTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val answers = ConcurrentHashMap<String, MockResponse>()
    private val frames = MutableSharedFlow<StreamFrame>(replay = 16)
    private val inboxReads = AtomicInteger()
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (path == "/api/inbox") inboxReads.incrementAndGet()
                return answers[path] ?: MockResponse().setResponseCode(404).setBody("""{"error":"not found"}""")
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.shutdown()
    }

    // The list

    @Test
    fun readsTheOpenQuestionOfTheComputersOwnAnswer() {
        val list = decodeFixture<InboxResponse>("inbox").openAsks

        val ask = list.cards.single()
        assertEquals("fixture-id-3", ask.threadId)
        assertEquals("fixture-id-1", ask.messageId)
        assertEquals("fixture-id-4", ask.card.requestId)
        assertEquals(listOf("Warm leads", "All leads"), ask.card.options)
        assertTrue(list.complete)
    }

    @Test
    fun aListThatCanMissAnAskHidesNoCard() {
        val broken = CompanionJson.decodeFromString<InboxResponse>("""{"rows":[{"id":"x","kind":"ask"}]}""").openAsks
        assertFalse(broken.complete)
        val full = List(OpenAsks.MAX_ROWS) { """{"id":"n$it","kind":"notice","tab":"info","at":1}""" }.joinToString(",")
        assertFalse(CompanionJson.decodeFromString<InboxResponse>("""{"rows":[$full]}""").openAsks.complete)

        val state = fleet(question("q1", at = 1.0))
        assertEquals(listOf("q1"), state.withOpenAsks(broken, state.heldAsks()).asks())
    }

    @Test
    fun aTeamServersInboxHidesNoCardOfThePersonsOwnChat() {
        val team = CompanionJson.decodeFromString<InboxResponse>("""{"botId":"inbox-bot","threadId":"t","rows":[]}""").openAsks
        assertFalse(team.complete)
        val state = fleet(approval("a1", at = 1.0), question("q1", at = 2.0), said("s1", at = 3.0))
        assertEquals(listOf("a1"), state.withOpenAsks(team, state.heldAsks()).asks(), "the phone's own rules fill the gap")
    }

    @Test
    fun aCardTheListLeavesOutIsGoneAndOneThatArrivedSinceStays() {
        val before = fleet(question("old", at = 1.0)).copy(activeLeafIds = mapOf(THREAD to "m-old"))
        val after = before.apply(Frame.Message(THREAD, approval("new", at = 2.0).copy(parentId = "m-old")))
        assertEquals(listOf("new", "old"), after.asks())

        assertEquals(listOf("new"), after.withOpenAsks(OpenAsks(), before.heldAsks()).asks())
    }

    @Test
    fun aCardTheComputerListsAgainIsBack() {
        val state = fleet(question("q1", at = 1.0))
        val gone = state.withOpenAsks(OpenAsks(), state.heldAsks())
        assertEquals(emptyList(), gone.asks())
        assertEquals(listOf("q1"), gone.withOpenAsks(listOf(ask("q1")), state.heldAsks()).asks())
    }

    @Test
    fun aListedCardShowsWithoutItsChatUntilThePhoneHoldsAnAnsweredCopy() {
        val state = fleet().withOpenAsks(listOf(ask("q1")), emptySet())
        val pending = state.pendingApprovals.single()
        assertEquals(THREAD, pending.threadId)
        assertEquals("m-q1", pending.message.id)

        val answered = question("q1", at = 1.0).let { it.copy(card = it.card?.copy(answered = "answer")) }
        assertEquals(emptyList(), state.apply(Frame.MessagePatch(THREAD, answered)).asks())
    }

    @Test
    fun oneRequestInTwoChatsShowsWhereItWasAsked() {
        val inbox = "thread-inbox"
        val state = fleet(question("q1", at = 1.0)).let { it.copy(messages = it.messages + (inbox to listOf(question("q1", at = 1.0)))) }
        val shown = state.withOpenAsks(listOf(ask("q1")), state.heldAsks())
        assertEquals(listOf(THREAD), shown.pendingApprovals.map { it.threadId })
    }

    // An answer from this phone

    @Test
    fun anAnsweredCardLeavesAtOnceAndAnOldCopyDoesNotBringItBack() {
        val state = fleet(question("q1", at = 1.0), activity = "waiting-on-you")
        assertEquals(1, state.waitingChats().size)

        val settled = state.settleAsk("q1", THREAD)
        assertEquals(emptyList(), settled.asks())
        assertTrue(settled.waitingChats().isEmpty(), "the chat does not stay as a card without words")

        assertEquals(emptyList(), settled.hydrate(Fleet(state.bots, emptyList())).asks())
        assertEquals(emptyList(), settled.withOpenAsks(listOf(ask("q1")), emptySet()).asks(), "a list read before the answer")
    }

    @Test
    fun aSecondCardKeepsTheChatWaiting() {
        val state = fleet(question("q1", at = 1.0), approval("q2", at = 2.0), activity = "waiting-on-you")
        assertEquals(1, state.moreAsks())
        val settled = state.settleAsk("q1", THREAD)
        assertEquals(listOf("q2"), settled.asks())
        assertEquals(1, settled.waitingChats().size)
        assertEquals(0, settled.moreAsks())
    }

    // The phone's own reading, on a computer without the list

    @Test
    fun aQuestionThePersonWrotePastDoesNotWait() {
        val passed = fleet(question("q1", at = 1.0), said("s1", at = 2.0))
        assertEquals(emptyList(), passed.asks())
        assertEquals(listOf("q1"), fleet(said("s1", at = 0.5), question("q1", at = 1.0)).asks())
        assertEquals(listOf("a1"), fleet(approval("a1", at = 1.0), said("s1", at = 2.0)).asks(), "an approval still waits")
        assertEquals(listOf("q1"), fleet(question("q1", at = 1.0), said("s1", at = 2.0).copy(via = "api")).asks())
        assertEquals(listOf("q1"), fleet(question("q1", at = 1.0), said("s1", at = 2.0).copy(from = Sender("b", "B", "blue"))).asks())
    }

    @Test
    fun inARoomOnlyAReplyToTheQuestionPassesIt() {
        val asked = question("q1", at = 1.0)
        assertEquals(emptySet(), passedQuestions(listOf(asked, said("s1", at = 2.0)), room = true))
        val reply = said("s1", at = 2.0).copy(replyToId = "m-q1")
        assertEquals(setOf("m-q1"), passedQuestions(listOf(asked, reply), room = true))
    }

    // The session

    @Test
    fun anAnswerSettlesTheCardWithNoFrameFromTheComputer() = runBlocking {
        answers[RESPOND] = json("""{"ok":true,"outcome":"answered"}""")
        val session = live(question("q1", at = 1.0))

        val result = session.submit(chat(session), question("q1", at = 1.0).card!!, "Warm leads")

        assertEquals(AskResult.Taken("answered"), result)
        assertEquals(emptyList(), session.state.value.asks())
    }

    @Test
    fun aFailedAnswerSaysWhyAndKeepsTheCard() = runBlocking {
        answers[RESPOND] = json("""{"error":"The late answer could not be queued."}""", code = 409)
        val session = live(question("q1", at = 1.0))

        val result = session.submit(chat(session), question("q1", at = 1.0).card!!, "Warm leads", quietly = true)

        assertIs<AskResult.Failed>(result)
        assertTrue("could not be queued" in result.message, result.message)
        assertEquals(listOf("q1"), session.state.value.asks())
        assertNull(session.actionError, "the card shows the reason itself")
    }

    @Test
    fun anAnswerWithNoComputerIsAFailure() = runBlocking {
        val session = live(question("q1", at = 1.0))
        val chat = chat(session)
        session.disconnect()
        val card = question("q1", at = 1.0).card!!
        val result = session.submit(chat, card, "Warm leads", quietly = true)
        assertIs<AskResult.Failed>(result)
    }

    @Test
    fun theKeeperReadsTheListAndAgainAfterAnAnswer() = runBlocking {
        answers["/api/inbox"] = json("""{"rows":[]}""")
        answers[RESPOND] = json("""{"ok":true}""")
        val session = live(question("stale", at = 1.0))
        scope.launch { OpenAsksKeeper(session).run() }
        until { session.state.value.asks().isEmpty() }

        frames.emit(StreamFrame(Frame.Message(THREAD, approval("a1", at = 2.0)), seq = 2))
        until { session.state.value.asks() == listOf("a1") || inboxReads.get() > 1 }
        val before = inboxReads.get()
        session.submit(chat(session), approval("a1", at = 2.0).card!!, "Allow")
        until { inboxReads.get() > before }
    }

    @Test
    fun aComputerWithoutTheListIsAskedOnceAndItsWaitingChatsAreRead() = runBlocking {
        answers["/api/threads/$OTHER/messages"] = json(
            """{"messages":[{"id":"m-far","role":"bot","kind":"options","at":3,"card":{"title":"Run?","subtitle":"npm test",
                "options":["Allow","Deny"],"requestId":"far","tool":"Bash"}}],"hasMore":false}""",
        )
        val session = live(activityOfOther = "waiting-on-you")
        scope.launch { OpenAsksKeeper(session).run() }

        until { session.state.value.asks() == listOf("far") }
        delay(2_000)
        assertEquals(1, inboxReads.get())
    }

    private suspend fun live(vararg messages: Message, activityOfOther: String? = null): Session {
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
                override suspend fun read(connectionId: String): TokenStore.ReadResult = TokenStore.ReadResult.Found("device-token")
                override suspend fun remove(connectionId: String) = Unit
            },
            onboardingStore = InMemoryOnboardingStore(),
            deviceNameProvider = { "Pixel" },
            eventsFn = { _, _, _ -> frames },
            hydrateFn = { _, _ -> Fleet(listOf(bot(null, activityOfOther).copy(messages = messages.toList())), emptyList()) },
        )
        session.awaitRestored()
        frames.emit(StreamFrame(Frame.Hello(cursor = "s:1", resumed = false), seq = 1))
        session.connect()
        until { session.status.value == Session.Status.Live }
        return session
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(TestWaits.ASYNC_MS) {
        while (!condition()) delay(10)
    }

    private fun chat(session: Session) = Chat.BotChat(session.state.value.bots.single())

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun CompanionState.asks() = pendingApprovals.map { it.message.card?.requestId }

    private fun CompanionState.withOpenAsks(cards: List<OpenAsk>, held: Set<String>) = withOpenAsks(OpenAsks(cards), held)

    private fun ask(id: String) = question(id, at = 1.0).let { OpenAsk(THREAD, it.id, it.at, it.card!!) }

    private fun fleet(vararg messages: Message, activity: String? = null) =
        CompanionState(bots = listOf(bot(activity)), messages = mapOf(THREAD to messages.toList()))

    private fun bot(activity: String?, activityOfOther: String? = null) = Bot(
        "atlas", THREAD, "Atlas", "Role", "", true, "blue", false, ModelSelection("default", "default"), 0.0,
        tasks = listOf(
            BotTask(threadId = THREAD, title = "Launch", createdAt = 0.0, activity = activity),
            BotTask(threadId = OTHER, title = "Other", createdAt = 0.0, activity = activityOfOther),
        ),
    )

    private fun question(id: String, at: Double) = asked(
        id, at, OptionCard("Your bot has a question", "Which list?", listOf("Warm leads", "All leads"), requestId = id, requestType = "question"),
    )

    private fun approval(id: String, at: Double) = asked(
        id, at, OptionCard("Run a command", "npm test", listOf("Allow", "Deny"), requestId = id, tool = "Bash", requestType = "permission"),
    )

    private fun asked(id: String, at: Double, card: OptionCard) =
        Message(id = "m-$id", role = Message.Role.BOT, kind = Message.Kind.OPTIONS, at = at, card = card)

    private fun said(id: String, at: Double) =
        Message(id = id, role = Message.Role.USER, kind = Message.Kind.TEXT, at = at, text = "Warm leads, please")

    private companion object {
        const val THREAD = "thread-atlas"
        const val OTHER = "thread-other"
        const val RESPOND = "/api/threads/$THREAD/respond"
    }
}
