package bot.seira.companion.core

import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the saved copy of the active pairing close to what the phone shows: at once when the computer first answers or
 * when something the copy holds is gone, every ten seconds after that, and when the app leaves the screen.
 */
class SavedCopyKeeper(private val session: Session) {
    private val turn = Mutex()
    private var last: SavedCopy? = null
    private var seen: CompanionState? = null

    @OptIn(FlowPreview::class)
    suspend fun run() = coroutineScope {
        launch { session.state.conflate().collect { turn.withLock { follow(it) } } }
        launch { session.state.sample(SAVE_EVERY_MILLIS).collect { saveNow() } }
        Unit
    }

    /** Saves what the phone shows now, unless the open chat is still loading or nothing changed. */
    suspend fun saveNow() = turn.withLock { save(urgent = false) }

    private suspend fun follow(state: CompanionState) {
        val before = seen
        seen = state
        if (!state.answered) {
            last = state.savedCopy
            return
        }
        // A token of a running reply changes neither the list nor the messages.
        if (before != null && before.answered && before.bots === state.bots && before.rooms === state.rooms &&
            before.messages === state.messages && before.servedFor == state.servedFor
        ) return
        val held = last
        if (held == null || held.owner.environmentId != state.servedFor?.environmentId || SavedCopy.hasLost(held, state)) {
            save(urgent = true)
        }
    }

    private suspend fun save(urgent: Boolean) {
        var prepared = session.prepareSavedCopy() ?: return
        val held = last
        val missing = prepared.missingThreadId
        if (missing != null && !urgent && held != null && held.owner == prepared.copy.owner) {
            // The list still moves on while the last open chat, not opened again yet, keeps the text it had.
            prepared = prepared.withChat(held.chat?.takeIf { it.threadId == missing } ?: return)
        }
        if (held != null && held.copy(savedAt = prepared.copy.savedAt) == prepared.copy) return
        if (session.writeSavedCopy(prepared)) last = prepared.copy
    }

    companion object {
        const val SAVE_EVERY_MILLIS = 10_000L
    }
}
