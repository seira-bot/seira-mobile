package bot.seira.companion.core

/** The state of a presence ping. Older servers ignore it. */
enum class PresenceState(val wire: String) {
    ACTIVE("active"),
    AWAY("away"),
}

/**
 * Tells the computer when the app comes to the foreground and when it leaves. [send] does the call;
 * a failed call is dropped, because a missed ping only makes the rhythm a little less exact.
 */
class PresenceReporter(private val send: suspend (PresenceState) -> Unit) {
    suspend fun foreground() = report(PresenceState.ACTIVE)

    suspend fun background() = report(PresenceState.AWAY)

    private suspend fun report(state: PresenceState) {
        try {
            send(state)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
        }
    }
}
