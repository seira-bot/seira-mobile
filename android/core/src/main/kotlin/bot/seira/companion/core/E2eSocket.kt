package bot.seira.companion.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.SocketFactory
import okhttp3.Dns

/**
 * Gives an HTTP client sockets that are streams of one encrypted session. No port is opened on the phone, so no other
 * app can reach the session, and no address leads around it.
 */
internal class E2eSocketFactory(private val channel: () -> E2eChannel) : SocketFactory() {
    constructor(channel: E2eChannel) : this({ channel })

    override fun createSocket(): Socket = E2eSocket(channel)

    override fun createSocket(host: String, port: Int): Socket =
        connected(InetSocketAddress.createUnresolved(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        createSocket(host, port)

    override fun createSocket(host: InetAddress, port: Int): Socket = connected(InetSocketAddress(host, port))

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        createSocket(address, port)

    private fun connected(address: InetSocketAddress): Socket = E2eSocket(channel).apply { connect(address) }
}

/** Knows only the name of the session. Any other name must fail instead of reaching a resolver. */
internal class E2eDns(private val host: String) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        if (!hostname.equals(host, ignoreCase = true)) throw UnknownHostException(hostname)
        // 192.0.2.0/24 is reserved for documentation and is never routed (RFC 5737).
        return listOf(InetAddress.getByAddress(host, byteArrayOf(192.toByte(), 0, 2, 1)))
    }
}

private class E2eSocket(private val tunnel: () -> E2eChannel) : Socket() {
    @Volatile private var stream: E2eChannel.E2eStream? = null
    @Volatile private var remote: InetSocketAddress? = null
    @Volatile private var closed = false
    @Volatile private var inputShut = false
    @Volatile private var outputShut = false
    @Volatile private var readTimeout = 0

    override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)

    @Synchronized
    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        require(endpoint is InetSocketAddress) { "Unsupported address type" }
        if (closed) throw SocketException("Socket closed")
        if (stream != null) throw SocketException("Already connected")
        stream = tunnel().openStream()
        remote = endpoint
    }

    override fun getInputStream(): InputStream {
        val stream = usable()
        if (inputShut) throw SocketException("Socket input is shutdown")
        return Input(stream)
    }

    override fun getOutputStream(): OutputStream {
        val stream = usable()
        if (outputShut) throw SocketException("Socket output is shutdown")
        return Output(stream)
    }

    private fun usable(): E2eChannel.E2eStream {
        if (closed) throw SocketException("Socket closed")
        return stream ?: throw SocketException("Socket is not connected")
    }

    override fun shutdownInput() {
        usable()
        inputShut = true
    }

    override fun shutdownOutput() {
        usable().finishWriting()
        outputShut = true
    }

    @Synchronized
    override fun close() {
        closed = true
        stream?.close()
    }

    override fun setSoTimeout(timeout: Int) {
        require(timeout >= 0) { "timeout can't be negative" }
        if (closed) throw SocketException("Socket closed")
        readTimeout = timeout
    }

    override fun getSoTimeout(): Int = readTimeout
    override fun setTcpNoDelay(on: Boolean) = Unit
    override fun getTcpNoDelay(): Boolean = true
    override fun setKeepAlive(on: Boolean) = Unit
    override fun getKeepAlive(): Boolean = false
    override fun isConnected(): Boolean = stream != null
    override fun isBound(): Boolean = stream != null
    override fun isClosed(): Boolean = closed
    override fun isInputShutdown(): Boolean = inputShut
    override fun isOutputShutdown(): Boolean = outputShut
    override fun getInetAddress(): InetAddress? = remote?.address
    override fun getPort(): Int = remote?.port ?: 0
    override fun getLocalPort(): Int = if (stream == null) -1 else 0
    override fun getRemoteSocketAddress(): SocketAddress? = remote
    override fun toString(): String = "E2eSocket[stream=${stream?.id}]"

    private inner class Input(private val stream: E2eChannel.E2eStream) : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
            if (offset < 0 || count < 0 || count > buffer.size - offset) throw IndexOutOfBoundsException()
            return if (inputShut) -1 else stream.read(buffer, offset, count, readTimeout)
        }

        override fun available(): Int = if (inputShut) 0 else stream.available()

        @Throws(IOException::class)
        override fun close() = this@E2eSocket.close()
    }

    private inner class Output(private val stream: E2eChannel.E2eStream) : OutputStream() {
        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

        override fun write(bytes: ByteArray, offset: Int, count: Int) {
            if (offset < 0 || count < 0 || count > bytes.size - offset) throw IndexOutOfBoundsException()
            stream.write(bytes, offset, count)
        }

        @Throws(IOException::class)
        override fun close() = this@E2eSocket.close()
    }
}
