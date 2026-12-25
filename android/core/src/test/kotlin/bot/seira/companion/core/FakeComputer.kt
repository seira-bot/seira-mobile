package bot.seira.companion.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * A computer as the wire spec describes it. One listener serves the encrypted sessions and, for a phone that never
 * opened one, plain requests. Each stream of a session is a raw pipe to an origin server that only this class knows.
 */
internal class FakeComputer(
    private val token: String,
    /** The key that the phone pinned. */
    pinned: E2eKeyPair = P256.generate(),
    /** The key that this computer really holds. */
    private val transport: E2eKeyPair = pinned,
    private val isForger: Boolean = false,
    private val behindRelay: Boolean = false,
) : Closeable {
    class Seen(val method: String, val path: String, val authorization: String?, val body: ByteArray)

    val pin: String = pinned.publicKey.base64Url()
    private val psk = E2eKeys.psk(token, E2eKeys.keyId(pinned.publicKey))

    /** What reached the listener: the start of each session, and each plain request. */
    val outside = CopyOnWriteArrayList<RecordedRequest>()
    val plain: List<RecordedRequest> get() = outside.filter { it.path !in SESSION_PATHS }
    val sessionCount: Int get() = outside.size - plain.size

    /** What arrived inside the sessions. */
    val inside = CopyOnWriteArrayList<Seen>()
    val sessions = CopyOnWriteArrayList<Session>()

    /** False after the computer removed the phone. */
    @Volatile var knowsPhone = true
    @Volatile var isListening = true

    /** The answers inside the session and outside it, by method and path. */
    val answers = ConcurrentHashMap<String, String>()

    /** Answers a request inside the session before [answers] does: a status and a body. */
    @Volatile var reply: (Seen) -> Pair<Int, String>? = { null }

    private val held = CountDownLatch(1)
    private val workers = Executors.newCachedThreadPool { task -> Thread(task).apply { isDaemon = true } }
    private val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = workers
        createContext("/") { exchange -> runCatching { serve(exchange) } }
        start()
    }

    val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                outside += request
                if (request.path in SESSION_PATHS) {
                    if (!isListening) return MockResponse().setResponseCode(503)
                    return MockResponse().withWebSocketUpgrade(Session().also { sessions += it })
                        .setHeader("Sec-WebSocket-Protocol", if (behindRelay) "seira-relay.v1" else "seira-e2e.v1")
                }
                // Rule 4 in section 11 of the wire spec.
                if (sessions.any { it.isVerified }) {
                    return MockResponse().setResponseCode(426).setBody("""{"error":"update_app"}""")
                }
                val path = request.path.orEmpty().substringBefore('?')
                if (path == "/api/events") {
                    // The answer promises more than it holds, so the stream stays open.
                    return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(HELLO)
                        .setHeader("Content-Length", 1_000_000)
                }
                val body = answers["${request.method} $path"] ?: return MockResponse().setResponseCode(404)
                return MockResponse().setBody(body)
            }
        }
        start()
    }

    val endpoint: CompanionEndpoint
        get() = checkNotNull(CompanionEndpoint.direct("127.0.0.1", server.port, CompanionEndpointKind.LAN, 0))

    init {
        answers["GET /api/bots"] = """{"bots":[],"groups":[]}"""
        answers["GET /api/companion/endpoints"] = announcing(pin)
        answers["PUT /api/push/device"] = """{"push":"on","device":{"platform":"fcm"}}"""
        answers["DELETE /api/push/device"] = "{}"
    }

    fun announcing(key: String): String =
        """{"serverName":"Computer","endpoints":[{"url":"${endpoint.url}","kind":"lan","priority":0}],""" +
            """"e2e":{"v":1,"k":"$key"}}"""

    private fun serve(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val body = exchange.requestBody.readBytes()
        val seen = Seen(exchange.requestMethod, path, exchange.requestHeaders.getFirst("Authorization"), body)
        inside += seen
        val stream = when {
            path == "/api/events" -> HELLO
            path.endsWith("/browser/live") -> "event: ready\ndata: {\"viewerId\":\"viewer-1\"}\n\n"
            else -> null
        }
        if (stream != null) {
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write(stream.toByteArray())
            exchange.responseBody.flush()
            held.await()
            return
        }
        reply(seen)?.let { (status, text) ->
            exchange.sendResponseHeaders(status, text.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(text.toByteArray()) }
            return
        }
        val answer = answers["${exchange.requestMethod} $path"]
        val bytes = (answer ?: "{}").toByteArray()
        exchange.sendResponseHeaders(if (answer == null) 404 else 200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    override fun close() {
        held.countDown()
        origin.stop(0)
        workers.shutdownNow()
        runCatching { server.shutdown() }
    }

    inner class Session : WebSocketListener(), YamuxMux.Events {
        private val mux = YamuxMux(YamuxMux.Role.COMPUTER, this)
        private val pipes = HashMap<Long, Socket>()
        private val opened = mutableListOf<Long>()
        private var session: E2eSession? = null
        private lateinit var socket: WebSocket
        private val lock = Object()
        val closed = CountDownLatch(1)

        val isVerified: Boolean get() = synchronized(lock) { session != null }
        val handshakeHash: ByteArray get() = synchronized(lock) { checkNotNull(session).handshakeHash }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            webSocket.send("""{"t":"ready"}""")
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString): Unit = synchronized(lock) {
            val open = session ?: return handshake(webSocket, bytes.toByteArray())
            mux.receive(open.open(bytes.toByteArray()))
            opened.forEach(::connect)
            opened.clear()
        }

        private fun handshake(webSocket: WebSocket, message1: ByteArray) {
            val route = if (behindRelay) E2eRoute.RELAY else E2eRoute.DIRECT
            val psks = if (knowsPhone) listOf(psk) else emptyList()
            val accepted = E2eTestComputer(transport.privateKey, transport.publicKey, route, psks).accept(message1)
            if (accepted == null) {
                webSocket.close(4001, null)
                return
            }
            val message2 = accepted.message2
            if (isForger) message2[message2.lastIndex] = (message2.last() + 1).toByte() else session = accepted.session
            webSocket.send(message2.toByteString())
        }

        private fun connect(streamId: Long) {
            val pipe = Socket(InetAddress.getLoopbackAddress(), origin.address.port)
            pipes[streamId] = pipe
            mux.accept(streamId)
            thread(isDaemon = true) { copyToPhone(streamId, pipe) }
        }

        private fun copyToPhone(streamId: Long, pipe: Socket) {
            val buffer = ByteArray(16 * 1024)
            try {
                while (true) {
                    val count = pipe.getInputStream().read(buffer)
                    synchronized(lock) {
                        if (count < 0) {
                            mux.finish(streamId)
                            return
                        }
                        var sent = 0
                        while (sent < count) {
                            if (pipes[streamId] !== pipe) return
                            val size = mux.write(streamId, buffer, sent, count - sent)
                            if (size == 0) lock.wait() else sent += size
                        }
                    }
                }
            } catch (_: IOException) {
                synchronized(lock) { mux.reset(streamId) }
            }
        }

        override fun send(frame: ByteArray) {
            socket.send(checkNotNull(session).seal(frame).toByteString())
        }

        override fun opened(streamId: Long) {
            opened += streamId
        }

        override fun data(streamId: Long, bytes: ByteArray) {
            runCatching { pipes[streamId]?.getOutputStream()?.write(bytes) }
            mux.consumed(streamId, bytes.size)
        }

        override fun ended(streamId: Long) {
            runCatching { pipes[streamId]?.shutdownOutput() }
        }

        override fun reset(streamId: Long) {
            runCatching { pipes.remove(streamId)?.close() }
            lock.notifyAll()
        }

        override fun writable(streamId: Long) = lock.notifyAll()

        /** Tells the phone inside the session that it was removed. */
        fun removePhone() = synchronized(lock) {
            knowsPhone = false
            mux.goAway(Yamux.GO_AWAY_REMOVED)
            socket.close(4001, null)
        }

        /** The connection ends without a word inside the session. */
        fun drop() = socket.close(1001, null)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            end()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end()

        private fun end() {
            synchronized(lock) {
                pipes.values.forEach { runCatching { it.close() } }
                pipes.clear()
                lock.notifyAll()
            }
            closed.countDown()
        }
    }

    companion object {
        val SESSION_PATHS = setOf("/v1/e2e", "/v1/phone")
        const val HELLO = "data: {\"kind\":\"hello\",\"cursor\":\"s:1\",\"resumed\":false}\n\n"
    }
}
