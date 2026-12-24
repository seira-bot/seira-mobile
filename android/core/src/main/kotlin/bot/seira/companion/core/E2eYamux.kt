package bot.seira.companion.core

import java.io.IOException
import java.nio.ByteBuffer

/** The peer broke the multiplexing profile. The answer is always GoAway(1), then close with 4000. */
internal class YamuxException(val reason: String) : IOException("Multiplexing error: $reason")

internal object Yamux {
    const val HEADER_BYTES = 12
    const val MAX_DATA_PAYLOAD = E2eSession.MAX_PLAINTEXT_BYTES - HEADER_BYTES
    const val INITIAL_WINDOW = 256L * 1024
    const val STREAM_WINDOW = 2L * 1024 * 1024
    const val OPEN_WINDOW_DELTA = STREAM_WINDOW - INITIAL_WINDOW
    const val WINDOW_UPDATE_AFTER = 1024L * 1024
    const val MAX_STREAMS = 64
    const val MAX_STREAM_ID = 0x7fff_ffffL

    const val DATA = 0
    const val WINDOW_UPDATE = 1
    const val PING = 2
    const val GO_AWAY = 3

    const val SYN = 1
    const val ACK = 2
    const val FIN = 4
    const val RST = 8
    private const val KNOWN_FLAGS = SYN or ACK or FIN or RST

    const val GO_AWAY_NORMAL = 0L
    const val GO_AWAY_PROTOCOL = 1L
    const val GO_AWAY_REMOVED = 3L

    /** [length] is the window delta, ping value or GoAway code when the frame carries no [data]. */
    class Frame(val type: Int, val flags: Int, val streamId: Long, val length: Long, val data: ByteArray = NO_DATA)

    fun encode(frame: Frame): ByteArray = ByteBuffer.allocate(HEADER_BYTES + frame.data.size)
        .put(0)
        .put(frame.type.toByte())
        .putShort(frame.flags.toShort())
        .putInt(frame.streamId.toInt())
        .putInt(frame.length.toInt())
        .put(frame.data)
        .array()

    fun decode(bytes: ByteArray): Frame {
        if (bytes.size < HEADER_BYTES) throw YamuxException("short_frame")
        val header = ByteBuffer.wrap(bytes)
        if (header.get().toInt() != 0) throw YamuxException("version")
        val type = header.get().toInt() and 0xff
        if (type > GO_AWAY) throw YamuxException("type")
        val flags = header.short.toInt() and 0xffff
        if (flags and KNOWN_FLAGS.inv() != 0) throw YamuxException("flags")
        val streamId = header.int.toLong() and 0xffff_ffffL
        val length = header.int.toLong() and 0xffff_ffffL
        if (type == DATA) {
            if (length > MAX_DATA_PAYLOAD) throw YamuxException("data_too_large")
            if (bytes.size.toLong() != HEADER_BYTES + length) throw YamuxException("data_length")
            if (streamId == 0L) throw YamuxException("stream_zero")
            return Frame(type, flags, streamId, length, bytes.copyOfRange(HEADER_BYTES, bytes.size))
        }
        if (bytes.size != HEADER_BYTES) throw YamuxException("trailing_bytes")
        if (type == WINDOW_UPDATE) {
            if (streamId == 0L) throw YamuxException("stream_zero")
        } else {
            if (streamId != 0L) throw YamuxException("session_frame_stream")
            if (type == PING && flags != SYN && flags != ACK) throw YamuxException("ping_flags")
            if (type == GO_AWAY && flags != 0) throw YamuxException("goaway_flags")
        }
        return Frame(type, flags, streamId, length)
    }

    private val NO_DATA = ByteArray(0)
}

/**
 * The stream rules of one session, without any I/O. The phone opens every stream.
 *
 * Not thread safe: the caller holds one lock for all calls. Events run inside the call that caused them, and must not
 * call back into the mux.
 */
internal class YamuxMux(private val role: Role, private val events: Events) {
    enum class Role { PHONE, COMPUTER }

    interface Events {
        fun send(frame: ByteArray)
        fun opened(streamId: Long) {}
        fun accepted(streamId: Long) {}
        fun data(streamId: Long, bytes: ByteArray)
        fun ended(streamId: Long)
        fun reset(streamId: Long)
        fun writable(streamId: Long)
        fun goAway(code: Long) {}
        fun pong(value: Long) {}
    }

    private class StreamState(var established: Boolean, var receiveWindow: Long, var sendWindow: Long) {
        var uncredited = 0L
        var localFin = false
        var remoteFin = false
    }

    private val streams = LinkedHashMap<Long, StreamState>()
    private var highestId = 0L
    private var localGoneAway = false
    private var peerGoneAway = false

    val streamCount: Int get() = streams.size

    fun open(): Long {
        if (role != Role.PHONE) throw YamuxException("computer_open")
        if (localGoneAway || peerGoneAway) throw YamuxException("gone_away")
        if (streams.size >= Yamux.MAX_STREAMS) throw YamuxException("too_many_streams")
        val id = if (highestId == 0L) 1L else highestId + 2
        if (id > Yamux.MAX_STREAM_ID) throw YamuxException("ids_exhausted")
        highestId = id
        streams[id] = StreamState(established = false, Yamux.STREAM_WINDOW, Yamux.INITIAL_WINDOW)
        window(id, Yamux.OPEN_WINDOW_DELTA, Yamux.SYN)
        return id
    }

    fun accept(streamId: Long) {
        val stream = streams[streamId] ?: return
        if (role != Role.COMPUTER || stream.established) return
        stream.established = true
        stream.receiveWindow += Yamux.OPEN_WINDOW_DELTA
        window(streamId, Yamux.OPEN_WINDOW_DELTA, Yamux.ACK)
    }

