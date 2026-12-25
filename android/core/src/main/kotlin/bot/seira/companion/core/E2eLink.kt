package bot.seira.companion.core

import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * No direct route of the pairing opened a session, and no relay may be tried. [failures] says why, by the URL of the
 * route. It is empty when the pairing has no direct route at all.
 */
class DirectRoutesException(val failures: Map<String, IOException>) : IOException(
    failures.values.lastOrNull()?.message ?: "This pairing has no direct route to your computer",
    failures.values.lastOrNull(),
)

/**
 * A verified, encrypted session with the computer, direct or through a relay, and the [client] that lives inside it.
 *
 * Security invariant: [client] exists only after the computer proved that it holds the key pinned in the pairing.
 * Nothing before that carries the bearer, and [client] cannot send anything outside the session.
 *
 * The session does not come back by itself. When [isOpen] is false, requests fail and the owner opens a new link.
 */
class E2eLink private constructor(
    internal val channel: E2eChannel,
    private val carrier: OkHttpClient,
    /** The direct route that carries the session, or null when a relay carries it. */
    val endpoint: CompanionEndpoint?,
    val client: CompanionClient,
    private val withoutBearer: CompanionClient,
    private val transportPublicKey: ByteArray,
) : Closeable {
    val isOpen: Boolean get() = channel.isOpen

    /** Why the session ended, or null while it lasts. [PhoneRemovedException] asks for a new pairing. */
    val failure: IOException? get() = channel.failure

    /**
     * Asks the computer to prove that it finished [switch], and returns what it signed for [WorkspaceSwitchGuard.complete].
     * Null means no valid proof. The computer answers once for each switch, so ask only when the switch is done.
     *
     * Security invariant: this moves no pin and allows no switch. A server that is not the paired computer cannot make
     * the proof, whatever environment id it shows. The computer can sign another switch than [switch], so only the guard
     * says whether the completion fits. No bearer leaves the phone, because the address can already show
     * another workspace.
     */
    suspend fun proveWorkspaceSwitch(
        switch: PhoneWorkspaceSwitch,
        now: () -> Long = System::currentTimeMillis,
    ): WorkspaceSwitchCompletion? {
        val deviceId = client.connection.companionDeviceId?.takeIf { it.isNotEmpty() } ?: return null
        val handshakeHash = channel.handshakeHash ?: return null
        val challenge = E2eSwitchChallenge(transportPublicKey, handshakeHash, deviceId, now)
        val proof = try {
            withoutBearer.workspaceSwitchProof(switch.id, challenge.nonce)
        } catch (_: APIError) {
            return null
        }
        return challenge.verify(proof)
    }

    override fun close() {
        channel.shutdown()
        carrier.connectionPool.evictAll()
    }

    companion object {
        internal const val PATH = "/v1/e2e"
        private const val CONNECT_SECONDS = 5L
        private const val RELAY_CONNECT_SECONDS = 10L

        /** A relay waits 10 seconds for the computer, then closes with a code that asks for a second try. */
        private const val RELAY_READY_SECONDS = 15L
        private const val HANDSHAKE_SECONDS = 10L
        private const val MAX_RESTART_WAIT_MILLIS = 15_000L
        private const val IDLE_CONNECTION_SECONDS = 30L

        /**
         * Tries the direct routes of [connection] in their order, then its relays unless the computer allows this
         * phone on direct routes only. A hosted route is never one of them.
         *
         * [ComputerNotVerifiedException] is a hard stop: no other route is tried, and the caller must not fall back
         * to a plain one. A pairing without a pinned key is refused in the same way. [PhoneRemovedException] means
         * that a computer refused this phone on a direct route and no other route opened. [RelayException] says why
         * the relays failed, after the direct routes failed too. [DirectRoutesException] means that the direct routes
         * failed and that no relay may be tried.
         *
         * [app] is a platform and version label of at most 40 characters.
         */
        suspend fun open(
            connection: Connection,
            token: String,
            app: String,
            dialer: OkHttpClient = OkHttpClient(),
        ): E2eLink = open(connection, token, app, dialer, ::relayUrl)

        /** [relayUrl] is the address of a relay by its name, which only tests change. */
        internal suspend fun open(
            connection: Connection,
            token: String,
            app: String,
            dialer: OkHttpClient,
            relayUrl: (String) -> HttpUrl,
        ): E2eLink {
            var opened: E2eLink? = null
            try {
                return withContext(Dispatchers.IO) {
                    firstOpen(connection, token, app, dialer, relayUrl).also { opened = it }
                }
            } catch (error: CancellationException) {
                opened?.close()
                throw error
            }
        }

        /** An HTTP client whose sockets are streams of the session that [channel] names, and the address to use there. */
        internal data class Carrier(val http: OkHttpClient, val origin: ConnectionEndpoint)

        internal fun carrier(pin: String?, channel: () -> E2eChannel): Carrier {
            // A pin that is no key opens no session, so its name only has to be one that never resolves.
            val name = pin?.let(PhoneSecretCrypto::canonicalBase64Url)?.takeIf(E2eKeys::isPublicKey)
                ?.let { key -> "h-" + E2eKeys.keyId(key).joinToString("") { "%02x".format(it) } } ?: "none"
            val host = "$name.e2e.invalid"
            val dns = E2eDns(host)
            val http = OkHttpClient.Builder()
                .socketFactory(E2eSocketFactory(channel))
                .dns(dns)
                .proxy(Proxy.NO_PROXY)
                .connectionPool(ConnectionPool(5, IDLE_CONNECTION_SECONDS, TimeUnit.SECONDS))
                .build()
            return Carrier(http, ConnectionEndpoint(HttpUrl.Builder().scheme("http").host(host).build(), dns))
        }

        private fun relayUrl(relay: String): HttpUrl =
            HttpUrl.Builder().scheme("https").host(relay).encodedPath(E2eRelay.PATH).build()

        private suspend fun firstOpen(
            connection: Connection,
            token: String,
            app: String,
            dialer: OkHttpClient,
            relayUrl: (String) -> HttpUrl,
        ): E2eLink {
            val pin = connection.transportPublicKey
                ?.takeUnless { connection.pairedWithServer }
                ?.let(PhoneSecretCrypto::canonicalBase64Url)
                ?.takeIf(E2eKeys::isPublicKey)
                ?: throw ComputerNotVerifiedException()
            val keyId = E2eKeys.keyId(pin)
            val psk = E2eKeys.psk(token, keyId)
            val direct = connection.orderedEndpoints
                .filter { it.kind != CompanionEndpointKind.HOSTED && connection.allowsEndpoint(it) }
                .mapNotNull { endpoint ->
                    connection.dialing(endpoint).httpEndpoint(Dns.SYSTEM)?.let { endpoint to it }
                }
            // Away from home each dead route costs its whole limit, so with several of them they are tried together.
            val answers = if (direct.size > 1) direct.map { (_, route) -> answering(route) } else emptyList()
            val failures = linkedMapOf<String, IOException>()
            for ((index, target) in direct.withIndex()) {
                val (endpoint, route) = target
                val channel = E2eChannel(E2ePhoneHandshake(pin, psk, E2eRoute.DIRECT, app))
                try {
                    answers.getOrNull(index)?.let { answer ->
                        withTimeoutOrNull(TimeUnit.SECONDS.toMillis(CONNECT_SECONDS)) { answer.await() }
                            ?: throw SocketTimeoutException("The computer did not answer on this route")
                    }
                    val url = route.baseUrl.newBuilder().encodedPath(PATH).build()
                    dial(channel, url, route.dns, dialer, CONNECT_SECONDS)
                } catch (error: ComputerNotVerifiedException) {
                    throw error
                } catch (error: IOException) {
                    failures[endpoint.url] = error
                    continue
                }
                return link(channel, connection, token, endpoint, pin)
            }
            val removed = failures.values.firstOrNull { it is PhoneRemovedException }
            val relayRoute = connection.relayRoute?.takeIf { it.isValid && !it.localOnly }
                ?: throw removed ?: DirectRoutesException(failures)
            try {
                val channel = dialRelays(relayRoute, E2eRelay.hello(relayRoute, token), dialer, relayUrl) {
                    E2ePhoneHandshake(pin, psk, E2eRoute.RELAY, app)
                }
                return link(channel, connection, token, endpoint = null, pin)
            } catch (error: RelayException) {
                throw removed ?: error
            }
        }

        /** Completes when a direct route accepts a connection, and fails when it does not. Nothing is sent. */
        private fun answering(route: ConnectionEndpoint): Deferred<Unit> {
            val result = CompletableDeferred<Unit>()
            // A blocked connect cannot be cancelled, so nobody waits for this thread.
            thread(isDaemon = true, name = "seira-e2e-connect") {
                var failure = IOException("The computer did not answer on this route")
                try {
                    for (address in route.dns.lookup(route.baseUrl.host)) {
                        try {
                            val limit = TimeUnit.SECONDS.toMillis(CONNECT_SECONDS).toInt()
                            Socket().use { it.connect(InetSocketAddress(address, route.baseUrl.port), limit) }
                            result.complete(Unit)
                            return@thread
                        } catch (error: IOException) {
                            failure = error
                        }
                    }
                } catch (error: IOException) {
                    failure = error
                } catch (error: RuntimeException) {
                    failure = IOException(error)
                }
                result.completeExceptionally(failure)
            }
            return result
        }

        /** The computer is offline only when every relay said so. */
        private suspend fun dialRelays(
            route: E2eRelayRoute,
            hello: String,
            dialer: OkHttpClient,
            relayUrl: (String) -> HttpUrl,
            handshake: () -> E2ePhoneHandshake,
        ): E2eChannel {
            var failure: RelayException? = null
            for ((index, relay) in route.relays.withIndex()) {
                val url = relayUrl(relay)
                val channel = E2eChannel(handshake(), hello)
                var error = relayFailure(channel, url, dialer) ?: return channel
                if (error.closeCode == E2eRelay.CLOSE_NO_DATA_SOCKET) {
                    val second = E2eChannel(handshake(), hello)
                    error = relayFailure(second, url, dialer) ?: return second
                }
                if (failure == null || error.reason != RelayException.Reason.COMPUTER_OFFLINE) failure = error
                when (error.closeCode) {
                    E2eRelay.CLOSE_MALFORMED, E2eRelay.CLOSE_NO_DATA_SOCKET, E2eRelay.CLOSE_LIMITED -> throw error
                    E2eRelay.CLOSE_RESTARTING -> {
                        val wait = error.retryInMillis ?: 0
                        if (wait > MAX_RESTART_WAIT_MILLIS) throw error
                        // The phones of a restarting relay must not all reach the next one at once.
                        if (index < route.relays.lastIndex) delay(wait + Random.nextLong(wait / 5 + 1))
                    }
                }
            }
            throw checkNotNull(failure)
        }

        /** Null means that [channel] is verified. A computer that is not the pinned one ends the whole attempt. */
        private suspend fun relayFailure(channel: E2eChannel, url: HttpUrl, dialer: OkHttpClient): RelayException? =
            try {
                dial(channel, url, Dns.SYSTEM, dialer, RELAY_CONNECT_SECONDS)
                null
            } catch (error: ComputerNotVerifiedException) {
                throw error
            } catch (error: RelayException) {
                error
            } catch (error: IOException) {
                val reachedComputer = !channel.connected.isCancelled
                val reason =
                    if (reachedComputer) RelayException.Reason.UNCONFIRMED else RelayException.Reason.UNREACHABLE
                RelayException(reason, cause = error)
            }

        private suspend fun dial(
            channel: E2eChannel,
            url: HttpUrl,
            dns: Dns,
            dialer: OkHttpClient,
            connectSeconds: Long,
        ) {
            val outer = dialer.newBuilder()
                .apply {
                    interceptors().clear()
                    networkInterceptors().clear()
                }
                .dns(dns)
                .proxy(Proxy.NO_PROXY)
                .cookieJar(CookieJar.NO_COOKIES)
                .cache(null)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .connectTimeout(connectSeconds, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url(url)
                .header("Sec-WebSocket-Protocol", channel.subprotocol)
                .build()
            val socket = outer.newWebSocket(request, channel)
            var isVerified = false
            try {
                withTimeoutOrNull(TimeUnit.SECONDS.toMillis(connectSeconds)) { channel.opened.await() }
                    ?: throw SocketTimeoutException("The computer did not answer on this route")
                withTimeoutOrNull(TimeUnit.SECONDS.toMillis(RELAY_READY_SECONDS)) { channel.connected.await() }
                    ?: throw SocketTimeoutException("The relay did not reach the computer")
                withTimeoutOrNull(TimeUnit.SECONDS.toMillis(HANDSHAKE_SECONDS)) { channel.verified.await() }
                    ?: throw SocketTimeoutException("The computer did not finish the handshake")
                isVerified = true
            } finally {
                if (!isVerified) {
                    channel.abort(E2eChannel.CLOSE_DEADLINE, SocketTimeoutException("The handshake did not finish"))
                    // An attempt without an open WebSocket cannot be closed, only cancelled.
                    if (!channel.hasSocket) socket.cancel()
                }
            }
        }

        private fun link(
            channel: E2eChannel,
            connection: Connection,
            token: String,
            endpoint: CompanionEndpoint?,
            pin: ByteArray,
        ): E2eLink {
            val (http, origin) = carrier(connection.transportPublicKey) { channel }
            val dialed = endpoint?.let { connection.dialing(it) } ?: connection
            // The computer answers a proof request once, so a request that is sent again loses its answer.
            val once = http.newBuilder().retryOnConnectionFailure(false).build()
            return E2eLink(
                channel,
                http,
                endpoint,
                client = CompanionClient(dialed, token, http, origin),
                withoutBearer = CompanionClient(dialed, token = null, once, origin),
                transportPublicKey = pin,
            )
        }
    }
}
