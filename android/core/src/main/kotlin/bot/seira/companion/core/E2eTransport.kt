package bot.seira.companion.core

import java.io.Closeable
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether this pairing may be reached only through an encrypted session with the computer that holds the pinned key.
 *
 * Security invariant: such a pairing never uses the plain or the hosted routes again, also when no session opens.
 */
val Connection.needsEncryptedSession: Boolean get() = transportPublicKey != null && !pairedWithServer

/**
 * The only way to the computer of a pairing that [needsEncryptedSession]. All requests of [client] share one
 * [E2eLink]. When that link has ended, the next request or stream opens another one.
 *
 * Security invariant: [client] has no address outside the session. Without an open link its sockets cannot connect.
 */
internal class E2eTransport(
    connection: Connection,
    private val token: String,
    private val clock: () -> Long = System::nanoTime,
    private val opener: suspend (Connection, String) -> E2eLink,
) : Closeable {
    private val gate = Mutex()
    private val lock = Any()

    // Guarded by lock.
    private var link: E2eLink? = null
    private var refusal: IOException? = null
    private var isRetired = false
    private var relayWait: RelayWait? = null
    private var attempts = 0
    private var lastFailure: IOException? = null

    private class RelayWait(val cause: RelayException, val until: Long)

    /** The pairing with its newest routes. */
    @Volatile
    var pairing: Connection = connection
        private set

    /** The direct route that carries the open link, or null when a relay carries it or no link is open. */
    val endpoint: CompanionEndpoint? get() = synchronized(lock) { link?.takeIf { it.isOpen }?.endpoint }

    private val carrier = E2eLink.carrier(connection.transportPublicKey) {
        synchronized(lock) { link }?.channel ?: throw SocketException("The encrypted session is not open")
    }

    val client = CompanionClient(connection, token, carrier.http, carrier.origin, transport = this)

    /** Security invariant: takes new routes to the same computer only. A new pin needs a new transport. */
    fun follow(connection: Connection) {
        if (connection.id == pairing.id && connection.transportPublicKey == pairing.transportPublicKey) {
            pairing = connection
        }
    }

    /**
     * The open link, or a new one. Callers that wait for the same attempt share its result.
     *
     * After [ComputerNotVerifiedException], or after the computer ended an open link because it removed this phone,
     * every call fails in the same way without a dial, until [allowRetry].
     */
    suspend fun open(): E2eLink {
        current()?.let { return it }
        val seen = synchronized(lock) { attempts }
        return gate.withLock {
            current()?.let { return it }
            synchronized(lock) { if (attempts != seen) lastFailure?.let { throw it } }
            dial()
        }
    }

    private fun current(): E2eLink? = synchronized(lock) {
        val last = link
        if (refusal == null) refusal = last?.failure as? PhoneRemovedException
        refusal?.let { throw it }
        if (last?.isOpen == true) {
            last.channel.keepAwake()
            return last
        }
        if (isRetired) throw SocketException("This connection is no longer in use")
        null
    }

    private suspend fun dial(): E2eLink {
        // A relay that asked for a wait is left alone, but the phone may be back on a direct route.
        val waiting = synchronized(lock) { relayWait?.takeIf { it.until - clock() > 0 } }
        val opened = try {
            opener(if (waiting == null) pairing else pairing.copy(relayRoute = null), token)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            val isFinal = error is ComputerNotVerifiedException || error is PhoneRemovedException
            throw noted(if (waiting == null || isFinal) error else waiting.cause)
        }
        val isKept = synchronized(lock) {
            attempts += 1
            lastFailure = null
            if (!isRetired) {
                relayWait = null
                link = opened
            }
            !isRetired
        }
        if (!isKept) {
            opened.close()
            throw SocketException("This connection is no longer in use")
        }
        opened.channel.endWhenIdle()
        carrier.http.connectionPool.evictAll()
        return opened
    }

    private fun noted(error: IOException): IOException = synchronized(lock) {
        attempts += 1
        lastFailure = error
        if (error is ComputerNotVerifiedException) refusal = error
        val wait = (error as? RelayException)?.retryInMillis
        if (wait != null && error !== relayWait?.cause) {
            relayWait = RelayWait(error, clock() + TimeUnit.MILLISECONDS.toNanos(minOf(wait, MAX_RELAY_WAIT_MILLIS)))
        }
        error
    }

    /** The person or the app asks for the computer again, so a refusal may be checked once more. */
    fun allowRetry() = synchronized(lock) {
        refusal = null
        if (link?.isOpen != true) link = null
    }

    /** Ends the link, so the next request opens one over the routes that work now. */
    fun hangUp() {
        val ended = synchronized(lock) { link.also { link = null } }
        ended?.close()
    }

    /** Opens no new link. The present one ends when the requests that use it are done. */
    fun retire() = synchronized(lock) { isRetired = true }

    override fun close() {
        retire()
        hangUp()
    }

    private companion object {
        /** A relay decides how long to wait, but it cannot lock the phone out. */
        const val MAX_RELAY_WAIT_MILLIS = 300_000L
    }
}
