package bot.seira.companion.core

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** The frames and the session rules of the shared vectors, and the limits that they do not reach. */
class E2eYamuxTest {
    private class Recorder : YamuxMux.Events {
        val sent = mutableListOf<ByteArray>()
        val opened = mutableListOf<Long>()
        val reset = mutableListOf<Long>()
        var received = 0
        var writable = 0

        override fun send(frame: ByteArray) {
            sent += frame
        }

        override fun opened(streamId: Long) {
            opened += streamId
        }

        override fun data(streamId: Long, bytes: ByteArray) {
            received += bytes.size
        }

        override fun ended(streamId: Long) = Unit

        override fun reset(streamId: Long) {
            reset += streamId
        }

        override fun writable(streamId: Long) {
            writable += 1
        }
    }

    @Test
    fun v5FramesInBothDirections() {
        for (case in E2eVectors.root.cases("V5")) {
            val name = case.text("name")
            val bytes = case.hex("hex")
            val frame = Yamux.decode(bytes)
            assertEquals(case.child("type").jsonPrimitive.int, frame.type, name)
            assertEquals(case.child("flags").jsonPrimitive.int, frame.flags, name)
            assertEquals(case.child("streamId").jsonPrimitive.long, frame.streamId, name)
            assertEquals(case.child("length").jsonPrimitive.long, frame.length, name)
            assertContentEquals(bytes, Yamux.encode(frame), name)
        }
    }

    @Test
    fun v6FramesAreRefusedForTheirReason() {
        for (case in E2eVectors.v6.cases("frames")) {
            val name = case.text("name")
            val error = assertFailsWith<YamuxException>(name) { Yamux.decode(case.hex("hex")) }
            assertEquals(case.text("reason"), error.reason, name)
        }
    }

    @Test
    fun v6Sessions() {
        for (case in E2eVectors.v6.cases("sessions")) {
            val name = case.text("name")
            val role = if (case.text("role") == "phone") YamuxMux.Role.PHONE else YamuxMux.Role.COMPUTER
            val accepts = case.jsonObject["accept"]?.jsonPrimitive?.content == "immediate"
            val events = Recorder()
            val mux = YamuxMux(role, events)
            var errorAt: Int? = null
            for ((index, step) in case.cases("steps").withIndex()) {
                try {
                    run(step, mux)
                } catch (_: YamuxException) {
                    errorAt = index
                    break
                }
                if (accepts) events.opened.forEach(mux::accept)
                events.opened.clear()
            }
            val expected = case.child("expect").jsonObject
            assertEquals(expected["errorAt"]?.jsonPrimitive?.int, errorAt, name)
            if ("sent" in expected) {
                assertEquals(
                    expected.cases("sent").map { it.jsonPrimitive.content },
                    events.sent.map { it.toHexString() },
                    name,
                )
            }
        }
    }

    private fun run(step: JsonElement, mux: YamuxMux) {
        val fields = step.jsonObject
        fields["in"]?.let { input ->
            val header = input.hex("header")
            val fill = input.jsonObject["fill"]?.jsonPrimitive?.int
            val payload = when {
                fill != null -> {
                    ByteArray(ByteBuffer.wrap(header).getInt(8)) { fill.toByte() }
                }

                "payload" in input.jsonObject -> input.hex("payload")
                else -> ByteArray(0)
            }
            mux.receive(header + payload)
            return
        }
        fields["consume"]?.let {
            mux.consumed(it.child("stream").jsonPrimitive.long, it.child("bytes").jsonPrimitive.int)
            return
        }
        assertNotNull(fields["open"], "unknown step $fields")
        mux.open()
    }

    @Test
    fun aWriterStopsAtTheWindowAndGoesOnAfterAnUpdate() {
        val events = Recorder()
        val mux = YamuxMux(YamuxMux.Role.PHONE, events)
        val id = mux.open()
        val bytes = ByteArray(300_000)
        var sent = 0
        while (true) {
            val size = mux.write(id, bytes, sent)
            if (size == 0) break
            sent += size
        }
        assertEquals(Yamux.INITIAL_WINDOW, sent.toLong())
        mux.receive(Yamux.encode(Yamux.Frame(Yamux.WINDOW_UPDATE, Yamux.ACK, id, Yamux.OPEN_WINDOW_DELTA)))
        assertEquals(1, events.writable)
        assertEquals(bytes.size - sent, mux.write(id, bytes, sent))
    }

    @Test
    fun aPhoneOpensAtMost64StreamsAndNoneAfterGoAway() {
        val events = Recorder()
        val mux = YamuxMux(YamuxMux.Role.PHONE, events)
        repeat(Yamux.MAX_STREAMS) { mux.open() }
        assertEquals("too_many_streams", assertFailsWith<YamuxException> { mux.open() }.reason)
        mux.reset(1)
        assertEquals(listOf(1L), events.reset)
        assertEquals(129L, mux.open())
        mux.reset(3)
        mux.receive(Yamux.encode(Yamux.Frame(Yamux.GO_AWAY, 0, 0, Yamux.GO_AWAY_NORMAL)))
        assertEquals("gone_away", assertFailsWith<YamuxException> { mux.open() }.reason)
    }
}
