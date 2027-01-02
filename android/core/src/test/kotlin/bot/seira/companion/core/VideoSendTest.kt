package bot.seira.companion.core

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy

/** A video goes from the disk to the computer without a copy in memory, and a send that stops can start again. */
class VideoSendTest {
    private lateinit var server: MockWebServer
    private lateinit var clip: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile
    private var upload = MockResponse()

    @BeforeTest
    fun setUp() {
        clip = File.createTempFile("clip", ".mp4")
        upload = saved()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun peek(): MockResponse = upload

            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.requestUrl?.encodedPath) {
                    "/api/files" -> saved()
                    "/api/bots/b1/messages" -> json("{}")
                    else -> json("""{"error":"not found"}""", 404)
                }
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        clip.delete()
    }

    @Test
    fun aVideoOverTheDocumentLimitArrivesWholeAndReportsItsProgress() = runBlocking {
        val size = AttachmentPolicy.MAXIMUM_FILE_BYTES + 12_345
        fill(size)
        val progress = CopyOnWriteArrayList<Long>()

        assertTrue(session().send("Look", listOf(video()), Chat.BotChat(bot())) { progress += it })

        val (file, message) = requests
        assertEquals("video/mp4", file.getHeader("Content-Type"))
        assertEquals(size.toString(), file.getHeader("Content-Length"))
        assertContentEquals(clip.readBytes(), file.body.readByteArray())
        assertTrue("/srv/files/clip.mp4" in message.body.readUtf8())
        assertEquals(0L, progress.first())
        assertEquals(size.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b - a in 0..64 * 1_024 }, "a part was larger than 64 KB")
    }

    @Test
    fun aLostConnectionKeepsTheVideoAndTheNextTryUsesTheSameUpload() = runBlocking {
        fill(2_000_000)
        val session = session()
        val attachment = video()

        upload = saved().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_REQUEST_BODY)
        assertFalse(session.send("Look", listOf(attachment), Chat.BotChat(bot())))
        assertTrue(session.actionError != null)
        assertTrue(clip.isFile)
        assertTrue(requests.none { it.path.orEmpty().startsWith("/api/bots/") })
        requests.clear()

        upload = saved()
        assertTrue(session.send("Look", listOf(attachment), Chat.BotChat(bot())))
        assertEquals(attachment.id, requests.first().requestUrl?.queryParameter("uploadId"))
        assertEquals(2_000_000L, requests.first().bodySize)
    }

    @Test
    fun aCancelledUploadStopsAndSendsNoMessage() = runBlocking {
        fill(20_000_000)
        upload = saved().throttleBody(64 * 1_024, 1, TimeUnit.SECONDS)
        val moving = CompletableDeferred<Unit>()
        val session = session()

        val send = scope.launch {
            session.send("Look", listOf(video()), Chat.BotChat(bot())) { if (it > 0) moving.complete(Unit) }
        }
        withTimeout(WAIT_MILLIS) {
            moving.await()
            send.cancelAndJoin()
        }

        assertTrue(send.isCancelled)
        assertTrue(clip.isFile)
        assertTrue(requests.none { it.path.orEmpty().startsWith("/api/bots/") })
        assertEquals(null, session.actionError)
    }

    @Test
    fun theClientRefusesAVideoOverTheLimitAndAMissingOneBeforeNetworking() = runBlocking {
        val client = CompanionClient(connection(), "device-token")
        RandomAccessFile(clip, "rw").use { it.setLength(AttachmentPolicy.MAXIMUM_VIDEO_BYTES + 1L) }
        assertEquals(
            "Choose a file up to 100 MB with a valid filename.",
            assertFailsWith<APIError.Transport> { client.uploadFile(clip, "clip.mp4", "video/mp4") }.detail,
        )
        assertEquals(
            "Choose a file up to 25 MB with a valid filename.",
            assertFailsWith<APIError.Transport> { client.uploadFile(clip, "notes.pdf", "application/pdf") }.detail,
        )
        clip.delete()
        assertEquals(
            "Seira couldn't read clip.mp4. Try exporting it to Files first.",
            assertFailsWith<APIError.Transport> { client.uploadFile(clip, "clip.mp4", "video/mp4") }.detail,
        )
        assertEquals(0, server.requestCount)
    }

    private fun fill(size: Int) = clip.writeBytes(ByteArray(size) { (it % 251).toByte() })

    private fun video() = PendingMessageAttachment(file = clip, name = "clip.mp4", mime = "video/mp4")

    private fun connection(): Connection = requireNotNull(Connection.parse(server.url("/").toString()))

    private suspend fun session(): Session {
        val connection = connection()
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
            hydrateFn = { _, _ -> Fleet(listOf(bot()), emptyList()) },
        ).also { it.awaitRestored() }
    }

    private fun bot(): Bot = Bot(
        id = "b1",
        threadId = "task-a",
        name = "b1",
        title = "",
        description = "",
        notifications = true,
        color = "green",
        unread = false,
        modelSelection = ModelSelection("claude", "opus"),
        createdAt = 1.0,
        tasks = listOf(BotTask("task-a", "Task 1", 0.0)),
    )

    private fun saved() = json("""{"path":"/srv/files/clip.mp4","name":"clip.mp4","mime":"video/mp4","bytes":1}""", 201)

    private fun json(body: String, code: Int = 200): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val WAIT_MILLIS = 30_000L
    }
}
