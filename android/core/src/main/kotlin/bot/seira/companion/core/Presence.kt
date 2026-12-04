package bot.seira.companion.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/** The state of a presence ping. Older servers ignore it. */
enum class PresenceState(val wire: String) {
    ACTIVE("active"),
    AWAY("away"),
}

/**
 * Tells the computer when the app comes to the foreground and when it leaves. A ping is tied to the runtime and
 * to the lifecycle state at the moment it is queued: it is dropped when the runtime has changed or a newer state
 * was queued since. [send] does the call; a failed call is dropped, because a missed ping only makes the rhythm
 * a little less exact.
 */
class PresenceReporter(
    private val binding: () -> Session.RuntimeBinding?,
    private val isCurrent: (Session.RuntimeBinding) -> Boolean,
    private val send: suspend (PresenceState, Session.RuntimeBinding) -> Unit,
) {
    private val latest = AtomicLong()
    private val gate = Mutex()

    fun foreground(scope: CoroutineScope): Job? = queue(scope, PresenceState.ACTIVE)

    fun background(scope: CoroutineScope): Job? = queue(scope, PresenceState.AWAY)

    private fun queue(scope: CoroutineScope, state: PresenceState): Job? {
        val bound = binding() ?: return null
        val mine = latest.incrementAndGet()
        return scope.launch {
            gate.withLock {
                if (latest.get() != mine || !isCurrent(bound)) return@withLock
                try {
                    send(state, bound)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Exception) {
                }
            }
        }
    }
}