    /** Sends at most one frame and returns how many bytes it took. 0 means: wait for `writable`. */
    fun write(streamId: Long, bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): Int {
        val stream = streams[streamId] ?: return 0
        if (stream.localFin || (role == Role.COMPUTER && !stream.established)) return 0
        val taken = minOf(count.toLong(), stream.sendWindow, Yamux.MAX_DATA_PAYLOAD.toLong()).toInt()
        if (taken <= 0) return 0
        stream.sendWindow -= taken
        val data = bytes.copyOfRange(offset, offset + taken)
        events.send(Yamux.encode(Yamux.Frame(Yamux.DATA, 0, streamId, taken.toLong(), data)))
        return taken
    }

    fun finish(streamId: Long) {
        val stream = streams[streamId] ?: return
        if (stream.localFin) return
        stream.localFin = true
        window(streamId, 0, Yamux.FIN)
        if (stream.remoteFin) streams.remove(streamId)
    }

    fun reset(streamId: Long) {
        if (streams.remove(streamId) == null) return
        window(streamId, 0, Yamux.RST)
        events.reset(streamId)
    }

    /** The reader took [bytes]; the peer gets them back as window once they are worth a frame. */
    fun consumed(streamId: Long, bytes: Int) {
        val stream = streams[streamId] ?: return
        if (stream.remoteFin) return
        stream.uncredited += bytes
        if (stream.uncredited < Yamux.WINDOW_UPDATE_AFTER) return
        val delta = stream.uncredited
        stream.uncredited = 0
        stream.receiveWindow += delta
        window(streamId, delta, 0)
    }

    fun ping(value: Long) = events.send(Yamux.encode(Yamux.Frame(Yamux.PING, Yamux.SYN, 0, value)))

    fun goAway(code: Long) {
        localGoneAway = true
        events.send(Yamux.encode(Yamux.Frame(Yamux.GO_AWAY, 0, 0, code)))
    }

    fun closeAll() {
        val ids = streams.keys.toList()
        streams.clear()
        ids.forEach(events::reset)
    }

    /** Every [YamuxException] from here ends the session. */
    fun receive(bytes: ByteArray) {
        val frame = Yamux.decode(bytes)
        when {
            frame.type == Yamux.PING ->
                if (frame.flags == Yamux.SYN) {
                    events.send(Yamux.encode(Yamux.Frame(Yamux.PING, Yamux.ACK, 0, frame.length)))
                } else {
                    events.pong(frame.length)
                }

            frame.type == Yamux.GO_AWAY -> {
                peerGoneAway = true
                events.goAway(frame.length)
            }

            frame.flags and Yamux.SYN != 0 -> receiveOpen(frame)
            frame.flags and Yamux.ACK != 0 -> receiveAck(frame)
            else -> known(frame.streamId)?.let { receiveOnStream(it, frame, frame.flags) }
        }
    }

    /** Null for a stream that ended: an RST and the peer's last frames cross. An ID never opened is an error. */
    private fun known(streamId: Long): StreamState? {
        if (streamId % 2 == 0L || streamId > highestId) throw YamuxException("unknown_stream")
        return streams[streamId]
    }

    private fun receiveOpen(frame: Yamux.Frame) {
        if (role == Role.PHONE) throw YamuxException("computer_opened_stream")
        if (frame.type != Yamux.WINDOW_UPDATE || frame.flags != Yamux.SYN) throw YamuxException("open_flags")
        if (frame.streamId % 2 == 0L) throw YamuxException("even_stream")
        if (frame.streamId <= highestId) throw YamuxException("stream_reused")
        highestId = frame.streamId
        if (localGoneAway || streams.size >= Yamux.MAX_STREAMS) {
            window(frame.streamId, 0, Yamux.RST)
            return
        }
        streams[frame.streamId] =
            StreamState(established = false, Yamux.INITIAL_WINDOW, Yamux.INITIAL_WINDOW + frame.length)
        events.opened(frame.streamId)
    }

    private fun receiveAck(frame: Yamux.Frame) {
        if (role == Role.COMPUTER) throw YamuxException("phone_ack")
        val allowed = Yamux.ACK or Yamux.FIN or Yamux.RST
        if (frame.type != Yamux.WINDOW_UPDATE || frame.flags and allowed.inv() != 0) throw YamuxException("ack_flags")
        val stream = known(frame.streamId) ?: return
        if (stream.established) throw YamuxException("duplicate_ack")
        stream.established = true
        events.accepted(frame.streamId)
        receiveOnStream(stream, frame, frame.flags and Yamux.ACK.inv())
    }

    private fun receiveOnStream(stream: StreamState, frame: Yamux.Frame, flags: Int) {
        val id = frame.streamId
        if (flags and Yamux.RST != 0) {
            streams.remove(id)
            events.reset(id)
            return
        }
        val fin = flags and Yamux.FIN != 0
        if (frame.type == Yamux.DATA) {
            if (stream.remoteFin && (frame.length > 0 || fin)) throw YamuxException("data_after_fin")
            if (frame.length > stream.receiveWindow) throw YamuxException("window_exceeded")
            stream.receiveWindow -= frame.length
            if (frame.length > 0) events.data(id, frame.data)
        } else if (frame.length > 0) {
            stream.sendWindow += frame.length
            events.writable(id)
        }
        if (fin) {
            if (stream.remoteFin) throw YamuxException("data_after_fin")
            stream.remoteFin = true
            events.ended(id)
            if (stream.localFin) streams.remove(id)
        }
    }

    private fun window(streamId: Long, delta: Long, flags: Int) =
        events.send(Yamux.encode(Yamux.Frame(Yamux.WINDOW_UPDATE, flags, streamId, delta)))
}
