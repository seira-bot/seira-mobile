package bot.seira.companion.audio

import bot.seira.companion.core.LiveCallStart
import bot.seira.companion.core.LiveCallState
import bot.seira.companion.core.Session
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map

/** The two calls and the reports a Live call needs from the computer. [Session] in production, a fake in tests. */
interface LiveCallApi {
    /** Sends nothing when the phone does not serve [runtime] any more; null is the computer in use. */
    suspend fun start(botId: String, threadId: String, sdp: String, runtime: Session.RuntimeBinding?): LiveCallStart

    /** True while the phone serves [runtime]. */
    fun isCurrent(runtime: Session.RuntimeBinding): Boolean

    /**
     * Sends nothing when the phone does not serve [access] any more. A call returned after
     * [access] ended is closed on the computer, and the start fails.
     */
    suspend fun start(botId: String, threadId: String, sdp: String, access: Session.AccessBinding): LiveCallStart =
        start(botId, threadId, sdp, access.runtime)

    /** True while the phone serves [access]: the same runtime, and access did not end since. */
    fun isServing(access: Session.AccessBinding): Boolean = isCurrent(access.runtime)

    suspend fun end(callId: String)

    /**
     * [end] on the computer that [expected] names. Sends nothing when the phone does not
     * serve [expected] any more; null is the computer in use. [Session] makes the check
     * and the request one step, so a switch between them cannot change the receiver.
     */
    suspend fun end(callId: String, expected: Session.RuntimeBinding?) {
        if (expected == null || isCurrent(expected)) end(callId)
    }

    /**
     * Counts every time access ended ([Session.accessGeneration]). A call answered with access
     * watches it until the call ends, because [link] can miss a short loss of access.
     */
    val accessGeneration: Flow<Int> get() = emptyFlow()

    /** The computer's current call as the `live.call` frames and `GET /api/live/call` report it. */
    val serverCall: Flow<LiveCallState?>

    /**
     * Which computer this phone follows, and whether its pairing still
     * stands. A call belongs to the computer it started on: losing the
     * pairing hangs it up, and switching computers leaves it behind.
     */
    val link: Flow<LiveCallLink>
}

/**
 * [computerId] is the paired computer's connection id, null while none is
 * selected; [signedIn] is false once the pairing is gone or its token is
 * refused (`Session.Status.Unpaired` or `Unauthorized`).
 */
data class LiveCallLink(val computerId: String?, val signedIn: Boolean)

internal class SessionLiveCallApi(private val session: Session) : LiveCallApi {
    override suspend fun start(botId: String, threadId: String, sdp: String, runtime: Session.RuntimeBinding?): LiveCallStart =
        session.startLiveCall(botId, threadId, sdp, runtime)

    override fun isCurrent(runtime: Session.RuntimeBinding): Boolean = session.isCurrent(runtime)

    override suspend fun start(botId: String, threadId: String, sdp: String, access: Session.AccessBinding): LiveCallStart =
        session.startLiveCall(botId, threadId, sdp, access)

    override fun isServing(access: Session.AccessBinding): Boolean = session.isServing(access)

    override suspend fun end(callId: String) {
        session.endLiveCall(callId)
    }

    override suspend fun end(callId: String, expected: Session.RuntimeBinding?) {
        session.endLiveCall(callId, expected)
    }

    override val accessGeneration: Flow<Int> = session.accessGeneration

    override val serverCall: Flow<LiveCallState?> = session.state.map { it.liveCall }.distinctUntilChanged()

    override val link: Flow<LiveCallLink> = combine(session.connection, session.status) { connection, status ->
        LiveCallLink(
            computerId = connection?.id,
            signedIn = status !is Session.Status.Unpaired && status !is Session.Status.Unauthorized,
        )
    }.distinctUntilChanged()
}
