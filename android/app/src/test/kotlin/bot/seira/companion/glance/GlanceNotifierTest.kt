package bot.seira.companion.glance

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import bot.seira.companion.TestWaits
import bot.seira.companion.core.APIError
import bot.seira.companion.core.Bot
import bot.seira.companion.core.BotTask
import bot.seira.companion.core.Connection
import bot.seira.companion.core.ConnectionStore
import bot.seira.companion.core.Fleet
import bot.seira.companion.core.Frame
import bot.seira.companion.core.InMemoryOnboardingStore
import bot.seira.companion.core.RuntimeEvent
import bot.seira.companion.core.StreamFrame
import bot.seira.companion.core.TokenStore
import bot.seira.companion.core.CompanionState
import bot.seira.companion.core.Glance
import bot.seira.companion.core.GlanceState
import bot.seira.companion.core.Message
import bot.seira.companion.core.WireDigest
import bot.seira.companion.core.WireDigestFiles
import bot.seira.companion.core.ModelSelection
import bot.seira.companion.core.Session
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GlanceNotifierTest {
    private lateinit var context: Application
    private lateinit var manager: NotificationManager

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
    }

    @Test
    fun `no notification while no bot is active`() = runTest {
        val rig = rig(CompanionState(bots = listOf(bot("a"))))
        runCurrent()
        assertNull(posted())
    }

    @Test
    fun `no notification while the session is not live, and it goes away when the session leaves live`() = runTest {
        val rig = rig(CompanionState(bots = listOf(bot("a", busy = true))), Session.Status.Connecting)
        runCurrent()
        assertNull(posted())

        rig.status.value = Session.Status.Live
        runCurrent()
        assertNotNull(posted())

        rig.status.value = Session.Status.Offline("down")
        runCurrent()
        assertNull(posted())
    }

    @Test
    fun `two active bots show one notification for the one that works longest`() = runTest {
        val rig = rig(CompanionState(bots = listOf(bot("a", busy = true))))
        runCurrent()
        advanceTimeBy(10)
        rig.state.value = CompanionState(bots = listOf(bot("b", busy = true), bot("a", busy = true)))
        runCurrent()

        assertEquals(1, shadowOf(manager).allNotifications.size)
        assertEquals("Bot a is working", title())
        assertEquals("Working\nBot b: Working", bigText())
    }

    @Test
    fun `a finished bot shows what its digest says`() = runTest {
        val working = CompanionState(bots = listOf(bot("a", busy = true)))
        val rig = rig(working)
        runCurrent()
        advanceTimeBy(65_000)
        rig.state.value = CompanionState(
            bots = listOf(bot("a")),
            messages = mapOf(
                "a-thread" to listOf(
                    Message(
                        id = "d1", role = Message.Role.BOT, kind = Message.Kind.DIGEST, at = 3.0,
                        digest = WireDigest(reply = "Fixed the login form.", files = WireDigestFiles(changed = listOf("a.kt", "b.kt"))),
                    ),
                ),
            ),
        )
        runCurrent()

        assertEquals("Bot a finished", title())
        assertEquals("Fixed the login form.", text())
        assertEquals("1:05 \u00B7 2 files changed", posted()!!.extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT).toString().replace("\u200E", ""))
    }

    @Test
    fun `a bot with no photo shows its mascot head in the mood of the state, made once for each state`() = runTest {
        val made = mutableListOf<GlanceState>()
        val head = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val rig = rig(CompanionState(bots = listOf(bot("a", busy = true))), mascot = { _, state -> made += state; head })
        runCurrent()
        assertNotNull(posted()!!.getLargeIcon())

        rig.state.value = CompanionState(bots = listOf(bot("a", busy = true)), streaming = mapOf("a-thread" to "Reading"))
        runCurrent()
        assertEquals(listOf(GlanceState.WORKING), made)

        rig.state.value = CompanionState(bots = listOf(bot("a")))
        runCurrent()
        assertEquals(listOf(GlanceState.WORKING, GlanceState.DONE), made)
    }

    @Test
    fun `a finished bot stays for the done time and then leaves`() = runTest {
        val rig = rig(CompanionState(bots = listOf(bot("a", busy = true))))
        runCurrent()
        rig.state.value = CompanionState(bots = listOf(bot("a")))
        runCurrent()
        assertEquals("Finished.", text())

        advanceTimeBy(Glance.DONE_MS - 1)
        runCurrent()
        assertNotNull(posted())

        advanceTimeBy(2)
        runCurrent()
        assertNull(posted())
    }

    @Test
    fun `a fast changing line posts at most once a second and lands its last words`() = runTest {
        fun working(words: String) = CompanionState(
            bots = listOf(bot("a", busy = true)),
            streaming = mapOf("a-thread" to words),
        )
        val rig = rig(working("one"))
        runCurrent()
        assertEquals("one", text())

        rig.state.value = working("two")
        runCurrent()
        advanceTimeBy(100)
        rig.state.value = working("three")
        runCurrent()
        assertEquals("one", text())

        advanceTimeBy(GlanceNotifier.LINE_UPDATE_MS)
        runCurrent()
        assertEquals("three", text())
    }

    @Test
    fun `a heartbeat recovers a missing reply on another thread and clears the notification without a tap`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"messages":[{"id":"reply","role":"bot","kind":"text","at":4,"text":"Ready."}],"activeLeafId":"reply"}""",
            ))
            server.start()
            val selected = bot("a", busy = false)
            val task = BotTask("other", "Other", 2.0, busy = true, activity = "working")
            val working = selected.copy(tasks = listOf(task))
            val idle = selected.copy(tasks = listOf(task.copy(busy = false, activity = "idle")))
            val events = Channel<StreamFrame>(Channel.UNLIMITED)
            var checks = 0
            val session = turnSession(server.port, events, selected) {
                checks++
                idle
            }
            GlanceNotifier(
                context, session.state, session.status, avatarFor = { null }, now = { testScheduler.currentTime },
            ).start(backgroundScope)
            session.connect()
            events.send(StreamFrame(Frame.Bot(working), 2))
            events.send(StreamFrame(Frame.Runtime(RuntimeEvent("turn.started", "other")), 3))
            events.send(StreamFrame(Frame.Runtime(RuntimeEvent("content.delta", "other", "Draft", "assistant_text")), 4))
            advanceTimeBy(100)
            assertEquals("Bot a is working", title())
            assertEquals("Draft", session.state.value.streaming["other"])

            events.send(StreamFrame(Frame.Unknown("ping")))
            advanceTimeBy(100)
            assertEquals(1, checks)
            withContext(Dispatchers.Default) {
                withTimeout(TestWaits.ASYNC_MS) { session.state.first { it.botForThread("other")?.busy == false } }
            }
            runCurrent()
            assertEquals("/api/threads/other/messages?limit=50", server.takeRequest(TestWaits.ASYNC_MS, java.util.concurrent.TimeUnit.MILLISECONDS)?.path)
            val state = session.state.value
            assertEquals("Ready.", state.transcript("other").single().text)
            assertEquals("reply", state.activeLeafIds["other"])
            assertNull(state.streaming["other"])
            assertEquals("Bot a finished", title())
            advanceTimeBy(Glance.DONE_MS + 1)
            assertNull(posted())
            assertEquals(1, checks)
            session.disconnect()
        }
    }

    @Test
    fun `a foreground check and repeated pings share one check until the next interval`() = runTest {
        val events = Channel<StreamFrame>(Channel.UNLIMITED)
        var checks = 0
        val working = bot("a", busy = true)
        val session = turnSession(1, events, bot("a", busy = false)) {
            checks++
            working
        }
        session.connect()
        events.send(StreamFrame(Frame.Unknown("ping")))
        advanceTimeBy(31_000)
        assertEquals(0, checks)
        events.send(StreamFrame(Frame.Bot(working), 2))
        advanceTimeBy(100)
        session.connect()
        runCurrent()
        assertEquals(1, checks)
        repeat(3) {
            events.send(StreamFrame(Frame.Unknown("ping")))
            advanceTimeBy(100)
        }
        assertEquals(1, checks)
        advanceTimeBy(30_000)
        assertEquals(2, checks)
        assertEquals(true, session.state.value.bot("a")?.busy)
        session.disconnect()
        advanceTimeBy(31_000)
        assertEquals(2, checks)
    }

    @Test
    fun `a resumed stream checks once and keeps a newer turn when the read finishes late`() = runTest {
        val events = Channel<StreamFrame>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        val working = bot("a", busy = true)
        var checks = 0
        val session = turnSession(1, events, working) {
            checks++
            release.await()
            bot("a", busy = false)
        }
        session.connect()
        runCurrent()
        session.disconnect()
        session.connect()
        runCurrent()
        assertEquals(1, checks)
        events.send(StreamFrame(Frame.Runtime(RuntimeEvent("turn.started", working.threadId)), 2))
        events.send(StreamFrame(Frame.Runtime(RuntimeEvent("content.delta", working.threadId, "New", "assistant_text")), 3))
        advanceTimeBy(100)
        release.complete(Unit)
        runCurrent()
        assertEquals(true, session.state.value.bot("a")?.busy)
        assertEquals("New", session.state.value.streaming[working.threadId])
        session.disconnect()
    }

    @Test
    fun `disconnect clears a working notification and releases holdsLiveStream`() = runTest {
        val events = Channel<StreamFrame>(Channel.UNLIMITED)
        val working = bot("a", busy = true)
        val session = turnSession(1, events, working) { working }
        GlanceNotifier(
            context, session.state, session.status, avatarFor = { null }, now = { testScheduler.currentTime },
        ).start(backgroundScope)
        session.connect()
        advanceTimeBy(100)
        assertEquals(Session.Status.Live, session.status.value)
        assertEquals("Bot a is working", title())

        session.disconnect()
        runCurrent()
        assertEquals(Session.Status.Offline("Lost the connection."), session.status.value)
        assertFalse(session.holdsLiveStream("fixture"))
        assertNull(posted())
    }

    private fun TestScope.turnSession(
        port: Int,
        events: Channel<StreamFrame>,
        initial: Bot,
        read: suspend () -> Bot,
    ) = Session(
        scope = backgroundScope,
        connectionStore = object : ConnectionStore {
            override suspend fun load() = Connection(id = "fixture", name = "Fixture", host = "127.0.0.1", port = port)
            override suspend fun save(connection: Connection) = Unit
            override suspend fun clear() = Unit
        },
        tokenStore = object : TokenStore {
            override suspend fun read(connectionId: String) = TokenStore.ReadResult.Found("fixture-token")
            override suspend fun save(connectionId: String, token: String) = Unit
            override suspend fun remove(connectionId: String) = Unit
        },
        onboardingStore = InMemoryOnboardingStore(),
        deviceNameProvider = { "Fixture" },
        eventsFn = { _, cursor, _ ->
            flow {
                emit(StreamFrame(Frame.Hello("s:1", resumed = cursor != null)))
                emitAll(events.receiveAsFlow())
            }
        },
        hydrateFn = { _, limit -> Fleet(listOf(if (limit == 0) read() else initial), emptyList()) },
        instancesFn = { emptyList() },
        metadataFn = { throw APIError.Status(404) },
        liveCallFn = { null },
    )

    private class Rig(val state: MutableStateFlow<CompanionState>, val status: MutableStateFlow<Session.Status>)

    private fun TestScope.rig(
        initial: CompanionState,
        status: Session.Status = Session.Status.Live,
        mascot: suspend (Bot, GlanceState) -> android.graphics.Bitmap? = { _, _ -> null },
    ): Rig {
        val state = MutableStateFlow(initial)
        val statusFlow = MutableStateFlow(status)
        GlanceNotifier(
            context, state, statusFlow, avatarFor = { null }, mascotFor = mascot, now = { testScheduler.currentTime },
        ).start(backgroundScope)
        return Rig(state, statusFlow)
    }

    private fun posted() = shadowOf(manager).getNotification(GlanceNotification.TAG, GlanceNotification.NOTIFICATION_ID)
    private fun title() = posted()!!.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString().replace("‎", "")
    private fun bigText() = posted()!!.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().replace("‎", "")
    private fun text() = posted()!!.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().replace("‎", "")

    private fun bot(id: String, busy: Boolean? = null) = Bot(
        id = id, threadId = "$id-thread", name = "Bot $id", title = "Helper",
        description = "", notifications = true, color = "blue", unread = false,
        modelSelection = ModelSelection("i", "m"), createdAt = 1.0, busy = busy,
    )
}
