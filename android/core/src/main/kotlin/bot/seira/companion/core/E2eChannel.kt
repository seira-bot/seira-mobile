package bot.seira.companion.core

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CompletableDeferred
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** The computer no longer knows this phone. Only a new pairing helps. */
class PhoneRemovedException : IOException(MESSAGE) {
    companion object {
        const val MESSAGE = "This phone was removed from your computer. Pair again."
    }
}

/**
 * One encrypted session over one WebSocket: the handshake, then one yamux frame in each binary message.
 * With [relayHello] the WebSocket goes to a relay, which must first connect the computer.
 *
 * Every field below [lock] is guarded by it. Sealing and sending are one step under the lock, because the computer
 * opens records in the order of their nonces. No callback of the WebSocket waits for a stream's reader or writer.
 */
internal class E2eChannel(
    private val handshake: E2ePhoneHandshake,
    private val relayHello: String? = null,
) : WebSocketListener(), YamuxMux.Events {
    private enum class State { CONNECTING, RELAY, HANDSHAKE, OPEN, CLOSED }

    private class Ending(val code: Int, val cause: IOException)

    val subprotocol: String = if (relayHello == null) SUBPROTOCOL else E2eRelay.SUBPROTOCOL

    /** Completes when the WebSocket is open, to the computer or to a relay. */
    val opened = CompletableDeferred<Unit>()

    /** Completes when the WebSocket reaches the computer and message 1 is sent. */
    val connected = CompletableDeferred<Unit>()

    /** Completes when message 2 proved that the computer holds the pinned key. */
    val verified = CompletableDeferred<Unit>()

    private val lock = ReentrantLock()
    private var state = State.CONNECTING
    private var socket: WebSocket? = null
    private var session: E2eSession? = null
    private val mux = YamuxMux(YamuxMux.Role.PHONE, this)
    private val streams = HashMap<Long, E2eStream>()
    private var ending: Ending? = null
    private var endCause: IOException? = null
    private var peerIsLeaving = false
    private var records = 0L
    private var pingValue = 0L
    private var awaitedPong: Long? = null
    private var endsWhenIdle = false
    private var wasUsed = false

    private val timer: ScheduledExecutorService = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "seira-e2e-timer").apply { isDaemon = true }
    }

    /** False as soon as no new stream can open. */
    val isOpen: Boolean get() = lock.withLock { state == State.OPEN && !peerIsLeaving }

    /** True once the WebSocket opened, so that [abort] can close it with a code. */
    val hasSocket: Boolean get() = lock.withLock { socket != null }

    /** Why the session ended, or null while it lasts. */
    val failure: IOException? get() = lock.withLock { endCause }

    /** What binds a proof to this session, or null before the computer is verified. */
    val handshakeHash: ByteArray? get() = lock.withLock { session?.handshakeHash }

    fun openStream(): E2eStream = exchange {
        wasUsed = true
        endCause?.let { cause -> throw SocketException(cause.message).apply { initCause(cause) } }
        if (state != State.OPEN) throw SocketException("The encrypted session is not open")
        val stream = E2eStream(mux.open())
        streams[stream.id] = stream
        stream
    }

    /** Ends the session in order. */
    fun shutdown(): Unit = exchange { leave("The encrypted session was closed") }

    private fun leave(reason: String) {
        if (state == State.OPEN) mux.goAway(Yamux.GO_AWAY_NORMAL)
        endAfterwards(CLOSE_NORMAL, SocketException(reason))
    }

    /** From now on the session ends by itself after a ping interval without a stream. */
    fun endWhenIdle(): Unit = lock.withLock { endsWhenIdle = true }

    /** A stream is about to open: the session stays for at least one more ping interval. */
    fun keepAwake(): Unit = lock.withLock { wasUsed = true }

    fun abort(code: Int, cause: IOException): Unit = exchange { endAfterwards(code, cause) }

    /** Runs [operation] under the lock, then ends the session if anything in it asked for that. */
    private inline fun <T> exchange(operation: () -> T): T = lock.withLock {
        try {
            operation()
        } finally {
            ending?.let(::end)
        }
    }

    private fun endAfterwards(code: Int, cause: IOException) {
        if (ending == null) ending = Ending(code, cause)
    }

    private fun end(reason: Ending) {
        ending = null
        if (state == State.CLOSED) return
        state = State.CLOSED
        endCause = reason.cause
        timer.shutdownNow()
        mux.closeAll()
        session?.close()
        socket?.let { if (!it.close(reason.code, null)) it.cancel() }
        opened.completeExceptionally(reason.cause)
        connected.completeExceptionally(reason.cause)
        verified.completeExceptionally(reason.cause)
    }

    // The WebSocket

    override fun onOpen(webSocket: WebSocket, response: Response): Unit = exchange {
        socket = webSocket
        if (state != State.CONNECTING) {
            webSocket.cancel()
        } else if (response.header("Sec-WebSocket-Protocol") != subprotocol) {
            endAfterwards(CLOSE_PROTOCOL, IOException("The other side does not support encrypted sessions"))
        } else if (relayHello != null) {
            state = State.RELAY
            webSocket.send(relayHello)
            opened.complete(Unit)
        } else {
            startHandshake(webSocket)
            opened.complete(Unit)
        }
    }

    private fun startHandshake(webSocket: WebSocket) {
        state = State.HANDSHAKE
        webSocket.send(handshake.message1.toByteString())
        connected.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString): Unit = exchange {
        when (state) {
            State.HANDSHAKE -> verify(bytes.toByteArray())
            State.OPEN -> receive(bytes)
            State.RELAY -> endAfterwards(CLOSE_PROTOCOL, IOException("The relay sent data too early"))
            State.CONNECTING, State.CLOSED -> Unit
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String): Unit = exchange {
        if (state == State.RELAY && E2eRelay.isReady(text)) {
            startHandshake(webSocket)
        } else {
            endAfterwards(CLOSE_PROTOCOL, IOException("An unencrypted message arrived"))
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String): Unit = exchange {
        endAfterwards(
            CLOSE_NORMAL,
            when {
                // Security invariant: a relay can write any close code, so none of them means "removed".
                relayHello != null -> E2eRelay.closed(code, reason)
                code == CLOSE_REJECTED -> PhoneRemovedException()
                else -> IOException("The computer closed the session ($code)")
            },
        )
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?): Unit = exchange {
        endAfterwards(CLOSE_NORMAL, t as? IOException ?: IOException(t))
    }

    private fun verify(message2: ByteArray) {
        try {
            session = handshake.finish(message2)
        } catch (_: E2eException) {
            endAfterwards(CLOSE_PROTOCOL, ComputerNotVerifiedException())
            return
        }
        state = State.OPEN
        timer.scheduleWithFixedDelay(Runnable { ping() }, PING_SECONDS, PING_SECONDS, TimeUnit.SECONDS)
        verified.complete(Unit)
    }

    private fun receive(record: ByteString) {
        val frame = try {
            checkNotNull(session).open(record.toByteArray())
        } catch (error: E2eException) {
            endAfterwards(CLOSE_PROTOCOL, IOException("A record of the encrypted session is not valid", error))
            return
        }
        countRecord()
        try {
            mux.receive(frame)
        } catch (error: YamuxException) {
            mux.goAway(Yamux.GO_AWAY_PROTOCOL)
            endAfterwards(CLOSE_PROTOCOL, error)
        }
    }

    /** Security invariant: a session ends well before a nonce could repeat. */
    private fun countRecord() {
        records += 1
        if (records >= RECORD_LIMIT) endAfterwards(CLOSE_NORMAL, SocketException("The encrypted session is used up"))
    }

    internal fun ping(): Unit = exchange {
        if (endsWhenIdle && streams.isEmpty() && !wasUsed) {
            leave("The encrypted session was not in use")
            return@exchange
        }
        wasUsed = false
        if (state != State.OPEN || awaitedPong != null) return@exchange
        pingValue = (pingValue + 1) and 0xffff_ffffL
        val value = pingValue
        awaitedPong = value
        mux.ping(value)
        timer.schedule(Runnable { missedPong(value) }, PONG_SECONDS, TimeUnit.SECONDS)
    }

    private fun missedPong(value: Long): Unit = exchange {
        if (awaitedPong == value) {
            endAfterwards(CLOSE_GOING_AWAY, SocketTimeoutException("The computer stopped answering"))
        }
    }

    // What the mux reports, always under the lock

    override fun send(frame: ByteArray) {
        val current = session ?: return
        if (state != State.OPEN) return
        val record = try {
            current.seal(frame)
        } catch (error: E2eException) {
            endAfterwards(CLOSE_NORMAL, SocketException("The encrypted session is closed").apply { initCause(error) })
            return
        }
        countRecord()
        if (socket?.send(record.toByteString()) != true) {
            endAfterwards(CLOSE_NORMAL, SocketException("The connection to the computer is closed"))
        }
    }

    override fun data(streamId: Long, bytes: ByteArray) {
        streams[streamId]?.arrived(bytes)
    }

    override fun ended(streamId: Long) {
        streams[streamId]?.arrivedEnd()
    }

    override fun reset(streamId: Long) {
        streams.remove(streamId)?.lost()
    }

    override fun writable(streamId: Long) {
        streams[streamId]?.wakeWriter()
    }

    override fun goAway(code: Long) {
        peerIsLeaving = true
        when (code) {
            Yamux.GO_AWAY_NORMAL -> Unit
            Yamux.GO_AWAY_REMOVED -> endAfterwards(CLOSE_NORMAL, PhoneRemovedException())
            else -> endAfterwards(CLOSE_PROTOCOL, IOException("The computer ended the session ($code)"))
        }
    }

    override fun pong(value: Long) {
        if (awaitedPong == value) awaitedPong = null
    }

    /** One stream, as a blocking byte pipe in each direction. */
    inner class E2eStream(val id: Long) {
        private val readable: Condition = lock.newCondition()
        private val writable: Condition = lock.newCondition()
        private val inbox = ArrayDeque<ByteArray>()
        private var taken = 0
        private var remoteEnded = false
        private var localEnded = false
        private var isLost = false
        private var isClosed = false

        /** Waits for at least one byte. -1 is the end of the stream; [timeoutMillis] 0 waits without a limit. */
        fun read(buffer: ByteArray, offset: Int, count: Int, timeoutMillis: Int): Int = exchange {
            if (count == 0) return@exchange 0
            var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis.toLong())
            while (inbox.isEmpty()) {
                if (isClosed) throw SocketException("Socket closed")
                if (remoteEnded) return@exchange -1
                if (isLost) throw lostException()
                if (timeoutMillis > 0 && remaining <= 0) throw SocketTimeoutException("Read timed out")
                remaining = pause(readable, if (timeoutMillis > 0) remaining else null)
            }
            val head = inbox.first()
            val size = minOf(count, head.size - taken)
            head.copyInto(buffer, offset, taken, taken + size)
            taken += size
            if (taken == head.size) {
                inbox.removeFirst()
                taken = 0
            }
            mux.consumed(id, size)
            size
        }

        fun available(): Int = lock.withLock { inbox.sumOf { it.size } - taken }

        /** Returns when every byte is sealed and handed to the WebSocket. */
        fun write(bytes: ByteArray, offset: Int, count: Int): Unit = exchange {
            var sent = 0
            while (sent < count) {
                if (isClosed || localEnded) throw SocketException("Socket closed")
                if (isLost) throw lostException()
                if ((socket?.queueSize() ?: 0L) > MAX_QUEUED_BYTES) {
                    pause(writable, QUEUE_POLL_NANOS)
                    continue
                }
                val size = mux.write(id, bytes, offset + sent, count - sent)
                sent += size
                // A failed send must end the session now, not when this writer returns.
                ending?.let(::end)
                if (size == 0 && !isLost) pause(writable, null)
            }
        }

        fun finishWriting(): Unit = exchange {
            if (localEnded || isClosed) return@exchange
            localEnded = true
            mux.finish(id)
            writable.signalAll()
            forgetIfDone()
        }

        fun close(): Unit = exchange {
            if (isClosed) return@exchange
            isClosed = true
            inbox.clear()
            taken = 0
            mux.reset(id)
            streams.remove(id)
            readable.signalAll()
            writable.signalAll()
        }

        fun arrived(bytes: ByteArray) {
            inbox.addLast(bytes)
            readable.signalAll()
        }

        fun arrivedEnd() {
            remoteEnded = true
            readable.signalAll()
            forgetIfDone()
        }

        fun lost() {
            isLost = true
            readable.signalAll()
            writable.signalAll()
        }

        fun wakeWriter() = writable.signalAll()

        private fun forgetIfDone() {
            if (localEnded && remoteEnded) streams.remove(id)
        }

        private fun lostException() =
            SocketException(endCause?.message ?: "Connection reset").apply { endCause?.let { initCause(it) } }

        /** Returns the nanoseconds left of [nanos]. */
        private fun pause(condition: Condition, nanos: Long?): Long = try {
            if (nanos == null) {
                condition.await()
                0
            } else {
                condition.awaitNanos(nanos)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("interrupted")
        }
    }

    companion object {
        const val SUBPROTOCOL = "seira-e2e.v1"
        const val CLOSE_NORMAL = 1000
        const val CLOSE_GOING_AWAY = 1001
        const val CLOSE_PROTOCOL = 4000
        const val CLOSE_REJECTED = 4001
        const val CLOSE_DEADLINE = 4002
        private const val PING_SECONDS = 20L
        private const val PONG_SECONDS = 10L

        /** A ping waits behind these bytes, so a slow network must carry them well within [PONG_SECONDS]. */
        private const val MAX_QUEUED_BYTES = 128L * 1024
        private val QUEUE_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(5)
        private const val RECORD_LIMIT = NoiseCipherState.NONCE_LIMIT - 1024
    }
}
