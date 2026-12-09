package bot.seira.companion.pdf

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import bot.seira.companion.ui.PdfPreviewRules
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class PdfRenderSession private constructor(private val context: Context, private val file: File) {
    private val closed = AtomicBoolean(false)

    companion object {
        private const val TIMEOUT_MS = 15_000L
        private val active = AtomicBoolean(false)
        private val inFlight = Mutex()
        private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun open(context: Context, file: File): PdfRenderSession? {
            if (!active.compareAndSet(false, true)) return null
            if (inFlight.isLocked) {
                active.set(false)
                return null
            }
            return PdfRenderSession(context.applicationContext, file)
        }
    }

    fun close() {
        if (closed.compareAndSet(false, true)) active.set(false)
    }

    suspend fun pageCount(): Int? = request(PdfRenderContract.COUNT)?.count
    suspend fun page(index: Int): Bitmap? = request(index)?.bitmap

    private data class Result(val count: Int? = null, val bitmap: Bitmap? = null)

    private suspend fun request(index: Int): Result? {
        if (closed.get()) return null
        val call = RenderCall()
        val results = Channel<Result?>(1, onUndeliveredElement = { it?.bitmap?.recycle() })
        var received: Result? = null
        var accepted = false
        try {
            val completed = withTimeoutOrNull(TIMEOUT_MS) {
                inFlight.lock()
                if (closed.get()) {
                    inFlight.unlock()
                    return@withTimeoutOrNull false
                }
                // Cancellation may request unbind, but only completion of the
                // native call or process death can release its slot.
                worker.launch {
                    val result = try {
                        call.transact(index)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    } finally {
                        inFlight.unlock()
                    }
                    if (results.trySend(result).isFailure) result?.bitmap?.recycle()
                }
                received = results.receive()
                true
            } == true
            accepted = completed && !closed.get()
            return if (accepted) received else null
        } finally {
            if (!accepted) {
                call.abort()
                received?.bitmap?.recycle()
            }
            results.cancel()
        }
    }

    private inner class RenderCall {
        private val aborted = AtomicBoolean(false)
        private val connected = CompletableDeferred<IBinder?>()
        // Accessed only on the main thread.
        private var bound = false
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                connected.complete(service)
            }
            override fun onServiceDisconnected(name: ComponentName) { connected.complete(null) }
            override fun onBindingDied(name: ComponentName) { connected.complete(null) }
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
        }

        fun abort() {
            aborted.set(true)
            connected.complete(null)
            worker.launch(Dispatchers.Main) { unbind() }
        }

        private fun unbind() {
            if (!bound) return
            bound = false
            context.unbindService(connection)
        }

        suspend fun transact(index: Int): Result? {
            val started = withContext(Dispatchers.Main) {
                if (aborted.get() || closed.get()) false
                else {
                    bound = context.bindService(Intent(context, PdfRenderService::class.java), connection, Context.BIND_AUTO_CREATE)
                    bound
                }
            }
            if (!started) return null
            try {
                val service = connected.await() ?: return null
                if (aborted.get() || closed.get()) return null
                return receive(service, index)
            } finally {
                withContext(Dispatchers.Main) { unbind() }
            }
        }
    }

    private data class Pixels(val bytes: ByteArray, val length: Int)

    private suspend fun receive(service: IBinder, index: Int): Result? = coroutineScope {
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        val pixels = async(Dispatchers.IO) {
            ParcelFileDescriptor.AutoCloseInputStream(reader).use { stream ->
                val buffer = ByteArray(if (index == PdfRenderContract.COUNT) 0 else PdfRenderContract.MAX_BYTES)
                var length = 0
                while (length < buffer.size) {
                    val count = stream.read(buffer, length, buffer.size - length)
                    if (count == -1) break
                    length += count
                }
                if (stream.read() != -1) null else Pixels(buffer, length)
            }
        }
        val reply = Parcel.obtain()
        try {
            val success = writer.use { output ->
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
                    val data = Parcel.obtain()
                    try {
                        data.writeInterfaceToken(PdfRenderContract.DESCRIPTOR)
                        data.writeInt(index)
                        data.writeTypedObject(input, 0)
                        data.writeTypedObject(output, 0)
                        service.transact(PdfRenderContract.REQUEST, data, reply, 0)
                    } finally {
                        data.recycle()
                    }
                }
            }
            if (!success) return@coroutineScope null
            reply.readException()
            val width = reply.readInt()
            val height = reply.readInt()
            val payload = pixels.await() ?: return@coroutineScope null
            if (reply.dataAvail() != 0 || closed.get()) return@coroutineScope null
            if (index == PdfRenderContract.COUNT) {
                if (height != 0 || width !in 1..PdfPreviewRules.MAXIMUM_PAGES || payload.length != 0) return@coroutineScope null
                return@coroutineScope Result(count = width)
            }
            if (!PdfRenderContract.validDimensions(width, height)) return@coroutineScope null
            val byteCount = width.toLong() * height * 4
            if (byteCount > PdfRenderContract.MAX_BYTES || payload.length.toLong() != byteCount) return@coroutineScope null
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val row = IntArray(width)
                DataInputStream(ByteArrayInputStream(payload.bytes, 0, payload.length)).use { input ->
                    for (y in 0 until height) {
                        for (x in 0 until width) row[x] = input.readInt()
                        bitmap.setPixels(row, 0, width, 0, y, width, 1)
                    }
                }
                Result(bitmap = bitmap)
            } catch (error: Throwable) {
                bitmap.recycle()
                throw error
            }
        } finally {
            reply.recycle()
        }
    }
}
