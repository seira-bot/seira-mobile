package bot.seira.companion.ui

import bot.seira.companion.core.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How a live call is presented, shared by every screen.
 *
 * [expanded] is the full call screen; when false, a running call shows as the
 * chat's call bar or the banner. [requested] is a call that a tap inside
 * the app (Home) asked for: the chat of that bot starts it through its normal
 * path, then [consume] clears it. A shortcut, widget or the Quick Settings tile
 * never sets it: their intents can come from another app, so they only open the chat.
 */
class LiveCallUi {
    private val _expanded = MutableStateFlow(false)
    val expanded: StateFlow<Boolean> = _expanded.asStateFlow()

    fun expand() {
        _expanded.value = true
    }

    fun minimize() {
        _expanded.value = false
    }

    /** [runtime] is the computer that the call is for; null means the one in use. */
    data class Request(val botId: String, val runtime: Session.RuntimeBinding?)

    private val _requested = MutableStateFlow<Request?>(null)
    val requested: StateFlow<Request?> = _requested.asStateFlow()

    fun request(botId: String, runtime: Session.RuntimeBinding? = null) {
        _requested.value = Request(botId, runtime)
    }

    /** True once for [request]. The chat then starts the call only on the computer of the request. */
    fun consume(request: Request): Boolean = _requested.compareAndSet(request, null)
}
