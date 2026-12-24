package bot.seira.companion.core

import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A verified, encrypted session with the computer on a direct route, and the [client] that lives inside it.
 *
 * Security invariant: [client] exists only after the computer proved that it holds the key pinned in the pairing.
 * Nothing before that carries the bearer, and [client] cannot send anything outside the session.
 *
 * The session does not come back by itself. When [isOpen] is false, requests fail and the owner opens a new link.
 */
class E2eLink private constructor(
    private val channel: E2eChannel,
    private val carrier: OkHttpClient,
    /** The route that carries the session. */
    val endpoint: CompanionEndpoint,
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
        private const val HANDSHAKE_SECONDS = 10L

        /**
         * Tries the direct routes of [connection] in their order. A hosted route is never one of them.
         *
         * [ComputerNotVerifiedException] is a hard stop: no other route is tried, and the caller must not fall back
         * to a plain one. A pairing without a pinned key is refused in the same way. [PhoneRemovedException] means
         * that a computer refused this phone and no other route opened.
         *
         * [app] is a platform and version label of at most 40 characters.
         */
        suspend fun open(
            connection: Connection,
            token: String,
            app: String,
            dialer: OkHttpClient = OkHttpClient(),
        ): E2eLink {
            var opened: E2eLink? = null
            try {
                return withContext(Dispatchers.IO) { firstOpen(connection, token, app, dialer).also { opened = it } }
            } catch (error: CancellationException) {
                opened?.close()
                throw error
            }
        }

        private suspend fun firstOpen(
            connection: Connection,
            token: String,
            app: String,
            dialer: OkHttpClient,
        ): E2eLink {
            val pin = connection.transportPublicKey
                ?.takeUnless { connection.pairedWithServer }
                ?.let(PhoneSecretCrypto::canonicalBase64Url)
                ?.takeIf(E2eKeys::isPublicKey)
                ?: throw ComputerNotVerifiedException()
            val keyId = E2eKeys.keyId(pin)
            val psk = E2eKeys.psk(token, keyId)
            var failure: IOException? = null
            for (endpoint in connection.orderedEndpoints) {
                if (endpoint.kind == CompanionEndpointKind.HOSTED || !connection.allowsEndpoint(endpoint)) continue
                val route = connection.dialing(endpoint).httpEndpoint(Dns.SYSTEM) ?: continue
                val channel = E2eChannel(E2ePhoneHandshake(pin, psk, E2eRoute.DIRECT, app))
                try {
                    dial(channel, route, dialer)
                } catch (error: ComputerNotVerifiedException) {
                    throw error
                } catch (error: IOException) {
                    if (failure !is PhoneRemovedException) failure = error
                    continue
                }
                return link(channel, connection, token, endpoint, pin)
            }
            throw failure ?: IOException("This pairing has no direct route to your computer")
        }

        private suspend fun dial(channel: E2eChannel, route: ConnectionEndpoint, dialer: OkHttpClient) {
            val outer = dialer.newBuilder()
                .apply {
                    interceptors().clear()
                    networkInterceptors().clear()
                }
                .dns(route.dns)
                .proxy(Proxy.NO_PROXY)
                .cookieJar(CookieJar.NO_COOKIES)
                .cache(null)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url(route.baseUrl.newBuilder().encodedPath(PATH).build())
                .header("Sec-WebSocket-Protocol", E2eChannel.SUBPROTOCOL)
                .build()
            val socket = outer.newWebSocket(request, channel)
            var isVerified = false
            try {
                withTimeoutOrNull(TimeUnit.SECONDS.toMillis(CONNECT_SECONDS)) { channel.connected.await() }
                    ?: throw SocketTimeoutException("The computer did not answer on this route")
                withTimeoutOrNull(TimeUnit.SECONDS.toMillis(HANDSHAKE_SECONDS)) { channel.verified.await() }
                    ?: throw SocketTimeoutException("The computer did not finish the handshake")
                isVerified = true
            } finally {
                if (!isVerified) {
                    channel.abort(E2eChannel.CLOSE_DEADLINE, SocketTimeoutException("The handshake did not finish"))
                    // An attempt without an open WebSocket cannot be closed, only cancelled.
                    if (channel.connected.isCancelled) socket.cancel()
                }
            }
        }

        private fun link(
            channel: E2eChannel,
            connection: Connection,
            token: String,
            endpoint: CompanionEndpoint,
            pin: ByteArray,
        ): E2eLink {
            val host = "h-" + E2eKeys.keyId(pin).joinToString("") { "%02x".format(it) } + ".e2e.invalid"
            val dns = E2eDns(host)
            val carrier = OkHttpClient.Builder()
                .socketFactory(E2eSocketFactory(channel))
                .dns(dns)
                .proxy(Proxy.NO_PROXY)
                .connectionPool(ConnectionPool())
                .build()
            val origin = ConnectionEndpoint(HttpUrl.Builder().scheme("http").host(host).build(), dns)
            val dialed = connection.dialing(endpoint)
            // The computer answers a proof request once, so a request that is sent again loses its answer.
            val once = carrier.newBuilder().retryOnConnectionFailure(false).build()
            return E2eLink(
                channel,
                carrier,
                endpoint,
                client = CompanionClient(dialed, token, carrier, origin),
                withoutBearer = CompanionClient(dialed, token = null, once, origin),
                transportPublicKey = pin,
            )
        }
    }
}
