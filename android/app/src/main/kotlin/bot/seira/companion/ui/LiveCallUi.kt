package bot.seira.companion.ui

import bot.seira.companion.core.Bot
import bot.seira.companion.core.Chat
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
    class Request(
        val botId: String,
        val runtime: Session.RuntimeBinding?,
        val threadId: String? = null,
        internal val access: Session.AccessBinding? = null,
        internal val destination: Destination? = null,
    )

    internal val navigator = MutableStateFlow<CompanionNavigator?>(null)

    private val _requested = MutableStateFlow<Request?>(null)
    val requested: StateFlow<Request?> = _requested.asStateFlow()

    fun request(botId: String, runtime: Session.RuntimeBinding? = null) {
        _requested.value = Request(botId, runtime)
    }

    internal fun answer(chief: Bot, access: Session.AccessBinding, nav: CompanionNavigator): Request {
        nav.openFromNotification(Chat.BotChat(chief))
        return Request(chief.id, access.runtime, chief.threadId, access, nav.current).also { _requested.value = it }
    }

    internal fun take(request: Request, session: Session, botId: String, threadId: String): Boolean {
        if (request.botId != botId || (request.threadId != null && request.threadId != threadId)) return false
        if (!consume(request)) return false
        val access = request.access ?: return request.runtime?.let(session::isCurrent) != false
        return session.status.value is Session.Status.Live && session.isServing(access) &&
            navigator.value?.current === request.destination
    }

    /** True once for [request]. The chat then starts the call only on the computer of the request. */
    fun consume(request: Request): Boolean = _requested.compareAndSet(request, null)
}
